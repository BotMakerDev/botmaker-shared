// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An APK's signer, read from its APK Signing Block; what an install refuses for it and for its processors. */
class ApkSignerTest {

    static final int V2 = 0x7109871a;
    static final int V3 = 0xf05368c0;
    static final byte[] CERT_V3 = "certificate of the rotated key".getBytes(StandardCharsets.US_ASCII);
    static final byte[] CERT_V2 = "certificate of the first key".getBytes(StandardCharsets.US_ASCII);

    @Test
    void readsTheV3SignerFirst(@TempDir Path dir) throws Exception {
        Path apk = dir.resolve("game.apk");
        Files.write(apk, signed(plain(), Map.of(V2, CERT_V2, V3, CERT_V3)));

        assertEquals(Optional.of(ApkSigner.hex(CERT_V3)), ApkSigner.sha256(apk));
    }

    @Test
    void readsTheV2SignerWhenThereIsNoV3(@TempDir Path dir) throws Exception {
        Path apk = dir.resolve("game.apk");
        Files.write(apk, signed(plain(), Map.of(V2, CERT_V2)));

        assertEquals(Optional.of(ApkSigner.hex(CERT_V2)), ApkSigner.sha256(apk));
    }

    @Test
    void anApkWithoutASigningBlockHasNoSigner(@TempDir Path dir) throws Exception {
        Path apk = dir.resolve("game.apk");
        Files.write(apk, plain());

        assertEquals(Optional.empty(), ApkSigner.sha256(apk));
    }

    @Test
    void aBlockWhoseLengthsLieHasNoSigner() {
        byte[] pairs = pair(V3, CERT_V3);
        // The signers' length now claims more than the pair holds.
        ByteBuffer.wrap(pairs).order(ByteOrder.LITTLE_ENDIAN).putInt(12, 1 << 20);

        assertEquals(Optional.empty(), ApkSigner.certificate(pairs, V3));
        assertEquals(Optional.empty(), ApkSigner.certificate(Arrays.copyOf(pair(V3, CERT_V3), 10), V3));
    }

    @Test
    void anXapkCarriesItsSignerAndTheProcessorsOfItsNativeCode(@TempDir Path dir) throws Exception {
        byte[] base = signed(ApkIconTest.zip(new String[]{"AndroidManifest.xml"},
                new byte[][]{ApkLabelTest.manifestWithPackage(ApkLabelTest.literalLabel())}), Map.of(V2, CERT_V2));
        byte[] split = signed(ApkIconTest.zip(new String[]{"lib/arm64-v8a/libil2cpp.so", "lib/arm64-v8a/libunity.so"},
                new byte[][]{new byte[4], new byte[4]}), Map.of(V2, CERT_V2));
        Path file = dir.resolve("game.xapk");
        Files.write(file, ApkIconTest.zip(new String[]{"com.example.solitaire.apk", "config.arm64_v8a.apk"},
                new byte[][]{base, split}));

        try (ApkFile apk = ApkFile.open(file)) {
            assertEquals(ApkSigner.hex(CERT_V2), apk.signer());
            assertEquals(List.of("arm64-v8a"), apk.abis());
        }
    }

    @Test
    void anArchivesSignerIsReadInPlaceWhetherItsApksAreStoredOrCompressed(@TempDir Path dir) throws Exception {
        byte[] base = signed(ApkIconTest.zip(new String[]{"AndroidManifest.xml"},
                new byte[][]{ApkLabelTest.manifestWithPackage(ApkLabelTest.literalLabel())}), Map.of(V3, CERT_V3));
        Path stored = dir.resolve("stored.xapk");
        Files.write(stored, storedZip("com.example.solitaire.apk", base));
        Path compressed = dir.resolve("compressed.xapk");
        Files.write(compressed, ApkIconTest.zip(new String[]{"com.example.solitaire.apk"}, new byte[][]{base}));

        assertEquals(ApkSigner.hex(CERT_V3), ApkFile.signerOf(stored));
        assertEquals(ApkSigner.hex(CERT_V3), ApkFile.signerOf(compressed));
        assertTrue(ApkFile.signedBy(stored, ApkSigner.hex(CERT_V3)));
        assertTrue(ApkFile.signedBy(stored, ""));
        assertFalse(ApkFile.signedBy(stored, ApkSigner.hex(CERT_V2)));
    }

    private static byte[] storedZip(String name, byte[] content) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            ZipEntry entry = new ZipEntry(name);
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(content.length);
            CRC32 crc = new CRC32();
            crc.update(content);
            entry.setCrc(crc.getValue());
            zip.putNextEntry(entry);
            zip.write(content);
            zip.closeEntry();
        }
        return out.toByteArray();
    }

    @Test
    void anAppRunsOnADeviceThatListsOneOfItsProcessors() {
        List<String> translating = List.of("x86_64", "x86", "arm64-v8a", "armeabi-v7a", "armeabi");
        assertTrue(ApkFile.runsOn(List.of("arm64-v8a"), translating));
        assertFalse(ApkFile.runsOn(List.of("armeabi-v7a"), List.of("x86_64", "arm64-v8a")));
        assertTrue(ApkFile.runsOn(List.of(), List.of("x86_64")), "no native code runs anywhere");
        assertTrue(ApkFile.runsOn(List.of("arm64-v8a"), List.of()), "a device that does not say is not refused");
        assertEquals("arm64-v8a", ApkFile.abiOf("lib/arm64-v8a/libgame.so"));
        assertEquals(null, ApkFile.abiOf("assets/lib/x/readme.txt"));
    }

    @Test
    void anInstallRefusesAnotherSignerOnlyWhenOneIsPinned() {
        ApkFile signedByA = apk("aa11");
        ApkFile unsigned = apk("");

        assertEquals(Optional.empty(), EmulatorInstall.wrongSigner(signedByA, ""));
        assertEquals(Optional.empty(), EmulatorInstall.wrongSigner(unsigned, null));
        assertEquals(Optional.empty(), EmulatorInstall.wrongSigner(signedByA, "AA11"));
        assertTrue(EmulatorInstall.wrongSigner(signedByA, "bb22").orElseThrow().contains("another publisher"));
        assertTrue(EmulatorInstall.wrongSigner(unsigned, "bb22").orElseThrow().contains("no signature"));
    }

    private static ApkFile apk(String signer) {
        return new ApkFile("com.example.game", "Game", List.of(), List.of(), null, 41, "1.4.1", signer, List.of());
    }

    private static byte[] plain() throws Exception {
        return ApkIconTest.zip(new String[]{"classes.dex"}, new byte[][]{new byte[16]});
    }

    /** {@code zip} with an APK Signing Block of {@code certificates} (pair id to certificate) before its directory. */
    static byte[] signed(byte[] zip, Map<Integer, byte[]> certificates) {
        ByteArrayOutputStream pairs = new ByteArrayOutputStream();
        new LinkedHashMap<>(certificates).forEach((id, cert) -> pairs.writeBytes(pair(id, cert)));
        long size = pairs.size() + 24L;
        ByteBuffer block = le(8 + pairs.size() + 24).putLong(size).put(pairs.toByteArray()).putLong(size)
                .put("APK Sig Block 42".getBytes(StandardCharsets.US_ASCII));

        int eocd = lastEocd(zip);
        ByteBuffer z = ByteBuffer.wrap(zip).order(ByteOrder.LITTLE_ENDIAN);
        int central = z.getInt(eocd + 16);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(zip, 0, central);
        out.writeBytes(block.array());
        out.write(zip, central, zip.length - central);
        byte[] result = out.toByteArray();
        ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN).putInt(eocd + block.capacity() + 16,
                central + block.capacity());
        return result;
    }

    /** One pair: its length, its id, and a value of one signer holding one certificate. */
    static byte[] pair(int id, byte[] cert) {
        byte[] certificates = prefixed(prefixed(cert));
        byte[] signedData = concat(prefixed(new byte[0]), certificates);
        byte[] signer = concat(prefixed(signedData), prefixed(new byte[0]), prefixed(new byte[0]));
        byte[] value = prefixed(prefixed(signer));
        return le(12 + value.length).putLong(4 + value.length).putInt(id).put(value).array();
    }

    private static byte[] prefixed(byte[] bytes) {
        return le(4 + bytes.length).putInt(bytes.length).put(bytes).array();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) out.writeBytes(part);
        return out.toByteArray();
    }

    private static ByteBuffer le(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static int lastEocd(byte[] zip) {
        for (int i = zip.length - 22; i >= 0; i--) {
            if (zip[i] == 0x50 && zip[i + 1] == 0x4b && zip[i + 2] == 0x05 && zip[i + 3] == 0x06) return i;
        }
        throw new IllegalArgumentException("no end of central directory");
    }
}
