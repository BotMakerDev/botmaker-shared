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

    private static final ReferenceDevice V1 = ReferenceDevices.ANDROID_34_V1.recipe();
    private static final DeviceSetting.Key NIGHT = new DeviceSetting.Key(DeviceSetting.Namespace.SECURE, "ui_night_mode");

    @Test
    void theRecipeItselfHasNoMismatch() {
        assertEquals(List.of(), held(Map.of()).mismatches(V1));
    }

    @Test
    void fingerprintNamesEachMismatch() {
        Fingerprint dark = new Fingerprint(new Screen(1080, 1920, 440), values(Map.of(NIGHT, "2")), "en-US", "UTC",
                "113.0", "24.1");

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

        List<String> found = new Fingerprint(V1.screen(), read, "en-us", "UTC", "113.0", "24.1").mismatches(V1);

        assertEquals(List.of("secure/ui_night_mode is unread, the reference wants 1"), found);
    }

    @Test
    void driftNamesAnUpdatedWebView() {
        Fingerprint built = held(Map.of());
        Fingerprint now = new Fingerprint(V1.screen(), values(Map.of()), "en-US", "UTC", "131.0", "24.1");

        assertEquals(List.of("WebView is 131.0, the snapshot was built with 113.0"), now.drift(V1, built));
    }

    private static Fingerprint held(Map<DeviceSetting.Key, String> overrides) {
        return new Fingerprint(V1.screen(), values(overrides), "en-US", "UTC", "113.0", "24.1");
    }

    /** Every recipe value as read back, with {@code overrides} replacing some. */
    private static Map<DeviceSetting.Key, String> values(Map<DeviceSetting.Key, String> overrides) {
        Map<DeviceSetting.Key, String> read = new HashMap<>();
        V1.settings().forEach(setting -> read.put(setting.key(), setting.value() + "\n"));
        read.putAll(overrides);
        return read;
    }
}
