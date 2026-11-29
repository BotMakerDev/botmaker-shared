// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.tree;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What a tree never says: the text of a field a secret may be in (2026-11-29). Android's tree states a field's text
 * as typed, and Google's sign-in page, between its password and its next page, stated the typed password as a plain
 * field's: a tool listing the screen showed it to the assistant. So a field marked a password says only bullets, one a
 * character, as Android's own dump does; and on a page that asks for a password (a field marked one, a field whose id
 * names one, or a "Show password" control) so does every field whose id or label does not say, in a whole word, it
 * holds something plain (an email, a user name, a phone number, an age, a search), and every field whose id or label
 * names a password whatever else it says. A form's rule still counts a password's length.
 */
final class SecretFields {

    /** What a secret's character is shown as: Android's own bullet. */
    static final char BULLET = '•';

    /** A password named in an id ({@code password}, {@code passwd}, {@code pwd}) or a page's own words. */
    private static final Pattern PASSWORD_WORD = Pattern.compile("pass(word|wd)|\\bpwd\\b|show password");
    /**
     * The whole words of a field's id or label that say it holds nothing secret; only a word, never a part of one
     * ("age" is not "message"), and a password named in its id or label always wins.
     */
    private static final Set<String> PLAIN_WORDS = Set.of("email", "username", "login", "identifier", "phone",
            "search", "query", "age");
    /** A camel-case hump or anything not a letter or digit: where an id's words split ({@code identifierId}). */
    private static final Pattern WORD_BREAK = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])|[^A-Za-z0-9]+");

    private SecretFields() {}

    /** {@code roots}, every field a secret may be in shown as bullets when the page asks for a password. */
    static List<UiNode> masked(List<UiNode> roots) {
        if (roots.stream().noneMatch(SecretFields::asksPassword)) return roots;
        return roots.stream().map(SecretFields::bulleted).toList();
    }

    /** {@code text} as bullets, one a character. */
    static String bullets(String text) {
        return String.valueOf(BULLET).repeat(text.codePointCount(0, text.length()));
    }

    private static boolean asksPassword(UiNode node) {
        if (node.has(Trait.PASSWORD) || says(PASSWORD_WORD, node.label()) || says(PASSWORD_WORD, node.text())) {
            return true;
        }
        if (isField(node) && says(PASSWORD_WORD, node.id())) return true;
        return node.children().stream().anyMatch(SecretFields::asksPassword);
    }

    private static boolean says(Pattern words, String text) {
        return words.matcher(text.toLowerCase(Locale.ROOT)).find();
    }

    /** Whether one whole word of {@code text} is a {@link #PLAIN_WORDS} one. */
    private static boolean plain(String text) {
        return Arrays.stream(WORD_BREAK.split(text)).map(word -> word.toLowerCase(Locale.ROOT))
                .anyMatch(PLAIN_WORDS::contains);
    }

    private static UiNode bulleted(UiNode node) {
        List<UiNode> children = node.children().stream().map(SecretFields::bulleted).toList();
        boolean secret = isField(node) && (says(PASSWORD_WORD, node.id()) || says(PASSWORD_WORD, node.label())
                || !(plain(node.id()) || plain(node.label())));
        return new UiNode(node.id(), secret ? bullets(node.text()) : node.text(), node.label(), node.className(),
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
