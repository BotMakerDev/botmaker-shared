// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * What a game layer holds beyond the install (2026-12-07, spec {@code 2026-12-07-game-setup-layer-design.md}): which
 * bot's setup made it, from which folder, the fingerprint of that setup, when, and whether it went stale or its last
 * setup failed. Kept beside the layer by {@link LayerRecords}; a layer with none is {@linkplain #bare() bare}, the game
 * installed and never set up.
 *
 * @param bot               the bot whose setup made the layer, {@code groupId:artifactId}; blank when bare
 * @param botFolder         the folder that bot was opened from; empty when bare
 * @param fingerprint       the fingerprint of that bot's setup when the layer was saved; blank when bare
 * @param at                when the layer was saved; {@link Instant#EPOCH} when bare
 * @param stale             why a run found the layer no longer as set up; empty while fresh
 * @param failed            why the last setup walk on it failed; empty when it succeeded or none ran
 * @param failedFingerprint the fingerprint of the setup that failed, so the same one is not retried; empty with
 *                          {@code failed}
 */
public record LayerRecord(String bot, Path botFolder, String fingerprint, Instant at, Optional<String> stale,
                          Optional<String> failed, Optional<String> failedFingerprint) {

    public LayerRecord {
        bot = bot == null ? "" : bot.strip();
        botFolder = botFolder == null ? Path.of("") : botFolder;
        fingerprint = fingerprint == null ? "" : fingerprint.strip();
        at = at == null ? Instant.EPOCH : at;
        stale = blankless(stale);
        failed = blankless(failed);
        failedFingerprint = failed.isEmpty() ? Optional.empty() : blankless(failedFingerprint);
    }

    /** A layer saved by {@code bot}'s setup of fingerprint {@code fingerprint} at {@code at}: fresh, not failed. */
    public static LayerRecord setUp(String bot, Path botFolder, String fingerprint, Instant at) {
        return new LayerRecord(bot, botFolder, fingerprint, at, Optional.empty(), Optional.empty(), Optional.empty());
    }

    /** A layer no setup made: the game installed and nothing more. */
    public static LayerRecord bare() {
        return setUp("", Path.of(""), "", Instant.EPOCH);
    }

    /** Whether no setup made this layer. */
    public boolean isBare() {
        return bot.isEmpty() && fingerprint.isEmpty();
    }

    /** This record marked stale for {@code why}, never blank; one already stale keeps its first reason. */
    public LayerRecord staleFor(String why) {
        String reason = reason(why);
        if (stale.isPresent()) return this;
        return new LayerRecord(bot, botFolder, fingerprint, at, Optional.of(reason), failed, failedFingerprint);
    }

    /** This record with its last setup failed for {@code why}, never blank, that setup's fingerprint {@code of}. */
    public LayerRecord failedFor(String why, String of) {
        return new LayerRecord(bot, botFolder, fingerprint, at, stale, Optional.of(reason(why)),
                Optional.ofNullable(of));
    }

    /** This record with no failed walk noted: the setup changed since, and is tried again. */
    public LayerRecord retried() {
        return new LayerRecord(bot, botFolder, fingerprint, at, stale, Optional.empty(), Optional.empty());
    }

    /** A blank reason would mark nothing, the compact constructor dropping it: refused. */
    private static String reason(String why) {
        if (Objects.requireNonNull(why, "why").isBlank()) throw new IllegalArgumentException("a mark needs a reason");
        return why;
    }

    private static Optional<String> blankless(Optional<String> text) {
        return text == null ? Optional.empty() : text.map(String::strip).filter(s -> !s.isEmpty());
    }
}
