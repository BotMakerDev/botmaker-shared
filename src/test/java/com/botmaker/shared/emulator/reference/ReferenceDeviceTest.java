// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.emulator.CpuAbi;
import com.botmaker.shared.emulator.reference.ReferenceDevice.EmulatorBuild;
import com.botmaker.shared.emulator.reference.ReferenceDevice.EmulatorVersion;
import com.botmaker.shared.emulator.reference.ReferenceDevice.Gpu;
import com.botmaker.shared.emulator.reference.ReferenceDevice.HostPlatform;
import com.botmaker.shared.platform.Os;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReferenceDeviceTest {

    private static final ReferenceDevice V1 = ReferenceDevices.ANDROID_34_V1.recipe();

    @Test
    void configIniPinsScreenKeyboardAndGpu() {
        List<String> ini = AvdIni.lines(V1, CpuAbi.X86_64, PcSettings.defaults());

        assertTrue(ini.contains("hw.lcd.width=1080"), ini::toString);
        assertTrue(ini.contains("hw.lcd.height=1920"));
        assertTrue(ini.contains("hw.lcd.density=420"));
        assertTrue(ini.contains("hw.keyboard=yes"));
        assertTrue(ini.contains("hw.gpu.mode=swangle_indirect"));
        assertTrue(ini.contains("image.sysdir.1=system-images/android-34/google_apis_playstore/x86_64/"));
        assertTrue(ini.contains("AvdId=BotMaker_android-34_v1"));
        assertTrue(ini.stream().noneMatch(line -> line.startsWith("disk.dataPartition.size=")),
                "v1 keeps the emulator's default disk: " + ini);
    }

    /** v2's data disk is 128 GB, sparse; v2 differs from v1 by its disk and its version only. */
    @Test
    void v2HasALargeDataDisk() {
        ReferenceDevice v2 = ReferenceDevices.ANDROID_34_V2.recipe();
        List<String> ini = AvdIni.lines(v2, CpuAbi.X86_64, PcSettings.defaults());

        assertTrue(ini.contains("disk.dataPartition.size=128G"), ini::toString);
        assertTrue(ini.contains("AvdId=BotMaker_android-34_v2"));
        assertEquals(new ReferenceDevice(V1.id(), 2, V1.images(), V1.emulator(), V1.screen(), V1.ramMb(), V1.cores(),
                V1.gpu(), V1.locale(), V1.timezone(), V1.settings(), V1.play(), 128), v2);
        assertEquals(128, v2.drawnBy(Gpu.HOST).dataDiskGb(), "the fast AVD has the same disk");
        ReferenceDevice smaller = v2.withDataDiskGb(64);
        assertEquals(v2.avdName(), smaller.avdName(), "a smaller disk is the same AVD");
        assertTrue(AvdIni.lines(smaller, CpuAbi.X86_64, PcSettings.defaults()).contains("disk.dataPartition.size=64G"));
        assertEquals(v2.drawnBy(Gpu.HOST), ReferenceDevices.ofAvd("BotMaker_android-34_v2_fast").orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> new ReferenceDevice(V1.id(), 1, V1.images(), V1.emulator(),
                V1.screen(), V1.ramMb(), V1.cores(), V1.gpu(), V1.locale(), V1.timezone(), V1.settings(), V1.play(), -1));
    }

    @Test
    void imagePerAbi() {
        assertEquals("system-images;android-34;google_apis_playstore;x86_64",
                V1.image(CpuAbi.X86_64).orElseThrow().sdkPackage());
        assertEquals("system-images;android-34;google_apis_playstore;arm64-v8a",
                V1.image(CpuAbi.ARM64_V8A).orElseThrow().sdkPackage());
        assertTrue(AvdIni.lines(V1, CpuAbi.ARM64_V8A, PcSettings.defaults()).contains("hw.cpu.arch=arm64"));
        assertThrows(IllegalArgumentException.class, () -> AvdIni.lines(V1, CpuAbi.X86, PcSettings.defaults()));
    }

    /** This PC's memory and cores go into config.ini; with none stored, the recipe's 4096 MB and 4 cores. */
    @Test
    void configIniTakesThisPcsMemoryAndCores() {
        List<String> tuned = AvdIni.lines(V1, CpuAbi.X86_64,
                new PcSettings(8192, 6, PcSettings.WindowScale.P50, true));
        List<String> plain = AvdIni.lines(V1, CpuAbi.X86_64, PcSettings.defaults());

        assertTrue(tuned.containsAll(List.of("hw.ramSize=8192", "hw.cpu.ncore=6")), tuned::toString);
        assertTrue(plain.containsAll(List.of("hw.ramSize=4096", "hw.cpu.ncore=4")), plain::toString);
        assertTrue(tuned.contains("hw.lcd.density=420"), "the screen stays the recipe's");
    }

    /** FAST is an AVD of its own: its own name, snapshot and game layers, its config drawing on the graphics card. */
    @Test
    void eachRendererHasItsOwnSnapshot() {
        ReferenceDevice fast = V1.drawnBy(Gpu.HOST);

        assertEquals("BotMaker_android-34_v1_fast", fast.avdName());
        assertEquals("android-34 v1 fast", fast.displayName());
        assertEquals(V1.settings(), fast.settings());
        assertTrue(AvdIni.lines(fast, CpuAbi.X86_64, PcSettings.defaults()).contains("hw.gpu.mode=host"));
        Path home = Path.of("/avd");
        assertNotEquals(ReferenceBoot.snapshotFolder(home, V1, ReferenceBuild.SNAPSHOT),
                ReferenceBoot.snapshotFolder(home, fast, ReferenceBuild.SNAPSHOT));
        assertEquals(fast, ReferenceDevices.ofAvd("BotMaker_android-34_v1_fast").orElseThrow());
        assertEquals(V1, ReferenceDevices.ofAvd("BotMaker_android-34_v1").orElseThrow());
        assertTrue(ReferenceDevices.ofAvd("BotMaker_android-34_v1_unknown").isEmpty());
        assertTrue(ReferenceDevices.ofAvd("Pixel_7").isEmpty());
    }

    @Test
    void idsParseTotally() {
        assertEquals(ReferenceDevices.ANDROID_34_V1, ReferenceDevices.fromId(" Android-34-v1 "));
        assertEquals(ReferenceDevices.UNKNOWN, ReferenceDevices.fromId("android-99-v7"));
        assertEquals(ReferenceDevices.UNKNOWN, ReferenceDevices.fromId(null));
        assertEquals(Gpu.UNKNOWN, Gpu.fromId("vulkan"));
    }

    /** A new bot is given the newest version not deprecated; with every version deprecated, none is offered. */
    @Test
    void deprecatedVersionIsNotOffered() {
        assertEquals(ReferenceDevices.ANDROID_34_V2, ReferenceDevices.newest());
        assertEquals(ReferenceDevices.ANDROID_34_V1,
                ReferenceDevices.newestOf(List.of(ReferenceDevices.ANDROID_34_V1), ref -> false));
        assertEquals(ReferenceDevices.UNKNOWN,
                ReferenceDevices.newestOf(List.of(ReferenceDevices.ANDROID_34_V1), ref -> true));
        assertEquals(ReferenceDevices.UNKNOWN,
                ReferenceDevices.newestOf(List.of(ReferenceDevices.UNKNOWN), ref -> false));
    }

    @Test
    void v1PinsEmulatorBuild16740729() {
        EmulatorBuild pinned = V1.emulator();

        assertEquals(new EmulatorVersion(37, 2, 13), pinned.version());
        assertEquals("emulator-linux_x64-16740729.zip", pinned.zipName(HostPlatform.LINUX_X64));
        assertTrue(pinned.zip(HostPlatform.WINDOWS_X64).isPresent());
        assertTrue(pinned.zip(HostPlatform.MAC_ARM64).isPresent());
        assertTrue(pinned.zip(HostPlatform.UNKNOWN).isEmpty());
    }

    @Test
    void hostPlatformsAreTheOnesGoogleServes() {
        assertEquals(HostPlatform.LINUX_X64, HostPlatform.of(Os.LINUX, CpuAbi.X86_64));
        assertEquals(HostPlatform.UNKNOWN, HostPlatform.of(Os.LINUX, CpuAbi.ARM64_V8A), "Linux on ARM is not served");
        assertEquals(HostPlatform.MAC_ARM64, HostPlatform.of(Os.MAC, CpuAbi.ARM64_V8A));
        assertEquals(HostPlatform.WINDOWS_X64, HostPlatform.fromId(" windows_x64 "));
        assertEquals(HostPlatform.UNKNOWN, HostPlatform.fromId("beos"));
    }
}
