// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.ipc;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TelemetryFrameTest {

    private static final TelemetryEvent.Target WINDOW =
            new TelemetryEvent.Target("Notepad", 100, 200, 800, 600);
    private static final TelemetryEvent.Target SCREEN =
            new TelemetryEvent.Target(null, 0, 0, 1920, 1080);

    private static TelemetryEvent roundTrip(TelemetryEvent event) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        TelemetryFrame.write(new DataOutputStream(bos), event);
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bos.toByteArray()));
        return TelemetryFrame.read(in);
    }

    @Test
    void matchFoundRoundTrips() throws Exception {
        TelemetryEvent event = new TelemetryEvent.Match(
                WINDOW,
                new TelemetryEvent.Rect(10, 20, 30, 40),
                new TelemetryEvent.Rect(50, 60, 24, 24),
                0.93, true);
        assertEquals(event, roundTrip(event));
    }

    @Test
    void matchNotFoundWithNullRectsRoundTrips() throws Exception {
        TelemetryEvent event = new TelemetryEvent.Match(SCREEN, null, null, 0.0, false);
        assertEquals(event, roundTrip(event));
    }

    @Test
    void clickRoundTrips() throws Exception {
        TelemetryEvent event = new TelemetryEvent.Click(WINDOW, 640, 480, 3);
        assertEquals(event, roundTrip(event));
    }

    @Test
    void askAndAnswerRoundTrip() throws Exception {
        TelemetryEvent.Ask ask = new TelemetryEvent.Ask(7, "choice", "Mode?", java.util.List.of("farm", "fight"), 12);
        assertEquals(ask, roundTrip(ask));
        assertEquals(TelemetryEvent.Ask.Kind.CHOICE, ask.asked());
        assertEquals(new TelemetryEvent.Answer(7, "farm"), roundTrip(new TelemetryEvent.Answer(7, "farm")));
        assertEquals(new TelemetryEvent.Answer(7, null), roundTrip(new TelemetryEvent.Answer(7, null)));

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        TelemetryFrame.write(new DataOutputStream(bos), ask);
        TelemetryFrame.write(new DataOutputStream(bos), new TelemetryEvent.Click(WINDOW, 1, 2, 1));
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bos.toByteArray()));
        assertEquals(Optional.of(ask), TelemetryFrame.ask(TelemetryFrame.readFrame(in)));
        assertEquals(Optional.empty(), TelemetryFrame.ask(TelemetryFrame.readFrame(in)));
    }

    @Test
    void anAskOfAKindThisBuildDoesNotKnowReadsAsUnknown() {
        assertEquals(TelemetryEvent.Ask.Kind.UNKNOWN,
                new TelemetryEvent.Ask(1, "colour", "", null, -1).asked());
        assertEquals(TelemetryEvent.Ask.Kind.UNKNOWN, TelemetryEvent.Ask.Kind.fromId(""));
    }

    @Test
    void regionRoundTrips() throws Exception {
        TelemetryEvent event = new TelemetryEvent.Region(
                SCREEN, new TelemetryEvent.Rect(0, 0, 100, 100));
        assertEquals(event, roundTrip(event));
    }

    @Test
    void swipeCarriesBothEndsAndHowLongItTook() throws Exception {
        // The duration is a long on the wire because it is a duration, not because anyone will swipe for
        // 25 days — an int would still be right, and would be the sort of thing that quietly stops being.
        TelemetryEvent event = new TelemetryEvent.Swipe(WINDOW, 200, 900, 200, 300, 450);
        assertEquals(event, roundTrip(event));
    }

    @Test
    void aLogLineRoundTripsWithOrWithoutARect() throws Exception {
        TelemetryEvent located = new TelemetryEvent.Log(TelemetryEvent.Log.DEBUG, "Vision", "find ore → (1,2)",
                47, 1_700_000_000_000L, new TelemetryEvent.Rect(1, 2, 3, 4),
                "com.botmaker.sdk.api.vision.ImageFinder", "find", "com.example.Collect", 12);
        TelemetryEvent plain = new TelemetryEvent.Log("error", "", "crashed", 1, 5L, null, "", "", "", -1);
        assertEquals(located, roundTrip(located));
        assertEquals(plain, roundTrip(plain));
    }

    @Test
    void aLogLineIsReadTotallyAndARunawayTextIsCutToFitTheFrame() throws Exception {
        TelemetryEvent.Log empty = new TelemetryEvent.Log(null, null, null, 0, 0L, null, null, null, null, -1);
        assertEquals("", empty.level());
        assertEquals("", empty.className());
        assertEquals("", empty.writerClass());
        assertEquals("", empty.writerMethod());
        assertEquals(1, empty.count());
        assertEquals(new TelemetryEvent.Target(null, 0, 0, 0, 0), empty.target());

        // Three bytes a character in modified UTF-8: the worst case for writeUTF's 64 KiB.
        TelemetryEvent.Log huge = new TelemetryEvent.Log("debug", "Bot", "€".repeat(100_000), 1, 0L, null, "", "", "", -1);
        assertEquals(TelemetryEvent.Log.MAX_TEXT + 1, huge.text().length());
        assertEquals(huge, roundTrip(huge));
    }

    @Test
    void aStepRoundTripsAndActsOnNoSurface() throws Exception {
        TelemetryEvent.Step step = new TelemetryEvent.Step("Collect", "Mouse.click", 42);
        assertEquals(step, roundTrip(step));
        assertEquals(TelemetryEvent.NO_SURFACE, step.target());

        TelemetryEvent.Step entered = new TelemetryEvent.Step("Collect", null, -1);
        assertEquals("", entered.action());
        assertEquals(entered, roundTrip(entered));
        assertFalse(TelemetryFrame.isLog(frameOf(entered)));
    }

    /** What a run waits on its user for round-trips, is read alone by a host, and blank says the wait is over. */
    @Test
    void aWaitRoundTripsAndIsReadAlone() throws Exception {
        TelemetryEvent.Waiting waiting = new TelemetryEvent.Waiting(" Approve the sign-in on your phone: 64 ");
        assertEquals("Approve the sign-in on your phone: 64", waiting.words());
        assertEquals(waiting, roundTrip(waiting));
        assertEquals(Optional.of(waiting), TelemetryFrame.waiting(frameOf(waiting)));
        assertEquals(Optional.empty(), TelemetryFrame.ask(frameOf(waiting)));
        assertEquals(Optional.empty(), TelemetryFrame.waiting(frameOf(new TelemetryEvent.Step("a", "b", 1))));
        assertTrue(new TelemetryEvent.Waiting(null).isOver());
        assertEquals(TelemetryEvent.NO_SURFACE, waiting.target());
    }

    private static byte[] frameOf(TelemetryEvent event) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        TelemetryFrame.write(new DataOutputStream(bos), event);
        return bos.toByteArray();
    }

    /** A relaying host reads frames whole and decodes only the debug lines it shows. */
    @Test
    void aRelayedFrameIsTheWrittenBytesAndOnlyALogFrameReadsAsALine() throws Exception {
        TelemetryEvent.Log line = new TelemetryEvent.Log("warn", "Game", "slow start", 1, 9L, null,
                "com.example.Gamebot", "goHome", "com.example.Gamebot", 30);
        TelemetryEvent click = new TelemetryEvent.Click(WINDOW, 7, 8, 1);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        TelemetryFrame.write(out, line);
        int lineBytes = bos.size();
        TelemetryFrame.write(out, click);

        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bos.toByteArray()));
        byte[] first = TelemetryFrame.readFrame(in);
        byte[] second = TelemetryFrame.readFrame(in);

        assertEquals(lineBytes, first.length, "the length prefix travels with the frame");
        assertTrue(TelemetryFrame.isLog(first));
        assertEquals(Optional.of(line), TelemetryFrame.log(first));
        assertFalse(TelemetryFrame.isLog(second));
        assertEquals(Optional.empty(), TelemetryFrame.log(second));
        assertEquals(click, TelemetryFrame.decode(second));
        assertThrows(EOFException.class, () -> TelemetryFrame.readFrame(in));
    }

    @Test
    void aFrameWhoseLengthLiesDoesNotDecode() {
        byte[] lying = {0, 0, 0, 9, TelemetryFrame.PROTOCOL_VERSION, 5};
        assertThrows(TelemetryFrame.FrameFormatException.class, () -> TelemetryFrame.decode(lying));
        assertEquals(Optional.empty(), TelemetryFrame.log(lying));
    }

    @Test
    void anUnknownTypeTagSkipsOneFrameRatherThanKillingTheStream() throws Exception {
        // Why Swipe could be added without bumping PROTOCOL_VERSION: a reader that predates a tag consumes
        // the whole payload before it fails, so the next frame — one it does understand — still reads.
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        byte[] unknown = {TelemetryFrame.PROTOCOL_VERSION, 99, 1, 2, 3};
        out.writeInt(unknown.length);
        out.write(unknown);
        TelemetryEvent next = new TelemetryEvent.Click(WINDOW, 7, 8, 1);
        TelemetryFrame.write(out, next);

        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bos.toByteArray()));
        assertThrows(TelemetryFrame.FrameFormatException.class, () -> TelemetryFrame.read(in));
        assertEquals(next, TelemetryFrame.read(in), "the stream must still be aligned to the next frame");
    }

    @Test
    void multipleFramesReadBackInOrder() throws Exception {
        TelemetryEvent a = new TelemetryEvent.Click(WINDOW, 1, 2, 1);
        TelemetryEvent b = new TelemetryEvent.Region(WINDOW, new TelemetryEvent.Rect(3, 4, 5, 6));
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        TelemetryFrame.write(out, a);
        TelemetryFrame.write(out, b);

        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bos.toByteArray()));
        assertEquals(a, TelemetryFrame.read(in));
        assertEquals(b, TelemetryFrame.read(in));
        assertThrows(EOFException.class, () -> TelemetryFrame.read(in));
    }
}
