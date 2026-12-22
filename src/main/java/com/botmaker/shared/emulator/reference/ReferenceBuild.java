// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Diag;
import com.botmaker.shared.Spawn;
import com.botmaker.shared.emulator.AndroidSdk;
import com.botmaker.shared.emulator.CpuAbi;
import com.botmaker.shared.emulator.EmulatorGrpc;
import com.botmaker.shared.emulator.NoSwap;
import com.botmaker.shared.emulator.QuietRun;
import com.botmaker.shared.emulator.EmulatorGrpc.SnapshotState;
import com.botmaker.shared.emulator.EmulatorInstall;
import com.botmaker.shared.emulator.reference.DeviceSetting.Key;
import com.botmaker.shared.emulator.reference.DeviceSetting.Namespace;
import com.botmaker.shared.emulator.reference.ReferenceDevice.GooglePlay;
import com.botmaker.shared.emulator.reference.ReferenceDevice.SystemImage;
import com.botmaker.shared.tools.UserDirs;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds a reference device on this PC from its recipe: installs the image, creates the AVD, boots it cold, sets every
 * recipe value, reads them all back and saves the snapshot {@value #SNAPSHOT} with its {@link Fingerprint} beside it.
 * Nothing here is ever published: each PC builds its own (the image's licence, and a snapshot is tied to its emulator
 * and host).
 *
 * <p>It never installs a package itself (no {@code --update}, no {@code pm install}): only Play updates itself and Play
 * services, to the versions the recipe names ({@link ReferenceDevice.GooglePlay}), and is then disabled. It never
 * accepts a licence for the user, and refuses an image whose revision is not the recipe's, since {@code sdkmanager}
 * installs only the newest one.
 */
public final class ReferenceBuild {

    /** The snapshot a run boots from. */
    public static final String SNAPSHOT = "reference";
    /** The file beside the AVD's snapshots that says what {@value #SNAPSHOT} holds. */
    public static final String FINGERPRINT_FILE = "fingerprint.json";

    private static final Duration SHORT = Duration.ofSeconds(30);
    private static final Duration INSTALL = Duration.ofMinutes(45);
    private static final Duration BOOT = Duration.ofMinutes(10);
    private static final Duration POLL = Duration.ofSeconds(2);
    private static final Duration STOP = Duration.ofSeconds(30);
    /** How often the build reads Play's versions while it updates. */
    private static final Duration PLAY_POLL = Duration.ofSeconds(10);
    /**
     * How long Play may update nothing before the build gives up. A brand-new device checks in with Google first:
     * on 2026-12-06 Play had not started its self-update after 10 minutes.
     */
    static final Duration PLAY_STILL = Duration.ofMinutes(25);
    /** How long the update may take in all, however much it moves. */
    static final Duration PLAY_LONGEST = Duration.ofMinutes(60);
    /** Every how many polls Play is opened again, in case it closed. */
    private static final int PLAY_REOPEN = 6;

    /** How many times the settings are written and read back before the build gives up. */
    private static final int APPLY_ROUNDS = 3;
    /**
     * How long a round waits before writing again: on the build's first boot something resets
     * {@code accelerometer_rotation} after it was written (seen on android-34, 2026-12-06), never on a later boot.
     */
    private static final Duration SETTLE = Duration.ofSeconds(15);
    /** How long compiling every app may take: minutes on a fresh image. */
    private static final Duration DEXOPT = Duration.ofMinutes(20);
    /** How long a device must stay quiet before its snapshot is saved, and how often it is read meanwhile. */
    static final Duration QUIET_FOR = Duration.ofSeconds(60);
    static final Duration QUIET_POLL = Duration.ofSeconds(10);
    /** The longest wait for a device to quiet: one that never does is saved as it is. */
    static final Duration QUIET_LONGEST = Duration.ofMinutes(10);
    /** A one-minute load average under this is quiet: the guest's 4 cores mostly idle. */
    static final double QUIET_LOAD = 2.0;

    /**
     * Three recipe settings Android derives from state of its own, so writing them does nothing: each is set by its own
     * command and stays in the recipe only to be read back. {@code uimode night no} writes nothing when the mode already
     * reads no, as on a fresh device, so it goes to yes first; {@code zen_mode} written is put back by
     * {@code NotificationManager}, and {@code set_dnd none} is its 2, no interruptions (2026-12-06).
     */
    static final Map<Key, String> OWN_COMMAND = Map.of(
            new Key(Namespace.SECURE, "navigation_mode"),
            "cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton",
            new Key(Namespace.SECURE, "ui_night_mode"), "cmd uimode night yes && cmd uimode night no",
            new Key(Namespace.GLOBAL, "zen_mode"), "cmd notification set_dnd none");

    private ReferenceBuild() {}

    /** How a build ended. */
    public sealed interface Result permits Built, Licence, Failed {}

    /** The snapshot is saved, holding {@code fingerprint}. */
    public record Built(Fingerprint fingerprint) implements Result {}

    /** {@code sdkmanager} needs a licence the user has not accepted: show {@code text}, nothing was installed. */
    public record Licence(String text) implements Result {}

    /** The build stopped; {@code reason} is for a person. */
    public record Failed(String reason) implements Result {}

    /** Whether {@code recipe}'s snapshot and its fingerprint are on this PC. */
    public static boolean isBuilt(ReferenceDevice recipe) {
        return isBuilt(recipe, AndroidSdk.avdHome());
    }

    static boolean isBuilt(ReferenceDevice recipe, Path avdHome) {
        Path avd = avdFolder(avdHome, recipe);
        return Files.isDirectory(avd.resolve("snapshots").resolve(SNAPSHOT))
                && Files.isRegularFile(avd.resolve(FINGERPRINT_FILE));
    }

    /** {@code <avdHome>/<avdName>.avd}. */
    public static Path avdFolder(Path avdHome, ReferenceDevice recipe) {
        return avdHome.resolve(recipe.avdName() + ".avd");
    }

    /**
     * Builds {@code recipe} for a PC of processor kind {@code abi} with this PC's memory and cores {@code pc}, saying
     * each step to {@code progress}.
     */
    public static Result build(ReferenceDevice recipe, CpuAbi abi, PcSettings pc, Consumer<BuildStep> progress) {
        Optional<Path> sdk = AndroidSdk.home();
        if (sdk.isEmpty()) return new Failed("No Android SDK on this PC");
        Optional<Path> sdkmanager = AndroidSdk.tool(AndroidSdk.Tool.SDKMANAGER);
        Optional<Path> avdmanager = AndroidSdk.tool(AndroidSdk.Tool.AVDMANAGER);
        if (sdkmanager.isEmpty() || avdmanager.isEmpty()) {
            return new Failed("The Android SDK's command-line tools are not installed (cmdline-tools;latest)");
        }
        // The SDK's own adb only: another one (a distribution's /usr/bin/adb) restarts the server and breaks capture.
        Optional<Path> adb = AndroidSdk.adb();
        if (adb.isEmpty()) return new Failed("The Android SDK's platform-tools are not installed");
        Objects.requireNonNull(progress, "progress");
        // A build formats the data disk and writes its snapshot: never on a host disk that is nearly full. The emulator
        // makes the disk only with 1.2 times its size free, so a PC short of space gets a smaller one.
        ReferenceDevice made = recipe;
        OptionalLong free = HostDisk.free(AndroidSdk.avdHome());
        if (free.isPresent()) {
            if (HostDisk.check(AndroidSdk.avdHome(), free.getAsLong()) instanceof HostDisk.Full full) {
                return new Failed(full.words());
            }
            OptionalInt disk = HostDisk.dataDiskGb(recipe.dataDiskGb(), free.getAsLong());
            if (disk.isEmpty()) return new Failed(HostDisk.tooFullToBuild(free.getAsLong(), recipe.dataDiskGb()));
            if (disk.getAsInt() != recipe.dataDiskGb()) {
                progress.accept(BuildStep.SMALLER_DATA_DISK);
                Diag.log("[Reference] " + recipe.avdName() + " gets a " + disk.getAsInt() + " GB data disk, not "
                        + recipe.dataDiskGb() + " GB: this PC has too little free space");
                made = recipe.withDataDiskGb(disk.getAsInt());
            }
        }
        // The recipe's own emulator build, never Android Studio's: an update there must not move the pixels.
        progress.accept(BuildStep.FETCH_EMULATOR);
        Path emulator;
        switch (EmulatorDownload.fetch(recipe.emulator(), said -> {})) {
            case EmulatorDownload.Ready(Path binary) -> emulator = binary;
            case EmulatorDownload.Refused(String why) -> {
                return new Failed(why);
            }
        }
        // Reserved as a boot's is, gRPC port and all: a copy booting meanwhile must not be handed the same one.
        OptionalInt port = ReferenceBoot.Fleet.REAL.reservePort();
        if (port.isEmpty()) return new Failed("No free emulator port");
        try {
            Tools tools = new Tools(sdk.get(), sdkmanager.get(), avdmanager.get(), emulator, adb.get(),
                    AndroidSdk.avdHome(), port.getAsInt(), EmulatorGrpc.portFor(port.getAsInt()));
            return build(made, abi, pc, progress, tools, Host.REAL);
        } finally {
            ReferenceBoot.Fleet.REAL.release(port.getAsInt());
        }
    }

    /**
     * Where each command is, and the console and gRPC ports the build's emulator takes. {@code emulator} is the
     * recipe's pinned build ({@link EmulatorDownload}), {@code sdk} the Android SDK holding the system image.
     */
    record Tools(Path sdk, Path sdkmanager, Path avdmanager, Path emulator, Path adb, Path avdHome, int port,
                 int grpcPort) {
        String serial() {
            return "emulator-" + port;
        }

        /**
         * What the pinned emulator is started with: it lives in BotMaker's cache, outside any SDK, so it is told
         * where the SDK (the system image) and the AVDs are, and its temp folder ({@link #TMP}), one per port below
         * the cache, which {@link Host#REAL} empties before the start. A read-only copy writes its disk overlay there;
         * in the default {@code /tmp/android-<user>/}, a tmpfs on Fedora, each copy a run killed left hundreds of MB
         * of memory behind (2026-12-07: 24 of them, 2.1 GB).
         */
        Map<String, String> env() {
            Map<String, String> env = new LinkedHashMap<>(Map.of("ANDROID_HOME", sdk.toString(),
                    "ANDROID_SDK_ROOT", sdk.toString(), "ANDROID_AVD_HOME", avdHome.toString()));
            // No port, no folder of its own: a shared one would be emptied under another copy.
            if (port > 0) {
                env.put(TMP, UserDirs.cache().resolve("emulator-tmp").resolve(String.valueOf(port)).toString());
            }
            return Map.copyOf(env);
        }

        /** These tools for an emulator on console {@code consolePort}. */
        Tools onPort(int consolePort) {
            return new Tools(sdk, sdkmanager, avdmanager, emulator, adb, avdHome, consolePort,
                    EmulatorGrpc.portFor(consolePort));
        }

        /** The emulator's temp folder variable. */
        static final String TMP = "ANDROID_TMP";

        /** {@code folder} made empty; none when it cannot be, and the emulator keeps its own default. */
        static Optional<Path> freshTmp(Path folder) {
            try {
                if (Files.isDirectory(folder)) {
                    try (var walk = Files.walk(folder)) {
                        for (Path each : walk.sorted(Comparator.reverseOrder()).toList()) {
                            if (!each.equals(folder)) Files.deleteIfExists(each);
                        }
                    }
                }
                return Optional.of(Files.createDirectories(folder));
            } catch (IOException e) {
                Diag.log("[Reference] temp folder " + folder + " not emptied, the emulator keeps its own: " + e);
                return Optional.empty();
            }
        }
    }

    /** What the build does to this PC: run, start, write and wait, so a test can stand in for it. */
    interface Host {
        /** {@code command} run to its end; {@code null} past {@code timeout}. */
        Spawn.Completed run(Duration timeout, List<String> command) throws IOException, InterruptedException;

        /** As {@link #run(Duration, List)}, {@code input} written to the command before its input closes. */
        default Spawn.Completed run(Duration timeout, List<String> command, String input)
                throws IOException, InterruptedException {
            return run(timeout, command);
        }

        /** {@code command} started and left running, {@code env} on top of this process's environment. */
        Started start(List<String> command, Map<String, String> env) throws IOException;

        void write(Path file, String text) throws IOException;

        /** The file's text; empty when there is none. */
        Optional<String> read(Path file) throws IOException;

        /** Now, in nanoseconds, for deadlines. */
        long nanoTime();

        void pause(Duration duration) throws InterruptedException;

        /** How the snapshot {@code id} stands in the emulator whose gRPC answers on {@code grpcPort}. */
        SnapshotState snapshot(int grpcPort, String id);

        /** Saves that emulator's running device as the snapshot {@code id}; whether it did. */
        boolean save(int grpcPort, String id);

        /** Deletes that emulator's snapshot {@code id}; whether it did. */
        boolean delete(int grpcPort, String id);

        Host REAL = new Host() {
            @Override
            public Spawn.Completed run(Duration timeout, List<String> command)
                    throws IOException, InterruptedException {
                return Spawn.run(timeout, command);
            }

            @Override
            public Spawn.Completed run(Duration timeout, List<String> command, String input)
                    throws IOException, InterruptedException {
                return Spawn.run(timeout, command, input);
            }

            @Override
            public Started start(List<String> command, Map<String, String> env) throws IOException {
                // Started only when no emulator holds its port, so what is in its temp folder is a dead copy's.
                Map<String, String> told = new LinkedHashMap<>(env);
                String tmp = told.remove(Tools.TMP);
                if (tmp != null) Tools.freshTmp(Path.of(tmp)).ifPresent(made -> told.put(Tools.TMP, made.toString()));
                Process process = Spawn.detached(NoSwap.guarded(command), told);
                return new Started() {
                    @Override
                    public boolean alive() {
                        return process.isAlive();
                    }

                    @Override
                    public void stop() throws InterruptedException {
                        if (process.waitFor(STOP.toMillis(), TimeUnit.MILLISECONDS)) return;
                        List<ProcessHandle> tree = process.descendants().toList();
                        process.destroyForcibly();
                        tree.forEach(ProcessHandle::destroyForcibly);
                    }
                };
            }

            @Override
            public void write(Path file, String text) throws IOException {
                Files.createDirectories(file.getParent());
                // Whole or not at all: an emulator starting meanwhile never reads a truncated file.
                Path next = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");
                try {
                    Files.writeString(next, text);
                    Files.move(next, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } finally {
                    Files.deleteIfExists(next);
                }
            }

            @Override
            public Optional<String> read(Path file) throws IOException {
                return Files.isRegularFile(file) ? Optional.of(Files.readString(file)) : Optional.empty();
            }

            @Override
            public long nanoTime() {
                return System.nanoTime();
            }

            @Override
            public void pause(Duration duration) throws InterruptedException {
                Thread.sleep(duration);
            }

            @Override
            public SnapshotState snapshot(int grpcPort, String id) {
                try (EmulatorGrpc grpc = EmulatorGrpc.open(grpcPort)) {
                    return grpc.snapshot(id);
                }
            }

            @Override
            public boolean save(int grpcPort, String id) {
                try (EmulatorGrpc grpc = EmulatorGrpc.open(grpcPort)) {
                    return grpc.save(id);
                }
            }

            @Override
            public boolean delete(int grpcPort, String id) {
                try (EmulatorGrpc grpc = EmulatorGrpc.open(grpcPort)) {
                    return grpc.delete(id);
                }
            }
        };
    }

    /** A started emulator. */
    interface Started {
        boolean alive();

        /** Waits a while for it to end after {@code emu kill}, then ends its whole process tree. */
        void stop() throws InterruptedException;
    }

    static Result build(ReferenceDevice recipe, CpuAbi abi, PcSettings pc, Consumer<BuildStep> progress, Tools tools,
                        Host host) {
        Objects.requireNonNull(progress, "progress");
        Optional<SystemImage> image = recipe.image(abi);
        if (image.isEmpty()) {
            return new Failed("The reference " + recipe.displayName() + " has no image for " + abi.displayName());
        }
        try {
            progress.accept(BuildStep.INSTALL_IMAGE);
            Result installed = install(image.get(), recipe, tools, host);
            if (installed != null) return installed;

            progress.accept(BuildStep.CREATE_AVD);
            Path avd = avdFolder(tools.avdHome(), recipe);
            // --force: the AVD is BotMaker's own, named for this recipe version, and a build always starts it afresh.
            // No device profile (-d): the recipe's config.ini keys are every hardware value. avdmanager then asks
            // whether to make a custom one, and throws on end of input, so it is told no (seen 2026-12-06).
            Spawn.Completed created = host.run(SHORT, List.of(tools.avdmanager().toString(), "create", "avd",
                    "-n", recipe.avdName(), "-k", image.get().sdkPackage(), "-p", avd.toString(), "--force"), "no\n");
            if (created == null || !created.ok()) return new Failed("The AVD was not created: " + said(created));
            Path config = avd.resolve("config.ini");
            host.write(config, merged(host.read(config).orElse(""), AvdIni.lines(recipe, abi, pc)));

            progress.accept(BuildStep.COLD_BOOT);
            List<String> boot = new ArrayList<>(List.of(tools.emulator().toString(), "-avd", recipe.avdName(),
                    "-port", Integer.toString(tools.port())));
            boot.addAll(EmulatorGrpc.arguments(tools.port()));
            boot.addAll(List.of("-gpu", recipe.gpu().id(), "-no-snapshot-load", "-no-snapshot-save", "-no-boot-anim",
                    "-no-window", "-no-audio", "-change-locale", recipe.locale(), "-timezone", recipe.timezone()));
            Started emulator = host.start(List.copyOf(boot), tools.env());
            try {
                return booted(recipe, progress, tools, host, avd, emulator);
            } finally {
                kill(tools, host, emulator);
            }
        } catch (IOException e) {
            return new Failed("The build stopped: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Failed("The build was stopped");
        }
    }

    /** The image at the recipe's revision, installed if missing; {@code null} when it is, else why not. */
    private static Result install(SystemImage image, ReferenceDevice recipe, Tools tools, Host host)
            throws IOException, InterruptedException {
        OptionalInt revision = installedRevision(image, tools, host);
        if (revision.isEmpty()) {
            Spawn.Completed install = host.run(INSTALL, List.of(tools.sdkmanager().toString(),
                    "--sdk_root=" + tools.sdk(), "--install", image.sdkPackage()));
            if (install == null) return new Failed("Installing " + image.sdkPackage() + " took too long");
            Optional<String> licence = licence(install.output());
            if (licence.isPresent()) return new Licence(licence.get());
            if (!install.ok()) return new Failed("sdkmanager refused " + image.sdkPackage() + ": " + said(install));
            revision = installedRevision(image, tools, host);
            if (revision.isEmpty()) return new Failed(image.sdkPackage() + " is not installed after sdkmanager ran");
        }
        if (revision.getAsInt() != image.revision()) {
            return new Failed(image.sdkPackage() + " is revision " + revision.getAsInt() + "; the reference "
                    + recipe.displayName() + " was made on revision " + image.revision()
                    + ", so this image needs a new reference version");
        }
        return null;
    }

    private static OptionalInt installedRevision(SystemImage image, Tools tools, Host host)
            throws IOException, InterruptedException {
        Spawn.Completed listed = host.run(Duration.ofMinutes(2), List.of(tools.sdkmanager().toString(),
                "--sdk_root=" + tools.sdk(), "--list_installed"));
        return listed == null ? OptionalInt.empty() : revisionIn(listed.output(), image.sdkPackage());
    }

    /**
     * {@code config.ini} as avdmanager wrote it ({@code existing}) with the recipe's {@code lines} in place of the same
     * keys, and the recipe's other keys added: avdmanager's own (the data partition, the sensors) stay.
     */
    static String merged(String existing, List<String> lines) {
        Map<String, String> keys = new LinkedHashMap<>();
        for (String line : existing.split("\\R")) {
            int eq = line.indexOf('=');
            if (eq > 0) keys.put(line.substring(0, eq).strip(), line.substring(eq + 1).strip());
        }
        for (String line : lines) {
            int eq = line.indexOf('=');
            if (eq > 0) keys.put(line.substring(0, eq).strip(), line.substring(eq + 1).strip());
        }
        StringBuilder out = new StringBuilder();
        keys.forEach((key, value) -> out.append(key).append('=').append(value).append('\n'));
        return out.toString();
    }

    /**
     * The revision {@code sdkmanager --list_installed} gives {@code sdkPackage}, its table's second column. The older
     * tool draws the table with {@code |} and names {@code system-images;android-34;…}; cmdline-tools 24, which hands
     * {@code sdkmanager} to the {@code android} command, spaces its columns and names {@code system-images/android-34/…}
     * with the revision as {@code 14.0.0} (seen 2026-12-06).
     */
    static OptionalInt revisionIn(String listed, String sdkPackage) {
        String slashed = sdkPackage.replace(';', '/');
        for (String line : listed.split("\\R")) {
            String[] columns = line.contains("|") ? line.split("\\|") : line.strip().split("\\s{2,}");
            if (columns.length >= 2 && (columns[0].strip().equals(sdkPackage) || columns[0].strip().equals(slashed))) {
                Matcher number = Pattern.compile("\\d+").matcher(columns[1]);
                if (number.find()) return OptionalInt.of(Integer.parseInt(number.group()));
            }
        }
        return OptionalInt.empty();
    }

    /**
     * The licence text {@code sdkmanager} asked the user to accept, when it did: with no answer on its input it
     * prints the text, then {@code Accept? (y/N)}, and skips the package.
     */
    static Optional<String> licence(String output) {
        int accept = output.indexOf("Accept? (y/N)");
        if (accept < 0 && !output.contains("license is not accepted")
                && !output.contains("licenses or those of the packages")) {
            return Optional.empty();
        }
        int start = output.indexOf("License ");
        if (start >= 0 && accept > start) return Optional.of(output.substring(start, accept).strip());
        // Some versions print no terms, only that one is missing: say how to read and accept them.
        return Optional.of("A licence of the Android SDK is not accepted yet. Read and accept it with "
                + "\"sdkmanager --licenses\".\n\n" + output.strip());
    }

    /** From the running cold boot to the saved snapshot. */
    private static Result booted(ReferenceDevice recipe, Consumer<BuildStep> progress, Tools tools, Host host,
                                 Path avd, Started emulator) throws IOException, InterruptedException {
        if (!waitForBoot(tools, host, emulator, BOOT)) {
            return new Failed(emulator.alive() ? "The emulator did not finish booting"
                    : "The emulator stopped while booting");
        }

        Fingerprint fingerprint = null;
        for (int round = 1; fingerprint == null; round++) {
            if (round > 1) host.pause(SETTLE);
            progress.accept(BuildStep.APPLY_SETTINGS);
            for (DeviceSetting setting : recipe.settings()) {
                String own = OWN_COMMAND.get(setting.key());
                String command = own != null ? own : "settings put " + setting.key().namespace().id() + " "
                        + setting.key().name() + " " + setting.value();
                Spawn.Completed done = host.run(SHORT, shell(tools, command));
                if (done == null || !done.ok()) return new Failed("Setting " + setting.key() + " failed: " + said(done));
            }
            progress.accept(BuildStep.FIRST_RUN);
            // No first-run prompt has been seen on this image yet; a prompt met later joins here, found by its words.
            for (String command : List.of("input keyevent KEYCODE_WAKEUP", "wm dismiss-keyguard",
                    "input keyevent KEYCODE_HOME")) {
                host.run(SHORT, shell(tools, command));
            }

            if (round == 1) {
                progress.accept(BuildStep.UPDATE_PLAY);
                Result frozen = playUpdatedThenFrozen(recipe.play(), tools, host);
                if (frozen != null) return frozen;
            }

            progress.accept(BuildStep.READ_BACK);
            Spawn.Completed read = host.run(Duration.ofMinutes(1), shell(tools, Fingerprint.readScript(recipe)));
            if (read == null || !read.ok()) return new Failed("The device's values were not read: " + said(read));
            Fingerprint found;
            try {
                found = Fingerprint.parse(recipe, read.output());
            } catch (IllegalArgumentException unread) {
                return new Failed(unread.getMessage());
            }
            List<String> mismatches = found.mismatches(recipe);
            if (mismatches.isEmpty()) {
                fingerprint = found;
            } else if (round == APPLY_ROUNDS) {
                return new Failed("The device is not the reference: " + String.join("; ", mismatches));
            }
        }

        progress.accept(BuildStep.QUIET_DOWN);
        quietDown(tools, host);

        progress.accept(BuildStep.SAVE_SNAPSHOT);
        if (!host.save(tools.grpcPort(), SNAPSHOT)) return new Failed("The emulator did not save the snapshot");

        progress.accept(BuildStep.WRITE_FINGERPRINT);
        host.write(avd.resolve(FINGERPRINT_FILE), fingerprint.toJson());
        return new Built(fingerprint);
    }

    /**
     * The device's first-boot work done before the snapshot holds it (2026-12-07, the user's call): the snapshot is the
     * RAM of that moment, and every copy resumed it. Saved one minute after a cold boot, it held Play services' setup,
     * apps still compiling and a System UI that had just stopped answering, so each copy started in that storm and
     * Android said "System UI isn't responding". Google's idle apps are turned off ({@link QuietRun#calmCommands}),
     * every app is compiled now ({@code cmd package bg-dexopt-job}, the job Android otherwise runs later while idle),
     * and the device is waited on until its load is low and no app stopped answering for {@link #QUIET_FOR}, at most
     * {@link #QUIET_LONGEST}; then any dialog is closed. A device that never quiets is saved as it is, as before.
     */
    private static void quietDown(Tools tools, Host host) throws IOException, InterruptedException {
        for (String command : QuietRun.calmCommands()) host.run(SHORT, shell(tools, command));
        host.run(DEXOPT, shell(tools, "cmd package bg-dexopt-job"));
        int anrs = -1;
        Duration quiet = Duration.ZERO;
        for (Duration waited = Duration.ZERO; waited.compareTo(QUIET_LONGEST) < 0 && quiet.compareTo(QUIET_FOR) < 0;
                waited = waited.plus(QUIET_POLL)) {
            Spawn.Completed read = host.run(SHORT, shell(tools,
                    "cat /proc/loadavg; logcat -d -b events | grep -c am_anr"));
            // Read whatever the exit: grep -c exits 1 on a count of 0, the calm answer; parse refuses anything else.
            Optional<Quiet> now = read == null ? Optional.empty() : Quiet.parse(read.output());
            boolean calm = now.isPresent() && now.get().load() < QUIET_LOAD && now.get().anrs() == anrs;
            quiet = calm ? quiet.plus(QUIET_POLL) : Duration.ZERO;
            anrs = now.map(Quiet::anrs).orElse(-1);
            if (quiet.compareTo(QUIET_FOR) < 0) host.pause(QUIET_POLL);
        }
        for (String command : List.of("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS",
                "input keyevent KEYCODE_HOME")) {
            host.run(SHORT, shell(tools, command));
        }
    }

    /** One read of the device while it quiets: its one-minute load and how many times an app stopped answering. */
    record Quiet(double load, int anrs) {
        /** {@code cat /proc/loadavg} then a count, each on its line; empty when either is missing. */
        static Optional<Quiet> parse(String output) {
            String[] lines = output.strip().split("\\R");
            if (lines.length < 2) return Optional.empty();
            try {
                return Optional.of(new Quiet(Double.parseDouble(lines[0].strip().split("\\s+")[0]),
                        Integer.parseInt(lines[lines.length - 1].strip())));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }
    }

    /**
     * Play opened and left to update itself and Play services, with no account signed in, until both are the
     * recipe's, then disabled, so no copy of the snapshot updates anything however long it runs (2026-12-06: v1's
     * restrict-background cut never held, since that list applies only under Data Saver). A newer version than the
     * recipe's refuses the build, and so does {@link #PLAY_STILL} of Play updating nothing.
     */
    private static Result playUpdatedThenFrozen(GooglePlay wanted, Tools tools, Host host)
            throws IOException, InterruptedException {
        String open = "monkey -p " + Fingerprint.VENDING + " -c android.intent.category.LAUNCHER 1";
        String services = "";
        String store = "";
        String downloads = "";
        long started = host.nanoTime();
        long still = started + PLAY_STILL.toNanos();
        for (int poll = 1; ; poll++) {
            String nowServices = version(tools, host, Fingerprint.GMS);
            String nowStore = version(tools, host, Fingerprint.VENDING);
            // A download moves no version until it is installed: its install session's progress is Play at work too.
            String nowDownloads = sessions(tools, host);
            if (host.nanoTime() - started > PLAY_LONGEST.toNanos()) {
                return new Failed("Google Play took over " + PLAY_LONGEST.toMinutes() + " minutes to update: Play"
                        + " services is " + nowServices + ", the Play Store " + nowStore + ", the reference wants "
                        + wanted.playServices() + " and " + wanted.playStore());
            }
            if (nowServices.isEmpty() || nowStore.isEmpty()) {
                // An unread version (adb busy, Play restarting) says nothing moved or stood still.
                host.pause(PLAY_POLL);
                continue;
            }
            if (GooglePlay.newer(nowServices, wanted.playServices()) || GooglePlay.newer(nowStore, wanted.playStore())) {
                return new Failed("Google Play served Play services " + nowServices + " and Play Store " + nowStore
                        + ", newer than this reference's " + wanted.playServices() + " and " + wanted.playStore()
                        + ": Play serves only its newest versions, so this reference can no longer be built on a new"
                        + " PC, and a new version of it is needed");
            }
            if (nowServices.equals(wanted.playServices()) && nowStore.equals(wanted.playStore())) break;
            if (!nowServices.equals(services) || !nowStore.equals(store) || !nowDownloads.equals(downloads)) {
                services = nowServices;
                store = nowStore;
                downloads = nowDownloads;
                still = host.nanoTime() + PLAY_STILL.toNanos();
            } else if (host.nanoTime() > still) {
                return new Failed("Google Play updated nothing for " + PLAY_STILL.toMinutes() + " minutes: Play"
                        + " services is " + nowServices + ", the Play Store " + nowStore + ", the reference wants "
                        + wanted.playServices() + " and " + wanted.playStore() + ". Is this PC online?");
            }
            // Play updates from the front: opened once the versions are short of the recipe's (never when they already
            // are, so nothing starts before it is disabled), and again now and then in case it closed.
            if (poll % PLAY_REOPEN == 1) host.run(SHORT, shell(tools, open));
            host.pause(PLAY_POLL);
        }
        host.run(SHORT, shell(tools, "pm disable-user --user 0 " + Fingerprint.VENDING));
        Spawn.Completed off = host.run(SHORT, shell(tools, "pm list packages -d " + Fingerprint.VENDING));
        if (off == null || !off.output().contains("package:" + Fingerprint.VENDING)) {
            return new Failed("Google Play could not be disabled: " + said(off));
        }
        host.run(SHORT, shell(tools, "input keyevent KEYCODE_HOME"));
        return null;
    }

    /** The progress of every open install session of Play services or the Play Store, as one comparable text. */
    private static String sessions(Tools tools, Host host) throws IOException, InterruptedException {
        Spawn.Completed read = host.run(SHORT, shell(tools, EmulatorInstall.ACTIVE_SESSIONS));
        String open = read == null ? "" : read.output();
        return EmulatorInstall.sessionProgress(open, Fingerprint.GMS).orElse("") + "|"
                + EmulatorInstall.sessionProgress(open, Fingerprint.VENDING).orElse("");
    }

    /** The version {@code packageName} is at, its first {@code versionName} (an update's, over the image's). */
    private static String version(Tools tools, Host host, String packageName) throws IOException, InterruptedException {
        Spawn.Completed read = host.run(SHORT, shell(tools, "dumpsys package " + packageName + " | grep versionName"));
        if (read == null) return "";
        String line = read.output().lines().map(String::strip).filter(l -> l.startsWith("versionName="))
                .findFirst().orElse("");
        return GooglePlay.versionOf(line.substring(line.indexOf('=') + 1));
    }

    /** Whether the device came up and Android finished booting within {@code within}, its process alive throughout. */
    static boolean waitForBoot(Tools tools, Host host, Started emulator, Duration within)
            throws IOException, InterruptedException {
        long deadline = host.nanoTime() + within.toNanos();
        while (emulator.alive() && host.nanoTime() < deadline) {
            Spawn.Completed booted = host.run(SHORT, shell(tools, "getprop sys.boot_completed"));
            if (booted != null && booted.output().strip().equals("1")) return true;
            host.pause(POLL);
        }
        return false;
    }

    /** Ends {@code emulator}: {@code emu kill}, then its whole process tree once it has had its while. */
    static void kill(Tools tools, Host host, Started emulator) throws InterruptedException {
        try {
            host.run(SHORT, adb(tools, "emu", "kill"));
        } catch (IOException notListed) {
            // ended below all the same
        } finally {
            emulator.stop();
        }
    }

    static List<String> adb(Tools tools, String... args) {
        List<String> command = new ArrayList<>(List.of(tools.adb().toString(), "-s", tools.serial()));
        command.addAll(List.of(args));
        return command;
    }

    static List<String> shell(Tools tools, String command) {
        return adb(tools, "shell", command);
    }

    static String said(Spawn.Completed done) {
        if (done == null) return "it took too long";
        String output = done.output().strip();
        return output.isEmpty() ? "exit " + done.exitCode() : output.lines().reduce((a, b) -> b).orElse(output);
    }
}
