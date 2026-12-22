// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Diag;
import com.botmaker.shared.emulator.AndroidSdk;
import com.botmaker.shared.emulator.ApkFile;
import com.botmaker.shared.emulator.EmulatorGrpc;
import com.botmaker.shared.emulator.EmulatorInstall;
import com.botmaker.shared.emulator.EmulatorInstance;
import com.botmaker.shared.emulator.EmulatorLiveness;
import com.botmaker.shared.emulator.PlatformId;
import com.botmaker.shared.emulator.PlayStoreSearch;
import com.botmaker.shared.emulator.reference.ReferenceBoot.Fleet;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Host;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The snapshots saved over a reference's own (2026-12-06): a game layer, {@code game-<package>-<versionCode>}, is the
 * reference with one game installed, so a run boots straight onto it, read-only like the reference
 * ({@link ReferenceBoot#boot(ReferenceDevice, String, Consumer)}).
 *
 * <p>A layer is saved by a writable boot of the AVD, a {@link WritableSession}, which the emulator allows only while no
 * other copy of it runs. Of the two ways the plan left open, waiting until no run uses the AVD or giving each layer an
 * AVD folder of its own, it waits: a copy of the folder is gigabytes per game, and an install is rare beside the runs.
 * The session waits until no copy runs, giving up after {@link #WAIT}, and holds {@link ReferenceBoot#AVD}'s write lock
 * while open; a live run is never stopped for it. The lock is this process's only: another process's copy starting in
 * between is seen by the emulator, not by this class. Since nothing runs on the AVD then, a game's older layers are
 * deleted as its new one is saved, all but the one the boot started from, which goes at the next save.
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

    /** The version code of {@code packageName}'s newest game layer on {@code recipe}; empty when the game is not on it. */
    public static OptionalLong newestGameVersion(ReferenceDevice recipe, String packageName) {
        List<Long> versions = gameVersions(AndroidSdk.avdHome(), recipe, packageName);
        return versions.isEmpty() ? OptionalLong.empty() : OptionalLong.of(versions.getLast());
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
     * ({@link #game}), so the game outlives the read-only copy it was asked on. {@code signer} as
     * {@link EmulatorInstall#fromFile} takes it.
     */
    public static EmulatorInstall.Result fromFile(EmulatorInstance instance, Path file, String signer,
                                                  Consumer<String> progress) {
        Optional<ReferenceDevice> reference = referenceOf(instance);
        if (reference.isEmpty()) return EmulatorInstall.fromFile(instance, file, signer, progress);
        Optional<String> refused = refusal(instance);
        if (refused.isPresent()) return new EmulatorInstall.Result(false, null, null, refused.get());
        String packageName;
        try (ApkFile apk = ApkFile.open(file)) {
            packageName = apk.packageName();
            // Refused before the writable boot it would otherwise wait for.
            Optional<String> wrong = EmulatorInstall.wrongSigner(apk, signer);
            if (wrong.isPresent()) return new EmulatorInstall.Result(false, packageName, null, wrong.get());
        } catch (IOException e) {
            return new EmulatorInstall.Result(false, null, null, e.getMessage());
        }
        EmulatorInstall.Result[] done = new EmulatorInstall.Result[1];
        Consumer<String> say = progress == null ? line -> {} : progress;
        Outcome saved = game(reference.get(), packageName, writable -> {
            done[0] = EmulatorInstall.fromFile(writable, file, signer, progress);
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
        // The newest layer as it is once the session holds the AVD: another save may have replaced it meanwhile.
        Supplier<String> base = () -> {
            List<Long> kept = gameVersions(avdHome, recipe, packageName);
            return kept.isEmpty() ? ReferenceBuild.SNAPSHOT : gameSnapshot(packageName, kept.getLast());
        };
        return switch (WritableSession.open(recipe, base, progress, sdk, emulator, adb, avdHome, host, fleet)) {
            case WritableSession.Refused(String why) -> new Failed(why);
            case WritableSession.Open(WritableSession session) -> installed(session, packageName, install);
        };
    }

    /** The install on the open session, then the save; the session is closed whatever happened. */
    private static Outcome installed(WritableSession session, String packageName, Install install) {
        try (session) {
            if (!install.onto(session.instance())) return new Unchanged();
            OptionalLong read = session.versionCode(packageName);
            if (read.isEmpty()) return failed(packageName + " is not on the reference device after its install");
            return session.save(packageName, read.getAsLong(), LayerRecord.bare());
        } catch (IOException e) {
            return failed("The reference device did not say which " + packageName + " it has: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return failed("The install on the reference device was stopped");
        }
    }

    /**
     * The command that starts {@code recipe} writable from {@code snapshot}, its window shown (Play may ask its user to
     * press Install), saving nothing on exit: the layer is saved by name through gRPC.
     */
    static List<String> writableCommand(Path emulator, ReferenceDevice recipe, String snapshot, int port) {
        List<String> command = new ArrayList<>(List.of(emulator.toString(), "-avd", recipe.avdName(),
                "-port", Integer.toString(port)));
        command.addAll(EmulatorGrpc.arguments(port));
        command.addAll(List.of("-gpu", recipe.gpu().id(), "-snapshot", snapshot, "-no-snapshot-save",
                "-no-boot-anim", "-no-audio"));
        return List.copyOf(command);
    }

    private static Failed failed(String why) {
        Diag.log("[Reference] " + why);
        return new Failed(why);
    }
}
