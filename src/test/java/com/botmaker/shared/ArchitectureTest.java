// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** What this module's packages may use (the user's rules, 2026-12-23), read from the compiled classes. */
class ArchitectureTest {

    private static final String ROOT = "com.botmaker.shared.";

    /**
     * The uses between top-level packages that were part of a circle when the rule came. The list only gets shorter:
     * take a line out once its use is gone, and break a new circle rather than adding it here.
     */
    private static final Set<String> CIRCLES_OF_2026_12_23 = Set.of(
            "capture -> input", "input -> capture",
            "device -> emulator", "emulator -> device",
            "emulator -> launch", "launch -> emulator",
            "emulator -> vm", "vm -> emulator",
            "game -> launch", "launch -> game",
            "game -> emulator", "vm -> game", "vm -> launch");

    private static JavaClasses classes;

    @BeforeAll
    static void readTheClasses() {
        classes = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
                .importPackages("com.botmaker.shared");
    }

    @Test
    void noNewCircleBetweenPackages() {
        Map<String, Set<String>> uses = new TreeMap<>();
        for (JavaClass user : classes) {
            for (Dependency dependency : user.getDirectDependenciesFromSelf()) {
                String from = topPackage(user);
                String to = topPackage(dependency.getTargetClass());
                if (from != null && to != null && !from.equals(to)) {
                    uses.computeIfAbsent(from, name -> new TreeSet<>()).add(to);
                }
            }
        }
        Set<String> circles = new TreeSet<>();
        uses.forEach((from, all) -> all.stream().filter(to -> reaches(uses, to, from))
                .forEach(to -> circles.add(from + " -> " + to)));

        Set<String> added = new TreeSet<>(circles);
        added.removeAll(CIRCLES_OF_2026_12_23);
        assertEquals(Set.of(), added, "each of these uses closes a circle between packages: turn one of its uses round");

        Set<String> gone = new TreeSet<>(CIRCLES_OF_2026_12_23);
        gone.removeAll(circles);
        assertEquals(Set.of(), gone, "no longer part of a circle: take them out of the list");
    }

    /** The host platform draws nothing itself: hosts with no screen use it too. */
    @Test
    void noJavaFxAndNoSwing() {
        noClasses().should().dependOnClassesThat().resideInAnyPackage("javafx..", "javax.swing..").check(classes);
    }

    /** {@code emulator} for a class of {@code com.botmaker.shared.emulator} or below; null for any other. */
    private static String topPackage(JavaClass type) {
        String name = type.getPackageName() + ".";
        return name.startsWith(ROOT) && name.length() > ROOT.length()
                ? name.substring(ROOT.length(), name.indexOf('.', ROOT.length())) : null;
    }

    private static boolean reaches(Map<String, Set<String>> uses, String start, String goal) {
        Set<String> seen = new HashSet<>();
        Deque<String> next = new ArrayDeque<>(Set.of(start));
        while (!next.isEmpty()) {
            String name = next.pop();
            if (name.equals(goal)) return true;
            if (seen.add(name)) next.addAll(uses.getOrDefault(name, Set.of()));
        }
        return false;
    }
}
