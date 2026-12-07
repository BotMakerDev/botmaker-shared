// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NoSwapTest {

    /** Where a scope starts, the emulator runs in one never swapped out; elsewhere, as it is. */
    @Test
    void anEmulatorRunsInANoSwapScopeWhereThereIsOne() {
        List<String> emulator = List.of("/sdk/emulator/emulator", "-avd", "BotMaker_android-34_v1");
        assertEquals(List.of("systemd-run", "--user", "--scope", "--quiet", "-p", "MemorySwapMax=0", "--",
                "/sdk/emulator/emulator", "-avd", "BotMaker_android-34_v1"), NoSwap.command(emulator, true));
        assertEquals(emulator, NoSwap.command(emulator, false));
    }

    /** A command already scoped is not scoped twice. */
    @Test
    void aScopedCommandIsLeftAlone() {
        List<String> scoped = NoSwap.command(List.of("emulator"), true);
        assertEquals(scoped, NoSwap.command(scoped, true));
    }
}
