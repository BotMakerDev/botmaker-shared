// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The two safe ways to start a child process, because the unsafe one is invisible.
 *
 * <p>A child writes into a pipe whose buffer is ~64 KB on Linux and as little as 4 KB on Windows. If nobody
 * reads that pipe the child blocks in {@code write()} — it does not crash, does not exit and reports nothing —
 * and a parent in an untimed {@code waitFor()} blocks with it, permanently. The symptom surfaces layers away
 * as "the game froze on startup", which is why five sites in this module had the defect (B7) while two others,
 * written later, had the cure.
 *
 * <p>So: either you want the output, in which case {@link #run} drains it and bounds the wait, or you do not,
 * in which case {@link #detached} sends both streams to {@link ProcessBuilder.Redirect#DISCARD} and never waits
 * at all. {@code DISCARD} rather than {@code inheritIO()} on purpose — inheriting would spill a game's chatter
 * into the bot's own stdout, where it reads as the bot's.
 */
public final class Spawn {

    /** How long to let the drain finish after the child is already gone; EOF is imminent by then. */
    private static final long DRAIN_GRACE_MS = 2_000;
    /** What {@link #withEnvironment} adds to a detached child's environment on this thread. */
    private static final ThreadLocal<Map<String, String>> EXTRA = ThreadLocal.withInitial(Map::of);

    private Spawn() {}

    /** A finished child: its exit status and everything it wrote (stdout and stderr merged, in order). */
    public record Completed(int exitCode, String output) {

        /** Whether the child exited 0 — the only exit status most callers here care to distinguish. */
        public boolean ok() {
            return exitCode == 0;
        }
    }

    /**
     * Starts a child nobody will read from: both streams discarded, no wait. Use for fire-and-forget launches
     * (a game, a store launcher, an emulator) where the handle — not the output — is the point.
     */
    public static Process detached(List<String> command) throws IOException {
        return detached(command, Map.of());
    }

    /** {@link #detached(List)} with {@code env} on top of ours: a pinned emulator told where the SDK is. */
    public static Process detached(List<String> command, Map<String, String> env) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().putAll(EXTRA.get());
        builder.environment().putAll(env);
        return builder.start();
    }

    /**
     * {@code start}'s answer, each child it starts {@linkplain #detached detached} on this thread getting {@code env}
     * on top of ours: a launch's own marker, which its game inherits (2026-11-26).
     */
    public static <T> T withEnvironment(Map<String, String> env, Supplier<T> start) {
        Map<String, String> was = EXTRA.get();
        EXTRA.set(Map.copyOf(env));
        try {
            return start.get();
        } finally {
            EXTRA.set(was);
        }
    }

    /** @see #detached(List) */
    public static Process detached(String... command) throws IOException {
        return detached(List.of(command));
    }

    /**
     * A long-lived child whose output goes to {@code log} instead of nowhere — for one we <em>wait on</em>
     * rather than forget, where "it never came up" needs an explanation and {@code DISCARD} has thrown it away.
     * Both streams share the file, so which message preceded which is itself evidence.
     */
    public static Process logged(List<String> command, File log) throws IOException {
        return new ProcessBuilder(command)
                .redirectOutput(ProcessBuilder.Redirect.to(log))
                .redirectErrorStream(true)
                .start();
    }

    /**
     * Runs a child to completion, reading it while it runs, and gives up after {@code timeout}.
     *
     * <p>The pipe is drained continuously while the child runs, on a thread of its own — the child must never
     * be able to fill the buffer, and the reader must never be what the timeout is waiting for. Streams are
     * merged so there is one pipe to drain; a second, unread stderr is the same bug with a smaller buffer,
     * which is how the {@code tasklist} and {@code pgrep} probes carried it while looking drained.
     *
     * @return what the child wrote and its status, or {@code null} if it outlived {@code timeout} (in which
     *         case it has been killed — a probe that hangs must not become a caller that hangs)
     */
    public static Completed run(Duration timeout, List<String> command) throws IOException, InterruptedException {
        return run(timeout, StandardCharsets.UTF_8, command);
    }

    /**
     * As {@link #run(Duration, List)}, decoding what the child wrote as {@code charset} — for a Windows console
     * tool, which writes to a pipe in the system code page rather than UTF-8.
     */
    public static Completed run(Duration timeout, Charset charset, List<String> command)
            throws IOException, InterruptedException {
        return run(timeout, charset, command, "");
    }

    /**
     * As {@link #run(Duration, List)}, with {@code input} written to the child before its input is closed: the answer
     * to a question that is no consent (avdmanager's "custom hardware profile? [no]", which throws on end of input).
     */
    public static Completed run(Duration timeout, List<String> command, String input)
            throws IOException, InterruptedException {
        return run(timeout, StandardCharsets.UTF_8, command, input);
    }

    private static Completed run(Duration timeout, Charset charset, List<String> command, String input)
            throws IOException, InterruptedException {
        Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
        // Nothing else is ever written to it: a child that asks (sdkmanager's "Accept? (y/N)") reads end of input and
        // goes on with its default, rather than waiting on an open pipe until the timeout.
        try (var in = p.getOutputStream()) {
            in.write(input.getBytes(charset));
        } catch (IOException gone) {
            // the child exited without reading: what it wrote says why
        }
        // The drain has to run off this thread. Reading to EOF here would be correct for a child that exits and
        // useless for one that doesn't: EOF arrives only when the pipe closes, so the read outlasts the timeout
        // it is supposed to be bounded by, and the caller waits for the child anyway — the hang, relocated.
        // Read on the drain thread, publish once through the AtomicReference: the reader and this thread never
        // touch the same buffer, so there is nothing to synchronize beyond that single handoff.
        AtomicReference<String> sink = new AtomicReference<>("");
        Thread drain = new Thread(() -> {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (var in = p.getInputStream()) {
                in.transferTo(buffer);
            } catch (IOException closedUnderUs) {
                // destroyForcibly() below closes the pipe mid-read; whatever was read is what we report.
            } finally {
                sink.set(buffer.toString(charset));
            }
        }, "spawn-drain");
        drain.setDaemon(true);
        drain.start();
        try {
            if (!p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                return null;
            }
            drain.join(DRAIN_GRACE_MS); // the child is gone; EOF is imminent, not hypothetical
            return new Completed(p.exitValue(), sink.get());
        } finally {
            if (p.isAlive()) {
                // The whole tree, and collected *before* the parent dies: killing it reparents its children to
                // init, where descendants() can no longer reach them. A shell that could not exec-optimize the
                // command (dash forks where bash execs; any pipeline forks everywhere) would otherwise leave the
                // real worker running — the leak this timeout exists to prevent, traded for the hang.
                List<ProcessHandle> tree = p.descendants().toList();
                p.destroyForcibly();
                tree.forEach(ProcessHandle::destroyForcibly);
            }
        }
    }

    /**
     * A long download or install whose every line someone reads as it comes: {@code lines} gets each non-blank
     * line (stdout and stderr merged) on a drain thread, and the child gets {@code env} on top of ours. The answer's
     * {@code output} is the last line, which is what a failing CLI says why in. Bounded like {@link #run}: past
     * {@code timeout}, or interrupted, the child's whole tree is killed; a timeout answers {@code null}.
     */
    public static Completed streamed(Duration timeout, List<String> command, Map<String, String> env,
                                     Consumer<String> lines) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().putAll(env);
        Process p = builder.start();
        AtomicReference<String> last = new AtomicReference<>("");
        Thread drain = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(),
                    StandardCharsets.UTF_8))) {
                for (String line; (line = in.readLine()) != null; ) {
                    if (line.isBlank()) continue;
                    last.set(line.strip());
                    try {
                        if (lines != null) lines.accept(line.strip());
                    } catch (RuntimeException listenerFailed) {
                        // keep draining: a dead reader would leave the child blocked on a full pipe
                    }
                }
            } catch (IOException closedUnderUs) {
                // the child was killed mid-line
            }
        }, "spawn-stream");
        drain.setDaemon(true);
        drain.start();
        try {
            if (!p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) return null;
            drain.join(DRAIN_GRACE_MS);
            return new Completed(p.exitValue(), last.get());
        } finally {
            if (p.isAlive()) {
                List<ProcessHandle> tree = p.descendants().toList();
                p.destroyForcibly();
                tree.forEach(ProcessHandle::destroyForcibly);
            }
        }
    }

    /** @see #run(Duration, List) */
    public static Completed run(Duration timeout, String... command) throws IOException, InterruptedException {
        return run(timeout, List.of(command));
    }
}
