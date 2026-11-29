// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.platform;

import com.botmaker.shared.Spawn;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Desktop notifications that a host shows, replaces and takes back, one per key: what each run waits on its user for
 * ("Approve the sign-in on your phone: 64", 2026-11-28; one per run since 2026-11-29). Linux asks {@code notify-send},
 * which replaces a key's last and is closed over D-Bus; macOS {@code osascript}; Windows a tray balloon through
 * PowerShell. Neither of those two can take one back, so there the next words simply follow. Each is run on a thread of its own, never the caller's, and a host with no
 * desktop (no session bus, no display, {@code CI} or {@link #OFF} set) shows nothing.
 */
public final class DesktopNotice {

    /** What every notice is titled. */
    public static final String TITLE = "BotMaker";

    /** An environment variable that, set to anything, shows no notice (a test run, a build machine). */
    public static final String OFF = "BOTMAKER_NO_NOTICE";

    /**
     * How long a Windows balloon stays: its tray icon goes with the process that shows it, so the process waits this
     * long and takes its icon away; the next words wait behind it. Best effort, as the balloon is.
     */
    private static final Duration WINDOWS_SHOWN = Duration.ofSeconds(10);
    private static final Duration WAIT = WINDOWS_SHOWN.plusSeconds(5);

    private final Os os;
    private final boolean hasDesktop;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "desktop-notice");
        thread.setDaemon(true);
        return thread;
    });
    /** The id of the notice each key shows, on Linux; touched only on {@link #worker}. */
    private final Map<String, OptionalInt> shown = new HashMap<>();

    private DesktopNotice(Os os, boolean hasDesktop) {
        this.os = os;
        this.hasDesktop = hasDesktop;
    }

    /** The notice of this computer's desktop; one that shows nothing when it has none. */
    public static DesktopNotice ofThisDesktop() {
        return new DesktopNotice(Os.current(), hasDesktop(Os.current(), System.getenv()));
    }

    /** Whether {@code os} under {@code env} has a desktop a notice shows on: Linux needs a display or a session bus. */
    static boolean hasDesktop(Os os, Map<String, String> env) {
        if (has(env, OFF) || has(env, "CI")) return false;
        return switch (os) {
            case LINUX -> has(env, SessionEnv.DBUS_SESSION_BUS_ADDRESS) || has(env, SessionEnv.WAYLAND_DISPLAY)
                    || has(env, SessionEnv.DISPLAY);
            case MAC, WINDOWS -> true;
            case UNKNOWN -> false;
        };
    }

    /**
     * Shows {@code words} as {@code key}'s notice, in place of the one it showed last; blank takes it back. Each key
     * (a run's id) keeps a notice of its own, so two runs never replace each other's (2026-11-29). {@code icon} is a
     * picture file shown beside the words where the desktop can (Linux), or null.
     */
    public void show(String key, String words, Path icon) {
        if (!hasDesktop || key == null) return;
        String said = words == null ? "" : words.strip();
        worker.execute(() -> {
            if (said.isEmpty()) takeBack(key);
            else open(key, said, icon);
        });
    }

    /** Takes back {@code key}'s notice, if it shows one. */
    public void close(String key) {
        show(key, "", null);
    }

    private void open(String key, String words, Path icon) {
        try {
            Spawn.Completed done = Spawn.run(WAIT, showCommand(os, words, shown.getOrDefault(key,
                    OptionalInt.empty()), icon));
            if (os == Os.LINUX && done.ok()) shown.put(key, id(done.output()));
        } catch (IOException | InterruptedException | RuntimeException unshown) {
            // A desktop that shows no notice loses nothing else: the run's row and the trace still say it.
            if (unshown instanceof InterruptedException) Thread.currentThread().interrupt();
        }
    }

    private void takeBack(String key) {
        OptionalInt last = shown.remove(key);
        if (last == null) return;
        List<String> command = closeCommand(os, last);
        if (command.isEmpty()) return;
        try {
            Spawn.run(WAIT, command);
        } catch (IOException | InterruptedException | RuntimeException unclosed) {
            if (unclosed instanceof InterruptedException) Thread.currentThread().interrupt();
        }
    }

    /**
     * The command that shows {@code words} on {@code os}, replacing the notice {@code replaces} where it can, with
     * {@code icon} (a picture file, or null) where the desktop shows one.
     */
    static List<String> showCommand(Os os, String words, OptionalInt replaces, Path icon) {
        return switch (os) {
            case LINUX -> {
                List<String> command = new ArrayList<>(List.of("notify-send", "--app-name=" + TITLE,
                        "--urgency=critical", "--print-id"));
                replaces.ifPresent(id -> command.add("--replace-id=" + id));
                if (icon != null) command.add("--icon=" + icon.toAbsolutePath());
                // Words that start with a dash are no option; the body is markup, so its own <, > and & are escaped.
                command.add("--");
                command.add(TITLE);
                command.add(markupText(words));
                yield command;
            }
            case MAC -> List.of("osascript", "-e", "display notification " + appleString(words) + " with title "
                    + appleString(TITLE));
            case WINDOWS -> List.of("powershell", "-NoProfile", "-NonInteractive", "-Command",
                    "Add-Type -AssemblyName System.Windows.Forms; $n = New-Object System.Windows.Forms.NotifyIcon; "
                            + "$n.Icon = [System.Drawing.SystemIcons]::Information; "
                            + "try { $n.Visible = $true; $n.ShowBalloonTip(30000, " + psString(TITLE) + ", "
                            + psString(words) + ", 'Info'); Start-Sleep -Seconds " + WINDOWS_SHOWN.toSeconds()
                            + " } finally { $n.Dispose() }");
            case UNKNOWN -> List.of();
        };
    }

    /** The command that takes back the notice {@code id} on {@code os}; empty where none can be. */
    static List<String> closeCommand(Os os, OptionalInt id) {
        if (os != Os.LINUX || id.isEmpty()) return List.of();
        return List.of("gdbus", "call", "--session", "--dest", "org.freedesktop.Notifications", "--object-path",
                "/org/freedesktop/Notifications", "--method", "org.freedesktop.Notifications.CloseNotification",
                Integer.toString(id.getAsInt()));
    }

    /** The id {@code notify-send --print-id} printed; empty when it printed none. */
    static OptionalInt id(String printed) {
        String line = printed == null ? "" : printed.strip();
        return line.matches("\\d{1,9}") ? OptionalInt.of(Integer.parseInt(line)) : OptionalInt.empty();
    }

    /** {@code text} as the body markup a freedesktop notification reads, so it shows as written. */
    static String markupText(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** {@code text} as an AppleScript string. */
    static String appleString(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /** {@code text} as a PowerShell single-quoted string, in which nothing is expanded. */
    static String psString(String text) {
        return "'" + text.replace("'", "''") + "'";
    }

    private static boolean has(Map<String, String> env, String name) {
        String value = env.get(name);
        return value != null && !value.isBlank();
    }
}
