// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.emulator.CpuAbi;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One version of a reference device: the recipe BotMaker builds an AVD from on each PC, so a bot's screen map holds on
 * every PC (spec {@code 2026-12-05-reference-device-design.md}). Every value that changes how an app draws is here; a
 * change to one is a new version, never an edit of this one. Only RAM, cores and the GPU mode may be tuned per PC.
 *
 * @param id          what the version is known by in a bot and on disk, {@code android-34}
 * @param version     the recipe's version, from 1
 * @param images      the system image for each processor kind it runs on
 * @param minEmulator the oldest emulator that boots it as the recipe expects
 * @param screen      the display's size and density
 * @param ramMb       the memory, in megabytes
 * @param cores       the processor cores
 * @param gpu         how the emulator draws
 * @param locale      the system language, a BCP 47 tag
 * @param timezone    the time zone, an IANA id
 * @param settings    the Android settings it holds, each read back before the snapshot is saved
 */
public record ReferenceDevice(String id, int version, Map<CpuAbi, SystemImage> images, EmulatorVersion minEmulator,
                              Screen screen, int ramMb, int cores, Gpu gpu, String locale, String timezone,
                              List<DeviceSetting> settings) {

    public ReferenceDevice {
        Objects.requireNonNull(id, "id");
        if (version < 1) throw new IllegalArgumentException("version starts at 1");
        images = Map.copyOf(images);
        Objects.requireNonNull(minEmulator, "minEmulator");
        Objects.requireNonNull(screen, "screen");
        Objects.requireNonNull(gpu, "gpu");
        if (gpu == Gpu.UNKNOWN) throw new IllegalArgumentException("No GPU mode");
        if (ramMb < 1 || cores < 1) throw new IllegalArgumentException("Memory and cores must be positive");
        Objects.requireNonNull(locale, "locale");
        Objects.requireNonNull(timezone, "timezone");
        settings = List.copyOf(settings);
    }

    /** The AVD's name, {@code BotMaker_android-34_v1}: what {@code emulator -avd} takes and the folder it lives in. */
    public String avdName() {
        return "BotMaker_" + id + "_v" + version;
    }

    /** What a person reads, {@code android-34 v1}. */
    public String displayName() {
        return id + " v" + version;
    }

    /** The image for a PC of processor kind {@code abi}; empty when the recipe has none for it. */
    public Optional<SystemImage> image(CpuAbi abi) {
        return Optional.ofNullable(images.get(abi));
    }

    /** The same recipe with this PC's own memory, cores and GPU mode: the only values a user may change. */
    public ReferenceDevice tunedTo(int ramMb, int cores, Gpu gpu) {
        return new ReferenceDevice(id, version, images, minEmulator, screen, ramMb, cores, gpu, locale, timezone,
                settings);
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
        /** In software: the same pixels on every PC, slower. */
        SWIFTSHADER("swiftshader_indirect", "Software (same on every PC)"),
        /** On the PC's graphics card: faster, its antialiasing and colours vary by card. */
        HOST("host", "Graphics card (faster)"),
        UNKNOWN("unknown", "Unknown");

        private final String id;
        private final String displayName;

        Gpu(String id, String displayName) {
            this.id = id;
            this.displayName = displayName;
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
    public record EmulatorVersion(int major, int minor, int patch) implements Comparable<EmulatorVersion> {

        private static final Pattern VERSION = Pattern.compile("version\\s+(\\d{1,5})\\.(\\d{1,5})\\.(\\d{1,5})");

        /** The version after {@code text}'s first {@code version a.b.c}; empty when it holds none. */
        public static Optional<EmulatorVersion> find(String text) {
            if (text == null) return Optional.empty();
            Matcher m = VERSION.matcher(text);
            if (!m.find()) return Optional.empty();
            return Optional.of(new EmulatorVersion(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(3))));
        }

        @Override
        public int compareTo(EmulatorVersion other) {
            int byMajor = Integer.compare(major, other.major);
            if (byMajor != 0) return byMajor;
            int byMinor = Integer.compare(minor, other.minor);
            return byMinor != 0 ? byMinor : Integer.compare(patch, other.patch);
        }

        @Override
        public String toString() {
            return major + "." + minor + "." + patch;
        }
    }
}
