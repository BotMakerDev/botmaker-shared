// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import com.botmaker.shared.platform.Os;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmulatorTokensTest {

    @TempDir
    Path folder;

    @Test
    void theTokenIsTheOneOfTheEmulatorOnThatPort() throws IOException {
        announce("pid_11.ini", "grpc.port=8554", "grpc.token=first");
        announce("pid_12_info.ini", "grpc.token=second", "grpc.port=8556");

        assertEquals(Optional.of("first"), token(8554));
        assertEquals(Optional.of("second"), token(8556));
        assertEquals(Optional.empty(), token(855), "a port is matched whole");
    }

    /** A killed emulator leaves its file, and the next one takes its port. */
    @Test
    void aDeadEmulatorsTokenIsNeverUsed() throws IOException {
        announce("pid_11.ini", "grpc.port=8554", "grpc.token=dead");
        announce("pid_12.ini", "grpc.port=8554", "grpc.token=alive");

        assertEquals(Optional.of("alive"), EmulatorTokens.of(8554, List.of(folder), pid -> pid == 12));
        assertEquals(Optional.empty(), EmulatorTokens.of(8554, List.of(folder), pid -> false));
    }

    @Test
    void anEmulatorThatAsksForNoneHasNone() throws IOException {
        announce("pid_11.ini", "grpc.port=8554");
        announce("pid_x.ini", "grpc.port=8554", "grpc.token=not an emulator's");

        assertEquals(Optional.empty(), token(8554));
        assertEquals(Optional.empty(), EmulatorTokens.of(8554, List.of(folder.resolve("none")), pid -> true));
    }

    @Test
    void eachSystemHasItsFolder() {
        Path home = Path.of("/home/someone");
        Path fallback = home.resolve(".android/avd/running");

        assertEquals(List.of(Path.of("/run/user/7/avd/running"), fallback),
                EmulatorTokens.folders(Map.of("XDG_RUNTIME_DIR", "/run/user/7"), Os.LINUX, home));
        assertEquals(List.of(Path.of("/local/Temp/avd/running"), fallback),
                EmulatorTokens.folders(Map.of("LOCALAPPDATA", "/local"), Os.WINDOWS, home));
        assertEquals(List.of(home.resolve("Library/Caches/TemporaryItems/avd/running"), fallback),
                EmulatorTokens.folders(Map.of(), Os.MAC, home));
        assertTrue(EmulatorTokens.folders(Map.of("ANDROID_EMULATOR_HOME", "/emu"), Os.LINUX, home)
                .contains(Path.of("/emu/avd/running")));
    }

    private Optional<String> token(int port) {
        return EmulatorTokens.of(port, List.of(folder), pid -> true);
    }

    private void announce(String name, String... lines) throws IOException {
        Files.write(folder.resolve(name), List.of(lines));
    }
}
