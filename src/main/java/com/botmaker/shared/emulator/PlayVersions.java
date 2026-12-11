// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * What Google Play last said of a game's newest version, by package and processors, kept a while (2026-12-11): a run
 * asks before it starts, and several runs of one bot in an hour ask Play once. A silent Play is kept too, so a PC with
 * no network does not wait on {@code goopdl info} before each run; an ask cut short by a stop is not.
 *
 * <p>Kept in a file when given one, since each run is a process of its own; a file that does not read is no answer.
 */
final class PlayVersions {

    /** How long an answer holds. */
    static final Duration KEEP = Duration.ofHours(1);

    private record Key(String packageName, List<String> abis) {
        String line() {
            return packageName + "\t" + String.join(",", abis);
        }
    }

    private record Kept(Instant at, OptionalLong code) {}

    private final Clock clock;
    private final Duration keep;
    private final Path file;
    private final Map<Key, Kept> kept = new ConcurrentHashMap<>();

    /** Kept in memory only. */
    PlayVersions(Clock clock, Duration keep) {
        this(clock, keep, null);
    }

    /** Kept in {@code file} too, when it is not null. */
    PlayVersions(Clock clock, Duration keep, Path file) {
        this.clock = clock;
        this.keep = keep;
        this.file = file;
    }

    /** What was said of {@code packageName} for {@code abis} within the hour, else {@code ask}'s answer, kept. */
    OptionalLong answer(String packageName, List<String> abis, Supplier<OptionalLong> ask) {
        Key key = key(packageName, abis);
        Kept known = kept.get(key);
        if (known == null) known = read().get(key);
        if (known != null && clock.instant().isBefore(known.at().plus(keep))) return known.code();
        OptionalLong code = ask.get();
        // A stop during the ask is no answer of Play's.
        if (!Thread.currentThread().isInterrupted()) put(packageName, abis, code);
        return code;
    }

    /** {@code code} kept as Play's answer now, from an ask made elsewhere. */
    void put(String packageName, List<String> abis, OptionalLong code) {
        kept.putAll(read());
        kept.put(key(packageName, abis), new Kept(clock.instant(), code));
        write();
    }

    private static Key key(String packageName, List<String> abis) {
        return new Key(packageName, abis == null ? List.of()
                : abis.stream().map(abi -> abi.strip().toLowerCase(Locale.ROOT)).toList());
    }

    /** The file's answers; none without a file, or when it does not read. */
    private Map<Key, Kept> read() {
        Map<Key, Kept> found = new ConcurrentHashMap<>();
        if (file == null || !Files.isRegularFile(file)) return found;
        try {
            for (String line : Files.readAllLines(file)) {
                String[] parts = line.split("\t", -1);
                if (parts.length != 4) continue;
                List<String> abis = parts[1].isEmpty() ? List.of() : List.of(parts[1].split(","));
                OptionalLong code = parts[3].isEmpty() ? OptionalLong.empty()
                        : OptionalLong.of(Long.parseLong(parts[3]));
                found.put(new Key(parts[0], abis), new Kept(Instant.ofEpochMilli(Long.parseLong(parts[2])), code));
            }
        } catch (IOException | RuntimeException unread) {
            return new ConcurrentHashMap<>();
        }
        return found;
    }

    private void write() {
        if (file == null) return;
        List<String> lines = new ArrayList<>();
        kept.forEach((key, answer) -> lines.add(key.line() + "\t" + answer.at().toEpochMilli() + "\t"
                + (answer.code().isPresent() ? Long.toString(answer.code().getAsLong()) : "")));
        try {
            Files.createDirectories(file.getParent());
            Path part = file.resolveSibling(file.getFileName() + ".part");
            Files.write(part, lines);
            Files.move(part, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException unwritten) {
            // kept in memory only: the next run asks Play again
        }
    }
}
