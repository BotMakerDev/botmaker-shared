// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CpuAbiTest {

    @Test
    void thePcsKindFromJavasArch() {
        assertEquals(CpuAbi.X86_64, CpuAbi.ofArch("amd64"));
        assertEquals(CpuAbi.X86_64, CpuAbi.ofArch("x86_64"));
        assertEquals(CpuAbi.ARM64_V8A, CpuAbi.ofArch("aarch64"));
        assertEquals(CpuAbi.UNKNOWN, CpuAbi.ofArch("riscv64"));
    }
}
