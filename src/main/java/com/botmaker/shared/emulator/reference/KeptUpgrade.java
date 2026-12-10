// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Diag;
import com.botmaker.shared.Spawn;
import com.botmaker.shared.emulator.AndroidSdk;
import com.botmaker.shared.emulator.AvdPlatform;
import com.botmaker.shared.emulator.EmulatorInstance;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Host;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Tools;
import com.botmaker.shared.emulator.reference.ReferenceDevice.GooglePlay;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * A running kept device moved in place to a newer version of its recipe (spec {@code 2026-12-08-kept-devices-design.md}
 * § Versions and upgrades): the frozen packages whose version went up between the two are pulled from a running copy of
 * the newer reference ({@code pm path}, {@code adb pull}) and installed over the kept device's ({@code adb install -r}),
 * the newer recipe's values set ({@link KeptRepair}), then the newer reference's fingerprint and the version it is on
 * recorded in its folder. Nothing is wiped: its accounts, games and their data stay. A newer version on another system
 * image or renderer, or an older one, is refused; a failed step leaves the recorded version as it was.
 */
public final class KeptUpgrade {

    /** The WebView package {@link #behind} names, the copy's own provider looked up when pulled. */
    static final String WEBVIEW = "webview";

    private KeptUpgrade() {}

    /** How an upgrade ended. */
    public sealed interface Upgrade permits Upgrade.Same, Upgrade.Done, Upgrade.Refused {
        /** The device is on that version already: nothing was done. */
        record Same() implements Upgrade {}

        /** {@code device} is on the newer version now, as its origin says. */
        record Done(KeptDevice device) implements Upgrade {}

        /** The device stays on its version; {@code why} is for a person. */
        record Refused(String why) implements Upgrade {}
    }

    /**
     * Moves {@code device}, which runs, to {@code wanted}, its recipe's newer version drawn by its renderer, saying
     * each step to {@code progress}. A copy of {@code wanted} is booted only when a package must be pulled from it, and
     * stopped after. Waits for the drift repair after the device's start first ({@link ReferenceBoot#awaitRepair});
     * the caller starts no run on the device meanwhile, since an install restarts what uses the package.
     */
    public static Upgrade to(KeptDevice device, ReferenceDevice wanted, Consumer<String> progress) {
        Optional<ReferenceDevice> now = device.recipe();
        if (now.isEmpty()) {
            return new Upgrade.Refused(device.shownName() + " is on " + device.reference() + " v" + device.on()
                    + ", which this BotMaker does not know");
        }
        Optional<Upgrade> settled = settled(device, now.get(), wanted);
        if (settled.isPresent()) return settled.get();
        // One upgrade of a device at a time: two would share its folder of pulled packages.
        if (!UPGRADING.add(device.avd())) {
            return new Upgrade.Refused(device.shownName() + " is being upgraded already");
        }
        try {
            ReferenceBoot.awaitRepair(device.avd());
            if (ReferenceBoot.poweringOff(device.avd())) {
                return new Upgrade.Refused(device.shownName() + " is powering off: it is upgraded once started again");
            }
            Set<Integer> ports = ReferenceBoot.Fleet.REAL.running(device.avd());
            if (ports.isEmpty()) {
                return new Upgrade.Refused(device.shownName() + " does not run: it is upgraded once started");
            }
            Optional<Tools> tools = ReferenceBoot.pinned(now.get(), progress);
            if (tools.isEmpty()) {
                return new Upgrade.Refused(device.shownName() + " was not upgraded: no emulator tools");
            }
            Tools kept = tools.get().onPort(ports.iterator().next());
            return to(device, now.get(), wanted, kept, KeptUpgrade::bootCopy, AndroidSdk.avdHome(), Host.REAL,
                    progress);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Upgrade.Refused(device.shownName() + " was not upgraded: stopped");
        } finally {
            UPGRADING.remove(device.avd());
        }
    }

    /**
     * {@link #to(KeptDevice, ReferenceDevice, Consumer)} of the device {@code kept} reaches, on recipe {@code now},
     * a copy of {@code wanted} had from {@code copies} when a package must be pulled.
     */
    static Upgrade to(KeptDevice device, ReferenceDevice now, ReferenceDevice wanted, Tools kept, Copies copies,
                      Path avdHome, Host host, Consumer<String> progress) {
        Optional<Upgrade> settled = settled(device, now, wanted);
        if (settled.isPresent()) return settled.get();
        String from = device.shownName() + " (" + now.displayName() + " to " + wanted.displayName() + ")";
        try {
            Optional<Fingerprint> built = host.read(ReferenceBuild.avdFolder(avdHome, wanted)
                    .resolve(ReferenceBuild.FINGERPRINT_FILE)).flatMap(Fingerprint::fromJson);
            if (built.isEmpty()) {
                return new Upgrade.Refused(from + " was not upgraded: the reference " + wanted.displayName()
                        + " has no fingerprint; build it again");
            }
            Spawn.Completed read = host.run(READ, ReferenceBuild.shell(kept, Fingerprint.readScript(wanted)));
            if (read == null || !read.ok()) {
                return new Upgrade.Refused(from + " was not upgraded: its versions were not read: "
                        + ReferenceBuild.said(read));
            }
            List<Frozen> behind = behind(Fingerprint.parse(wanted, read.output()), built.get());
            if (!behind.isEmpty()) {
                Optional<String> failed = installed(behind, wanted, kept, copies,
                        avdHome.resolve(UPGRADE + device.avd()), host, progress);
                if (failed.isPresent()) return new Upgrade.Refused(from + " was not upgraded: " + failed.get());
            }
            KeptRepair.Repaired repaired = KeptRepair.repair(wanted, kept, host, built);
            repaired.lines().forEach(line -> progress.accept(device.shownName() + ": " + line));

            KeptDevice upgraded = recorded(device, wanted, built.get(), avdHome, host);
            Diag.log("[Kept] " + device.avd() + " upgraded to " + wanted.displayName());
            progress.accept(device.shownName() + " is on " + wanted.displayName());
            return new Upgrade.Done(upgraded);
        } catch (IOException | RuntimeException failed) {
            return new Upgrade.Refused(from + " was not upgraded: " + failed.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Upgrade.Refused(from + " was not upgraded: stopped");
        }
    }

    /** A running copy of the newer reference, and how it is stopped. */
    record Copy(Tools tools, Runnable stop) {}

    /** Where a copy of a reference comes from, saying its boot to the progress given. */
    interface Copies extends BiFunction<ReferenceDevice, Consumer<String>, Optional<Copy>> {}

    /** A frozen package, the version the device has and the reference's. */
    private record Frozen(String what, String pkg, String has, String wanted) {}

    /** The answer that needs no device: the same version, or a refusal; empty when the upgrade can go on. */
    private static Optional<Upgrade> settled(KeptDevice device, ReferenceDevice now, ReferenceDevice wanted) {
        String name = device.shownName();
        if (!wanted.id().equals(device.reference())) {
            return Optional.of(new Upgrade.Refused(name + " is a copy of " + device.reference() + ", not of "
                    + wanted.id() + ": make a kept device of " + wanted.displayName()));
        }
        if (wanted.gpu() != device.renderer()) {
            return Optional.of(new Upgrade.Refused(name + " draws " + device.renderer().id() + ", "
                    + wanted.displayName() + " " + wanted.gpu().id() + ": make a kept device of "
                    + wanted.displayName()));
        }
        if (wanted.version() == device.on()) return Optional.of(new Upgrade.Same());
        if (wanted.version() < device.on()) {
            return Optional.of(new Upgrade.Refused(name + " is on " + now.displayName() + ", newer than "
                    + wanted.displayName() + ": a kept device never goes down a version"));
        }
        if (!wanted.images().equals(now.images())) {
            return Optional.of(new Upgrade.Refused(name + " cannot be moved in place to " + wanted.displayName()
                    + ", whose system image is another: make a kept device of it"));
        }
        // The data disk was formatted at its cap when the device was made and never grows: moved, it would claim a
        // disk it does not have.
        if (wanted.dataDiskGb() != now.dataDiskGb()) {
            return Optional.of(new Upgrade.Refused(name + " cannot be moved in place to " + wanted.displayName()
                    + ", whose data disk is another size: make a kept device of it"));
        }
        return Optional.empty();
    }

    /** The frozen packages the device has older than the reference, or unread. */
    private static List<Frozen> behind(Fingerprint found, Fingerprint built) {
        List<Frozen> all = List.of(
                new Frozen("Play services", Fingerprint.GMS, found.playServices(), built.playServices()),
                new Frozen("the Play Store", Fingerprint.VENDING, found.playStore(), built.playStore()),
                new Frozen("WebView", WEBVIEW, found.webView(), built.webView()));
        return all.stream().filter(f -> !f.wanted().equals(Fingerprint.UNREAD))
                .filter(f -> f.has().equals(Fingerprint.UNREAD) || GooglePlay.newer(f.wanted(), f.has()))
                .toList();
    }

    /**
     * Each of {@code behind} pulled from a copy of {@code wanted} into {@code into}, every one before the first
     * install, so a pull that fails changes nothing; then installed. Why one failed, naming what was installed already.
     */
    private static Optional<String> installed(List<Frozen> behind, ReferenceDevice wanted, Tools kept, Copies copies,
                                              Path into, Host host, Consumer<String> progress)
            throws IOException, InterruptedException {
        progress.accept("Starting a copy of " + wanted.displayName() + " to take its newer packages from");
        Optional<Copy> copy = copies.apply(wanted, progress);
        if (copy.isEmpty()) return Optional.of("no copy of " + wanted.displayName() + " started");
        try {
            removeTree(into);
            Map<Frozen, List<String>> pulled = new LinkedHashMap<>();
            for (Frozen each : behind) {
                pulled.put(each, pulled(each, copy.get().tools(), Files.createDirectories(
                        into.resolve(each.what().replace(' ', '-'))), host));
            }
            List<String> done = new ArrayList<>();
            for (Map.Entry<Frozen, List<String>> each : pulled.entrySet()) {
                Frozen frozen = each.getKey();
                progress.accept("Installing " + frozen.what() + " " + GooglePlay.versionOf(frozen.wanted())
                        + " over " + GooglePlay.versionOf(frozen.has()));
                List<String> args = new ArrayList<>(List.of(each.getValue().size() == 1 ? "install"
                        : "install-multiple", "-r"));
                args.addAll(each.getValue());
                Spawn.Completed ran = host.run(INSTALL, ReferenceBuild.adb(kept, args.toArray(String[]::new)));
                // adb install says Failure on its output with exit 0 on some builds.
                if (ran == null || !ran.ok() || ran.output().contains("Failure")) {
                    return Optional.of(frozen.what() + " was not installed: " + ReferenceBuild.said(ran)
                            + (done.isEmpty() ? "" : "; installed already: " + String.join(", ", done)));
                }
                done.add(frozen.what() + " " + GooglePlay.versionOf(frozen.wanted()));
            }
            return Optional.empty();
        } finally {
            copy.get().stop().run();
            try {
                removeTree(into);
            } catch (IOException left) {
                Diag.log("[Kept] the pulled packages in " + into + " were not removed: " + left.getMessage());
            }
        }
    }

    /** {@code each}'s files on the copy pulled into {@code into}; their paths here. Throws when one is not. */
    private static List<String> pulled(Frozen each, Tools copy, Path into, Host host)
            throws IOException, InterruptedException {
        String pkg = each.pkg().equals(WEBVIEW) ? webViewOf(copy, host) : each.pkg();
        Spawn.Completed paths = host.run(SHORT, ReferenceBuild.shell(copy, "pm path " + pkg));
        List<String> remote = paths == null || !paths.ok() ? List.of() : paths.output().lines().map(String::strip)
                .filter(line -> line.startsWith("package:")).map(line -> line.substring("package:".length()))
                .toList();
        if (remote.isEmpty()) {
            throw new IOException(each.what() + " (" + pkg + ") was not found on the copy: "
                    + ReferenceBuild.said(paths));
        }
        List<String> local = new ArrayList<>();
        for (String apk : remote) {
            Path file = into.resolve(apk.substring(apk.lastIndexOf('/') + 1));
            Spawn.Completed done = host.run(PULL, ReferenceBuild.adb(copy, "pull", apk, file.toString()));
            if (done == null || !done.ok()) {
                throw new IOException(each.what() + " was not pulled from the copy: " + ReferenceBuild.said(done));
            }
            local.add(file.toString());
        }
        return local;
    }

    /** The package of the copy's WebView provider, as {@code dumpsys webviewupdate} names it. */
    private static String webViewOf(Tools copy, Host host) throws IOException, InterruptedException {
        Spawn.Completed said = host.run(SHORT, ReferenceBuild.shell(copy,
                "dumpsys webviewupdate | grep 'Current WebView package'"));
        String line = said == null || !said.ok() ? "" : said.output().strip();
        int open = line.lastIndexOf('(');
        int comma = line.indexOf(',', Math.max(open, 0));
        if (open < 0 || comma < 0) {
            throw new IOException("WebView's package was not read on the copy: " + ReferenceBuild.said(said));
        }
        return line.substring(open + 1, comma).strip();
    }

    /**
     * {@code device} recorded on {@code wanted}: its fingerprint, then its origin, the old fingerprint written back
     * when the origin is not, so the folder never says two versions.
     */
    private static KeptDevice recorded(KeptDevice device, ReferenceDevice wanted, Fingerprint built, Path avdHome,
                                       Host host) throws IOException {
        Path folder = device.folder(avdHome);
        Path fingerprint = folder.resolve(ReferenceBuild.FINGERPRINT_FILE);
        Optional<String> before = host.read(fingerprint);
        host.write(fingerprint, built.toJson());
        KeptDevice upgraded = new KeptDevice(device.avd(), device.number(), device.reference(), device.version(),
                device.renderer(), device.made(), wanted.version());
        try {
            host.write(folder.resolve(KeptDevices.ORIGIN), upgraded.toJson());
        } catch (IOException notWritten) {
            if (before.isPresent()) host.write(fingerprint, before.get());
            throw notWritten;
        }
        return upgraded;
    }

    /** A copy of {@code wanted} booted on this PC ({@link ReferenceBoot#boot}), stopped by its own stop command. */
    private static Optional<Copy> bootCopy(ReferenceDevice wanted, Consumer<String> progress) {
        // The tools first: a copy booted is never left without the way to reach it.
        Optional<Tools> tools = ReferenceBoot.pinned(wanted, progress);
        if (tools.isEmpty()) return Optional.empty();
        Optional<EmulatorInstance> booted = ReferenceBoot.boot(wanted, progress);
        if (booted.isEmpty()) return Optional.empty();
        Runnable stop = () -> stopCopy(booted.get(), wanted);
        int port = AvdPlatform.serialPort(booted.get().endpoint());
        if (port < 0) {
            stop.run();
            return Optional.empty();
        }
        return Optional.of(new Copy(tools.get().onPort(port), stop));
    }

    private static void stopCopy(EmulatorInstance copy, ReferenceDevice wanted) {
        if (copy.stopCommand().isEmpty()) return;
        try {
            Host.REAL.run(SHORT, copy.stopCommand());
        } catch (IOException notStopped) {
            Diag.log("[Kept] the copy of " + wanted.displayName() + " was not stopped: " + notStopped.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void removeTree(Path folder) throws IOException {
        if (!Files.exists(folder)) return;
        try (Stream<Path> walk = Files.walk(folder)) {
            for (Path each : walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(each);
        }
    }

    /** The kept devices being upgraded now, by AVD. */
    private static final Set<String> UPGRADING = ConcurrentHashMap.newKeySet();
    /** Where the pulled packages wait, in the AVD home, by kept device. */
    static final String UPGRADE = ".kept-upgrade-";
    private static final Duration READ = Duration.ofMinutes(1);
    private static final Duration SHORT = Duration.ofSeconds(30);
    private static final Duration PULL = Duration.ofMinutes(5);
    private static final Duration INSTALL = Duration.ofMinutes(10);
}
