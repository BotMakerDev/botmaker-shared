// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.platform;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DesktopNoticeTest {

    /** Linux replaces the notice shown last, by the id notify-send printed, and closes it over D-Bus. */
    @Test
    void linuxReplacesAndClosesTheLastNotice() {
        assertEquals(List.of("notify-send", "--app-name=BotMaker", "--urgency=critical", "--print-id", "--",
                "BotMaker", "tap 64"), DesktopNotice.showCommand(Os.LINUX, "tap 64", OptionalInt.empty()));
        assertEquals("-t &lt;b&gt; &amp; 64", DesktopNotice.showCommand(Os.LINUX, "-t <b> & 64", OptionalInt.empty())
                .getLast(), "a dash is no option, markup shows as written");
        assertTrue(DesktopNotice.showCommand(Os.LINUX, "tap 17", OptionalInt.of(12)).contains("--replace-id=12"));
        assertEquals(OptionalInt.of(12), DesktopNotice.id("12\n"));
        assertEquals(OptionalInt.empty(), DesktopNotice.id("no id"));
        assertEquals("12", DesktopNotice.closeCommand(Os.LINUX, OptionalInt.of(12)).getLast());
        assertEquals(List.of(), DesktopNotice.closeCommand(Os.LINUX, OptionalInt.empty()));
        assertEquals(List.of(), DesktopNotice.closeCommand(Os.MAC, OptionalInt.of(12)), "macOS takes none back");
    }

    /** Words reach macOS and Windows quoted, so a quote in them neither ends the string nor runs anything. */
    @Test
    void wordsAreQuotedForEachShell() {
        assertEquals("display notification \"say \\\"hi\\\"\" with title \"BotMaker\"",
                DesktopNotice.showCommand(Os.MAC, "say \"hi\"", OptionalInt.empty()).getLast());
        assertTrue(DesktopNotice.showCommand(Os.WINDOWS, "it's $env:x", OptionalInt.empty()).getLast()
                .contains("'it''s $env:x'"));
        assertEquals(List.of(), DesktopNotice.showCommand(Os.UNKNOWN, "x", OptionalInt.empty()));
    }

    /** A Linux host with no display and no session bus has no desktop to show a notice on. */
    @Test
    void aHeadlessLinuxHasNoDesktop() {
        assertFalse(DesktopNotice.hasDesktop(Os.LINUX, Map.of()));
        assertTrue(DesktopNotice.hasDesktop(Os.LINUX, Map.of(SessionEnv.WAYLAND_DISPLAY, "wayland-0")));
        assertFalse(DesktopNotice.hasDesktop(Os.UNKNOWN, Map.of()));
        assertFalse(DesktopNotice.hasDesktop(Os.MAC, Map.of("CI", "true")), "a build machine shows none");
        assertFalse(DesktopNotice.hasDesktop(Os.WINDOWS, Map.of(DesktopNotice.OFF, "1")));
    }
}
