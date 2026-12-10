// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator.reference;

import com.botmaker.shared.Spawn;
import com.botmaker.shared.emulator.EmulatorGrpc.SnapshotState;
import com.botmaker.shared.emulator.reference.KeptUpgrade.Copies;
import com.botmaker.shared.emulator.reference.KeptUpgrade.Copy;
import com.botmaker.shared.emulator.reference.KeptUpgrade.Upgrade;
import com.botmaker.shared.emulator.reference.ReferenceBuild.Tools;
import com.botmaker.shared.emulator.reference.ReferenceDevice.GooglePlay;
import com.botmaker.shared.emulator.reference.ReferenceDevice.Gpu;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A kept device moved in place to a newer version of its recipe, or refused, its version left as it was. */
class KeptUpgradeTest {

    private static final ReferenceDevice V1 = ReferenceBuildTest.laterPlay(ReferenceDevices.ANDROID_34_V1.recipe());
    /** v2 of the same image: newer Play services and WebView, the same Play Store. */
    private static final ReferenceDevice V2 = new ReferenceDevice(V1.id(), 2, V1.images(), V1.emulator(), V1.screen(),
            V1.ramMb(), V1.cores(), V1.gpu(), V1.locale(), V1.timezone(), V1.settings(),
            new GooglePlay("26.50.10", V1.play().playStore()), V1.dataDiskGb());
    private static final String V1_READ = ReferenceBuildTest.readBack(false);
    private static final String V2_READ = V1_READ
            .replace("versionName=26.46.33 (190800-1025939565)", "versionName=26.50.10 (190800-1)")
            .replace("com.google.android.webview, 113.0.5672.136", "com.google.android.webview, 120.0.1");

    @TempDir
    Path home;

    @Test
    void aNewerVersionOfTheSameImageIsInstalledInPlace() throws Exception {
        KeptDevice device = made(V1);
        FakeHost host = new FakeHost();
        AtomicBoolean stopped = new AtomicBoolean();
        List<String> said = new ArrayList<>();

        Upgrade upgrade = KeptUpgrade.to(device, V1, V2, kept(), copy(stopped), home, host, said::add);

        Upgrade.Done done = assertInstanceOf(Upgrade.Done.class, upgrade, upgrade.toString());
        assertEquals(2, done.device().on());
        assertEquals(1, done.device().version(), "the version it was made from stays");
        // the two that went up are pulled from the copy and installed over the kept device's; the Play Store is not
        assertTrue(host.ran("-s emulator-5562 shell pm path com.google.android.gms"), host.commands.toString());
        // WebView's package is the copy's own provider, read there
        assertTrue(host.ran("-s emulator-5562 shell pm path com.android.webview"), host.commands.toString());
        assertFalse(host.ran("pm path com.android.vending"), host.commands.toString());
        assertTrue(host.ran("-s emulator-5562 pull /data/app/com.google.android.gms/base.apk"),
                host.commands.toString());
        assertTrue(host.ran("-s emulator-5560 install-multiple -r "), host.commands.toString());
        assertTrue(host.ran("-s emulator-5560 install -r "), host.commands.toString());
        assertTrue(stopped.get(), "the copy is stopped");
        // its origin and its fingerprint are the newer version's
        Path folder = device.folder(home);
        assertEquals(2, KeptDevice.fromJson(Files.readString(folder.resolve(KeptDevices.ORIGIN))).orElseThrow().on());
        assertEquals("120.0.1", Fingerprint.fromJson(Files.readString(folder.resolve(ReferenceBuild.FINGERPRINT_FILE)))
                .orElseThrow().webView());
        assertFalse(Files.exists(home.resolve(KeptUpgrade.UPGRADE + device.avd())), "the pulled packages are gone");
        assertTrue(said.stream().anyMatch(s -> s.endsWith("is on " + V2.displayName())), said.toString());
    }

    @Test
    void anotherImageOrRendererIsRefused() throws Exception {
        KeptDevice device = made(V1);
        FakeHost host = new FakeHost();
        ReferenceDevice otherImage = new ReferenceDevice(V2.id(), 2, Map.of(), V2.emulator(), V2.screen(),
                V2.ramMb(), V2.cores(), V2.gpu(), V2.locale(), V2.timezone(), V2.settings(), V2.play(), V2.dataDiskGb());

        Upgrade image = KeptUpgrade.to(device, V1, otherImage, kept(), noCopy(), home, host, s -> {});
        Upgrade renderer = KeptUpgrade.to(device, V1, V2.drawnBy(Gpu.HOST), kept(), noCopy(), home, host, s -> {});
        // v2's 512 GB disk: a device made on v1's 10 GB keeps it, so it is never moved there in place.
        ReferenceDevice largerDisk = new ReferenceDevice(V2.id(), 2, V2.images(), V2.emulator(), V2.screen(),
                V2.ramMb(), V2.cores(), V2.gpu(), V2.locale(), V2.timezone(), V2.settings(), V2.play(), 512);
        Upgrade disk = KeptUpgrade.to(device, V1, largerDisk, kept(), noCopy(), home, host, s -> {});

        assertTrue(assertInstanceOf(Upgrade.Refused.class, image).why().contains("system image"), image.toString());
        assertTrue(assertInstanceOf(Upgrade.Refused.class, renderer).why().contains("draws"), renderer.toString());
        assertTrue(assertInstanceOf(Upgrade.Refused.class, disk).why().contains("data disk"), disk.toString());
        assertTrue(host.commands.isEmpty(), host.commands.toString());
        assertOnStill(device, 1);
    }

    @Test
    void anOlderVersionIsRefused() throws Exception {
        KeptDevice device = made(V2);
        FakeHost host = new FakeHost();

        Upgrade older = KeptUpgrade.to(device, V2, V1, kept(), noCopy(), home, host, s -> {});
        Upgrade same = KeptUpgrade.to(device, V2, V2, kept(), noCopy(), home, host, s -> {});

        assertTrue(assertInstanceOf(Upgrade.Refused.class, older).why().contains("never goes down"), older.toString());
        assertInstanceOf(Upgrade.Same.class, same);
        assertTrue(host.commands.isEmpty(), host.commands.toString());
        assertOnStill(device, 2);
    }

    @Test
    void aFailedInstallLeavesTheVersion() throws Exception {
        KeptDevice device = made(V1);
        FakeHost host = new FakeHost();
        host.installFails = true;
        AtomicBoolean stopped = new AtomicBoolean();

        Upgrade upgrade = KeptUpgrade.to(device, V1, V2, kept(), copy(stopped), home, host, s -> {});

        Upgrade.Refused refused = assertInstanceOf(Upgrade.Refused.class, upgrade, upgrade.toString());
        assertTrue(refused.why().contains("INSTALL_FAILED_INSUFFICIENT_STORAGE"), refused.why());
        assertTrue(stopped.get(), "the copy is stopped all the same");
        assertOnStill(device, 1);
        // its fingerprint stays v1's: nothing ran past the install
        assertEquals("113.0.5672.136", Fingerprint.fromJson(Files.readString(device.folder(home)
                .resolve(ReferenceBuild.FINGERPRINT_FILE))).orElseThrow().webView());
        assertFalse(host.ran("settings put"), host.commands.toString());
    }

    @Test
    void aFailedPullInstallsNothing() throws Exception {
        KeptDevice device = made(V1);
        FakeHost host = new FakeHost();
        host.pullFails = true;
        AtomicBoolean stopped = new AtomicBoolean();

        Upgrade upgrade = KeptUpgrade.to(device, V1, V2, kept(), copy(stopped), home, host, s -> {});

        assertTrue(assertInstanceOf(Upgrade.Refused.class, upgrade).why().contains("was not pulled"),
                upgrade.toString());
        assertFalse(host.ran(" install"), host.commands.toString());
        assertTrue(stopped.get());
        assertOnStill(device, 1);
    }

    @Test
    void nothingToPullStartsNoCopy() throws Exception {
        KeptDevice device = made(V1);
        FakeHost host = new FakeHost();
        host.before = V2_READ;

        Upgrade upgrade = KeptUpgrade.to(device, V1, V2, kept(), noCopy(), home, host, s -> {});

        assertEquals(2, assertInstanceOf(Upgrade.Done.class, upgrade, upgrade.toString()).device().on());
        assertFalse(host.ran(" install"), host.commands.toString());
    }

    @Test
    void aReferenceWithoutItsFingerprintIsRefused() throws Exception {
        KeptDevice device = made(V1);
        Files.delete(ReferenceBuild.avdFolder(home, V2).resolve(ReferenceBuild.FINGERPRINT_FILE));
        FakeHost host = new FakeHost();

        Upgrade upgrade = KeptUpgrade.to(device, V1, V2, kept(), noCopy(), home, host, s -> {});

        assertTrue(assertInstanceOf(Upgrade.Refused.class, upgrade).why().contains("fingerprint"), upgrade.toString());
        assertOnStill(device, 1);
    }

    /** A kept device on {@code on}, both references' fingerprints in their folders. */
    private KeptDevice made(ReferenceDevice on) throws IOException {
        KeptDevice device = new KeptDevice(KeptDevice.name(V1.avdName(), 1), 1, V1.id(), V1.version(), V1.gpu(),
                Instant.parse("2026-12-08T10:00:00Z"), on.version());
        Path folder = Files.createDirectories(device.folder(home));
        Files.writeString(folder.resolve(KeptDevices.ORIGIN), device.toJson());
        String read = on == V1 ? V1_READ : V2_READ;
        Files.writeString(folder.resolve(ReferenceBuild.FINGERPRINT_FILE), Fingerprint.parse(on, read).toJson());
        for (ReferenceDevice recipe : List.of(V1, V2)) {
            Path ref = Files.createDirectories(ReferenceBuild.avdFolder(home, recipe));
            Files.writeString(ref.resolve(ReferenceBuild.FINGERPRINT_FILE),
                    Fingerprint.parse(recipe, recipe == V1 ? V1_READ : V2_READ).toJson());
        }
        return device;
    }

    private void assertOnStill(KeptDevice device, int on) throws IOException {
        assertEquals(on, KeptDevice.fromJson(Files.readString(device.folder(home).resolve(KeptDevices.ORIGIN)))
                .orElseThrow().on());
    }

    private Tools kept() {
        return new Tools(home, null, null, home.resolve("emulator"), Path.of("adb"), home, 5560, 8560);
    }

    private Copies copy(AtomicBoolean stopped) {
        return (wanted, progress) -> Optional.of(new Copy(kept().onPort(5562), () -> stopped.set(true)));
    }

    private static Copies noCopy() {
        return (wanted, progress) -> {
            throw new AssertionError("no copy is started");
        };
    }

    /**
     * The kept device on 5560 reads {@link #before} until a package is installed, then v2's; the copy on 5562 has
     * Play services in two parts and WebView in one.
     */
    private static final class FakeHost implements ReferenceBuild.Host {
        final List<String> commands = new ArrayList<>();
        String before = V1_READ;
        boolean installed;
        boolean installFails;
        boolean pullFails;

        boolean ran(String part) {
            return commands.stream().anyMatch(c -> c.contains(part));
        }

        @Override
        public Spawn.Completed run(Duration timeout, List<String> command) {
            String line = String.join(" ", command);
            commands.add(line);
            if (line.contains("@@size")) return new Spawn.Completed(0, installed ? V2_READ : before);
            if (line.contains("pm path com.google.android.gms")) {
                return new Spawn.Completed(0, "package:/data/app/com.google.android.gms/base.apk\n"
                        + "package:/data/app/com.google.android.gms/split_config.x86_64.apk\n");
            }
            if (line.contains("grep 'Current WebView package'")) {
                return new Spawn.Completed(0, "Current WebView package (name, version): (com.android.webview, 120.0.1)\n");
            }
            if (line.contains("pm path com.android.webview")) {
                return new Spawn.Completed(0, "package:/data/app/com.android.webview/base.apk\n");
            }
            if (pullFails && line.contains(" pull ")) return new Spawn.Completed(1, "adb: error: remote object does not exist");
            if (line.contains(" install")) {
                if (installFails) return new Spawn.Completed(1, "Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]");
                installed = true;
                return new Spawn.Completed(0, "Success");
            }
            return new Spawn.Completed(0, "");
        }

        @Override
        public ReferenceBuild.Started start(List<String> command, Map<String, String> env) {
            throw new AssertionError("nothing starts");
        }

        @Override
        public void write(Path file, String text) throws IOException {
            Files.writeString(file, text);
        }

        @Override
        public Optional<String> read(Path file) throws IOException {
            return Files.isRegularFile(file) ? Optional.of(Files.readString(file)) : Optional.empty();
        }

        @Override
        public long nanoTime() {
            return 0;
        }

        @Override
        public void pause(Duration duration) {}

        @Override
        public SnapshotState snapshot(int grpcPort, String id) {
            throw new AssertionError();
        }

        @Override
        public boolean save(int grpcPort, String id) {
            throw new AssertionError();
        }

        @Override
        public boolean delete(int grpcPort, String id) {
            throw new AssertionError();
        }
    }
}
