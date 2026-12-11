// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import com.android.apksig.ApkVerifier;
import com.android.apksig.SigningCertificateLineage;
import com.android.apksig.util.DataSink;
import com.android.apksig.util.DataSource;
import com.android.apksig.util.DataSources;
import com.botmaker.shared.tools.UserDirs;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Who signed an APK, checked as Android checks it (2026-12-11): Google's apksig verifies every scheme the APK carries
 * (v1, v2, v3, v3.1), and the answer is the SHA-256 of the signing certificate with the keys it was rotated from.
 *
 * <p>An APK that does not verify, or whose schemes name keys no rotation links, answers empty: a block may carry a
 * certificate Android never checks beside the one it does, and only agreement leaves none to pass a pin.
 *
 * <p>Never throws.
 */
public final class ApkSigner {

    /**
     * A verified signer.
     *
     * @param sha256  the signing certificate's SHA-256, lowercase hex
     * @param lineage the SHA-256 of each key it was rotated from, oldest first; empty without rotation
     */
    public record Signer(String sha256, List<String> lineage) {
        public Signer {
            sha256 = sha256 == null ? "" : sha256.strip().toLowerCase(Locale.ROOT);
            lineage = List.copyOf(lineage);
        }

        /** Whether {@code pin} is blank (any signer) or this key or one it was rotated from. */
        public boolean accepts(String pin) {
            if (pin == null || pin.isBlank()) return true;
            String wanted = pin.strip().toLowerCase(Locale.ROOT);
            return wanted.equals(sha256) || lineage.contains(wanted);
        }
    }

    /** Read chunk of a {@link ApkZip.Reader} fed to apksig. */
    private static final int CHUNK = 1 << 20;

    private ApkSigner() {}

    /** The signer of the APK file {@code apk} on this computer. */
    public static Optional<Signer> read(Path apk) {
        return read(apk, 0);
    }

    /** The signer of {@code apk} as an Android of API level {@code sdk} checks it; every level when it is 0 or less. */
    static Optional<Signer> read(Path apk, int sdk) {
        try (FileChannel channel = FileChannel.open(apk, StandardOpenOption.READ)) {
            return verify(DataSources.asDataSource(channel), sdk);
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /** The signer of the APK {@code reader} reads. */
    static Optional<Signer> read(ApkZip.Reader reader) {
        long size = reader.size();
        return size <= 0 ? Optional.empty() : verify(new ReaderSource(reader, 0, size), 0);
    }

    /**
     * What {@link #installed} found of an installed game.
     *
     * @param copied whether its base APK reached this computer; one copied whose signer is empty did not verify
     * @param signer its signer, verified at the device's own API level
     */
    public record Installed(boolean copied, Optional<Signer> signer) {
        public static final Installed UNREAD = new Installed(false, Optional.empty());

        /** Copied, yet not signed as Android checks it on that device: not the file Android installed, or broken. */
        public boolean unverified() {
            return copied && signer.isEmpty();
        }
    }

    /**
     * The signer of {@code packageName}'s installed base APK on {@code device}: the file is copied here and verified at
     * the device's API level only, as its Android did at install (a scheme only older Androids check is no reason to
     * doubt it, 2026-12-11), once per installed file (its on-device path changes with each install).
     */
    public static Installed installed(AdbDevice device, String packageName) {
        String path = device.apkPath(packageName);
        if (path == null) return Installed.UNREAD;
        String key = device.endpoint() + "|" + path + "|" + device.fileSize(path);
        Installed known = INSTALLED.get(key);
        if (known != null) return known;
        // A level not read would check every Android's schemes, and doubt a file the device's own Android accepted.
        int sdk = device.apiLevel();
        if (sdk <= 0) return Installed.UNREAD;
        Installed read = pulled(device, path, sdk);
        if (read.copied()) INSTALLED.put(key, read);
        return read;
    }

    /** {@link #installed}'s answers by device, on-device path and size. */
    private static final Map<String, Installed> INSTALLED = new ConcurrentHashMap<>();

    private static Installed pulled(AdbDevice device, String path, int sdk) {
        Path dir = null;
        try {
            Files.createDirectories(UserDirs.cache());
            dir = Files.createTempDirectory(UserDirs.cache(), "signer-");
            File copy = dir.resolve("base.apk").toFile();
            device.pull(path, copy);
            if (!copy.isFile() || copy.length() == 0) return Installed.UNREAD;
            return new Installed(true, read(copy.toPath(), sdk));
        } catch (IOException | RuntimeException e) {
            return Installed.UNREAD;
        } finally {
            if (dir != null) {
                try {
                    Files.deleteIfExists(dir.resolve("base.apk"));
                    Files.deleteIfExists(dir);
                } catch (IOException ignored) {
                    // a leftover copy in the cache is harmless
                }
            }
        }
    }

    private static Optional<Signer> verify(DataSource apk, int sdk) {
        try {
            ApkVerifier.Builder verifier = new ApkVerifier.Builder(apk);
            if (sdk > 0) verifier.setMinCheckedPlatformVersion(sdk).setMaxCheckedPlatformVersion(sdk);
            return signer(verifier.build().verify());
        } catch (Exception | LinkageError | OutOfMemoryError e) {
            // A crafted file whose directory claims more than memory holds is no signer either: fails closed.
            return Optional.empty();
        }
    }

    /**
     * The one signer a verified {@code result} names: the newest scheme's key, which every signer of that scheme
     * shares, and which every other scheme's key is, or was rotated from. Else empty.
     */
    static Optional<Signer> signer(ApkVerifier.Result result) {
        if (!result.isVerified()) return Optional.empty();
        List<List<X509Certificate>> schemes = new ArrayList<>();
        List<SigningCertificateLineage> lineages = new ArrayList<>();
        schemes.add(result.getV31SchemeSigners().stream().map(ApkVerifier.Result.V3SchemeSignerInfo::getCertificate).toList());
        schemes.add(result.getV3SchemeSigners().stream().map(ApkVerifier.Result.V3SchemeSignerInfo::getCertificate).toList());
        schemes.add(result.getV2SchemeSigners().stream().map(ApkVerifier.Result.V2SchemeSignerInfo::getCertificate).toList());
        schemes.add(result.getV1SchemeSigners().stream().map(ApkVerifier.Result.V1SchemeSignerInfo::getCertificate).toList());
        result.getV31SchemeSigners().forEach(s -> lineages.add(s.getSigningCertificateLineage()));
        result.getV3SchemeSigners().forEach(s -> lineages.add(s.getSigningCertificateLineage()));
        try {
            List<String> newest = null;
            for (List<X509Certificate> scheme : schemes) {
                if (scheme.isEmpty()) continue;
                newest = scheme.stream().map(ApkSigner::hex).distinct().toList();
                break;
            }
            if (newest == null || newest.size() != 1) return Optional.empty();
            String sha256 = newest.getFirst();
            Set<String> past = new LinkedHashSet<>();
            for (SigningCertificateLineage lineage : lineages) {
                if (lineage == null) continue;
                for (X509Certificate certificate : lineage.getCertificatesInLineage()) past.add(hex(certificate));
            }
            past.remove(sha256);
            for (List<X509Certificate> scheme : schemes) {
                for (X509Certificate certificate : scheme) {
                    String hex = hex(certificate);
                    if (!hex.equals(sha256) && !past.contains(hex)) return Optional.empty();
                }
            }
            return Optional.of(new Signer(sha256, List.copyOf(past)));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    static String hex(X509Certificate certificate) {
        try {
            return hex(certificate.getEncoded());
        } catch (CertificateEncodingException e) {
            throw new IllegalArgumentException(e);
        }
    }

    static String hex(byte[] der) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(der));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** An {@link ApkZip.Reader}'s bytes as apksig reads them: a short read is an {@link IOException}. */
    private record ReaderSource(ApkZip.Reader reader, long base, long size) implements DataSource {

        @Override
        public void feed(long offset, long length, DataSink sink) throws IOException {
            check(offset, length);
            for (long done = 0; done < length; ) {
                int part = (int) Math.min(CHUNK, length - done);
                sink.consume(bytes(offset + done, part), 0, part);
                done += part;
            }
        }

        @Override
        public ByteBuffer getByteBuffer(long offset, int length) throws IOException {
            check(offset, length);
            return ByteBuffer.wrap(bytes(offset, length));
        }

        @Override
        public void copyTo(long offset, int length, ByteBuffer dest) throws IOException {
            check(offset, length);
            dest.put(bytes(offset, length));
        }

        @Override
        public DataSource slice(long offset, long length) {
            if (offset < 0 || length < 0 || offset + length > size) {
                throw new IndexOutOfBoundsException("slice " + offset + "+" + length + " of " + size);
            }
            return new ReaderSource(reader, base + offset, length);
        }

        private byte[] bytes(long offset, int length) throws IOException {
            byte[] read = reader.read(base + offset, length);
            if (read == null || read.length != length) throw new IOException("short read at " + (base + offset));
            return read;
        }

        private void check(long offset, long length) {
            if (offset < 0 || length < 0 || offset + length > size) {
                throw new IndexOutOfBoundsException("read " + offset + "+" + length + " of " + size);
            }
        }
    }
}
