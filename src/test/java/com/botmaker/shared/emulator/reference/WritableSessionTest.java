// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.emulator.EmulatorGrpc.SnapshotState;
import com.botmaker.shared.emulator.reference.LayerFakes.FakeFleet;
import com.botmaker.shared.emulator.reference.LayerFakes.FakeHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static com.botmaker.shared.emulator.reference.LayerFakes.ADB;
import static com.botmaker.shared.emulator.reference.LayerFakes.EMULATOR;
import static com.botmaker.shared.emulator.reference.LayerFakes.GAME;
import static com.botmaker.shared.emulator.reference.LayerFakes.RECIPE;
import static com.botmaker.shared.emulator.reference.LayerFakes.SDK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The reference AVD held writable: the lock it holds, its close, and the layer it saves (2026-12-07). */
class WritableSessionTest {

    @TempDir
    Path home;
    private final List<String> said = new ArrayList<>();
    private FakeHost host;
    private FakeFleet fleet;

    @BeforeEach
    void built() throws Exception {
        LayerFakes.built(home);
        host = new FakeHost(home);
        fleet = new FakeFleet();
    }

    @AfterEach
    void nothingHeld() {
        // Freed before the assertion, so one failing test does not hold the lock into the next.
        boolean held = ReferenceBoot.AVD.isWriteLockedByCurrentThread();
        while (ReferenceBoot.AVD.isWriteLockedByCurrentThread()) ReferenceBoot.AVD.writeLock().unlock();
        assertFalse(held, "every test leaves the AVD's lock free");
    }

    private WritableSession open() {
        WritableSession.Opening opening = WritableSession.open(RECIPE, () -> ReferenceBuild.SNAPSHOT, said::add, SDK,
                EMULATOR, ADB, home, host, fleet);
        return assertInstanceOf(WritableSession.Open.class, opening, opening.toString()).session();
    }

    @Test
    void theSessionHoldsTheWriteLock() {
        WritableSession session = open();
        assertTrue(ReferenceBoot.AVD.isWriteLockedByCurrentThread());
        assertEquals(ReferenceBuild.SNAPSHOT, session.base());
        assertEquals("BotMaker_android-34_v1", session.instance().name());

        session.close();

        assertFalse(ReferenceBoot.AVD.isWriteLocked());
        assertEquals(List.of(5554), fleet.released);
        assertTrue(host.ran("emulator-5554 emu kill"), host.commands.toString());
    }

    /** A copy of this process asks the read lock to start: it gets none while the session is open. */
    @Test
    void aCopyWaitsWhileTheSessionIsOpen() throws Exception {
        WritableSession session = open();
        try {
            assertFalse(CompletableFuture.supplyAsync(WritableSessionTest::tryCopy).get(5, TimeUnit.SECONDS));
        } finally {
            session.close();
        }
        assertTrue(CompletableFuture.supplyAsync(WritableSessionTest::tryCopy).get(5, TimeUnit.SECONDS));
    }

    private static boolean tryCopy() {
        boolean got = ReferenceBoot.AVD.readLock().tryLock();
        if (got) ReferenceBoot.AVD.readLock().unlock();
        return got;
    }

    @Test
    void closeTwiceIsHarmless() {
        WritableSession session = open();
        session.close();
        session.close();
        assertEquals(List.of(5554), fleet.released, "the port is freed once");
    }

    /** The lock is the opening thread's: another thread's close is refused, and the owner's still works. */
    @Test
    void anotherThreadsCloseIsRefused() throws Exception {
        WritableSession session = open();
        try {
            Throwable thrown = CompletableFuture.runAsync(session::close).handle((ok, e) -> e).get(5,
                    TimeUnit.SECONDS);
            assertInstanceOf(IllegalStateException.class, thrown.getCause(), String.valueOf(thrown));
            assertTrue(ReferenceBoot.AVD.isWriteLockedByCurrentThread());
        } finally {
            session.close();
        }
    }

    @Test
    void saveWritesTheRecordBesideTheSnapshot() throws Exception {
        LayerRecord record = LayerRecord.setUp("com.github.someone:farm", Path.of("/home/someone/Farm"),
                "0123456789abcdef", Instant.parse("2026-12-07T10:00:00Z"));
        Layers.Outcome saved;
        try (WritableSession session = open()) {
            assertEquals(42, session.versionCode(GAME).orElseThrow());
            saved = session.save(GAME, 42, record);
        }

        String snapshot = Layers.gameSnapshot(GAME, 42);
        assertEquals(new Layers.Saved(snapshot, 42, List.of()), saved, said.toString());
        assertEquals(record, LayerRecords.read(home, RECIPE, snapshot).orElseThrow());
    }

    /** A bare save removes the record an earlier save of the same name left. */
    @Test
    void aBareSaveLeavesNoRecord() throws Exception {
        String snapshot = Layers.gameSnapshot(GAME, 42);
        Files.createDirectories(ReferenceBoot.snapshotFolder(home, RECIPE, snapshot));
        LayerRecords.write(home, RECIPE, snapshot, LayerRecord.setUp("a:b", Path.of("/x"), "f", Instant.EPOCH));
        try (WritableSession session = open()) {
            session.save(GAME, 42, LayerRecord.bare());
        }
        assertTrue(LayerRecords.read(home, RECIPE, snapshot).isEmpty());
    }

    @Test
    void aDriftedDeviceIsNotSaved() throws Exception {
        host.readBack = ReferenceBuildTest.readBack(true);
        Layers.Outcome saved;
        try (WritableSession session = open()) {
            saved = session.save(GAME, 42, LayerRecord.bare());
        }
        Layers.Failed failed = assertInstanceOf(Layers.Failed.class, saved);
        assertTrue(failed.why().contains("the device changed"), failed.why());
        assertTrue(host.grpc.isEmpty(), host.grpc.toString());
    }

    @Test
    void aClosedSessionSavesNothing() {
        WritableSession session = open();
        session.close();
        assertThrows(IllegalStateException.class, () -> session.save(GAME, 42, LayerRecord.bare()));
    }

    /** The snapshot to boot is asked once the lock is held, after the wait: a newest layer read before may be gone. */
    @Test
    void theBaseIsReadUnderTheLock() {
        fleet.runs.add(Set.of(5556));
        List<Boolean> locked = new ArrayList<>();
        WritableSession.Opening opening = WritableSession.open(RECIPE, () -> {
            locked.add(ReferenceBoot.AVD.isWriteLockedByCurrentThread());
            return ReferenceBuild.SNAPSHOT;
        }, said::add, SDK, EMULATOR, ADB, home, host, fleet);
        assertInstanceOf(WritableSession.Open.class, opening).session().close();
        assertEquals(List.of(true), locked);
        assertEquals(1, host.pauses, "it waited out the run first");
    }

    /** A boot that did not start from its snapshot is stopped, its port freed and the lock let go. */
    @Test
    void aBootFromTheWrongSnapshotHoldsNothing() {
        host.loaded = SnapshotState.INCOMPATIBLE;
        WritableSession.Opening opening = WritableSession.open(RECIPE, () -> ReferenceBuild.SNAPSHOT, said::add, SDK,
                EMULATOR, ADB, home, host, fleet);
        WritableSession.Refused refused = assertInstanceOf(WritableSession.Refused.class, opening);
        assertTrue(refused.why().contains("did not start from"), refused.why());
        assertTrue(host.ran("emulator-5554 emu kill"), host.commands.toString());
        assertEquals(List.of(5554), fleet.released);
        assertFalse(ReferenceBoot.AVD.isWriteLocked());
    }

    /** A copy started between the wait and the lock refuses the open before anything boots or is reserved. */
    @Test
    void aCopyStartedMeanwhileHoldsNothing() {
        fleet.runs.add(Set.of());
        fleet.runs.add(Set.of(5556));
        WritableSession.Opening opening = WritableSession.open(RECIPE, () -> ReferenceBuild.SNAPSHOT, said::add, SDK,
                EMULATOR, ADB, home, host, fleet);
        WritableSession.Refused refused = assertInstanceOf(WritableSession.Refused.class, opening);
        assertTrue(refused.why().contains("started meanwhile"), refused.why());
        assertTrue(host.started.isEmpty());
        assertTrue(fleet.released.isEmpty());
        assertFalse(ReferenceBoot.AVD.isWriteLocked());
    }

    /** The game is stopped on the device before its save, so a copy starts it as every run does. */
    @Test
    void forceStopStopsTheGame() throws Exception {
        try (WritableSession session = open()) {
            session.forceStop(GAME);
        }
        assertTrue(host.ran("am force-stop " + GAME), host.commands.toString());
    }

    /** A walk that failed marks the kept layer, its record otherwise unchanged. */
    @Test
    void markFailedNotesWhyOnTheKeptLayer() throws Exception {
        String snapshot = Layers.gameSnapshot(GAME, 42);
        Files.createDirectories(ReferenceBoot.snapshotFolder(home, RECIPE, snapshot));
        LayerRecord kept = LayerRecord.setUp("a:b", Path.of("/x"), "f", Instant.EPOCH);
        LayerRecords.write(home, RECIPE, snapshot, kept);
        try (WritableSession session = open()) {
            session.markFailed(GAME, 42, "the ready screen is not met", "g");
        }
        LayerRecord read = LayerRecords.read(home, RECIPE, snapshot).orElseThrow();
        assertEquals("the ready screen is not met", read.failed().orElseThrow());
        assertEquals("g", read.failedFingerprint().orElseThrow());
        assertEquals("f", read.fingerprint());
    }

    /** A refused open boots nothing and holds nothing. */
    @Test
    void anUnbuiltReferenceIsRefused() throws Exception {
        Files.delete(ReferenceBuild.avdFolder(home, RECIPE).resolve(ReferenceBuild.FINGERPRINT_FILE));
        WritableSession.Opening opening = WritableSession.open(RECIPE, () -> ReferenceBuild.SNAPSHOT, said::add, SDK,
                EMULATOR, ADB, home, host, fleet);
        WritableSession.Refused refused = assertInstanceOf(WritableSession.Refused.class, opening);
        assertTrue(refused.why().contains("not built yet"), refused.why());
        assertTrue(host.started.isEmpty());
        assertTrue(fleet.released.isEmpty());
    }
}
