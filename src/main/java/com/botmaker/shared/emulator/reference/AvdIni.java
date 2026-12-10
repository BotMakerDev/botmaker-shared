// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.emulator.CpuAbi;
import com.botmaker.shared.emulator.reference.ReferenceDevice.Screen;
import com.botmaker.shared.emulator.reference.ReferenceDevice.SystemImage;

import java.util.ArrayList;
import java.util.List;

/**
 * The {@code config.ini} of a reference device's AVD, written from its recipe: the emulator's own hardware keys,
 * which no setting in Android can change once it boots.
 */
public final class AvdIni {

    private AvdIni() {}

    /**
     * Every line of {@code config.ini} for {@code recipe} on a PC of processor kind {@code abi}, its memory and cores
     * {@code pc}'s.
     *
     * @throws IllegalArgumentException when the recipe has no image for {@code abi}
     */
    public static List<String> lines(ReferenceDevice recipe, CpuAbi abi, PcSettings pc) {
        SystemImage image = recipe.image(abi).orElseThrow(() -> new IllegalArgumentException(
                recipe.displayName() + " has no system image for " + abi.displayName()));
        Screen screen = recipe.screen();
        List<String> lines = new ArrayList<>(List.of(
                "avd.ini.encoding=UTF-8",
                "AvdId=" + recipe.avdName(),
                "avd.ini.displayname=" + recipe.avdName(),
                "abi.type=" + abi.id(),
                "hw.cpu.arch=" + arch(abi),
                "hw.cpu.ncore=" + pc.cores(recipe),
                "hw.ramSize=" + pc.ramMb(recipe),
                "image.sysdir.1=" + image.sdkFolder(),
                "tag.id=" + image.tag(),
                "tag.display=Google Play",
                "PlayStore.enabled=true",
                "hw.lcd.width=" + screen.width(),
                "hw.lcd.height=" + screen.height(),
                "hw.lcd.density=" + screen.dpi(),
                "hw.initialOrientation=portrait",
                "skin.name=" + screen.width() + "x" + screen.height(),
                "skin.dynamic=yes",
                "showDeviceFrame=no",
                "hw.mainKeys=no",
                "hw.keyboard=yes",
                "hw.gpu.enabled=yes",
                "hw.gpu.mode=" + recipe.gpu().id(),
                "hw.camera.back=none",
                "hw.camera.front=none",
                "hw.audioInput=no",
                "fastboot.forceColdBoot=no"));
        // The data disk is formatted at the first boot and never grown after: a Play image has no root and Android 14
        // encrypts /data. With no key the emulator's default, 10 GB, which v1 keeps.
        if (recipe.dataDiskGb() > 0) lines.add("disk.dataPartition.size=" + recipe.dataDiskGb() + "G");
        return List.copyOf(lines);
    }

    /** The emulator's name for the processor, which differs from Android's for ARM. */
    static String arch(CpuAbi abi) {
        return switch (abi) {
            case ARM64_V8A -> "arm64";
            case ARMEABI_V7A -> "arm";
            default -> abi.id();
        };
    }
}
