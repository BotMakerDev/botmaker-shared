// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;

/**
 * One Android setting a reference device holds, as {@code settings put <namespace> <key> <value>} writes it and
 * {@code settings get} reads it back.
 */
public record DeviceSetting(Key key, String value) {

    public DeviceSetting {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
    }

    public static DeviceSetting of(Namespace namespace, String name, String value) {
        return new DeviceSetting(new Key(namespace, name), value);
    }

    /** Whether {@code read}, as {@code settings get} printed it, is this value: decimals compare as decimals. */
    public boolean heldBy(String read) {
        if (read == null) return false;
        String got = read.strip();
        if (got.equals(value)) return true;
        try {
            return new BigDecimal(got).compareTo(new BigDecimal(value)) == 0;
        } catch (NumberFormatException notANumber) {
            return false;
        }
    }

    /** Which setting: its table and its name. */
    public record Key(Namespace namespace, String name) {

        public Key {
            Objects.requireNonNull(namespace, "namespace");
            Objects.requireNonNull(name, "name");
            if (namespace == Namespace.UNKNOWN) throw new IllegalArgumentException("No settings table for " + name);
        }

        @Override
        public String toString() {
            return namespace.id() + "/" + name;
        }
    }

    /** The settings table, as {@code settings} names it. */
    public enum Namespace {
        SYSTEM("system", "System"),
        SECURE("secure", "Secure"),
        GLOBAL("global", "Global"),
        UNKNOWN("unknown", "Unknown");

        private final String id;
        private final String displayName;

        Namespace(String id, String displayName) {
            this.id = id;
            this.displayName = displayName;
        }

        public String id() {
            return id;
        }

        public String displayName() {
            return displayName;
        }

        /** The table named {@code id}; {@link #UNKNOWN} for any other, never a throw. */
        public static Namespace fromId(String id) {
            String wanted = id == null ? "" : id.strip().toLowerCase(Locale.ROOT);
            return Arrays.stream(values()).filter(ns -> ns != UNKNOWN && ns.id.equals(wanted))
                    .findFirst().orElse(UNKNOWN);
        }
    }
}
