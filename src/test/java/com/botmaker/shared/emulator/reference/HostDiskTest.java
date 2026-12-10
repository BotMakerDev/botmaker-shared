// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HostDiskTest {

    private static final long GB = 1L << 30;

    /** Room enough: nothing is read or said. */
    @Test
    void roomyHostSaysNothing(@TempDir Path home) {
        assertInstanceOf(HostDisk.Roomy.class, HostDisk.check(home, 200 * GB));
        assertEquals("", HostDisk.check(home, HostDisk.LOW_BELOW).words());
    }

    /** Little room: a start goes on, said with the devices holding the most, largest first, three at most. */
    @Test
    void lowHostNamesTheHeaviest(@TempDir Path home) throws IOException {
        avd(home, "small", 1);
        avd(home, "big", 30);
        avd(home, "middle", 5);
        avd(home, "tiny", 0);
        avd(home, "rest", 2);
        Files.createDirectories(home.resolve("not-an-avd"));

        HostDisk.Room room = HostDisk.check(home, 20 * GB);

        HostDisk.Low low = assertInstanceOf(HostDisk.Low.class, room);
        assertEquals(List.of("big", "middle", "rest"), low.heaviest().stream().map(HostDisk.Instance::avd).toList());
        assertTrue(low.words().contains("20.0 GB free"), low.words());
        assertTrue(low.words().contains("big (30.0 GB)"), low.words());
    }

    /** No room: refused, and the words say a full device is replaced, never grown. */
    @Test
    void fullHostRefuses(@TempDir Path home) throws IOException {
        avd(home, "kept", 3);

        HostDisk.Full full = assertInstanceOf(HostDisk.Full.class, HostDisk.check(home, 2 * GB));

        assertEquals("kept", full.heaviest().getFirst().avd());
        assertTrue(full.words().contains("no device starts"), full.words());
        assertTrue(full.words().contains("cannot grow"), full.words());
    }

    /** A folder that cannot be listed names nobody; the answer still comes. */
    @Test
    void missingHomeNamesNobody(@TempDir Path home) {
        HostDisk.Full full = assertInstanceOf(HostDisk.Full.class, HostDisk.check(home.resolve("gone"), GB));
        assertEquals(List.of(), full.heaviest());
    }

    /**
     * The data disk a build makes: the recipe's 128 GB with 1.2 times it free plus room to boot, else half, down to
     * 32 GB; none below that; the emulator's default (0) needs nothing.
     */
    @Test
    void buildFallsBackToASmallerDataDisk() {
        assertEquals(163.6, HostDisk.neededToCreate(128) / (double) GB, 0.01, "128 × 1.2 + 10");
        assertEquals(OptionalInt.of(128), HostDisk.dataDiskGb(128, 846 * GB));
        assertEquals(OptionalInt.of(128), HostDisk.dataDiskGb(128, HostDisk.neededToCreate(128)));
        assertEquals(OptionalInt.of(64), HostDisk.dataDiskGb(128, HostDisk.neededToCreate(128) - 1));
        assertEquals(OptionalInt.of(32), HostDisk.dataDiskGb(128, 60 * GB));
        assertEquals(OptionalInt.empty(), HostDisk.dataDiskGb(128, 40 * GB));
        assertEquals(OptionalInt.of(0), HostDisk.dataDiskGb(0, GB));
        assertEquals(OptionalInt.of(16), HostDisk.dataDiskGb(16, 40 * GB), "a recipe under 32 GB keeps its own");
        assertEquals(OptionalInt.of(32), HostDisk.dataDiskGb(48, 55 * GB), "a size not 32·2^k still reaches 32");

        String words = HostDisk.tooFullToBuild(40 * GB, 128);
        assertTrue(words.contains("40.0 GB free") && words.contains("32 GB data disk"), words);
    }

    /** An AVD folder whose qcow2 holds {@code gb} gigabytes, sparse, with a raw image beside it that is not counted. */
    private static void avd(Path home, String name, int gb) throws IOException {
        Path avd = Files.createDirectories(home.resolve(name + ".avd"));
        sparse(avd.resolve("userdata-qemu.img.qcow2"), gb * GB);
        sparse(avd.resolve("userdata-qemu.img"), 512 * GB);
    }

    private static void sparse(Path file, long bytes) throws IOException {
        try (RandomAccessFile raw = new RandomAccessFile(file.toFile(), "rw")) {
            raw.setLength(bytes);
        }
    }
}
