// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Diag;
import com.botmaker.shared.Spawn;
import com.botmaker.shared.emulator.AndroidSdk;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Host;
import com.botmaker.shared.platform.Os;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Makes, lists and deletes this PC's {@link KeptDevice kept devices} (2026-12-08, spec
 * {@code 2026-12-08-kept-devices-design.md}): a built reference AVD's folder copied, its snapshots left out, into a
 * folder of its own beside it, every path in its ini files rewritten to that folder. The copy is made into a
 * temporary folder ({@link #TEMP}) and renamed when whole, so a half copy never lists; the next make removes it.
 */
public final class KeptDevices {

    /** A kept device's origin in its own folder; a folder without it is not one. */
    public static final String ORIGIN = "botmaker-kept.json";
    /** What a copy not yet whole is named, in the AVD home. */
    static final String TEMP = ".kept-tmp-";
    /**
     * What a kept device does not copy: the reference's snapshots (a kept device boots cold), the running emulator's
     * locks and the files each boot writes afresh.
     */
    static final Set<String> LEFT_OUT = Set.of("snapshots", "multiinstance.lock", "tmpAdbCmds", "read-snapshot.txt",
            "snapshot.trace", "bootcompleted.ini", "hardware-qemu.ini", "emu-launch-params.txt");
    /** A copy of several gigabytes, even without reflinks. */
    private static final Duration COPY = Duration.ofMinutes(30);

    private KeptDevices() {}

    /** How a make ended. */
    public sealed interface Made permits Made.Done, Made.Refused {
        /** {@code device} is made and lists. */
        record Done(KeptDevice device) implements Made {}

        /** Nothing was made; {@code why} is for a person. */
        record Refused(String why) implements Made {}
    }

    /** Every kept device of this PC. */
    public static List<KeptDevice> list() {
        return list(AndroidSdk.avdHome());
    }

    /** Every kept device in {@code avdHome}, by reference and number. */
    public static List<KeptDevice> list(Path avdHome) {
        if (!Files.isDirectory(avdHome)) return List.of();
        try (Stream<Path> folders = Files.list(avdHome)) {
            return folders.filter(Files::isDirectory)
                    .map(folder -> read(folder).filter(kept -> folder.equals(kept.folder(avdHome))))
                    .flatMap(Optional::stream)
                    .sorted(Comparator.comparing(KeptDevice::referenceAvd).thenComparingInt(KeptDevice::number))
                    .toList();
        } catch (IOException unread) {
            Diag.log("[Kept] the AVD home was not listed: " + unread.getMessage());
            return List.of();
        }
    }

    /** Whether {@code device} runs now. It asks adb, so never on a UI thread. */
    public static boolean running(KeptDevice device) {
        return !ReferenceBoot.Fleet.REAL.running(device.avd()).isEmpty();
    }

    /**
     * The bytes {@code device}'s folder holds, a reflinked block counted whole: the most it takes on disk; 0 when it
     * was not read. Blocks written, never a file's length: a v2 device's data disk is a sparse file whose length is its
     * 512 GB cap (spec {@code 2026-12-10-reference-data-disk-design.md}).
     */
    public static long diskUse(KeptDevice device) {
        return diskUse(device.folder(AndroidSdk.avdHome()));
    }

    static long diskUse(Path folder) {
        if (!Files.isDirectory(folder)) return 0;
        OptionalLong written = writtenBytes(folder);
        return written.isPresent() ? written.getAsLong() : lengths(folder);
    }

    /** {@code du}'s count of the blocks {@code folder} holds; empty on Windows or when it did not answer. */
    private static OptionalLong writtenBytes(Path folder) {
        if (Os.current().isWindows()) return OptionalLong.empty();
        try {
            Spawn.Completed du = Spawn.run(Duration.ofSeconds(10), "du", "-sk", folder.toString());
            String kb = du.output().strip().split("\\s+", 2)[0];
            return du.ok() && kb.matches("\\d+") ? OptionalLong.of(Long.parseLong(kb) * 1024) : OptionalLong.empty();
        } catch (IOException unread) {
            return OptionalLong.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return OptionalLong.empty();
        }
    }

    /** The lengths of every file of {@code folder}: on Windows, where a copy is not sparse anyway. */
    private static long lengths(Path folder) {
        try (Stream<Path> walk = Files.walk(folder)) {
            return walk.filter(Files::isRegularFile).mapToLong(file -> {
                try {
                    return Files.size(file);
                } catch (IOException gone) {
                    return 0;
                }
            }).sum();
        } catch (IOException | UncheckedIOException unread) {
            return 0;
        }
    }

    /** The kept device whose AVD is {@code avd}; empty for any other AVD. */
    public static Optional<KeptDevice> keptOf(String avd) {
        return keptOf(AndroidSdk.avdHome(), avd);
    }

    static Optional<KeptDevice> keptOf(Path avdHome, String avd) {
        // Asked for every AVD listed: only one named as a kept device has its folder read.
        if (!avd.contains(KeptDevice.KEPT)) return Optional.empty();
        Path folder = avdHome.resolve(avd + ".avd");
        return read(folder).filter(kept -> kept.avd().equals(avd));
    }

    /**
     * Makes a kept device of {@code recipe}, its memory and cores this PC's {@code pc}, saying each step to
     * {@code progress}. Refused while the reference is not built or a copy of it runs: its disks must be at rest.
     */
    public static Made make(ReferenceDevice recipe, PcSettings pc, Consumer<String> progress) {
        return make(recipe, pc, AndroidSdk.avdHome(), Host.REAL, ReferenceBoot.Fleet.REAL, progress);
    }

    static Made make(ReferenceDevice recipe, PcSettings pc, Path avdHome, Host host, ReferenceBoot.Fleet fleet,
                     Consumer<String> progress) {
        // The write lock: no copy of the reference boots while its folder is read, and two makes pick two numbers.
        try {
            ReferenceBoot.AVD.writeLock().lockInterruptibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Made.Refused("Stopped before a kept device of " + recipe.displayName() + " was made");
        }
        try {
            if (!ReferenceBuild.isBuilt(recipe, avdHome)) {
                return new Made.Refused("The reference device " + recipe.displayName()
                        + " is not built on this PC: build it first");
            }
            if (!fleet.running(recipe.avdName()).isEmpty()) {
                return new Made.Refused("The reference device " + recipe.displayName()
                        + " is in use (copies of it run): a kept device is made once none does");
            }
            Path temp = null;
            try {
                removeHalfCopies(avdHome);
                int number = freeNumber(avdHome, recipe.avdName());
                String name = KeptDevice.name(recipe.avdName(), number);
                KeptDevice device = new KeptDevice(name, number, recipe.id(), recipe.version(), recipe.gpu(),
                        Instant.now(), recipe.version());
                temp = avdHome.resolve(TEMP + name);
                return copied(recipe, pc, avdHome, host, device, temp, progress);
            } catch (IOException | InterruptedException failed) {
                if (failed instanceof InterruptedException) Thread.currentThread().interrupt();
                if (temp != null) removeQuietly(temp);
                return new Made.Refused("The kept device was not made: " + failed.getMessage());
            }
        } finally {
            ReferenceBoot.AVD.writeLock().unlock();
        }
    }

    private static Made copied(ReferenceDevice recipe, PcSettings pc, Path avdHome, Host host, KeptDevice device,
                               Path temp, Consumer<String> progress) throws IOException, InterruptedException {
        Path reference = ReferenceBuild.avdFolder(avdHome, recipe);
        Path folder = device.folder(avdHome);
        Files.createDirectories(temp);
        List<Path> entries;
        try (Stream<Path> listed = Files.list(reference)) {
            entries = listed.filter(path -> !leftOut(path.getFileName().toString())).sorted().toList();
        }
        progress.accept("Copying " + recipe.displayName() + " into " + device.shownName());
        Optional<List<String>> command = copyCommand(Os.current(), entries, temp);
        if (command.isPresent()) {
            Spawn.Completed done = host.run(COPY, command.get());
            if (done == null || !done.ok()) {
                removeQuietly(temp);
                return new Made.Refused("The reference was not copied: " + ReferenceBuild.said(done));
            }
        } else {
            for (Path entry : entries) copyTree(entry, temp.resolve(entry.getFileName().toString()));
        }
        String from = recipe.avdName() + ".avd";
        String to = device.avd() + ".avd";
        try (Stream<Path> files = Files.list(temp)) {
            for (Path ini : files.filter(path -> path.getFileName().toString().endsWith(".ini")).toList()) {
                String text = host.read(ini).orElse("").replace(from, to);
                if (ini.getFileName().toString().equals("config.ini")) {
                    text = ReferenceBuild.merged(text, List.of("AvdId=" + device.avd(),
                            "avd.ini.displayname=" + device.avd(), "hw.ramSize=" + pc.ramMb(recipe),
                            "hw.cpu.ncore=" + pc.cores(recipe)));
                }
                host.write(ini, text);
            }
        }
        host.write(temp.resolve(ORIGIN), device.toJson());
        String ini = host.read(avdHome.resolve(recipe.avdName() + ".ini"))
                .map(text -> text.replace(from, to))
                .orElse(String.join("\n", "avd.ini.encoding=UTF-8", "path=" + folder, "path.rel=avd/" + to) + "\n");
        Files.move(temp, folder, StandardCopyOption.ATOMIC_MOVE);
        try {
            host.write(avdHome.resolve(device.avd() + ".ini"), ini);
        } catch (IOException unwritten) {
            removeQuietly(folder);
            throw unwritten;
        }
        Diag.log("[Kept] made " + device.avd() + " from " + recipe.avdName());
        progress.accept(device.shownName() + " of " + recipe.displayName() + " is made");
        return new Made.Done(device);
    }

    /**
     * Deletes {@code device}, its folder and its ini, the user's own ask; empty when it is gone, else why not. Refused
     * while it runs.
     */
    public static Optional<String> delete(KeptDevice device) {
        return delete(device, AndroidSdk.avdHome(), ReferenceBoot.Fleet.REAL);
    }

    static Optional<String> delete(KeptDevice device, Path avdHome, ReferenceBoot.Fleet fleet) {
        // The write lock: no boot starts it between the check and the delete.
        try {
            ReferenceBoot.AVD.writeLock().lockInterruptibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.of(device.shownName() + " was not deleted: stopped");
        }
        try {
            if (!fleet.running(device.avd()).isEmpty()) {
                return Optional.of(device.shownName() + " runs: it is deleted once its run ends");
            }
            // Its origin first: a delete stopped halfway leaves a folder that no longer lists, not a broken device.
            Path folder = device.folder(avdHome);
            Files.deleteIfExists(folder.resolve(ORIGIN));
            removeTree(folder);
            Files.deleteIfExists(avdHome.resolve(device.avd() + ".ini"));
            Diag.log("[Kept] deleted " + device.avd());
            return Optional.empty();
        } catch (IOException failed) {
            return Optional.of(device.shownName() + " was not deleted whole: " + failed.getMessage());
        } finally {
            ReferenceBoot.AVD.writeLock().unlock();
        }
    }

    /**
     * The command that copies {@code entries} into {@code into}, sharing their blocks where the file system can;
     * empty on Windows, where the copy is done file by file.
     */
    static Optional<List<String>> copyCommand(Os os, List<Path> entries, Path into) {
        List<String> command = new ArrayList<>();
        if (os.isLinux()) command.addAll(List.of("cp", "-a", "--reflink=auto"));
        else if (os.isMac()) command.addAll(List.of("cp", "-c", "-R", "-p"));
        else return Optional.empty();
        entries.forEach(entry -> command.add(entry.toString()));
        command.add(into.toString());
        return Optional.of(List.copyOf(command));
    }

    private static boolean leftOut(String name) {
        return LEFT_OUT.contains(name) || name.endsWith(".lock");
    }

    private static Optional<KeptDevice> read(Path folder) {
        Path origin = folder.resolve(ORIGIN);
        if (!Files.isRegularFile(origin)) return Optional.empty();
        try {
            return KeptDevice.fromJson(Files.readString(origin));
        } catch (IOException unread) {
            return Optional.empty();
        }
    }

    /** The lowest number no folder or ini of a kept device of {@code referenceAvd} holds. */
    private static int freeNumber(Path avdHome, String referenceAvd) throws IOException {
        List<Integer> taken;
        try (Stream<Path> listed = Files.list(avdHome)) {
            taken = listed.map(path -> path.getFileName().toString())
                    .map(name -> name.endsWith(".avd") || name.endsWith(".ini")
                            ? name.substring(0, name.length() - 4) : name)
                    .map(name -> KeptDevice.numberOf(name, referenceAvd))
                    .filter(OptionalInt::isPresent).map(OptionalInt::getAsInt).toList();
        }
        int number = 1;
        while (taken.contains(number)) number++;
        return number;
    }

    /** Copies a make left half done: a crash, a full disk. */
    private static void removeHalfCopies(Path avdHome) throws IOException {
        try (Stream<Path> listed = Files.list(avdHome)) {
            for (Path half : listed.filter(path -> path.getFileName().toString().startsWith(TEMP)).toList()) {
                Diag.log("[Kept] removing a half copy, " + half.getFileName());
                removeQuietly(half);
            }
        }
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> walk = Files.walk(from)) {
            for (Path path : walk.toList()) {
                Path target = to.resolve(from.relativize(path).toString());
                if (Files.isDirectory(path)) Files.createDirectories(target);
                else Files.copy(path, target, StandardCopyOption.COPY_ATTRIBUTES);
            }
        }
    }

    private static void removeTree(Path folder) throws IOException {
        if (!Files.exists(folder)) return;
        try (Stream<Path> walk = Files.walk(folder)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }

    private static void removeQuietly(Path folder) {
        try {
            removeTree(folder);
        } catch (IOException left) {
            Diag.log("[Kept] " + folder.getFileName() + " was not removed: " + left.getMessage());
        }
    }
}
