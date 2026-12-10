// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.stream.Stream;

/**
 * The free space of the disk that holds this PC's AVDs, read before an instance starts (spec
 * {@code 2026-12-10-reference-data-disk-design.md}). A device's data disk is sparse and capped far above what one uses,
 * so the caps of every instance add up to more than the host has: the host fills before any device does, and a start
 * is refused while it is nearly full, naming the instances that hold the most.
 */
public final class HostDisk {

    /** Below this a start is refused: Android and the emulator need room to boot and write. */
    static final long FULL_BELOW = 10L << 30;
    /** Below this a start goes on, said. */
    static final long LOW_BELOW = 50L << 30;
    /**
     * The emulator creates a data disk only with this many times its size free, sparse though it is (seen 2026-12-10:
     * "Not enough space to create userdata partition", 2.4 TB asked for a 2 TB disk).
     */
    static final double CREATE_FACTOR = 1.2;
    /** The smallest data disk a build falls back to on a PC short of space. */
    static final int SMALLEST_DATA_DISK_GB = 32;
    /** How many of the heaviest instances a message names. */
    private static final int NAMED = 3;

    private HostDisk() {}

    /** How much room the host has, and who holds the most. */
    public sealed interface Room permits Roomy, Low, Full {
        /** What a person reads; empty when there is room. */
        String words();
    }

    /** Room enough. */
    public record Roomy() implements Room {
        @Override
        public String words() {
            return "";
        }
    }

    /** Little room left: a start goes on, said. */
    public record Low(long freeBytes, List<Instance> heaviest) implements Room {
        public Low {
            heaviest = List.copyOf(heaviest);
        }

        @Override
        public String words() {
            return "This PC's disk has " + gb(freeBytes) + " free" + held(heaviest)
                    + ". Free some space before it fills: a device then stops saving.";
        }
    }

    /** No room: a start is refused. */
    public record Full(long freeBytes, List<Instance> heaviest) implements Room {
        public Full {
            heaviest = List.copyOf(heaviest);
        }

        @Override
        public String words() {
            return "This PC's disk has only " + gb(freeBytes) + " free, so no device starts" + held(heaviest)
                    + ". Delete a device or other files to make room; a device's own disk cannot grow, so a full one "
                    + "is replaced by another.";
        }
    }

    /** An AVD folder and the bytes its disks hold on the host. */
    public record Instance(String avd, long bytes) {}

    /** The room on the disk holding {@code avdHome}; {@link Roomy} when it cannot be read, never a throw. */
    public static Room check(Path avdHome) {
        OptionalLong free = free(avdHome);
        return free.isPresent() ? check(avdHome, free.getAsLong()) : new Roomy();
    }

    /** The usable bytes of the disk holding {@code avdHome}; empty when they cannot be read, never a throw. */
    static OptionalLong free(Path avdHome) {
        try {
            return OptionalLong.of(Files.getFileStore(Files.exists(avdHome) ? avdHome : avdHome.getParent())
                    .getUsableSpace());
        } catch (IOException | RuntimeException unread) {
            return OptionalLong.empty();
        }
    }

    /**
     * The data disk a build makes for a recipe that wants {@code wantedGb}, given {@code freeBytes} free: the wanted
     * size, else half of it, down to {@value #SMALLEST_DATA_DISK_GB} GB, the largest whose creation still leaves
     * {@link #FULL_BELOW} free; empty when even the smallest does not fit. The emulator's default (0) stays 0.
     */
    static OptionalInt dataDiskGb(int wantedGb, long freeBytes) {
        if (wantedGb == 0) return OptionalInt.of(0);
        int smallest = Math.min(wantedGb, SMALLEST_DATA_DISK_GB);
        for (int gb = wantedGb; ; gb = Math.max(gb / 2, smallest)) {
            if (freeBytes >= neededToCreate(gb)) return OptionalInt.of(gb);
            if (gb == smallest) return OptionalInt.empty();
        }
    }

    /** The free bytes a build of a {@code gb} data disk needs: the emulator's own demand, then room to boot. */
    static long neededToCreate(int gb) {
        return (long) (gb * CREATE_FACTOR * (1L << 30)) + FULL_BELOW;
    }

    /** Why a build with {@code freeBytes} free is refused: not even the smallest data disk fits. */
    static String tooFullToBuild(long freeBytes, int wantedGb) {
        int smallest = Math.min(wantedGb, SMALLEST_DATA_DISK_GB);
        return "This PC's disk has only " + gb(freeBytes) + " free; building a reference device needs "
                + gb(neededToCreate(smallest)) + " free, for its " + smallest + " GB data disk, which the emulator "
                + "makes only with that much room. Delete a device or other files, then build it again.";
    }

    /** The room given {@code freeBytes} free, the heaviest read from {@code avdHome}'s AVD folders. */
    static Room check(Path avdHome, long freeBytes) {
        if (freeBytes >= LOW_BELOW) return new Roomy();
        List<Instance> heaviest = heaviest(avdHome);
        return freeBytes < FULL_BELOW ? new Full(freeBytes, heaviest) : new Low(freeBytes, heaviest);
    }

    /**
     * The {@value #NAMED} AVD folders whose {@code .qcow2} files are largest, largest first. A qcow2 grows only by what
     * the device writes, so its size is what the device holds; a raw image beside it is sparse, its size its cap.
     */
    static List<Instance> heaviest(Path avdHome) {
        List<Instance> all = new ArrayList<>();
        try (Stream<Path> avds = Files.list(avdHome)) {
            for (Path avd : avds.filter(path -> path.getFileName().toString().endsWith(".avd")).toList()) {
                long bytes = qcow2Bytes(avd);
                String name = avd.getFileName().toString();
                if (bytes > 0) all.add(new Instance(name.substring(0, name.length() - ".avd".length()), bytes));
            }
        } catch (IOException | RuntimeException unread) {
            return List.of();
        }
        return all.stream().sorted(Comparator.comparingLong(Instance::bytes).reversed()).limit(NAMED).toList();
    }

    private static long qcow2Bytes(Path avd) {
        try (Stream<Path> files = Files.list(avd)) {
            long sum = 0;
            for (Path file : files.filter(path -> path.getFileName().toString().endsWith(".qcow2")).toList()) {
                sum += Files.size(file);
            }
            return sum;
        } catch (IOException unread) {
            return 0;
        }
    }

    private static String held(List<Instance> heaviest) {
        if (heaviest.isEmpty()) return "";
        return "; the devices holding the most: " + String.join(", ",
                heaviest.stream().map(one -> one.avd() + " (" + gb(one.bytes()) + ")").toList());
    }

    private static String gb(long bytes) {
        return String.format(java.util.Locale.ROOT, "%.1f GB", bytes / (double) (1L << 30));
    }
}
