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

    private static final ReferenceDevice RECIPE = laterPlay(ReferenceDevices.ANDROID_34_V1.recipe());

    /** v1 with a Play newer than its image's, so the build has an update to wait for. */
    static ReferenceDevice laterPlay(ReferenceDevice r) {
        return new ReferenceDevice(r.id(), r.version(), r.images(), r.emulator(), r.screen(), r.ramMb(), r.cores(),
                r.gpu(), r.locale(), r.timezone(), r.settings(), new ReferenceDevice.GooglePlay("26.46.33", "54.7.11-34"),
                r.dataDiskGb());
    }
    private static final String PACKAGE = "system-images;android-34;google_apis_playstore;x86_64";

    @TempDir
    Path home;

    /** An emulator's temp folder starts empty: what a killed copy left there is gone before the next one starts. */
    @Test
    void theEmulatorsTempFolderStartsEmpty() throws Exception {
        Path tmp = home.resolve("emulator-tmp/5554");
        Files.createDirectories(tmp.resolve("sub"));
        Files.writeString(tmp.resolve("emulator-abc.qcow2"), "overlay");
        Files.writeString(tmp.resolve("sub/x"), "x");
        assertEquals(Optional.of(tmp), ReferenceBuild.Tools.freshTmp(tmp));
        try (var left = Files.list(tmp)) {
            assertEquals(0, left.count());
        }
        assertEquals(Optional.of(home.resolve("new")), ReferenceBuild.Tools.freshTmp(home.resolve("new")));
        assertTrue(Files.isDirectory(home.resolve("new")));
    }

    @Test
    void readsTheRevisionFromEitherSdkmanagersTable() {
        assertEquals(OptionalInt.of(14), ReferenceBuild.revisionIn(
                "  Path | Version | Description\n  " + PACKAGE + " | 14 | Google Play\n", PACKAGE));
        assertEquals(OptionalInt.of(14), ReferenceBuild.revisionIn("Installed packages:\n"
                + "  system-images/android-33/google_apis_playstore/x86_64                 9.0.0      Google Play\n"
                + "  system-images/android-34/google_apis_playstore/x86_64                 14.0.0     Google Play Intel "
                + "x86_64 Atom System Image\n", PACKAGE));
    }

    /** A quiet read is the one-minute load and the count of apps that stopped answering; anything else is no read. */
    @Test
    void aQuietReadIsTheLoadAndTheAnrCount() {
        assertEquals(Optional.of(new ReferenceBuild.Quiet(1.25, 3)),
                ReferenceBuild.Quiet.parse("1.25 2.04 3.19 2/1234 5678\n3\n"));
        assertEquals(Optional.empty(), ReferenceBuild.Quiet.parse("1.25 2.04 3.19 2/1234 5678\n"));
        assertEquals(Optional.empty(), ReferenceBuild.Quiet.parse("cat: /proc/loadavg: denied\nx\n"));
    }

    /** A calm device with no ANR is seen as calm though grep -c exits 1 on a count of 0: the save waits a minute. */
    @Test
    void aCalmDeviceIsSavedAfterAMinuteNotTen() {
        FakeHost host = new FakeHost(true, 14, readBack(false));

        ReferenceBuild.Result result = ReferenceBuild.build(RECIPE, CpuAbi.X86_64, PcSettings.defaults(), step -> {},
                tools(), host);

        assertInstanceOf(ReferenceBuild.Built.class, result);
        long polls = host.commands.stream().filter(c -> c.contains("/proc/loadavg")).count();
        assertTrue(polls <= 8, "polled " + polls + " times");
    }

    @Test
    void buildsInOrderAndSavesTheSnapshot() {
        FakeHost host = new FakeHost(true, 14, readBack(false));
        List<BuildStep> steps = new ArrayList<>();

        ReferenceBuild.Result result = ReferenceBuild.build(RECIPE, CpuAbi.X86_64, PcSettings.defaults(), steps::add, tools(),
                host);

        assertInstanceOf(ReferenceBuild.Built.class, result);
        assertEquals(List.of(BuildStep.INSTALL_IMAGE, BuildStep.CREATE_AVD,
                BuildStep.COLD_BOOT, BuildStep.APPLY_SETTINGS, BuildStep.FIRST_RUN, BuildStep.UPDATE_PLAY,
                BuildStep.READ_BACK, BuildStep.QUIET_DOWN,
                BuildStep.SAVE_SNAPSHOT, BuildStep.WRITE_FINGERPRINT), steps);
        assertTrue(host.ran("avdmanager create avd -n BotMaker_android-34_v1 -k " + PACKAGE));
        assertTrue(host.ran("cmd package bg-dexopt-job"), "every app compiled before the snapshot");
        assertTrue(host.ran("pm disable-user --user 0 com.google.android.gm"), "Google's idle apps off in the snapshot");
        assertEquals(List.of("no\n"), host.inputs.entrySet().stream()
                .filter(e -> e.getKey().contains("avdmanager create avd")).map(Map.Entry::getValue).toList(),
                "avdmanager's custom hardware profile question is answered no");
        assertTrue(host.ran("emulator -avd BotMaker_android-34_v1 -port 5560 -grpc 8560 -grpc-use-token"
                + " -gpu swangle_indirect -no-snapshot-load"));
        assertTrue(host.ran("shell settings put global window_animation_scale 0"));
        assertTrue(host.ran("shell cmd uimode night yes && cmd uimode night no"));
        assertTrue(host.ran("shell cmd notification set_dnd none"));
        assertFalse(host.ran("settings put global zen_mode"), "Do Not Disturb is set by its command, never written");
        assertEquals(1, host.reads, "a device that reads as the recipe is read once");
        assertTrue(host.ran("enable-exclusive --category com.android.internal.systemui.navbar.threebutton"));
        assertFalse(host.ran("settings put secure ui_night_mode"), "the theme is set by uimode, never written");
        assertTrue(host.ran("pm disable-user --user 0 com.android.vending"));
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
        assertEquals(1, host.commands.stream().filter(c -> c.contains("pm disable-user") && c.contains("com.android.vending")).count(),
                "Play is updated and disabled once");
    }

    @Test
    void playIsWaitedOnUntilItIsTheRecipesThenDisabled() {
        FakeHost host = new FakeHost(true, 14, readBack(false));
        host.services = List.of("23.18.18 (190800-535401451)", "23.18.18 (190800-535401451)", "26.46.33 (190800-1)");
        host.store = List.of("35.6.11-21 [0] [PR] 528895992", "54.7.11-34 [0] [PR] 1032188197");
        List<BuildStep> steps = new ArrayList<>();

        ReferenceBuild.Result result = ReferenceBuild.build(RECIPE, CpuAbi.X86_64, PcSettings.defaults(), steps::add,
                tools(), host);

        assertInstanceOf(ReferenceBuild.Built.class, result);
        assertTrue(steps.indexOf(BuildStep.UPDATE_PLAY) < steps.indexOf(BuildStep.READ_BACK), steps::toString);
        assertTrue(host.order("monkey -p com.android.vending", "pm disable-user --user 0 com.android.vending",
                "@@size", "save reference"));
        assertFalse(host.ran("netpolicy"), "the background-data cut that never held is gone");
    }

    @Test
    void aPlayAlreadyTheRecipesIsDisabledWithoutBeingOpened() {
        FakeHost host = new FakeHost(true, 14, readBack(false));
        host.services = List.of("26.46.33 (190800-1)");
        host.store = List.of("54.7.11-34 [0] [PR] 1032188197");

        ReferenceBuild.Result result = ReferenceBuild.build(RECIPE, CpuAbi.X86_64, PcSettings.defaults(), s -> { },
                tools(), host);

        assertInstanceOf(ReferenceBuild.Built.class, result);
        assertFalse(host.ran("monkey -p com.android.vending"), "nothing starts an update before Play is disabled");
        assertTrue(host.ran("pm disable-user --user 0 com.android.vending"));
    }

    @Test
    void aNewerPlayThanTheRecipesRefusesTheBuild() {
        FakeHost host = new FakeHost(true, 14, readBack(false));
        host.services = List.of("26.47.10 (190800-2)");

        ReferenceBuild.Result result = ReferenceBuild.build(RECIPE, CpuAbi.X86_64, PcSettings.defaults(), s -> {},
                tools(), host);

        String reason = assertInstanceOf(ReferenceBuild.Failed.class, result).reason();
        assertTrue(reason.contains("26.47.10") && reason.contains("26.46.33")
                && reason.contains("a new version of it is needed"), reason);
        assertFalse(host.ran("save reference"));
        assertFalse(host.ran("pm disable-user"));
    }

    @Test
    void playThatUpdatesNothingForTheStillWhileFailsTheBuild() {
        FakeHost host = new FakeHost(true, 14, readBack(false));
        host.services = List.of("23.18.18 (190800-535401451)");
        host.store = List.of("35.6.11-21 [0] [PR] 528895992");

        ReferenceBuild.Result result = ReferenceBuild.build(RECIPE, CpuAbi.X86_64, PcSettings.defaults(), s -> {},
                tools(), host);

        String reason = assertInstanceOf(ReferenceBuild.Failed.class, result).reason();
        assertTrue(reason.startsWith("Google Play updated nothing for 25 minutes"), reason);
        assertTrue(host.clock >= ReferenceBuild.PLAY_STILL.toNanos(), "it waited the whole while, on the fake clock");
        assertFalse(host.ran("save reference"));
    }

    @Test
    void anUnreadVersionNeitherMovesNorKeepsTheWaitAlive() {
        FakeHost host = new FakeHost(true, 14, readBack(false));
        List<String> blips = new ArrayList<>();
        for (int i = 0; i < 400; i++) blips.add(i % 2 == 0 ? "" : "23.18.18 (190800-535401451)");
        host.services = blips;
        host.store = List.of("35.6.11-21 [0] [PR] 528895992");

        ReferenceBuild.Result result = ReferenceBuild.build(RECIPE, CpuAbi.X86_64, PcSettings.defaults(), s -> {},
                tools(), host);

        String reason = assertInstanceOf(ReferenceBuild.Failed.class, result).reason();
        assertTrue(reason.startsWith("Google Play updated nothing for 25 minutes"), reason);
    }

    @Test
    void aDownloadUnderWayKeepsTheWaitAliveUntilTheLongestWhile() {
        FakeHost host = new FakeHost(true, 14, readBack(false));
        host.services = List.of("23.18.18 (190800-535401451)");
        host.store = List.of("35.6.11-21 [0] [PR] 528895992");
        host.downloading = true;

        ReferenceBuild.Result result = ReferenceBuild.build(RECIPE, CpuAbi.X86_64, PcSettings.defaults(), s -> {},
                tools(), host);

        String reason = assertInstanceOf(ReferenceBuild.Failed.class, result).reason();
        assertTrue(reason.startsWith("Google Play took over 60 minutes"), reason);
        assertTrue(host.commands.stream().filter(c -> c.contains("monkey -p com.android.vending")).count() > 1,
                "Play is opened again while it waits");
    }

    @Test
    void aPlayThatStaysOnFailsTheBuild() {
        FakeHost host = new FakeHost(true, 14, readBack(false));
        host.disableSticks = false;

        ReferenceBuild.Result result = ReferenceBuild.build(RECIPE, CpuAbi.X86_64, PcSettings.defaults(), s -> {},
                tools(), host);

        assertTrue(assertInstanceOf(ReferenceBuild.Failed.class, result).reason()
                .startsWith("Google Play could not be disabled"));
        assertFalse(host.ran("save reference"));
    }

    @Test
    void playVersionsCompareByTheirNumbers() {
        assertEquals("26.46.33", ReferenceDevice.GooglePlay.versionOf("26.46.33 (190800-1025939565)"));
        assertEquals("54.7.11-34", ReferenceDevice.GooglePlay.versionOf(" 54.7.11-34 [0] [PR] 1032188197"));
        assertTrue(ReferenceDevice.GooglePlay.newer("26.47.1", "26.46.33"));
        assertTrue(ReferenceDevice.GooglePlay.newer("26.100.0", "26.46.33"), "numbers, not text");
        assertTrue(ReferenceDevice.GooglePlay.newer("54.7.11-35", "54.7.11-34"));
        assertFalse(ReferenceDevice.GooglePlay.newer("26.46.33", "26.46.33"));
        assertFalse(ReferenceDevice.GooglePlay.newer("23.18.18", "26.46.33"));
        assertFalse(ReferenceDevice.GooglePlay.newer("", "26.46.33"), "an unread version is not newer");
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
        assertEquals("26.46.33 (190800-1025939565)", read.playServices());
        assertEquals("54.7.11-34 [0] [PR] 1032188197", read.playStore());
        assertFalse(read.playEnabled());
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
        out.append("@@play-services\n    versionName=26.46.33 (190800-1025939565)\n"
                + "    versionName=23.18.18 (190800-535401451)\n");
        out.append("@@play-store\n    versionName=54.7.11-34 [0] [PR] 1032188197\n"
                + "    versionName=35.6.11-21 [0] [PR] 528895992\n");
        out.append("@@play-disabled\npackage:com.android.vending\n");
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
        /** The versions Play services and the Play Store read, in turn; the last answers every later read. */
        List<String> services = List.of("26.46.33 (190800-1025939565)");
        List<String> store = List.of("54.7.11-34 [0] [PR] 1032188197");
        int serviceReads;
        int storeReads;
        boolean playDisabled;
        boolean disableSticks = true;
        boolean downloading;
        int sessionReads;
        /** The fake clock, moved only by {@link #pause}. */
        long clock;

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
            else if (line.contains("@@size")) out = readBacks.get(Math.min(reads++, readBacks.size() - 1));
            else if (line.contains("dumpsys package com.google.android.gms")) {
                out = "  versionName=" + services.get(Math.min(serviceReads++, services.size() - 1)) + "\n";
            } else if (line.contains("dumpsys package com.android.vending")) {
                out = "  versionName=" + store.get(Math.min(storeReads++, store.size() - 1)) + "\n";
            } else if (line.contains("Active install sessions")) {
                // Each read a little further on while a download is under way.
                out = downloading ? "Session 1:\n  appPackageName=com.google.android.gms\n  mProgress=0."
                        + (sessionReads++) + "\n" : "";
            } else if (line.contains("pm disable-user --user 0 com.android.vending")) playDisabled = disableSticks;
            else if (line.contains("pm list packages -d com.android.vending") && playDisabled) {
                out = "package:com.android.vending";
            } else if (line.contains("/proc/loadavg")) {
                // A calm device: grep -c counts no ANR, prints 0 and exits 1, as the real one does.
                return new Spawn.Completed(1, "0.10 0.20 0.30 1/100 200\n0\n");
            }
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
            return clock;
        }

        @Override
        public void pause(Duration duration) {
            clock += duration.toNanos();
        }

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
