// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.emulator.reference.ReferenceDevice.GooglePlay;
import com.botmaker.shared.emulator.reference.ReferenceDevice.Screen;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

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
 * @param playStore    the Play Store's version name
 * @param playEnabled  whether Play is enabled ({@code pm list packages -d}); a reference has it disabled
 */
public record Fingerprint(Screen screen, Map<DeviceSetting.Key, String> settings, String locale, String timezone,
                          String webView, String playServices, String playStore, boolean playEnabled) {

    public Fingerprint {
        Objects.requireNonNull(screen, "screen");
        settings = Map.copyOf(settings);
        Objects.requireNonNull(locale, "locale");
        Objects.requireNonNull(timezone, "timezone");
        Objects.requireNonNull(webView, "webView");
        Objects.requireNonNull(playServices, "playServices");
        Objects.requireNonNull(playStore, "playStore");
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
        GooglePlay play = recipe.play();
        if (!GooglePlay.versionOf(playServices).equals(play.playServices())) {
            found.add("Play services is " + playServices + ", the reference wants " + play.playServices());
        }
        if (!GooglePlay.versionOf(playStore).equals(play.playStore())) {
            found.add("the Play Store is " + playStore + ", the reference wants " + play.playStore());
        }
        if (playEnabled) found.add("Google Play is on, the reference has it off");
        return List.copyOf(found);
    }

    /**
     * Each value that moved since {@code built}, the fingerprint saved with the snapshot: the recipe's values, Play's
     * among them, and the WebView the image shipped, which nothing may update.
     */
    public List<String> drift(ReferenceDevice recipe, Fingerprint built) {
        List<String> found = new ArrayList<>(mismatches(recipe));
        if (!webView.equals(built.webView())) {
            found.add("WebView is " + webView + ", the snapshot was built with " + built.webView());
        }
        return List.copyOf(found);
    }

    /**
     * One shell script that prints every value a fingerprint holds, each after its own {@code @@} line: one adb
     * round trip. {@link #parse} reads what it printed.
     */
    public static String readScript(ReferenceDevice recipe) {
        List<String> parts = new ArrayList<>();
        probe(parts, SIZE, "wm size");
        probe(parts, DENSITY, "wm density");
        probe(parts, LOCALE, "getprop persist.sys.locale; getprop ro.product.locale");
        probe(parts, TIMEZONE, "getprop persist.sys.timezone");
        probe(parts, WEBVIEW, "dumpsys webviewupdate | grep 'Current WebView package'");
        probe(parts, PLAY_SERVICES, "dumpsys package " + GMS + " | grep versionName");
        probe(parts, PLAY_STORE, "dumpsys package " + VENDING + " | grep versionName");
        probe(parts, PLAY_DISABLED, "pm list packages -d " + VENDING);
        for (DeviceSetting setting : recipe.settings()) {
            DeviceSetting.Key key = setting.key();
            probe(parts, SETTING + key, "settings get " + key.namespace().id() + " " + key.name());
        }
        return String.join("; ", parts);
    }

    /**
     * The fingerprint {@link #readScript} printed. A value not printed reads {@value #UNREAD}, a setting not printed
     * is left out (so {@link #mismatches} names it), and a screen size or density not printed throws.
     */
    public static Fingerprint parse(ReferenceDevice recipe, String output) {
        Map<String, List<String>> sections = new LinkedHashMap<>();
        List<String> current = null;
        for (String raw : output.split("\\R")) {
            String line = raw.strip();
            if (line.startsWith(MARK)) {
                current = sections.computeIfAbsent(line.substring(MARK.length()), k -> new ArrayList<>());
            } else if (current != null && !line.isEmpty()) {
                current.add(line);
            }
        }
        int[] size = numbers(sections.get(SIZE), "size", 2);
        int[] density = numbers(sections.get(DENSITY), "density", 1);
        Map<DeviceSetting.Key, String> settings = new LinkedHashMap<>();
        for (DeviceSetting setting : recipe.settings()) {
            String read = first(sections.get(SETTING + setting.key()));
            if (read != null && !read.equals("null")) settings.put(setting.key(), read);
        }
        String webView = first(sections.get(WEBVIEW));
        if (webView != null) webView = after(webView.replace(")", ""), ',');
        String playServices = first(sections.get(PLAY_SERVICES));
        if (playServices != null) playServices = after(playServices, '=');
        String playStore = first(sections.get(PLAY_STORE));
        if (playStore != null) playStore = after(playStore, '=');
        boolean playDisabled = sections.getOrDefault(PLAY_DISABLED, List.of()).stream()
                .anyMatch(line -> line.equals("package:" + VENDING));
        return new Fingerprint(new Screen(size[0], size[1], density[0]), settings, orUnread(first(sections.get(LOCALE))),
                orUnread(first(sections.get(TIMEZONE))), orUnread(webView), orUnread(playServices),
                orUnread(playStore), !playDisabled);
    }

    /** This fingerprint as the JSON kept beside the snapshot. */
    public String toJson() {
        ObjectNode root = JSON.createObjectNode();
        ObjectNode shown = root.putObject("screen");
        shown.put("width", screen.width()).put("height", screen.height()).put("dpi", screen.dpi());
        ObjectNode values = root.putObject("settings");
        new TreeMap<>(settings.entrySet().stream().collect(Collectors.toMap(
                e -> e.getKey().toString(), Map.Entry::getValue))).forEach(values::put);
        root.put("locale", locale).put("timezone", timezone).put("webView", webView).put("playServices", playServices)
                .put("playStore", playStore).put("playEnabled", playEnabled);
        try {
            return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The fingerprint {@link #toJson} wrote; empty when the text is not one. */
    public static Optional<Fingerprint> fromJson(String text) {
        try {
            JsonNode root = JSON.readTree(text);
            JsonNode shown = root.path("screen");
            Map<DeviceSetting.Key, String> settings = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> entry : root.path("settings").properties()) {
                int slash = entry.getKey().indexOf('/');
                if (slash < 0) continue;
                DeviceSetting.Namespace namespace = DeviceSetting.Namespace.fromId(entry.getKey().substring(0, slash));
                if (namespace == DeviceSetting.Namespace.UNKNOWN) continue;
                settings.put(new DeviceSetting.Key(namespace, entry.getKey().substring(slash + 1)),
                        entry.getValue().asText());
            }
            return Optional.of(new Fingerprint(new Screen(shown.path("width").asInt(), shown.path("height").asInt(),
                    shown.path("dpi").asInt()), settings, root.path("locale").asText(), root.path("timezone").asText(),
                    root.path("webView").asText(), root.path("playServices").asText(),
                    root.path("playStore").asText(UNREAD), root.path("playEnabled").asBoolean(true)));
        } catch (JsonProcessingException | IllegalArgumentException notAFingerprint) {
            return Optional.empty();
        }
    }

    /** What a value nothing printed reads as. */
    public static final String UNREAD = "unread";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String MARK = "@@";
    private static final String SIZE = "size";
    private static final String DENSITY = "density";
    private static final String LOCALE = "locale";
    private static final String TIMEZONE = "timezone";
    private static final String WEBVIEW = "webview";
    private static final String PLAY_SERVICES = "play-services";
    private static final String PLAY_STORE = "play-store";
    private static final String PLAY_DISABLED = "play-disabled";
    /** Google Play services' package. */
    static final String GMS = "com.google.android.gms";
    /** Google Play's package, the Play Store. */
    static final String VENDING = "com.android.vending";
    private static final String SETTING = "setting ";
    private static final Pattern NUMBER = Pattern.compile("\\d+");

    private static void probe(List<String> parts, String section, String command) {
        parts.add("echo " + MARK + section);
        parts.add(command);
    }

    /** The first {@code count} numbers of the override line if there is one, else of the physical one. */
    private static int[] numbers(List<String> lines, String what, int count) {
        if (lines != null) {
            String line = lines.stream().filter(l -> l.startsWith("Override")).findFirst()
                    .orElse(lines.isEmpty() ? "" : lines.getFirst());
            Matcher m = NUMBER.matcher(line);
            int[] found = new int[count];
            int n = 0;
            while (n < count && m.find()) found[n++] = Integer.parseInt(m.group());
            if (n == count) return found;
        }
        throw new IllegalArgumentException("The screen " + what + " was not read");
    }

    private static String first(List<String> lines) {
        return lines == null ? null : lines.stream().filter(l -> !l.isBlank()).findFirst().orElse(null);
    }

    private static String after(String text, char separator) {
        return text.substring(text.lastIndexOf(separator) + 1).strip();
    }

    private static String orUnread(String value) {
        return value == null || value.isBlank() ? UNREAD : value;
    }

    private static String said(Screen screen) {
        return screen.width() + "×" + screen.height() + " at " + screen.dpi() + " dpi";
    }
}
