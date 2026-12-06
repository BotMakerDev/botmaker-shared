// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Diag;
import com.botmaker.shared.emulator.reference.ReferenceDevice.EmulatorBuild;
import com.botmaker.shared.emulator.reference.ReferenceDevice.HostPlatform;
import com.botmaker.shared.emulator.reference.ReferenceDevice.Zip;
import com.botmaker.shared.tools.Downloads;
import com.botmaker.shared.tools.UserDirs;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * The emulator build a reference pins, on this PC: Google's zip of it fetched once into
 * {@code UserDirs.cache()/emulator/<build>/}, its sha256 checked before anything is unzipped (spec
 * {@code 2026-12-06-reference-versions-design.md}). A build Google no longer serves, or a zip that is not the pinned
 * one, is refused, saying so: a reference never falls back to Android Studio's emulator.
 */
public final class EmulatorDownload {

    /** Where Google serves every emulator build by id, old ones included. */
    static final String GOOGLE = "https://dl.google.com/android/repository/";
    /** Written last in a build's folder, holding the zip's sha256: a folder without it is a half unzip. */
    static final String COMPLETE = ".complete";
    private static final Object LOCK = new Object();

    private EmulatorDownload() {}

    /** How the fetch went. */
    public sealed interface Result permits Ready, Refused {}

    /** The pinned build is on this PC; {@code emulator} is the binary to start. */
    public record Ready(Path emulator) implements Result {}

    /** It could not be had; {@code why} is for a person. */
    public record Refused(String why) implements Result {}

    /** {@code build} for this PC, fetched into the cache the first time, which {@code said} is told. */
    public static Result fetch(EmulatorBuild build, Consumer<String> said) {
        return fetch(build, HostPlatform.host(), cache(), GOOGLE, said);
    }

    /** Where {@code build}'s binary for this PC is once fetched, whether or not it is yet. */
    public static Path path(EmulatorBuild build) {
        return binary(cache().resolve(Long.toString(build.buildId())), HostPlatform.host());
    }

    private static Path cache() {
        return UserDirs.cache().resolve("emulator");
    }

    static Result fetch(EmulatorBuild build, HostPlatform platform, Path cache, String server, Consumer<String> said) {
        Optional<Zip> zip = build.zip(platform);
        if (zip.isEmpty()) {
            return new Refused("The emulator " + build.version() + " the reference runs on is not served for "
                    + platform.displayName());
        }
        Path folder = cache.resolve(Long.toString(build.buildId()));
        Path binary = binary(folder, platform);
        if (complete(folder, binary, zip.get())) return new Ready(binary);
        // This process's threads by the monitor, other processes (the core, a bot's run) by a file lock: none wipes a
        // folder another is unzipping or has just started an emulator from, nor shares its download's .part file.
        synchronized (LOCK) {
            try {
                Files.createDirectories(cache);
                try (FileChannel channel = FileChannel.open(cache.resolve(build.buildId() + ".lock"),
                        StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                     FileLock held = channel.lock()) {
                    return fetched(build, platform, cache, server, said, zip.get(), folder, binary);
                }
            } catch (IOException e) {
                return refused("The emulator build " + build.buildId() + " could not be unzipped into " + cache + ": "
                        + e.getMessage());
            }
        }
    }

    /** Under both locks: complete already (another got it meanwhile), or downloaded, checked and unzipped now. */
    private static Result fetched(EmulatorBuild build, HostPlatform platform, Path cache, String server,
                                  Consumer<String> said, Zip zip, Path folder, Path binary) throws IOException {
        if (complete(folder, binary, zip)) return new Ready(binary);
        String name = build.zipName(platform);
        // Beside the folder, not in it: a half unzip is wiped without losing a checked download.
        Path file = cache.resolve(name);
        Downloads.Remote remote = new Downloads.Remote(server + name, Downloads.Digest.SHA_256, zip.sha256(),
                zip.size());
        said.accept("Downloading the emulator " + build.version() + " the reference device runs on ("
                + zip.size() / 1_000_000 + " MB), once…");
        if (!Downloads.fetch(remote, file, Downloads.Progress.IGNORED)) {
            return refused("The emulator " + build.version() + " (build " + build.buildId() + ") for "
                    + platform.displayName() + " could not be fetched from Google, or is not the zip the reference "
                    + "pins (sha256 " + zip.sha256() + "): the reference cannot run without it");
        }
        wipe(folder);
        unzip(file, folder);
        if (!Files.isRegularFile(binary)) {
            return refused("The emulator build " + build.buildId() + " holds no " + cache.relativize(binary));
        }
        Files.writeString(folder.resolve(COMPLETE), zip.sha256());
        Files.deleteIfExists(file);
        Diag.log("[Reference] emulator build " + build.buildId() + " is in " + folder);
        return new Ready(binary);
    }

    /** The binary to start in a build's {@code folder}: the zip's single root is {@code emulator/}. */
    static Path binary(Path folder, HostPlatform platform) {
        return folder.resolve("emulator").resolve(platform == HostPlatform.WINDOWS_X64 ? "emulator.exe" : "emulator");
    }

    private static boolean complete(Path folder, Path binary, Zip zip) {
        try {
            Path done = folder.resolve(COMPLETE);
            return Files.isRegularFile(binary) && Files.isRegularFile(done)
                    && Files.readString(done).strip().equals(zip.sha256());
        } catch (IOException unreadable) {
            return false;
        }
    }

    /**
     * Unzips {@code zip} into {@code folder} with each file's own mode where this PC keeps modes: the emulator starts
     * helpers such as {@code bin64/mkfs.ext4}, which a rule by name would leave unrunnable.
     */
    static void unzip(Path zip, Path folder) throws IOException {
        Files.createDirectories(folder);
        Path root = folder.toRealPath();
        boolean posix = FileSystems.getDefault().supportedFileAttributeViews().contains("posix");
        try (FileSystem zipped = FileSystems.newFileSystem(zip, Map.of("enablePosixFileAttributes", "true"))) {
            Path top = zipped.getPath("/");
            List<Path> entries;
            try (Stream<Path> walk = Files.walk(top)) {
                entries = walk.filter(entry -> !entry.equals(top)).toList();
            }
            for (Path entry : entries) {
                Path target = root.resolve(top.relativize(entry).toString()).normalize();
                if (!target.startsWith(root)) throw new IOException("An entry leaves its folder: " + entry);
                if (Files.isDirectory(entry)) {
                    Files.createDirectories(target);
                    continue;
                }
                Files.createDirectories(target.getParent());
                Files.copy(entry, target, StandardCopyOption.REPLACE_EXISTING);
                if (posix) {
                    // zipfs gives an entry without a mode rwxrwxrwx: nobody but the owner writes a binary we start.
                    Set<PosixFilePermission> mode = EnumSet.noneOf(PosixFilePermission.class);
                    mode.addAll(Files.getPosixFilePermissions(entry));
                    mode.removeAll(Set.of(PosixFilePermission.GROUP_WRITE, PosixFilePermission.OTHERS_WRITE));
                    mode.add(PosixFilePermission.OWNER_READ);
                    Files.setPosixFilePermissions(target, mode);
                }
            }
        }
    }

    private static void wipe(Path folder) throws IOException {
        if (!Files.exists(folder)) return;
        try (Stream<Path> walk = Files.walk(folder)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }

    private static Refused refused(String why) {
        Diag.log("[Reference] " + why);
        return new Refused(why);
    }
}
