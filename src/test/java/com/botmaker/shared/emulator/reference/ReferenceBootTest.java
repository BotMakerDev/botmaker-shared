// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Spawn;
import com.botmaker.shared.emulator.CpuAbi;
import com.botmaker.shared.emulator.EmulatorGrpc.SnapshotState;
import com.botmaker.shared.emulator.EmulatorInstance;
import com.botmaker.shared.emulator.EmulatorState;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Tools;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReferenceBootTest {

    private static final ReferenceDevice RECIPE = ReferenceBuildTest.laterPlay(ReferenceDevices.ANDROID_34_V1.recipe());
    private static final Path SDK = Path.of("/sdk");
    /** The pinned build in BotMaker's cache, never the SDK's {@code emulator/emulator}. */
    private static final Path EMULATOR = Path.of("/cache/emulator/16740729/emulator/emulator");
    private static final Path ADB = Path.of("/sdk/platform-tools/adb");
    private static final KeptDevice KEPT = new KeptDevice(RECIPE.avdName() + "_kept1", 1, RECIPE.id(),
            RECIPE.version(), RECIPE.gpu(), Instant.EPOCH, RECIPE.version());

    @TempDir
    Path home;
    private final List<String> said = new ArrayList<>();

    @BeforeEach
    void built() throws Exception {
        Path avd = ReferenceBuild.avdFolder(home, RECIPE);
        Files.createDirectories(avd.resolve("snapshots").resolve(ReferenceBuild.SNAPSHOT));
        Files.writeString(avd.resolve(ReferenceBuild.FINGERPRINT_FILE), clean().toJson());
        Files.write(avd.resolve("config.ini"), AvdIni.lines(RECIPE, CpuAbi.X86_64, PcSettings.defaults()));
    }

    /** Sound on drops -no-audio; off, the default, keeps it. */
    @Test
    void soundOnDropsNoAudio() {
        PcSettings sound = new PcSettings(0, 0, PcSettings.WindowScale.P75, true);

        assertFalse(ReferenceBoot.command(EMULATOR, RECIPE, ReferenceBuild.SNAPSHOT, 5556, sound)
                .contains("-no-audio"));
        assertTrue(ReferenceBoot.command(EMULATOR, RECIPE, ReferenceBuild.SNAPSHOT, 5556, PcSettings.defaults())
                .contains("-no-audio"));
    }

    /** The window's scale is written into the AVD's emulator-user.ini before the copy starts, keeping its other keys. */
    @Test
    void theScaleIsWrittenBeforeTheBoot() throws Exception {
        Path user = ReferenceBuild.avdFolder(home, RECIPE).resolve(ReferenceBoot.USER_INI);
        Files.writeString(user, "window.x = 100\nwindow.scale = -1.000000\n");
        FakeHost host = new FakeHost();
        PcSettings half = new PcSettings(0, 0, PcSettings.WindowScale.P50, false);

        assertTrue(ReferenceBoot.boot(RECIPE, ReferenceBuild.SNAPSHOT, half, said::add, SDK, EMULATOR, ADB, home, host,
                new FakeFleet(host)).isPresent(), said.toString());

        String written = host.written.get(user);
        assertTrue(written.contains("window.scale=0.500000") && written.contains("window.x=100"), written);
        assertEquals(1, host.written.size(), "a boot writes nothing else");
    }

    /** Memory or cores changed on this PC: rebuilt with the new ones before the copy boots. */
    @Test
    void changedMemoryRebuilds() {
        FakeHost host = new FakeHost();
        FakeFleet fleet = new FakeFleet(host);
        PcSettings more = new PcSettings(8192, 0, PcSettings.WindowScale.P75, false);

        assertTrue(ReferenceBoot.boot(RECIPE, ReferenceBuild.SNAPSHOT, more, said::add, SDK, EMULATOR, ADB, home, host,
                fleet).isPresent(), said.toString());

        assertEquals(1, fleet.rebuilds);
        assertEquals(more, fleet.rebuiltWith);
        assertTrue(said.stream().anyMatch(s -> s.contains("memory is 4096 MB, this PC's setting 8192 MB")),
                said.toString());
    }

    /** A config.ini matching this PC's settings rebuilds nothing; a hand-edited one does. */
    @Test
    void handEditedConfigRebuilds() throws Exception {
        FakeHost host = new FakeHost();
        FakeFleet fleet = new FakeFleet(host);
        assertTrue(boot(host, fleet).isPresent(), said.toString());
        assertEquals(0, fleet.rebuilds);

        Path config = ReferenceBuild.avdFolder(home, RECIPE).resolve("config.ini");
        Files.writeString(config, Files.readString(config).replace("hw.cpu.ncore=4", "hw.cpu.ncore=8"));
        assertTrue(boot(host, fleet).isPresent(), said.toString());
        assertEquals(1, fleet.rebuilds);
    }

    /** Settings that could not be read are never taken for the defaults: a device built with others is not rebuilt. */
    @Test
    void unreadSettingsRebuildNothing() throws Exception {
        Path config = ReferenceBuild.avdFolder(home, RECIPE).resolve("config.ini");
        Files.write(config, AvdIni.lines(RECIPE, CpuAbi.X86_64,
                new PcSettings(8192, 6, PcSettings.WindowScale.P75, false)));
        FakeHost host = new FakeHost();
        FakeFleet fleet = new FakeFleet(host);

        assertTrue(ReferenceBoot.boot(RECIPE, ReferenceBuild.SNAPSHOT, Optional.empty(), said::add, SDK, EMULATOR, ADB,
                home, host, fleet).isPresent(), said.toString());

        assertEquals(0, fleet.rebuilds);
    }

    /** Kept settings a smaller PC or a hand edit pushed out of bounds are brought back within them. */
    @Test
    void keptSettingsAreFittedToThePc() {
        PcSettings.Limits pc = new PcSettings.Limits(8192, 4);

        assertEquals(new PcSettings(6144, 4, PcSettings.WindowScale.P75, false),
                new PcSettings(999_999, 64, PcSettings.WindowScale.P75, false).fittedTo(pc));
        assertEquals(PcSettings.defaults(), PcSettings.defaults().fittedTo(pc));
    }

    /** While other copies run, a changed setting waits: this copy boots on the old ones. */
    @Test
    void changedMemoryWaitsWhileOthersRun() {
        FakeHost host = new FakeHost();
        FakeFleet fleet = new FakeFleet(host);
        fleet.others.add(5560);
        PcSettings more = new PcSettings(8192, 0, PcSettings.WindowScale.P75, false);

        assertTrue(ReferenceBoot.boot(RECIPE, ReferenceBuild.SNAPSHOT, more, said::add, SDK, EMULATOR, ADB, home, host,
                fleet).isPresent(), said.toString());

        assertEquals(0, fleet.rebuilds);
        assertTrue(said.stream().anyMatch(s -> s.contains("starts on its old settings")), said.toString());
    }

    @Test
    void twoBootsTakeTwoPorts() {
        FakeHost host = new FakeHost();
        FakeFleet fleet = new FakeFleet(host);

        EmulatorInstance first = boot(host, fleet).orElseThrow();
        EmulatorInstance second = boot(host, fleet).orElseThrow();

        assertEquals("emulator-5554", first.endpoint());
        assertEquals("emulator-5556", second.endpoint());
        assertEquals(EmulatorState.RUNNING, second.state());
        assertEquals("Reference device: android-34 v1", second.caption());
        assertEquals(2, host.started.size());
        assertTrue(host.started.get(1).containsAll(List.of("-port", "5556", "-grpc", "8556")), host.started.toString());
        assertTrue(host.started.stream().allMatch(c -> c.contains("-read-only") && c.contains("-no-snapshot-save")));
        assertTrue(fleet.reserved.isEmpty(), "each port is released once its emulator is listed");
        assertEquals(0, fleet.rebuilds);
        assertFalse(host.ran("emu kill"), "a copy that is the reference keeps running");
    }

    @Test
    void failedFingerprintRebuilds() {
        FakeHost host = new FakeHost();
        host.readBacks.add(ReferenceBuildTest.readBack(true));
        FakeFleet fleet = new FakeFleet(host);

        Optional<EmulatorInstance> booted = boot(host, fleet);

        assertTrue(booted.isPresent(), said.toString());
        assertEquals(1, fleet.rebuilds);
        assertTrue(host.ran("-s emulator-5554 emu kill"), "the drifted copy is stopped before the rebuild");
        assertTrue(said.stream().anyMatch(s -> s.contains("secure/ui_night_mode is 2")), said.toString());
        assertEquals(2, host.started.size());
    }

    @Test
    void anIncompatibleSnapshotRebuilds() {
        FakeHost host = new FakeHost();
        host.states.add(SnapshotState.INCOMPATIBLE);
        FakeFleet fleet = new FakeFleet(host);

        assertTrue(boot(host, fleet).isPresent(), said.toString());
        assertEquals(1, fleet.rebuilds);
        assertTrue(said.stream().anyMatch(s -> s.contains("made by another emulator")), said.toString());
    }

    @Test
    void driftAfterTheRebuildFailsTheRun() {
        FakeHost host = new FakeHost();
        host.readBacks.add(ReferenceBuildTest.readBack(true));
        host.readBacks.add(ReferenceBuildTest.readBack(true));
        FakeFleet fleet = new FakeFleet(host);

        assertTrue(boot(host, fleet).isEmpty());
        assertEquals(1, fleet.rebuilds, "rebuilt once, never twice");
        assertTrue(said.getLast().contains("still not itself after a rebuild"), said.getLast());
        assertEquals(2, host.commands.stream().filter(c -> c.endsWith("emu kill")).count());
    }

    @Test
    void noRebuildWhileOtherRunsUseIt() {
        FakeHost host = new FakeHost();
        host.readBacks.add(ReferenceBuildTest.readBack(true));
        FakeFleet fleet = new FakeFleet(host);
        fleet.others.add(5560);

        assertTrue(boot(host, fleet).isEmpty());
        assertEquals(0, fleet.rebuilds);
        assertTrue(said.stream().anyMatch(s -> s.contains("other runs use it")), said.toString());
    }

    @Test
    void aMissingReferenceIsBuiltFirst() throws Exception {
        Files.delete(ReferenceBuild.avdFolder(home, RECIPE).resolve(ReferenceBuild.FINGERPRINT_FILE));
        FakeHost host = new FakeHost();
        FakeFleet fleet = new FakeFleet(host);
        fleet.writes = () -> Files.writeString(ReferenceBuild.avdFolder(home, RECIPE)
                .resolve(ReferenceBuild.FINGERPRINT_FILE), clean().toJson());

        assertTrue(boot(host, fleet).isPresent(), said.toString());
        assertEquals(1, fleet.rebuilds);
    }

    @Test
    void anUnansweringGrpcFailsWithoutRebuild() {
        FakeHost host = new FakeHost();
        host.states.add(SnapshotState.UNREACHABLE);
        FakeFleet fleet = new FakeFleet(host);

        assertTrue(boot(host, fleet).isEmpty());
        assertEquals(0, fleet.rebuilds);
        assertTrue(said.getLast().contains("gRPC did not answer on port 8554"), said.getLast());
    }

    @Test
    void aDyingEmulatorFailsWithoutRebuild() {
        FakeHost host = new FakeHost();
        host.alive = false;
        FakeFleet fleet = new FakeFleet(host);

        assertTrue(boot(host, fleet).isEmpty());
        assertEquals(0, fleet.rebuilds, "no KVM or a taken port is no reason to wipe the reference");
        assertTrue(said.getLast().contains("stopped while starting"), said.getLast());
        assertTrue(host.ran("emu kill"));
    }

    @Test
    void bootCommandIsReadOnly() {
        List<String> command = ReferenceBoot.command(EMULATOR, RECIPE, ReferenceBuild.SNAPSHOT, 5556,
                PcSettings.defaults());

        assertEquals(List.of(EMULATOR.toString(), "-avd", "BotMaker_android-34_v1", "-port", "5556", "-grpc", "8556",
                "-grpc-use-token", "-gpu", "swangle_indirect", "-snapshot", "reference", "-read-only", "-no-snapshot-save",
                "-no-boot-anim", "-no-audio"), command);
        assertFalse(command.contains("-no-snapshot-load") || command.contains("-wipe-data"));
    }

    /** FAST boots its own AVD on the graphics card: the boot's -gpu is the renderer's, never the software one. */
    @Test
    void fastBootsTheHostGpu() {
        ReferenceDevice fast = RECIPE.drawnBy(ReferenceDevice.Gpu.HOST);

        List<String> command = ReferenceBoot.command(EMULATOR, fast, ReferenceBuild.SNAPSHOT, 5556,
                PcSettings.defaults());

        assertEquals("BotMaker_android-34_v1_fast", command.get(command.indexOf("-avd") + 1));
        assertEquals("host", command.get(command.indexOf("-gpu") + 1));
        List<String> writable = Layers.writableCommand(EMULATOR, fast, ReferenceBuild.SNAPSHOT, 5556);
        assertEquals("host", writable.get(writable.indexOf("-gpu") + 1));
    }

    /** {@code -grpc} alone lets the whole network see and press the device: it never goes without its token. */
    @Test
    void noEmulatorOpensItsGrpcWithoutAToken() {
        PcSettings pc = PcSettings.defaults();

        for (List<String> command : List.of(ReferenceBoot.command(EMULATOR, RECIPE, ReferenceBuild.SNAPSHOT, 5556, pc),
                ReferenceBoot.keptCommand(EMULATOR, RECIPE, KEPT, 5556, pc),
                Layers.writableCommand(EMULATOR, RECIPE, ReferenceBuild.SNAPSHOT, 5556))) {
            int grpc = command.indexOf("-grpc");
            assertEquals(List.of("-grpc", "8556", "-grpc-use-token"), command.subList(grpc, grpc + 3));
        }
    }

    /** A copy starts on the recipe's pinned build in the cache, told where the SDK and the AVDs are. */
    @Test
    void bootStartsThePinnedBinary() {
        FakeHost host = new FakeHost();

        assertTrue(boot(host, new FakeFleet(host)).isPresent(), said.toString());

        assertEquals(EMULATOR.toString(), host.started.getFirst().getFirst());
        Map<String, String> env = host.envs.getFirst();
        assertEquals(Map.of("ANDROID_HOME", SDK.toString(), "ANDROID_SDK_ROOT", SDK.toString(),
                "ANDROID_AVD_HOME", home.toString()), Map.of("ANDROID_HOME", env.get("ANDROID_HOME"),
                "ANDROID_SDK_ROOT", env.get("ANDROID_SDK_ROOT"), "ANDROID_AVD_HOME", env.get("ANDROID_AVD_HOME")));
        assertTrue(env.get("ANDROID_TMP").endsWith("emulator-tmp/5554"), env.toString());
    }

    /**
     * A copy started from its row gets the temp folder of the port its command names, only while that port is free:
     * the start empties the folder, and a shared or taken one would be another copy's (2026-12-07 review).
     */
    @Test
    void aRowStartTakesItsOwnPortsTempFolder() {
        Tools tools = new Tools(SDK, null, null, EMULATOR, SDK, home, 0, 0);
        List<String> command = List.of(EMULATOR.toString(), "-avd", "BotMaker_android-34_v1", "-port", "5556");

        assertTrue(ReferenceBoot.startEnv(tools, command, port -> true).get("ANDROID_TMP")
                .endsWith("emulator-tmp/5556"));
        assertFalse(ReferenceBoot.startEnv(tools, command, port -> false).containsKey("ANDROID_TMP"));
        assertFalse(ReferenceBoot.startEnv(tools, List.of(EMULATOR.toString()), port -> true)
                .containsKey("ANDROID_TMP"));
    }

    /** A run dealt a game boots its layer, read-only like the reference; a layer this PC lacks is refused, not booted. */
    @Test
    void aGameLayerBootsReadOnly() throws Exception {
        String layer = Layers.gameSnapshot("com.example.game", 42);
        FakeHost host = new FakeHost();
        FakeFleet fleet = new FakeFleet(host);

        assertTrue(ReferenceBoot.boot(RECIPE, layer, PcSettings.defaults(), said::add, SDK, EMULATOR, ADB, home, host, fleet).isEmpty());
        assertTrue(said.getLast().contains("has no layer " + layer), said.getLast());
        assertTrue(host.started.isEmpty());

        Files.createDirectories(ReferenceBoot.snapshotFolder(home, RECIPE, layer));
        assertTrue(ReferenceBoot.boot(RECIPE, layer, PcSettings.defaults(), said::add, SDK, EMULATOR, ADB, home, host, fleet).isPresent(),
                said.toString());
        List<String> command = host.started.getLast();
        assertEquals(layer, command.get(command.indexOf("-snapshot") + 1));
        assertTrue(command.contains("-read-only"));
    }

    /** A game layer that no longer loads is installed again: rebuilding the reference would not bring it back. */
    @Test
    void aLayerThatDoesNotLoadIsNotRebuilt() throws Exception {
        String layer = Layers.gameSnapshot("com.example.game", 42);
        Files.createDirectories(ReferenceBoot.snapshotFolder(home, RECIPE, layer));
        FakeHost host = new FakeHost();
        host.states.add(SnapshotState.INCOMPATIBLE);
        FakeFleet fleet = new FakeFleet(host);

        assertTrue(ReferenceBoot.boot(RECIPE, layer, PcSettings.defaults(), said::add, SDK, EMULATOR, ADB, home, host, fleet).isEmpty());
        assertEquals(0, fleet.rebuilds);
        assertTrue(said.getLast().contains("install the game on it again"), said.getLast());
    }

    /** A kept device boots cold and writable on its own AVD: no snapshot, nothing read-only, the recipe's renderer. */
    @Test
    void aKeptDeviceBootsColdAndWritable() {
        List<String> command = ReferenceBoot.keptCommand(EMULATOR, RECIPE, KEPT, 5560, PcSettings.defaults());

        assertEquals(KEPT.avd(), command.get(command.indexOf("-avd") + 1));
        assertEquals(RECIPE.gpu().id(), command.get(command.indexOf("-gpu") + 1));
        assertTrue(command.containsAll(List.of("-no-snapshot", "-no-boot-anim", "-no-audio", "-grpc", "8560")),
                command.toString());
        assertFalse(command.contains("-read-only"), command.toString());
        assertFalse(command.contains("-snapshot"), command.toString());
        assertFalse(command.contains("-no-snapshot-save"), command.toString());
    }

    /** Before its boot a kept device takes this PC's memory, cores and scale, in its own folder, never the reference's. */
    @Test
    void aKeptDeviceTakesThisPcsMemory() throws Exception {
        Path folder = KEPT.folder(home);
        Files.createDirectories(folder);
        Files.writeString(folder.resolve("config.ini"), "AvdId=" + KEPT.avd() + "\nhw.ramSize=2048\nhw.cpu.ncore=2\n");
        FakeHost host = new FakeHost();
        PcSettings pc = new PcSettings(8192, 6, PcSettings.WindowScale.P50, false);

        ReferenceBoot.prepareKept(home, RECIPE, KEPT, pc, host);

        String config = host.written.get(folder.resolve("config.ini"));
        assertTrue(config.contains("hw.ramSize=8192") && config.contains("hw.cpu.ncore=6")
                && config.contains("AvdId=" + KEPT.avd()), config);
        assertTrue(host.written.get(folder.resolve(ReferenceBoot.USER_INI)).contains("window.scale=0.500000"));
        assertEquals(2, host.written.size(), "nothing of the reference's is written");
    }

    /** A run's end powers a kept device off; it is killed only when it still runs after the grace. */
    @Test
    void aKeptDeviceIsPoweredOffAndKilledOnlyIfItHangs() {
        FakeHost host = new FakeHost();
        FakeFleet fleet = new FakeFleet(host);

        assertTrue(ReferenceBoot.shutDown(KEPT.avd(), 5560, ADB, host, fleet));
        assertTrue(host.ran("-s emulator-5560 shell reboot -p"), host.commands.toString());
        assertFalse(host.ran("emu kill"), host.commands.toString());

        FakeHost hung = new FakeHost();
        hung.fastClock = true;
        FakeFleet stuck = new FakeFleet(hung);
        stuck.others.add(5560);
        assertFalse(ReferenceBoot.shutDown(KEPT.avd(), 5560, ADB, hung, stuck));
        assertTrue(hung.ran("-s emulator-5560 emu kill"), hung.commands.toString());
        assertTrue(hung.paused.compareTo(ReferenceBoot.SHUT_DOWN) >= 0, hung.paused.toString());
        assertTrue(hung.commands.getFirst().contains("reboot -p"), "the power-off comes before any kill");
    }

    private Optional<EmulatorInstance> boot(FakeHost host, FakeFleet fleet) {
        return ReferenceBoot.boot(RECIPE, ReferenceBuild.SNAPSHOT, PcSettings.defaults(), said::add, SDK, EMULATOR,
                ADB, home, host, fleet);
    }

    private static Fingerprint clean() {
        return Fingerprint.parse(RECIPE, ReferenceBuildTest.readBack(false));
    }

    /** The PC's other emulators: running copies, ports handed out, the rebuild. */
    private static final class FakeFleet implements ReferenceBoot.Fleet {
        final FakeHost host;
        final Set<Integer> reserved = new HashSet<>();
        final Set<Integer> others = new HashSet<>();
        int rebuilds;
        PcSettings rebuiltWith;
        Write writes = () -> {};

        FakeFleet(FakeHost host) {
            this.host = host;
        }

        @Override
        public OptionalInt reservePort() {
            for (int port = 5554; port <= 5584; port += 2) {
                if (!reserved.contains(port) && !host.listed.contains(port) && !others.contains(port)) {
                    reserved.add(port);
                    return OptionalInt.of(port);
                }
            }
            return OptionalInt.empty();
        }

        @Override
        public void release(int port) {
            reserved.remove(port);
        }

        @Override
        public Set<Integer> running(String avd) {
            return others;
        }

        @Override
        public ReferenceBuild.Result rebuild(ReferenceDevice recipe, PcSettings pc, Consumer<String> progress) {
            rebuilds++;
            rebuiltWith = pc;
            try {
                writes.run();
                // As the real build does: config.ini written with this PC's memory and cores.
                Files.write(ReferenceBuild.avdFolder(host.home(), recipe).resolve("config.ini"),
                        AvdIni.lines(recipe, CpuAbi.X86_64, pc));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            return new ReferenceBuild.Built(clean());
        }

        interface Write {
            void run() throws Exception;
        }
    }

    /** One emulator per start: boots at once, lists its snapshot as each test says, reads back as each test says. */
    private final class FakeHost implements ReferenceBuild.Host {
        final List<String> commands = new ArrayList<>();
        final List<List<String>> started = new ArrayList<>();
        final List<Map<String, String>> envs = new ArrayList<>();
        /** The console ports whose emulator runs: listed by the adb server, so no longer free. */
        final Set<Integer> listed = new HashSet<>();
        final Deque<String> readBacks = new ArrayDeque<>();
        final Deque<SnapshotState> states = new ArrayDeque<>();
        boolean alive = true;

        @Override
        public Spawn.Completed run(Duration timeout, List<String> command) {
            String line = String.join(" ", command);
            commands.add(line);
            String out = "";
            if (line.contains("getprop sys.boot_completed")) out = alive ? "1" : "";
            else if (line.contains("@@size")) {
                out = readBacks.isEmpty() ? ReferenceBuildTest.readBack(false) : readBacks.removeFirst();
            } else if (line.contains("dumpsys package com.google.android.gms")) {
                out = "versionName=" + RECIPE.play().playServices();
            } else if (line.contains("dumpsys package com.android.vending")) {
                out = "versionName=" + RECIPE.play().playStore();
            } else if (line.contains("pm list packages -d com.android.vending")) {
                out = "package:com.android.vending";
            } else if (line.endsWith("emu kill")) {
                listed.remove(Integer.parseInt(line.replaceAll(".*emulator-(\\d+).*", "$1")));
            }
            return new Spawn.Completed(0, out);
        }

        @Override
        public ReferenceBuild.Started start(List<String> command, Map<String, String> env) {
            commands.add(String.join(" ", command));
            started.add(command);
            envs.add(env);
            listed.add(Integer.parseInt(command.get(command.indexOf("-port") + 1)));
            return new ReferenceBuild.Started() {
                @Override
                public boolean alive() {
                    return alive;
                }

                @Override
                public void stop() {}
            };
        }

        final Map<Path, String> written = new HashMap<>();

        Path home() {
            return home;
        }

        @Override
        public void write(Path file, String text) {
            written.put(file, text);
        }

        @Override
        public Optional<String> read(Path file) throws IOException {
            return Files.isRegularFile(file) ? Optional.of(Files.readString(file)) : Optional.empty();
        }

        /** Whether a pause moves the clock on at once, by its length; off, a pause returns and time runs as it does. */
        boolean fastClock;
        Duration paused = Duration.ZERO;

        @Override
        public long nanoTime() {
            return System.nanoTime() + (fastClock ? paused.toNanos() : 0);
        }

        @Override
        public void pause(Duration duration) {
            paused = paused.plus(duration);
        }

        @Override
        public SnapshotState snapshot(int grpcPort, String id) {
            return states.isEmpty() ? SnapshotState.LOADED : states.removeFirst();
        }

        @Override
        public boolean save(int grpcPort, String id) {
            throw new AssertionError("a boot saves nothing");
        }

        @Override
        public boolean delete(int grpcPort, String id) {
            throw new AssertionError("a boot deletes nothing");
        }

        boolean ran(String part) {
            return commands.stream().anyMatch(c -> c.contains(part));
        }
    }
}
