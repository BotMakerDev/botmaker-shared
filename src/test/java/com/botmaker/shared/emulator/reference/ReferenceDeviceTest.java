// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.emulator.CpuAbi;
import com.botmaker.shared.emulator.reference.ReferenceDevice.EmulatorVersion;
import com.botmaker.shared.emulator.reference.ReferenceDevice.Gpu;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReferenceDeviceTest {

    private static final ReferenceDevice V1 = ReferenceDevices.ANDROID_34_V1.recipe();

    @Test
    void configIniPinsScreenKeyboardAndGpu() {
        List<String> ini = AvdIni.lines(V1, CpuAbi.X86_64);

        assertTrue(ini.contains("hw.lcd.width=1080"), ini::toString);
        assertTrue(ini.contains("hw.lcd.height=1920"));
        assertTrue(ini.contains("hw.lcd.density=420"));
        assertTrue(ini.contains("hw.keyboard=yes"));
        assertTrue(ini.contains("hw.gpu.mode=swiftshader_indirect"));
        assertTrue(ini.contains("image.sysdir.1=system-images/android-34/google_apis_playstore/x86_64/"));
        assertTrue(ini.contains("AvdId=BotMaker_android-34_v1"));
    }

    @Test
    void imagePerAbi() {
        assertEquals("system-images;android-34;google_apis_playstore;x86_64",
                V1.image(CpuAbi.X86_64).orElseThrow().sdkPackage());
        assertEquals("system-images;android-34;google_apis_playstore;arm64-v8a",
                V1.image(CpuAbi.ARM64_V8A).orElseThrow().sdkPackage());
        assertTrue(AvdIni.lines(V1, CpuAbi.ARM64_V8A).contains("hw.cpu.arch=arm64"));
        assertThrows(IllegalArgumentException.class, () -> AvdIni.lines(V1, CpuAbi.X86));
    }

    @Test
    void tuningChangesOnlyMemoryCoresAndGpu() {
        ReferenceDevice tuned = V1.tunedTo(8192, 8, Gpu.HOST);

        assertEquals(V1.avdName(), tuned.avdName());
        assertEquals(V1.settings(), tuned.settings());
        assertEquals(V1.screen(), tuned.screen());
        assertTrue(AvdIni.lines(tuned, CpuAbi.X86_64).contains("hw.gpu.mode=host"));
    }

    @Test
    void idsParseTotally() {
        assertEquals(ReferenceDevices.ANDROID_34_V1, ReferenceDevices.fromId(" Android-34-v1 "));
        assertEquals(ReferenceDevices.UNKNOWN, ReferenceDevices.fromId("android-99-v7"));
        assertEquals(ReferenceDevices.UNKNOWN, ReferenceDevices.fromId(null));
        assertEquals(Gpu.UNKNOWN, Gpu.fromId("vulkan"));
    }

    @Test
    void emulatorVersionFoundInItsBanner() {
        EmulatorVersion found = EmulatorVersion.find("Android emulator version 37.2.13.0 (build_id 16740729)")
                .orElseThrow();

        assertEquals(new EmulatorVersion(37, 2, 13), found);
        assertTrue(found.compareTo(V1.minEmulator()) >= 0);
        assertTrue(new EmulatorVersion(36, 9, 99).compareTo(V1.minEmulator()) < 0);
    }
}
