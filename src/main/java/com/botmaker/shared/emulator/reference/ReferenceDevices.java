// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.emulator.CpuAbi;
import com.botmaker.shared.emulator.reference.ReferenceDevice.EmulatorBuild;
import com.botmaker.shared.emulator.reference.ReferenceDevice.EmulatorVersion;
import com.botmaker.shared.emulator.reference.ReferenceDevice.GooglePlay;
import com.botmaker.shared.emulator.reference.ReferenceDevice.Gpu;
import com.botmaker.shared.emulator.reference.ReferenceDevice.HostPlatform;
import com.botmaker.shared.emulator.reference.ReferenceDevice.Screen;
import com.botmaker.shared.emulator.reference.ReferenceDevice.SystemImage;
import com.botmaker.shared.emulator.reference.ReferenceDevice.Zip;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import static com.botmaker.shared.emulator.reference.DeviceSetting.Namespace.GLOBAL;
import static com.botmaker.shared.emulator.reference.DeviceSetting.Namespace.SECURE;
import static com.botmaker.shared.emulator.reference.DeviceSetting.Namespace.SYSTEM;

/**
 * Every reference device BotMaker defines, by version (spec {@code 2026-12-05-reference-device-design.md}). A new
 * version is a new constant; an old one stays while a bot may name it.
 */
public enum ReferenceDevices {

    /** {@link #android34}, its data disk the emulator's default, 10 GB, which cannot grow. */
    ANDROID_34_V1("android-34-v1", "Android 14 reference, v1", android34(1, 0)),

    /**
     * {@link #android34} with a 128 GB data disk (spec {@code 2026-12-10-reference-data-disk-design.md}): sparse, so the
     * host stores only what Android writes, room for three or four of the largest games with their updates. A PC
     * without the 1.2 times its size free the emulator demands to make it gets 64 or 32 GB ({@link HostDisk}).
     */
    ANDROID_34_V2("android-34-v2", "Android 14 reference, v2", android34(2, 128)),
    UNKNOWN("unknown", "Unknown reference", null);

    /**
     * Android 14 with Google Play, 1080×1920 at 420 dpi, light, English, UTC (2026-12-06, the user's call). Two of its
     * settings are read back, not written: SystemUI derives {@code navigation_mode} from the {@code navbar} overlay, and
     * {@code ui_night_mode} reaches {@code UiModeManager} only at boot, so the build sets them by their own commands.
     */
    private static ReferenceDevice android34(int version, int dataDiskGb) {
        return new ReferenceDevice("android-34", version,
            Map.of(CpuAbi.X86_64, new SystemImage(34, "google_apis_playstore", CpuAbi.X86_64, 14),
                    CpuAbi.ARM64_V8A, new SystemImage(34, "google_apis_playstore", CpuAbi.ARM64_V8A, 14)),
            // The sha256s and sizes read from Google's zips on 2026-12-06; Linux on ARM is not served.
            new EmulatorBuild(new EmulatorVersion(37, 2, 13), 16740729L, Map.of(
                    HostPlatform.LINUX_X64, new Zip(
                            "cbc7c3cfb83220b8a0f9c513fdab557712e74d339ec19ddffa43f23350ae9bdd", 349658551L),
                    HostPlatform.WINDOWS_X64, new Zip(
                            "625276a1d3ac6b15d00f8aad5e233e7dc3a7cb71435f97d64e3be298399e171d", 455344678L),
                    HostPlatform.MAC_ARM64, new Zip(
                            "9e50ac521c38949d412f69250c0df9a4afa684d5be54ab4b80fc0205a73f5054", 416113219L),
                    HostPlatform.MAC_X64, new Zip(
                            "98edbbfc93418b641faceb8ab58033cdabc3f686321071dd57d461ecac58804b", 488733162L))),
            new Screen(1080, 1920, 420), 4096, 4, Gpu.SOFTWARE, "en-US", "UTC",
            List.of(
                    // Look: light theme, font as made, no bold, no high contrast, no colour changes.
                    DeviceSetting.of(SECURE, "ui_night_mode", "1"),
                    DeviceSetting.of(SYSTEM, "font_scale", "1.0"),
                    DeviceSetting.of(SECURE, "font_weight_adjustment", "0"),
                    DeviceSetting.of(SECURE, "high_text_contrast_enabled", "0"),
                    DeviceSetting.of(SECURE, "accessibility_display_inversion_enabled", "0"),
                    DeviceSetting.of(SECURE, "accessibility_display_daltonizer_enabled", "0"),
                    // Screen: portrait, never turned, never off.
                    DeviceSetting.of(SYSTEM, "accelerometer_rotation", "0"),
                    DeviceSetting.of(SYSTEM, "user_rotation", "0"),
                    DeviceSetting.of(SYSTEM, "screen_off_timeout", "2147483647"),
                    DeviceSetting.of(GLOBAL, "stay_on_while_plugged_in", "7"),
                    // Motion: none.
                    DeviceSetting.of(GLOBAL, "window_animation_scale", "0"),
                    DeviceSetting.of(GLOBAL, "transition_animation_scale", "0"),
                    DeviceSetting.of(GLOBAL, "animator_duration_scale", "0"),
                    // Clock: 12 hours, the zone the recipe sets.
                    DeviceSetting.of(SYSTEM, "time_12_24", "12"),
                    DeviceSetting.of(GLOBAL, "auto_time_zone", "0"),
                    // Input: the on-screen keyboard never shows beside the hardware one; 3-button navigation.
                    DeviceSetting.of(SECURE, "show_ime_with_hard_keyboard", "0"),
                    DeviceSetting.of(SECURE, "navigation_mode", "0"),
                    // Quiet: Do Not Disturb, nothing gets through.
                    DeviceSetting.of(GLOBAL, "zen_mode", "2"),
                    // Frozen: no location, no Play Protect scan of an installed app.
                    DeviceSetting.of(SECURE, "location_mode", "0"),
                    DeviceSetting.of(GLOBAL, "package_verifier_enable", "0"),
                    DeviceSetting.of(GLOBAL, "verifier_verify_adb_installs", "0"),
                    DeviceSetting.of(GLOBAL, "package_verifier_user_consent", "-1"),
                    DeviceSetting.of(GLOBAL, "upload_apk_enable", "0")),
            // The image's own Play, disabled at the build (the user's call, 2026-12-06): a brand-new device had not
            // started Play's self-update after 25 minutes, so v1 waits for none.
            new GooglePlay("23.18.18", "35.6.11-21"), dataDiskGb);
    }

    private final String id;
    private final String displayName;
    private final ReferenceDevice recipe;
    private final boolean deprecated;

    /** A version offered to new bots. */
    ReferenceDevices(String id, String displayName, ReferenceDevice recipe) {
        this(id, displayName, recipe, false);
    }

    /**
     * {@code deprecated}: retired from the offer (spec {@code 2026-12-06-reference-versions-design.md}, retiring a
     * version), so a new bot is never given it, while a bot naming it still runs on it until it is removed.
     */
    ReferenceDevices(String id, String displayName, ReferenceDevice recipe, boolean deprecated) {
        this.deprecated = deprecated;
        this.id = id;
        this.displayName = displayName;
        this.recipe = recipe;
    }

    /** What a bot records, {@code android-34-v1}. */
    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    /** The recipe; {@link #UNKNOWN} has none and throws, so a caller checks it first. */
    public ReferenceDevice recipe() {
        if (recipe == null) throw new IllegalStateException("No recipe for " + id);
        return recipe;
    }

    /**
     * The recipe whose AVD is named {@code avd}, drawn as its name says ({@code BotMaker_android-34_v1} in software,
     * {@code BotMaker_android-34_v1_fast} by the graphics card); empty for any other AVD. A copy's instance name
     * ({@link #copyName}) reads as its AVD.
     */
    public static Optional<ReferenceDevice> ofAvd(String avd) {
        String own = avdOf(avd);
        return Arrays.stream(values()).filter(ref -> ref != UNKNOWN)
                .flatMap(ref -> Arrays.stream(Gpu.values()).filter(gpu -> gpu != Gpu.UNKNOWN)
                        .map(gpu -> ref.recipe.drawnBy(gpu)))
                .filter(recipe -> recipe.avdName().equals(own)).findFirst();
    }

    /**
     * The instance name of copy {@code copy} (from 1) of the reference AVD {@code avd}: the AVD's own name for the
     * first, {@code BotMaker_android-34_v1 (2)} for the second. Each copy is one more Android place, booted read-only on
     * a port of its own, so several runs play on one reference at once. The number is in brackets, never after a
     * {@code #}: an instance name sits in a launch target, {@code <package>@<instance>#<page>}, whose {@code #} starts
     * the page (2026-12-06, the user's call).
     */
    public static String copyName(String avd, int copy) {
        if (copy < 1) throw new IllegalArgumentException("a copy is counted from 1: " + copy);
        return copy == 1 ? avd : avd + COPY_OPEN + copy + COPY_CLOSE;
    }

    /** The AVD an instance name runs: {@code name} itself, or the AVD a {@link #copyName copy's} name is of. */
    public static String avdOf(String name) {
        if (name == null) return "";
        int at = name.lastIndexOf(COPY_OPEN);
        if (at <= 0 || !name.endsWith(COPY_CLOSE)) return name;
        String number = name.substring(at + COPY_OPEN.length(), name.length() - COPY_CLOSE.length());
        return !number.isEmpty() && number.chars().allMatch(Character::isDigit) ? name.substring(0, at) : name;
    }

    /** What opens and closes a copy's number after its AVD's name. */
    private static final String COPY_OPEN = " (";
    private static final String COPY_CLOSE = ")";

    /** Whether this version is retired from the offer: a new bot is never given it. */
    public boolean deprecated() {
        return deprecated;
    }

    /**
     * The version a new bot is given, and the one Studio offers to try a bot's map on: the newest not deprecated.
     * Constants are declared oldest first.
     */
    public static ReferenceDevices newest() {
        return newestOf(List.of(values()), ReferenceDevices::deprecated);
    }

    /** The last of {@code versions}, oldest first, that is not {@code deprecated}; {@link #UNKNOWN} when none is. */
    static ReferenceDevices newestOf(List<ReferenceDevices> versions, Predicate<ReferenceDevices> deprecated) {
        return versions.reversed().stream().filter(ref -> ref != UNKNOWN && !deprecated.test(ref))
                .findFirst().orElse(UNKNOWN);
    }

    /** The version named {@code id}; {@link #UNKNOWN} for one this build doesn't know, never a throw. */
    public static ReferenceDevices fromId(String id) {
        String wanted = id == null ? "" : id.strip().toLowerCase(Locale.ROOT);
        return Arrays.stream(values()).filter(ref -> ref != UNKNOWN && ref.id.equals(wanted))
                .findFirst().orElse(UNKNOWN);
    }
}
