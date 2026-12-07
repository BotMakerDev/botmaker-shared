// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.opencv;

import com.botmaker.shared.tools.UserDirs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opencv.core.Core;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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

    /** A second class loader (a plugin reloaded) loads the library beside the cached one, leaving nothing behind. */
    @Test
    void aSecondClassLoaderLoadsItWithoutATemporaryCopy(@TempDir Path cache) throws Exception {
        String before = System.getProperty(UserDirs.CACHE_PROPERTY);
        System.setProperty(UserDirs.CACHE_PROPERTY, cache.toString());
        try {
            Path library = OpenCvNative.cached();
            System.load(library.toString());
            long tmpBefore = openPnpTemporaryFolders();
            URL[] classes = {codeSource(OpenCvNative.class), codeSource(Core.class)};
            try (URLClassLoader plugin = new URLClassLoader(classes, ClassLoader.getPlatformClassLoader())) {
                plugin.loadClass(OpenCvNative.class.getName()).getMethod("ensureLoaded").invoke(null);
                Object cpus = plugin.loadClass(Core.class.getName()).getMethod("getNumberOfCPUs").invoke(null);
                assertTrue((int) cpus > 0, "OpenCV answers in the second loader");
            }
            assertEquals(tmpBefore, openPnpTemporaryFolders(), "a copy was unpacked into the temporary folder");
            try (var left = Files.list(library.getParent())) {
                assertEquals(List.of(library), left.toList(), "the second loader's name was left beside it");
            }
        } finally {
            if (before == null) System.clearProperty(UserDirs.CACHE_PROPERTY);
            else System.setProperty(UserDirs.CACHE_PROPERTY, before);
        }
    }

    private static URL codeSource(Class<?> type) {
        return type.getProtectionDomain().getCodeSource().getLocation();
    }

    private static long openPnpTemporaryFolders() throws IOException {
        try (var all = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return all.filter(p -> p.getFileName().toString().startsWith("opencv_openpnp")).count();
        }
    }
}
