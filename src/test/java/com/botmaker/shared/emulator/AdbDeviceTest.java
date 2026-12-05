// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link AdbDevice}'s pure output parsers — {@code pm list packages} and the foreground-app
 * {@code dumpsys} scrape — exercised without a live ADB connection.
 */
class AdbDeviceTest {

    @Test
    void parsesPackageListDroppingThePackagePrefix() {
        String out = "package:com.foo.game\npackage:com.bar.app\n";
        assertEquals(List.of("com.foo.game", "com.bar.app"), AdbDevice.parsePackageList(out));
    }

    @Test
    void parsePackageListStripsTrailingPathAndDeDupes() {
        String out = "package:com.foo.game=/data/app/com.foo.game/base.apk\npackage:com.foo.game\n";
        assertEquals(List.of("com.foo.game"), AdbDevice.parsePackageList(out));
    }

    @Test
    void theInstalledVersionIsTheFirstVersionCodeAndNoneIsMinusOne() {
        String dumpsys = "Packages:\n  Package [com.foo.game] (1a2b):\n    versionCode=1203 minSdk=24 targetSdk=34\n"
                + "    versionName=1.2.3\n  Package [com.foo.game] (3c4d):\n    versionCode=1100 minSdk=24\n";
        assertEquals(1203, AdbDevice.parseVersionCode(dumpsys));
        assertEquals(-1, AdbDevice.parseVersionCode("Dexopt state:\n"));
        assertEquals(-1, AdbDevice.parseVersionCode(null));
    }

    @Test
    void parsePackageListEmptyOnBlank() {
        assertTrue(AdbDevice.parsePackageList("").isEmpty());
        assertTrue(AdbDevice.parsePackageList(null).isEmpty());
    }

    @Test
    void monkeyStoppedForWantOfKeysIsNoStart() {
        // Waydroid's whole stdout: the reason ("SYS_KEYS has no physical keys") went to stderr.
        assertFalse(AdbDevice.startedApp("  bash arg: -p\n  bash arg: com.foo.game\n  bash arg: -c\n"
                + "  bash arg: android.intent.category.LAUNCHER\n  bash arg: 1\n"));
        assertFalse(AdbDevice.startedApp("Events injected: 0"));
        assertTrue(AdbDevice.startedApp("Events injected: 1\n## Network stats: elapsed time=26ms"));
    }

    @Test
    void parsesForegroundPackageFromResumedActivity() {
        String dumpsys = "  mResumedActivity: ActivityRecord{1a2b3c u0 com.foo.game/.MainActivity t42}";
        assertEquals("com.foo.game", AdbDevice.parseForegroundPackage(dumpsys));
    }

    @Test
    void typedTextIsOneSingleQuotedShellWord() {
        assertEquals("'hello%sworld'", AdbDevice.inputTextArgument("hello world"));
        // Everything the device's sh would act on stays inside the quotes; a quote is closed, escaped, reopened.
        assertEquals("'a;b&c$(id)`x`'", AdbDevice.inputTextArgument("a;b&c$(id)`x`"));
        assertEquals("'it'\\''s'", AdbDevice.inputTextArgument("it's"));
    }

    @Test
    void typedTextKeepsOnlyWhatInputTextCanType() {
        assertEquals("'ab'", AdbDevice.inputTextArgument("a\nbé"));
        assertEquals("", AdbDevice.inputTextArgument("\n\t"));
        assertEquals("", AdbDevice.inputTextArgument(null));
    }

    @Test
    void focusedPackageReadsTheFocusedWindowThenTheFocusedApp() {
        assertEquals(Optional.of("com.android.permissioncontroller"), AdbDevice.parseFocusedPackage("""
                  mCurrentFocus=Window{9f8e u0 com.android.permissioncontroller/com.android.Grant}
                  mFocusedApp=ActivityRecord{3c4d u0 com.foo.game/.MainActivity t12}"""));
        assertEquals(Optional.of("com.foo.game"), AdbDevice.parseFocusedPackage("""
                  mCurrentFocus=Window{9f8e u0 PopupWindow:5a1}
                  mFocusedApp=ActivityRecord{3c4d u0 com.foo.game/.MainActivity t12}"""));
        assertEquals(Optional.empty(), AdbDevice.parseFocusedPackage("  mCurrentFocus=null\n  mFocusedApp=null"));
        assertEquals(Optional.empty(), AdbDevice.parseFocusedPackage(null));
    }

    /** A menu over the page has the focus, and the tree then holds only it (Waydroid's Settings search, 2026-11-25). */
    @Test
    void aWindowOverThePageIsOneThatNamesNoActivity() {
        assertEquals(Optional.of("PopupWindow:3d4a864"), AdbDevice.parseWindowOverPage("""
                  mCurrentFocus=Window{b7cecb2 u0 PopupWindow:3d4a864}
                  mFocusedApp=ActivityRecord{66bd1d7 u0 com.android.settings.intelligence/.search.SearchActivity} t17}"""));
        assertEquals(Optional.empty(), AdbDevice.parseWindowOverPage("""
                  mCurrentFocus=Window{9f8e u0 com.foo.game/com.foo.game.MainActivity}
                  mFocusedApp=ActivityRecord{3c4d u0 com.foo.game/.MainActivity t12}"""));
        assertEquals(Optional.empty(), AdbDevice.parseWindowOverPage("  mCurrentFocus=null\n  mFocusedApp=null"));
        assertEquals(Optional.empty(), AdbDevice.parseWindowOverPage(null));
    }

    @Test
    void onlyAFocusThatNamesNothingFallsBackToTheResumedActivity() {
        assertTrue(AdbDevice.noFocus("  mCurrentFocus=null\n  mFocusedApp=null"), "BlueStacks after a cold boot");
        assertTrue(AdbDevice.noFocus(""));
        assertFalse(AdbDevice.noFocus("  mCurrentFocus=Window{9f8e u0 StatusBar}\n  mFocusedApp=null"),
                "the status bar has the focus: nothing is read through it");
        assertFalse(AdbDevice.noFocus("  mCurrentFocus=null\n  mFocusedApp=ActivityRecord{3c4d u0 com.foo/.Main t12}"));
    }

    @Test
    void theHomeAppIsTheResolvedComponentsPackage() {
        assertEquals(Optional.of("com.ldmnq.launcher3"), AdbDevice.parseHomePackage("""
                priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true
                com.ldmnq.launcher3/com.android.launcher3.Launcher
                """));
        assertEquals(Optional.empty(), AdbDevice.parseHomePackage("No activity found"));
        assertEquals(Optional.empty(), AdbDevice.parseHomePackage("android/com.android.internal.app.ResolverActivity"),
                "two launchers and no default: Android's chooser");
        assertEquals(Optional.empty(), AdbDevice.parseHomePackage(null));
    }

    @Test
    void theLauncherComponentIsTheResolvedLineOfThePackage() {
        assertEquals(Optional.of("com.zjcs.android.us/com.joybox.overseas.activity.SdkFirstActivity"),
                AdbDevice.launcherComponent("""
                        priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=false
                        com.zjcs.android.us/com.joybox.overseas.activity.SdkFirstActivity
                        """, " com.zjcs.android.us "));
        assertEquals(Optional.empty(), AdbDevice.launcherComponent("No activity found", "com.zjcs.android.us"));
        assertEquals(Optional.empty(), AdbDevice.launcherComponent("com.zjcs.android.usx/.Main", "com.zjcs.android.us"));
        assertEquals(Optional.empty(), AdbDevice.launcherComponent(null, "com.zjcs.android.us"));
    }

    @Test
    void aComponentIsStartedAsTheLauncherIconStartsIt() {
        assertEquals("am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n a.b/.Main",
                AdbDevice.startComponent("a.b/.Main"));
    }

    @Test
    void foregroundPackageEmptyWhenAbsent() {
        assertEquals("", AdbDevice.parseForegroundPackage("nothing interesting here"));
        assertEquals("", AdbDevice.parseForegroundPackage(""));
    }

    @Test
    void clearingAFieldBeforeAndroid13GoesToItsEndThenDeletesPastWhatItHolds() {
        String command = AdbDevice.clearFieldCommand(AdbDevice.FIRST_KEY_COMBINATION_SDK - 1);
        assertTrue(command.startsWith("input keyevent 123 67 "), command);
        assertEquals(AdbDevice.CLEARED_CHARACTERS,
                List.of(command.split(" ")).stream().filter("67"::equals).count());
    }

    @Test
    void aTimedOutCommandIsNamedWithoutWhatItTypes() {
        assertEquals("input text", AdbDevice.commandName("input text 'hunter2'"));
        assertEquals("true", AdbDevice.commandName("true"));
    }

    @Test
    void clearingAFieldFromAndroid13SelectsAllThenDeletesOnce() {
        assertEquals("input keycombination 113 29 && input keyevent 67",
                AdbDevice.clearFieldCommand(AdbDevice.FIRST_KEY_COMBINATION_SDK));
    }

    @Test
    void theStatusBarIsAsTallAsItsFrameWhileShown() {
        assertEquals(63, AdbDevice.parseStatusBarHeight(
                "        InsetsSource type=ITYPE_STATUS_BAR frame=[0,0][1080,63] visible=true insetsRoundedCornerFrame=false"));
        assertEquals(0, AdbDevice.parseStatusBarHeight(
                "        InsetsSource type=ITYPE_STATUS_BAR frame=[0,0][1080,0] visible=false"), "Waydroid draws none");
        assertEquals(0, AdbDevice.parseStatusBarHeight(
                "InsetsSource type=statusBars frame=[0,0][1080,63] visible=false"), "hidden by a full-screen game");
        assertEquals(0, AdbDevice.parseStatusBarHeight(""));
    }
}
