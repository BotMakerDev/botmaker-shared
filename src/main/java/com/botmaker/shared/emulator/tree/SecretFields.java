// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.tree;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What a tree never says: the text of a field a secret may be in (2026-11-29). Android's tree states a field's text
 * as typed, and Google's sign-in page, between its password and its next page, stated the typed password as a plain
 * field's: a tool listing the screen showed it to the assistant. So a field marked a password says nothing, and on a
 * page that asks for a password (a field marked one, a field whose id names one, or a "Show password" control) no
 * field says anything either. A field's own text is what was typed into it; its id and label still tell it apart.
 */
final class SecretFields {

    /** A password named in an id ({@code password}, {@code passwd}, {@code pwd}) or a page's own words. */
    private static final Pattern PASSWORD_WORD = Pattern.compile("pass(word|wd)|\\bpwd\\b|show password");

    private SecretFields() {}

    /** {@code roots}, every field's text emptied when the page asks for a password. */
    static List<UiNode> masked(List<UiNode> roots) {
        if (roots.stream().noneMatch(SecretFields::asksPassword)) return roots;
        return roots.stream().map(SecretFields::blanked).toList();
    }

    private static boolean asksPassword(UiNode node) {
        if (node.has(Trait.PASSWORD) || saysPassword(node.label()) || saysPassword(node.text())) return true;
        if (isField(node) && saysPassword(node.id())) return true;
        return node.children().stream().anyMatch(SecretFields::asksPassword);
    }

    private static boolean saysPassword(String words) {
        return PASSWORD_WORD.matcher(words.toLowerCase(Locale.ROOT)).find();
    }

    private static UiNode blanked(UiNode node) {
        List<UiNode> children = node.children().stream().map(SecretFields::blanked).toList();
        return new UiNode(node.id(), isField(node) ? "" : node.text(), node.label(), node.className(),
                node.packageName(), node.bounds(), node.traits(), children);
    }

    /**
     * A node one types into: Android's or Compose's text field, or a web page's (its role spelled in its class,
     * {@code web:textbox}); a password's too.
     */
    static boolean isField(UiNode node) {
        String type = node.className();
        return node.has(Trait.PASSWORD) || type.endsWith("EditText") || type.endsWith("TextField")
                || type.endsWith("AutoCompleteTextView") || type.equals("web:textbox") || type.equals("web:searchbox")
                || type.equals("web:combobox") || type.equals("web:spinbutton");
    }
}
