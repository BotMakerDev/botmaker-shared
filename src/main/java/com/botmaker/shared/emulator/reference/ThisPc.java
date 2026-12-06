// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.emulator.reference.PcSettings.Limits;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Where the reference devices read this PC's {@link PcSettings}: the SDK keeps them among its values of this PC and
 * points this at them when it loads, since the boots and builds start from places that hold no services (a listed
 * instance's start command, a game's install). Read afresh at every boot.
 *
 * <p>The source answers empty when it could not read them, which is not the same as "none kept" (the defaults): a
 * boot that does not know this PC's memory and cores never rebuilds a device for differing from them.
 */
public final class ThisPc {

    private static volatile Supplier<Optional<PcSettings>> source = Optional::empty;

    private ThisPc() {}

    /** This PC's settings, fitted to this PC ({@link PcSettings#fittedTo}); empty when they could not be read. */
    public static Optional<PcSettings> read() {
        try {
            Optional<PcSettings> settings = source.get();
            return settings == null ? Optional.empty() : settings.map(read -> read.fittedTo(Limits.host()));
        } catch (RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    /** {@link #read}, or the defaults when they could not be read: for what a guess cannot harm (sound, scale). */
    public static PcSettings settings() {
        return read().orElseGet(PcSettings::defaults);
    }

    /**
     * Reads this PC's settings from {@code settings} from now on: the settings kept, the defaults when none are, empty
     * when they could not be read.
     */
    public static void readFrom(Supplier<Optional<PcSettings>> settings) {
        source = Objects.requireNonNull(settings, "settings");
    }
}
