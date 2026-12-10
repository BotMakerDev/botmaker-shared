// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Spawn;
import com.botmaker.shared.emulator.EmulatorGrpc.SnapshotState;
import com.botmaker.shared.emulator.reference.KeptDevices.Made;
import com.botmaker.shared.emulator.reference.ReferenceDevice.Gpu;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeptDevicesTest {

    static final ReferenceDevice RECIPE = ReferenceDevices.ANDROID_34_V1.recipe().drawnBy(Gpu.HOST);
    static final String REF = "BotMaker_android-34_v1_fast";
    static final PcSettings PC = new PcSettings(4096, 4, PcSettings.WindowScale.values()[0], false);

    @TempDir
    Path home;

    /**
     * Its disk use is what every file of its folder holds, a sparse disk only its written blocks; a folder that is gone
     * uses nothing.
     */
    @Test
    void diskUseCountsWhatEveryFileOfTheFolderHolds() throws IOException {
        Path folder = Files.createDirectories(home.resolve("x_kept1.avd/sub"));
        Files.write(folder.resolve("a.img"), new byte[300_000]);
        Files.write(folder.getParent().resolve("b.img"), new byte[200_000]);
        try (RandomAccessFile sparse = new RandomAccessFile(folder.resolve("data.img").toFile(), "rw")) {
            sparse.setLength(1L << 30);
        }

        long used = KeptDevices.diskUse(folder.getParent());

        assertTrue(used >= 500_000, "written bytes counted: " + used);
        assertTrue(used < 10_000_000, "a sparse gigabyte counts only what it holds: " + used);
        assertEquals(0, KeptDevices.diskUse(home.resolve("gone.avd")));
    }

    @Test
    void aKeptDeviceIsTheReferenceFolderCopiedWithoutItsSnapshots() throws IOException {
        built();
        CopyingHost host = new CopyingHost();

        KeptDevice kept = assertInstanceOf(Made.Done.class, make(host, new Fleet(Set.of()))).device();

        assertTrue(host.commands.getFirst().startsWith("cp -a --reflink=auto "), host.commands.getFirst());
        assertEquals(REF + "_kept1", kept.avd());
        Path folder = home.resolve(REF + "_kept1.avd");
        assertTrue(Files.isRegularFile(folder.resolve("userdata-qemu.img.qcow2")));
        assertFalse(Files.exists(folder.resolve("snapshots")));
        assertFalse(Files.exists(folder.resolve("multiinstance.lock")));
        KeptDevice origin = KeptDevice.fromJson(Files.readString(folder.resolve(KeptDevices.ORIGIN))).orElseThrow();
        assertEquals(origin.version(), origin.on());
        assertEquals(Gpu.HOST, origin.renderer());
        assertEquals("android-34", origin.reference());
        assertEquals(List.of(kept), KeptDevices.list(home));
        assertEquals("kept 1", kept.shownName());
        assertEquals(REF, kept.referenceAvd());
    }

    @Test
    void noLineOfTheKeptConfigNamesTheReferenceFolder() throws IOException {
        built();
        make(new CopyingHost(), new Fleet(Set.of()));

        Path folder = home.resolve(REF + "_kept1.avd");
        for (Path ini : List.of(home.resolve(REF + "_kept1.ini"), folder.resolve("config.ini"))) {
            for (String line : Files.readAllLines(ini)) {
                assertFalse(line.contains(REF + ".avd"), ini + ": " + line);
            }
        }
        String ini = Files.readString(home.resolve(REF + "_kept1.ini"));
        assertTrue(ini.contains("path=" + folder), ini);
        assertTrue(ini.contains("path.rel=avd/" + REF + "_kept1.avd"), ini);
        String config = Files.readString(folder.resolve("config.ini"));
        assertTrue(config.contains("AvdId=" + REF + "_kept1"), config);
        assertTrue(config.contains("hw.ramSize=" + PC.ramMb(RECIPE)), config);
    }

    @Test
    void theLowestFreeNumberIsTaken() throws IOException {
        built();
        make(new CopyingHost(), new Fleet(Set.of()));
        make(new CopyingHost(), new Fleet(Set.of()));
        make(new CopyingHost(), new Fleet(Set.of()));
        KeptDevice second = KeptDevices.list(home).get(1);
        assertEquals(Optional.empty(), KeptDevices.delete(second, home, new Fleet(Set.of())));

        KeptDevice made = assertInstanceOf(Made.Done.class, make(new CopyingHost(), new Fleet(Set.of()))).device();

        assertEquals(2, made.number());
        assertEquals(List.of(1, 2, 3), KeptDevices.list(home).stream().map(KeptDevice::number).toList());
    }

    @Test
    void twoMakesAtOnceTakeTwoNumbers() throws Exception {
        built();
        CompletableFuture<Made> one = CompletableFuture.supplyAsync(() -> make(new CopyingHost(), new Fleet(Set.of())));
        CompletableFuture<Made> two = CompletableFuture.supplyAsync(() -> make(new CopyingHost(), new Fleet(Set.of())));

        assertInstanceOf(Made.Done.class, one.get());
        assertInstanceOf(Made.Done.class, two.get());
        assertEquals(List.of(1, 2), KeptDevices.list(home).stream().map(KeptDevice::number).toList());
    }

    @Test
    void aHalfCopyNeverLists() throws IOException {
        built();
        Path half = home.resolve(KeptDevices.TEMP + REF + "_kept1");
        Files.createDirectories(half);
        Files.writeString(half.resolve(KeptDevices.ORIGIN), new KeptDevice(REF + "_kept1", 1, "android-34", 1,
                Gpu.HOST, java.time.Instant.EPOCH, 1).toJson());

        assertEquals(List.of(), KeptDevices.list(home));

        assertInstanceOf(Made.Done.class, make(new CopyingHost(), new Fleet(Set.of())));
        assertFalse(Files.exists(half));
    }

    @Test
    void anOriginNamingNoKeptDeviceDoesNotList() throws IOException {
        Path foreign = home.resolve("foo.avd");
        Files.createDirectories(foreign);
        Files.writeString(foreign.resolve(KeptDevices.ORIGIN),
                "{\"avd\":\"foo\",\"number\":1,\"reference\":\"x\",\"made\":\"1970-01-01T00:00:00Z\"}");

        assertEquals(List.of(), KeptDevices.list(home));
        assertEquals(java.util.OptionalInt.empty(), KeptDevice.numberOf(REF + "_kept01", REF));
    }

    @Test
    void aReferenceNotBuiltOrRunningIsRefused() throws IOException {
        Made notBuilt = make(new CopyingHost(), new Fleet(Set.of()));
        assertTrue(assertInstanceOf(Made.Refused.class, notBuilt).why().contains("not built"), notBuilt.toString());

        built();
        Made running = make(new CopyingHost(), new Fleet(Set.of(5554)));
        assertTrue(assertInstanceOf(Made.Refused.class, running).why().contains("copies of it run"),
                running.toString());
        assertEquals(List.of(), KeptDevices.list(home));
    }

    @Test
    void aFailedCopyLeavesNothing() throws IOException {
        built();
        CopyingHost host = new CopyingHost();
        host.fails = true;

        assertInstanceOf(Made.Refused.class, make(host, new Fleet(Set.of())));

        assertEquals(List.of(), KeptDevices.list(home));
        try (Stream<Path> left = Files.list(home)) {
            assertEquals(List.of(), left.filter(p -> p.getFileName().toString().contains("_kept")).toList());
        }
    }

    @Test
    void aRunningKeptDeviceIsNotDeleted() throws IOException {
        built();
        KeptDevice kept = assertInstanceOf(Made.Done.class, make(new CopyingHost(), new Fleet(Set.of()))).device();

        Optional<String> refused = KeptDevices.delete(kept, home, new Fleet(Set.of(5556)));

        assertTrue(refused.orElseThrow().contains("runs"), refused.toString());
        assertEquals(List.of(kept), KeptDevices.list(home));
        assertEquals(Optional.of(kept), KeptDevices.keptOf(home, kept.avd()));
    }

    private Made make(CopyingHost host, Fleet fleet) {
        return KeptDevices.make(RECIPE, PC, home, host, fleet, line -> {});
    }

    /** {@link #RECIPE} built in {@link #home}: its folder with disks, ini files, a snapshot and a lock. */
    private void built() throws IOException {
        Path avd = ReferenceBuild.avdFolder(home, RECIPE);
        Files.createDirectories(avd.resolve("snapshots").resolve(ReferenceBuild.SNAPSHOT));
        Files.writeString(avd.resolve(ReferenceBuild.FINGERPRINT_FILE), "{}");
        Files.writeString(avd.resolve("userdata-qemu.img.qcow2"), "disk");
        Files.writeString(avd.resolve("multiinstance.lock"), "");
        Files.writeString(avd.resolve("config.ini"), String.join("\n", "AvdId=" + REF,
                "avd.ini.displayname=" + REF, "hw.ramSize=2048", "hw.cpu.ncore=2",
                "disk.dataPartition.path=" + avd.resolve("userdata-qemu.img")) + "\n");
        Files.writeString(avd.resolve("hardware-qemu.ini"), "disk.cachePartition.path=" + avd + "/cache.img\n");
        Files.writeString(home.resolve(REF + ".ini"), String.join("\n", "avd.ini.encoding=UTF-8",
                "path=" + avd, "path.rel=avd/" + REF + ".avd", "target=android-34") + "\n");
    }

    /** Runs on this PC: {@code running} for every AVD. */
    private record Fleet(Set<Integer> running) implements ReferenceBoot.Fleet {
        @Override
        public java.util.OptionalInt reservePort() {
            throw new AssertionError("making a kept device boots nothing");
        }

        @Override
        public void release(int port) {}

        @Override
        public Set<Integer> running(String avd) {
            return running;
        }

        @Override
        public ReferenceBuild.Result rebuild(ReferenceDevice recipe, PcSettings pc, Consumer<String> progress) {
            throw new AssertionError("making a kept device rebuilds nothing");
        }
    }

    /** Copies as {@code cp -a} would; writes and reads files. */
    private static final class CopyingHost implements ReferenceBuild.Host {
        final List<String> commands = Collections.synchronizedList(new ArrayList<>());
        boolean fails;

        @Override
        public Spawn.Completed run(Duration timeout, List<String> command) throws IOException {
            commands.add(String.join(" ", command));
            if (!command.getFirst().equals("cp")) throw new AssertionError("unexpected " + command);
            Path into = Path.of(command.getLast());
            if (fails) {
                Files.writeString(into.resolve("partial"), "half");
                return new Spawn.Completed(1, "cp: No space left on device");
            }
            for (String from : command.subList(3, command.size() - 1)) {
                Path source = Path.of(from);
                try (Stream<Path> walk = Files.walk(source)) {
                    for (Path path : walk.toList()) {
                        Path target = into.resolve(source.getFileName()).resolve(source.relativize(path).toString());
                        if (Files.isDirectory(path)) Files.createDirectories(target);
                        else Files.copy(path, target);
                    }
                }
            }
            return new Spawn.Completed(0, "");
        }

        @Override
        public ReferenceBuild.Started start(List<String> command, Map<String, String> env) {
            throw new AssertionError("making a kept device starts nothing");
        }

        @Override
        public void write(Path file, String text) throws IOException {
            Files.writeString(file, text);
        }

        @Override
        public Optional<String> read(Path file) throws IOException {
            return Files.isRegularFile(file) ? Optional.of(Files.readString(file)) : Optional.empty();
        }

        @Override
        public long nanoTime() {
            return System.nanoTime();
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
