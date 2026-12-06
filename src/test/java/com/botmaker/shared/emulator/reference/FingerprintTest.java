// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.emulator.reference.ReferenceDevice.Screen;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FingerprintTest {

    private static final ReferenceDevice V1 = ReferenceBuildTest.laterPlay(ReferenceDevices.ANDROID_34_V1.recipe());
    private static final DeviceSetting.Key NIGHT = new DeviceSetting.Key(DeviceSetting.Namespace.SECURE, "ui_night_mode");
    private static final String SERVICES = "26.46.33 (190800-1025939565)";
    private static final String STORE = "54.7.11-34 [0] [PR] 1032188197";

    @Test
    void theRecipeItselfHasNoMismatch() {
        assertEquals(List.of(), held(Map.of()).mismatches(V1));
    }

    @Test
    void fingerprintNamesEachMismatch() {
        Fingerprint dark = new Fingerprint(new Screen(1080, 1920, 440), values(Map.of(NIGHT, "2")), "en-US", "UTC",
                "113.0", SERVICES, STORE, false);

        List<String> found = dark.mismatches(V1);

        assertEquals(2, found.size(), found::toString);
        assertTrue(found.get(0).contains("440 dpi"));
        assertTrue(found.get(1).startsWith("secure/ui_night_mode is 2"));
    }

    @Test
    void numbersCompareAsNumbersAndAnUnreadValueMisses() {
        DeviceSetting.Key font = new DeviceSetting.Key(DeviceSetting.Namespace.SYSTEM, "font_scale");
        Map<DeviceSetting.Key, String> read = values(Map.of(font, "1"));
        read.remove(NIGHT);

        List<String> found = new Fingerprint(V1.screen(), read, "en-us", "UTC", "113.0", SERVICES, STORE, false)
                .mismatches(V1);

        assertEquals(List.of("secure/ui_night_mode is unread, the reference wants 1"), found);
    }

    /** A copy whose Play updated itself, or was turned on, is not the reference (2026-12-06). */
    @Test
    void eachPlayValueOffTheRecipeIsAMismatch() {
        Fingerprint updated = new Fingerprint(V1.screen(), values(Map.of()), "en-US", "UTC", "113.0",
                "26.47.10 (190800-2)", "54.8.1-34 [0] [PR] 1", true);

        assertEquals(List.of("Play services is 26.47.10 (190800-2), the reference wants 26.46.33",
                "the Play Store is 54.8.1-34 [0] [PR] 1, the reference wants 54.7.11-34",
                "Google Play is on, the reference has it off"), updated.mismatches(V1));
    }

    @Test
    void driftNamesAnUpdatedWebView() {
        Fingerprint built = held(Map.of());
        Fingerprint now = new Fingerprint(V1.screen(), values(Map.of()), "en-US", "UTC", "131.0", SERVICES, STORE,
                false);

        assertEquals(List.of("WebView is 131.0, the snapshot was built with 113.0"), now.drift(V1, built));
    }

    @Test
    void jsonKeepsPlay() {
        Fingerprint held = held(Map.of());

        assertEquals(held, Fingerprint.fromJson(held.toJson()).orElseThrow());
        Fingerprint old = Fingerprint.fromJson("{\"screen\":{\"width\":1080,\"height\":1920,\"dpi\":420},"
                + "\"playServices\":\"23.18.18\"}").orElseThrow();
        assertEquals(Fingerprint.UNREAD, old.playStore());
        assertTrue(old.playEnabled(), "a fingerprint written before Play was frozen had Play on");
    }

    private static Fingerprint held(Map<DeviceSetting.Key, String> overrides) {
        return new Fingerprint(V1.screen(), values(overrides), "en-US", "UTC", "113.0", SERVICES, STORE, false);
    }

    /** Every recipe value as read back, with {@code overrides} replacing some. */
    private static Map<DeviceSetting.Key, String> values(Map<DeviceSetting.Key, String> overrides) {
        Map<DeviceSetting.Key, String> read = new HashMap<>();
        V1.settings().forEach(setting -> read.put(setting.key(), setting.value() + "\n"));
        read.putAll(overrides);
        return read;
    }
}
