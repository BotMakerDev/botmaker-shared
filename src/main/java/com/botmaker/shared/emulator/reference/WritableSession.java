// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Diag;
import com.botmaker.shared.Spawn;
import com.botmaker.shared.emulator.AvdPlatform;
import com.botmaker.shared.emulator.EmulatorGrpc;
import com.botmaker.shared.emulator.EmulatorGrpc.SnapshotState;
import com.botmaker.shared.emulator.EmulatorInstance;
import com.botmaker.shared.emulator.EmulatorState;
import com.botmaker.shared.emulator.reference.ReferenceBoot.Fleet;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Host;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Started;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Tools;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The reference AVD booted writable, held open for whatever its caller does on it, then saved as a game layer
 * (2026-12-07, plan {@code 2026-12-07-game-setup-layer.md} phase 3): an install ({@link Layers#game}), or an install
 * then the game's setup walked, which needs the device for as long as a run.
 *
 * <p>Opening waits until no copy of the AVD runs (up to {@link Layers#WAIT}), then holds {@link ReferenceBoot#AVD}'s
 * write lock until {@link #close}, so no copy of this process starts while it is open; a copy started meanwhile refuses
 * the open, and a live run is never stopped for it. The lock belongs to the thread that took it: <b>the thread that
 * opens a session closes it</b>, and a caller whose work runs elsewhere blocks that thread until the work ends.
 *
 * <p>A layer is saved only when the device is still the reference ({@link ReferenceBoot#check}); the save deletes the
 * game's older layers, all but the one the boot started from, which goes at the next save.
 */
public final class WritableSession implements AutoCloseable {

    private static final Duration READ = Duration.ofMinutes(1);

    /** How an open went. */
    public sealed interface Opening permits Open, Refused {}

    /** The device runs writable; the caller closes {@code session}. */
    public record Open(WritableSession session) implements Opening {}

    /** Nothing was booted, nothing is held, and why. */
    public record Refused(String why) implements Opening {}

    private final ReferenceDevice recipe;
    private final String base;
    private final Consumer<String> progress;
    private final Host host;
    private final Fleet fleet;
    private final Tools tools;
    private final Started started;
    private final Thread owner;
    private boolean closed;

    private WritableSession(ReferenceDevice recipe, String base, Consumer<String> progress, Host host, Fleet fleet,
                            Tools tools, Started started) {
        this.recipe = recipe;
        this.base = base;
        this.progress = progress;
        this.host = host;
        this.fleet = fleet;
        this.tools = tools;
        this.started = started;
        this.owner = Thread.currentThread();
    }

    /**
     * Boots {@code recipe} writable from {@code base} ({@link ReferenceBuild#SNAPSHOT}, or a game layer) once no copy
     * of it runs, its pinned tools found as a run's are.
     */
    public static Opening open(ReferenceDevice recipe, String base, Consumer<String> progress) {
        List<String> said = new ArrayList<>();
        Consumer<String> say = progress == null ? line -> {} : progress;
        Optional<Tools> pinned = ReferenceBoot.pinned(recipe, line -> {
            said.add(line);
            say.accept(line);
        });
        if (pinned.isEmpty()) {
            return refused(said.isEmpty() ? "The reference device's tools are missing" : said.getLast());
        }
        Tools tools = pinned.get();
        return open(recipe, () -> base, say, tools.sdk(), tools.emulator(), tools.adb(), tools.avdHome(), Host.REAL,
                Fleet.REAL);
    }

    /**
     * As {@link #open(ReferenceDevice, String, Consumer)}, the snapshot to boot asked of {@code baseNow} once the lock
     * is held: a game's newest layer read before the wait may be gone by its end, deleted by another save.
     */
    static Opening open(ReferenceDevice recipe, Supplier<String> baseNow, Consumer<String> progress, Path sdk,
                        Path emulator, Path adb, Path avdHome, Host host, Fleet fleet) {
        Objects.requireNonNull(progress, "progress");
        if (!ReferenceBuild.isBuilt(recipe, avdHome)) {
            return refused("The reference device " + recipe.displayName() + " is not built yet: start it once, then "
                    + "try again");
        }
        boolean locked = false;
        int port = -1;
        Started started = null;
        Tools tools = null;
        try {
            // Waited out before the lock, so the runs booting meanwhile are not held up for the whole wait.
            Optional<String> busy = awaitIdle(recipe, progress, host, fleet);
            if (busy.isPresent()) return refused(busy.get());
            ReferenceBoot.AVD.writeLock().lockInterruptibly();
            locked = true;
            // A copy may have started between the wait and the lock: looked at again, refused rather than waited.
            if (!fleet.running(recipe.avdName()).isEmpty()) {
                return refused("A copy of the reference device " + recipe.displayName() + " started meanwhile: "
                        + "stop it, then try again");
            }
            OptionalInt reserved = fleet.reservePort();
            if (reserved.isEmpty()) return refused("No free emulator port for the reference device");
            port = reserved.getAsInt();
            String base = baseNow.get();
            tools = new Tools(sdk, null, null, emulator, adb, avdHome, port, EmulatorGrpc.portFor(port));
            progress.accept("Starting the reference device " + recipe.displayName() + " writable…");
            started = host.start(Layers.writableCommand(emulator, recipe, base, port), tools.env());
            if (!ReferenceBuild.waitForBoot(tools, host, started, ReferenceBoot.BOOT)) {
                return refused(started.alive() ? "The reference device did not finish booting"
                        : "The emulator stopped while starting the reference device");
            }
            SnapshotState state = host.snapshot(tools.grpcPort(), base);
            if (state != SnapshotState.LOADED) {
                return refused("The reference device did not start from " + base + " (" + state.displayName()
                        + "): start it once to rebuild it, then try again");
            }
            WritableSession session = new WritableSession(recipe, base, progress, host, fleet, tools, started);
            locked = false;
            started = null;
            port = -1;
            return new Open(session);
        } catch (IOException e) {
            return refused("The reference device did not boot writable: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return refused("Starting the reference device writable was stopped");
        } finally {
            // Whatever the open did not hand over is undone here, in the order close undoes it.
            try {
                if (started != null) ReferenceBuild.kill(tools, host, started);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                try {
                    if (port >= 0) fleet.release(port);
                } finally {
                    if (locked) ReferenceBoot.AVD.writeLock().unlock();
                }
            }
        }
    }

    /** Waits until no copy of {@code recipe} runs; why not, when some still do after {@link Layers#WAIT}. */
    private static Optional<String> awaitIdle(ReferenceDevice recipe, Consumer<String> progress, Host host,
                                              Fleet fleet) throws InterruptedException {
        long deadline = host.nanoTime() + Layers.WAIT.toNanos();
        boolean said = false;
        while (true) {
            Set<Integer> running = fleet.running(recipe.avdName());
            if (running.isEmpty()) return Optional.empty();
            String runs = running.size() == 1 ? "1 copy runs" : running.size() + " copies run";
            if (host.nanoTime() >= deadline) {
                return Optional.of("The reference device " + recipe.displayName() + " is still in use (" + runs
                        + "): stop its runs, then try again");
            }
            if (!said) {
                progress.accept(runs + " of the reference device " + recipe.displayName() + ": it starts writable "
                        + "once they end");
                said = true;
            }
            host.pause(Layers.POLL);
        }
    }

    /** The snapshot this session booted from. */
    public String base() {
        return base;
    }

    /** The writable device, running at the session's port. */
    public EmulatorInstance instance() {
        return AvdPlatform.instance(recipe.avdName(), tools.port(), EmulatorState.RUNNING, tools.emulator(),
                tools.adb());
    }

    /** The version code of {@code packageName} on the device; empty when it is not installed. */
    public OptionalLong versionCode(String packageName) throws IOException, InterruptedException {
        Spawn.Completed dumped = host.run(READ, ReferenceBuild.shell(tools, "dumpsys package " + packageName));
        return Layers.versionCode(dumped == null ? "" : dumped.output(), packageName);
    }

    /**
     * Stops {@code packageName} on the device ({@code am force-stop}): a layer is saved with its game closed, so a
     * copy's run starts it as every run does.
     */
    public void forceStop(String packageName) throws IOException, InterruptedException {
        host.run(READ, ReferenceBuild.shell(tools, "am force-stop " + packageName));
    }

    /**
     * Notes on {@code packageName}'s layer at {@code versionCode} that a setup walk of {@code fingerprint} failed for
     * {@code why}, keeping the layer; nothing when this PC keeps no such layer.
     */
    public void markFailed(String packageName, long versionCode, String why, String fingerprint) throws IOException {
        LayerRecords.markFailed(tools.avdHome(), recipe, Layers.gameSnapshot(packageName, versionCode), why,
                fingerprint);
    }

    /**
     * Saves the device as {@code packageName}'s layer at {@code versionCode}, with {@code record} beside it (a bare
     * record writes none, and removes one an earlier save of the same name left), when the device is still the
     * reference; deletes the game's older layers but the one this session booted from.
     */
    public Layers.Outcome save(String packageName, long versionCode, LayerRecord record) throws InterruptedException {
        if (closed) throw new IllegalStateException("the writable session is closed");
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("a writable session saves on the thread that opened it, " + owner.getName());
        }
        String why;
        try {
            why = switch (ReferenceBoot.check(recipe, base, tools, host)) {
                case ReferenceBoot.Up up -> null;
                case ReferenceBoot.Drifted(String drift) -> "the device changed: " + drift;
                case ReferenceBoot.Failed(String failure) -> failure;
            };
        } catch (IOException e) {
            why = "the device did not answer its check: " + e.getMessage();
        }
        if (why != null) return failed("The game layer of " + packageName + " was not kept: " + why);
        String snapshot = Layers.gameSnapshot(packageName, versionCode);
        progress.accept("Saving " + snapshot + " on the reference device " + recipe.displayName() + "…");
        if (!host.save(tools.grpcPort(), snapshot)) return failed("The emulator did not save the game layer " + snapshot);
        try {
            if (record.isBare() && record.stale().isEmpty() && record.failed().isEmpty()) {
                LayerRecords.clear(tools.avdHome(), recipe, snapshot);
            } else {
                LayerRecords.write(tools.avdHome(), recipe, snapshot, record);
            }
        } catch (IOException e) {
            return failed("The game layer " + snapshot + " is saved, but not what set it up: " + e.getMessage());
        }
        // No copy runs on the AVD (the open waited), so the game's older layers go now; all but the one this boot
        // started from, which the emulator holds open: it goes at the next save, which starts from this one.
        List<String> dropped = Layers.gameVersions(tools.avdHome(), recipe, packageName).stream()
                .filter(older -> older != versionCode).map(older -> Layers.gameSnapshot(packageName, older))
                .filter(older -> !older.equals(base)).filter(older -> host.delete(tools.grpcPort(), older)).toList();
        Diag.log("[Reference] saved " + snapshot + " on " + recipe.avdName()
                + (dropped.isEmpty() ? "" : ", deleted " + String.join(", ", dropped)));
        return new Layers.Saved(snapshot, versionCode, dropped);
    }

    /**
     * Stops the emulator, frees its port and lets copies start again; a second close does nothing. Called on the
     * thread that opened the session: the write lock is that thread's.
     */
    @Override
    public void close() {
        if (closed) return;
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("a writable session is closed by the thread that opened it, "
                    + owner.getName());
        }
        closed = true;
        try {
            ReferenceBuild.kill(tools, host, started);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            fleet.release(tools.port());
            ReferenceBoot.AVD.writeLock().unlock();
        }
    }

    private static Refused refused(String why) {
        Diag.log("[Reference] " + why);
        return new Refused(why);
    }

    private static Layers.Failed failed(String why) {
        Diag.log("[Reference] " + why);
        return new Layers.Failed(why);
    }
}
