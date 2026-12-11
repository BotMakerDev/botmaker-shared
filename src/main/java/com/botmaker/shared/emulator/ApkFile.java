// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import com.botmaker.shared.tools.UserDirs;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * An Android app as a file on this computer, ready to install: a plain {@code .apk}, or an {@code .xapk} /
 * {@code .apks} archive of split APKs (and, in an {@code .xapk}, the game's {@code Android/obb} data). The
 * archive's APKs are extracted to a temporary folder, which {@link #close()} removes.
 *
 * <p>Its package and name are read out of the APKs themselves ({@link ApkLabel}): they are what the installed
 * app is picked by afterwards, and an archive's own {@code manifest.json} is only the fallback.
 *
 * @param packageName the app's package, e.g. {@code com.supercell.clashofclans}
 * @param label       its name as the launcher shows it, or {@code null}
 * @param apks        the APK files to install together: one for a plain {@code .apk}, the base and its splits
 * @param obbs        expansion files to copy to the device after the install
 * @param extracted   the temporary folder an archive was extracted to, or {@code null} for a plain {@code .apk}
 * @param versionCode the {@code versionCode} Android compares, {@code 0} when the file says none
 * @param versionName the version people read, or {@code null}
 * @param signer      who signed its APKs, verified ({@link ApkSigner}); {@link #UNSIGNED} when none verifies
 * @param abis        the processors its native code is built for, from the {@code lib/<abi>/} folders of its
 *                    APKs; empty when it has no native code and runs on any
 */
public record ApkFile(String packageName, String label, List<Path> apks, List<Obb> obbs, Path extracted,
                      long versionCode, String versionName, ApkSigner.Signer signer, List<String> abis)
        implements AutoCloseable {

    /** No signer verified. */
    public static final ApkSigner.Signer UNSIGNED = new ApkSigner.Signer("", List.of());

    /** One expansion file: where it was extracted, and where on the device it goes. */
    public record Obb(Path local, String devicePath) {}

    private static final Pattern JSON_PACKAGE = Pattern.compile("\"package_name\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern JSON_NAME = Pattern.compile("\"name\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern JSON_VERSION_CODE = Pattern.compile("\"version_code\"\\s*:\\s*\"?(\\d+)");
    private static final Pattern JSON_VERSION_NAME = Pattern.compile("\"version_name\"\\s*:\\s*\"([^\"]+)\"");
    private static final String OBB_PREFIX = "Android/obb/";

    public ApkFile {
        apks = List.copyOf(apks);
        obbs = List.copyOf(obbs);
        signer = signer == null ? UNSIGNED : signer;
        abis = List.copyOf(abis);
    }

    /**
     * Reads {@code file}. Throws with a sentence a UI can show when it isn't an Android app this can install.
     */
    public static ApkFile open(Path file) throws IOException {
        if (file == null || !Files.isRegularFile(file)) throw new IOException("There is no file at " + file + ".");
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".apk")) {
            ApkLabel.ApkFacts facts = facts(file);
            if (facts == null) throw new IOException(file.getFileName() + " isn't an Android app (no manifest in it).");
            return new ApkFile(facts.packageName(), facts.label(), List.of(file), List.of(), null,
                    facts.version().code(), facts.version().name(), signer(List.of(file)), abis(List.of(file)));
        }
        if (name.endsWith(".xapk") || name.endsWith(".apks")) return openArchive(file);
        throw new IOException(file.getFileName() + " isn't an .apk, .xapk or .apks file.");
    }

    private static ApkFile openArchive(Path file) throws IOException {
        Path folder = UserDirs.workFolder("apk-");
        try (ZipFile zip = new ZipFile(file.toFile())) {
            List<Path> apks = new ArrayList<>();
            List<Obb> obbs = new ArrayList<>();
            String manifestJson = null;
            int n = 0;
            for (ZipEntry entry : zip.stream().toList()) {
                if (entry.isDirectory()) continue;
                String entryName = entry.getName().replace('\\', '/');
                // bundletool's standalones/ are whole-app alternatives to the splits, not more of them: installed
                // together with the splits, the session has two base APKs and Android refuses it.
                if (entryName.startsWith("standalones/")) continue;
                if (entryName.toLowerCase(Locale.ROOT).endsWith(".apk")) {
                    // Numbered, not named after the entry: the archive's paths never reach this computer's disk.
                    Path apk = folder.resolve((n++) + ".apk");
                    copy(zip, entry, apk);
                    apks.add(apk);
                } else if (entryName.startsWith(OBB_PREFIX) && safe(entryName)) {
                    Path obb = folder.resolve("obb-" + (n++));
                    copy(zip, entry, obb);
                    obbs.add(new Obb(obb, "/sdcard/" + entryName));
                } else if (entryName.equals("manifest.json")) {
                    try (InputStream in = zip.getInputStream(entry)) {
                        manifestJson = new String(in.readNBytes(1 << 20), java.nio.charset.StandardCharsets.UTF_8);
                    }
                }
            }
            if (apks.isEmpty()) throw new IOException(file.getFileName() + " holds no APK.");
            String pkg = null;
            String label = null;
            long code = 0;
            String version = null;
            for (Path apk : apks) {
                ApkLabel.ApkFacts facts = facts(apk);
                if (facts == null) continue;
                if (pkg == null) pkg = facts.packageName();
                if (label == null) label = facts.label();
                // Every split repeats the base's versionCode; the name is on the base only.
                if (code == 0) code = facts.version().code();
                if (version == null) version = facts.version().name();
            }
            if (pkg == null) pkg = group(JSON_PACKAGE, manifestJson);
            if (label == null) label = group(JSON_NAME, manifestJson);
            if (code == 0) code = number(group(JSON_VERSION_CODE, manifestJson));
            if (version == null) version = group(JSON_VERSION_NAME, manifestJson);
            if (pkg == null) throw new IOException(file.getFileName() + " doesn't say which app it is.");
            return new ApkFile(pkg, label, apks, obbs, folder, code, version, signer(apks), abis(apks));
        } catch (IOException | RuntimeException e) {
            delete(folder);
            throw e instanceof IOException io ? io : new IOException(file.getFileName() + " can't be read: "
                    + e.getMessage(), e);
        }
    }

    /** An entry path that stays where it says: no {@code ..}, no absolute path. */
    static boolean safe(String entryName) {
        if (entryName.startsWith("/")) return false;
        for (String segment : entryName.split("/")) {
            if (segment.equals("..") || segment.isEmpty()) return false;
        }
        return true;
    }

    /** The app's name, else its package. */
    public String display() {
        return label == null || label.isBlank() ? packageName : label;
    }

    /** All the files to send, in bytes. */
    public long size() {
        long total = 0;
        for (Path apk : apks) total += sizeOf(apk);
        for (Obb obb : obbs) total += sizeOf(obb.local());
        return total;
    }

    /** Removes what was extracted; a plain {@code .apk} extracted nothing. */
    @Override
    public void close() {
        if (extracted != null) delete(extracted);
    }

    private static ApkLabel.ApkFacts facts(Path apk) {
        try (FileChannel channel = FileChannel.open(apk, StandardOpenOption.READ)) {
            return ApkLabel.facts(reader(channel));
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * The signer of the app in {@code file} ({@code .apk}, {@code .xapk} or {@code .apks}), {@link #UNSIGNED} when
     * none verifies: an archive's first stored APK is read in place, so a pick among files extracts none of them.
     */
    public static ApkSigner.Signer signerOf(Path file) {
        String key;
        try {
            key = file.toAbsolutePath() + "|" + Files.size(file) + "|" + Files.getLastModifiedTime(file).toMillis();
        } catch (IOException e) {
            return UNSIGNED;
        }
        return SIGNERS.computeIfAbsent(key, unused -> readSigner(file));
    }

    /** {@link #signerOf}'s answers by file, size and time: a compressed inner APK is extracted to read it. */
    private static final Map<String, ApkSigner.Signer> SIGNERS = new ConcurrentHashMap<>();

    /**
     * An archive's smallest inner APK is verified: Android installs a base and its splits only when one key signs
     * all, so any of them names it. A stored one is read in place, a compressed one extracted alone.
     */
    private static ApkSigner.Signer readSigner(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".apk")) return ApkSigner.read(file).orElse(UNSIGNED);
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            ApkZip.Reader archive = reader(channel);
            ApkZip.Entry smallest = ApkZip.entries(archive).stream()
                    .filter(e -> e.name().toLowerCase(Locale.ROOT).endsWith(".apk"))
                    .filter(e -> !e.name().replace('\\', '/').startsWith("standalones/"))
                    // A ZIP size is unsigned: an asset pack over 2 GB reads negative as an int.
                    .min(Comparator.comparingLong(e -> Integer.toUnsignedLong(e.uncompressedSize()))).orElse(null);
            if (smallest == null) return UNSIGNED;
            ApkZip.Reader inner = ApkZip.stored(archive, smallest);
            if (inner != null) return ApkSigner.read(inner).orElse(UNSIGNED);
            return extractedSigner(file, smallest.name());
        } catch (IOException | RuntimeException e) {
            return UNSIGNED;
        }
    }

    private static ApkSigner.Signer extractedSigner(Path archive, String entryName) throws IOException {
        Files.createDirectories(UserDirs.cache());
        Path copy = Files.createTempFile(UserDirs.cache(), "signer-", ".apk");
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) return UNSIGNED;
            try (InputStream in = zip.getInputStream(entry)) {
                Files.copy(in, copy, StandardCopyOption.REPLACE_EXISTING);
            }
            return ApkSigner.read(copy).orElse(UNSIGNED);
        } finally {
            Files.deleteIfExists(copy);
        }
    }

    /** Whether {@code signer} is blank (any accepted) or the key, or a key rotated from it, that signed {@code file}. */
    public static boolean signedBy(Path file, String signer) {
        return signer == null || signer.isBlank() || signerOf(file).accepts(signer);
    }

    /**
     * The signer of the smallest of {@code apks}: Android installs a base and its splits only when one key signs all,
     * and checks each itself, so any names it, and an asset pack may weigh gigabytes.
     */
    private static ApkSigner.Signer signer(List<Path> apks) {
        return apks.stream().min(Comparator.comparingLong(ApkFile::sizeOrMax))
                .flatMap(ApkSigner::read).orElse(UNSIGNED);
    }

    private static long sizeOrMax(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return Long.MAX_VALUE;
        }
    }

    /** The ABIs of the {@code lib/<abi>/} folders across {@code apks}, each once, in the order found. */
    private static List<String> abis(List<Path> apks) {
        Set<String> abis = new LinkedHashSet<>();
        for (Path apk : apks) {
            try (FileChannel channel = FileChannel.open(apk, StandardOpenOption.READ)) {
                for (ApkZip.Entry entry : ApkZip.entries(reader(channel))) {
                    String abi = abiOf(entry.name());
                    if (abi != null) abis.add(abi);
                }
            } catch (IOException ignored) {
                // an APK that cannot be read again adds no ABI; its install fails on its own
            }
        }
        return List.copyOf(abis);
    }

    /** {@code arm64-v8a} for {@code lib/arm64-v8a/libgame.so}, else {@code null}. Pure. */
    static String abiOf(String entryName) {
        if (!entryName.startsWith("lib/") || !entryName.endsWith(".so")) return null;
        int slash = entryName.indexOf('/', 4);
        return slash <= 4 ? null : entryName.substring(4, slash);
    }

    /**
     * Whether a device that runs {@code deviceAbis} (best first; empty when unknown) runs an app built for
     * {@code appAbis}: an app without native code, or an unknown device, always. Pure.
     */
    public static boolean runsOn(List<String> appAbis, List<String> deviceAbis) {
        return appAbis.isEmpty() || deviceAbis.isEmpty() || appAbis.stream().anyMatch(deviceAbis::contains);
    }

    /** Ranged reads of a file on this computer: the same {@link ApkZip.Reader} the device's APKs are read through. */
    static ApkZip.Reader reader(FileChannel channel) {
        return new ApkZip.Reader() {
            @Override
            public long size() {
                try {
                    return channel.size();
                } catch (IOException e) {
                    return -1;
                }
            }

            @Override
            public byte[] read(long offset, int length) {
                try {
                    ByteBuffer buffer = ByteBuffer.allocate(length);
                    while (buffer.hasRemaining()) {
                        if (channel.read(buffer, offset + buffer.position()) < 0) break;
                    }
                    return java.util.Arrays.copyOf(buffer.array(), buffer.position());
                } catch (IOException e) {
                    return new byte[0];
                }
            }
        };
    }

    private static void copy(ZipFile zip, ZipEntry entry, Path target) throws IOException {
        try (InputStream in = zip.getInputStream(entry)) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String group(Pattern pattern, String text) {
        if (text == null) return null;
        Matcher m = pattern.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static long number(String digits) {
        try {
            return digits == null ? 0 : Long.parseLong(digits);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** What a person reads for the version: its name, else its code, else nothing. */
    public String version() {
        return versionName != null ? versionName : versionCode > 0 ? Long.toString(versionCode) : "";
    }

    private static long sizeOf(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return 0;
        }
    }

    private static void delete(Path folder) {
        try (Stream<Path> walk = Files.walk(folder)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // a leftover in the temp folder is not worth failing an install over
                }
            });
        } catch (IOException ignored) {
            // as above
        }
    }
}
