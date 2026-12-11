// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import com.android.apksig.SigningCertificateLineage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An APK's signer, verified by apksig on APKs apksig signs here with keys the JDK's keytool makes; what an install
 * refuses for it and for its processors.
 */
class ApkSignerTest {

    private static final char[] PASS = "test-pass".toCharArray();
    private static final byte[] DEX = "dex\n035 test body".getBytes(StandardCharsets.US_ASCII);

    /** One key: its private half and its self-signed certificate. */
    private record Key(PrivateKey key, X509Certificate certificate) {
        String sha256() {
            return ApkSigner.hex(certificate);
        }
    }

    private static Key first;
    private static Key other;
    private static Key rotated;

    @BeforeAll
    static void keys(@TempDir Path dir) throws Exception {
        Path store = dir.resolve("keys.p12");
        for (String alias : List.of("first", "other", "rotated")) {
            Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                    "-genkeypair", "-keystore", store.toString(), "-storetype", "PKCS12", "-storepass",
                    new String(PASS), "-alias", alias, "-keyalg", "RSA", "-keysize", "2048",
                    "-dname", "CN=" + alias, "-validity", "3650").redirectErrorStream(true).start();
            keytool.getInputStream().transferTo(ByteArrayOutputStream.nullOutputStream());
            assertTrue(keytool.waitFor(60, TimeUnit.SECONDS) && keytool.exitValue() == 0, "keytool made " + alias);
        }
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = new FileInputStream(store.toFile())) {
            keys.load(in, PASS);
        }
        first = key(keys, "first");
        other = key(keys, "other");
        rotated = key(keys, "rotated");
    }

    @Test
    void aSignedApkGivesItsSigner(@TempDir Path dir) throws Exception {
        Path apk = sign(dir, base(), List.of(first), null);

        ApkSigner.Signer signer = ApkSigner.read(apk).orElseThrow();
        assertEquals(first.sha256(), signer.sha256());
        assertEquals(List.of(), signer.lineage());
        assertTrue(signer.accepts(first.sha256().toUpperCase(Locale.ROOT)));
        assertTrue(signer.accepts(""));
        assertFalse(signer.accepts(other.sha256()));
    }

    @Test
    void anUnsignedApkHasNoSigner(@TempDir Path dir) throws Exception {
        Path apk = dir.resolve("game.apk");
        Files.write(apk, base());

        assertEquals(Optional.empty(), ApkSigner.read(apk));
    }

    @Test
    void anApkChangedAfterSigningHasNoSigner(@TempDir Path dir) throws Exception {
        Path apk = sign(dir, base(), List.of(first), null);
        byte[] bytes = Files.readAllBytes(apk);
        bytes[indexOf(bytes, DEX) + DEX.length - 1] ^= 0x55;
        Files.write(apk, bytes);

        assertEquals(Optional.empty(), ApkSigner.read(apk), "the signature no longer verifies");
    }

    /**
     * An APK with no v1 signature and no minSdk fails for the Androids before 7, which check only v1; the device's own
     * Android checks v2 and v3, as at its install.
     */
    @Test
    void anInstalledApkIsVerifiedAtItsDevicesApiLevel(@TempDir Path dir) throws Exception {
        Path apk = sign(dir, base(), List.of(first), null, false);

        assertEquals(Optional.empty(), ApkSigner.read(apk), "every Android level: v1 is missing");
        assertEquals(first.sha256(), ApkSigner.read(apk, 30).orElseThrow().sha256(), "Android 11 checks v2 and v3");
        assertTrue(new ApkSigner.Installed(true, Optional.empty()).unverified());
        assertFalse(ApkSigner.Installed.UNREAD.unverified(), "nothing copied is not unverified");
    }

    @Test
    void aRotatedKeyStillAcceptsThePinOfTheKeyItWasRotatedFrom(@TempDir Path dir) throws Exception {
        SigningCertificateLineage lineage = new SigningCertificateLineage.Builder(lineageSigner(first),
                lineageSigner(rotated)).build();
        Path apk = sign(dir, base(), List.of(first, rotated), lineage);

        ApkSigner.Signer signer = ApkSigner.read(apk).orElseThrow();
        assertEquals(rotated.sha256(), signer.sha256());
        assertTrue(signer.accepts(first.sha256()), "the bot was mapped before the rotation");
        assertTrue(signer.accepts(rotated.sha256()));
        assertFalse(signer.accepts(other.sha256()));
    }

    @Test
    void anXapkCarriesItsSignerAndTheProcessorsOfItsNativeCode(@TempDir Path dir) throws Exception {
        byte[] baseApk = Files.readAllBytes(sign(dir.resolve("b"), base(), List.of(first), null));
        byte[] split = Files.readAllBytes(sign(dir.resolve("s"), stored(
                new String[]{"AndroidManifest.xml", "lib/arm64-v8a/libil2cpp.so", "lib/arm64-v8a/libunity.so"},
                new byte[][]{manifest(), new byte[4], new byte[4]}), List.of(first), null));
        Path file = dir.resolve("game.xapk");
        Files.write(file, ApkIconTest.zip(new String[]{"com.example.solitaire.apk", "config.arm64_v8a.apk"},
                new byte[][]{baseApk, split}));

        try (ApkFile apk = ApkFile.open(file)) {
            assertEquals(first.sha256(), apk.signer().sha256());
            assertEquals(List.of("arm64-v8a"), apk.abis());
        }
    }

    @Test
    void anArchivesSignerIsReadWhetherItsApksAreStoredOrCompressed(@TempDir Path dir) throws Exception {
        byte[] baseApk = Files.readAllBytes(sign(dir.resolve("b"), base(), List.of(first), null));
        Path storedXapk = dir.resolve("stored.xapk");
        Files.write(storedXapk, stored(new String[]{"com.example.solitaire.apk"}, new byte[][]{baseApk}));
        Path compressed = dir.resolve("compressed.xapk");
        Files.write(compressed, ApkIconTest.zip(new String[]{"com.example.solitaire.apk"}, new byte[][]{baseApk}));

        assertEquals(first.sha256(), ApkFile.signerOf(storedXapk).sha256());
        assertEquals(first.sha256(), ApkFile.signerOf(compressed).sha256());
        assertTrue(ApkFile.signedBy(storedXapk, first.sha256()));
        assertTrue(ApkFile.signedBy(storedXapk, ""));
        assertFalse(ApkFile.signedBy(storedXapk, other.sha256()));
    }

    @Test
    void anAppRunsOnADeviceThatListsOneOfItsProcessors() {
        List<String> translating = List.of("x86_64", "x86", "arm64-v8a", "armeabi-v7a", "armeabi");
        assertTrue(ApkFile.runsOn(List.of("arm64-v8a"), translating));
        assertFalse(ApkFile.runsOn(List.of("armeabi-v7a"), List.of("x86_64", "arm64-v8a")));
        assertTrue(ApkFile.runsOn(List.of(), List.of("x86_64")), "no native code runs anywhere");
        assertTrue(ApkFile.runsOn(List.of("arm64-v8a"), List.of()), "a device that does not say is not refused");
        assertEquals("arm64-v8a", ApkFile.abiOf("lib/arm64-v8a/libgame.so"));
        assertNull(ApkFile.abiOf("assets/lib/x/readme.txt"));
    }

    @Test
    void anInstallRefusesAnotherSignerOnlyWhenOneIsPinned() {
        ApkFile signedByA = apk(new ApkSigner.Signer("aa11", List.of("0011")));
        ApkFile unsigned = apk(ApkFile.UNSIGNED);

        assertEquals(Optional.empty(), EmulatorInstall.wrongSigner(signedByA, ""));
        assertEquals(Optional.empty(), EmulatorInstall.wrongSigner(unsigned, null));
        assertEquals(Optional.empty(), EmulatorInstall.wrongSigner(signedByA, "AA11"));
        assertEquals(Optional.empty(), EmulatorInstall.wrongSigner(signedByA, "0011"), "a key it was rotated from");
        assertTrue(EmulatorInstall.wrongSigner(signedByA, "bb22").orElseThrow().contains("another publisher"));
        assertTrue(EmulatorInstall.wrongSigner(unsigned, "bb22").orElseThrow().contains("no signature"));
    }

    private static byte[] base() throws Exception {
        return stored(new String[]{"AndroidManifest.xml", "classes.dex"}, new byte[][]{manifest(), DEX});
    }

    private static byte[] manifest() {
        return ApkLabelTest.manifestWithPackage(ApkLabelTest.literalLabel());
    }

    /** {@code unsigned} signed by {@code signers} (several only with a rotation {@code lineage}), with v1, v2 and v3. */
    private static Path sign(Path dir, byte[] unsigned, List<Key> signers, SigningCertificateLineage lineage)
            throws Exception {
        return sign(dir, unsigned, signers, lineage, true);
    }

    /** As above; v1 only when {@code v1}. */
    private static Path sign(Path dir, byte[] unsigned, List<Key> signers, SigningCertificateLineage lineage,
                             boolean v1) throws Exception {
        Files.createDirectories(dir);
        Path in = dir.resolve("unsigned.apk");
        Path out = dir.resolve("signed.apk");
        Files.write(in, unsigned);
        // apksig's signer shares its class name with ours: the one real name clash here.
        List<com.android.apksig.ApkSigner.SignerConfig> configs = signers.stream()
                .map(k -> new com.android.apksig.ApkSigner.SignerConfig.Builder(
                        k.certificate().getSubjectX500Principal().getName(), k.key(), List.of(k.certificate())).build())
                .toList();
        com.android.apksig.ApkSigner.Builder builder = new com.android.apksig.ApkSigner.Builder(configs)
                .setInputApk(in.toFile()).setOutputApk(out.toFile())
                .setV1SigningEnabled(v1).setV2SigningEnabled(true).setV3SigningEnabled(true);
        if (lineage != null) builder.setSigningCertificateLineage(lineage);
        builder.build().sign();
        return out;
    }

    private static SigningCertificateLineage.SignerConfig lineageSigner(Key key) {
        return new SigningCertificateLineage.SignerConfig.Builder(key.key(), key.certificate()).build();
    }

    private static Key key(KeyStore keys, String alias) throws Exception {
        return new Key((PrivateKey) keys.getKey(alias, PASS), (X509Certificate) keys.getCertificate(alias));
    }

    private static ApkFile apk(ApkSigner.Signer signer) {
        return new ApkFile("com.example.game", "Game", List.of(), List.of(), null, 41, "1.4.1", signer, List.of());
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        throw new IllegalArgumentException("not found");
    }

    /** A ZIP whose entries are stored, so their bytes can be found and changed in place. */
    private static byte[] stored(String[] names, byte[][] contents) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (int i = 0; i < names.length; i++) {
                ZipEntry entry = new ZipEntry(names[i]);
                entry.setMethod(ZipEntry.STORED);
                entry.setSize(contents[i].length);
                CRC32 crc = new CRC32();
                crc.update(contents[i]);
                entry.setCrc(crc.getValue());
                zip.putNextEntry(entry);
                zip.write(contents[i]);
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
