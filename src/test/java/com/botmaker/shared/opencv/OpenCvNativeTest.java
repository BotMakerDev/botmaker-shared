// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.opencv;

import com.botmaker.shared.tools.UserDirs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opencv.core.Core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** OpenCV's library is unpacked once into the cache and loaded from there, never a fresh temporary copy per JVM. */
class OpenCvNativeTest {

    @Test
    void eachPlatformNamesTheJarsFolder() {
        assertEquals(Optional.of("nu/pattern/opencv/linux/x86_64/"), OpenCvNative.folder("Linux", "amd64"));
        assertEquals(Optional.of("nu/pattern/opencv/osx/ARMv8/"), OpenCvNative.folder("Mac OS X", "aarch64"));
        assertEquals(Optional.of("nu/pattern/opencv/windows/x86_64/"), OpenCvNative.folder("Windows 11", "amd64"));
        assertEquals(Optional.empty(), OpenCvNative.folder("FreeBSD", "amd64"));
        assertEquals(Optional.empty(), OpenCvNative.folder("Linux", "riscv64"));
    }

    @Test
    void theLibraryIsUnpackedOnceIntoTheCacheAndLoads(@TempDir Path cache) throws Exception {
        String before = System.getProperty(UserDirs.CACHE_PROPERTY);
        System.setProperty(UserDirs.CACHE_PROPERTY, cache.toString());
        try {
            Path first = OpenCvNative.cached();
            assertTrue(first.startsWith(cache.resolve("opencv")), first.toString());
            assertTrue(OpenCvNative.isLibrary(first.getFileName().toString()), "not a library: " + first);
            System.load(first.toString());
            long written = Files.getLastModifiedTime(first).toMillis();
            Path again = OpenCvNative.cached();
            assertEquals(first, again);
            assertEquals(written, Files.getLastModifiedTime(again).toMillis(), "unpacked a second time");
            try (var left = Files.list(first.getParent())) {
                assertEquals(1, left.count(), "a part file was left beside it");
            }
            OpenCvNative.ensureLoaded();
            assertTrue(Core.VERSION.startsWith("4."), Core.VERSION);
        } finally {
            if (before == null) System.clearProperty(UserDirs.CACHE_PROPERTY);
            else System.setProperty(UserDirs.CACHE_PROPERTY, before);
        }
    }
}
