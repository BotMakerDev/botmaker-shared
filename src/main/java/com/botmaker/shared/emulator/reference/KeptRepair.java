// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Spawn;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Host;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Tools;
import com.botmaker.shared.emulator.reference.ReferenceDevice.GooglePlay;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A booted kept device brought back to its recipe where a value can be set back (spec
 * {@code 2026-12-08-kept-devices-design.md} § Drift repair): each recipe setting by the command {@link ReferenceBuild}
 * sets it with, a display override reset, Google Play disabled again. A version that went up (Play services, the Play
 * Store, WebView) cannot be set back without a wipe, so it is only noted; nothing is uninstalled, cleared or signed out,
 * and the device's accounts, games and their data are never touched.
 */
final class KeptRepair {

    private KeptRepair() {}

    /**
     * What a repair did, each line a sentence for the run's trace.
     *
     * @param setBack what drifted and was set back to the recipe's value
     * @param wentUp  a version newer than the reference's, which only a wipe would take back
     * @param left    what drifted and has no command to set it back (the locale, the time zone, an older version)
     */
    record Repaired(List<String> setBack, List<String> wentUp, List<String> left) {
        Repaired {
            setBack = List.copyOf(setBack);
            wentUp = List.copyOf(wentUp);
            left = List.copyOf(left);
        }

        /** Every line, set back first. */
        List<String> lines() {
            List<String> all = new ArrayList<>(setBack);
            all.addAll(wentUp);
            all.addAll(left);
            return List.copyOf(all);
        }
    }

    /**
     * Repairs the device {@code tools} reaches, booted from {@code folder}, against {@code recipe}, the recipe version it
     * is on now. Throws when its values cannot be read: the device is then left as it is.
     */
    static Repaired repair(ReferenceDevice recipe, Tools tools, Host host, Path folder)
            throws IOException, InterruptedException {
        // The fingerprint copied with the folder, which an upgrade in place rewrites for its new version.
        Optional<Fingerprint> built = host.read(folder.resolve(ReferenceBuild.FINGERPRINT_FILE))
                .flatMap(Fingerprint::fromJson);
        return repair(recipe, tools, host, built);
    }

    /**
     * {@link #repair(ReferenceDevice, Tools, Host, Path)} against {@code built}, the fingerprint of {@code recipe}'s
     * reference: what its WebView is held to, none when it is not known.
     */
    static Repaired repair(ReferenceDevice recipe, Tools tools, Host host, Optional<Fingerprint> built)
            throws IOException, InterruptedException {
        Spawn.Completed read = host.run(READ, ReferenceBuild.shell(tools, Fingerprint.readScript(recipe)));
        if (read == null || !read.ok()) {
            throw new IOException("The device's values were not read: " + ReferenceBuild.said(read));
        }
        Fingerprint now;
        try {
            now = Fingerprint.parse(recipe, read.output());
        } catch (IllegalArgumentException unread) {
            throw new IOException("The device's values were not read: " + unread.getMessage());
        }
        List<String> setBack = new ArrayList<>();
        List<String> wentUp = new ArrayList<>();
        List<String> left = new ArrayList<>();

        for (DeviceSetting wanted : recipe.settings()) {
            String found = now.settings().get(wanted.key());
            if (wanted.heldBy(found)) continue;
            String own = ReferenceBuild.OWN_COMMAND.get(wanted.key());
            String command = own != null ? own : "settings put " + wanted.key().namespace().id() + " "
                    + wanted.key().name() + " " + wanted.value();
            String was = wanted.key() + " was " + (found == null ? "unset" : found.strip());
            noted(host, tools, command, was, ", set back to " + wanted.value(), setBack, left);
        }
        if (!now.screen().equals(recipe.screen())) {
            noted(host, tools, "wm size reset; wm density reset", "the display was " + now.screen().width() + "×"
                    + now.screen().height() + " at " + now.screen().dpi() + " dpi", ", its overrides reset",
                    setBack, left);
        }
        if (now.playEnabled()) {
            noted(host, tools, "pm disable-user --user 0 " + Fingerprint.VENDING, "Google Play was on",
                    ", turned off again", setBack, left);
        }

        GooglePlay play = recipe.play();
        version("Play services", now.playServices(), play.playServices(), wentUp, left);
        version("the Play Store", now.playStore(), play.playStore(), wentUp, left);
        if (built.isPresent()) version("WebView", now.webView(), built.get().webView(), wentUp, left);
        if (!now.locale().equalsIgnoreCase(recipe.locale())) {
            left.add("the locale is " + now.locale() + ", the reference's " + recipe.locale() + ": not set back");
        }
        if (!now.timezone().equals(recipe.timezone())) {
            left.add("the time zone is " + now.timezone() + ", the reference's " + recipe.timezone()
                    + ": not set back");
        }
        return new Repaired(setBack, wentUp, left);
    }

    /**
     * {@code command} run: {@code was} then {@code fixed} goes to {@code done} when it ran, else {@code was} and why to
     * {@code failed}. A command that cannot be run is a failure of its own: the repair goes on with the next.
     */
    private static void noted(Host host, Tools tools, String command, String was, String fixed, List<String> done,
                              List<String> failed) throws InterruptedException {
        Spawn.Completed ran;
        try {
            ran = host.run(SHORT, ReferenceBuild.shell(tools, command));
        } catch (IOException notRun) {
            failed.add(was + ", and setting it back failed: " + notRun.getMessage());
            return;
        }
        if (ran != null && ran.ok()) done.add(was + fixed);
        else failed.add(was + ", and setting it back failed: " + ReferenceBuild.said(ran));
    }

    /** A version that is not the reference's: newer is noted as gone up, any other as left, an unread one as unread. */
    private static void version(String what, String found, String wanted, List<String> wentUp, List<String> left) {
        if (found.equals(Fingerprint.UNREAD)) {
            left.add(what + "'s version was not read");
            return;
        }
        String now = GooglePlay.versionOf(found);
        if (now.equals(wanted)) return;
        if (GooglePlay.newer(now, wanted)) {
            wentUp.add(what + " is " + now + ", the reference's " + wanted + ": nothing is uninstalled");
        } else {
            left.add(what + " is " + now + ", the reference's " + wanted + ": not set back");
        }
    }

    private static final Duration READ = Duration.ofMinutes(1);
    private static final Duration SHORT = Duration.ofSeconds(30);
}
