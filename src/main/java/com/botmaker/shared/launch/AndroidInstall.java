// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.launch;

import com.botmaker.shared.Diag;
import com.botmaker.shared.emulator.ApkDownload;
import com.botmaker.shared.emulator.ApkFile;
import com.botmaker.shared.emulator.ApkLibrary;
import com.botmaker.shared.emulator.EmulatorInstall;
import com.botmaker.shared.emulator.EmulatorInstance;
import com.botmaker.shared.emulator.EmulatorInstances;
import com.botmaker.shared.emulator.GoogleAccount;
import com.botmaker.shared.emulator.PlayDownload;
import com.botmaker.shared.emulator.google.PlayAppInstall;
import com.botmaker.shared.emulator.reference.Layers;
import com.botmaker.shared.emulator.reference.ReferenceDevice;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * An Android game on an emulator instance or a phone ({@code emu-app:<package>@<instance>}). Where its file comes
 * from, first that answers (2026-11-01, the user's order; the Play app moved last on 2026-11-10, and first for an install
 * on 2026-11-13: BotMaker presses Install on a signed-in instance, {@link PlayAppInstall}; an update keeps this order):
 *
 * <ol>
 *   <li>the {@link ApkLibrary}, when it holds a version newer than the one installed;</li>
 *   <li>Google Play's own files through goopdl ({@link PlayDownload}): no Play app, Aurora's anonymous accounts, then
 *   the Google account signed in to BotMaker ({@link GoogleAccount}) when there is one;</li>
 *   <li>APKPure through apkeep ({@link ApkDownload}), only once the user accepted APKPure's risk;</li>
 *   <li>Google Play on the instance, when it has it: signed in, BotMaker presses Install itself
 *   ({@link PlayAppInstall}, never a price, Buy or Pre-register, which go on to the store page); else the user presses
 *   Install or Update there;</li>
 *   <li>a store page opened in the browser, the file picked up from Downloads when it lands there.</li>
 * </ol>
 *
 * <p>Each result says which of these served it ({@link Source}). A file the user names goes in through
 * {@link #fromFile}.
 *
 * <p>{@code signer}, when set, is the SHA-256 of the certificate the game must be signed with (2026-12-11): every file
 * installed is checked against it ({@link EmulatorInstall#fromFile}), whichever source gave it. Google Play's app
 * installs only what Play signed.
 */
public record AndroidInstall(LaunchSpec spec, boolean apkPureAcknowledged, ApkLibrary library, String signer)
        implements GameInstall {

    /** Where an Android game's file came from, said at the end of a result. */
    public enum Source {
        LIBRARY("BotMaker's APK library"),
        GOOGLE_PLAY_FILES("Google Play's files, through goopdl"),
        PLAY_APP("Google Play on the emulator"),
        APKPURE("APKPure, through apkeep"),
        STORE_PAGE("the file you downloaded from a store page"),
        FILE("the file you named");

        private final String displayName;

        Source(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }

        /** {@code message} ending with where it came from. */
        String said(String message) {
            String body = message == null ? "" : message.strip();
            return (body.isEmpty() || body.matches(".*[.!?]$") ? body : body + ".") + " From " + displayName + ".";
        }
    }

    /** How long a store page waits for the user's download to land in Downloads. */
    private static final Duration PAGE_TIMEOUT = Duration.ofMinutes(15);
    private static final Duration PAGE_POLL = Duration.ofSeconds(3);

    public AndroidInstall {
        signer = signer == null ? "" : signer.strip();
    }

    AndroidInstall(LaunchSpec spec, boolean apkPureAcknowledged) {
        this(spec, apkPureAcknowledged, ApkLibrary.shared());
    }

    /** Any signer accepted. */
    public AndroidInstall(LaunchSpec spec, boolean apkPureAcknowledged, ApkLibrary library) {
        this(spec, apkPureAcknowledged, library, "");
    }

    /** This install, accepting only files signed by {@code sha256} or a key rotated from it; blank accepts any. */
    public AndroidInstall signedBy(String sha256) {
        return new AndroidInstall(spec, apkPureAcknowledged, library, sha256);
    }

    @Override
    public Result install(Consumer<String> progress) {
        // A reference that keeps the game's layer has it: asked of its folder, with no boot.
        return onDevice(progress, layer -> new Result(Outcome.UP_TO_DATE, name() + " is already on the reference "
                        + "device, as " + layer + "."),
                device -> device.facts().installedVersion() >= 0
                        ? new Result(Outcome.UP_TO_DATE, name() + " is already on " + device.live().name() + ".")
                        : obtainAndInstall(device, progress, Outcome.INSTALLED));
    }

    @Override
    public Result update(Consumer<String> progress) {
        return onDevice(progress, null, device -> update(device, progress, true));
    }

    /**
     * {@link #update} with nobody to press anything (2026-12-11, a run's update before it starts): from the library,
     * Google Play's files or APKPure when acknowledged, never the Play app or a store page, which wait on the user.
     * A game not installed is left alone.
     */
    public Result updateUnattended(Consumer<String> progress) {
        return onDevice(progress, null, device -> update(device, progress, false));
    }

    private Result update(Device device, Consumer<String> progress, boolean attended) {
        long installed = device.facts().installedVersion();
        if (installed < 0 && !attended) {
            return new Result(Outcome.FAILED, name() + " is not on " + device.live().name() + ": nothing to update.");
        }
        if (installed < 0) return obtainAndInstall(device, progress, Outcome.INSTALLED);
        Optional<ApkLibrary.Entry> kept = library.newest(pkg(), device.facts().abis())
                .filter(entry -> entry.newerThan(installed)).filter(this::signedRight);
        if (kept.isPresent()) return install(device, kept.get().file(), progress, Outcome.UPDATED, Source.LIBRARY);
        // Asked before a download: a whole game is gigabytes, too much to learn it is the one installed.
        OptionalLong newest = PlayDownload.newestVersion(pkg(), device.facts().abis(), progress);
        if (Thread.currentThread().isInterrupted()) return stopped();
        if (newest.isPresent() && newest.getAsLong() <= installed) {
            return new Result(Outcome.UP_TO_DATE, Source.GOOGLE_PLAY_FILES.said(name() + " is up to date on "
                    + device.live().name() + " (Google Play's newest is " + newest.getAsLong() + ")"));
        }
        if (newest.isPresent()) {
            ApkDownload.Result fromPlay = PlayDownload.fetch(pkg(), device.facts().abis(), library, progress);
            if (Thread.currentThread().isInterrupted()) return stopped();
            if (fromPlay.ok() && fromPlay.entry().orElseThrow().newerThan(installed)) {
                return install(device, fromPlay.entry().orElseThrow().file(), progress, Outcome.UPDATED,
                        Source.GOOGLE_PLAY_FILES);
            }
            report(progress, fromPlay.message());
        }
        if (apkPureAcknowledged) {
            ApkDownload.Result fetched = ApkDownload.fetch(pkg(), device.facts().abis(), true, library, progress);
            if (Thread.currentThread().isInterrupted()) return stopped();
            if (fetched.ok()) {
                ApkLibrary.Entry entry = fetched.entry().orElseThrow();
                if (entry.newerThan(installed)) {
                    return install(device, entry.file(), progress, Outcome.UPDATED, Source.APKPURE);
                }
                // APKPure lags Play: up to date only when Play said nothing newer.
                if (newest.isEmpty()) {
                    return new Result(Outcome.UP_TO_DATE, Source.APKPURE.said(name() + " is up to date on "
                            + device.live().name() + " (APKPure's newest is " + entry.version() + ")"));
                }
                report(progress, "APKPure's newest " + name() + " is " + entry.version() + ", older than Google "
                        + "Play's " + newest.getAsLong() + ".");
            } else {
                report(progress, fetched.message());
            }
        }
        if (!attended) {
            return new Result(Outcome.FAILED, newest.isPresent()
                    ? "Google Play's newest " + name() + " (" + newest.getAsLong() + ") could not be fetched."
                    : "Google Play did not say whether a newer " + name() + " exists.");
        }
        if (device.facts().hasPlay()) {
            return result(EmulatorInstall.openStorePage(device.live(), pkg(), name()), Outcome.WAITING_FOR_USER,
                    Source.PLAY_APP);
        }
        return fromPage(device, progress, Outcome.UPDATED);
    }

    /**
     * Adds {@code file}, which the user named, to the library and installs it: another game's file is refused and not
     * kept, an older version than the installed one refused, the same version reinstalled.
     */
    public Result fromFile(Path file, Consumer<String> progress) {
        ApkLibrary.Entry entry;
        try {
            // Read before it is kept: another game's file never enters the library, where a later install of that
            // game would take it ahead of Play and APKPure.
            try (ApkFile apk = ApkFile.open(file)) {
                if (!pkg().equals(apk.packageName())) {
                    return new Result(Outcome.FAILED, file.getFileName() + " is " + apk.packageName() + ", not "
                            + pkg() + ".");
                }
                // A file from another signer never enters the library either: it would be picked ahead of Play's.
                Optional<String> wrong = EmulatorInstall.wrongSigner(apk, signer);
                if (wrong.isPresent()) return new Result(Outcome.FAILED, wrong.get());
            }
            entry = library.add(file);
        } catch (IOException e) {
            return new Result(Outcome.FAILED, e.getMessage());
        }
        return onDevice(progress, null, device -> install(device, entry.file(), progress,
                device.facts().installedVersion() >= 0 ? Outcome.UPDATED : Outcome.INSTALLED, Source.FILE));
    }

    @Override
    public String source() {
        String play = GoogleAccount.signedIn().isPresent() ? "Google Play's files (goopdl, then your Google account)"
                : "Google Play's files (goopdl)";
        return "the APK library, " + play + (apkPureAcknowledged ? ", APKPure (apkeep)" : "")
                + ", the Play app or a store page";
    }

    /**
     * The first way in that answers: the Play app when the instance has one (BotMaker presses Install only on a
     * signed-in, unpriced page), then the library, goopdl and apkeep; then the Play app again for the user to press, or
     * a store page.
     */
    private Result obtainAndInstall(Device device, Consumer<String> progress, Outcome outcome) {
        // A signed-in instance installs through its own Play app first (2026-11-13, the user's call): Play's own
        // build for the instance, kept up to date by Play. Anything short of installed goes on down the list.
        PlayAppInstall.Result pressed = null;
        if (device.facts().hasPlay()) {
            pressed = PlayAppInstall.run(device.live(), pkg(), progress);
            if (Thread.currentThread().isInterrupted()) return stopped();
            if (pressed.outcome() == PlayAppInstall.Outcome.INSTALLED) {
                return result(EmulatorInstall.installed(device.live(), pkg(), pressed.message()), outcome,
                        Source.PLAY_APP);
            }
            report(progress, pressed.message());
        }
        Optional<ApkLibrary.Entry> kept = library.newest(pkg(), device.facts().abis()).filter(this::signedRight);
        if (kept.isPresent()) return install(device, kept.get().file(), progress, outcome, Source.LIBRARY);
        ApkDownload.Result fromPlay = PlayDownload.fetch(pkg(), device.facts().abis(), library, progress);
        if (Thread.currentThread().isInterrupted()) return stopped();
        if (fromPlay.ok()) {
            return install(device, fromPlay.entry().orElseThrow().file(), progress, outcome, Source.GOOGLE_PLAY_FILES);
        }
        report(progress, fromPlay.message());
        if (apkPureAcknowledged) {
            ApkDownload.Result fetched = ApkDownload.fetch(pkg(), device.facts().abis(), true, library, progress);
            if (Thread.currentThread().isInterrupted()) return stopped();
            if (fetched.ok()) {
                return install(device, fetched.entry().orElseThrow().file(), progress, outcome, Source.APKPURE);
            }
            report(progress, fetched.message());
        }
        if (pressed != null) {
            switch (pressed.outcome()) {
                // not signed in, or a screen BotMaker can't read: the user presses Install there
                case NOT_SIGNED_IN, YOURS -> {
                    return result(EmulatorInstall.fromStore(device.live(), pkg(), name(), progress), outcome,
                            Source.PLAY_APP);
                }
                // never pressed, or Play wouldn't open: a store page lets the user decide
                default -> {
                    return fromPage(device, progress, outcome);
                }
            }
        }
        if (!apkPureAcknowledged) {
            report(progress, device.live().name() + " has no Google Play, and downloading from APKPure isn't allowed.");
        }
        return fromPage(device, progress, outcome);
    }

    /**
     * Opens the game's store page, waits for its file to land in Downloads, and installs it. The user picks the
     * version there, as in ReVanced Manager.
     */
    private Result fromPage(Device device, Consumer<String> progress, Outcome outcome) {
        Instant start = Instant.now().minusSeconds(2);
        String page = ApkDownload.pages(pkg()).getFirst();
        if (!UriLauncher.open(page)) {
            return new Result(Outcome.NO_STORE, "No way to get " + name() + " from here: download its .apk or .xapk "
                    + "(" + String.join(" or ", ApkDownload.pages(pkg())) + "), then install it from the file.");
        }
        Path downloads = ApkLibrary.downloadsFolder();
        report(progress, "The store page for " + name() + " is open in your browser: download its .apk or .xapk. "
                + "BotMaker picks it up from " + downloads + ".");
        long deadline = System.nanoTime() + PAGE_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            Optional<Path> file = ApkLibrary.downloaded(downloads, pkg(), start);
            if (file.isPresent()) {
                try {
                    ApkLibrary.Entry entry = library.add(file.get());
                    long installed = device.facts().installedVersion();
                    if (installed >= 0 && !entry.newerThan(installed)) {
                        return new Result(Outcome.UP_TO_DATE, "The file you downloaded is " + name() + " "
                                + entry.version() + ", no newer than the one on " + device.live().name() + ".");
                    }
                    return install(device, entry.file(), progress, outcome, Source.STORE_PAGE);
                } catch (IOException e) {
                    return new Result(Outcome.FAILED, e.getMessage());
                }
            }
            try {
                Thread.sleep(PAGE_POLL.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return new Result(Outcome.WAITING_FOR_USER, "No " + name() + " file reached " + downloads + ". Once you have "
                + "it, install it from the file.");
    }

    /**
     * Whether a kept file is signed by {@link #signer}, any when it is blank: a kept file from another signer is passed
     * over, so the sources after the library still give the genuine game.
     */
    private boolean signedRight(ApkLibrary.Entry entry) {
        if (ApkFile.signedBy(entry.file(), signer)) return true;
        Diag.log("[Emulator] passed over " + entry.file() + ": not signed by the game's publisher");
        return false;
    }

    /** Installs {@code file}, which the library keeps from being deleted meanwhile. */
    private Result install(Device device, Path file, Consumer<String> progress, Outcome outcome, Source source) {
        try (ApkLibrary.Lease reading = ApkLibrary.installing(file)) {
            return result(EmulatorInstall.fromFile(device.live(), file, signer, progress), outcome, source);
        }
    }

    /** The install's answer; one that worked ends with where the game came from. */
    private static Result result(EmulatorInstall.Result done, Outcome outcome, Source source) {
        return done.ok() ? new Result(outcome, source.said(done.message()))
                : new Result(Outcome.FAILED, done.message());
    }

    private Result stopped() {
        return new Result(Outcome.FAILED, "Stopped getting " + name() + ".");
    }

    /** The instance, up, and what it says of the game; or why not. */
    private record Device(EmulatorInstance live, EmulatorInstall.DeviceFacts facts, Result problem) {}

    /**
     * {@code work} done on the target's instance, up. On a reference device it is done on a writable boot of it and
     * kept as a game layer ({@link Layers#game}, 2026-12-06): a read-only copy forgets what is installed on it. There
     * {@code layered}, when given, answers for a game whose layer this PC keeps, before any boot; and a copy that runs
     * is refused at once, since the writable boot would wait for it ({@link Layers#refusal}).
     */
    private Result onDevice(Consumer<String> progress, Function<String, Result> layered,
                            Function<Device, Result> work) {
        Optional<EmulatorInstance> instance = EmulatorInstances.forApp(spec.emulatorInstance());
        if (instance.isEmpty()) {
            return new Result(Outcome.FAILED, spec.emulatorInstance() == null
                    ? "Pick the emulator or phone to install it on: this computer has none, or several."
                    : "No emulator or phone named \"" + spec.emulatorInstance() + "\" is on this computer.");
        }
        Optional<ReferenceDevice> reference = Layers.referenceOf(instance.get());
        if (reference.isEmpty()) {
            Device device = device(instance.get(), progress);
            return device.problem() != null ? device.problem() : work.apply(device);
        }
        if (layered != null) {
            Optional<String> kept = Layers.newestGame(reference.get(), pkg());
            if (kept.isPresent()) return layered.apply(kept.get());
        }
        Optional<String> refused = Layers.refusal(instance.get());
        if (refused.isPresent()) return new Result(Outcome.FAILED, refused.get());
        Result[] done = new Result[1];
        Layers.Outcome layer = Layers.game(reference.get(), pkg(), writable -> {
            Device device = device(writable, progress);
            done[0] = device.problem() != null ? device.problem() : work.apply(device);
            return done[0].outcome() == Outcome.INSTALLED || done[0].outcome() == Outcome.UPDATED;
        }, progress == null ? line -> {} : progress);
        return switch (layer) {
            case Layers.Saved saved -> new Result(done[0].outcome(), done[0].message()
                    + " The reference device keeps it as " + saved.snapshot() + ".");
            // The writable boot ends with the install: nobody is left to press anything on it.
            case Layers.Unchanged unchanged -> done[0].outcome() == Outcome.WAITING_FOR_USER
                    ? new Result(Outcome.FAILED, "On the reference device BotMaker installs only what it gets itself: "
                    + "download " + name() + "'s file, then install it from the file.")
                    : done[0];
            case Layers.Failed(String why) -> new Result(Outcome.FAILED,
                    done[0] != null && done[0].outcome() == Outcome.FAILED ? done[0].message() : why);
        };
    }

    private Device device(EmulatorInstance instance, Consumer<String> progress) {
        EmulatorInstall.DeviceFacts facts = EmulatorInstall.facts(instance, pkg(), progress);
        if (!facts.ok()) return new Device(null, facts, new Result(Outcome.FAILED, facts.problem()));
        return new Device(facts.live(), facts, null);
    }

    private String pkg() {
        return spec.emulatorPackage();
    }

    /** The game as messages name it: its package; the whole spec repeats the instance each message names already. */
    private String name() {
        return pkg();
    }

    private static void report(Consumer<String> progress, String message) {
        Diag.log("[Install] " + message);
        if (progress != null) progress.accept(message);
    }
}
