// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Spawn;
import com.botmaker.shared.emulator.EmulatorGrpc.SnapshotState;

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

/** The emulator and the runs a layer's tests boot against (moved out of {@code LayersTest}, 2026-12-07). */
final class LayerFakes {

    /** The Play {@link ReferenceBuildTest#readBack} reads back, so a layer's check finds the device unchanged. */
    static final ReferenceDevice RECIPE = ReferenceBuildTest.laterPlay(ReferenceDevices.ANDROID_34_V1.recipe());
    static final Path SDK = Path.of("/sdk");
    static final Path EMULATOR = Path.of("/cache/emulator/16740729/emulator/emulator");
    static final Path ADB = Path.of("/sdk/platform-tools/adb");
    static final String GAME = "com.example.game";
    /** {@code dumpsys package}: another block's version first, then the game's own. */
    static final String DUMPSYS = """
            Key Set Manager:
              [com.example.game.helper]
                  versionCode=7 minSdk=24
            Packages:
              Package [com.example.game] (3f2a1b):
                userId=10190
                versionCode=42 minSdk=24 targetSdk=34
            """;

    private LayerFakes() {}

    /** Makes {@code home} hold {@link #RECIPE} built, its reference snapshot and fingerprint written. */
    static void built(Path home) throws IOException {
        Files.createDirectories(ReferenceBoot.snapshotFolder(home, RECIPE, ReferenceBuild.SNAPSHOT));
        Files.writeString(ReferenceBuild.avdFolder(home, RECIPE).resolve(ReferenceBuild.FINGERPRINT_FILE),
                Fingerprint.parse(RECIPE, ReferenceBuildTest.readBack(false)).toJson());
    }

    /** The runs on the AVD, one set per look, then none (or {@code forever}). */
    static final class FakeFleet implements ReferenceBoot.Fleet {
        final Deque<Set<Integer>> runs = new ArrayDeque<>();
        final List<Integer> released = new ArrayList<>();
        Set<Integer> forever = Set.of();

        @Override
        public OptionalInt reservePort() {
            return OptionalInt.of(5554);
        }

        @Override
        public void release(int port) {
            released.add(port);
        }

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
    static final class FakeHost implements ReferenceBuild.Host {
        final Path home;
        final List<String> commands = new ArrayList<>();
        final List<List<String>> started = new ArrayList<>();
        final List<String> grpc = new ArrayList<>();
        String readBack = ReferenceBuildTest.readBack(false);
        SnapshotState loaded = SnapshotState.LOADED;
        long now;
        int pauses;

        FakeHost(Path home) {
            this.home = home;
        }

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
            return loaded;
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
