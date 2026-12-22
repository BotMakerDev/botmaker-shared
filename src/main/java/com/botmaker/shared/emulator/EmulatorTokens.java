// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import com.botmaker.shared.Diag;
import com.botmaker.shared.platform.Os;
import com.botmaker.shared.platform.SessionEnv;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The secret each running emulator asks of whoever calls its gRPC port. An emulator started with
 * {@code -grpc-use-token} makes one as it starts and writes it in {@code pid_<pid>.ini}, a file only this user reads,
 * in the folder the emulator announces itself in.
 */
final class EmulatorTokens {

    private static final Pattern FILE = Pattern.compile("pid_(\\d+)(?:_info)?\\.ini");
    private static final String PORT = "grpc.port=";
    private static final String TOKEN = "grpc.token=";

    private EmulatorTokens() {}

    /** The token of the emulator whose gRPC answers on {@code port}; empty when none is running or it asks for none. */
    static Optional<String> of(int port) {
        return of(port, folders(System.getenv(), Os.current(), Path.of(System.getProperty("user.home", "."))),
                pid -> ProcessHandle.of(pid).filter(ProcessHandle::isAlive).isPresent());
    }

    /** A token and when its emulator wrote it. */
    private record Written(String token, FileTime at) {}

    /**
     * {@link #of(int)} in the given folders. An emulator that was killed leaves its file, so only a live one counts; and
     * another program may have been given its number since, so of several files the newest is the one that runs.
     */
    static Optional<String> of(int port, List<Path> folders, LongPredicate alive) {
        List<Written> found = new ArrayList<>();
        for (Path folder : folders) {
            if (!Files.isDirectory(folder)) continue;
            try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "pid_*.ini")) {
                for (Path file : files) {
                    Matcher name = FILE.matcher(file.getFileName().toString());
                    if (!name.matches() || !alive.test(Long.parseLong(name.group(1)))) continue;
                    token(file, port).ifPresent(found::add);
                }
            } catch (IOException | RuntimeException e) {
                Diag.log("[Emulator] " + folder + " was not read: " + e.getClass().getSimpleName());
            }
        }
        return found.stream().max(Comparator.comparing(Written::at)).map(Written::token);
    }

    /** The token in {@code file} when it is of the emulator on {@code port}; a file that went meanwhile has none. */
    private static Optional<Written> token(Path file, int port) {
        try {
            List<String> lines = Files.readAllLines(file);
            if (!lines.contains(PORT + port)) return Optional.empty();
            FileTime at = Files.getLastModifiedTime(file);
            return lines.stream().filter(line -> line.startsWith(TOKEN)).map(line -> line.substring(TOKEN.length()))
                    .filter(token -> !token.isBlank()).findFirst().map(token -> new Written(token, at));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /**
     * Where an emulator may announce itself, its own order: the system's folder for running programs, else
     * {@code ANDROID_EMULATOR_HOME}, {@code ANDROID_SDK_HOME/.android} or {@code ~/.android}.
     */
    static List<Path> folders(Map<String, String> env, Os os, Path userHome) {
        List<Path> roots = new ArrayList<>();
        switch (os) {
            case WINDOWS -> roots.add(named(env, "LOCALAPPDATA").orElse(userHome.resolve("AppData/Local"))
                    .resolve("Temp"));
            case MAC -> roots.add(userHome.resolve("Library/Caches/TemporaryItems"));
            case LINUX, UNKNOWN -> {
                named(env, SessionEnv.XDG_RUNTIME_DIR).ifPresent(roots::add);
                userId(userHome).ifPresent(id -> roots.add(Path.of("/run/user", id)));
            }
        }
        named(env, "ANDROID_EMULATOR_HOME").ifPresent(roots::add);
        named(env, "ANDROID_SDK_HOME").ifPresent(home -> roots.add(home.resolve(".android")));
        roots.add(userHome.resolve(".android"));
        return roots.stream().map(root -> root.resolve("avd").resolve("running")).distinct().toList();
    }

    private static Optional<Path> named(Map<String, String> env, String variable) {
        return Optional.ofNullable(env.get(variable)).filter(value -> !value.isBlank()).map(Path::of);
    }

    /** This user's number, as the owner of {@code userHome}; empty where files have none. */
    private static Optional<String> userId(Path userHome) {
        try {
            return Optional.of(Files.getAttribute(userHome, "unix:uid").toString());
        } catch (IOException | UnsupportedOperationException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
