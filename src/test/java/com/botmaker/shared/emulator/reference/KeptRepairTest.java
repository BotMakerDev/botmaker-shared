// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Spawn;
import com.botmaker.shared.emulator.EmulatorGrpc.SnapshotState;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Tools;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A kept device's drift after its boot: settings set back, versions that went up only noted, nothing of its own lost. */
class KeptRepairTest {

    private static final ReferenceDevice RECIPE = ReferenceBuildTest.laterPlay(ReferenceDevices.ANDROID_34_V1.recipe());

    @TempDir
    Path home;

    @Test
    void aSettingThatDriftedIsSetBack() throws Exception {
        FakeHost host = new FakeHost(readBack(Map.of("animator_duration_scale", "1")));
        KeptRepair.Repaired repaired = KeptRepair.repair(RECIPE, tools(), host, folder());

        assertTrue(host.commands.stream().anyMatch(c -> c.endsWith("shell settings put global animator_duration_scale 0")),
                host.commands.toString());
        assertEquals(1, repaired.setBack().size(), repaired.toString());
        assertTrue(repaired.setBack().getFirst().contains("global/animator_duration_scale"), repaired.toString());
        assertTrue(repaired.wentUp().isEmpty(), repaired.toString());
        // nothing else is written when nothing else moved
        assertEquals(1, host.commands.stream().filter(c -> c.contains("settings put")).count());
    }

    @Test
    void aSettingWithItsOwnCommandIsSetBackByIt() throws Exception {
        FakeHost host = new FakeHost(readBack(Map.of("zen_mode", "0")));
        KeptRepair.repair(RECIPE, tools(), host, folder());

        assertTrue(host.commands.stream().anyMatch(c -> c.endsWith("shell cmd notification set_dnd none")),
                host.commands.toString());
    }

    @Test
    void googlePlayTurnedOnIsTurnedOffAgain() throws Exception {
        FakeHost host = new FakeHost(readBack(Map.of()).replace("@@play-disabled\npackage:com.android.vending\n",
                "@@play-disabled\n"));
        KeptRepair.Repaired repaired = KeptRepair.repair(RECIPE, tools(), host, folder());

        assertTrue(host.commands.stream().anyMatch(c -> c.endsWith("shell pm disable-user --user 0 com.android.vending")),
                host.commands.toString());
        assertEquals(1, repaired.setBack().size(), repaired.toString());
    }

    @Test
    void aVersionThatWentUpIsOnlyNoted() throws Exception {
        FakeHost host = new FakeHost(readBack(Map.of())
                .replace("versionName=26.46.33 (190800-1025939565)", "versionName=26.50.10 (190800-1)")
                .replace("com.google.android.webview, 113.0.5672.136", "com.google.android.webview, 120.0.1"));
        KeptRepair.Repaired repaired = KeptRepair.repair(RECIPE, tools(), host, folder());

        assertEquals(2, repaired.wentUp().size(), repaired.toString());
        assertTrue(repaired.wentUp().stream().anyMatch(w -> w.contains("26.50.10") && w.contains("26.46.33")),
                repaired.toString());
        assertTrue(repaired.wentUp().stream().anyMatch(w -> w.contains("120.0.1") && w.contains("113.0.5672.136")),
                repaired.toString());
        assertTrue(repaired.setBack().isEmpty(), repaired.toString());
        // only the read ran: nothing is installed or uninstalled
        assertEquals(1, host.commands.size(), host.commands.toString());
    }

    @Test
    void anUnreadVersionIsSaidUnreadNotGoneUp() throws Exception {
        FakeHost host = new FakeHost(readBack(Map.of())
                .replaceAll("@@play-services\\n[^@]*", "@@play-services\n"));
        KeptRepair.Repaired repaired = KeptRepair.repair(RECIPE, tools(), host, folder());

        assertTrue(repaired.wentUp().isEmpty(), repaired.toString());
        assertEquals(List.of("Play services's version was not read"), repaired.left());
    }

    @Test
    void aCommandThatCannotRunIsNotedAndTheRepairGoesOn() throws Exception {
        FakeHost host = new FakeHost(readBack(Map.of("animator_duration_scale", "1", "font_scale", "1.3")));
        host.failing = "font_scale";
        KeptRepair.Repaired repaired = KeptRepair.repair(RECIPE, tools(), host, folder());

        assertEquals(1, repaired.setBack().size(), repaired.toString());
        assertTrue(repaired.setBack().getFirst().contains("animator_duration_scale"), repaired.toString());
        assertEquals(1, repaired.left().size(), repaired.toString());
        assertTrue(repaired.left().getFirst().startsWith("system/font_scale was 1.3, and setting it back failed"),
                repaired.toString());
    }

    @Test
    void aDeviceAsItsRecipeRunsOnlyTheRead() throws Exception {
        FakeHost host = new FakeHost(readBack(Map.of()));
        KeptRepair.Repaired repaired = KeptRepair.repair(RECIPE, tools(), host, folder());

        assertTrue(repaired.setBack().isEmpty() && repaired.wentUp().isEmpty() && repaired.left().isEmpty(),
                repaired.toString());
        assertEquals(1, host.commands.size(), host.commands.toString());
    }

    @Test
    void nothingTouchesAccountsOrGames() throws Exception {
        String drifted = readBack(Map.of("animator_duration_scale", "1", "zen_mode", "0", "font_scale", "1.3"))
                .replace("@@play-disabled\npackage:com.android.vending\n", "@@play-disabled\n")
                .replace("versionName=54.7.11-34", "versionName=55.0.1-34")
                .replace("Physical density: 420", "Physical density: 420\nOverride density: 300")
                .replace("@@locale\nen-US", "@@locale\nfr-FR");
        FakeHost host = new FakeHost(drifted);
        KeptRepair.Repaired repaired = KeptRepair.repair(RECIPE, tools(), host, folder());

        assertFalse(repaired.setBack().isEmpty());
        for (String command : host.commands) {
            assertFalse(command.contains("pm clear") || command.contains("pm uninstall") || command.contains("account")
                    || command.contains(" rm ") || command.contains("wipe"), command);
        }
        assertTrue(repaired.left().stream().anyMatch(l -> l.contains("fr-FR")), repaired.toString());
    }

    @Test
    void aDeviceWhoseValuesCannotBeReadIsLeftAsItIs() {
        FakeHost host = new FakeHost("nothing");
        IOException thrown = assertThrows(IOException.class,
                () -> KeptRepair.repair(RECIPE, tools(), host, folder()));
        assertTrue(thrown.getMessage().contains("not read"), thrown.getMessage());
        assertEquals(1, host.commands.size());
    }

    private Tools tools() {
        return new Tools(home, null, null, home.resolve("emulator"), Path.of("adb"), home, 5560, 8560);
    }

    /** The kept device's folder, holding the fingerprint its reference was built with. */
    private Path folder() throws IOException {
        Path folder = Files.createDirectories(home.resolve(RECIPE.avdName() + "_kept1.avd"));
        Files.writeString(folder.resolve(ReferenceBuild.FINGERPRINT_FILE),
                Fingerprint.parse(RECIPE, readBack(Map.of())).toJson());
        return folder;
    }

    /** What the device prints, its recipe's values but {@code changed}, by setting name. */
    private static String readBack(Map<String, String> changed) {
        String out = ReferenceBuildTest.readBack(false);
        for (DeviceSetting setting : RECIPE.settings()) {
            String to = changed.get(setting.key().name());
            if (to != null) {
                out = out.replace("@@setting " + setting.key() + "\n" + setting.value() + "\n",
                        "@@setting " + setting.key() + "\n" + to + "\n");
            }
        }
        return out;
    }

    /** Prints {@code readBack} for the fingerprint's script; records every command. */
    private static final class FakeHost implements ReferenceBuild.Host {
        final List<String> commands = new ArrayList<>();
        final String readBack;
        /** A word whose {@code settings put} cannot be run (adb gone); none when null. */
        String failing;

        FakeHost(String readBack) {
            this.readBack = readBack;
        }

        @Override
        public Spawn.Completed run(Duration timeout, List<String> command) throws IOException {
            String line = String.join(" ", command);
            commands.add(line);
            if (failing != null && line.contains("settings put") && line.contains(failing)) {
                throw new IOException("adb: device offline");
            }
            return new Spawn.Completed(0, line.contains("@@size") ? readBack : "");
        }

        @Override
        public ReferenceBuild.Started start(List<String> command, Map<String, String> env) {
            throw new AssertionError("nothing starts");
        }

        @Override
        public void write(Path file, String text) {
            throw new AssertionError("nothing is written: " + file);
        }

        @Override
        public Optional<String> read(Path file) throws IOException {
            return Files.isRegularFile(file) ? Optional.of(Files.readString(file)) : Optional.empty();
        }

        @Override
        public long nanoTime() {
            return 0;
        }

        @Override
        public void pause(Duration duration) {}

        @Override
        public SnapshotState snapshot(int grpcPort, String id) {
            throw new AssertionError();
        }

        @Override
        public boolean save(int grpcPort, String id) {
            throw new AssertionError();
        }

        @Override
        public boolean delete(int grpcPort, String id) {
            throw new AssertionError();
        }
    }
}
