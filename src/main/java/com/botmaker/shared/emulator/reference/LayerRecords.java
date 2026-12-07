// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Diag;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.Properties;
import java.util.function.UnaryOperator;

/**
 * The {@link LayerRecord} kept beside each game layer (2026-12-07): {@code setup.properties} in the layer's snapshot
 * folder, {@code <avd>/snapshots/game-<package>-<versionCode>/}. Written whole to a temporary file and moved over the
 * old one, so a reader never sees half of it; a file that still reads wrong (no {@code at}) is a layer with no record,
 * said in the debug log. Every change of one layer goes through this class's lock, so two marks never lose each other.
 */
public final class LayerRecords {

    static final String FILE = "setup.properties";

    private static final String BOT = "bot";
    private static final String BOT_FOLDER = "botFolder";
    private static final String FINGERPRINT = "fingerprint";
    private static final String AT = "at";
    private static final String STALE = "stale";
    private static final String FAILED = "failed";
    private static final String FAILED_FINGERPRINT = "failedFingerprint";

    private static final Object LOCK = new Object();

    private LayerRecords() {}

    /** The record of layer {@code snapshot} on {@code recipe}; empty when it has none, the layer bare. */
    public static Optional<LayerRecord> read(Path avdHome, ReferenceDevice recipe, String snapshot) {
        Path file = file(avdHome, recipe, snapshot);
        if (!Files.isRegularFile(file)) return Optional.empty();
        Properties values = new Properties();
        try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            values.load(in);
        } catch (IOException | IllegalArgumentException e) {
            Diag.log("the setup record of " + snapshot + " does not read (" + e.getMessage() + "): taken as none");
            return Optional.empty();
        }
        String at = values.getProperty(AT, "");
        try {
            return Optional.of(new LayerRecord(values.getProperty(BOT), Path.of(values.getProperty(BOT_FOLDER, "")),
                    values.getProperty(FINGERPRINT), Instant.parse(at), optional(values, STALE),
                    optional(values, FAILED), optional(values, FAILED_FINGERPRINT)));
        } catch (DateTimeParseException e) {
            Diag.log("the setup record of " + snapshot + " has no time it was saved (at=" + at + "): taken as none");
            return Optional.empty();
        } catch (IllegalArgumentException e) {
            // A bot folder no path can hold (a NUL written by hand): the record is as torn as a half-written one.
            Diag.log("the setup record of " + snapshot + " names no folder (" + e.getMessage() + "): taken as none");
            return Optional.empty();
        }
    }

    /** Writes {@code record} as layer {@code snapshot}'s, whole, replacing any earlier one. */
    public static void write(Path avdHome, ReferenceDevice recipe, String snapshot, LayerRecord record)
            throws IOException {
        synchronized (LOCK) {
            store(file(avdHome, recipe, snapshot), record);
        }
    }

    /** Removes layer {@code snapshot}'s record, leaving it bare; nothing when it has none. */
    public static void clear(Path avdHome, ReferenceDevice recipe, String snapshot) throws IOException {
        synchronized (LOCK) {
            Files.deleteIfExists(file(avdHome, recipe, snapshot));
        }
    }

    /**
     * Marks layer {@code snapshot} stale for {@code why}, keeping the rest of its record; a layer already stale keeps
     * its first reason, and a bare one gets a record holding only the mark. A layer this PC does not keep is left
     * alone, said in the debug log.
     */
    public static void markStale(Path avdHome, ReferenceDevice recipe, String snapshot, String why)
            throws IOException {
        change(avdHome, recipe, snapshot, record -> record.staleFor(why));
    }

    /** Marks the last setup walk on layer {@code snapshot} failed for {@code why}, that setup's {@code fingerprint}. */
    public static void markFailed(Path avdHome, ReferenceDevice recipe, String snapshot, String why,
                                  String fingerprint) throws IOException {
        change(avdHome, recipe, snapshot, record -> record.failedFor(why, fingerprint));
    }

    /** Forgets that the last setup walk on layer {@code snapshot} failed, so a changed setup is tried again. */
    public static void clearFailed(Path avdHome, ReferenceDevice recipe, String snapshot) throws IOException {
        change(avdHome, recipe, snapshot, LayerRecord::retried);
    }

    private static void change(Path avdHome, ReferenceDevice recipe, String snapshot, UnaryOperator<LayerRecord> how)
            throws IOException {
        synchronized (LOCK) {
            // A mark never makes the folder: Layers lists every game-… folder as a layer, and one holding only a
            // record would be booted as a snapshot it has not.
            Path file = file(avdHome, recipe, snapshot);
            if (!Files.isDirectory(file.getParent())) {
                Diag.log("no layer " + snapshot + " on " + recipe.avdName() + " to mark");
                return;
            }
            LayerRecord now = read(avdHome, recipe, snapshot).orElseGet(LayerRecord::bare);
            LayerRecord changed = how.apply(now);
            if (!changed.equals(now)) store(file, changed);
        }
    }

    private static void store(Path file, LayerRecord record) throws IOException {
        Properties values = new Properties();
        values.setProperty(BOT, record.bot());
        values.setProperty(BOT_FOLDER, record.botFolder().toString());
        values.setProperty(FINGERPRINT, record.fingerprint());
        values.setProperty(AT, record.at().toString());
        record.stale().ifPresent(why -> values.setProperty(STALE, why));
        record.failed().ifPresent(why -> values.setProperty(FAILED, why));
        record.failedFingerprint().ifPresent(of -> values.setProperty(FAILED_FINGERPRINT, of));
        Files.createDirectories(file.getParent());
        // A temporary name of its own, so two processes writing at once never share one half-written file.
        Path temp = Files.createTempFile(file.getParent(), FILE, ".part");
        try {
            try (Writer out = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                values.store(out, "What set this game layer up; BotMaker writes it");
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static Optional<String> optional(Properties values, String key) {
        return Optional.ofNullable(values.getProperty(key));
    }

    static Path file(Path avdHome, ReferenceDevice recipe, String snapshot) {
        return ReferenceBuild.avdFolder(avdHome, recipe).resolve("snapshots").resolve(snapshot).resolve(FILE);
    }
}
