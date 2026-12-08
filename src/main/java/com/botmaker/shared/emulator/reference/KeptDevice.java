// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.emulator.reference.ReferenceDevice.Gpu;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * A kept device (2026-12-08, spec {@code 2026-12-08-kept-devices-design.md}): a writable AVD of this PC copied from a
 * reference device, whose state survives every run on it. Its origin is {@link KeptDevices#ORIGIN} in its own folder.
 *
 * @param avd       its AVD's name, {@code BotMaker_android-34_v1_fast_kept1}
 * @param number    the {@code N} of {@code kept N}, from 1
 * @param reference the recipe's id it was made from, {@code android-34}
 * @param version   the recipe's version it was made from
 * @param renderer  how it draws, its reference's
 * @param made      when it was made
 * @param on        the recipe's version it is on now; an upgrade in place moves it
 */
public record KeptDevice(String avd, int number, String reference, int version, Gpu renderer, Instant made, int on) {

    /** What joins a reference AVD's name and the number of a kept device of it. */
    static final String KEPT = "_kept";

    /** What a person reads, {@code kept 1}. */
    public String shownName() {
        return "kept " + number;
    }

    /** {@code <avdHome>/<avd>.avd}. */
    public Path folder(Path avdHome) {
        return avdHome.resolve(avd + ".avd");
    }

    /** The AVD it was copied from, {@code BotMaker_android-34_v1_fast}. */
    public String referenceAvd() {
        return avd.substring(0, avd.lastIndexOf(KEPT));
    }

    /** The recipe it is on now ({@link #on}), drawn by its renderer; empty when this BotMaker knows none. */
    public Optional<ReferenceDevice> recipe() {
        return Arrays.stream(ReferenceDevices.values()).filter(ref -> ref != ReferenceDevices.UNKNOWN)
                .map(ReferenceDevices::recipe)
                .filter(recipe -> recipe.id().equals(reference) && recipe.version() == on)
                .map(recipe -> recipe.drawnBy(renderer)).findFirst();
    }

    /** The AVD name of kept device {@code number} of the reference AVD {@code referenceAvd}. */
    static String name(String referenceAvd, int number) {
        return referenceAvd + KEPT + number;
    }

    /** The number of {@code avd} when it names a kept device of {@code referenceAvd}; empty otherwise. */
    static OptionalInt numberOf(String avd, String referenceAvd) {
        String prefix = referenceAvd + KEPT;
        if (!avd.startsWith(prefix)) return OptionalInt.empty();
        String digits = avd.substring(prefix.length());
        if (digits.isEmpty() || digits.length() > 6 || digits.startsWith("0")
                || !digits.chars().allMatch(Character::isDigit)) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(Integer.parseInt(digits));
    }

    /** This device's origin, as {@link KeptDevices#ORIGIN} keeps it. */
    String toJson() {
        ObjectNode root = JSON.createObjectNode();
        root.put("avd", avd).put("number", number).put("reference", reference).put("version", version)
                .put("renderer", renderer.id()).put("made", made.toString()).put("on", on);
        try {
            return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The device {@link #toJson} wrote; empty when the text is not one. */
    static Optional<KeptDevice> fromJson(String text) {
        try {
            JsonNode root = JSON.readTree(text);
            String avd = root.path("avd").asText("");
            int number = root.path("number").asInt(0);
            String reference = root.path("reference").asText("");
            if (number < 1 || reference.isEmpty() || !avd.endsWith(KEPT + number)
                    || avd.length() == (KEPT + number).length()) {
                return Optional.empty();
            }
            return Optional.of(new KeptDevice(avd, number, reference, root.path("version").asInt(),
                    Gpu.fromId(root.path("renderer").asText()), Instant.parse(root.path("made").asText()),
                    root.path("on").asInt()));
        } catch (JsonProcessingException | DateTimeParseException notOne) {
            return Optional.empty();
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();
}
