// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.emulator.reference.ReferenceDevice.EmulatorBuild;
import com.botmaker.shared.emulator.reference.ReferenceDevice.EmulatorVersion;
import com.botmaker.shared.emulator.reference.ReferenceDevice.HostPlatform;
import com.botmaker.shared.emulator.reference.ReferenceDevice.Zip;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmulatorDownloadTest {

    private static final long BUILD = 16740729L;
    private static final HostPlatform LINUX = HostPlatform.LINUX_X64;

    @TempDir
    Path cache;

    private HttpServer server;
    private final AtomicInteger hits = new AtomicInteger();
    private byte[] served;
    private final List<String> said = new ArrayList<>();

    @BeforeEach
    void serve() throws IOException {
        served = zip();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/repository/emulator-linux_x64-" + BUILD + ".zip", exchange -> {
            hits.incrementAndGet();
            exchange.sendResponseHeaders(200, served.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(served);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void pinnedBuildIsFetchedOnce() throws Exception {
        EmulatorBuild pinned = build(sha256(served), served.length);

        Path first = assertInstanceOf(EmulatorDownload.Ready.class, fetch(pinned)).emulator();
        Path again = assertInstanceOf(EmulatorDownload.Ready.class, fetch(pinned)).emulator();

        assertEquals(first, again);
        assertEquals(1, hits.get(), "the second run finds the build in the cache");
        assertEquals(cache.resolve("16740729/emulator/emulator"), first);
        assertEquals(1, said.size(), said.toString());
        assertTrue(Files.isRegularFile(cache.resolve("16740729/emulator/bin64/mkfs.ext4")));
        assertFalse(Files.exists(cache.resolve("emulator-linux_x64-16740729.zip")), "the zip goes once unzipped");
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            assertTrue(Files.isExecutable(cache.resolve("16740729/emulator/bin64/mkfs.ext4")),
                    "a helper keeps the mode its zip gave it, dot in its name and all");
        }
    }

    @Test
    void wrongEmulatorZipIsRefused() {
        EmulatorBuild pinned = build("0".repeat(64), served.length);

        EmulatorDownload.Refused refused = assertInstanceOf(EmulatorDownload.Refused.class, fetch(pinned));

        assertTrue(refused.why().contains("is not the zip the reference pins"), refused.why());
        assertFalse(Files.exists(cache.resolve("16740729")), "nothing of a wrong zip is unzipped");
    }

    @Test
    void aBuildGoogleNoLongerServesIsRefused() throws Exception {
        server.removeContext("/repository/emulator-linux_x64-" + BUILD + ".zip");
        EmulatorBuild pinned = build(sha256(served), served.length);

        EmulatorDownload.Refused refused = assertInstanceOf(EmulatorDownload.Refused.class, fetch(pinned));

        assertTrue(refused.why().contains("could not be fetched from Google"), refused.why());
    }

    @Test
    void aPcGoogleServesNoBuildForIsRefused() throws Exception {
        EmulatorBuild pinned = build(sha256(served), served.length);

        EmulatorDownload.Result result = EmulatorDownload.fetch(pinned, HostPlatform.MAC_ARM64, cache, base(),
                said::add);

        assertTrue(assertInstanceOf(EmulatorDownload.Refused.class, result).why().contains("macOS (Apple silicon)"));
        assertEquals(0, hits.get());
    }

    @Test
    void aHalfUnzipIsDoneAgain() throws Exception {
        EmulatorBuild pinned = build(sha256(served), served.length);
        assertInstanceOf(EmulatorDownload.Ready.class, fetch(pinned));
        Files.delete(cache.resolve("16740729").resolve(EmulatorDownload.COMPLETE));

        assertInstanceOf(EmulatorDownload.Ready.class, fetch(pinned));

        assertEquals(2, hits.get());
        try (Stream<Path> files = Files.list(cache.resolve("16740729"))) {
            assertTrue(files.anyMatch(path -> path.endsWith(EmulatorDownload.COMPLETE)));
        }
    }

    /** A zip without Unix modes: zipfs says rwxrwxrwx, and nobody but the owner may write what is unzipped. */
    @Test
    void aZipWithoutModesIsWritableByItsOwnerOnly() throws Exception {
        Path zip = cache.resolve("plain.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("emulator/emulator"));
            out.write(1);
            out.closeEntry();
        }
        Path folder = cache.resolve("plain");

        EmulatorDownload.unzip(zip, folder);

        Path binary = folder.resolve("emulator/emulator");
        assertTrue(Files.isRegularFile(binary));
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Set<PosixFilePermission> mode = Files.getPosixFilePermissions(binary);
            assertFalse(mode.contains(PosixFilePermission.GROUP_WRITE) || mode.contains(PosixFilePermission.OTHERS_WRITE),
                    mode.toString());
            assertTrue(mode.contains(PosixFilePermission.OWNER_EXECUTE), mode.toString());
        }
    }

    /**
     * No class of the reference package starts Android Studio's emulator: a reference runs on its pinned build only.
     */
    @Test
    void androidStudiosEmulatorIsNeverStarted() throws IOException {
        Path sources = Path.of("src/main/java/com/botmaker/shared/emulator/reference");
        try (Stream<Path> files = Files.list(sources)) {
            for (Path file : files.toList()) {
                assertFalse(Files.readString(file).contains("AndroidSdk.emulator("), file.toString());
            }
        }
    }

    private EmulatorDownload.Result fetch(EmulatorBuild pinned) {
        return EmulatorDownload.fetch(pinned, LINUX, cache, base(), said::add);
    }

    private String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/repository/";
    }

    private static EmulatorBuild build(String sha256, long size) {
        return new EmulatorBuild(new EmulatorVersion(37, 2, 13), BUILD, Map.of(LINUX, new Zip(sha256, size)));
    }

    /** A zip shaped like Google's: one {@code emulator/} root, a helper with a dot in its name, Unix modes. */
    private static byte[] zip() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (String name : List.of("emulator/emulator", "emulator/bin64/mkfs.ext4", "emulator/lib64/libfoo.so")) {
                ZipEntry entry = new ZipEntry(name);
                out.putNextEntry(entry);
                out.write(name.getBytes());
                out.closeEntry();
            }
        }
        return withUnixModes(bytes.toByteArray());
    }

    /** {@code zip} with mode 0755 on every entry, as Info-ZIP writes it: "made by" Unix, the mode in the high bits. */
    private static byte[] withUnixModes(byte[] zip) {
        byte[] out = zip.clone();
        for (int i = 0; i + 46 <= out.length; i++) {
            if (out[i] == 0x50 && out[i + 1] == 0x4b && out[i + 2] == 0x01 && out[i + 3] == 0x02) {
                out[i + 5] = 3; // version made by: Unix
                int mode = 0100755 << 16;
                out[i + 38] = (byte) mode;
                out[i + 39] = (byte) (mode >>> 8);
                out[i + 40] = (byte) (mode >>> 16);
                out[i + 41] = (byte) (mode >>> 24);
            }
        }
        return out;
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
