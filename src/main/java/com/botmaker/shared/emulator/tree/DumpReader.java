// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.tree;

import java.util.Optional;

/**
 * Reads the tree with Android's own {@code uiautomator dump}: nothing to push or start, but about 2 s a read, and it
 * waits for the screen to be idle, so a looping animation can make it fail. The fallback when {@link U2Reader}
 * cannot run.
 */
final class DumpReader implements TreeReader {

    private static final String END = "</hierarchy>";

    /**
     * Dumped to a file and read back: {@code /dev/tty} is no device in a shell without a terminal (Waydroid over adb,
     * 2026-11-28: ENXIO), and the dump then wrote nothing.
     */
    static final String COMMAND = "uiautomator dump /data/local/tmp/botmaker-tree.xml >/dev/null"
            + " && cat /data/local/tmp/botmaker-tree.xml";

    private final TreeDevice device;

    DumpReader(TreeDevice device) {
        this.device = device;
    }

    @Override
    public Optional<UiTree> read() {
        try {
            String out = device.shell(COMMAND);
            int end = out.lastIndexOf(END);
            if (end < 0) return Optional.empty();
            return Optional.of(UiTree.parse(out.substring(0, end + END.length())));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    @Override
    public void close() {
        // nothing started
    }
}
