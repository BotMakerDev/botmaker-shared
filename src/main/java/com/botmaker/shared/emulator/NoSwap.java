// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * An emulator started where the PC never swaps its memory out (2026-12-07, the user's call): a guest whose RAM went to
 * the host's swap froze for seconds at a time, and Android said "System UI isn't responding" (Sword x Staff's reference
 * device on a 14 GB PC with zram full, qemu 2 GB of its 3.7 GB swapped). On Linux with systemd, the command runs in a
 * user scope with {@code MemorySwapMax=0}, so the kernel takes memory from other programs first; {@code MemoryLow}
 * would protect nothing there, since no parent slice holds a share to hand down. Elsewhere the command is run as it is.
 */
public final class NoSwap {

    private static final List<String> SCOPE = List.of("systemd-run", "--user", "--scope", "--quiet", "-p",
            "MemorySwapMax=0", "--");
    private static final Supplier<Boolean> AVAILABLE = memoize(NoSwap::probe);

    private NoSwap() {}

    /** {@code command}, run in a scope that is never swapped out where this PC has one. */
    public static List<String> guarded(List<String> command) {
        return command(command, AVAILABLE.get());
    }

    /** {@code command} behind {@link #SCOPE} when {@code available}, else itself. */
    static List<String> command(List<String> command, boolean available) {
        if (!available || command.isEmpty() || command.getFirst().equals("systemd-run")) return command;
        List<String> scoped = new ArrayList<>(SCOPE);
        scoped.addAll(command);
        return List.copyOf(scoped);
    }

    /** Whether a no-swap user scope starts here: Linux, systemd-run on the PATH, and a user manager that answers. */
    private static boolean probe() {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux")) return false;
        try {
            List<String> test = new ArrayList<>(SCOPE);
            test.add("true");
            Process process = new ProcessBuilder(test).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return false;
            }
            return process.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static Supplier<Boolean> memoize(Supplier<Boolean> once) {
        return new Supplier<>() {
            private volatile Boolean value;

            @Override
            public Boolean get() {
                Boolean read = value;
                if (read == null) value = read = once.get();
                return read;
            }
        };
    }
}
