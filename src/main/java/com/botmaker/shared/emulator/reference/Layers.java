// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Diag;
import com.botmaker.shared.Spawn;
import com.botmaker.shared.emulator.AndroidSdk;
import com.botmaker.shared.emulator.ApkFile;
import com.botmaker.shared.emulator.AvdPlatform;
import com.botmaker.shared.emulator.EmulatorGrpc;
import com.botmaker.shared.emulator.EmulatorGrpc.SnapshotState;
import com.botmaker.shared.emulator.EmulatorInstall;
import com.botmaker.shared.emulator.EmulatorInstance;
import com.botmaker.shared.emulator.EmulatorLiveness;
import com.botmaker.shared.emulator.EmulatorState;
import com.botmaker.shared.emulator.PlatformId;
import com.botmaker.shared.emulator.PlayStoreSearch;
import com.botmaker.shared.emulator.reference.ReferenceBoot.Fleet;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Host;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Started;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Tools;

import java.io.IOException;
import java.nio.file.Files;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The snapshots saved over a reference's own (2026-12-06): a game layer, {@code game-<package>-<versionCode>}, is the
 * reference with one game installed, so a run boots straight onto it, read-only like the reference
 * ({@link ReferenceBoot#boot(ReferenceDevice, String, Consumer)}).
 *
 * <p>A layer is saved by a writable boot of the AVD, which the emulator allows only while no other copy of it runs. Of
 * the two ways the plan left open, waiting until no run uses the AVD or giving each layer an AVD folder of its own, it
 * waits: a copy of the folder is gigabytes per game, and an install is rare beside the runs. The save waits until no
 * copy runs, giving up after {@link #WAIT}, then holds {@link ReferenceBoot#AVD}'s write lock, so no copy of this
 * process starts while it writes, and refuses when one started meanwhile; a live run is never stopped for it. The lock
 * is this process's only: another process's copy starting in between is seen by the emulator, not by this class. Since
 * nothing runs on the AVD then, a game's older layers are deleted as its new one is saved, all but the one the boot
 * started from, which goes at the next save.
 *
 * <p>A caller whose device is a copy of the reference that runs is refused at once ({@link #refusal}): it would
 * wait for itself.
 *
 * <p>A layer is saved only when its device is still the reference ({@link ReferenceBoot#check}): an install that
 * changed a recipe value, or let Play update WebView, is not kept.
 */
public final class Layers {

    /** How long a save waits for the runs on the AVD to end. */
    static final Duration WAIT = Duration.ofMinutes(30);
    static final Duration POLL = Duration.ofSeconds(5);
    private static final Duration READ = Duration.ofMinutes(1);
    private static final String GAME = "game-";
    private static final Pattern VERSION_CODE = Pattern.compile("versionCode=(\\d+)");

    private Layers() {}

    /** The name of the game layer of {@code packageName} at {@code versionCode}. */
    public static String gameSnapshot(String packageName, long versionCode) {
        return GAME + packageName + "-" + versionCode;
    }

    /** The game layers this PC keeps on {@code recipe}, by snapshot name ({@link #gameSnapshot}), sorted. */
    public static List<String> games(ReferenceDevice recipe) {
        return games(AndroidSdk.avdHome(), recipe);
    }

    static List<String> games(Path avdHome, ReferenceDevice recipe) {
        Path snapshots = ReferenceBuild.avdFolder(avdHome, recipe).resolve("snapshots");
        if (!Files.isDirectory(snapshots)) return List.of();
        try (Stream<Path> each = Files.list(snapshots)) {
            return each.filter(Files::isDirectory).map(path -> path.getFileName().toString())
                    .filter(name -> name.startsWith(GAME)).sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /** The version codes of {@code packageName} whose game layer this PC keeps on {@code recipe}, lowest first. */
    static List<Long> gameVersions(Path avdHome, ReferenceDevice recipe, String packageName) {
        Path snapshots = ReferenceBuild.avdFolder(avdHome, recipe).resolve("snapshots");
        if (!Files.isDirectory(snapshots)) return List.of();
        // At most 18 digits: a longer name is no layer of ours, and would not parse as a long.
        Pattern layer = Pattern.compile(Pattern.quote(GAME + packageName + "-") + "(\\d{1,18})");
        try (Stream<Path> each = Files.list(snapshots)) {
            return each.filter(Files::isDirectory).map(path -> layer.matcher(path.getFileName().toString()))
                    .filter(Matcher::matches).map(found -> Long.parseLong(found.group(1))).sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /**
     * The {@code versionCode} {@code dumpsys package <packageName>} gives the package itself: the first in its
     * {@code Package [<packageName>]} block, not a hidden system copy's or another block's. Pure.
     */
    static OptionalLong versionCode(String dumped, String packageName) {
        int block = dumped.indexOf("Package [" + packageName + "]");
        if (block < 0) return OptionalLong.empty();
        Matcher code = VERSION_CODE.matcher(dumped).region(block, dumped.length());
        return code.find() ? OptionalLong.of(Long.parseLong(code.group(1))) : OptionalLong.empty();
    }

    /** The newest game layer of {@code packageName} on {@code recipe}; empty when the game is not on it. */
    public static Optional<String> newestGame(ReferenceDevice recipe, String packageName) {
        List<Long> versions = gameVersions(AndroidSdk.avdHome(), recipe, packageName);
        return versions.isEmpty() ? Optional.empty() : Optional.of(gameSnapshot(packageName, versions.getLast()));
    }

    /**
     * {@code instance} as it starts to play {@code packageName}: a copy of a reference boots the game's newest layer
     * instead of the bare reference, its launch command's {@code -snapshot} swapped (2026-12-07: nothing booted a run
     * onto its game, so a copy said the game was not installed). Unchanged for another device, or a game with no layer.
     */
    public static EmulatorInstance onGame(EmulatorInstance instance, String packageName) {
        Optional<String> layer = referenceOf(instance).flatMap(recipe -> newestGame(recipe, packageName));
        return layer.map(snapshot -> instance.withCommands(withSnapshot(instance.launchCommand(), snapshot),
                instance.stopCommand())).orElse(instance);
    }

    /** {@code command} booting {@code snapshot}; unchanged when it names none. Pure. */
    static List<String> withSnapshot(List<String> command, String snapshot) {
        int at = command.indexOf("-snapshot");
        if (at < 0 || at + 1 >= command.size()) return command;
        List<String> swapped = new ArrayList<>(command);
        swapped.set(at + 1, snapshot);
        return swapped;
    }

    /** The reference {@code instance} is a copy of, drawn as its AVD is; empty for any other device. */
    public static Optional<ReferenceDevice> referenceOf(EmulatorInstance instance) {
        return instance == null || instance.platformId() != PlatformId.AVD ? Optional.empty()
                : ReferenceDevices.ofAvd(instance.name());
    }

    /**
     * Why an install asked on {@code instance}, a copy of a reference, may not start: the copy runs, and the writable
     * boot would wait for it to end. Empty when it may.
     */
    public static Optional<String> refusal(EmulatorInstance instance) {
        if (referenceOf(instance).isEmpty() || !EmulatorLiveness.running(instance)) return Optional.empty();
        return Optional.of(instance.name() + " runs: an install on the reference device boots it writable, which "
                + "needs every copy of it stopped. Stop it, then install again.");
    }

    /** What the caller does on the writable boot. */
    @FunctionalInterface
    public interface Install {
        /** Installs or updates the game on {@code writable}, running; whether there is something to save. */
        boolean onto(EmulatorInstance writable);
    }

    /** How a game layer's save went. */
    public sealed interface Outcome permits Saved, Unchanged, Failed {}

    /** The game layer {@code snapshot} is saved; {@code dropped} names the game's older layers deleted with it. */
    public record Saved(String snapshot, long versionCode, List<String> dropped) implements Outcome {
        public Saved {
            dropped = List.copyOf(dropped);
        }
    }

    /** The install had nothing to save: up to date, or it failed and said why itself. */
    public record Unchanged() implements Outcome {}

    /** No layer was saved, and why. */
    public record Failed(String why) implements Outcome {}

    /**
     * Installs {@code file} on {@code instance}: plainly on any device, and on a reference as a game layer
     * ({@link #game}), so the game outlives the read-only copy it was asked on.
     */
    public static EmulatorInstall.Result fromFile(EmulatorInstance instance, Path file, Consumer<String> progress) {
        Optional<ReferenceDevice> reference = referenceOf(instance);
        if (reference.isEmpty()) return EmulatorInstall.fromFile(instance, file, progress);
        Optional<String> refused = refusal(instance);
        if (refused.isPresent()) return new EmulatorInstall.Result(false, null, null, refused.get());
        String packageName;
        try (ApkFile apk = ApkFile.open(file)) {
            packageName = apk.packageName();
        } catch (IOException e) {
            return new EmulatorInstall.Result(false, null, null, e.getMessage());
        }
        EmulatorInstall.Result[] done = new EmulatorInstall.Result[1];
        Consumer<String> say = progress == null ? line -> {} : progress;
        Outcome saved = game(reference.get(), packageName, writable -> {
            done[0] = EmulatorInstall.fromFile(writable, file, progress);
            return done[0].ok();
        }, say);
        return switch (saved) {
            case Saved layer -> new EmulatorInstall.Result(true, done[0].packageName(), done[0].name(),
                    done[0].message() + " The reference device keeps it as " + layer.snapshot() + ".");
            case Unchanged unchanged -> done[0];
            case Failed(String why) -> new EmulatorInstall.Result(false, packageName, null,
                    done[0] != null && !done[0].ok() ? done[0].message() : why);
        };
    }

    /**
     * Boots {@code recipe} writable from {@code packageName}'s newest layer, or the reference when it has none, once no
     * run uses the AVD; lets {@code install} put the game on it; and saves {@code game-<package>-<versionCode>} when it
     * did and the device is still the reference, deleting the game's older layers.
     */
    public static Outcome game(ReferenceDevice recipe, String packageName, Install install,
                               Consumer<String> progress) {
        List<String> said = new ArrayList<>();
        Optional<Tools> pinned = ReferenceBoot.pinned(recipe, line -> {
            said.add(line);
            progress.accept(line);
        });
        if (pinned.isEmpty()) {
            return new Failed(said.isEmpty() ? "The reference device's tools are missing" : said.getLast());
        }
        Tools tools = pinned.get();
        return game(recipe, packageName, install, progress, tools.sdk(), tools.emulator(), tools.adb(),
                tools.avdHome(), Host.REAL, Fleet.REAL);
    }

    static Outcome game(ReferenceDevice recipe, String packageName, Install install, Consumer<String> progress,
                        Path sdk, Path emulator, Path adb, Path avdHome, Host host, Fleet fleet) {
        Objects.requireNonNull(progress, "progress");
        // The name reaches a device shell (dumpsys) and a snapshot's folder: only a real package name passes.
        if (packageName == null || !PlayStoreSearch.PACKAGE.matcher(packageName).matches()) {
            return failed("Not an Android package name: " + packageName);
        }
        if (!ReferenceBuild.isBuilt(recipe, avdHome)) {
            return failed("The reference device " + recipe.displayName() + " is not built yet: start it once, then "
                    + "install the game");
        }
        try {
            // Waited out before the lock, so the runs booting meanwhile are not held up for the whole wait.
            Optional<String> busy = awaitIdle(recipe, progress, host, fleet);
            if (busy.isPresent()) return failed(busy.get());
            ReferenceBoot.AVD.writeLock().lockInterruptibly();
            try {
                // A copy may have started between the wait and the lock: looked at again, refused rather than waited.
                Set<Integer> started = fleet.running(recipe.avdName());
                if (!started.isEmpty()) {
                    return failed("A copy of the reference device " + recipe.displayName() + " started meanwhile: "
                            + "stop it, then install again");
                }
                OptionalInt reserved = fleet.reservePort();
                if (reserved.isEmpty()) return failed("No free emulator port for the reference device");
                try {
                    return onWritable(recipe, packageName, install, progress, avdHome, host,
                            new Tools(sdk, null, null, emulator, adb, avdHome, reserved.getAsInt(),
                                    EmulatorGrpc.portFor(reserved.getAsInt())));
                } finally {
                    fleet.release(reserved.getAsInt());
                }
            } finally {
                ReferenceBoot.AVD.writeLock().unlock();
            }
        } catch (IOException e) {
            return failed("The reference device did not boot to install " + packageName + ": " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return failed("The install on the reference device was stopped");
        }
    }

    /** Waits until no copy of {@code recipe} runs; why not, when some still do after {@link #WAIT}. */
    private static Optional<String> awaitIdle(ReferenceDevice recipe, Consumer<String> progress, Host host,
                                              Fleet fleet) throws InterruptedException {
        long deadline = host.nanoTime() + WAIT.toNanos();
        boolean said = false;
        while (true) {
            Set<Integer> running = fleet.running(recipe.avdName());
            if (running.isEmpty()) return Optional.empty();
            String runs = running.size() == 1 ? "1 copy runs" : running.size() + " copies run";
            if (host.nanoTime() >= deadline) {
                return Optional.of("The reference device " + recipe.displayName() + " is still in use (" + runs
                        + "): stop its runs, then install again");
            }
            if (!said) {
                progress.accept(runs + " of the reference device " + recipe.displayName() + ": the game is installed "
                        + "once they end");
                said = true;
            }
            host.pause(POLL);
        }
    }

    /** The writable boot, the install, the check and the save; the emulator is stopped at the end whatever happened. */
    private static Outcome onWritable(ReferenceDevice recipe, String packageName, Install install,
                                      Consumer<String> progress, Path avdHome, Host host, Tools tools)
            throws IOException, InterruptedException {
        List<Long> kept = gameVersions(avdHome, recipe, packageName);
        String base = kept.isEmpty() ? ReferenceBuild.SNAPSHOT : gameSnapshot(packageName, kept.getLast());
        progress.accept("Starting the reference device " + recipe.displayName() + " to install " + packageName + "…");
        Started started = host.start(writableCommand(tools.emulator(), recipe, base, tools.port()), tools.env());
        try {
            if (!ReferenceBuild.waitForBoot(tools, host, started, ReferenceBoot.BOOT)) {
                return failed(started.alive() ? "The reference device did not finish booting"
                        : "The emulator stopped while starting the reference device");
            }
            SnapshotState state = host.snapshot(tools.grpcPort(), base);
            if (state != SnapshotState.LOADED) {
                return failed("The reference device did not start from " + base + " (" + state.displayName()
                        + "): start it once to rebuild it, then install again");
            }
            if (!install.onto(AvdPlatform.instance(recipe.avdName(), tools.port(), EmulatorState.RUNNING,
                    tools.emulator(), tools.adb()))) {
                return new Unchanged();
            }
            Spawn.Completed dumped = host.run(READ, ReferenceBuild.shell(tools, "dumpsys package " + packageName));
            OptionalLong read = versionCode(dumped == null ? "" : dumped.output(), packageName);
            if (read.isEmpty()) return failed(packageName + " is not on the reference device after its install");
            long version = read.getAsLong();
            String why = switch (ReferenceBoot.check(recipe, base, tools, host)) {
                case ReferenceBoot.Up up -> null;
                case ReferenceBoot.Drifted(String drift) -> "the install changed the device: " + drift;
                case ReferenceBoot.Failed(String failure) -> failure;
            };
            if (why != null) return failed("The game layer of " + packageName + " was not kept: " + why);
            String snapshot = gameSnapshot(packageName, version);
            progress.accept("Saving " + snapshot + " on the reference device " + recipe.displayName() + "…");
            if (!host.save(tools.grpcPort(), snapshot)) {
                return failed("The emulator did not save the game layer " + snapshot);
            }
            // No run uses the AVD (awaitIdle), so the game's older layers go now; all but the one this boot started
            // from, which the emulator holds open: it goes at the next save, which starts from this one.
            List<String> dropped = kept.stream().filter(older -> older != version)
                    .map(older -> gameSnapshot(packageName, older)).filter(older -> !older.equals(base))
                    .filter(older -> host.delete(tools.grpcPort(), older)).toList();
            Diag.log("[Reference] saved " + snapshot + " on " + recipe.avdName()
                    + (dropped.isEmpty() ? "" : ", deleted " + String.join(", ", dropped)));
            return new Saved(snapshot, version, dropped);
        } finally {
            ReferenceBuild.kill(tools, host, started);
        }
    }

    /**
     * The command that starts {@code recipe} writable from {@code snapshot}, its window shown (Play may ask its user to
     * press Install), saving nothing on exit: the layer is saved by name through gRPC.
     */
    static List<String> writableCommand(Path emulator, ReferenceDevice recipe, String snapshot, int port) {
        return List.of(emulator.toString(), "-avd", recipe.avdName(), "-port", Integer.toString(port),
                "-grpc", Integer.toString(EmulatorGrpc.portFor(port)), "-gpu", recipe.gpu().id(), "-snapshot",
                snapshot, "-no-snapshot-save", "-no-boot-anim", "-no-audio");
    }

    private static Failed failed(String why) {
        Diag.log("[Reference] " + why);
        return new Failed(why);
    }
}
