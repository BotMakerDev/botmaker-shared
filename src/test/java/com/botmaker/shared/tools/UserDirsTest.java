// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.tools;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The per-OS directory layouts, asserted for all three platforms from whichever one the build runs on —
 * which is the point of {@code config`/`cache` taking their environment as arguments rather than reading it.
 */
class UserDirsTest {

    private static final UnaryOperator<String> NO_ENV = name -> null;

    private static UnaryOperator<String> env(Map<String, String> values) {
        return values::get;
    }

    @AfterEach
    void clearOverrides() {
        System.clearProperty(UserDirs.CONFIG_PROPERTY);
        System.clearProperty(UserDirs.CACHE_PROPERTY);
        System.clearProperty(UserDirs.DATA_PROPERTY);
    }

    @Test
    void linuxHonoursXdgAndFallsBackToTheDotDirectories() {
        assertEquals(Path.of("/xdg/config/botmaker"),
                UserDirs.config("Linux", env(Map.of("XDG_CONFIG_HOME", "/xdg/config")), "/home/u"));
        assertEquals(Path.of("/home/u/.config/botmaker"), UserDirs.config("Linux", NO_ENV, "/home/u"));
        assertEquals(Path.of("/xdg/cache/botmaker"),
                UserDirs.cache("Linux", env(Map.of("XDG_CACHE_HOME", "/xdg/cache")), "/home/u"));
        assertEquals(Path.of("/home/u/.cache/botmaker"), UserDirs.cache("Linux", NO_ENV, "/home/u"));
    }

    @Test
    void macUsesApplicationSupportAndCaches() {
        assertEquals(Path.of("/Users/u/Library/Application Support/botmaker"),
                UserDirs.config("Mac OS X", NO_ENV, "/Users/u"));
        assertEquals(Path.of("/Users/u/Library/Caches/botmaker"),
                UserDirs.cache("Mac OS X", NO_ENV, "/Users/u"));
    }

    @Test
    void windowsUsesLocalAppDataAndSurvivesItBeingUnset() {
        Map<String, String> local = Map.of("LOCALAPPDATA", "C:\\Users\\u\\AppData\\Local");
        assertEquals(Path.of("C:\\Users\\u\\AppData\\Local", "BotMaker"),
                UserDirs.config("Windows 11", env(local), "C:\\Users\\u"));
        assertEquals(Path.of("C:\\Users\\u\\AppData\\Local", "BotMaker", ".cache"),
                UserDirs.cache("Windows 11", env(local), "C:\\Users\\u"));
        assertEquals(Path.of("C:\\Users\\u", "BotMaker"),
                UserDirs.config("Windows 11", NO_ENV, "C:\\Users\\u"));
    }

    /**
     * The distinction the class exists for: a downloaded tool must never land where the saved phone list does,
     * or a cache-cleaner reclaiming disk would take the user's own data with it.
     */
    @Test
    void configAndCacheAreNeverTheSameDirectory() {
        for (String os : new String[] {"Linux", "Mac OS X", "Windows 11"}) {
            assertNotEquals(UserDirs.config(os, NO_ENV, "/home/u"), UserDirs.cache(os, NO_ENV, "/home/u"), os);
        }
    }

    @Test
    void dataHonoursXdgOnLinuxAndSitsInTheConfigFolderElsewhere() {
        assertEquals(Path.of("/xdg/data/botmaker"),
                UserDirs.data("Linux", env(Map.of("XDG_DATA_HOME", "/xdg/data")), "/home/u"));
        assertEquals(Path.of("/home/u/.local/share/botmaker"), UserDirs.data("Linux", NO_ENV, "/home/u"));
        assertEquals(Path.of("/Users/u/Library/Application Support/botmaker/data"),
                UserDirs.data("Mac OS X", NO_ENV, "/Users/u"));
        Map<String, String> local = Map.of("LOCALAPPDATA", "C:\\Users\\u\\AppData\\Local");
        assertEquals(Path.of("C:\\Users\\u\\AppData\\Local", "BotMaker", "data"),
                UserDirs.data("Windows 11", env(local), "C:\\Users\\u"));
    }

    /** The user's data is never where a cache-cleaner reclaims disk. */
    @Test
    void dataAndCacheAreNeverTheSameDirectory() {
        for (String os : new String[] {"Linux", "Mac OS X", "Windows 11"}) {
            assertNotEquals(UserDirs.data(os, NO_ENV, "/home/u"), UserDirs.cache(os, NO_ENV, "/home/u"), os);
        }
    }

    @Test
    void aPropertyOverridesEverything() {
        System.setProperty(UserDirs.CONFIG_PROPERTY, "/tmp/cfg");
        System.setProperty(UserDirs.CACHE_PROPERTY, "/tmp/cache");
        System.setProperty(UserDirs.DATA_PROPERTY, "/tmp/data");
        assertEquals(Path.of("/tmp/cfg"), UserDirs.config());
        assertEquals(Path.of("/tmp/cache"), UserDirs.cache());
        assertEquals(Path.of("/tmp/data"), UserDirs.data());
    }

    /** A job's large files go below the cache, never the system temp folder, which may be memory. */
    @Test
    void aWorkFolderIsANewFolderBelowTheCache(@TempDir Path dir) throws Exception {
        System.setProperty(UserDirs.CACHE_PROPERTY, dir.toString());
        Path one = UserDirs.workFolder("goopdl-");
        Path two = UserDirs.workFolder("goopdl-");
        assertEquals(dir.resolve("work"), one.getParent());
        assertTrue(Files.isDirectory(one) && one.getFileName().toString().startsWith("goopdl-"));
        assertNotEquals(one, two);
    }

    /** No reboot empties the cache: a work folder a killed process left a day ago is swept, a fresh one kept. */
    @Test
    void aStaleWorkFolderIsSwept(@TempDir Path work) throws Exception {
        Path stale = Files.createDirectories(work.resolve("goopdl-old"));
        Files.writeString(stale.resolve("split.apk"), "x");
        Files.setLastModifiedTime(stale, FileTime.from(Instant.now().minus(Duration.ofDays(2))));
        Path fresh = Files.createDirectories(work.resolve("goopdl-new"));

        UserDirs.sweep(work, Instant.now().minus(UserDirs.STALE_WORK));

        assertFalse(Files.exists(stale));
        assertTrue(Files.isDirectory(fresh));
    }
}
