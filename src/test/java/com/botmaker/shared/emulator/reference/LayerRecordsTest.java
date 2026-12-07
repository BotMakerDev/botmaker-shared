// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The record kept beside a game layer: read, written whole, marked stale or failed (2026-12-07). */
class LayerRecordsTest {

    private static final ReferenceDevice RECIPE = ReferenceDevices.ANDROID_34_V1.recipe();
    private static final String LAYER = Layers.gameSnapshot("com.example.game", 42);

    @TempDir
    Path avdHome;

    private static LayerRecord made() {
        return LayerRecord.setUp("com.github.someone:farm", Path.of("/home/someone/BotMakerProjects/Farm"),
                "0123456789abcdef", Instant.parse("2026-12-07T10:15:30Z"));
    }

    @Test
    void noFileReadsAsBare() {
        assertEquals(Optional.empty(), LayerRecords.read(avdHome, RECIPE, LAYER));
        assertTrue(LayerRecord.bare().isBare());
    }

    @Test
    void writeThenReadIsEqual() throws IOException {
        LayerRecords.write(avdHome, RECIPE, LAYER, made());
        assertEquals(Optional.of(made()), LayerRecords.read(avdHome, RECIPE, LAYER));
        try (Stream<Path> left = Files.list(LayerRecords.file(avdHome, RECIPE, LAYER).getParent())) {
            assertEquals(List.of(LayerRecords.FILE), left.map(path -> path.getFileName().toString()).toList(),
                    "written through a temporary file, moved over, none left");
        }
    }

    @Test
    void markStaleKeepsTheFirstReason() throws IOException {
        LayerRecords.write(avdHome, RECIPE, LAYER, made());
        LayerRecords.markStale(avdHome, RECIPE, LAYER, "the game asked to download content");
        LayerRecords.markStale(avdHome, RECIPE, LAYER, "a first-run screen showed");
        LayerRecord read = LayerRecords.read(avdHome, RECIPE, LAYER).orElseThrow();
        assertEquals(Optional.of("the game asked to download content"), read.stale());
        assertEquals(made().fingerprint(), read.fingerprint(), "the rest of the record kept");

        LayerRecords.markFailed(avdHome, RECIPE, LAYER, "the game closed", "fedcba9876543210");
        read = LayerRecords.read(avdHome, RECIPE, LAYER).orElseThrow();
        assertEquals(Optional.of("the game closed"), read.failed());
        assertEquals(Optional.of("fedcba9876543210"), read.failedFingerprint());
        assertTrue(read.stale().isPresent(), "a failure keeps the stale mark: the layer is still owed");
    }

    /** A setup changed since the walk that failed is tried again: the failure goes, the stale mark stays. */
    @Test
    void clearFailedKeepsTheStaleMark() throws IOException {
        LayerRecords.write(avdHome, RECIPE, LAYER, made());
        LayerRecords.markStale(avdHome, RECIPE, LAYER, "the game asked to download content");
        LayerRecords.markFailed(avdHome, RECIPE, LAYER, "the ready screen is not met", "fedcba9876543210");
        LayerRecords.clearFailed(avdHome, RECIPE, LAYER);
        LayerRecord read = LayerRecords.read(avdHome, RECIPE, LAYER).orElseThrow();
        assertEquals(Optional.empty(), read.failed());
        assertEquals(Optional.empty(), read.failedFingerprint());
        assertEquals(Optional.of("the game asked to download content"), read.stale());
    }

    @Test
    void aBareLayerMarkedStaleGetsARecordOfTheMarkOnly() throws IOException {
        Files.createDirectories(LayerRecords.file(avdHome, RECIPE, LAYER).getParent());
        LayerRecords.markStale(avdHome, RECIPE, LAYER, "the game asked to download content");
        LayerRecord read = LayerRecords.read(avdHome, RECIPE, LAYER).orElseThrow();
        assertTrue(read.isBare());
        assertEquals(Optional.of("the game asked to download content"), read.stale());
    }

    /** A mark on a layer that is not there makes no folder: Layers would list it as a layer to boot (review). */
    @Test
    void aMarkOnNoLayerMakesNoFolder() throws IOException {
        LayerRecords.markStale(avdHome, RECIPE, LAYER, "the game asked to download content");
        LayerRecords.markFailed(avdHome, RECIPE, LAYER, "the game closed", "fedcba9876543210");
        assertFalse(Files.exists(LayerRecords.file(avdHome, RECIPE, LAYER).getParent()));
        assertEquals(List.of(), Layers.games(avdHome, RECIPE));
    }

    @Test
    void aBlankReasonIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> made().staleFor("  "));
        assertThrows(IllegalArgumentException.class, () -> made().failedFor("", "fedcba9876543210"));
    }

    @Test
    void aTornFileReadsAsBare() throws IOException {
        Path file = LayerRecords.file(avdHome, RECIPE, LAYER);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "bot=com.github.someone:farm\nfingerprint=0123");
        assertEquals(Optional.empty(), LayerRecords.read(avdHome, RECIPE, LAYER), "no time saved: half a file");
        Files.writeString(file, "bot=x\nbotFolder=a\\u0000b\nat=2026-12-07T10:15:30Z");
        assertEquals(Optional.empty(), LayerRecords.read(avdHome, RECIPE, LAYER), "a folder no path can hold");
    }

    @Test
    void oddTextRoundTrips() throws IOException {
        LayerRecord odd = LayerRecord.setUp("bot:é", Path.of("/home/a b/Ferme\\x"), "0123456789abcdef",
                Instant.parse("2026-12-07T10:15:30Z")).staleFor("line one\nline two = é");
        LayerRecords.write(avdHome, RECIPE, LAYER, odd);
        assertEquals(Optional.of(odd), LayerRecords.read(avdHome, RECIPE, LAYER));
    }
}
