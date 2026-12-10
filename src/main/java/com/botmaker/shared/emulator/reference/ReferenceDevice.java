// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.emulator.CpuAbi;
import com.botmaker.shared.platform.Os;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One version of a reference device: the recipe BotMaker builds an AVD from on each PC, so a bot's screen map holds on
 * every PC (spec {@code 2026-12-05-reference-device-design.md}). Every value that changes how an app draws is here; a
 * change to one is a new version, never an edit of this one. Its memory and cores are defaults each PC may change
 * ({@link PcSettings}). How it draws is the
 * bot author's renderer ({@link #drawnBy}): each GPU mode is an AVD of its own, with its own snapshot and game layers,
 * since a snapshot holds the GPU mode it was saved with.
 *
 * @param id          what the version is known by in a bot and on disk, {@code android-34}
 * @param version     the recipe's version, from 1
 * @param images      the system image for each processor kind it runs on
 * @param emulator    the emulator build it runs on, which BotMaker downloads itself
 * @param screen      the display's size and density
 * @param ramMb       the memory, in megabytes
 * @param cores       the processor cores
 * @param gpu         how the emulator draws: {@link Gpu#SOFTWARE} in every recipe, {@link #drawnBy} for the other
 * @param locale      the system language, a BCP 47 tag
 * @param timezone    the time zone, an IANA id
 * @param settings    the Android settings it holds, each read back before the snapshot is saved
 * @param play        the Google Play versions it holds, Play itself disabled after they are reached
 * @param dataDiskGb  the cap of its data disk ({@code /data}), in gigabytes, formatted once at the build and never
 *                    grown after (spec {@code 2026-12-10-reference-data-disk-design.md}); a sparse disk, so the host
 *                    stores only what Android writes. {@code 0} is the emulator's default, 10 GB, which v1 keeps
 */
public record ReferenceDevice(String id, int version, Map<CpuAbi, SystemImage> images, EmulatorBuild emulator,
                              Screen screen, int ramMb, int cores, Gpu gpu, String locale, String timezone,
                              List<DeviceSetting> settings, GooglePlay play, int dataDiskGb) {

    public ReferenceDevice {
        Objects.requireNonNull(id, "id");
        if (version < 1) throw new IllegalArgumentException("version starts at 1");
        images = Map.copyOf(images);
        Objects.requireNonNull(emulator, "emulator");
        Objects.requireNonNull(screen, "screen");
        Objects.requireNonNull(gpu, "gpu");
        if (gpu == Gpu.UNKNOWN) throw new IllegalArgumentException("No GPU mode");
        if (ramMb < 1 || cores < 1) throw new IllegalArgumentException("Memory and cores must be positive");
        Objects.requireNonNull(locale, "locale");
        Objects.requireNonNull(timezone, "timezone");
        settings = List.copyOf(settings);
        Objects.requireNonNull(play, "play");
        if (dataDiskGb < 0) throw new IllegalArgumentException("A data disk cannot be negative");
    }

    /**
     * The AVD's name, {@code BotMaker_android-34_v1}, {@code BotMaker_android-34_v1_fast} drawn by the graphics card:
     * what {@code emulator -avd} takes and the folder it lives in.
     */
    public String avdName() {
        return "BotMaker_" + id + "_v" + version + gpu.avdSuffix;
    }

    /** What a person reads, {@code android-34 v1}, {@code android-34 v1 fast} drawn by the graphics card. */
    public String displayName() {
        return id + " v" + version + (gpu == Gpu.HOST ? " fast" : "");
    }

    /** The image for a PC of processor kind {@code abi}; empty when the recipe has none for it. */
    public Optional<SystemImage> image(CpuAbi abi) {
        return Optional.ofNullable(images.get(abi));
    }

    /**
     * The same recipe drawn by {@code gpu}, the renderer the bot's author picked: an AVD of its own
     * ({@link #avdName}), never a mode switched on the same one.
     */
    public ReferenceDevice drawnBy(Gpu gpu) {
        return new ReferenceDevice(id, version, images, emulator, screen, ramMb, cores, gpu, locale, timezone,
                settings, play, dataDiskGb);
    }

    /**
     * The same recipe with a data disk of {@code gb}: what a build makes on a PC with too little free space for the
     * recipe's own ({@link HostDisk#dataDiskGb}). The AVD keeps its name; nothing else reads the size.
     */
    public ReferenceDevice withDataDiskGb(int gb) {
        return new ReferenceDevice(id, version, images, emulator, screen, ramMb, cores, gpu, locale, timezone,
                settings, play, gb);
    }

    /**
     * The Google Play versions a reference holds (2026-12-06, spec {@code 2026-12-06-reference-play-frozen-design.md}).
     * The build lets Play update itself and Play services, with no account signed in, until both are these, then
     * disables Play, so no copy of the reference updates anything however long it runs. Play serves only its newest
     * versions, so a PC whose build finds newer ones cannot build this reference: a new version of it is needed.
     *
     * @param playServices Google Play services' version, its {@code versionName} up to the first space
     *                     ({@code 26.46.33})
     * @param playStore    the Play Store's version, the same way ({@code 54.7.11-34})
     */
    public record GooglePlay(String playServices, String playStore) {

        public GooglePlay {
            Objects.requireNonNull(playServices, "playServices");
            Objects.requireNonNull(playStore, "playStore");
        }

        /** The version a {@code versionName} names: its part before the first space, {@code 26.46.33}. */
        public static String versionOf(String versionName) {
            if (versionName == null) return "";
            String name = versionName.strip();
            int space = name.indexOf(' ');
            return space < 0 ? name : name.substring(0, space);
        }

        /**
         * Whether version {@code found} is past {@code wanted}: compared part by part on dots and dashes, numbers as
         * numbers, any other part as text; a version that goes on where the other stops is the newer.
         */
        public static boolean newer(String found, String wanted) {
            String[] a = versionOf(found).split("[.-]");
            String[] b = versionOf(wanted).split("[.-]");
            for (int i = 0; i < Math.min(a.length, b.length); i++) {
                int order = a[i].matches("\\d{1,18}") && b[i].matches("\\d{1,18}")
                        ? Long.compare(Long.parseLong(a[i]), Long.parseLong(b[i])) : a[i].compareTo(b[i]);
                if (order != 0) return order > 0;
            }
            return a.length > b.length;
        }
    }

    /**
     * A system image as {@code sdkmanager} names it, and the revision the recipe was made on. {@code sdkmanager}
     * installs only the newest revision, so a newer one than {@code revision} is refused, not used: it may draw
     * otherwise, and needs a new recipe version.
     *
     * @param apiLevel the Android API level, {@code 34}
     * @param tag      the image's flavour, {@code google_apis_playstore}
     * @param abi      the processor kind
     * @param revision the image's major revision
     */
    public record SystemImage(int apiLevel, String tag, CpuAbi abi, int revision) {

        public SystemImage {
            Objects.requireNonNull(tag, "tag");
            Objects.requireNonNull(abi, "abi");
        }

        /** The package {@code sdkmanager} installs, {@code system-images;android-34;google_apis_playstore;x86_64}. */
        public String sdkPackage() {
            return "system-images;android-" + apiLevel + ";" + tag + ";" + abi.id();
        }

        /** The folder under the Android SDK it is installed in, with a trailing slash, as {@code config.ini} names it. */
        public String sdkFolder() {
            return "system-images/android-" + apiLevel + "/" + tag + "/" + abi.id() + "/";
        }
    }

    /** The display: its pixels and its density in dpi. */
    public record Screen(int width, int height, int dpi) {

        public Screen {
            if (width < 1 || height < 1 || dpi < 1) throw new IllegalArgumentException("A screen has positive sizes");
        }
    }

    /** How the emulator draws, as {@code -gpu} and {@code hw.gpu.mode} name it. */
    public enum Gpu {
        /**
         * In software: the same pixels on every PC, slower. ANGLE over SwiftShader's Vulkan, not SwiftShader's own GLES:
         * that one segfaults on emulator 37.2.13 and 37.3.10 under kernel 7.3 with Mesa 26, every AVD, headless or
         * windowed, in a worker thread of {@code gles_swiftshader/libGLESv2.so} (2026-12-06).
         */
        SOFTWARE("swangle_indirect", "Software (same on every PC)", ""),
        /** On the PC's graphics card: faster, its antialiasing and colours vary by card. */
        HOST("host", "Graphics card (faster)", "_fast"),
        UNKNOWN("unknown", "Unknown", "_unknown");

        private final String id;
        private final String displayName;
        private final String avdSuffix;

        Gpu(String id, String displayName, String avdSuffix) {
            this.id = id;
            this.displayName = displayName;
            this.avdSuffix = avdSuffix;
        }

        public String id() {
            return id;
        }

        public String displayName() {
            return displayName;
        }

        /** The mode named {@code id}; {@link #UNKNOWN} for any other, never a throw. */
        public static Gpu fromId(String id) {
            String wanted = id == null ? "" : id.strip().toLowerCase(Locale.ROOT);
            return Arrays.stream(values()).filter(gpu -> gpu != UNKNOWN && gpu.id.equals(wanted))
                    .findFirst().orElse(UNKNOWN);
        }
    }

    /** An emulator release, {@code 37.2.13}, as {@code emulator -version} prints it. */
    public record EmulatorVersion(int major, int minor, int patch) {

        @Override
        public String toString() {
            return major + "." + minor + "." + patch;
        }
    }

    /**
     * The emulator build a reference runs on, pinned so no emulator update moves its pixels (spec
     * {@code 2026-12-06-reference-versions-design.md}): BotMaker downloads Google's zip of it itself
     * ({@link EmulatorDownload}), and never starts Android Studio's emulator for a reference.
     *
     * @param version what the build calls itself
     * @param buildId Google's build id, which names its zips
     * @param zips    Google's zip for each kind of PC it is served for
     */
    public record EmulatorBuild(EmulatorVersion version, long buildId, Map<HostPlatform, Zip> zips) {

        public EmulatorBuild {
            Objects.requireNonNull(version, "version");
            if (buildId < 1) throw new IllegalArgumentException("A build id is positive");
            zips = Map.copyOf(zips);
            if (zips.containsKey(HostPlatform.UNKNOWN)) throw new IllegalArgumentException("No zip for an unknown PC");
        }

        /** The zip for a PC of kind {@code platform}; empty when Google serves none for it. */
        public Optional<Zip> zip(HostPlatform platform) {
            return Optional.ofNullable(zips.get(platform));
        }

        /** The zip's file name, {@code emulator-linux_x64-16740729.zip}. */
        public String zipName(HostPlatform platform) {
            return "emulator-" + platform.id() + "-" + buildId + ".zip";
        }
    }

    /** One of Google's emulator zips, as the recipe pins it: its sha256 and its size in bytes. */
    public record Zip(String sha256, long size) {

        public Zip {
            Objects.requireNonNull(sha256, "sha256");
            if (!sha256.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Not a sha256: " + sha256);
            if (size < 1) throw new IllegalArgumentException("A zip has a size");
        }
    }

    /** A kind of PC Google serves emulator builds for; {@link #id()} is the part of a zip's name that says it. */
    public enum HostPlatform {
        LINUX_X64("linux_x64", "Linux (x86 64-bit)"),
        WINDOWS_X64("windows_x64", "Windows (x86 64-bit)"),
        MAC_ARM64("darwin_aarch64", "macOS (Apple silicon)"),
        MAC_X64("darwin_x64", "macOS (Intel)"),
        UNKNOWN("unknown", "this kind of PC");

        private final String id;
        private final String displayName;

        HostPlatform(String id, String displayName) {
            this.id = id;
            this.displayName = displayName;
        }

        public String id() {
            return id;
        }

        public String displayName() {
            return displayName;
        }

        /** This PC's kind. */
        public static HostPlatform host() {
            return of(Os.current(), CpuAbi.host());
        }

        /** The kind of a PC running {@code os} on {@code cpu}; {@link #UNKNOWN} for one Google serves no build for. */
        public static HostPlatform of(Os os, CpuAbi cpu) {
            return switch (os) {
                case LINUX -> cpu == CpuAbi.X86_64 ? LINUX_X64 : UNKNOWN;
                case WINDOWS -> cpu == CpuAbi.X86_64 ? WINDOWS_X64 : UNKNOWN;
                case MAC -> cpu == CpuAbi.ARM64_V8A ? MAC_ARM64 : cpu == CpuAbi.X86_64 ? MAC_X64 : UNKNOWN;
                default -> UNKNOWN;
            };
        }

        /** The kind named {@code id}; {@link #UNKNOWN} for any other, never a throw. */
        public static HostPlatform fromId(String id) {
            String wanted = id == null ? "" : id.strip().toLowerCase(Locale.ROOT);
            return Arrays.stream(values()).filter(p -> p != UNKNOWN && p.id.equals(wanted))
                    .findFirst().orElse(UNKNOWN);
        }
    }
}
