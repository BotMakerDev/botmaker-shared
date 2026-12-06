// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Diag;
import com.botmaker.shared.Spawn;
import com.botmaker.shared.emulator.AndroidSdk;
import com.botmaker.shared.emulator.AvdPlatform;
import com.botmaker.shared.emulator.CpuAbi;
import com.botmaker.shared.emulator.EmulatorGrpc;
import com.botmaker.shared.emulator.EmulatorGrpc.SnapshotState;
import com.botmaker.shared.emulator.EmulatorInstance;
import com.botmaker.shared.emulator.EmulatorState;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Host;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Started;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;

/**
 * Boots a run's device: a read-only copy of a reference's snapshot, or of a layer saved over it ({@link Layers}), on a
 * console port of its own, so several runs boot the one AVD at once and none of them saves anything into it.
 *
 * <p>Before handing a copy over it checks the copy is the reference: the emulator says it started from the snapshot
 * (gRPC {@code ListSnapshots}, {@link SnapshotState#LOADED}), and the device's values are the recipe's and the
 * versions it was built with ({@link Fingerprint#drift}). A copy that is not, an emulator update that no longer loads
 * the snapshot for one, is stopped and the reference rebuilt from its recipe, once; a run never goes on a cold boot
 * without the recipe's settings. A rebuild waits for no other copy to be running, since it starts the AVD afresh, and
 * takes the layers with it: a layer that does not load is installed again, never rebuilt from here.
 */
public final class ReferenceBoot {

    /** A boot from the snapshot takes seconds; one that falls back to a cold boot, minutes. */
    static final Duration BOOT = Duration.ofMinutes(5);
    private static final Duration READ = Duration.ofMinutes(1);
    /** Console ports this process handed out whose emulator the adb server does not list yet. */
    private static final Set<Integer> RESERVED = new HashSet<>();
    /**
     * Copies boot under its read lock; a rebuild and a layer's save run under its write lock: no copy starts on an AVD
     * being made afresh or written, and two runs that both find drift do not build it together. This process only
     * (Studio holds the core in-process).
     */
    static final ReentrantReadWriteLock AVD = new ReentrantReadWriteLock();
    /** How many rebuilds this process made: a run that waited out another's rebuild boots again, not rebuilds again. */
    private static final AtomicInteger REBUILDS = new AtomicInteger();

    private ReferenceBoot() {}

    /**
     * The command that starts a read-only copy of {@code recipe}'s snapshot {@code snapshot} (the reference or a layer)
     * on console port {@code port}, its gRPC on {@link EmulatorGrpc#portFor} beside it; {@code emulator} is the
     * recipe's pinned build, started with {@link Tools#env}. It draws as the recipe says ({@code -gpu}), the mode its
     * snapshot was saved with.
     */
    public static List<String> command(Path emulator, ReferenceDevice recipe, String snapshot, int port) {
        return List.of(emulator.toString(), "-avd", recipe.avdName(), "-port", Integer.toString(port),
                "-grpc", Integer.toString(EmulatorGrpc.portFor(port)), "-gpu", recipe.gpu().id(),
                "-snapshot", snapshot,
                "-read-only", "-no-snapshot-save", "-no-boot-anim", "-no-audio");
    }

    /**
     * A running copy of {@code recipe}, checked, built first when this PC has none; empty when none could be had,
     * {@code progress} having said why.
     */
    public static Optional<EmulatorInstance> boot(ReferenceDevice recipe, Consumer<String> progress) {
        return boot(recipe, ReferenceBuild.SNAPSHOT, progress);
    }

    /**
     * {@link #boot(ReferenceDevice, Consumer)} of the snapshot {@code snapshot}: the reference, or a layer over it
     * ({@link Layers#newestGame}).
     */
    public static Optional<EmulatorInstance> boot(ReferenceDevice recipe, String snapshot, Consumer<String> progress) {
        return pinned(recipe, progress).flatMap(tools -> boot(recipe, snapshot, progress, tools.sdk(),
                tools.emulator(), tools.adb(), tools.avdHome(), Host.REAL, Fleet.REAL));
    }

    /**
     * Starts {@code command}, a reference instance's start command ({@link #command}, on the pinned build's path),
     * fetching that build first and giving it the environment it needs; whether it started. Unlike {@link #boot} it
     * checks nothing: it is the start a stopped instance's row offers, as a plain AVD's is.
     */
    public static boolean launch(ReferenceDevice recipe, List<String> command, Consumer<String> progress) {
        Optional<Tools> tools = pinned(recipe, progress);
        if (tools.isEmpty() || command.isEmpty() || !command.getFirst().equals(tools.get().emulator().toString())) {
            if (tools.isPresent()) failed(progress, "Not the reference's own emulator: " + command);
            return false;
        }
        try {
            Spawn.detached(command, tools.get().env());
            return true;
        } catch (IOException e) {
            failed(progress, "The reference device did not start: " + e.getMessage());
            return false;
        }
    }

    /**
     * The Android SDK, its adb, and the recipe's pinned emulator build, fetched the first time; empty when one is
     * missing, {@code progress} having said which. Android Studio's own emulator is never used for a reference.
     */
    static Optional<Tools> pinned(ReferenceDevice recipe, Consumer<String> progress) {
        Optional<Path> sdk = AndroidSdk.home();
        // The SDK's own adb only: another one restarts the server and breaks capture.
        Optional<Path> adb = AndroidSdk.adb();
        if (sdk.isEmpty() || adb.isEmpty()) {
            progress.accept("The Android SDK and its platform-tools are needed for the reference device");
            return Optional.empty();
        }
        return switch (EmulatorDownload.fetch(recipe.emulator(), progress)) {
            case EmulatorDownload.Ready(Path emulator) -> Optional.of(new Tools(sdk.get(), null, null, emulator,
                    adb.get(), AndroidSdk.avdHome(), 0, 0));
            case EmulatorDownload.Refused(String why) -> failed(progress, why);
        };
    }

    /** What else runs on this PC, and the rebuild, so a test can stand in for them. */
    interface Fleet {
        /** A console port no other emulator holds or was just handed, with its gRPC port free; held until released. */
        OptionalInt reservePort();

        void release(int port);

        /** The console ports of every copy of {@code avd} running now. */
        Set<Integer> running(String avd);

        ReferenceBuild.Result rebuild(ReferenceDevice recipe, Consumer<String> progress);

        Fleet REAL = new Fleet() {
            @Override
            public OptionalInt reservePort() {
                synchronized (RESERVED) {
                    Set<Integer> skipped = new HashSet<>(RESERVED);
                    while (true) {
                        OptionalInt port = AvdPlatform.freePort(skipped);
                        if (port.isEmpty()) return port;
                        if (AvdPlatform.portFree(EmulatorGrpc.portFor(port.getAsInt()))) {
                            RESERVED.add(port.getAsInt());
                            return port;
                        }
                        skipped.add(port.getAsInt());
                    }
                }
            }

            @Override
            public void release(int port) {
                synchronized (RESERVED) {
                    RESERVED.remove(port);
                }
            }

            @Override
            public Set<Integer> running(String avd) {
                return AvdPlatform.runningPorts(avd);
            }

            @Override
            public ReferenceBuild.Result rebuild(ReferenceDevice recipe, Consumer<String> progress) {
                return ReferenceBuild.build(recipe, CpuAbi.host(), step -> progress.accept(step.displayName()));
            }
        };
    }

    /** How one copy's boot went. */
    sealed interface Attempt permits Up, Drifted, Failed {}

    /** The copy is the reference, and runs. */
    record Up(EmulatorInstance instance) implements Attempt {}

    /** The copy is not the reference, and was stopped: a rebuild may mend it. */
    record Drifted(String why) implements Attempt {}

    /** The copy did not come up, and a rebuild would not change that. */
    record Failed(String why) implements Attempt {}

    static Optional<EmulatorInstance> boot(ReferenceDevice recipe, String snapshot, Consumer<String> progress,
                                           Path sdk, Path emulator, Path adb, Path avdHome, Host host, Fleet fleet) {
        Objects.requireNonNull(progress, "progress");
        try {
            int seen = REBUILDS.get();
            if (!ReferenceBuild.isBuilt(recipe, avdHome)
                    && !rebuild(recipe, avdHome, "this PC has not built it yet", seen, progress, fleet)) {
                return Optional.empty();
            }
            seen = REBUILDS.get();
            Attempt first = attempt(recipe, snapshot, progress, sdk, emulator, adb, avdHome, host, fleet);
            if (first instanceof Drifted(String why)) {
                if (!rebuild(recipe, avdHome, why, seen, progress, fleet)) return Optional.empty();
                Attempt again = attempt(recipe, snapshot, progress, sdk, emulator, adb, avdHome, host, fleet);
                if (again instanceof Drifted(String still)) {
                    return failed(progress, "The reference device " + recipe.displayName()
                            + " is still not itself after a rebuild: " + still);
                }
                first = again;
            }
            return switch (first) {
                case Up(EmulatorInstance instance) -> Optional.of(instance);
                case Failed(String why) -> failed(progress, why);
                case Drifted(String why) -> failed(progress, why);
            };
        } catch (IOException e) {
            return failed(progress, "The reference device did not boot: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return failed(progress, "The reference device's boot was stopped");
        }
    }

    /** One copy booted and checked; stopped again unless it is {@link Up}. */
    private static Attempt attempt(ReferenceDevice recipe, String snapshot, Consumer<String> progress, Path sdk,
                                   Path emulator,
                                   Path adb, Path avdHome, Host host, Fleet fleet)
            throws IOException, InterruptedException {
        // A rebuild takes the layers with it: a game layer gone is installed again, not booted cold.
        if (!Files.isDirectory(snapshotFolder(avdHome, recipe, snapshot))) {
            return new Failed("The reference device " + recipe.displayName() + " has no layer " + snapshot
                    + ": install the game on it again");
        }
        OptionalInt reserved = fleet.reservePort();
        if (reserved.isEmpty()) return new Failed("No free emulator port for the reference device");
        int port = reserved.getAsInt();
        AVD.readLock().lockInterruptibly();
        try {
            Tools tools = new Tools(sdk, null, null, emulator, adb, avdHome, port, EmulatorGrpc.portFor(port));
            progress.accept("Starting the reference device " + recipe.displayName() + "…");
            Started started = host.start(command(emulator, recipe, snapshot, port), tools.env());
            Attempt result = null;
            try {
                // A copy that dies is no proof against the snapshot (no KVM, a port taken meanwhile): an incompatible
                // snapshot boots cold and says so through gRPC, so only that rebuilds.
                result = ReferenceBuild.waitForBoot(tools, host, started, BOOT) ? check(recipe, snapshot, tools, host)
                        : new Failed(started.alive() ? "The reference device did not finish booting"
                        : "The emulator stopped while starting the reference device");
                return result;
            } finally {
                if (!(result instanceof Up)) ReferenceBuild.kill(tools, host, started);
            }
        } finally {
            AVD.readLock().unlock();
            fleet.release(port);
        }
    }

    /** {@code <avd>/snapshots/<snapshot>}, where the emulator keeps a saved snapshot. */
    static Path snapshotFolder(Path avdHome, ReferenceDevice recipe, String snapshot) {
        return ReferenceBuild.avdFolder(avdHome, recipe).resolve("snapshots").resolve(snapshot);
    }

    /**
     * Whether the booted copy is the reference: started from {@code snapshot}, holding the recipe's values. A layer that
     * does not load is {@link Failed}: rebuilding the reference would not bring it back.
     */
    static Attempt check(ReferenceDevice recipe, String snapshot, Tools tools, Host host)
            throws IOException, InterruptedException {
        SnapshotState state = host.snapshot(tools.grpcPort(), snapshot);
        if (state == SnapshotState.UNREACHABLE) {
            return new Failed("The emulator's gRPC did not answer on port " + tools.grpcPort());
        }
        if (state != SnapshotState.LOADED) {
            return snapshot.equals(ReferenceBuild.SNAPSHOT) ? new Drifted("its snapshot is " + state.displayName())
                    : new Failed("The layer " + snapshot + " of the reference device is " + state.displayName()
                    + ": install the game on it again");
        }
        Spawn.Completed read = host.run(READ, ReferenceBuild.shell(tools, Fingerprint.readScript(recipe)));
        if (read == null || !read.ok()) {
            return new Failed("The device's values were not read: " + ReferenceBuild.said(read));
        }
        Fingerprint now;
        try {
            now = Fingerprint.parse(recipe, read.output());
        } catch (IllegalArgumentException unread) {
            return new Failed(unread.getMessage());
        }
        Path avd = ReferenceBuild.avdFolder(tools.avdHome(), recipe);
        Optional<Fingerprint> built = host.read(avd.resolve(ReferenceBuild.FINGERPRINT_FILE))
                .flatMap(Fingerprint::fromJson);
        if (built.isEmpty()) return new Drifted("the fingerprint saved with its snapshot is missing");
        List<String> drift = now.drift(recipe, built.get());
        if (!drift.isEmpty()) return new Drifted(String.join("; ", drift));
        return new Up(AvdPlatform.instance(recipe.avdName(), tools.port(), EmulatorState.RUNNING, tools.emulator(),
                tools.adb()));
    }

    /**
     * Rebuilds {@code recipe} because of {@code why}; whether it now is built. A rebuild another run finished since this
     * one read {@code seen} counts as its own: it boots again on that.
     */
    private static boolean rebuild(ReferenceDevice recipe, Path avdHome, String why, int seen,
                                   Consumer<String> progress, Fleet fleet) throws InterruptedException {
        AVD.writeLock().lockInterruptibly();
        try {
            if (REBUILDS.get() != seen && ReferenceBuild.isBuilt(recipe, avdHome)) return true;
            Set<Integer> others = fleet.running(recipe.avdName());
            if (!others.isEmpty()) {
                progress.accept("The reference device " + recipe.displayName() + " needs a rebuild (" + why
                        + "), but other runs use it: it is rebuilt once none does");
                return false;
            }
            progress.accept("Rebuilding the reference device " + recipe.displayName() + ": " + why);
            Diag.log("[Reference] rebuilding " + recipe.avdName() + ": " + why);
            return switch (fleet.rebuild(recipe, progress)) {
                case ReferenceBuild.Built built -> {
                    REBUILDS.incrementAndGet();
                    yield true;
                }
                case ReferenceBuild.Licence(String text) -> {
                    progress.accept("A licence of the Android SDK is to be accepted first:\n" + text);
                    yield false;
                }
                case ReferenceBuild.Failed(String reason) -> {
                    progress.accept("The reference device could not be rebuilt: " + reason);
                    yield false;
                }
            };
        } finally {
            AVD.writeLock().unlock();
        }
    }

    private static <T> Optional<T> failed(Consumer<String> progress, String why) {
        Diag.log("[Reference] " + why);
        progress.accept(why);
        return Optional.empty();
    }
}
