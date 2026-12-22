// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Diag;
import com.botmaker.shared.Spawn;
import com.botmaker.shared.emulator.AndroidSdk;
import com.botmaker.shared.emulator.AvdPlatform;
import com.botmaker.shared.emulator.CpuAbi;
import com.botmaker.shared.emulator.EmulatorGrpc;
import com.botmaker.shared.emulator.EmulatorGrpc.SnapshotState;
import com.botmaker.shared.emulator.EmulatorInstance;
import com.botmaker.shared.emulator.EmulatorState;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Host;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Started;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;
import java.util.function.IntPredicate;

/**
 * Boots a run's device: a read-only copy of a reference's snapshot, or of a layer saved over it ({@link Layers}), on a
 * console port of its own, so several runs boot the one AVD at once and none of them saves anything into it.
 *
 * <p>Before handing a copy over it checks the copy is the reference: the emulator says it started from the snapshot
 * (gRPC {@code ListSnapshots}, {@link SnapshotState#LOADED}), and the device's values are the recipe's and the
 * versions it was built with ({@link Fingerprint#drift}). A copy that is not, an emulator update that no longer loads
 * the snapshot for one, is stopped and the reference rebuilt from its recipe, once; a run never goes on a cold boot
 * without the recipe's settings. A rebuild waits for no other copy to be running, since it starts the AVD afresh, and
 * takes the layers with it: a layer that does not load is installed again, never rebuilt from here.
 */
public final class ReferenceBoot {

    /** A boot from the snapshot takes seconds; one that falls back to a cold boot, minutes. */
    static final Duration BOOT = Duration.ofMinutes(5);
    private static final Duration READ = Duration.ofMinutes(1);
    /** The AVD's file of what its user changed in the emulator's window: its scale among them. */
    static final String USER_INI = "emulator-user.ini";
    /** Console ports this process handed out whose emulator the adb server does not list yet. */
    private static final Set<Integer> RESERVED = new HashSet<>();
    /**
     * Copies boot under its read lock; a rebuild and a layer's save run under its write lock: no copy starts on an AVD
     * being made afresh or written, and two runs that both find drift do not build it together. This process only
     * (Studio holds the core in-process).
     */
    static final ReentrantReadWriteLock AVD = new ReentrantReadWriteLock();
    /** How many rebuilds this process made: a run that waited out another's rebuild boots again, not rebuilds again. */
    private static final AtomicInteger REBUILDS = new AtomicInteger();

    private ReferenceBoot() {}

    /**
     * The command that starts a read-only copy of {@code recipe}'s snapshot {@code snapshot} (the reference or a layer)
     * on console port {@code port}, its gRPC on {@link EmulatorGrpc#portFor} beside it; {@code emulator} is the
     * recipe's pinned build, started with {@link Tools#env}. It draws as the recipe says ({@code -gpu}), the mode its
     * snapshot was saved with. It plays sound only when this PC's settings {@code pc} say so.
     */
    public static List<String> command(Path emulator, ReferenceDevice recipe, String snapshot, int port,
                                       PcSettings pc) {
        List<String> command = new ArrayList<>(List.of(emulator.toString(), "-avd", recipe.avdName(),
                "-port", Integer.toString(port)));
        command.addAll(EmulatorGrpc.arguments(port));
        command.addAll(List.of("-gpu", recipe.gpu().id(), "-snapshot", snapshot,
                "-read-only", "-no-snapshot-save", "-no-boot-anim"));
        if (!pc.sound()) command.add("-no-audio");
        return List.copyOf(command);
    }

    /**
     * The command that starts kept device {@code device} of {@code recipe} (the recipe it is on now) on console port
     * {@code port}: cold and writable, so what a run does stays on it, never {@code -read-only} and no snapshot loaded
     * or saved. It draws as the recipe says and plays sound only when this PC's settings {@code pc} say so.
     */
    public static List<String> keptCommand(Path emulator, ReferenceDevice recipe, KeptDevice device, int port,
                                           PcSettings pc) {
        List<String> command = new ArrayList<>(List.of(emulator.toString(), "-avd", device.avd(),
                "-port", Integer.toString(port)));
        command.addAll(EmulatorGrpc.arguments(port));
        command.addAll(List.of("-gpu", recipe.gpu().id(), "-no-snapshot", "-no-boot-anim"));
        if (!pc.sound()) command.add("-no-audio");
        return List.copyOf(command);
    }

    /**
     * Writes this PC's memory and cores {@code pc} into kept device {@code device}'s {@code config.ini}, and its window
     * scale into its {@code emulator-user.ini}: a cold boot loads no snapshot, so it takes this PC's settings as they are.
     */
    static void prepareKept(Path avdHome, ReferenceDevice recipe, KeptDevice device, PcSettings pc, Host host)
            throws IOException {
        Path folder = device.folder(avdHome);
        Path config = folder.resolve("config.ini");
        Optional<String> was = host.read(config);
        if (was.isEmpty()) throw new IOException(device.shownName() + " has no config.ini");
        host.write(config, ReferenceBuild.merged(was.get(),
                List.of("hw.ramSize=" + pc.ramMb(recipe), "hw.cpu.ncore=" + pc.cores(recipe))));
        windowScale(folder, pc.scale(), host);
    }

    /**
     * Writes {@code scale} as the {@code window.scale} of the AVD in {@code folder}, in its {@code emulator-user.ini},
     * which the emulator reads as it opens its window ({@code -scale} is ignored since emulator 2.0).
     */
    static void windowScale(Path folder, PcSettings.WindowScale scale, Host host) throws IOException {
        Path file = folder.resolve(USER_INI);
        host.write(file, ReferenceBuild.merged(host.read(file).orElse(""),
                List.of("window.scale=" + String.format(Locale.ROOT, "%.6f", scale.factor()))));
    }

    /**
     * Powers kept device {@code instance} off, as a run's end does: the device shuts itself down, its disks written
     * whole, and the emulator is killed only when it still runs after {@link #SHUT_DOWN}. Blocks until then; whether it
     * went down by itself.
     */
    public static boolean shutDown(EmulatorInstance instance) {
        int port = AvdPlatform.serialPort(instance.endpoint());
        Optional<Path> adb = AndroidSdk.adb();
        if (port < 0 || adb.isEmpty()) return false;
        return shutDown(instance.name(), port, adb.get(), Host.REAL, Fleet.REAL);
    }

    /**
     * {@link #shutDown(EmulatorInstance)} on a thread of its own, one per kept device however often it is asked; whether
     * one runs. Not a daemon: a process quitting meanwhile still kills a device that hangs. {@link #launchKept} waits
     * for it.
     */
    public static boolean powerOff(EmulatorInstance instance) {
        if (AvdPlatform.serialPort(instance.endpoint()) < 0) return false;
        Thread[] made = new Thread[1];
        Thread off = SHUTTING_DOWN.computeIfAbsent(instance.name(), avd -> made[0] = Thread.ofPlatform()
                .daemon(false).name("kept-power-off-" + avd).unstarted(() -> {
                    try {
                        shutDown(instance);
                    } finally {
                        SHUTTING_DOWN.remove(avd, Thread.currentThread());
                    }
                }));
        // Started once stored, so its own removal always finds it.
        if (off == made[0]) off.start();
        return true;
    }

    /** The power-off running for each kept device, by AVD. */
    private static final Map<String, Thread> SHUTTING_DOWN = new ConcurrentHashMap<>();

    /** Whether kept device {@code avd} is being powered off ({@link #powerOff}). */
    static boolean poweringOff(String avd) {
        return SHUTTING_DOWN.containsKey(avd);
    }

    static boolean shutDown(String avd, int port, Path adb, Host host, Fleet fleet) {
        String serial = "emulator-" + port;
        long end = host.nanoTime() + SHUT_DOWN.toNanos();
        try {
            // A hung Android may never answer: its answer is not waited for long, the wait below decides.
            host.run(POWER_OFF, List.of(adb.toString(), "-s", serial, "shell", "reboot", "-p"));
            while (fleet.running(avd).contains(port)) {
                if (host.nanoTime() >= end) {
                    Diag.log("[Kept] " + avd + " still runs " + SHUT_DOWN.toSeconds() + " s after its power-off: killed");
                    host.run(READ, List.of(adb.toString(), "-s", serial, "emu", "kill"));
                    return false;
                }
                host.pause(POLL);
            }
            return true;
        } catch (IOException e) {
            Diag.log("[Kept] " + avd + " was not powered off: " + e.getMessage());
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** How long a kept device is given to power itself off before its emulator is killed. */
    static final Duration SHUT_DOWN = Duration.ofSeconds(60);
    private static final Duration POLL = Duration.ofSeconds(1);
    private static final Duration POWER_OFF = Duration.ofSeconds(10);

    /**
     * How {@code recipe}'s AVD on this PC differs from this PC's memory and cores {@code pc}: each a phrase, empty when
     * it does not or is not built. A difference rebuilds it at its next boot that finds no copy running.
     */
    public static List<String> settingsDrift(ReferenceDevice recipe, PcSettings pc) {
        try {
            return ReferenceBuild.isBuilt(recipe) ? configDrift(AndroidSdk.avdHome(), recipe, pc, Host.REAL) : List.of();
        } catch (IOException unread) {
            return List.of("its config.ini was not read: " + unread.getMessage());
        }
    }

    /** How many copies of {@code recipe} run on this PC now. It asks adb, so never on a UI thread. */
    public static int running(ReferenceDevice recipe) {
        return Fleet.REAL.running(recipe.avdName()).size();
    }

    /**
     * Builds {@code recipe} afresh now with this PC's settings ({@link ThisPc#settings}), the user's own ask: its game
     * layers go with it. Refused, said to {@code progress}, while a copy runs; whether it now is built.
     */
    public static boolean rebuild(ReferenceDevice recipe, Consumer<String> progress) throws InterruptedException {
        Optional<PcSettings> pc = ThisPc.read();
        if (pc.isEmpty()) {
            progress.accept("This PC's settings for the reference devices were not read: nothing is rebuilt");
            return false;
        }
        return rebuild(recipe, pc.get(), AndroidSdk.avdHome(), "asked on this PC", ASKED, progress, Fleet.REAL);
    }

    /** The {@code seen} of a rebuild the user asked for: another run's rebuild never stands in for it. */
    private static final int ASKED = -1;

    /** {@link PcSettings#drift} of the AVD's {@code config.ini}; a missing file is drift too. */
    static List<String> configDrift(Path avdHome, ReferenceDevice recipe, PcSettings pc, Host host)
            throws IOException {
        Optional<String> config = host.read(ReferenceBuild.avdFolder(avdHome, recipe).resolve("config.ini"));
        return config.isEmpty() ? List.of("its config.ini is missing") : pc.drift(recipe, config.get());
    }

    /**
     * A running copy of {@code recipe}, checked, built first when this PC has none; empty when none could be had,
     * {@code progress} having said why.
     */
    public static Optional<EmulatorInstance> boot(ReferenceDevice recipe, Consumer<String> progress) {
        return boot(recipe, ReferenceBuild.SNAPSHOT, progress);
    }

    /**
     * {@link #boot(ReferenceDevice, Consumer)} of the snapshot {@code snapshot}: the reference, or a layer over it
     * ({@link Layers#newestGame}). This PC's settings ({@link ThisPc}) are read once, here.
     */
    public static Optional<EmulatorInstance> boot(ReferenceDevice recipe, String snapshot, Consumer<String> progress) {
        Optional<PcSettings> pc = ThisPc.read();
        if (!roomFor(AndroidSdk.avdHome(), progress)) return Optional.empty();
        return pinned(recipe, progress).flatMap(tools -> boot(recipe, snapshot, pc, progress, tools.sdk(),
                tools.emulator(), tools.adb(), tools.avdHome(), Host.REAL, Fleet.REAL));
    }

    /**
     * Starts {@code command}, a reference instance's start command ({@link #command}, on the pinned build's path),
     * fetching that build first and giving it the environment it needs; whether it started. Unlike {@link #boot} it
     * checks nothing: it is the start a stopped instance's row offers, as a plain AVD's is.
     */
    public static boolean launch(ReferenceDevice recipe, List<String> command, Consumer<String> progress) {
        return start(recipe, "The reference device " + recipe.displayName(), command,
                tools -> windowScale(ReferenceBuild.avdFolder(tools.avdHome(), recipe), ThisPc.settings().scale(),
                        Host.REAL), progress).isPresent();
    }

    /**
     * Starts {@code command}, kept device {@code device}'s start command ({@link #keptCommand}), as {@link #launch}
     * starts a reference's, this PC's settings written into it first ({@link #prepareKept}); whether it started.
     */
    public static boolean launchKept(KeptDevice device, List<String> command, Consumer<String> progress) {
        Optional<ReferenceDevice> recipe = device.recipe();
        if (recipe.isEmpty()) {
            failed(progress, device.shownName() + " is on " + device.reference() + " v" + device.on()
                    + ", which this BotMaker does not know");
            return false;
        }
        try {
            // A start right after a stop waits for that power-off to end, so its kill can never reach this boot.
            Thread off = SHUTTING_DOWN.get(device.avd());
            if (off != null) off.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        // Its files are written before the boot: never under one that runs.
        if (!Fleet.REAL.running(device.avd()).isEmpty()) {
            failed(progress, device.shownName() + " already runs");
            return false;
        }
        Optional<Launched> launched = start(recipe.get(), device.shownName(), command, tools -> prepareKept(
                tools.avdHome(), recipe.get(), device, ThisPc.settings(), Host.REAL), progress);
        launched.ifPresent(up -> repairOnceBooted(recipe.get(), device, up, progress));
        return launched.isPresent();
    }

    /**
     * Once {@code launched} has booted, its drift set back ({@link KeptRepair}), each line said through
     * {@code progress}; in the background, since a start returns at once.
     */
    private static void repairOnceBooted(ReferenceDevice recipe, KeptDevice device, Launched launched,
                                         Consumer<String> progress) {
        if (launched.tools().port() <= 0) {
            Diag.log("[Kept] " + device.avd() + "'s start names no console port: its drift is not repaired");
            return;
        }
        Thread repair = Thread.ofPlatform().daemon().name("kept-repair-" + device.avd()).unstarted(() -> {
            Tools tools = launched.tools();
            try {
                if (!ReferenceBuild.waitForBoot(tools, Host.REAL, launched.started(), BOOT)) {
                    Diag.log("[Kept] " + device.avd() + " did not finish booting: its drift is not repaired");
                    return;
                }
                KeptRepair.Repaired repaired = KeptRepair.repair(recipe, tools, Host.REAL,
                        device.folder(tools.avdHome()));
                for (String line : repaired.lines()) {
                    Diag.log("[Kept] " + device.avd() + ": " + line);
                    progress.accept(device.shownName() + ": " + line);
                }
            } catch (IOException | RuntimeException unread) {
                Diag.log("[Kept] " + device.avd() + " not repaired: " + unread);
                progress.accept(device.shownName() + " not repaired: " + unread.getMessage());
            } catch (InterruptedException e) {
                Diag.log("[Kept] the repair of " + device.avd() + " was stopped");
                Thread.currentThread().interrupt();
            } finally {
                REPAIRING.remove(device.avd(), Thread.currentThread());
            }
        });
        REPAIRING.put(device.avd(), repair);
        repair.start();
    }

    /**
     * Waits until the drift repair after {@code avd}'s last start has ended ({@link #launchKept}): a run takes a kept
     * device only once it is repaired, since a repair may restart System UI or recreate the game's activity.
     */
    public static void awaitRepair(String avd) throws InterruptedException {
        Thread repair = REPAIRING.get(avd);
        if (repair != null) repair.join();
    }

    /** The drift repair under way after each kept device's start, by AVD name. */
    private static final Map<String, Thread> REPAIRING = new ConcurrentHashMap<>();

    /** What is written into an AVD's folder before its start. */
    private interface Prepare {
        void into(Tools tools) throws IOException;
    }

    /** A started emulator and the tools that reach it on its own console port. */
    private record Launched(Tools tools, Started started) {}

    /**
     * Starts {@code command} on {@code recipe}'s pinned build, {@code prepare} written first, {@code what} the device as
     * a sentence names it. The start holds {@link #AVD}'s read lock: no rebuild or kept device's delete runs between the
     * files written and the emulator spawned.
     */
    private static Optional<Launched> start(ReferenceDevice recipe, String what, List<String> command,
                                            Prepare prepare, Consumer<String> progress) {
        Optional<Tools> tools = pinned(recipe, progress);
        if (tools.isEmpty() || command.isEmpty() || !command.getFirst().equals(tools.get().emulator().toString())) {
            if (tools.isPresent()) failed(progress, "Not the pinned emulator of " + what + ": " + command);
            return Optional.empty();
        }
        if (!roomFor(tools.get().avdHome(), progress)) return Optional.empty();
        try {
            AVD.readLock().lockInterruptibly();
            try {
                try {
                    prepare.into(tools.get());
                } catch (IOException unwritten) {
                    // the device starts on the settings it had: no reason to refuse the start
                    Diag.log("[Reference] this PC's settings not written into " + what + " before its start: "
                            + unwritten.getMessage());
                }
                Started started = Host.REAL.start(command, startEnv(tools.get(), command, AvdPlatform::portFree));
                OptionalInt port = portOf(command);
                return Optional.of(new Launched(port.isPresent() ? tools.get().onPort(port.getAsInt()) : tools.get(),
                        started));
            } finally {
                AVD.readLock().unlock();
            }
        } catch (IOException e) {
            return failed(progress, what + " did not start: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return failed(progress, "The start of " + what + " was stopped");
        }
    }

    /**
     * Whether the disk holding {@code avdHome} has room for one more start ({@link HostDisk}): a full one refuses, said
     * to {@code progress}; a low one is said and goes on.
     */
    static boolean roomFor(Path avdHome, Consumer<String> progress) {
        HostDisk.Room room = HostDisk.check(avdHome);
        switch (room) {
            case HostDisk.Full full -> {
                failed(progress, full.words());
                return false;
            }
            case HostDisk.Low low -> progress.accept(low.words());
            case HostDisk.Roomy ignored -> { }
        }
        return true;
    }

    /** The console port {@code command} names after {@code -port}; empty when it names none. */
    static OptionalInt portOf(List<String> command) {
        int at = command.indexOf("-port");
        if (at < 0 || at + 1 >= command.size()) return OptionalInt.empty();
        try {
            int port = Integer.parseInt(command.get(at + 1));
            return port > 0 ? OptionalInt.of(port) : OptionalInt.empty();
        } catch (NumberFormatException notAPort) {
            return OptionalInt.empty();
        }
    }

    /**
     * The environment {@link #launch} starts {@code command} with: the temp folder of the console port it names, only
     * while that port is {@code free}, since the start empties the folder; with no port or a taken one, none, and the
     * emulator keeps its own default rather than wipe another copy's files. Pure but for {@code free}.
     */
    static Map<String, String> startEnv(Tools tools, List<String> command, IntPredicate free) {
        OptionalInt port = portOf(command);
        return port.isPresent() && free.test(port.getAsInt()) ? tools.onPort(port.getAsInt()).env() : tools.env();
    }

    /**
     * The Android SDK, its adb, and the recipe's pinned emulator build, fetched the first time; empty when one is
     * missing, {@code progress} having said which. Android Studio's own emulator is never used for a reference.
     */
    static Optional<Tools> pinned(ReferenceDevice recipe, Consumer<String> progress) {
        Optional<Path> sdk = AndroidSdk.home();
        // The SDK's own adb only: another one restarts the server and breaks capture.
        Optional<Path> adb = AndroidSdk.adb();
        if (sdk.isEmpty() || adb.isEmpty()) {
            progress.accept("The Android SDK and its platform-tools are needed for the reference device");
            return Optional.empty();
        }
        return switch (EmulatorDownload.fetch(recipe.emulator(), progress)) {
            case EmulatorDownload.Ready(Path emulator) -> Optional.of(new Tools(sdk.get(), null, null, emulator,
                    adb.get(), AndroidSdk.avdHome(), 0, 0));
            case EmulatorDownload.Refused(String why) -> failed(progress, why);
        };
    }

    /** What else runs on this PC, and the rebuild, so a test can stand in for them. */
    interface Fleet {
        /** A console port no other emulator holds or was just handed, with its gRPC port free; held until released. */
        OptionalInt reservePort();

        void release(int port);

        /** The console ports of every copy of {@code avd} running now. */
        Set<Integer> running(String avd);

        ReferenceBuild.Result rebuild(ReferenceDevice recipe, PcSettings pc, Consumer<String> progress);

        Fleet REAL = new Fleet() {
            @Override
            public OptionalInt reservePort() {
                synchronized (RESERVED) {
                    Set<Integer> skipped = new HashSet<>(RESERVED);
                    while (true) {
                        OptionalInt port = AvdPlatform.freePort(skipped);
                        if (port.isEmpty()) return port;
                        if (AvdPlatform.portFree(EmulatorGrpc.portFor(port.getAsInt()))) {
                            RESERVED.add(port.getAsInt());
                            return port;
                        }
                        skipped.add(port.getAsInt());
                    }
                }
            }

            @Override
            public void release(int port) {
                synchronized (RESERVED) {
                    RESERVED.remove(port);
                }
            }

            @Override
            public Set<Integer> running(String avd) {
                return AvdPlatform.runningPorts(avd);
            }

            @Override
            public ReferenceBuild.Result rebuild(ReferenceDevice recipe, PcSettings pc, Consumer<String> progress) {
                return ReferenceBuild.build(recipe, CpuAbi.host(), pc, step -> progress.accept(step.displayName()));
            }
        };
    }

    /** How one copy's boot went. */
    sealed interface Attempt permits Up, Drifted, Failed {}

    /** The copy is the reference, and runs. */
    record Up(EmulatorInstance instance) implements Attempt {}

    /** The copy is not the reference, and was stopped: a rebuild may mend it. */
    record Drifted(String why) implements Attempt {}

    /** The copy did not come up, and a rebuild would not change that. */
    record Failed(String why) implements Attempt {}

    static Optional<EmulatorInstance> boot(ReferenceDevice recipe, String snapshot, PcSettings pc,
                                           Consumer<String> progress, Path sdk, Path emulator, Path adb, Path avdHome,
                                           Host host, Fleet fleet) {
        return boot(recipe, snapshot, Optional.of(pc), progress, sdk, emulator, adb, avdHome, host, fleet);
    }

    /**
     * The boot, {@code read} this PC's settings, empty when they could not be read: then the device boots as it was
     * built, and is never rebuilt for differing from settings nobody knows.
     */
    static Optional<EmulatorInstance> boot(ReferenceDevice recipe, String snapshot, Optional<PcSettings> read,
                                           Consumer<String> progress, Path sdk, Path emulator, Path adb, Path avdHome,
                                           Host host, Fleet fleet) {
        Objects.requireNonNull(progress, "progress");
        PcSettings pc = read.orElseGet(PcSettings::defaults);
        try {
            int seen = REBUILDS.get();
            if (!ReferenceBuild.isBuilt(recipe, avdHome)
                    && !rebuild(recipe, pc, avdHome, "this PC has not built it yet", seen, progress, fleet)) {
                return Optional.empty();
            }
            // A snapshot loads only with the memory and cores it was saved with: a change of this PC's, or a hand-edited
            // config.ini, rebuilds first. While other copies run, this one boots as they do, on the old ones: the
            // rebuild waits for a boot that finds none running.
            seen = REBUILDS.get();
            List<String> tuned = read.isEmpty() ? List.of() : configDrift(avdHome, recipe, pc, host);
            if (!tuned.isEmpty()) {
                String why = "this PC's settings changed: " + String.join("; ", tuned);
                boolean rebuilt = fleet.running(recipe.avdName()).isEmpty()
                        && rebuild(recipe, pc, avdHome, why, seen, progress, fleet);
                // Not rebuilt: other copies run (perhaps one started meanwhile), or the rebuild failed. A device still
                // built boots on its old settings; one the failed rebuild took away does not boot.
                if (!rebuilt) {
                    if (!ReferenceBuild.isBuilt(recipe, avdHome)) return Optional.empty();
                    progress.accept("The reference device " + recipe.displayName() + " is rebuilt once no run uses "
                            + "it (" + why + "); this run starts on its old settings");
                }
            }
            seen = REBUILDS.get();
            Attempt first = attempt(recipe, snapshot, pc, progress, sdk, emulator, adb, avdHome, host, fleet);
            if (first instanceof Drifted(String why)) {
                if (!rebuild(recipe, pc, avdHome, why, seen, progress, fleet)) return Optional.empty();
                Attempt again = attempt(recipe, snapshot, pc, progress, sdk, emulator, adb, avdHome, host, fleet);
                if (again instanceof Drifted(String still)) {
                    return failed(progress, "The reference device " + recipe.displayName()
                            + " is still not itself after a rebuild: " + still);
                }
                first = again;
            }
            return switch (first) {
                case Up(EmulatorInstance instance) -> Optional.of(instance);
                case Failed(String why) -> failed(progress, why);
                case Drifted(String why) -> failed(progress, why);
            };
        } catch (IOException e) {
            return failed(progress, "The reference device did not boot: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return failed(progress, "The reference device's boot was stopped");
        }
    }

    /** One copy booted and checked; stopped again unless it is {@link Up}. */
    private static Attempt attempt(ReferenceDevice recipe, String snapshot, PcSettings pc, Consumer<String> progress,
                                   Path sdk, Path emulator, Path adb, Path avdHome, Host host, Fleet fleet)
            throws IOException, InterruptedException {
        // A rebuild takes the layers with it: a game layer gone is installed again, not booted cold.
        if (!Files.isDirectory(snapshotFolder(avdHome, recipe, snapshot))) {
            return new Failed("The reference device " + recipe.displayName() + " has no layer " + snapshot
                    + ": install the game on it again");
        }
        OptionalInt reserved = fleet.reservePort();
        if (reserved.isEmpty()) return new Failed("No free emulator port for the reference device");
        int port = reserved.getAsInt();
        AVD.readLock().lockInterruptibly();
        try {
            Tools tools = new Tools(sdk, null, null, emulator, adb, avdHome, port, EmulatorGrpc.portFor(port));
            progress.accept("Starting the reference device " + recipe.displayName() + "…");
            windowScale(ReferenceBuild.avdFolder(avdHome, recipe), pc.scale(), host);
            Started started = host.start(command(emulator, recipe, snapshot, port, pc), tools.env());
            Attempt result = null;
            try {
                // A copy that dies is no proof against the snapshot (no KVM, a port taken meanwhile): an incompatible
                // snapshot boots cold and says so through gRPC, so only that rebuilds.
                result = ReferenceBuild.waitForBoot(tools, host, started, BOOT) ? check(recipe, snapshot, tools, host)
                        : new Failed(started.alive() ? "The reference device did not finish booting"
                        : "The emulator stopped while starting the reference device");
                return result;
            } finally {
                if (!(result instanceof Up)) ReferenceBuild.kill(tools, host, started);
            }
        } finally {
            AVD.readLock().unlock();
            fleet.release(port);
        }
    }

    /** {@code <avd>/snapshots/<snapshot>}, where the emulator keeps a saved snapshot. */
    static Path snapshotFolder(Path avdHome, ReferenceDevice recipe, String snapshot) {
        return ReferenceBuild.avdFolder(avdHome, recipe).resolve("snapshots").resolve(snapshot);
    }

    /**
     * Whether the booted copy is the reference: started from {@code snapshot}, holding the recipe's values. A layer that
     * does not load is {@link Failed}: rebuilding the reference would not bring it back.
     */
    static Attempt check(ReferenceDevice recipe, String snapshot, Tools tools, Host host)
            throws IOException, InterruptedException {
        SnapshotState state = host.snapshot(tools.grpcPort(), snapshot);
        if (state == SnapshotState.UNREACHABLE) {
            return new Failed("The emulator's gRPC did not answer on port " + tools.grpcPort());
        }
        if (state != SnapshotState.LOADED) {
            return snapshot.equals(ReferenceBuild.SNAPSHOT) ? new Drifted("its snapshot is " + state.displayName())
                    : new Failed("The layer " + snapshot + " of the reference device is " + state.displayName()
                    + ": install the game on it again");
        }
        Spawn.Completed read = host.run(READ, ReferenceBuild.shell(tools, Fingerprint.readScript(recipe)));
        if (read == null || !read.ok()) {
            return new Failed("The device's values were not read: " + ReferenceBuild.said(read));
        }
        Fingerprint now;
        try {
            now = Fingerprint.parse(recipe, read.output());
        } catch (IllegalArgumentException unread) {
            return new Failed(unread.getMessage());
        }
        Path avd = ReferenceBuild.avdFolder(tools.avdHome(), recipe);
        Optional<Fingerprint> built = host.read(avd.resolve(ReferenceBuild.FINGERPRINT_FILE))
                .flatMap(Fingerprint::fromJson);
        if (built.isEmpty()) return new Drifted("the fingerprint saved with its snapshot is missing");
        List<String> drift = now.drift(recipe, built.get());
        if (!drift.isEmpty()) return new Drifted(String.join("; ", drift));
        return new Up(AvdPlatform.instance(recipe.avdName(), tools.port(), EmulatorState.RUNNING, tools.emulator(),
                tools.adb()));
    }

    /**
     * Rebuilds {@code recipe} because of {@code why}; whether it now is built. A rebuild another run finished since this
     * one read {@code seen} counts as its own: it boots again on that.
     */
    private static boolean rebuild(ReferenceDevice recipe, PcSettings pc, Path avdHome, String why, int seen,
                                   Consumer<String> progress, Fleet fleet) throws InterruptedException {
        AVD.writeLock().lockInterruptibly();
        try {
            if (seen != ASKED && REBUILDS.get() != seen && ReferenceBuild.isBuilt(recipe, avdHome)) return true;
            // A rebuild starts the AVD afresh: its game layers go with it, and each game is installed again.
            Set<Integer> others = fleet.running(recipe.avdName());
            if (!others.isEmpty()) {
                progress.accept("The reference device " + recipe.displayName() + " needs a rebuild (" + why
                        + "), but other runs use it: it is rebuilt once none does");
                return false;
            }
            progress.accept("Rebuilding the reference device " + recipe.displayName() + ": " + why);
            Diag.log("[Reference] rebuilding " + recipe.avdName() + ": " + why);
            return switch (fleet.rebuild(recipe, pc, progress)) {
                case ReferenceBuild.Built built -> {
                    REBUILDS.incrementAndGet();
                    yield true;
                }
                case ReferenceBuild.Licence(String text) -> {
                    progress.accept("A licence of the Android SDK is to be accepted first:\n" + text);
                    yield false;
                }
                case ReferenceBuild.Failed(String reason) -> {
                    progress.accept("The reference device could not be rebuilt: " + reason);
                    yield false;
                }
            };
        } finally {
            AVD.writeLock().unlock();
        }
    }

    private static <T> Optional<T> failed(Consumer<String> progress, String why) {
        Diag.log("[Reference] " + why);
        progress.accept(why);
        return Optional.empty();
    }
}
