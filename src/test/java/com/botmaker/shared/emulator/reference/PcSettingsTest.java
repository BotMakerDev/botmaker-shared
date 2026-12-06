// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.emulator.reference.PcSettings.Limits;
import com.botmaker.shared.emulator.reference.PcSettings.WindowScale;
import com.botmaker.shared.launch.LaunchSpec;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PcSettingsTest {

    private static final ReferenceDevice V1 = ReferenceDevices.ANDROID_34_V1.recipe();
    /** A PC of 16 GB and 8 cores: a device may take 2048 to 14336 MB, 2 to 8 cores. */
    private static final Limits PC = new Limits(16384, 8);

    @Test
    void boundsFollowThePc() {
        assertTrue(memory(2048).refusal(PC).isEmpty());
        assertTrue(memory(14336).refusal(PC).isEmpty());
        assertTrue(memory(2047).refusal(PC).orElseThrow().contains("from 2048 to 14336 MB"));
        assertTrue(memory(14337).refusal(PC).isPresent());
        assertTrue(cores(2).refusal(PC).isEmpty());
        assertTrue(cores(8).refusal(PC).isEmpty());
        assertTrue(cores(1).refusal(PC).orElseThrow().contains("from 2 to 8"));
        assertTrue(cores(9).refusal(PC).isPresent());
        assertTrue(PcSettings.defaults().refusal(new Limits(1024, 1)).isEmpty(), "the recipe's own always fits");
        assertEquals(PcSettings.MIN_RAM_MB, new Limits(3000, 4).maxRamMb(), "a small PC still offers the least");
        assertThrows(IllegalArgumentException.class, () -> memory(-1));
    }

    @Test
    void defaultsAreTheRecipes() {
        PcSettings none = PcSettings.defaults();

        assertEquals(4096, none.ramMb(V1));
        assertEquals(4, none.cores(V1));
        assertEquals(WindowScale.P75, none.scale());
        assertEquals(false, none.sound());
        assertEquals(WindowScale.P75, new PcSettings(0, 0, null, false).scale());
    }

    @Test
    void copiesAreOneByDefaultAndBounded() {
        assertEquals(1, PcSettings.defaults().copies());
        assertEquals(1, new PcSettings(0, 0, WindowScale.P75, false).copies());
        assertEquals(1, new PcSettings(0, 0, WindowScale.P75, false, 0).copies());
        assertEquals(PcSettings.MAX_COPIES, new PcSettings(0, 0, WindowScale.P75, false, 99).copies());
        assertEquals(3, new PcSettings(0, 0, WindowScale.P75, false, 3).fittedTo(PC).copies());
    }

    @Test
    void aCopyIsNamedAfterItsAvdAndReadsAsIt() {
        String avd = "BotMaker_android-34_v1";
        assertEquals(avd, ReferenceDevices.copyName(avd, 1));
        assertEquals(avd + " (2)", ReferenceDevices.copyName(avd, 2));
        assertEquals(avd, ReferenceDevices.avdOf(avd + " (2)"));
        assertEquals("Pixel (x)", ReferenceDevices.avdOf("Pixel (x)"));
        assertEquals("Pixel (2", ReferenceDevices.avdOf("Pixel (2"));
        assertEquals(ReferenceDevices.ofAvd(avd), ReferenceDevices.ofAvd(avd + " (3)"));
        assertTrue(ReferenceDevices.ofAvd(avd + " (3)").isPresent());
    }

    /** A copy's name sits in a launch target, {@code <package>@<instance>#<page>}, and leaves its page whole. */
    @Test
    void aCopysLaunchTargetKeepsItsPage() {
        String copy = ReferenceDevices.copyName("BotMaker_android-34_v1", 2);
        LaunchSpec spec = LaunchSpec.emulatorApp("com.google.android.gms", copy, "google-sign-in");

        assertEquals("google-sign-in", spec.emulatorPage());
        assertEquals(copy, spec.emulatorInstance());
    }

    @Test
    void scaleIdsAreTotal() {
        assertEquals(WindowScale.P50, WindowScale.fromId("50"));
        assertEquals(WindowScale.P100, WindowScale.fromId("100"));
        assertEquals(WindowScale.UNKNOWN, WindowScale.fromId("unknown"));
        assertEquals(WindowScale.UNKNOWN, WindowScale.fromId("33"));
        assertEquals(WindowScale.UNKNOWN, WindowScale.fromId(null));
        assertEquals("75 %", WindowScale.P75.displayName());
    }

    @Test
    void driftComparesConfigIni() {
        String ini = "hw.cpu.ncore = 4\nhw.ramSize=4096M\nhw.lcd.density=420\n";

        assertEquals(List.of(), PcSettings.defaults().drift(V1, ini));
        assertEquals(List.of("memory is 4096 MB, this PC's setting 8192 MB"), memory(8192).drift(V1, ini));
        assertEquals(List.of("cores are 4, this PC's setting 6"), cores(6).drift(V1, ini));
        assertEquals(2, PcSettings.defaults().drift(V1, "hw.lcd.density=420").size(), "missing keys are drift");
    }

    private static PcSettings memory(int mb) {
        return new PcSettings(mb, 0, WindowScale.P75, false);
    }

    private static PcSettings cores(int cores) {
        return new PcSettings(0, cores, WindowScale.P75, false);
    }
}
