// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PlayVersionsTest {

    /** A clock moved by hand. */
    private static final class Hand extends Clock {
        Instant now = Instant.parse("2026-12-11T10:00:00Z");

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    /** Play is asked once an hour per package and processors; a silent answer is kept too. */
    @Test
    void anAnswerHoldsAnHour() {
        Hand clock = new Hand();
        PlayVersions kept = new PlayVersions(clock, Duration.ofHours(1));
        AtomicInteger asked = new AtomicInteger();
        List<String> arm = List.of("arm64-v8a");

        assertEquals(OptionalLong.of(156959), kept.answer("com.example.game", arm, () -> {
            asked.incrementAndGet();
            return OptionalLong.of(156959);
        }));
        clock.now = clock.now.plus(Duration.ofMinutes(59));
        assertEquals(OptionalLong.of(156959), kept.answer("com.example.game", List.of(" ARM64-v8a "),
                () -> OptionalLong.of(1)), "within the hour, the same processors however written");
        assertEquals(1, asked.get());

        assertEquals(OptionalLong.of(7), kept.answer("com.example.game", List.of("x86_64"), () -> OptionalLong.of(7)),
                "other processors are asked on their own");

        clock.now = clock.now.plus(Duration.ofMinutes(1));
        assertEquals(OptionalLong.empty(), kept.answer("com.example.game", arm, OptionalLong::empty),
                "an hour on, Play is asked again");
        assertEquals(OptionalLong.empty(), kept.answer("com.example.game", arm, () -> OptionalLong.of(2)),
                "a silent Play is kept");

        kept.put("com.example.game", arm, OptionalLong.of(156960));
        assertEquals(OptionalLong.of(156960), kept.answer("com.example.game", arm, OptionalLong::empty),
                "a fresh ask elsewhere replaces it");
    }

    /** The next run, a process of its own, reads what this one asked; a file that does not read is no answer. */
    @Test
    void theNextRunReadsTheFile(@TempDir Path dir) throws Exception {
        Hand clock = new Hand();
        Path file = dir.resolve("play-versions.tsv");
        List<String> arm = List.of("arm64-v8a");
        new PlayVersions(clock, Duration.ofHours(1), file).answer("com.example.game", arm, () -> OptionalLong.of(9));
        new PlayVersions(clock, Duration.ofHours(1), file).answer("com.other", List.of(), OptionalLong::empty);

        PlayVersions next = new PlayVersions(clock, Duration.ofHours(1), file);
        assertEquals(OptionalLong.of(9), next.answer("com.example.game", arm, () -> OptionalLong.of(1)));
        assertEquals(OptionalLong.empty(), next.answer("com.other", List.of(), () -> OptionalLong.of(1)),
                "a silent Play, kept beside the other game");

        Files.writeString(file, "garbage\tline\tnot\tnumbers\n");
        assertEquals(OptionalLong.of(3), new PlayVersions(clock, Duration.ofHours(1), file)
                .answer("com.example.game", arm, () -> OptionalLong.of(3)));
    }

    /** A run stopped while Play was asked keeps nothing: the next one asks again. */
    @Test
    void aStoppedAskIsNotKept() {
        PlayVersions kept = new PlayVersions(new Hand(), Duration.ofHours(1));
        List<String> arm = List.of("arm64-v8a");
        try {
            kept.answer("com.example.game", arm, () -> {
                Thread.currentThread().interrupt();
                return OptionalLong.empty();
            });
        } finally {
            Thread.interrupted();
        }

        assertEquals(OptionalLong.of(5), kept.answer("com.example.game", arm, () -> OptionalLong.of(5)));
    }
}
