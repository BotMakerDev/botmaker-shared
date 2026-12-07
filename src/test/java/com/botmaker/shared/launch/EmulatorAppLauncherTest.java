// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.launch;

import com.botmaker.shared.emulator.AndroidDoor;
import com.botmaker.shared.emulator.AndroidPage;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Starting an app over ADB, against a fake device: what it asks, and what it answers the user. */
class EmulatorAppLauncherTest {

    private static final String PKG = "com.zjcs.android.us";
    private static final String STARTED = "Events injected: 1\n";

    /** A device answering each shell command by {@code shell}, its foreground app {@code foreground}. */
    private record Fake(Function<String, String> answers, String foreground, List<String> asked)
            implements EmulatorAppLauncher.AppDevice {

        Fake(Function<String, String> answers, String foreground) {
            this(answers, foreground, new ArrayList<>());
        }

        @Override
        public String shell(String command) {
            asked.add(command);
            return answers.apply(command);
        }

        @Override
        public String currentApp() {
            return foreground;
        }
    }

    private static Function<String, String> packages(String list, String monkey) {
        return command -> command.equals("pm list packages") ? list
                : command.startsWith("monkey ") ? monkey : "";
    }

    @Test
    void anAppMissingFromTheInstanceIsSaidAndNothingIsStarted() {
        Fake device = new Fake(packages("package:com.android.settings\npackage:com.zjcs.android.us.helper\n", STARTED),
                "");

        EmulatorAppLauncher.Outcome outcome = EmulatorAppLauncher.startOverAdb(device, PKG, "LDPlayer");

        assertFalse(outcome.ok());
        assertEquals(PKG + " isn't installed on LDPlayer. Install it from the game's Install… button, then launch "
                + "again.", outcome.message());
        assertEquals(List.of("pm list packages"), device.asked());
    }

    @Test
    void anInstalledAppIsStartedByItsLauncherActivityNeverByMonkey() {
        String component = PKG + "/com.joybox.overseas.activity.SdkFirstActivity";
        Fake device = new Fake(command -> command.equals("pm list packages") ? "package:" + PKG
                : command.startsWith("cmd package resolve-activity") ? "priority=0 preferredOrder=0\n" + component
                : command.startsWith("monkey ") ? STARTED : "", PKG);

        EmulatorAppLauncher.Outcome outcome = EmulatorAppLauncher.startOverAdb(device, " " + PKG + " ", "MEmu");

        assertTrue(outcome.ok());
        assertEquals("Started " + PKG + " on MEmu.", outcome.message());
        // monkey turns Android's auto-rotate back on, which a reference device pins off (2026-12-07)
        assertTrue(device.asked().stream().noneMatch(command -> command.startsWith("monkey ")), device.asked().toString());
        assertTrue(device.asked().contains("am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "
                + component), device.asked().toString());
    }

    @Test
    void monkeyStartsAnAppWhoseResolvedActivityAndroidRefuses() {
        String component = PKG + "/.Gone";
        Fake device = new Fake(command -> command.equals("pm list packages") ? "package:" + PKG
                : command.startsWith("cmd package resolve-activity") ? component
                : command.startsWith("am start") ? "Error type 3\nError: Activity class {" + component + "} does not exist."
                : command.startsWith("monkey ") ? STARTED : "", PKG);

        assertTrue(EmulatorAppLauncher.startOverAdb(device, PKG, "MEmu").ok());
        assertTrue(device.asked().contains("monkey -p " + PKG + " -c android.intent.category.LAUNCHER 1"));
    }

    @Test
    void monkeyStartsAnAppOnlyWhenNoLauncherActivityResolves() {
        Fake device = new Fake(packages("package:com.android.settings\npackage:" + PKG + "\n", STARTED), PKG);

        EmulatorAppLauncher.Outcome outcome = EmulatorAppLauncher.startOverAdb(device, PKG, "MEmu");

        assertTrue(outcome.ok());
        assertTrue(device.asked().contains("monkey -p " + PKG + " -c android.intent.category.LAUNCHER 1"));
    }

    @Test
    void aPackageListThatSaysNothingDoesNotStopTheStart() {
        Fake device = new Fake(packages("", STARTED), PKG);

        assertTrue(EmulatorAppLauncher.startOverAdb(device, PKG, "MuMu").ok());
    }

    @Test
    void anAppNoLauncherActivityStartsIsRefusedNotInstalled() {
        Fake device = new Fake(packages("package:" + PKG, "args: [-p, " + PKG + "]"), "");

        EmulatorAppLauncher.Outcome outcome = EmulatorAppLauncher.startOverAdb(device, PKG, "BlueStacks");

        assertFalse(outcome.ok());
        assertTrue(outcome.message().startsWith("Android refused to start " + PKG + " on BlueStacks"),
                outcome.message());
        assertTrue(device.asked().contains("cmd package resolve-activity --brief " + PKG));
    }

    @Test
    void aPageIsOpenedByItsIntentAndSeenInFront() {
        String gms = "com.google.android.gms";
        Fake device = new Fake(command -> command.equals("pm list packages") ? "package:" + gms
                : "Status: ok\nActivity: " + gms + "/.auth.uiflows.minutemaid.MinuteMaidActivity\n", gms);

        EmulatorAppLauncher.Outcome outcome = EmulatorAppLauncher.startPageOverAdb(device, gms,
                new AndroidPage.Door(AndroidDoor.GOOGLE_SIGN_IN), "Waydroid");

        assertTrue(outcome.ok(), outcome.message());
        assertEquals("am start -W -a android.settings.ADD_ACCOUNT_SETTINGS --esa account_types com.google",
                device.asked().get(1));
        assertFalse(device.asked().stream().anyMatch(command -> command.contains("force-stop")
                || command.startsWith("monkey")));
    }

    @Test
    void aPageAndroidRefusesIsSaid() {
        Fake device = new Fake(command -> command.equals("pm list packages") ? "package:com.android.settings"
                : "Error: Activity class {com.android.settings/.Gone} does not exist.", "");

        EmulatorAppLauncher.Outcome outcome = EmulatorAppLauncher.startPageOverAdb(device, "com.android.settings",
                new AndroidPage.Activity("com.android.settings/.Gone"), "Waydroid");

        assertFalse(outcome.ok());
        assertTrue(outcome.message().endsWith("Error: Activity class {com.android.settings/.Gone} does not exist."),
                outcome.message());
    }

    @Test
    void thePackageListIsReadExactly() {
        assertEquals(Boolean.TRUE, EmulatorAppLauncher.installed("package:a.b\r\npackage:" + PKG + "\r\n", PKG));
        assertEquals(Boolean.FALSE, EmulatorAppLauncher.installed("package:" + PKG + ".beta\n", PKG));
        assertNull(EmulatorAppLauncher.installed("", PKG));
        assertNull(EmulatorAppLauncher.installed(null, PKG));
        assertNull(EmulatorAppLauncher.installed("Error: couldn't reach the package manager", PKG));
    }
}
