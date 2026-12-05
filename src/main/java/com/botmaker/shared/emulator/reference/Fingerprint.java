// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.emulator.reference.ReferenceDevice.Screen;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What a booted reference device holds, read back from it: checked against its recipe before its snapshot is saved,
 * and against the saved one at each run's start, so a device that drifted is rebuilt rather than mapped against.
 *
 * @param screen       the display's size and density ({@code wm size}, {@code wm density})
 * @param settings     each recipe setting's value as {@code settings get} printed it
 * @param locale       the system language ({@code persist.sys.locale})
 * @param timezone     the time zone ({@code persist.sys.timezone})
 * @param webView      the WebView version ({@code dumpsys webviewupdate})
 * @param playServices Google Play services' version name
 */
public record Fingerprint(Screen screen, Map<DeviceSetting.Key, String> settings, String locale, String timezone,
                          String webView, String playServices) {

    public Fingerprint {
        Objects.requireNonNull(screen, "screen");
        settings = Map.copyOf(settings);
        Objects.requireNonNull(locale, "locale");
        Objects.requireNonNull(timezone, "timezone");
        Objects.requireNonNull(webView, "webView");
        Objects.requireNonNull(playServices, "playServices");
    }

    /** Each value that is not {@code recipe}'s, said for a person; empty when the device is the recipe. */
    public List<String> mismatches(ReferenceDevice recipe) {
        List<String> found = new ArrayList<>();
        if (!screen.equals(recipe.screen())) {
            found.add("screen is " + said(screen) + ", the reference wants " + said(recipe.screen()));
        }
        for (DeviceSetting wanted : recipe.settings()) {
            String read = settings.get(wanted.key());
            if (!wanted.heldBy(read)) {
                found.add(wanted.key() + " is " + (read == null ? "unread" : read.strip())
                        + ", the reference wants " + wanted.value());
            }
        }
        if (!locale.equalsIgnoreCase(recipe.locale())) {
            found.add("locale is " + locale + ", the reference wants " + recipe.locale());
        }
        if (!timezone.equals(recipe.timezone())) {
            found.add("time zone is " + timezone + ", the reference wants " + recipe.timezone());
        }
        return List.copyOf(found);
    }

    /**
     * Each value that moved since {@code built}, the fingerprint saved with the snapshot: the recipe's values, and
     * the versions the image shipped, which nothing may update.
     */
    public List<String> drift(ReferenceDevice recipe, Fingerprint built) {
        List<String> found = new ArrayList<>(mismatches(recipe));
        if (!webView.equals(built.webView())) {
            found.add("WebView is " + webView + ", the snapshot was built with " + built.webView());
        }
        if (!playServices.equals(built.playServices())) {
            found.add("Play services is " + playServices + ", the snapshot was built with " + built.playServices());
        }
        return List.copyOf(found);
    }

    private static String said(Screen screen) {
        return screen.width() + "×" + screen.height() + " at " + screen.dpi() + " dpi";
    }
}
