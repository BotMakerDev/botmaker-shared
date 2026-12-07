// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.opencv;

import com.botmaker.shared.tools.UserDirs;
import nu.pattern.OpenCV;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Optional;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Idempotent OpenCV native loader — the one place in the process that extracts and loads the OpenPnP
 * native library.
 *
 * <p>There used to be three of these: one in the SDK's {@code internal.opencv}, one in Studio's
 * {@code ui.app.capture} (whose javadoc admitted it mirrored the SDK's), and a third inside shared's own
 * {@code ocr.OcrNative}. All three pin the same {@code org.openpnp:opencv} and all three can run in one JVM,
 * each with its own {@code loaded} flag — so nothing stopped the extraction from happening more than once.
 * Loading a native library is exactly the kind of process-global thing that must be single-sourced.
 *
 * <p><b>The library is unpacked once per jar into the cache</b> ({@link #cached}, 2026-11-30) and loaded from there
 * by every JVM after. OpenPnP's own {@code loadLocally} unpacks it into a fresh temporary folder per JVM and deletes
 * it only on a clean exit: a bot run killed or crashed left its 63 MB copy behind, and with {@code /tmp} a tmpfs, 52
 * of them held 3.2 GB of memory, enough to starve Waydroid. {@code loadLocally} stays the fallback for a platform the
 * jar does not carry, an OpenPnP not loaded from a jar, or a cache that cannot be written. A second class loader of
 * one JVM loads it under a name of its own ({@link #loadAgain}).
 *
 * <p>Call {@link #ensureLoaded()} from a {@code static {}} block on any class that links an
 * {@code org.opencv} type, before it is first touched.
 */
public final class OpenCvNative {

    private OpenCvNative() {}

    private static boolean loaded = false;

    public static synchronized void ensureLoaded() {
        if (loaded) return;
        try {
            Path library = cached();
            try {
                System.load(library.toString());
            } catch (UnsatisfiedLinkError takenByAnotherLoader) {
                loadAgain(library);
            }
        } catch (RuntimeException | UnsatisfiedLinkError notCached) {
            // OpenPnP handles extracting and loading the correct OS native library automatically.
            OpenCV.loadLocally();
        }
        loaded = true;
    }

    /**
     * Loads {@code library} for a second class loader of this JVM (a plugin's, reloaded or bound again), which the JVM
     * refuses at a path another loader holds: under a name of its own beside it, a hard link where the file system
     * allows one, the name deleted once loaded. A loaded library outlives its file on Linux and macOS; where the
     * delete fails (Windows) it is retried at exit. Before this, such a loader fell back to {@code loadLocally}, and
     * each plugin reload left a 63 MB copy in {@code /tmp} (34 in one day, 2026-12-07).
     */
    static void loadAgain(Path library) {
        Path again = null;
        try {
            again = Files.createTempFile(library.getParent(), "loader-", "-" + library.getFileName());
            Files.delete(again);
            try {
                Files.createLink(again, library);
            } catch (IOException | UnsupportedOperationException noLink) {
                Files.copy(library, again);
            }
            System.load(again.toString());
        } catch (IOException e) {
            throw new UncheckedIOException("could not load OpenCV again from " + library, e);
        } finally {
            if (again != null) {
                try {
                    Files.deleteIfExists(again);
                } catch (IOException inUse) {
                    again.toFile().deleteOnExit();
                }
            }
        }
    }

    /**
     * The library for this platform in the cache, under the jar's own name ({@code opencv-4.9.0-0}), unpacked from
     * the jar when absent or of another size. A copy is written beside it and moved into place, so two JVMs starting
     * at once never load a half-written file. The library's file name is read off the jar, not off
     * {@code Core.NATIVE_LIBRARY_NAME}, which OpenCV computes in native code not loaded yet.
     */
    static Path cached() {
        String folder = folder(System.getProperty("os.name", ""), System.getProperty("os.arch", ""))
                .orElseThrow(() -> new IllegalStateException("no OpenCV library for this platform"));
        Path jar = openPnpJar();
        try (JarFile file = new JarFile(jar.toFile())) {
            JarEntry entry = file.stream()
                    .filter(e -> !e.isDirectory() && e.getName().startsWith(folder)
                            && e.getName().indexOf('/', folder.length()) < 0 && isLibrary(e.getName()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException(jar.getFileName() + " carries nothing in " + folder));
            String jarName = jar.getFileName().toString().replaceFirst("\\.jar$", "");
            Path dir = UserDirs.cache().resolve("opencv").resolve(jarName);
            Path target = dir.resolve(entry.getName().substring(folder.length()));
            if (Files.isRegularFile(target) && Files.size(target) == entry.getSize()) return target;
            Files.createDirectories(dir);
            Path part = Files.createTempFile(dir, "unpacking-", ".part");
            try (InputStream in = file.getInputStream(entry)) {
                Files.copy(in, part, StandardCopyOption.REPLACE_EXISTING);
                Files.move(part, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(part);
            }
            return target;
        } catch (IOException e) {
            throw new UncheckedIOException("could not unpack OpenCV from " + jar, e);
        }
    }

    /** Whether {@code name} is a native library: the jar's platform folders hold a README beside it. */
    static boolean isLibrary(String name) {
        return name.endsWith(".so") || name.endsWith(".dylib") || name.endsWith(".dll");
    }

    /** The jar OpenPnP's classes were loaded from; refused when they came from a folder. */
    private static Path openPnpJar() {
        try {
            Path at = Path.of(OpenCV.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (!Files.isRegularFile(at)) throw new IllegalStateException("OpenPnP was not loaded from a jar: " + at);
            return at;
        } catch (URISyntaxException | NullPointerException | SecurityException e) {
            throw new IllegalStateException("cannot tell where OpenPnP was loaded from", e);
        }
    }

    /**
     * The folder of the OpenPnP jar holding the library for {@code osName} and {@code osArch}
     * ({@code nu/pattern/opencv/linux/x86_64/}); empty for a platform it does not name.
     */
    static Optional<String> folder(String osName, String osArch) {
        String name = osName.toLowerCase(Locale.ROOT);
        String os = name.contains("linux") ? "linux"
                : name.contains("mac") || name.contains("darwin") ? "osx"
                : name.contains("windows") ? "windows" : null;
        String arch = switch (osArch.toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64" -> "x86_64";
            case "aarch64", "arm64" -> "ARMv8";
            case "arm" -> "ARMv7";
            case "x86", "i386", "i686" -> "x86_32";
            default -> null;
        };
        return os == null || arch == null ? Optional.empty()
                : Optional.of("nu/pattern/opencv/" + os + "/" + arch + "/");
    }
}
