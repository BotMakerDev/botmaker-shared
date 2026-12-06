// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Spawn;
import com.botmaker.shared.emulator.CpuAbi;
import com.botmaker.shared.emulator.EmulatorGrpc;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReferenceBuildTest {

    private static final ReferenceDevice RECIPE = ReferenceDevices.ANDROID_34_V1.recipe();
    private static final String PACKAGE = "system-images;android-34;google_apis_playstore;x86_64";

    @TempDir
    Path home;

    @Test
    void readsTheRevisionFromEitherSdkmanagersTable() {
        assertEquals(OptionalInt.of(14), ReferenceBuild.revisionIn(
                "  Path | Version | Description\n  " + PACKAGE + " | 14 | Google Play\n", PACKAGE));
        assertEquals(OptionalInt.of(14), ReferenceBuild.revisionIn("Installed packages:\n"
                + "  system-images/android-33/google_apis_playstore/x86_64                 9.0.0      Google Play\n"
                + "  system-images/android-34/google_apis_playstore/x86_64                 14.0.0     Google Play Intel "
                + "x86_64 Atom System Image\n", PACKAGE));
    }

    @Test
    void buildsInOrderAndSavesTheSnapshot() {
        FakeHost host = new FakeHost(true, 14, readBack(false));
        List<BuildStep> steps = new ArrayList<>();

        ReferenceBuild.Result result = ReferenceBuild.build(RECIPE, CpuAbi.X86_64, PcSettings.defaults(), steps::add, tools(),
                host);

        assertInstanceOf(ReferenceBuild.Built.class, result);
        assertEquals(List.of(BuildStep.INSTALL_IMAGE, BuildStep.CREATE_AVD,
                BuildStep.COLD_BOOT, BuildStep.APPLY_SETTINGS, BuildStep.FIRST_RUN, BuildStep.READ_BACK,
                BuildStep.SAVE_SNAPSHOT, BuildStep.WRITE_FINGERPRINT), steps);
        assertTrue(host.ran("avdmanager create avd -n BotMaker_android-34_v1 -k " + PACKAGE));
        assertEquals(List.of("no\n"), host.inputs.entrySet().stream()
                .filter(e -> e.getKey().contains("avdmanager create avd")).map(Map.Entry::getValue).toList(),
                "avdmanager's custom hardware profile question is answered no");
        assertTrue(host.ran("emulator -avd BotMaker_android-34_v1 -port 5560 -grpc 8560 -gpu swangle_indirect"
                + " -no-snapshot-load"));
        assertTrue(host.ran("shell settings put global window_animation_scale 0"));
        assertTrue(host.ran("shell cmd uimode night yes && cmd uimode night no"));
        assertTrue(host.ran("shell cmd notification set_dnd none"));
        assertFalse(host.ran("settings put global zen_mode"), "Do Not Disturb is set by its command, never written");
        assertEquals(1, host.reads, "a device that reads as the recipe is read once");
        assertTrue(host.ran("enable-exclusive --category com.android.internal.systemui.navbar.threebutton"));
        assertFalse(host.ran("settings put secure ui_night_mode"), "the theme is set by uimode, never written");
        assertTrue(host.ran("restrict-background-blacklist 10123"));
        assertTrue(host.ran("grpc 8560 save reference"), "saved through the emulator's gRPC, never its console");
        assertTrue(host.ran("-grpc 8560"));
        assertFalse(host.ran("emu avd snapshot"));
        assertTrue(host.ran("emu kill"));
        assertTrue(host.ran("-no-snapshot-save"), "the cold boot saves no quick-boot snapshot of its own");
        assertTrue(host.stopped);
        Path avd = ReferenceBuild.avdFolder(home, RECIPE);
        String config = host.written.get(avd.resolve("config.ini"));
        assertTrue(config.contains("hw.lcd.density=420") && !config.contains("density=440"), config);
        assertTrue(config.contains("disk.dataPartition.size=6G"), "avdmanager's own keys stay");
        String json = host.written.get(avd.resolve(ReferenceBuild.FINGERPRINT_FILE));
        assertEquals(((ReferenceBuild.Built) result).fingerprint(), Fingerprint.fromJson(json).orElseThrow());
        assertTrue(host.order("create avd", "-no-snapshot-load", "settings put", "save reference"));
    }

    @Test
    void stopsOnUnacceptedLicence() {
        FakeHost host = new FakeHost(false, 14, readBack(false));
        host.installOutput = "License android-sdk-license:\nTerms and Conditions\nAccept? (y/N): Skipping following "
                + "packages as the license is not accepted:\n";

        ReferenceBuild.Result result = ReferenceBuild.build(RECIPE, CpuAbi.X86_64, PcSettings.defaults(), s -> {}, tools(), host);

        ReferenceBuild.Licence licence = assertInstanceOf(ReferenceBuild.Licence.class, result);
        assertTrue(licence.text().startsWith("License android-sdk-license"));
        assertFalse(host.ran("create avd"));
        assertTrue(host.commands.stream().noneMatch(c -> c.contains("--licenses")), "never accepts for the user");
    }

    @Test
    void refusesAnotherImageRevision() {
        FakeHost host = new FakeHost(true, 15, readBack(false));

        ReferenceBuild.Result result = ReferenceBuild.build(RECIPE, CpuAbi.X86_64, PcSettings.defaults(), s -> {}, tools(), host);

        assertTrue(assertInstanceOf(ReferenceBuild.Failed.class, result).reason().contains("revision 15"));
        assertFalse(host.ran("create avd"));
    }

    @Test
    void refusesSaveOnMismatch() {
        FakeHost host = new FakeHost(true, 14, readBack(true));

        ReferenceBuild.Result result = ReferenceBuild.build(RECIPE, CpuAbi.X86_64, PcSettings.defaults(), s -> {}, tools(), host);

        String reason = assertInstanceOf(ReferenceBuild.Failed.class, result).reason();
        assertTrue(reason.contains("secure/ui_night_mode is 2"), reason);
        assertFalse(host.ran("save reference"));
        assertTrue(host.written.keySet().stream().noneMatch(p -> p.endsWith(ReferenceBuild.FINGERPRINT_FILE)));
        assertTrue(host.ran("emu kill"), "the emulator is stopped however the build ends");
        assertEquals(3, host.reads, "written and read three times before it gives up");
    }

    @Test
    void aValueResetAfterItWasWrittenIsWrittenAgain() {
        // The build's first boot puts accelerometer_rotation back after the build wrote it (android-34, 2026-12-06).
        FakeHost host = new FakeHost(true, 14, readBack(true), readBack(false));
        List<BuildStep> steps = new ArrayList<>();

        ReferenceBuild.Result result = ReferenceBuild.build(RECIPE, CpuAbi.X86_64, PcSettings.defaults(), steps::add,
                tools(), host);

        assertInstanceOf(ReferenceBuild.Built.class, result);
        assertEquals(2, host.reads);
        assertEquals(2, steps.stream().filter(BuildStep.APPLY_SETTINGS::equals).count());
        assertEquals(1, host.commands.stream().filter(c -> c.contains("pm list packages -U")).count(),
                "Play is cut once");
    }

    @Test
    void anEmulatorThatDiesIsNotWaitedOn() {
        FakeHost host = new FakeHost(true, 14, readBack(false));
        host.emulatorRuns = false;

        ReferenceBuild.Result result = ReferenceBuild.build(RECIPE, CpuAbi.X86_64, PcSettings.defaults(), s -> {}, tools(), host);

        assertEquals("The emulator stopped while booting",
                assertInstanceOf(ReferenceBuild.Failed.class, result).reason());
        assertTrue(host.stopped);
    }

    @Test
    void aLicenceWithoutItsTermsSaysHowToReadThem() {
        String text = ReferenceBuild.licence("Warning: License for package Google Play is not accepted.\nThe following "
                + "packages can not be installed since their licenses or those of the packages they depend on were not "
                + "accepted:").orElseThrow();
        assertTrue(text.contains("sdkmanager --licenses"), text);
    }

    @Test
    void neverUpdatesPackages() {
        FakeHost host = new FakeHost(false, 14, readBack(false));

        ReferenceBuild.build(RECIPE, CpuAbi.X86_64, PcSettings.defaults(), s -> {}, tools(), host);

        assertTrue(host.ran("--install " + PACKAGE));
        for (String command : host.commands) {
            assertFalse(command.contains("--update") || command.contains("install-multiple")
                    || command.contains("pm install"), command);
        }
    }

    @Test
    void isBuiltNeedsTheSnapshotAndItsFingerprint() throws Exception {
        Path avd = ReferenceBuild.avdFolder(home, RECIPE);
        Files.createDirectories(avd.resolve("snapshots").resolve(ReferenceBuild.SNAPSHOT));
        assertFalse(ReferenceBuild.isBuilt(RECIPE, home));
        Files.writeString(avd.resolve(ReferenceBuild.FINGERPRINT_FILE), "{}");
        assertTrue(ReferenceBuild.isBuilt(RECIPE, home));
    }

    @Test
    void fingerprintParsesWhatTheScriptPrints() {
        Fingerprint read = Fingerprint.parse(RECIPE, readBack(false));

        assertTrue(read.mismatches(RECIPE).isEmpty(), read.mismatches(RECIPE).toString());
        assertEquals("113.0.5672.136", read.webView());
        assertEquals("23.33.16 (190400-559123785)", read.playServices());
        assertTrue(Fingerprint.readScript(RECIPE).contains("echo @@setting secure/ui_night_mode; "
                + "settings get secure ui_night_mode"));
    }

    private ReferenceBuild.Tools tools() {
        Path sdk = home.resolve("sdk");
        return new ReferenceBuild.Tools(sdk, sdk.resolve("sdkmanager"), sdk.resolve("avdmanager"),
                sdk.resolve("emulator"), sdk.resolve("adb"), home, 5560, 8560);
    }

    /** What the read-back script prints on a device holding the recipe; dark when {@code dark}. */
    static String readBack(boolean dark) {
        StringBuilder out = new StringBuilder();
        out.append("@@size\nPhysical size: 1080x1920\n@@density\nPhysical density: 420\n");
        out.append("@@locale\nen-US\n\n@@timezone\nUTC\n");
        out.append("@@webview\nCurrent WebView package (name, version): (com.google.android.webview, 113.0.5672.136)\n");
        out.append("@@play-services\n    versionName=23.33.16 (190400-559123785)\n");
        for (DeviceSetting setting : RECIPE.settings()) {
            String value = dark && setting.key().name().equals("ui_night_mode") ? "2" : setting.value();
            out.append("@@setting ").append(setting.key()).append('\n').append(value).append('\n');
        }
        return out.toString();
    }

    /** Answers each command as the SDK tools and a fresh device would; records every command and write. */
    private static final class FakeHost implements ReferenceBuild.Host {
        final List<String> commands = new ArrayList<>();
        final Map<Path, String> written = new LinkedHashMap<>();
        boolean installed;
        final int revision;
        /** What each read-back prints, in turn; the last answers every later one. */
        final List<String> readBacks;
        int reads;
        String installOutput = "done";
        boolean emulatorRuns = true;
        boolean stopped;

        FakeHost(boolean installed, int revision, String... readBacks) {
            this.installed = installed;
            this.revision = revision;
            this.readBacks = List.of(readBacks);
        }

        @Override
        public Spawn.Completed run(Duration timeout, List<String> command) {
            String line = String.join(" ", command);
            commands.add(line);
            String out = "";
            if (line.contains("--list_installed")) {
                out = installed ? "  Path | Version\n  " + PACKAGE + " | " + revision + " | Google Play | x\n" : "";
            } else if (line.contains("--install")) {
                out = installOutput;
                if (!installOutput.contains("Accept?")) installed = true;
            } else if (line.contains("getprop sys.boot_completed")) out = "1";
            else if (line.contains("pm list packages -U")) out = "package:com.android.vending uid:10123";
            else if (line.contains("netpolicy list")) out = "Restrict background denylisted UIDs: 10123";
            else if (line.contains("@@size")) out = readBacks.get(Math.min(reads++, readBacks.size() - 1));
            return new Spawn.Completed(0, out);
        }

        /** What each command that was given input got, by its line. */
        final Map<String, String> inputs = new LinkedHashMap<>();

        @Override
        public Spawn.Completed run(Duration timeout, List<String> command, String input) {
            inputs.put(String.join(" ", command), input);
            return run(timeout, command);
        }

        @Override
        public ReferenceBuild.Started start(List<String> command, Map<String, String> env) {
            assertTrue(env.containsKey("ANDROID_SDK_ROOT"), "the pinned emulator is told where the SDK is");
            commands.add(String.join(" ", command));
            return new ReferenceBuild.Started() {
                @Override
                public boolean alive() {
                    return emulatorRuns;
                }

                @Override
                public void stop() {
                    stopped = true;
                }
            };
        }

        @Override
        public void write(Path file, String text) {
            written.put(file, text);
        }

        @Override
        public Optional<String> read(Path file) {
            return file.endsWith("config.ini") ? Optional.of("hw.lcd.density=440\ndisk.dataPartition.size=6G\n")
                    : Optional.empty();
        }

        @Override
        public long nanoTime() {
            return System.nanoTime();
        }

        @Override
        public void pause(Duration duration) {}

        @Override
        public EmulatorGrpc.SnapshotState snapshot(int grpcPort, String id) {
            return EmulatorGrpc.SnapshotState.MISSING;
        }

        @Override
        public boolean save(int grpcPort, String id) {
            commands.add("grpc " + grpcPort + " save " + id);
            return true;
        }

        @Override
        public boolean delete(int grpcPort, String id) {
            throw new AssertionError("a build deletes no snapshot");
        }

        boolean ran(String part) {
            return commands.stream().anyMatch(c -> c.contains(part));
        }

        /** Whether the first command holding each part comes in this order. */
        boolean order(String... parts) {
            int last = -1;
            for (String part : parts) {
                int at = -1;
                for (int i = 0; i < commands.size(); i++) {
                    if (commands.get(i).contains(part)) {
                        at = i;
                        break;
                    }
                }
                if (at <= last) return false;
                last = at;
            }
            return true;
        }
    }
}
