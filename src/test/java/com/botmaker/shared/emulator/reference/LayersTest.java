// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Spawn;
import com.botmaker.shared.emulator.EmulatorGrpc.SnapshotState;
import com.botmaker.shared.emulator.EmulatorInstance;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LayersTest {

    /** The Play {@link ReferenceBuildTest#readBack} reads back, so a layer's check finds the device unchanged. */
    private static final ReferenceDevice RECIPE = ReferenceBuildTest.laterPlay(ReferenceDevices.ANDROID_34_V1.recipe());
    private static final Path SDK = Path.of("/sdk");
    private static final Path EMULATOR = Path.of("/cache/emulator/16740729/emulator/emulator");
    private static final Path ADB = Path.of("/sdk/platform-tools/adb");
    private static final String GAME = "com.example.game";
    /** {@code dumpsys package}: another block's version first, then the game's own. */
    private static final String DUMPSYS = """
            Key Set Manager:
              [com.example.game.helper]
                  versionCode=7 minSdk=24
            Packages:
              Package [com.example.game] (3f2a1b):
                userId=10190
                versionCode=42 minSdk=24 targetSdk=34
            """;

    @TempDir
    Path home;
    private final List<String> said = new ArrayList<>();
    private final List<EmulatorInstance> installedOn = new ArrayList<>();

    @BeforeEach
    void built() throws Exception {
        Files.createDirectories(ReferenceBoot.snapshotFolder(home, RECIPE, ReferenceBuild.SNAPSHOT));
        Files.writeString(ReferenceBuild.avdFolder(home, RECIPE).resolve(ReferenceBuild.FINGERPRINT_FILE),
                Fingerprint.parse(RECIPE, ReferenceBuildTest.readBack(false)).toJson());
    }

    /** A layer is saved while read-only runs use the AVD: the save waits for them, and stops none (spec Review Focus). */
    @Test
    void layerSaveWithLiveRuns() {
        FakeHost host = new FakeHost();
        FakeFleet fleet = new FakeFleet(host);
        fleet.runs.add(Set.of(5556, 5558));
        fleet.runs.add(Set.of(5556));

        Layers.Outcome saved = save(host, fleet);

        assertEquals(new Layers.Saved(Layers.gameSnapshot(GAME, 42), 42, List.of()), saved, said.toString());
        assertEquals(2, host.pauses, "it waited out both runs");
        assertTrue(said.getFirst().contains("2 copies run"), said.toString());
        assertEquals(1, host.started.size(), "started once the AVD was free");
        assertTrue(host.commands.stream().filter(c -> c.contains("emu kill") || c.contains("stop"))
                .allMatch(c -> c.contains("emulator-5554")), "a live run is never stopped: " + host.commands);
        List<String> command = host.started.getFirst();
        assertFalse(command.contains("-read-only"), "the save's boot writes");
        assertEquals(ReferenceBuild.SNAPSHOT, command.get(command.indexOf("-snapshot") + 1));
        assertEquals(List.of("save " + Layers.gameSnapshot(GAME, 42)), host.grpc);
        assertTrue(host.ran("emulator-5554 emu kill"), "the writable boot ends with the save");
        assertEquals(1, installedOn.size());
        assertEquals("BotMaker_android-34_v1", installedOn.getFirst().name());
    }

    /** A copy started to play a game boots its layer, not the bare reference; a command naming none is left alone. */
    @Test
    void aCopyBootsTheGamesLayer() {
        List<String> copy = List.of("emulator", "-avd", "BotMaker_android-34_v1", "-snapshot", "reference",
                "-read-only");
        assertEquals(List.of("emulator", "-avd", "BotMaker_android-34_v1", "-snapshot",
                Layers.gameSnapshot(GAME, 42), "-read-only"), Layers.withSnapshot(copy, Layers.gameSnapshot(GAME, 42)));
        List<String> none = List.of("emulator", "-avd", "Phone");
        assertEquals(none, Layers.withSnapshot(none, "game-x-1"));
    }

    /** Runs that never end make the save give up, untouched, rather than wait for ever or stop them. */
    @Test
    void layerSaveGivesUpOnRunsThatGoOn() {
        FakeHost host = new FakeHost();
        FakeFleet fleet = new FakeFleet(host);
        fleet.forever = Set.of(5556);

        Layers.Outcome saved = save(host, fleet);

        Layers.Failed failed = assertInstanceOf(Layers.Failed.class, saved);
        assertTrue(failed.why().contains("still in use (1 copy runs)"), failed.why());
        assertTrue(host.started.isEmpty());
        assertTrue(installedOn.isEmpty());
    }

    /**
     * An update boots from the game's newest layer and saves a new one by its version code; the older layers go, all
     * but the one the boot started from, which the next save deletes.
     */
    @Test
    void newGameVersionNewLayer() throws Exception {
        String oldest = Layers.gameSnapshot(GAME, 40);
        String older = Layers.gameSnapshot(GAME, 41);
        Files.createDirectories(ReferenceBoot.snapshotFolder(home, RECIPE, oldest));
        Files.createDirectories(ReferenceBoot.snapshotFolder(home, RECIPE, older));
        // Another game whose package starts the same is not this game's layer.
        Files.createDirectories(ReferenceBoot.snapshotFolder(home, RECIPE, Layers.gameSnapshot(GAME + ".beta", 7)));
        FakeHost host = new FakeHost();

        Layers.Outcome saved = save(host, new FakeFleet(host));

        assertEquals(new Layers.Saved(Layers.gameSnapshot(GAME, 42), 42, List.of(oldest)), saved, said.toString());
        List<String> command = host.started.getFirst();
        assertEquals(older, command.get(command.indexOf("-snapshot") + 1));
        assertEquals(List.of("save " + Layers.gameSnapshot(GAME, 42), "delete " + oldest), host.grpc);
        assertEquals(List.of(41L, 42L), Layers.gameVersions(home, RECIPE, GAME));
        assertEquals(List.of(older, Layers.gameSnapshot(GAME, 42), Layers.gameSnapshot(GAME + ".beta", 7)).stream()
                .sorted().toList(), Layers.games(home, RECIPE));
    }

    /** The game's own version code, not one of another block of {@code dumpsys package}. */
    @Test
    void theVersionCodeIsThePackagesOwn() {
        assertEquals(42, Layers.versionCode(DUMPSYS, GAME).orElseThrow());
        assertTrue(Layers.versionCode(DUMPSYS, "com.example.absent").isEmpty());
    }

    /** A copy started between the wait and the lock is refused, not waited for, and nothing boots. */
    @Test
    void aCopyStartedMeanwhileIsRefused() {
        FakeHost host = new FakeHost();
        FakeFleet fleet = new FakeFleet(host);
        fleet.runs.add(Set.of());
        fleet.runs.add(Set.of(5556));

        Layers.Failed failed = assertInstanceOf(Layers.Failed.class, save(host, fleet));

        assertTrue(failed.why().contains("started meanwhile"), failed.why());
        assertTrue(host.started.isEmpty());
    }

    /** An install with nothing to keep (up to date, or failed) saves nothing. */
    @Test
    void nothingInstalledSavesNothing() {
        FakeHost host = new FakeHost();

        Layers.Outcome saved = Layers.game(RECIPE, GAME, writable -> false, said::add, SDK, EMULATOR, ADB, home, host,
                new FakeFleet(host));

        assertEquals(new Layers.Unchanged(), saved);
        assertTrue(host.grpc.isEmpty());
        assertTrue(host.ran("emu kill"));
    }

    /** An install that changed a recipe value (Play updated WebView meanwhile) is not kept as a layer. */
    @Test
    void aDriftedInstallIsNotKept() {
        FakeHost host = new FakeHost();
        host.readBack = ReferenceBuildTest.readBack(true);

        Layers.Failed failed = assertInstanceOf(Layers.Failed.class, save(host, new FakeFleet(host)));

        assertTrue(failed.why().contains("the install changed the device"), failed.why());
        assertTrue(host.grpc.isEmpty());
    }

    /** A reference this PC has not built yet gets no layer: its first boot builds it. */
    @Test
    void anUnbuiltReferenceSavesNoLayer() throws Exception {
        Files.delete(ReferenceBuild.avdFolder(home, RECIPE).resolve(ReferenceBuild.FINGERPRINT_FILE));
        FakeHost host = new FakeHost();

        Layers.Failed failed = assertInstanceOf(Layers.Failed.class, save(host, new FakeFleet(host)));

        assertTrue(failed.why().contains("not built yet"), failed.why());
        assertTrue(host.started.isEmpty());
    }

    /** A name an APK's manifest gave that is no package name never reaches the device's shell. */
    @Test
    void aPackageNameThatIsNoneIsRefused() {
        FakeHost host = new FakeHost();

        Layers.Outcome saved = Layers.game(RECIPE, "x; reboot", writable -> true, said::add, SDK, EMULATOR, ADB, home,
                host, new FakeFleet(host));

        Layers.Failed failed = assertInstanceOf(Layers.Failed.class, saved);
        assertTrue(failed.why().contains("Not an Android package name"), failed.why());
        assertTrue(host.commands.isEmpty(), host.commands.toString());
    }

    private Layers.Outcome save(FakeHost host, FakeFleet fleet) {
        return Layers.game(RECIPE, GAME, writable -> {
            installedOn.add(writable);
            return true;
        }, said::add, SDK, EMULATOR, ADB, home, host, fleet);
    }

    /** The runs on the AVD, one set per look, then none (or {@code forever}). */
    private static final class FakeFleet implements ReferenceBoot.Fleet {
        final FakeHost host;
        final Deque<Set<Integer>> runs = new ArrayDeque<>();
        Set<Integer> forever = Set.of();

        FakeFleet(FakeHost host) {
            this.host = host;
        }

        @Override
        public OptionalInt reservePort() {
            return OptionalInt.of(5554);
        }

        @Override
        public void release(int port) {}

        @Override
        public Set<Integer> running(String avd) {
            return runs.isEmpty() ? forever : runs.removeFirst();
        }

        @Override
        public ReferenceBuild.Result rebuild(ReferenceDevice recipe, PcSettings pc, Consumer<String> progress) {
            throw new AssertionError("a layer's save never rebuilds");
        }
    }

    /** One emulator: boots at once from what it is given, says the game is version 42, saves into the AVD folder. */
    private final class FakeHost implements ReferenceBuild.Host {
        final List<String> commands = new ArrayList<>();
        final List<List<String>> started = new ArrayList<>();
        final List<String> grpc = new ArrayList<>();
        String readBack = ReferenceBuildTest.readBack(false);
        long now;
        int pauses;

        @Override
        public Spawn.Completed run(Duration timeout, List<String> command) {
            String line = String.join(" ", command);
            commands.add(line);
            String out = "";
            if (line.contains("getprop sys.boot_completed")) out = "1";
            else if (line.contains("@@size")) out = readBack;
            else if (line.contains("dumpsys package " + GAME)) out = DUMPSYS;
            return new Spawn.Completed(0, out);
        }

        @Override
        public ReferenceBuild.Started start(List<String> command, Map<String, String> env) {
            assertEquals(SDK.toString(), env.get("ANDROID_SDK_ROOT"), "the pinned emulator is told where the SDK is");
            commands.add(String.join(" ", command));
            started.add(command);
            return new ReferenceBuild.Started() {
                @Override
                public boolean alive() {
                    return true;
                }

                @Override
                public void stop() {}
            };
        }

        @Override
        public void write(Path file, String text) {
            throw new AssertionError("a layer's save writes no file itself");
        }

        @Override
        public Optional<String> read(Path file) throws IOException {
            return Files.isRegularFile(file) ? Optional.of(Files.readString(file)) : Optional.empty();
        }

        @Override
        public long nanoTime() {
            return now;
        }

        @Override
        public void pause(Duration duration) {
            pauses++;
            now += duration.toNanos();
        }

        @Override
        public SnapshotState snapshot(int grpcPort, String id) {
            return SnapshotState.LOADED;
        }

        @Override
        public boolean save(int grpcPort, String id) {
            grpc.add("save " + id);
            try {
                Files.createDirectories(ReferenceBoot.snapshotFolder(home, RECIPE, id));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            return true;
        }

        @Override
        public boolean delete(int grpcPort, String id) {
            grpc.add("delete " + id);
            try {
                Files.delete(ReferenceBoot.snapshotFolder(home, RECIPE, id));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            return true;
        }

        boolean ran(String part) {
            return commands.stream().anyMatch(c -> c.contains(part));
        }
    }
}
