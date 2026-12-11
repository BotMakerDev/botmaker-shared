// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Who signed an APK: the SHA-256 of its signing certificate, read from the APK Signing Block that sits just before
 * the ZIP's central directory (2026-12-11). The v3 scheme's first signer is read, else the v2 scheme's; a v1-only
 * APK has no block and answers empty.
 *
 * <p>Nothing here verifies the signature: Android does at install, and refuses an APK whose block lies. So the
 * certificate read before an install is the one Android will hold, which is all a pin compares.
 *
 * <p>Never throws: a missing or malformed block is an empty answer.
 */
public final class ApkSigner {

    private static final byte[] MAGIC = "APK Sig Block 42".getBytes(StandardCharsets.US_ASCII);
    private static final int V2 = 0x7109871a;
    private static final int V3 = 0xf05368c0;
    /** A ceiling on the block read; a real one is a few kilobytes, padded to 4 KB. */
    private static final int BLOCK_MAX = 16 << 20;

    private ApkSigner() {}

    /** The signer of the APK file {@code apk} on this computer. */
    public static Optional<String> sha256(Path apk) {
        try (FileChannel channel = FileChannel.open(apk, StandardOpenOption.READ)) {
            return sha256(ApkFile.reader(channel));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /** The signer of {@code packageName}'s installed base APK on {@code device}. */
    public static Optional<String> installed(AdbDevice device, String packageName) {
        ApkZip.Reader reader = device.apkReader(packageName);
        return reader == null ? Optional.empty() : sha256(reader);
    }

    /** The signer of the APK {@code reader} reads. */
    static Optional<String> sha256(ApkZip.Reader reader) {
        try {
            long central = ApkZip.centralOffset(reader);
            if (central < 32) return Optional.empty();
            byte[] footer = reader.read(central - 24, 24);
            if (footer.length < 24 || !Arrays.equals(footer, 8, 24, MAGIC, 0, 16)) return Optional.empty();
            long blockSize = le(footer).getLong(0);
            // The size counts everything after its own leading copy: the pairs, the trailing size and the magic.
            if (blockSize < 24 || blockSize > BLOCK_MAX || blockSize + 8 > central) return Optional.empty();
            byte[] pairs = reader.read(central - blockSize, (int) (blockSize - 24));
            if (pairs.length != blockSize - 24) return Optional.empty();
            return certificate(pairs, V3).or(() -> certificate(pairs, V2)).map(ApkSigner::hex);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /** The first certificate of the first signer in the pair {@code id}, or empty. Pure. */
    static Optional<byte[]> certificate(byte[] pairs, int id) {
        try {
            ByteBuffer block = le(pairs);
            while (block.remaining() >= 12) {
                long length = block.getLong();
                if (length < 4 || length > block.remaining()) return Optional.empty();
                int pairId = block.getInt();
                ByteBuffer value = slice(block, (int) length - 4);
                if (pairId != id) continue;
                ByteBuffer signers = prefixed(value);
                ByteBuffer signer = prefixed(signers);
                ByteBuffer signedData = prefixed(signer);
                prefixed(signedData); // the digests
                ByteBuffer certificates = prefixed(signedData);
                ByteBuffer first = prefixed(certificates);
                byte[] der = new byte[first.remaining()];
                first.get(der);
                return der.length == 0 ? Optional.empty() : Optional.of(der);
            }
            return Optional.empty();
        } catch (RuntimeException malformed) {
            return Optional.empty();
        }
    }

    /** A uint32-length-prefixed part of {@code buffer}, consumed from it. */
    private static ByteBuffer prefixed(ByteBuffer buffer) {
        int length = buffer.getInt();
        if (length < 0 || length > buffer.remaining()) throw new IllegalArgumentException("bad length " + length);
        return slice(buffer, length);
    }

    private static ByteBuffer slice(ByteBuffer buffer, int length) {
        ByteBuffer part = buffer.slice(buffer.position(), length).order(ByteOrder.LITTLE_ENDIAN);
        buffer.position(buffer.position() + length);
        return part;
    }

    private static ByteBuffer le(byte[] bytes) {
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    static String hex(byte[] der) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(der));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
