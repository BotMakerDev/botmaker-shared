// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.tree;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A tree never states a field a secret may be in (2026-11-29: Google's page stated a typed password as a plain field). */
class SecretFieldsTest {

    private static final String SEVEN_BULLETS = "•••••••";

    private static UiTree page(String nodes) {
        return UiTree.parse("<hierarchy rotation=\"0\"><node class=\"android.widget.FrameLayout\" bounds=\"[0,0][1080,1920]\">"
                + nodes + "</node></hierarchy>");
    }

    private static String textOf(UiTree tree, String className) {
        return tree.all().stream().filter(n -> n.className().equals(className)).findFirst().orElseThrow().text();
    }

    @Test
    void aPasswordFieldSaysOnlyItsLength() {
        UiTree tree = page("<node class=\"android.widget.EditText\" text=\"hunter2\" password=\"true\" bounds=\"[0,0][9,9]\"/>");
        assertEquals(SEVEN_BULLETS, textOf(tree, "android.widget.EditText"));
    }

    @Test
    void onAPageWithShowPasswordAPlainFieldSaysOnlyItsLengthToo() {
        UiTree tree = page("<node class=\"android.widget.EditText\" text=\"hunter2\" bounds=\"[0,0][9,9]\"/>"
                + "<node class=\"android.widget.CheckBox\" text=\"Show password\" bounds=\"[0,9][9,18]\"/>");
        assertEquals(SEVEN_BULLETS, textOf(tree, "android.widget.EditText"));
        assertEquals("Show password", textOf(tree, "android.widget.CheckBox"), "the page's own words stay");
    }

    @Test
    void aFieldWhoseIdNamesAPasswordMasksThePage() {
        UiTree tree = page("<node class=\"android.widget.EditText\" resource-id=\"app:id/passwd\" text=\"hunter2\" "
                + "bounds=\"[0,0][9,9]\"/>");
        assertEquals(SEVEN_BULLETS, textOf(tree, "android.widget.EditText"));
    }

    @Test
    void onAPasswordPageAFieldThatSaysItHoldsAnEmailKeepsIt() {
        UiTree tree = page("<node class=\"android.widget.EditText\" resource-id=\"app:id/email\" text=\"a@b.c\" "
                + "bounds=\"[0,0][9,9]\"/><node class=\"android.widget.EditText\" resource-id=\"app:id/password\" "
                + "text=\"hunter2\" bounds=\"[0,9][9,18]\"/>");
        assertEquals("a@b.c", tree.all().stream().filter(n -> n.id().endsWith("email")).findFirst().orElseThrow().text());
        assertEquals(SEVEN_BULLETS,
                tree.all().stream().filter(n -> n.id().endsWith("password")).findFirst().orElseThrow().text());
    }

    @Test
    void aPlainWordCountsOnlyWholeAndAPasswordInTheLabelWins() {
        UiTree tree = page("<node class=\"android.widget.EditText\" resource-id=\"app:id/message\" text=\"hunter2\" "
                + "bounds=\"[0,0][9,9]\"/><node class=\"android.widget.EditText\" resource-id=\"app:id/emailField\" "
                + "content-desc=\"Email password\" text=\"hunter2\" bounds=\"[0,9][9,18]\"/>"
                + "<node class=\"android.widget.EditText\" resource-id=\"app:id/identifierId\" text=\"a@b.c\" "
                + "bounds=\"[0,18][9,27]\" password=\"false\"/><node class=\"android.widget.CheckBox\" "
                + "text=\"Show password\" bounds=\"[0,27][9,36]\"/>");
        assertEquals(SEVEN_BULLETS, idText(tree, "message"), "\"age\" inside \"message\" is no word of it");
        assertEquals(SEVEN_BULLETS, idText(tree, "emailField"), "a password named in the label wins");
        assertEquals("a@b.c", idText(tree, "identifierId"), "Google's email field, by its camel-case id");
    }

    private static String idText(UiTree tree, String shortId) {
        return tree.all().stream().filter(n -> n.shortId().equals(shortId)).findFirst().orElseThrow().text();
    }

    @Test
    void aPageAskingNoPasswordKeepsItsFieldsText() {
        UiTree tree = page("<node class=\"android.widget.EditText\" text=\"Search settings\" bounds=\"[0,0][9,9]\"/>");
        assertEquals("Search settings", textOf(tree, "android.widget.EditText"));
    }

    @Test
    void aTreeBuiltOfNodesIsMaskedToo() {
        UiNode field = new UiNode("", "hunter2", "", "web:textbox", "", null, null, List.of());
        UiNode toggle = new UiNode("", "Show password", "", "web:checkbox", "", null, null, List.of());
        UiTree tree = new UiTree(List.of(new UiNode("", "", "", "web:main", "", null, null, List.of(field, toggle))));
        assertEquals(SEVEN_BULLETS, textOf(tree, "web:textbox"));
    }
}
