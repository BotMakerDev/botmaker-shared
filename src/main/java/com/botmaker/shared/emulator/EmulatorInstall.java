// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import com.botmaker.shared.Diag;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Puts a game on an emulator instance or a phone: from Google Play, where the user presses Install inside Android,
 * or from an APK file on this computer, sent over ADB. Either way the instance is started first when it is stopped
 * ({@link EmulatorReadiness#bringUp}), and its app list is read again afterwards, so the game's card shows in the
 * game dialog under its name.
 *
 * <p>Blocking, and interruptible: a UI runs it off its own thread and interrupts it to stop waiting.
 */
public final class EmulatorInstall {

    /** Google Play's package: an instance without it has no store to open. */
    static final String PLAY_STORE = "com.android.vending";
    /** How long Play may go with no progress: the user pressing Install, or a download that stalled. */
    private static final Duration STORE_TIMEOUT = Duration.ofMinutes(15);
    private static final long STORE_POLL_MS = 3_000;

    private EmulatorInstall() {}

    /**
     * What an install did.
     *
     * @param ok          whether the app is on the instance now
     * @param packageName the app's package, or {@code null} when it was never known
     * @param name        what the app is called, its package when it says nothing else
     * @param message     a sentence a UI shows as it is
     */
    public record Result(boolean ok, String packageName, String name, String message) {

        static Result failed(String message) {
            return new Result(false, null, null, message);
        }
    }

    /**
     * Opens {@code packageName}'s page in Google Play on {@code instance} and waits for the user to install it
     * there: Play needs a signed-in Google account, which only the user can provide. Returns once
     * {@code pm list packages} lists it, or after fifteen minutes in which its install session made no progress.
     *
     * @param progress optional narration, called on the calling thread
     */
    public static Result fromStore(EmulatorInstance instance, String packageName, String name,
                                   Consumer<String> progress) {
        if (packageName == null || !PlayStoreSearch.PACKAGE.matcher(packageName).matches()) {
            return Result.failed("\"" + packageName + "\" isn't an Android package name.");
        }
        String shown = name == null || name.isBlank() ? packageName : name;
        Optional<EmulatorInstance> ready = EmulatorReadiness.bringUp(instance, progress);
        if (Thread.currentThread().isInterrupted()) return Result.failed("Stopped waiting for " + shown + ".");
        if (ready.isEmpty()) return Result.failed(EmulatorReadiness.notReady(instance));
        EmulatorInstance live = ready.get();
        try (AdbDevice device = AdbDevice.connect(live.adb())) {
            if (listed(device, packageName)) {
                return done(live, packageName, shown, shown + " is already on " + live.name() + ".");
            }
            if (!listed(device, PLAY_STORE)) {
                return Result.failed(live.name() + " has no Google Play. Install " + shown + " from an APK file "
                        + "instead, or on an instance that has Google Play.");
            }
            // A reference device keeps Play disabled so nothing updates behind its map: on only for this install.
            boolean frozen = AdbDevice.parsePackageList(device.shell("pm list packages -d " + PLAY_STORE))
                    .contains(PLAY_STORE);
            if (frozen) device.shell("pm enable " + PLAY_STORE);
            try {
                return throughPlay(device, live, packageName, shown, progress);
            } finally {
                if (frozen) refreeze(device, live);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.failed("Stopped waiting for " + shown + ".");
        } catch (RuntimeException e) {
            return Result.failed("Couldn't talk to " + live.name() + " over ADB: " + e.getMessage());
        }
    }

    /**
     * Play disabled again after an install turned it on. A failure is logged, never thrown: the install's own answer
     * stands, and the device's fingerprint names Play left on at its next check.
     */
    private static void refreeze(AdbDevice device, EmulatorInstance live) {
        try {
            device.shell("pm disable-user --user 0 " + PLAY_STORE);
        } catch (RuntimeException e) {
            Diag.log("[Emulator] Google Play could not be disabled again on " + live.name() + ": " + e.getMessage());
        }
    }

    /** Play opened at {@code packageName}'s page, then waited on until the app is installed or Play stops moving. */
    private static Result throughPlay(AdbDevice device, EmulatorInstance live, String packageName, String shown,
                                      Consumer<String> progress) throws InterruptedException {
        Diag.log("[Emulator] opening Google Play for " + packageName + " on " + live.name());
        String opened = device.shell(storeIntent(packageName));
        if (opened != null && opened.contains("Error")) {
            return Result.failed("Google Play on " + live.name() + " wouldn't open " + shown + ": " + opened.strip());
        }
        report(progress, "Google Play is open on " + live.name() + " at " + shown + ": press Install there (sign "
                + "in with a Google account first if it asks). Waiting for it to finish…");
        // Fifteen minutes with nothing moving, not in all: a game of several gigabytes takes longer to download,
        // and its install session's progress says Play is still at it (Sword x Staff, 3 GB, 2026-11-01).
        long deadline = System.currentTimeMillis() + STORE_TIMEOUT.toMillis();
        Optional<String> moved = Optional.empty();
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(STORE_POLL_MS);
            if (listed(device, packageName)) {
                return done(live, packageName, shown, shown + " is installed on " + live.name() + ".");
            }
            Optional<String> now = sessionProgress(device.shell(ACTIVE_SESSIONS), packageName);
            if (now.isPresent() && !now.equals(moved)) {
                deadline = System.currentTimeMillis() + STORE_TIMEOUT.toMillis();
                moved = now;
            }
        }
        return Result.failed(shown + " wasn't installed on " + live.name() + ": Google Play did nothing for "
                + STORE_TIMEOUT.toMinutes() + " minutes. Install it in Google Play, then pick it in the game dialog.");
    }

    /**
     * Whether {@code packageName} is installed, asked so that a failed question throws instead of answering no —
     * unlike {@link AdbDevice#isInstalled}: a dropped connection is not "no Google Play", nor fifteen minutes of
     * waiting for an app that already arrived.
     */
    private static boolean listed(AdbDevice device, String packageName) {
        return AdbDevice.parsePackageList(device.shell("pm list packages " + packageName)).contains(packageName);
    }

    /** The install sessions open now, and nothing else of {@code dumpsys package}'s thirty thousand lines. */
    public static final String ACTIVE_SESSIONS = "dumpsys package | sed -n '/^Active install sessions:/,"
            + "/^Finalized install sessions:/p'";

    /**
     * How far the open install session of {@code packageName} has got, as {@code dumpsys package} prints its
     * progress ({@code mClientProgress=0.42 … mProgress=0.4}), or empty when no session installs it. Only compared
     * with the last answer: a change is Play still downloading.
     */
    public static Optional<String> sessionProgress(String activeSessions, String packageName) {
        if (activeSessions == null) return Optional.empty();
        String needle = "appPackageName=" + packageName;
        for (String session : activeSessions.split("(?m)^\\s*Session \\d+:")) {
            if (!session.contains(needle + " ") && !session.contains(needle + "\n") && !session.endsWith(needle)) {
                continue;
            }
            Matcher progress = PROGRESS.matcher(session);
            StringBuilder said = new StringBuilder();
            while (progress.find()) said.append(progress.group()).append(' ');
            return Optional.of(said.toString().strip());
        }
        return Optional.empty();
    }

    private static final Pattern PROGRESS = Pattern.compile("m(?:Client)?Progress=[0-9.]+");

    /** The shell command that opens an app's page in Google Play. {@code packageName} is a checked package. */
    public static String storeIntent(String packageName) {
        return "am start -a android.intent.action.VIEW -d 'market://details?id=" + packageName + "' -p " + PLAY_STORE;
    }

    /**
     * Installs the app in {@code file} ({@code .apk}, {@code .xapk} or {@code .apks}) on {@code instance}, with its
     * {@code Android/obb} data when the archive carries some, replacing an older version.
     *
     * @param signer   the SHA-256 of the certificate the app must be signed with ({@link ApkSigner}), the one the
     *                 bot's map was made on; blank accepts any
     * @param progress optional narration, called on the calling thread
     */
    public static Result fromFile(EmulatorInstance instance, Path file, String signer, Consumer<String> progress) {
        ApkFile apk;
        try {
            apk = ApkFile.open(file);
        } catch (IOException e) {
            return Result.failed(e.getMessage());
        }
        try (apk) {
            Optional<String> wrongSigner = wrongSigner(apk, signer);
            if (wrongSigner.isPresent()) return Result.failed(wrongSigner.get());
            Optional<EmulatorInstance> ready = EmulatorReadiness.bringUp(instance, progress);
            if (Thread.currentThread().isInterrupted()) return Result.failed("Stopped before installing " + apk.display() + ".");
            if (ready.isEmpty()) return Result.failed(EmulatorReadiness.notReady(instance));
            EmulatorInstance live = ready.get();
            try (AdbDevice device = AdbDevice.connect(live.adb())) {
                List<String> deviceAbis = abis(device.shell("getprop ro.product.cpu.abilist"),
                        device.shell("getprop ro.product.cpu.abi"));
                if (!ApkFile.runsOn(apk.abis(), deviceAbis)) return Result.failed(wrongAbi(apk, live, deviceAbis));
                long installed = device.installedVersion(apk.packageName());
                if (apk.versionCode() > 0 && installed > apk.versionCode()) {
                    return Result.failed(apk.display() + " " + apk.version() + " is older than the version on "
                            + live.name() + " (" + installed + "): Android won't go back to it.");
                }
                report(progress, "Installing " + apk.display() + " (" + megabytes(apk.size()) + ") on " + live.name() + "…");
                Diag.log("[Emulator] installing " + apk.packageName() + " from " + file + " on " + live.name());
                device.install(apk.apks().stream().map(Path::toFile).toList());
                // Asked, not assumed: on an Android without `cmd`, dadb runs `pm install` and never reads its answer.
                if (!listed(device, apk.packageName())) {
                    return Result.failed("Android didn't install " + apk.display() + " on " + live.name()
                            + ": it isn't listed afterwards. The file may not be for this Android version or "
                            + "processor.");
                }
                for (ApkFile.Obb obb : apk.obbs()) {
                    report(progress, "Copying " + apk.display() + "'s game data to " + live.name() + "…");
                    device.pushData(obb.local().toFile(), obb.devicePath());
                }
                return done(live, apk.packageName(), apk.display(), apk.display() + " is installed on " + live.name() + ".");
            } catch (IOException | RuntimeException e) {
                return Result.failed("Android refused " + apk.display() + " on " + live.name() + ": " + reason(e));
            }
        }
    }

    /**
     * Why {@code apk} is refused for its signer, or empty: a blank {@code signer} accepts any; a set one refuses an
     * APK signed by another key, or one whose signer cannot be read. Pure.
     */
    public static Optional<String> wrongSigner(ApkFile apk, String signer) {
        if (signer == null || signer.isBlank() || signer.equalsIgnoreCase(apk.signer())) return Optional.empty();
        if (apk.signer().isEmpty()) {
            return Optional.of(apk.display() + " " + apk.version() + " carries no signature BotMaker can read, so it "
                    + "can't be checked against the game this bot was mapped on. Get it from Google Play instead.");
        }
        return Optional.of(apk.display() + " " + apk.version() + " is signed by another publisher than the game this "
                + "bot was mapped on: it is a repackaged or different app. Get it from Google Play instead.");
    }

    /** Why {@code apk} cannot run on {@code live}. Pure. */
    static String wrongAbi(ApkFile apk, EmulatorInstance live, List<String> deviceAbis) {
        return apk.display() + " " + apk.version() + " is built for " + String.join(", ", apk.abis()) + ", and "
                + live.name() + " runs " + String.join(", ", deviceAbis) + ". Get the build for "
                + deviceAbis.getFirst() + " instead.";
    }

    /**
     * What an instance says about one app, asked once it is up: what an update compares against.
     *
     * @param live             the running instance, or {@code null} when it couldn't be brought up
     * @param installedVersion the app's {@code versionCode} there, {@code -1} when it isn't installed
     * @param hasPlay          whether the instance has Google Play
     * @param abis             the processors it runs, best first ({@code x86_64}, {@code arm64-v8a}…; Waydroid's
     *                         ARM translation adds the ARM ones), empty when unknown
     * @param problem          why nothing was read, a sentence; blank when {@code live} is set
     */
    public record DeviceFacts(EmulatorInstance live, long installedVersion, boolean hasPlay, List<String> abis,
                              String problem) {

        public DeviceFacts {
            abis = List.copyOf(abis);
        }

        public boolean ok() {
            return live != null;
        }

        /** Its own processor, blank when unknown. */
        public String abi() {
            return abis.isEmpty() ? "" : abis.getFirst();
        }
    }

    /** {@code ro.product.cpu.abilist}'s ABIs, else the one {@code ro.product.cpu.abi}; each once. Pure. */
    static List<String> abis(String abilist, String abi) {
        String said = abilist == null || abilist.isBlank() ? (abi == null ? "" : abi) : abilist;
        return Arrays.stream(said.strip().split("\\s*,\\s*")).filter(one -> !one.isBlank()).distinct().toList();
    }

    /** The processors running {@code instance} runs apps for, best first; empty when it does not answer. */
    public static List<String> abis(EmulatorInstance instance) {
        try (AdbDevice device = AdbDevice.connect(instance.adb())) {
            return abis(device.shell("getprop ro.product.cpu.abilist"), device.shell("getprop ro.product.cpu.abi"));
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /** Starts {@code instance} when stopped and reads what it says about {@code packageName}. */
    public static DeviceFacts facts(EmulatorInstance instance, String packageName, Consumer<String> progress) {
        Optional<EmulatorInstance> ready = EmulatorReadiness.bringUp(instance, progress);
        if (ready.isEmpty()) return new DeviceFacts(null, -1, false, List.of(), EmulatorReadiness.notReady(instance));
        EmulatorInstance live = ready.get();
        try (AdbDevice device = AdbDevice.connect(live.adb())) {
            return new DeviceFacts(live, device.installedVersion(packageName), listed(device, PLAY_STORE),
                    abis(device.shell("getprop ro.product.cpu.abilist"), device.shell("getprop ro.product.cpu.abi")),
                    "");
        } catch (RuntimeException e) {
            return new DeviceFacts(null, -1, false, List.of(), "Couldn't talk to " + live.name() + " over ADB: "
                    + e.getMessage());
        }
    }

    /**
     * Opens {@code packageName}'s Google Play page on a running instance and returns at once: for an update, which
     * the user presses there. Says why when it can't.
     */
    public static Result openStorePage(EmulatorInstance live, String packageName, String name) {
        if (packageName == null || !PlayStoreSearch.PACKAGE.matcher(packageName).matches()) {
            return Result.failed("\"" + packageName + "\" isn't an Android package name.");
        }
        String shown = name == null || name.isBlank() ? packageName : name;
        try (AdbDevice device = AdbDevice.connect(live.adb())) {
            String opened = device.shell(storeIntent(packageName));
            if (opened != null && opened.contains("Error")) {
                return Result.failed("Google Play on " + live.name() + " wouldn't open " + shown + ": " + opened.strip());
            }
            return new Result(true, packageName, shown, "Google Play is open on " + live.name() + " at " + shown
                    + ": press Update there (Play shows Open instead when it is up to date).");
        } catch (RuntimeException e) {
            return Result.failed("Couldn't talk to " + live.name() + " over ADB: " + e.getMessage());
        }
    }

    /** The install's message without dadb's wrapping, which repeats the command. */
    private static String reason(Exception e) {
        String message = e.getMessage() == null ? e.toString() : e.getMessage();
        return message.strip();
    }

    /** An install done elsewhere ({@code PlayAppInstall}): the instance's apps read again, as {@link #done} does. */
    public static Result installed(EmulatorInstance live, String packageName, String message) {
        return done(live, packageName, packageName, message);
    }

    /** Reads the instance's apps again, so the new one is in the cache with its name and icon, and says it's done. */
    private static Result done(EmulatorInstance live, String packageName, String name, String message) {
        EmulatorAppCache cache = EmulatorAppCache.shared();
        EmulatorProbe.refresh(live, cache);
        String named = cache.packages(live).stream().filter(app -> app.packageName().equals(packageName))
                .map(EmulatorProbe.InstalledApp::display).findFirst().orElse(name);
        return new Result(true, packageName, named, message);
    }

    private static String megabytes(long bytes) {
        return Math.max(1, Math.round(bytes / 1_048_576.0)) + " MB";
    }

    private static void report(Consumer<String> progress, String message) {
        if (progress != null) progress.accept(message);
    }
}
