// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.vm.VmSize;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * This PC's own settings for every reference device on it (spec {@code 2026-12-06-reference-pc-settings-design.md}):
 * values that change nothing on the screen, so the user sets them, never a bot. Memory and cores are written into each
 * AVD's {@code config.ini} and saved with its snapshot, so a change rebuilds the device ({@link #drift}); the window's
 * scale and the sound are read at every boot.
 *
 * @param ramMb the memory, in megabytes; 0 for the recipe's own
 * @param cores the processor cores; 0 for the recipe's own
 * @param scale the emulator window's size
 * @param sound  whether the emulator plays sound
 * @param copies how many copies of each reference may run at once, each one more place a run is dealt
 *               ({@link ReferenceDevices#copyName}); from 1 to {@link #MAX_COPIES}
 */
public record PcSettings(int ramMb, int cores, WindowScale scale, boolean sound, int copies) {

    /** The most copies of one reference at once. */
    public static final int MAX_COPIES = 8;

    /** The least memory a reference device boots with. */
    public static final int MIN_RAM_MB = 2048;
    /** The fewest cores a reference device boots with. */
    public static final int MIN_CORES = 2;
    /** The memory left to the PC itself, whatever the devices take. */
    public static final int PC_KEEPS_MB = 2048;

    public PcSettings {
        if (ramMb < 0 || cores < 0) throw new IllegalArgumentException("Memory and cores cannot be negative");
        scale = scale == null ? WindowScale.P75 : scale;
        copies = Math.clamp(copies, 1, MAX_COPIES);
    }

    /** One copy of each reference at a time. */
    public PcSettings(int ramMb, int cores, WindowScale scale, boolean sound) {
        this(ramMb, cores, scale, sound, 1);
    }

    /** No value of this PC: the recipe's memory and cores, the window at 75 %, no sound, one copy. */
    public static PcSettings defaults() {
        return new PcSettings(0, 0, WindowScale.P75, false, 1);
    }

    /** The memory {@code recipe} boots with here. */
    public int ramMb(ReferenceDevice recipe) {
        return ramMb == 0 ? recipe.ramMb() : ramMb;
    }

    /** The cores {@code recipe} boots with here. */
    public int cores(ReferenceDevice recipe) {
        return cores == 0 ? recipe.cores() : cores;
    }

    /** Why these settings do not fit a PC of {@code limits}; empty when they do. A 0 (the recipe's) always fits. */
    public Optional<String> refusal(Limits limits) {
        if (ramMb != 0 && (ramMb < MIN_RAM_MB || ramMb > limits.maxRamMb())) {
            return Optional.of("Memory must be from " + MIN_RAM_MB + " to " + limits.maxRamMb() + " MB on this PC");
        }
        if (cores != 0 && (cores < MIN_CORES || cores > limits.cores())) {
            return Optional.of("Cores must be from " + MIN_CORES + " to " + limits.cores() + " on this PC");
        }
        return Optional.empty();
    }

    /**
     * These settings brought within {@code limits}: a value kept on a PC that since has less memory or fewer cores, or
     * edited by hand, is moved to the nearest one that fits, so it never reaches a {@code config.ini} unchecked.
     */
    public PcSettings fittedTo(Limits limits) {
        int ram = ramMb == 0 ? 0 : Math.clamp(ramMb, MIN_RAM_MB, limits.maxRamMb());
        int ncore = cores == 0 ? 0 : Math.clamp(cores, MIN_CORES, Math.max(MIN_CORES, limits.cores()));
        return new PcSettings(ram, ncore, scale, sound, copies);
    }

    /**
     * How {@code configIni}, an AVD's {@code config.ini} as it is on disk, differs from these settings for
     * {@code recipe}: each a phrase for a person, empty when its memory and cores are these. A snapshot loads only with
     * the memory and cores it was saved with, so any difference is a rebuild.
     */
    public List<String> drift(ReferenceDevice recipe, String configIni) {
        List<String> drift = new ArrayList<>();
        OptionalInt ram = number(configIni, "hw.ramSize");
        if (ram.isEmpty() || ram.getAsInt() != ramMb(recipe)) {
            drift.add("memory is " + (ram.isEmpty() ? "unset" : ram.getAsInt() + " MB") + ", this PC's setting "
                    + ramMb(recipe) + " MB");
        }
        OptionalInt ncore = number(configIni, "hw.cpu.ncore");
        if (ncore.isEmpty() || ncore.getAsInt() != cores(recipe)) {
            drift.add("cores are " + (ncore.isEmpty() ? "unset" : ncore.getAsInt()) + ", this PC's setting "
                    + cores(recipe));
        }
        return drift;
    }

    /** The leading digits of {@code key}'s value in an ini text; empty when it has none. */
    private static OptionalInt number(String ini, String key) {
        for (String line : ini.split("\\R")) {
            int eq = line.indexOf('=');
            if (eq <= 0 || !line.substring(0, eq).strip().equals(key)) continue;
            String value = line.substring(eq + 1).strip();
            int end = 0;
            while (end < value.length() && Character.isDigit(value.charAt(end))) end++;
            if (end == 0 || end > 9) return OptionalInt.empty();
            return OptionalInt.of(Integer.parseInt(value.substring(0, end)));
        }
        return OptionalInt.empty();
    }

    /**
     * What a PC can give a reference device.
     *
     * @param ramMb its physical memory, in megabytes
     * @param cores its processor cores
     */
    public record Limits(long ramMb, int cores) {

        /** This PC's. */
        public static Limits host() {
            return new Limits(VmSize.hostMemoryMb(), Runtime.getRuntime().availableProcessors());
        }

        /** The most memory a device may take: the PC's less what it keeps, never under {@link #MIN_RAM_MB}. */
        public int maxRamMb() {
            return (int) Math.clamp(ramMb - PC_KEEPS_MB, MIN_RAM_MB, Integer.MAX_VALUE);
        }
    }

    /** How large the emulator's window is drawn, written as its {@code window.scale} at every boot. */
    public enum WindowScale {
        P50("50", "50 %", 0.5),
        P75("75", "75 %", 0.75),
        P100("100", "100 %", 1.0),
        /** A scale this version does not know: the emulator picks its own. */
        UNKNOWN("unknown", "Unknown", -1);

        private final String id;
        private final String displayName;
        private final double factor;

        WindowScale(String id, String displayName, double factor) {
            this.id = id;
            this.displayName = displayName;
            this.factor = factor;
        }

        public String id() {
            return id;
        }

        public String displayName() {
            return displayName;
        }

        /** The emulator's {@code window.scale}; -1 lets it pick. */
        public double factor() {
            return factor;
        }

        /** The scale {@code id} names; {@link #UNKNOWN} for any other. */
        public static WindowScale fromId(String id) {
            for (WindowScale scale : values()) {
                if (scale != UNKNOWN && scale.id.equals(id)) return scale;
            }
            return UNKNOWN;
        }
    }
}
