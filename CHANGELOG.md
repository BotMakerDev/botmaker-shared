# Changelog

What each released version of `botmaker-shared` changes, in a few bullets. `ROADMAP.md` stays the detailed
engineering log; this is the short answer, and it is what `release.sh` publishes as the GitHub Release body.

**`release.sh` refuses to cut a version with no section here** (`check_changelog`, decide pass, before
anything is tagged). If the top section still says `## [Unreleased]`, rename it to the version being cut and
date it.

No bot ever names shared directly — it is a transitive dependency of the SDK — so this file is written for
whoever is debugging a capture, a launch or an OCR result, not for a bot author.

Sections are `## [x.y.z] — YYYY-MM-DD`, newest first.

## [0.14.1] — 2026-12-23

- **An emulator's control port is closed to the network** (2026-12-22): every emulator BotMaker starts (a copy of the
  reference device, a layer, a kept device, a build) took `-grpc <port>` alone, which listens on every network
  interface with no password, so anyone on the same network could see the device's screen and press on it while it
  ran. They now start with `-grpc-use-token` (`EmulatorGrpc.arguments`): the port listens on this PC only, and
  `EmulatorGrpc` sends the token the emulator wrote for this user (`EmulatorTokens`). An emulator started before the
  upgrade keeps its open port until it is stopped.

## [0.14.0] — 2026-12-21

- **GitHub sign-in uses the BotMaker OAuth App** (2026-12-21): `GitHubConfig.OAUTH_CLIENT_ID` is
  `Ov23liA6PnUPwbIlFWgs`, the app Firebase's GitHub provider holds, so a Studio account signed in with GitHub no
  longer fails with `INVALID_IDP_RESPONSE`. A GitHub token from the old app keeps working for publishing; signing in
  again gets one from the new app.
- **A run answers its own question** (2026-12-18): `TelemetryClient.answered(future, value)` takes a question the run
  answered in its own window, completes it and tells the host by an `Answer` frame, which the host reads with
  `TelemetryFrame.answer`; a host's later answer to it is dropped.
- **An ask carries a value's type and start** (2026-12-18): `TelemetryEvent.Ask` gains `type` and `start`, framed
  after the card's plugin, and kinds `value`, `one` and `ordered`; a frame without them still reads.
- **An AVD's frames come raw** (2026-12-15): `AdbEndpoint.Server.local()` is true for an `emulator-<port>` serial,
  the adb server's name for an emulator of this machine, so `AdbDevice.screencap` skips the device's PNG encode and
  the decode here (225–284 ms a frame down to ~195 ms on the reference device).
- **An emulator's boot is seen sooner** (2026-12-16): `EmulatorReadiness.awaitReady` asks every 500 ms, where it asked
  every 2 s and lost a second of each run's start on average.
- **The scrcpy fast path comes up** (2026-12-15): `ScrcpyChannel.open` read the device name before it opened the
  control socket, but the server writes the name only once every socket it was asked for is connected, so both
  sides waited for ever. Every `ScrcpyEmulatorSurface.grab` hung on its first bring-up, holding the surface's lock:
  🔭 Explore's live frame of a run never came, and the grab of the next run on that device hung behind it. The
  handshake now follows the server's order: the dummy byte, the control socket, then the name and the size.
- **The scrcpy fast path gives frames** (2026-12-15): from scrcpy 3 the size comes in a session packet (a packet
  header whose first bit is set) instead of two ints after the codec, which the header read as a negative width and
  refused; every packet's 12-byte header also reached `ffmpeg` with the H.264 it carries. Both are read now, and the
  decoder gets the Annex-B bytes alone. `-fflags nobuffer` made `ffmpeg` drop the packets it probed, the stream's
  parameters and first keyframe among them, so no picture ever came out (a fixed `-flags2 showall` gave grey ones):
  it is gone. A grab of a session is now the newest
  picture in microseconds, not an ADB screenshot of about a second.

## [0.13.0] — 2026-12-14

- **A press before any move goes where the pointer is** (2026-12-14): `XSendEventBackend` kept its own pointer at
  (0, 0) until a move or click placed it, so a bot's `Mouse.down(button)` with no move first pressed the top-left
  window instead of the one under the cursor. `button` and `scroll` now start the virtual pointer at the real one
  (`XQueryPointer`) when nothing placed it; after a move it stays the bot's, so a drag keeps working.
- **What Play services an app needs** (2026-12-11, plan `2026-12-11-working-game-app.md` phase 4):
  `AdbDevice.playServicesNeeded` reads an installed app's `com.google.android.gms.version` meta-data, an integer or
  a resource it references; `AdbDevice.logOf` reads what the app's running process logged.
- **Play's newest version is kept an hour; an update can run unattended** (2026-12-11, plan
  `2026-12-11-working-game-app.md` phase 3): `PlayDownload.newestVersionKept` answers from what Play said within the
  hour, per package and processors, a silent Play included but not an ask a stop cut short, kept in
  `<cache>/play-versions.tsv` for the next run's process (`newestVersion` still asks, and refreshes it).
  `AndroidInstall.updateUnattended` updates from the library, Play's files or an acknowledged APKPure only, and fails
  instead of opening the Play app or a store page. `ApkSigner.installed` now answers `Installed` (copied, and the
  signer verified at the device's own API level; a level not read is no reading), so a copied APK that does not
  verify is told from one not copied.

- **An install refuses a game from another signer or for another processor** (2026-12-11, plan
  `2026-12-11-working-game-app.md` phase 1): `ApkSigner` verifies an APK with Google's apksig 9.5.3 (a new
  dependency, from Google's Maven, now a repository of this pom) and answers its `Signer`: the SHA-256 of the signing
  certificate and of the keys it was rotated from, on this computer or installed on a device (copied once per install).
  An APK that does not verify, or whose v1, v2, v3 and v3.1 schemes name keys no rotation links, has none. `ApkFile`
  carries its `signer` and the `abis` of its native code. `EmulatorInstall.fromFile`, `Layers.fromFile` and
  `AndroidInstall` (`signedBy`) take the signer the game must have, blank for any, and refuse before installing an APK
  signed by another key, or built only for processors the device does not run. `ApkZip.Entry` sizes over 2 GB (an
  asset pack) are compared unsigned.

- **Reference v2, a 128 GB data disk** (2026-12-10, spec `2026-12-10-reference-data-disk-design.md`): a recipe names
  its data disk (`ReferenceDevice.dataDiskGb`), which `AvdIni` writes as `disk.dataPartition.size`; `ANDROID_34_V2` is
  v1 with 128 GB, sparse, and the newest version. The emulator makes the disk only with 1.2 times its size free, so a
  build on a PC short of space takes 64 or 32 GB and says so (`HostDisk.dataDiskGb`, `BuildStep.SMALLER_DATA_DISK`),
  and under about 48 GB free it is refused, saying how much to free. v1 writes no key and keeps the emulator's 10 GB, which cannot grow.
  A kept device is never moved in place to a version whose disk is another size (`KeptUpgrade`), and its disk use
  counts the blocks written (`du`), not a sparse file's length.
- **A start is refused while the host disk is nearly full** (2026-12-10): `HostDisk` reads the AVDs' disk before a
  reference boot, a launch, a kept start and a build; under 10 GB free it refuses, under 50 GB it says so, naming the
  three devices whose qcow2 holds the most.
- **Android's dialogs are read and answered beside the held shell** (2026-12-10): `AdbDevice.systemDialog()` reads on
  a stream of its own, capped at 10 s and closed after, `tapAside`/`keyAside` press the same way and
  `TreeReaders.dumpAside` dumps the tree so, so an input that waits on a hung app no longer hides its "isn't
  responding".
- **What a window shows of a kept device** (2026-12-08): `KeptDevices.running` (whether it is up, by adb) and
  `KeptDevices.diskUse` (its folder's bytes, a reflinked block counted whole).
- **A kept device is upgraded in place to a newer version of its recipe** (2026-12-08). `KeptUpgrade.to` moves a
  running kept device to the newer version of the same reference: the frozen packages (Play services, the Play Store,
  WebView) it has older than the newer reference are pulled from a copy of it (`pm path`, `adb pull`) and installed
  over its own (`adb install -r`), the newer recipe's values set, then the newer reference's fingerprint and the
  version it is on written in its folder. Nothing is wiped. Another system image or renderer, or an older version, is
  refused, and a failed step leaves the recorded version as it was.
- **A kept device's drift is set back after its boot** (2026-12-08). Once a kept device has booted, `KeptRepair`
  reads it against the recipe version it is on: each recipe setting that moved is set back by the command the build
  uses, display overrides are reset and Google Play is turned off again. A version that went up (Play services, the
  Play Store, WebView) is only noted, never uninstalled; the locale and time zone are noted when they moved. Accounts,
  games and their data are never touched. Each line goes to the start's log.
- **A kept device boots and lists as a place** (2026-12-08). `AvdPlatform` lists a kept device once, under its own
  AVD name, and starts it cold and writable on its recipe's pinned emulator build (`ReferenceBoot.keptCommand`:
  `-no-snapshot`, never `-read-only`). Before the start, this PC's memory and cores go into its `config.ini` and the
  window scale into its `emulator-user.ini`. Its stop powers it off (`adb shell reboot -p`); the emulator is killed
  only when it still runs 60 s later (`ReferenceBoot.shutDown`).
- **Kept devices: writable copies of a reference device that keep their state** (2026-12-08, spec
  `2026-12-08-kept-devices-design.md`). `KeptDevices.make` copies a built reference AVD's folder into
  `<reference AVD>_kept<N>.avd`, with the lowest free N. On Linux it uses `cp -a --reflink=auto`. The snapshots,
  locks and per-boot files are left out. Every path in its ini files is rewritten to its own folder, and this
  PC's memory and cores are written into its `config.ini`. `botmaker-kept.json` records its origin. The copy is
  made in a `.kept-tmp-` folder and renamed once whole, so a half copy never lists; the next make removes it.
  A make is refused when the reference is not built or a copy of it runs. `list`, `keptOf` and `delete`
  complete the set, and `delete` refuses while the device runs. Nothing boots one yet.
- **A plugin reloaded no longer leaves a 63 MB OpenCV copy in `/tmp`** (2026-12-07): a second class loader of
  one JVM cannot load the cached library at its path, and used to fall back to OpenPnP's `loadLocally`. That copy
  was deleted only on a clean exit, and 34 piled up in one day on a tmpfs. It now loads the cached file under a
  name of its own beside it, a hard link deleted once loaded (`OpenCvNative.loadAgain`).
- **The reference snapshot is saved once the device has quieted down** (2026-12-07): a new build step,
  `QUIET_DOWN`, runs before the snapshot. It turns the idle apps off, finishes dexopt with
  `cmd package bg-dexopt-job`, and waits until the guest's load stays under 2 with no new ANR for 60 s (at most
  10 min). Then it closes any system dialog and goes Home. A snapshot taken during the first-boot storm made
  every copy resume into "System UI isn't responding".
- **An emulator's memory is never swapped out on Linux** (2026-12-07): `NoSwap` starts each emulator (reference
  boots, builds and layers, and `EmulatorLauncher`'s) in a systemd user scope with `MemorySwapMax=0`, so the kernel
  takes memory from other programs first. A guest half in the host's swap froze for seconds at a time and Android said
  "System UI isn't responding". Without systemd-run, the command runs as before.
- **Google's idle apps are off on an emulator BotMaker drives** (2026-12-07): Messages, Digital Wellbeing, Gmail,
  Android System Intelligence, YouTube Music, Maps, Drive, Photos and Calendar, which started and synced on every boot
  of a reference copy until its 2 GB guest swapped and System UI stopped answering. `QuietRun.calm` takes the app the
  run starts: when the bot drives one of them, that one is turned on instead.
- **An app starts by its launcher activity, monkey last** (2026-12-07): `AdbDevice.startApp(shell, pkg)` starts the
  activity `cmd package resolve-activity` names, as the launcher's icon does, and runs `monkey` only when nothing
  resolves; `bringToFront` and the launcher's ADB step go through it, and the instance `startApp(String)` is gone.
  Monkey turned Android's auto-rotate back on as it started a game, so a reference device's game layer was refused
  as drifted (`system/accelerometer_rotation is 1, the reference wants 0`).
- **An emulator's processors** (2026-12-07): `EmulatorInstall.abis(instance)` reads the processors a running
  instance runs apps for, best first (`ro.product.cpu.abilist`).
- **A failed setup is tried again after a change** (2026-12-07, plan `2026-12-07-game-setup-layer.md` phase 5):
  `LayerRecords.clearFailed` (and `LayerRecord.retried`) forgets a layer's failed walk, keeping its stale mark.
- **What a setup walk needs of the reference** (2026-12-07, plan `2026-12-07-game-setup-layer.md` phase 4):
  `WritableSession.forceStop` stops a package before its layer is saved, `WritableSession.markFailed` notes on the
  kept layer why a walk failed, `Layers.newestGameVersion` gives the newest game layer's version code, and
  `ApkLibrary.find` gives the app file of one exact version code.
- **The reference AVD held writable for as long as its caller needs** (2026-12-07, plan
  `2026-12-07-game-setup-layer.md` phase 3): `emulator.reference.WritableSession` boots the AVD writable once no copy
  of it runs, holds the AVD's write lock until it is closed (by the thread that opened it), gives the device and a
  package's version code, and saves a game layer with its `LayerRecord` beside it when the device is still the
  reference. `Layers.game` is now an install on such a session, saved with a bare record; a refused open says "try
  again" rather than "install again".

- **A game layer says what set it up** (2026-12-07, plan `2026-12-07-game-setup-layer.md` phase 2):
  `emulator.reference.LayerRecord`, kept as `setup.properties` in the layer's snapshot folder of the reference AVD,
  names the bot that set the game up, its folder, the setup's fingerprint and when; a layer may be marked stale (the
  first reason kept) or failed (with the fingerprint that failed). `LayerRecords` reads it (no file or a torn one:
  a bare layer, logged) and writes it atomically, temp file then move, under one lock.
- **A game started to map shows what a run sees** (2026-12-07): `EmulatorAppLauncher` grants the game's requested
  permissions before it starts, as a run does, and `QuietRun.calm` marks Android's "Viewing full screen" banner seen.
  A fresh read-only copy of a reference showed both over the game's first frame.
- **Review fixes to the reference copy's start** (2026-12-07): a copy started from its row takes the temp folder of
  the port its command names, and only while that port is free (all of them shared `emulator-tmp/0`, so a second
  start emptied a live copy's files); a folder that cannot be emptied is logged. A running copy is restarted on its
  game only when its package manager answered without the game and no one else holds it. `Layers.referenceOf` is an
  AVD's only. `UserDirs.workFolder` sweeps work folders older than a day, which no reboot empties.
- **A reference copy started for a game boots the game's layer** (2026-12-07): `EmulatorAppLauncher` starts a copy
  through `Layers.onGame`, its `-snapshot` the package's newest layer instead of the bare `reference`, and restarts a
  running copy that lacks the game (a copy is read-only, nothing is lost). Before, every copy booted `reference` and
  said the game was not installed, though `install_game` had saved its layer.
- **A reference emulator's temp folder is below the cache, emptied at each start** (2026-12-07): `ReferenceBuild.Tools.env`
  sets `ANDROID_TMP` to `<cache>/emulator-tmp/<port>/`, which `Host.REAL.start` empties first (no emulator holds the
  port then). A read-only copy writes its disk overlay there; in the default `/tmp/android-<user>/`, a tmpfs, the
  copies runs had killed left 24 overlays, 2.1 GB of memory. `LayersTest`'s `layerSaveWithLiveRuns` and
  `newGameVersionNewLayer` already failed before (the fake's Play versions against the frozen-Play check).
- **A game's download goes below the cache, never the system temp folder** (2026-12-07): goopdl's and apkeep's
  downloads and an unpacked `.xapk` are made in `UserDirs.workFolder`, `<cache>/work/`. `/tmp` is a tmpfs on Fedora,
  memory, and a Google Play download of several GB went there.
- **A goopdl venv whose Python is gone is made again** (2026-12-07): `ManagedTools.goopdlInstalled` also needs the
  venv's own `python` to resolve. mise had removed the Python 3.12 the venv linked to, and the Google sign-in failed
  with `Cannot run program …/goopdl-1.3.1/bin/python` instead of reinstalling.
- **A reference holds the Google Play its recipe names, then Play is disabled** (2026-12-06, plan
  `2026-12-06-reference-play-frozen.md`): a copy that ran a few minutes let Play update Play services in memory
  (23.18.18 to 26.46.33), so two copies of one reference drew Google's sign-in differently. The recipe gains
  `GooglePlay` (v1: the image's own Play services `23.18.18` and Play Store `35.6.11-21`, since a brand-new device
  had not started Play's self-update after 25 minutes); the build's new step *Updating Google Play* waits, with no
  account, until Play has updated both to them (opening Play only when short of them), then runs `pm disable-user com.android.vending` before
  the snapshot is saved. A newer version refuses the build (a new reference version is needed), 25 minutes of nothing
  (a brand-new device checks in with Google first) or an hour in all fails it. The fingerprint reads the Play Store's version and whether Play is disabled, each a mismatch off the
  recipe. The restrict-background cut is removed: it applies only under Data Saver, so it never held.
  `EmulatorInstall.fromStore` turns a disabled Play on for its install and off again after.

- Copies of a reference device (2026-12-06, plan `2026-12-06-reference-copies.md` phase 1): this PC's reference
  settings gain `copies` (`PcSettings.copies`, 1 by default, at most 8), and `AvdPlatform` lists a reference AVD as
  that many instances, `BotMaker_android-34_v1`, `BotMaker_android-34_v1 (2)`… (in brackets, since a launch target's `#` starts its page), each on a console port of its own and
  started read-only on the one AVD. Running copies take the slots in port order. `ReferenceDevices.copyName` names a
  copy and `ofAvd` reads a copy's name as its AVD, so every caller that finds a reference by an instance's name finds
  it for a copy too.

- **A reference build reads cmdline-tools 24's `sdkmanager`** (2026-12-06): that version hands `sdkmanager` to the
  `android` command, whose `--list_installed` spaces its columns, names `system-images/android-34/…` and gives the
  revision as `14.0.0`. The build read only the older `|` table, so it stopped with "is not installed after sdkmanager
  ran" although the image was there.
- **avdmanager is told no** (2026-12-06): with no device profile it asks whether to make a custom hardware profile
  and throws on end of input, so the build writes `no` to it (`Spawn.run(timeout, command, input)`). The recipe's
  `config.ini` keys stay every hardware value.
- **A reference device draws with `swangle_indirect`** (2026-12-06): `Gpu.SWIFTSHADER` is now `Gpu.SOFTWARE`. SwiftShader's
  own GLES (`swiftshader_indirect`, `swiftshader`) segfaults on emulator 37.2.13 and 37.3.10 under kernel 7.3 with Mesa
  26, on every AVD, headless or windowed. ANGLE over SwiftShader's Vulkan boots, and is still software.
- **A reference build writes and reads its settings up to three times** (2026-12-06): on the build's first boot
  Android puts `accelerometer_rotation` back after it is written, so a read-back that differs waits 15 s and writes
  again. `zen_mode` is set by `cmd notification set_dnd none`, since `NotificationManager` puts a written one back, and
  `ui_night_mode` by `uimode night yes` then `no`, since `no` alone writes nothing on a fresh device.
- **What a window shows of a reference device** (2026-12-06): `Layers.games(recipe)` lists the game layers this PC
  keeps, `ReferenceBoot.running(recipe)` counts the copies running, and `ReferenceBoot.rebuild(recipe, progress)`
  builds it afresh now with this PC's settings, refused while a copy runs.
- **This PC's own settings for the reference devices** (2026-12-06): `PcSettings` holds memory, cores (0 for the
  recipe's own, 4096 MB and 4 cores in v1), the window's scale (`WindowScale`: 50, 75 or 100 %) and sound. Memory
  runs from 2048 MB to the PC's total less 2 GB, and cores from 2 to the PC's count (`refusal(Limits.host())`).
  `AvdIni.lines` and `ReferenceBuild.build` write its memory and cores into `config.ini`. `ReferenceBoot.command`
  drops `-no-audio` when sound is on. Each boot writes the scale as `window.scale` in the AVD's `emulator-user.ini`,
  since the emulator has ignored `-scale` since 2.0. A boot whose `config.ini` memory or cores differ from the
  settings rebuilds first, which also takes its game layers. While other copies run, the boot goes on with the old
  settings and the rebuild waits for a boot that finds none running (`ReferenceBoot.settingsDrift` says what
  waits). `ThisPc` is where every boot reads the settings: the SDK points it at its values of this PC. Settings it
  could not read are never taken for the defaults, so such a boot rebuilds nothing. Kept settings outside this PC's
  bounds are brought within them (`fittedTo`). The build's file writes are now atomic. `ReferenceDevice.tunedTo` is
  gone.
- **A reference version can be retired from the offer** (2026-12-06): `ReferenceDevices.deprecated()` marks a
  version a new bot is never given, while a bot naming it still runs on it, and `ReferenceDevices.newest()` answers
  the newest version not deprecated (constants are declared oldest first), `UNKNOWN` when none is offered.
- **A reference drawn by the graphics card is an AVD of its own** (2026-12-06): `ReferenceDevice.drawnBy(Gpu)` gives
  the recipe drawn in another GPU mode, and its `avdName()` says so (`BotMaker_android-34_v1_fast` for `Gpu.HOST`),
  with its own snapshot, fingerprint and game layers, since a snapshot holds the mode it was saved with.
  `ReferenceDevices.byAvdName` is gone for `ofAvd(avd)`, which answers the recipe drawn as the AVD's name says.
  `tunedTo` takes RAM and cores only. Every start of a reference (the build's cold boot, a read-only copy, the
  writable boot of a game layer) passes `-gpu` from its recipe.
- **The reference device's pinned emulator build** (2026-12-06): `ReferenceDevice.minEmulator` is gone for
  `emulator`, an `EmulatorBuild` (version, Google's build id, and per `HostPlatform` the zip's sha256 and size).
  `ANDROID_34_V1` pins 37.2.13, build 16740729, for Linux x64, Windows x64 and macOS (Apple silicon and Intel); Linux
  on ARM is not served. `EmulatorDownload` fetches the zip once into `UserDirs.cache()/emulator/<build>/`, checks its
  sha256 before unzipping, keeps each file's own mode (`bin64/mkfs.ext4`; never group- or world-writable), and refuses
  a build Google no longer serves or a zip that differs. A file lock beside the build keeps two processes from fetching
  or unzipping it at once. `ReferenceBuild`, `ReferenceBoot` and `Layers` start that binary only, with
  `ANDROID_HOME`, `ANDROID_SDK_ROOT` and `ANDROID_AVD_HOME` set (`Spawn.detached(command, env)`), never Android
  Studio's emulator. `BuildStep.CHECK_EMULATOR` is replaced by `FETCH_EMULATOR`, and the `emulator -version` check and
  `EmulatorVersion.find` are gone. A reference AVD's row starts it on the pinned build's path, and
  `EmulatorLauncher.launch` runs that through `ReferenceBoot.launch`, which fetches the build and sets its environment.
  `AvdPlatform` lists reference AVDs even when the SDK has no emulator package.
- **Game layers on the reference device** (2026-12-06): `emulator.reference.Layers` saves a game installed on the
  reference as its own snapshot, `game-<package>-<versionCode>`. The install runs on a writable boot of the AVD.
  That boot starts from the game's newest layer, or from the reference when the game has none. The save waits, for
  up to 30 minutes, until no copy of the AVD runs; it never stops a live run. It then takes the boot lock and
  refuses if a copy started meanwhile. A caller whose own device is a running copy is refused at once
  (`Layers.refusal`). A layer is kept only when the device still holds the recipe's values afterwards
  (`ReferenceBoot.check`). Its version is read from the package's own `dumpsys package` block. Saving a new version
  deletes the game's older layers through gRPC `DeleteSnapshot` (`EmulatorGrpc.delete`). The layer the boot started
  from is kept, and the next save deletes it. `ReferenceBoot.boot(recipe, snapshot, progress)`
  boots a layer read-only. A layer that does not load fails the boot with "install the game on it again", since a
  rebuild would not bring it back. `AndroidInstall` (the launch target's install, update and file install) goes
  through the layer on a reference instance. An install whose game already has its layer answers up to date with
  no boot. A Play-page wait there is refused, because the writable boot ends with
  the install. `Layers.fromFile` serves the other file installs.
- **Booting runs from the reference device** (2026-12-06): `emulator.reference.ReferenceBoot.boot(recipe, progress)`
  starts a read-only copy of the snapshot (`-snapshot reference -read-only -no-snapshot-save`) on a console port of its
  own, so several runs boot one AVD at once. It hands a copy over only when the emulator says it started from the
  snapshot and the device holds the recipe's values and the versions it was built with; otherwise it stops the copy,
  rebuilds the reference once (never while other copies run, and never twice when two runs find it so) and tries again,
  and fails the run when that does not mend it. An emulator that dies while starting fails the run without a rebuild. It builds the reference first when this PC has none. `AvdPlatform` lists a reference AVD as *Reference
  device: android-34 v1*, started read-only; `AvdPlatform.instance` is public, with `freePort(reserved)`,
  `runningPorts(avd)` and `portFree(port)`; `CpuAbi.host()` is this PC's kind.
- **The emulator's gRPC API** (2026-12-06): `emulator.EmulatorGrpc` talks to an emulator started with `-grpc <port>`
  over loopback: a snapshot's state (`SnapshotState`) and saving one. Its stubs are generated at build time from AOSP's
  `emulator_controller.proto`, `snapshot_service.proto` and `snapshot.proto` (Apache-2.0, `src/main/proto`), by
  `protobuf-maven-plugin`; shared now depends on grpc-okhttp, grpc-protobuf and grpc-stub 1.86.0 and protobuf-java
  3.25.9. `ReferenceBuild` saves its snapshot through it instead of the emulator's console.
- **Building the reference device** (2026-12-06): `emulator.reference.ReferenceBuild.build(recipe, abi, progress)`
  installs the recipe's system image, creates its AVD, boots it cold, sets every recipe value, cuts Google Play's
  background data so nothing updates WebView or Play services, reads every value back and saves the snapshot
  `reference` with its `fingerprint.json`. It stops with the licence text when `sdkmanager` needs one accepted, and
  refuses an image of another revision or a device that reads back otherwise. `isBuilt` says whether this PC holds
  one. `Fingerprint` gains its read-back script, its parse and its JSON; `AndroidSdk` gains `adb()` and `tool(Tool)`,
  `AvdPlatform` gains `freePort(reserved)`. Nothing calls it yet.
- **`Spawn.run` closes the child's input** (2026-12-06): a command that asks a question (sdkmanager's licence,
  avdmanager's hardware profile) reads end of input and takes its default, instead of waiting out the timeout.
- **The reference device's recipe** (2026-12-06, spec `2026-12-05-reference-device-design.md`):
  `emulator.reference.ReferenceDevices.ANDROID_34_V1` is the Android 14 Google Play device every mapped bot runs on.
  It holds the system image per processor kind, at revision 14; 1080×1920 at 420 dpi; the Android settings it holds;
  English and UTC; software GPU. `AvdIni` writes its AVD's `config.ini`. `Fingerprint` reads what a booted device
  holds against the recipe, and against the one saved with the snapshot. Nothing builds or boots it yet.
- **The status bar's height** (2026-12-05): `AdbDevice.statusBarHeight()` reads it from `dumpsys window`, 0 while
  hidden or on Waydroid, which draws none; `UiTree.raised` and `UiNode.raised` move a tree into a frame whose top rows
  were cut.
- **An account kept from every run's deal** (2026-12-03): `AccountRecord.neverDealt`, with `withNeverDealt`; every
  wither keeps it, and the eight-field constructor makes an account any run may be dealt.

## [0.12.0] — 2026-11-30

### Fixed

- **OpenCV's library is unpacked once into the cache** (2026-11-30, `~/.cache/botmaker/opencv/<jar>/`), and every
  JVM loads it from there. OpenPnP's `loadLocally` unpacked a 63 MB copy into a new `/tmp` folder per JVM and deleted
  it only on a clean exit: 52 left by killed runs and tests held 3.2 GB of a tmpfs `/tmp`, enough to starve Waydroid.
  `loadLocally` stays the fallback.
- **An emulator command that never answers no longer holds a run for good** (2026-11-30): a held-shell command
  unanswered after 30 s cuts the connection, as a frame grab does after 20 s, so the run fails the step and recovers.
  A Waydroid whose system server was restarting had left `input keyevent` waiting forever.
- **A shell command's failure names only its first two words** (2026-11-30, `input text`): the message quoted the
  whole command, and so what was typed; and `text` no longer records a second device step that named its text.
- **Clearing a field is Ctrl+A and one delete on Android 13 or newer** (2026-11-30), not the caret to its end and a
  hundred deletes, which older Android keeps.

### Security

- **A screen's tree never states a secret** (2026-11-29): a password field's text is read as bullets, one a
  character, and on a page that asks for a password (a field marked one, a field whose id names one, or a *Show
  password* control) so is every field whose id or label does not say it holds something plain (an email, a user
  name, a phone number, a search). Google's sign-in page stated a typed password as a plain field's text between
  its password page and the next, and a tool listing the screen showed it to the assistant. A form's rule still
  counts a password's length, and a field is still found by its id and label.

### Added

- **`AdbDevice.clearField`** (2026-11-29): empties the focused field, the caret to its end then a hundred deletes in
  one `input keyevent`, since Android's shell has no select-all on every version.

- **A run tells each plugin's status** (2026-11-29, spec `2026-11-29-run-waits-on-you-design.md`, replacing the
  unreleased `Waiting` frame of 2026-11-28): `TelemetryEvent.Status(plugin, headline, done, total, facts, pictures,
  waits)`, frame type 10 (9 retired), capped as the contract's `RunStatus` caps it and again on read;
  `TelemetryFrame.status` reads one alone; a frame may be 4 MB, room for six 512 KB pictures. An `Ask` names the
  plugin whose status is its card, a trailing field an older reader leaves out (`TelemetryClient.ask(…, plugin)`).
  `platform.DesktopNotice` keeps one desktop notification per key (a run), replaced by the next and taken back on blank
  or `close(key)`, a picture as its icon where the desktop shows one (`notify-send --icon` on Linux): `notify-send` and
  D-Bus on Linux, `osascript` on macOS, a tray balloon on Windows; nothing on a host with no desktop.

### Fixed

- **No autofill service on an emulator BotMaker drives** (2026-11-28, the user's call, `QuietRun.CALM`): a password
  manager set as Android's autofill (Bitwarden on Waydroid) opened its own screen over a sign-in field once it was
  typed in, and that screen hides from every capture, so the bot saw nothing. The popups-off change now sets
  `autofill_service` to none, as it turns the assistant off; Android's *Passwords & autofill* brings one back.

- **A Waydroid session that outlived its container no longer blocks every start** (2026-11-28): with `Session:
  RUNNING` beside `Container: STOPPED`, the container service refused each `session start` ("Already tracking a
  session") and `waydroid_running` still said ok. `WaydroidStatus.staleSession` names that state; the check reports
  it fixable, and ▶ Launch game and the check's fix end that session first (`WaydroidApps.endStaleSession`), so
  Android boots with the boot budget.
- **The tree read by `uiautomator dump` works over adb** (2026-11-28): `DumpReader` dumped to `/dev/tty`, which a
  shell without a terminal lacks (Waydroid: ENXIO), so once `u2.jar` gave up no tree was read again; it dumps to
  `/data/local/tmp/botmaker-tree.xml` and reads that back.

## [0.11.0] — 2026-11-27

### Changed

- **An account kept for a launch target** (2026-11-27, run places phase 7b): `AccountRecord.Kind.LAUNCH_TARGET`
  (`launch-target`, "Launch target", not signed in by BotMaker), and on such a record `target`, `signsInWith` (an
  `AccountRecord.Key`) and `playsAt` (a place's key, `this-pc/android/MEmu_1`). A record gains those three components;
  the five-part constructor keeps a Google, Facebook or mail account. `AccountRecord.Key` gains `target`, so two launch
  targets may each have an account called `main`, and `text()`/`parse` for a link (`google:main@gmail.com`).
  `AccountRecord.keys()` gives the key under each address, so no consumer rebuilds one without its target.

- **A window says its id, and a game's window can leave out other runs'** (2026-11-27, run places phase 6):
  `GenericWindow.id()` gives the X11 window id or the `HWND` in hex, or macOS's window number; empty for a game VM's
  guest window. `GameWindows.named(game, windows, taken)` never answers a window whose id is in `taken`.

- **An `emu-app:` target may name no instance** (2026-11-27, run places phase 4b): `LaunchSpec.emulatorPackage()`
  reads `emu-app:<package>[#<page>]`, `emulatorApp` with a blank instance writes none, and `withoutInstance()` drops
  it. `EmulatorInstances.forApp(reference)` is the instance named, else this computer's only one; `Launcher`, the
  readiness, version and install checks use it, so a target naming none launches there. A launch of one that still
  names none, when this computer has none or several, is refused with what to pick.

### Added

- **A phone in an instance configuration** (2026-11-26, spec `2026-11-26-phones-in-emulators-design.md`):
  `EmulatorConfig.wanted` gives a `PHYSICAL` key no setting, whatever its layers name, so its diff holds accounts and
  games only. `ApplyHost.live()` never starts or stops a phone: `start` answers "Connect <name> first: BotMaker
  doesn't start a phone." and `stop` "BotMaker doesn't stop a phone.", so an Apply or a sign-in on a phone not
  connected fails that item and goes on.
- **`capture.WindowPointer`, the user points at a window** (2026-11-26, spec `2026-11-26-point-at-window-design.md`):
  `current()` picks the backend: `linux.KWinPointer` when `org.kde.KWin` owns its session bus name, which runs
  KWin's `queryWindowInfo` through `gdbus` and so shows KWin's crosshair; else `linux.X11Pointer` on an X11 desktop,
  which grabs the pointer with a crosshair cursor and the keyboard for Esc. Elsewhere `available()` is false.
  `point(timeout)` answers `Pointed.Window`, `Cancelled` (Esc, the timeout; KWin's pick waits for KWin's own answer,
  since its crosshair outlives a caller that gives up) or `Unreadable(why)`. The X11 wheel is not a click. `resolve`
  matches the clicked window to one of `getAllWindows()`, by handle, then class (any case), then caption, then
  geometry; a native Wayland window matches none. The click never reaches the window clicked.
- **Pointing on Windows and macOS** (2026-11-26): `windows.WindowsPointer` hooks the mouse and keyboard
  (`WH_MOUSE_LL`, `WH_KEYBOARD_LL`) with the crosshair as the system cursor, and takes `WindowFromPoint`'s top-level
  window; `mac.MacPointer` runs an active event tap (needs Accessibility, refused with its reason without it) and takes
  the front-most visible window under the click, nothing when that is the menu bar or the Dock. Both match by native
  handle; `PointClick` decides each hooked event. Unit tests only: neither was tried on a machine yet.
- **`launch.GameMarker`, what a launched game's process carries to name its game** (2026-11-26): `of(LaunchSpec)`
  gives Steam's `SteamAppId=<appid>`, Faugus's `FAUGUSID=<game id>` or Lutris's `GAME_NAME=<name>`, and `marks(pid)`
  reads it from `/proc/<pid>/environ` (Linux only). `windowClass(LaunchSpec)` names the window class Proton gives a
  Steam game or, from Faugus's `games.json`, umu's id of a Faugus one (`steam_app_faugus<crc32>` by default). Its
  `key()` is a `GameMarker.Key`. `GameMarker.launch()` is one launch's own `BOTMAKER_LAUNCH=<id>`, which `during(…)`
  sets on every child `Spawn.detached` starts on that thread (`Spawn.withEnvironment`).
- **The APK library keeps one file per processor** (2026-11-25): a file is named
  `<versionCode>_<versionName>_<abi>.<ext>`, the ABI (`CpuAbi`) read from the app's own `lib/` folders; a file with
  no native code, with several kinds, or kept before today is "any" and serves every device.
  `newest(package, abis)` takes the newest version the device runs, its own kind first; `KEEP` (2) counts per kind,
  so an `x86_64` and an `arm64-v8a` copy of one game both stay. `size()` and `Entry.size()` say what it takes.
  `delete(Entry)` refuses, with a sentence, a file an install reads now (`ApkLibrary.installing`), and a prune
  leaves it. `newest(package)` is gone. A version name's `_` is written `-`.
- **An emulator app can start on a page** (2026-11-25): `emu-app:<package>@<instance>#<page>`, where the page is a
  door Android opens by a public intent (`AndroidDoor`: Google's sign-in page, Wi-Fi, Accounts, Date & time) or an
  activity the app exports (`com.android.settings/.wifi.WifiSettings`). It opens with `am start -W` over ADB on
  every product; a restart opens the page again and a stop force-stops nothing. `GameReadiness` says `PAGE_GONE`
  when the page's intent no longer opens anything. A spec without `#` behaves as before.
- **A page spec is built and moved whole** (2026-11-25): `LaunchSpec.emulatorApp(package, instance, page)` and
  `onInstance(instance)`, which keeps the page; `AdbDevice.bringToFront(package, page)` opens a page target's page
  again instead of the app's first screen.
- **The pages an app starts on, and the page open now** (2026-11-25): `AppPages.pages(device, package)` lists the
  doors that land in the app and the activities its `dumpsys package` Activity Resolver Table opens to an intent;
  `AppPages.openNow(device)` reads the focus and answers `Reached(page)` when a door (by its landing activity,
  `AndroidDoor.landsOn`) or one of those activities opens it, `Unreachable(name)` when none does, and `NoPage`
  when no app's page has the focus.

- `AdbDevice.windowOverPage()`: the window in focus when it is not an activity's page — a menu's
  `PopupWindow:…`, a dialog — read from `dumpsys window`. Android leaves the page under such a window out of the
  accessibility tree, so a reader of the tree learns from it that only the popup is there.

### Fixed

- A Wayland desktop grab never asks the screen-cast portal (2026-11-26): `ToolCapture` no longer falls back to the
  AWT Robot, whose grab on Wayland goes through the portal and asked on every grab, its "don't ask again" kept
  nowhere. Spectacle is one instance per session and hands a grab started while another runs to that one, writing
  nothing, so grabs go one at a time and one that wrote nothing is tried once more; then the grab is `null`. New
  `ScreenCapture.captureRegion` crops the desktop grab (`captureMonitor` now uses it) and `robotReadsScreen` says
  whether a caller's own Robot may read pixels here.
- A Proton window's `steam_proton` class is generic (2026-11-25): a pick of it keeps its title, so it no longer
  matches another Proton game open beside it. A window of a generic class titled blank or with its own class
  (Proton's placeholder before the game names it) names no window (`WindowIdentity.isPlaceholder`), and
  `WindowIdentity.sameGame` compares two picks with their titles' digits left out.
- `RunningProbe.launcherClass` says whether a window's class is a launcher's own (Steam, Epic, Heroic, Faugus,
  Ubisoft Connect, Battle.net): its program on Windows, and under Wine, where its process is Wine's (2026-11-25).
- An emulator app that is a system app (the emulator's own Settings) no longer reads as not installed when a
  run launches it: the readiness check listed only third-party packages.

## [0.10.1] — 2026-11-22

### Added

- `GitHubConfig.CATALOG_SIGNED_PATH` and `catalogSignedRawUrls()`: the signed catalog the core reads (catalog trust,
  phase 4).

- `WebPage.whole()`: the whole page from its top as PNG, at most 16384 px tall: scrolled down a viewport at a time
  (150 ms at each) and back where it was, then settled (1.5 s at most), so a section a site reveals once scrolled to
  shows, then shot whole by Playwright; a fixed or sticky bar is drawn once, at the top. A shot waits 5 s at most for
  the page to render; `frame()` throws when it gets none.
- `WebPage.picture(box)` scrolls to a box not wholly in the viewport, waits there for what fades in, cuts it and
  scrolls back: an input below the fold was cut as the section's blank background.

- `Chromium.newPage(Path)` and `WebPage.video()`: a tab recorded at 1440×900, its `.webm` saved into the folder when
  the tab closes.

- `WebPage.mark`, `unmark` and `inView`: parts of a page outlined with their labels for a person watching the browser,
  on a layer hidden from the accessibility tree that takes no press.

- `Os.id()` and `Os.fromId(String)`: a stable id per system (`windows`, `linux`, `macos`, `unknown`), the same as
  the catalog's platform ids a bot's pom lists in `botmaker.platforms`, so the core can say whether a bot runs here.

### Changed

- The web layer drives the browser through Playwright for Java (1.64.0) and its own Chromium, installed under
  `UserDirs.cache()/playwright` by `ChromiumInstall.install`; the hand-written CDP client `Cdp` is deleted. Each
  `WebPage` is a tab in its own browser context, so pages share no cookies; `WebPage.session()` is a `PageCdp`, the
  tab's own CDP session. One thread (`BrowserThread`) makes every Playwright call and hears the browser between
  them. `Chromium.start(show, switches)` takes no binary path.
- The guard judges the tab's documents in its CDP `Fetch` (each redirect again) and everything else of its context
  through a Playwright route. A page the tab opens (a popup, a `target=_blank` tab) never loads: its navigation is
  turned back and the page closed, an exit when off the site, loaded in the tab instead when on it, where each
  redirect is judged. A turned-back navigation restores the cookies through the context, not CDP's `Storage`, and
  setting the jar no longer empties it when the browser refuses one cookie.
- `PageCdp.call` gives up after 30 s (`CdpException`), and a browser that closes refuses calls made meanwhile, so
  neither hangs its caller; `ChromiumInstall.install`'s 15-minute cap now holds while a download stalls, and starting
  the browser downloads nothing (`PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD`).
- A page loads without waiting out a quiet window: `WebPage.open` waits for its document, then for its `load` at most
  3 s (`LOAD_CAP`), then a settle; a page whose load never comes (an image that hangs) is read after the cap, not after
  `SETTLE_MAX`. `settled()` waits `SHORT_QUIET` (200 ms) instead of `QUIET` (500 ms, kept for callers that pass it),
  and a request in flight longer than `LOAD_CAP` is no longer waited for.
- `WebPage`'s presses, typing, keys and wheel go through Playwright: `click` presses the node's element once it is
  visible, still and takes the press (2 s at most, then at its box's centre as before); `type` fills a field in place
  of its text; `key` takes Playwright's key names. Its requests, responses, console and page errors are heard
  through Playwright's events; the browser's own log lines (`Log.entryAdded`) are no longer read as console lines.
- `WebPage.evaluate(expression)` gives a script's value on the page through Playwright (null once the page navigated
  away), and the marks are drawn by it. `WebPage.session()` and `PageCdp` are package-private: nothing outside
  `com.botmaker.shared.web` speaks DevTools. What stays on CDP is what Playwright has no call for: the accessibility
  tree and what is done by its nodes' backend ids, the guard's `Fetch` (it sees each redirect) and the user agent of
  a tab already open. An on-site page the site opens in a new tab is loaded in the run's tab through Playwright.

### Fixed

- `WebPage.click` no longer presses a link to another app (`mailto:`, `tel:`, any scheme but a page's): Chromium
  handed it to the desktop, and exploring nunu.ai opened the user's mail app at each contact link.
  `WebPage.handedOff` tells one.

## [0.10.0] — 2026-11-21

### Added

- `WebPage.picture(box)`: the page's part inside a tree's box as PNG, rendered by Chromium beyond the viewport too.

- `web.FormProbe`, a page's form rules found by trying them (web discovery phase 7a): it reads each field's kind,
  `required`, `pattern`, `min`/`max`, lengths and label, types a valid sample into every field and each invalid
  sample alone through the `Guard`, never submitting, and reads the submit's `disabled`, each field's message and
  `invalid`. `FormRule` says what the tries showed (`Create account is enabled when Email is a valid email and
  Password has 8 characters or more`, `Email shows "Enter a valid email" when it holds no @`), with the tries.
- `com.botmaker.shared.web`, the web target of web discovery (spec `2026-11-18-web-discovery-design.md`, phase 1):
  BotMaker's own Chromium (Chrome for Testing 158, pinned by sha256 per platform, unpacked into the cache), started
  headless with a fresh profile deleted on close; a DevTools Protocol client over the JDK's WebSocket (`Cdp`, no
  Playwright or Selenium); a tab (`WebPage`) that opens a URL, waits until no request is in flight and nothing changed
  for 500 ms, reads the page's accessibility tree (`WebTree`: role, name, value, states, href, DOM id, `data-testid`,
  box), a JPEG frame, its console and failed requests, and presses or types into a node through CDP's input, never
  the user's cursor. Tests tagged `@Tag("slow")` start the real browser and are left out of the default run
  (`-Dgroups=slow -Dsurefire.excludedGroups=` runs them).
- The web target's read-only guard (web discovery phase 2):
  - `Scope`: the start URL's registrable domain and every subdomain of it. It is decided by the public suffix list
    that crawler-commons ships, a new dependency.
  - `Guard` judges each request of a tab through CDP's `Fetch`:
    - a navigation off the site is aborted and recorded as an exit, and nothing reaches the other host;
    - a page `robots.txt` disallows is never loaded;
    - after a press, a write to the site is failed;
    - the page's own requests to other hosts pass;
    - a popup or new tab the page opens is attached paused and guarded the same before it runs.
  - `Presses` refuses submit buttons, a button in a form that sends, Enter in a field, and a closed word list
    (buy, pay, sign up, delete…).
  - `Robots` reads `robots.txt` with crawler-commons' parser, as `BotMaker/<version> (+discovery, read-only)`.
  - `Pace` allows one action a second, and `Crawl-delay` only slows it.
  - `Budget` is 200 page loads or 30 min.
  - `Consent` picks a cookie dialog's reject or necessary-only button, or stops when the dialog has none.
- A website is a launch target, `LaunchKind.WEB` (web discovery phase 3). It runs off the desktop on every known OS.
  `WebTree.asUiTree()` gives a page's tree as the emulator tree's nodes: class `web:<role>`, its traits, and its
  box. `WebTree.pressedAt` finds the node under a point.
  `WebPage` and `Guard` press at a point, roll the wheel, insert text and press a key. A popup tab the guard aborted
  is closed. A page counts as settled when only its `style` changes, or when a node changed 4 times in a row, each
  within 300 ms of the last: that node is animating, and its changes no longer count.

### Fixed

- `KeyringStore` opens the Secret Service on Linux from a plugin's thread too: the keyring is opened with shared's
  own loader as the context loader, where dbus-java looks for its socket transport.

- `WebPage.documentStatus()` says the HTTP status the tab's page was loaded with, so a consumer tells an error page
  the server answered (a 404, a 431) from a page of the site.
- A navigation the `Guard` turns back leaves no cookie behind: the jar is kept at each input and put back when the
  navigation it started is aborted. A sign-in's redirect sets a new state cookie each press on its way off the
  site, and after enough presses nunu.ai refused every page with `494 REQUEST_HEADER_TOO_LARGE`.

- A page the site refuses as sending too many headers (431, or 494 as nginx and Vercel answer) is loaded again
  once, with that site's cookies cleared, before `WebPage.settled` returns. nunu.ai sets a new 10-minute sign-in
  verifier cookie on every page it renders, so a run reading a dozen pages a minute passed its header limit.

- A website's page settles once it is quiet instead of after the 10 s cap (nunu.ai: 13 s a press). `WebPage` no
  longer waits for a streaming video or sound (`Media`), nor for a worker's own script (initiator `other`), which the
  worker loads in its own target where the tab never hears it finish. A `style` attribute change counts as activity
  only when it shows or hides the node (inline `display` or `visibility`), so a staggered reveal does not hold a
  settle. Every press, key, wheel turn and typing counts as activity, so a settle after it waits at least the quiet
  half second and sees an answer that comes a moment later.
- The sign-in pace's "the next can go on Jan 2" names the month in English, as the sentence around it, on a PC in
  another language. BlueStacks' start and MuMu's refusal cut a Windows program path by hand, so the tests pass on Linux.

### Changed

- One memory budget for whatever this PC starts: `RamBudget` became `com.botmaker.shared.host.MemoryBudget`, which a
  starter asks by its `Need` (who, what it commits, what it uses once up); an emulator instance is the first, sized
  by `emulator.config.InstanceMemory`. Only what the OS cannot commit holds a start back; low free physical memory is
  said as a step ("the PC may page and slow down") and the start goes on. A wait names what it starts and what else is
  starting.
- A Google sign-in waits for the instance to settle instead of a fixed 3 minutes after boot: its boot completed,
  Google Play services running, and its CPU below a quarter, no core above 60 %, for 20 s. Five minutes end the wait,
  said, and the sign-in goes on; an Android that answers none of it is not waited for.
- A Google account removed from an instance whose accounts were not read (a stopped one) is now a sign-out: Apply
  starts the instance, reads its accounts and removes it if it is there, else says "Google account N of M was not on
  it". Before, no removal was planned until the instance had been read running.
- Every file states its license and copyright by REUSE (`REUSE.toml`, `LICENSES/`), every Java source starts with
  its SPDX header, and the `reuse` workflow checks both on each push. openatx's `u2.jar` keeps MIT.
- Licensed under PolyForm Noncommercial 1.0.0, copyright LiQiyeDev: free for any noncommercial use, commercial use
  needs a license from LiQiyeDev. Releases up to v0.9.0 stay CC0 1.0.
- Built against botmaker-runlog 0.2.0 (was 0.1.0).

## [0.9.0] — 2026-11-16

- **A remembered password is kept as soon as it is typed** (2026-11-15, the user's call, `emulator.google.Passwords`):
  ticked *Remember on this PC*, it goes into the OS credential store when the user answers the prompt (or *Fill
  password…*), not once the sign-in is done, so a sign-in cancelled, crashed or stopped on a page BotMaker doesn't
  know never asks for it again. Only Google saying it is wrong forgets it; a store that refuses it then is tried
  again once Google took it. Unticking it in *Fill password…* forgets the one this batch kept, never one kept before.
- **Who drives a sign-in is passed in** (2026-11-15, `emulator.google.SignInDriver`): `InstanceChanges` keeps the
  queue, the pacing and the passwords, and hands each sign-in to a `SignInDriver`, whose `Attempt` says how it ended
  and whether Google took the password. `SignInDriver.SCREENS`, today's `InstanceSignIn`, is the default. A driver
  that throws costs only its account (the next ones are still tried), and an account whose password is gone by its
  turn is skipped as "no password given" rather than tried.
- **A page offering "Try another way" is a second step** (2026-11-15, live: LDPlayer 14 stopped past the password on
  such a page under a heading none of the second step's words named): `SignInScreen.of` reads any page offering
  "Try another way" or "More ways to verify" as `TWO_STEP`, which taps it to reach the list of ways. A stopgap until
  the sign-in becomes its own bot.
- **Google's email page read without its ids** (2026-11-15, live: LDPlayer 14's sign-in stopped on "a screen BotMaker
  doesn't know"): on Android 14 the page's WebView gives the tree no HTML id, so `identifierId` never showed. The
  email field is now that id, else the page's one text field where it offers "Forgot email?" or "Create account";
  its native NEXT already moved it on. `SignInScreenTest` reads the captured page (`ldplayer-a14-email.xml`).
- **A flexible RAM budget** (2026-11-15, live: a 13.9 GB PC with 4.9 GB free could start no instance): `RamBudget`
  keeps a tenth of the PC's memory, from 1 to 2 GB, instead of 5 GB, and weighs two measures. Free physical memory
  holds what an instance really uses, half its memory plus 0.5 GB, as Windows pages out what sits idle; what the OS
  can still commit (the page file included) holds all of it plus 0.5 GB, so a VM never fails to commit its memory. A
  wait says which one holds it ("… 1.9 GB free, 1.5 GB needed …" or "… 2 GB left to commit, 2.5 GB needed …").

- **The paced batch, ready for Google** (2026-11-15, spec `2026-11-14-end-to-end-instances-design.md` § Lowering
  Google's risk score): `SignInPace` lets one Google sign-in start from this PC at a time, a random 5 to 10 minutes
  after the last one ended, and at most 8 in 24 hours. It keeps the count and the next start in
  `UserDirs.config()/google-sign-in-pace.properties`, so a restart resets neither, and a day at its cap says when the
  next can go. `SignInReady` runs before an instance's sign-ins:
  - its model, Android ID and Google services ID are kept as salted hashes only, and one changed since its last
    sign-in refuses (`forget` and `renamed` for an instance deleted, made, cloned or renamed);
  - Play services must be present;
  - its clock is set by the network and checked within 2 minutes of this PC's;
  - its time zone becomes this PC's, and its region this PC's country, in English;
  - it waits 3 minutes after boot.

  `InstanceChanges` readies each instance, waits each sign-in's turn, and starts no instance for sign-ins when the day
  is at its cap. Play services and the Play Store are not updated before the first sign-in: Play has no account to
  update them with until then, and it updates them itself after.
- **Two instances per emulator** (2026-11-15, spec `2026-11-14-end-to-end-instances-design.md` § Making instances):
  `InstanceManager.Console.make` creates a fresh instance and readies it for its one account: new device IDs, ADB on,
  the light profile written while it is stopped (`Prepare.light`, through `Apply`, logged for Undo), then a first start
  held from bots that gives it its BotMaker ID file (`ManageHost.mark`), and a stop. `missingNames` names what a
  product lacks up to a count ("LDPlayer-1"). A clone is now marked right after its first start: it carried its
  source's ID file, so every checked connect, its account removal included, refused it. `newDeviceIds` refuses an
  instance BotMaker last saw holding a Google account.
- **The RAM budget and the light profile** (2026-11-15, spec `2026-11-14-end-to-end-instances-design.md` § The light
  profile, § The RAM budget): `RamBudget` lets one more instance start only while free physical memory, less a 5 GB
  reserve and less what instances already starting take, leaves its configured memory plus 0.5 GB. The live
  `ApplyHost.start` waits there and says so; Cancel stops the wait, and an instance bigger than the PC allows is refused
  at once. `ApplyHost`, `ManageHost` and `InstanceChanges.Host`'s `start` take the `Operation.Context` instead of a
  words consumer. `LightProfile` is the preset of 2048 MB, 2 cores and 30 fps, keeping the screen, with each product's
  fields only. No memory trim is written: no product has a documented key for one.
- **The authenticator key** (2026-11-14, spec `2026-11-14-end-to-end-instances-design.md` § The authenticator key): a
  Google account may follow `Verification.AUTHENTICATOR` (id `authenticator`), an account's own and never the book's
  default (`Verification.defaults()`). `Totp` makes RFC 6238's code (SHA-1, 30 s, 6 digits) from a Base32 setup key;
  `AuthenticatorKeys` keeps one key per account in the OS credential store under the service `BotMaker Google
  authenticator`, keyed by the account's main address (`SecondStep`'s `keyedAs`; `move` on a merge), never returning
  it. `InstanceSignIn.SecondStep` takes the keys: on the authenticator's code screen (`SignInScreen.authenticatorCode`,
  never a texted code's) the key's code is typed with no dialog; a refused one is tried with the window before, then
  the next one's, then the code is asked as a typed one's; an account with no key is asked as before. A step names a
  code by its length only.
- **A port per instance, and who answers shown** (2026-11-14, spec § Addresses): a new instance setting, `adb.port`
  (`ConfigField.ADB_PORT`, an instance's own, never an emulator's and never copied: `EmulatorConfig.copyable`), which
  Apply writes into `bluestacks.conf` (`bst.instance.<name>.adb_port`, an odd port from 1025) and then follows: the
  instance is started, read and stopped on its new port, and an undo goes back to the old one. LDPlayer, MEmu and MuMu
  number their own and refuse it. `PortPlan` chooses a free port for each BlueStacks or MSI instance sharing an
  address (from 5565, two apart, LDPlayer's `5555 + 2 × index` kept free). `EmulatorLiveness.check` reads the address's
  ID file (kept 3 s): one naming another instance makes this one "port clash" when its product says it is up, else
  stopped, with words naming who answers; a file holding this instance's ID under an older name is a rename, not a
  clash.
- **Who answers, on every connect** (2026-11-14, spec `2026-11-14-end-to-end-instances-design.md` § Who answers):
  `AdbDevice.connect(EmulatorInstance)` checks the device by `EmulatorIdentity` and refuses another instance in words
  naming both ("answers as BlueStacks' Pie64_1, not BlueStacks' Pie64"). Each instance gets an ID file,
  `/data/local/tmp/botmaker/instance` (a random ID, its product and its name, never a device ID), written the first
  time BotMaker sees it; the ID this PC expects comes from an `InstanceIds` the SDK registers. A file that matches
  passes with nothing more read; else the product is told by its apps, then the file. A run keeps no IDs and checks the
  name the file says. Apply, the sign-in, the account chooser and the launch connect this way.
- **Another emulator on an instance's address is refused** (2026-11-14, live: MSI App Player held 127.0.0.1:5555 and
  an LDPlayer apply signed it in): `EmulatorOwnApps.notThis` tells a product's Android by its own packages
  (`AdbDevice.allPackages`); Apply checks it before changing anything, and `AccountDevice.of` before typing. Two
  instances of one product are not told apart yet.
- **The sign-in after live runs** (2026-11-14): Google's passkey prompt is `PASSKEY`, answered by *Try another way*;
  the list of ways is known by two ways on it whatever its heading, and its row tapped as the box around its words;
  an email's Next that did nothing is tapped again, then Enter. A password Google took is remembered even when the
  second step then fails (`Passwords.accepted`), so a retry doesn't ask it again.
- **`AccountRecord` gains aliases and a verification** (2026-11-14): `aliases` (other addresses Google answers to for
  the account), `verify` (`Verification`: default, phone prompt, code, backup code, ask), `addresses()` (its own
  first) and `answersTo`. The 3-argument constructor stays.
- **A Google sign-in follows the account's second step** (2026-11-14): `SignInScreen` splits it into `CHALLENGES`
  (*Try another way*), `PHONE_TAP`, `CODE` and `BACKUP_CODE`, read by Google's field ids first, then by words;
  `TWO_STEP` is any other. `InstanceSignIn` takes a `SecondStep`: it picks the method once, waits on a phone prompt,
  and asks a code through `Codes`, typed by ADB and never stored (a step gives its length only), with three tries.
  A missing method, a code not given or any other screen is handed to the user.
- **`AccountChooser`** (2026-11-14): after a game's start, Google's account picker is known by the window on top
  (`AccountDevice.looking`, `focused()`); the row of the account's main address or an alias is tapped, and the
  sheet checked closed. No row of the account hands it over and nothing is tapped; it never adds an account.
- **An operation's findings** (2026-11-14): `Operation.Finding.Alias`, reported by a sign-in whose address Android
  lists differs from the one typed, and kept after the operation ends. `PasswordStore.rememberedAny` says an account
  is remembered under any of its addresses.

## [0.8.1] — 2026-11-13

- `emulator.google.PasswordStore` (2026-11-13): the Google passwords the user asks BotMaker to remember on this PC,
  keyed by the email lower-cased. `KeyringStore` keeps them in the OS credential store through java-keyring 1.0.4
  (Windows Credential Manager, the Secret Service, the Keychain) under the service `BotMaker Google`; a store that
  fails to open is unavailable, and `PasswordStore.NONE` keeps nothing. `Passwords` takes a store: it reads a
  remembered password before asking, its prompt answers `Answer(password, remember)`, `done` keeps a password only
  once its sign-in is done, and `refused` forgets one Google called wrong. `InstanceChanges` calls both.
  `Passwords.typedByUser` takes a password the user typed on the instance themselves, in place of the batch's, and
  remembers it at `done` only if they asked; the one it replaces is cleared when the batch closes, as a sign-in may
  still hold it.
- `emulator.google.SignInsRunning`: the instances BotMaker is signing in to Google or out of it now. `AccountDevice.of`
  holds its instance while it is open, and another BotMaker process sees the hold through a file naming the holder's
  process by pid and start time, under the cache directory's `signing-in/`; it clears the instance's logcat as it closes. `InstanceFacts.googleAccounts(AdbDevice)` reads a running
  instance's Google emails; its device step says how many, never which.
- `WindowsEmulatorChecks.availableMb()` is public: the Emulators window's Running tab weighs a start against it.

### Removed

- **GameLoop is no longer supported** (the user's call, 2026-11-12): it runs elevated, has one instance, no settings
  BotMaker can write, a launcher that starts nothing, and takes port 5555. `GameloopPlatform`, `PlatformId.GAMELOOP`,
  its stop (`WindowsCommands.stopProcesses`), its ShellExecute launch, its longer start grace, its tested version and
  its checks are gone; a stored `gameloop` id reads as `PlatformId.UNKNOWN`.

### Added

- **The Play app installs a game by BotMaker's own press** (`emulator.google.PlayAppInstall`, `PlayScreen`,
  2026-11-12): on an instance signed in to Google, `AndroidInstall`'s Play-app source opens the game's page, presses
  the button that says exactly *Install* (or *Installer*), read from the tree, and waits for Android to list the
  package. A page showing a price, *Buy* or *Pre-register* anywhere is left untouched and the install goes on to the
  store page; no account, or a screen it can't read, hands Install to the user as before.
- **BotMaker signs an instance in to Google and out again** (`emulator.google`, 2026-11-12): `InstanceSignIn` drives
  Android's own *Add account* screens (`SignInScreen`, read from the UI tree by Google's ids: email, password, terms,
  services, phone prompt), `InstanceSignOut` Settings' *Remove account* (`SignOutScreen`); both end when
  `dumpsys account` says so. A 2-step check, a captcha or a screen it doesn't know is handed to the user (`needsYou`),
  never answered by BotMaker. The password is typed once: a password screen that stays, or Google's *Wrong password*,
  ends that account at once, with no retry, and `Passwords` drops it for the rest of the batch; a password `input text`
  can't type (non-ASCII) is refused before anything starts; every `char[]` is cleared when the batch closes. No step,
  outcome or check names an email. `InstanceChanges` is Apply's second half per instance: removals first, then
  sign-ins, then the missing games through `AndroidInstall`, starting a stopped instance and stopping it again.
  A clone's copied accounts are now removed (`InstanceManager.AccountRemoval.SIGN_OUT`). New check
  `EmulatorCheck.GOOGLE_ACCOUNT`, after Google Play, counts the accounts signed in.
- **Emulator configurations, kept on this PC** (`emulator.config`, spec `2026-11-12-emulators-window-design.md`): an
  emulator's layer and each instance's own over it, field by field (`Layer`, `EmulatorConfig.wanted` gives each value
  with its source), with accounts (Google, Facebook, mail; records only, no password field), games and tags. Instances
  are keyed by product and name (`InstanceKey`), not by ADB port. `Layer.inheritingGame` takes back a game an
  instance removed; `Applies.undoneIds` says which applies were undone. The SDK plugin keeps them as its values of this PC
  (`ConfigValue.written` and `read` give each value's text); `EmulatorConfigStore` and its `configurations.json`,
  never released, are gone. `SavedFilters` keeps the window's saved filters in the folder it is given.
- **What an instance has now, against its configuration** (`emulator.config.InstanceFacts`, `ConfigDiff`): each
  product's own settings, read stopped or running (`ProductSettings`: LDPlayer's and BlueStacks' files, MEmu's `.memu`,
  `MuMuManager setting --all`), and Android's screen, locale, time zone, root, Do Not Disturb, Google accounts and
  third-party packages, kept with their time once the instance stops. `ConfigDiff` says per field whether it is as
  configured, a change, set each run, or set by hand (a field the product cannot apply is never a change), the Google
  accounts to sign in or out, and the games missing; an Android that did not answer says nothing about accounts or
  games. `dumpsys account`'s step records a count, never an email.
- **Apply and Undo an instance's configuration** (`emulator.config.Apply`, `Applies`, `ProductWriters`,
  `EmulatorOperations`): Apply stops the instance when a setting needs it, keeps the files it edits
  (`WindowsBackups`), writes the console (LDPlayer `modify`, MuMu `setting` with its `resolution_*.custom` and
  `performance_*.custom` keys, MEmu `setconfigex`), then the file (LDPlayer's FPS and ADB, `bluestacks.conf`), starts
  it, runs Android's commands (time zone, popups; a locale only with root), reads it again and logs each change in
  `applies.jsonl`. A failure or a cancel puts everything back, and a restart that fails leaves the instance stopped with
  the reason. Undo applies the logged old values. The configured screen is what Android reports: MuMu stores it
  turned, and its writer swaps it. A value this product cannot take is refused with why. `EmulatorOperations` queues
  them, one at a time on a shared ADB port, side by side otherwise, listeners called on their own thread.
- **BotMaker manages LDPlayer, MuMu and MEmu instances** (`emulator.manage.InstanceManager`): create, clone, rename,
  delete and new device IDs through each product's console, as operations for `EmulatorOperations`; BlueStacks and
  MSI open their own manager. A name is checked first (unique in its product, no character a console listing or a
  launch target can't carry). A new or cloned LDPlayer instance gets ADB turned on, as LDPlayer leaves it off. A clone
  gets new device IDs, then its first start is held from every bot (`HeldInstances`) until the Google accounts it
  copied are removed, and it is stopped again, even when its start fails. Until the sign-out lands, a clone that holds
  an account is left stopped with words to remove it by hand; no email reaches an outcome. MuMu's `simulation` takes
  drawn values (`DeviceIds`: a Luhn-checked IMEI, a locally administered MAC, an Android ID), which are never logged.
- **The app in front is known on every emulator, and so are the emulator's own apps** (`emulator.AdbDevice`,
  `emulator.EmulatorOwnApps`): `focusedPackage` answers the resumed activity's package when no window has the
  focus, as BlueStacks and MEmu leave it after a cold boot; `homePackage` names Android's home app; and
  `EmulatorOwnApps.covers` tells an emulator's launcher, store, game center or ads (LDPlayer, BlueStacks, MuMu, MEmu,
  and any product's home app) from the apps a game opens itself.
- **Every Windows emulator stops, and a hung one is restarted** (`emulator.WindowsCommands`,
  `launch.EmulatorAppLauncher.restart`): BlueStacks' stop ends the `HD-Player.exe` that names its instance, by its
  command line or its window's title, and only that edition's. A stop never
  asks for administrator rights or answers the emulator's "really close?": it ends the process, and a player
  running with administrator rights stays up, which the caller says. A game restart on an emulator that is up but
  whose ADB or Android stays silent for its whole boot timeout stops the emulator first, so the start boots it
  again, and a game process still there 15 s after its force-stop stops the emulator too, as on Waydroid; the
  run's `RestartCap` counts it as the one restart. A plain stop of the app never stops the emulator.
- **A launch says what went wrong sooner** (`emulator.EmulatorLauncher`, `emulator.EmulatorReadiness`,
  `launch.EmulatorAppLauncher`): an app missing from the instance is refused before monkey runs ("isn't installed
  on … Install it from the game's Install… button"); a program Windows starts only with administrator rights
  (MSI App Player, error 740) starts through ShellExecute, from its own folder, so its own
  permission prompt appears; and an instance whose product still says it is stopped 45 s after its start
  is reported as not started, instead of waiting
  out the boot timeout as "still booting".

- **The tested version, and an install of it** (`checks.TestedVersions`, `checks.WindowsInstallers`): each Windows
  emulator's row *Tested version* compares the instance's product, read from the *Apps & features* entry holding its
  program (`emulator.InstalledProduct`), with the version phase 1 passed on: older fails, newer is only said, and
  neither stops a launch. Where the vendor serves that version's offline installer at a fixed address (LDPlayer 14,
  `LDPlayer_14.0.29.0.exe`, pinned by sha256), Fix checks its instances are closed, downloads it, and runs it with `-silence` behind
  one UAC prompt (`ElevatedCopy.runElevated`); with no emulator installed at all, the *installed* row's Fix
  installs it. Measured over the same version: 67 s, instances kept. BlueStacks (an online stub of the newest
  only), MEmu (only its newest offline installer), MuMu (no fixed address) link their site instead.
- **The Windows hypervisor row** (`WindowsEmulatorChecks.hypervisor`): off, every build runs; on, a version at or
  above the tested one was tested with it, LDPlayer before 9 fails (no Hyper-V build), anything else is only said.

- **Setup checks for the Windows emulators** (`checks.WindowsEmulatorChecks`): BlueStacks, LDPlayer, MuMu and
  MEmu get the rows Waydroid and the AVD have. In order: installed, instance found, ADB port its own (naming the
  program listening on it: MuMu's `MuMuNxDevice.exe` holds 5555 while it runs), ADB turned on, memory for it (the
  instance's RAM against what Windows can still commit, before a start), booted, Google Play, ARM apps, and the
  screen size against the bot's. A stopped instance stops at booted, with its screen size read from its file. An
  instance discovery did not find says whether no emulator is installed or which are (`notFound`).
  `EmulatorChecks.stoppingLaunch` also refuses a launch on *not installed*, *no instance* and *ADB off* in the file.
- `checks.WindowsSettings` reads each product's own settings file: LDPlayer's `vms\config\leidian<i>.config`,
  BlueStacks' `bluestacks.conf` (found by `BlueStacksPlatform.confFor`; its ADB switch is the edition's, not the
  instance's), MuMu's `vm_config.json` (memory in GB) and MEmu's `.memu`.
- **Fix and Undo for ADB and the screen size** on LDPlayer and BlueStacks (`checks.WindowsFixes`): stop the instance,
  keep a copy of its file under `emulator-backups/<product>-<instance>/<time>-<check>/` in the config folder
  (`WindowsBackups`), make the change (LDPlayer's size through `ldconsole modify --resolution`), start it again if it
  was up. A file Windows protects is written through one UAC prompt (`ElevatedCopy`). Undo copies the newest backup
  of that check back. `Fixes.undo` takes the instance and the check, and `CheckAnswers.fix` asks for the undo by check.
  MuMu's and MEmu's screen size stay by hand. Undo puts back only its own check's settings, read from the copy,
  never the whole file; a BlueStacks Fix waits until the edition's other instances are closed.
- `steps.DeviceSteps`: what a piece of work did to a device, told to the recorder its caller binds (a `ScopedValue`):
  `AdbDevice`'s shell commands, frame grabs, installs and pushes, the adb binary's commands (`AdbTools`), and window
  input (`NativeControllerFactory` hands out a controller that tells its clicks, keys, typed text, scrolls and focus).
  Typed text is told by its length only. A step inside another is the outer one's; a step with no recorder is only
  counted. An install uploaded to an Android 9 device reports its bytes each second. The core binds one around each
  MCP call (the Assistant window).
- `AdbDevice.pull` copies a device file to this computer, whole or not at all (through a `.part` file), and never
  over a file already there. `pull` and `pushData` report their bytes as they pass, at most twice a second
  (`Counted`); a streamed install still reports none.
- APKs stream into an emulator by Google's adb (`AdbTools.install`) when BotMaker has it, dadb's own stream
  otherwise: dadb's stalled at the package manager on GameLoop's Android 13 with a 3 GB asset pack, which Google's
  carried in 159 s.
- A game with an APK file over 2 GiB installs on Android 9 and older: `AdbDevice.install` uploads each split with the
  adb binary (`AdbTools.push`) and writes it into a package manager session from the device's copy, one at a time.
  Streamed, it never landed on BlueStacks' Android 9 (Sword x Staff's 3.08 GB asset pack), and dadb's own push was
  reset at 138 MB. A newer Android streams it as before: LDPlayer's Android 14 refused the same pack written by path.
- Install messages name the game by its package, not its whole launch spec, which repeated the instance.
- `credentials.json` (GitHub, Google and Google Play sign-ins) moved from the cache dir to the config dir
  (`UserDirs.config()`, `%LOCALAPPDATA%\BotMaker` on Windows), so clearing BotMaker's cache no longer signs you out.
  The first use moves the old file over, merging when both exist.
- `GoogleAccount` allows one sign-in at a time, whoever starts it (the Game dialog or the SDK's `setup
  google_sign_in`): `signingIn()` says whether one waits in the browser, `cancelSignIn()` stops it, and a stop
  during goopdl's install answers "Stopped signing in.". `SIGNED_OUT` is the one sign-out sentence.
- `emulator.GoogleAccount`: one Google account for Google Play's files on every emulator, signed in by goopdl's own
  browser capture run from its venv; its email and AAS token are kept in `credentials.json` (`google_play_email`,
  `google_play_aas`). `PlayDownload.fetch` and `newestVersion` try again with it, as goopdl's direct account, when
  Aurora's anonymous accounts give nothing; `AndroidInstall.source()` says so when it is signed in.
  `ManagedTools.goopdlPython()` names the venv's Python.
- `checks.CheckAnswers`: the emulator checks and their fixes as an assistant reads them (one row a line, the fix
  started on the emulator's one runner, how the last fix went), moved from the SDK's `setup` tool so the core's
  `device` tool says the same. `runnerOf` and `ended` moved with it from the SDK's `ChecksRow`.
- `ManagedTools` fetches a standalone CPython (python-build-standalone 3.12.15, pinned by sha256 per OS and
  processor) for goopdl's venv when the computer has no Python 3.11 or newer; nothing is installed system-wide.

### Changed

- `ApkDownload.fetch` takes the device's ABI list and asks APKPure for each in turn, so an x86_64-first emulator
  (BlueStacks, LDPlayer) gets an ARM-only game's arm64 build.
- `AndroidInstall` tries APKPure before the instance's Play app: library, Google Play's files, APKPure, the Play
  app, then a store page.

### Fixed

- `Credentials` read an unreadable `credentials.json` as empty, so moving it from the cache dir, a sign-in's store
  or a sign-out's remove wrote over the tokens it held (or deleted the cache dir's copy). A file that is not an object
  of strings is now left as it is and the write refused, its path and the error's kind logged, never the parser's
  message, which quotes the file's text. Each write goes to a private `.tmp` beside it and is moved over, so a write
  cut short leaves no torn file.
- goopdl found no Python on Windows when only the WindowsApps aliases or the `py` launcher were on `PATH`: each
  name is now run and the interpreter it prints is kept.
- `AdbDevice.bringToFront` brings a running app's task forward: monkey first, else its launcher activity started
  with the launcher's action and category (LDPlayer declines monkey). `EmulatorAppLauncher` starts an app's
  resolved activity the same way, through `AdbDevice.launcherComponent` and `startComponent`.

## [0.8.0] — 2026-11-10

### Fixed

- **The pom declares the `jitpack.io` repository** (2026-11-10). `botmaker-runlog` is shared's first dependency only
  JitPack serves, and v0.7.0's JitPack build looked for it on Central alone and failed; v0.7.0 is a broken tag.

## [0.7.0] — 2026-11-10

### Changed

- **Waydroid runs under a headless gamescope, never on a private display** (2026-11-09): `waydroid session start`
  and a cold `waydroid app launch` run inside `env -u WAYLAND_DISPLAY -u DISPLAY gamescope --backend headless …`
  (`WaydroidResolution.headless`), which shows no window; the bot reads and presses Android over ADB.
  `LaunchSpec.runsOffDesktop()` is true for every emulator app, and `LaunchCommands.childLadder` gives none of them
  a rung (the sized overload, `nestedSize` and `WaydroidApps.nestedLaunchCommand` are gone). The nested gamescope
  died with `xwm: X11 I/O error! This is fatal` when another client took its display over.

### Fixed

- **A frame grab never blocks a run for good** (`AdbDevice.screencap`, `isConnected`): one unanswered after
  20 s (a liveness check: 5 s) closes the connection, so the caller gets an exception and the next capture
  reconnects. A run hung 8 minutes on a grab sent over a connection to a Waydroid session that had been stopped and
  started again, where the watchdog, which checks between a bot's steps, could not reach it. No socket timeout:
  a scrcpy stream is quiet while the screen is still.
- **A game's leftover process no longer blocks its restart** (`EmulatorAppLauncher.stop`, `Launcher.stop`): a
  process of the app still there 3 s after `am force-stop` (a helper the game forked, which Android then "refused
  to kill" and would not start the game beside) stops the Waydroid session, said in the trace; the next start boots
  Android again. `Launcher.stop` ends a target without starting it, for a caller that starts it itself.
- **A restarted Waydroid game comes back** (`AdbDevice.startedApp`): a launch counts only when `monkey` says
  "Events injected" on stdout. On Waydroid it stops with "SYS_KEYS has no physical keys" on stderr, which the shell
  does not return, so its argument echo read as a start, the `am start` rung never ran and a recovery's restart
  left Android's home screen up.
- **An emulator's frame grab drops the device's stderr** (`AdbDevice.screencap`, `2>/dev/null` on `exec:`):
  Waydroid on an AMD GPU starts every `screencap` with `/vendor/etc/hwdata/amdgpu.ids: No such file or
  directory`, and neither the PNG nor the raw decoder read past it — the bot saw nothing of the game.

### Changed

- **`reports.ReportTarget` moved to `com.botmaker.runlog.ReportTarget`**, so the CLI reads it too.

### Added

- **`reports.IssueSender`**: sends a run's problems as GitHub issues on the bot's `upstream` (else `origin`)
  repository (`ReportTarget.of`): a problem with an open issue, or a closed one on the same bot version, gets a
  comment; otherwise a new issue, naming the closed one it follows. A send that fails is kept in the run's
  `reports-pending.json` with every later one, and `resend` tries them again. `ExportLogs.zip` zips a run's
  folder scrubbed. `GitHubClient` gains `searchIssues`, `createIssue` and `commentIssue`.
- **`launch.GameVersion.of(LaunchSpec)`**: the installed game's version, best effort, within 2 s, else `unknown`.
  Android `versionName (versionCode)` off `dumpsys package` while the instance runs; Steam `buildid <n>` from the
  app manifest; Heroic/Epic and GOG `version` from legendary's and Heroic's `installed.json`; Faugus and `exe:` the
  program's own PE `FileVersion`/`ProductVersion` (read without Wine, `PeVersion`), else
  `build <12 hex of its sha256>`, a hash stopped when the 2 s run out. Lutris, Bottles, `cli:`, desktop entries and
  links are `unknown`.
  `FaugusLibraryScanner.configRoot()` is public for it.
- **The sink hears a quiet run's debug lines** (`Diag.setSink`): with debugging off a debug line is not printed but
  is still handed to the sink, without its writer, so the host (Studio's run agent) keeps the last ones before a
  problem. shared writes no run log itself: the agent writes `run.jsonl` with `botmaker-runlog`, which stays a
  dependency here only for the SDK.
- **`TelemetryClient.sendFrame(byte[])`** sends a plugin's own bytes as one frame, and
  `TelemetryFrame.writePayload` frames them; Studio relays them to the plugin's window without the length prefix.
- `Diag.warn(Origin, …)` and `Diag.info(Origin, …)`, as `Diag.error` already took one.

### Changed

- **Android's popups are shut off for good on an emulator BotMaker starts a game on** (`QuietRun.calm`, called by
  `EmulatorAppLauncher`): the Google app that shows Gemini disabled (`pm enable` brings it back), the assist
  gestures and heads-up notifications off. Gemini's overlay took taps meant for the game.

- **`com.botmaker.shared.oauth`**: the OAuth device flow (`DeviceFlow`), its `DeviceCode` and `credentials.json`
  (`Credentials`, every write still merging the whole map) are one implementation that `GitHubAuth` and Studio's
  `GoogleAuth` both configure, instead of two copies. `GitHubAuth.DeviceCode` is gone for `oauth.DeviceCode`.
- Emulator discovery has no dependency cycle left: a `NewInstance` counts instances through the `instanceCount`
  its platform passes in, never by looking the product up in `Platforms.ALL`, and the gamescope argv
  (`gamescoped`, `nested`) moved from `WaydroidPlatform` to `WaydroidResolution`, beside the size it applies.

- A kept-open window grab (`grabWindow` on Linux) names the window's composite pixmap anew for each frame: a game in
  gamescope's Xwayland swaps its buffers, and a pixmap named once gave the same frame for good.
- The ARM translator check says what its Fix does: it stops Waydroid until the next launch, where it said it restarts it.

### Added

- `EmulatorChecks.stoppingLaunch(results)`: the failure a launch cannot get past (Waydroid missing or never set up, its
  container service down), not a stopped session, which a launch starts.
- **Emulator checks** (`emulator.checks`): `EmulatorChecks.run(instance, size)` answers, in order, whether Waydroid is
  installed, running, booted and online, has Google Play, an ARM translator suited to the processor
  (`CpuVendor`, `Translator`: libndk on AMD, libhoudini on Intel) and the bot's size; an Android Studio emulator's
  Google Play image and memory (≥ 4096 MB). Each `CheckResult` says whether BotMaker's Fix can repair it, else the
  commands. Android's version and boot are read over adb (a nested session answers "stopped" to `waydroid prop`),
  else from the config's binder protocol. `WaydroidCli` is public.
- **A translator install trusts nothing the user's processes can reach**: the root script copies the archive to a folder
  only root can read, checks its sha256 there and unpacks it there (`TranslatorPins.downloaded`, `Archive`). The Internet
  fix turns ufw back on when it is killed too, and fails when ufw will not come back.
- **A Fix for each fixable emulator check** (`Fix`, `Fixes`, `FixRunner`, `Backups`): `Fixes.of` gives a failed
  check's steps, `Fixes.undo` restores the newest translator backup, and `FixRunner` runs one at a time per
  emulator, then reads the check again and says when the Fix did not take. Google Play's Fix asks for the password
  twice: the ID Google wants can only be read as root once Android has started.
- **Swapping Waydroid's ARM translator** (`TranslatorPins`, `TranslatorScripts`, `RootScript`): libndk and
  libhoudini for Android 11 and 13, pinned by sha256 and unpacked as the user into the cache; one root script
  saves the old translator's files and properties under `/var/lib/waydroid/botmaker-backup/<stamp>/`, copies the
  new one into the overlay, edits `[properties]` (adding it when absent) and runs `waydroid upgrade --offline`;
  the undo script puts back exactly what it saved. `RootScript` runs a script through `pkexec /bin/sh -s` and
  reads 126 as cancelled, 127 as no password window.
- **The user's OK to download from APKPure is kept** (`ApkDownload.acknowledged()`/`acknowledge(boolean)`), as a
  file in `UserDirs.config()`. Only Studio's Game dialog sets it.
- **`emulator.PlayStoreSetup`**: the steps that give an emulator Google Play, per product (Waydroid's GAPPS image and
  Google's device registration, an Android Studio Play image, the Windows emulators' built-in Play).
- **Games install and update from any launcher** (2026-11-01, `launch.GameInstall`). Each target gets `readiness()`, `install(progress)`, `update(progress)` and `source()`. The result is a typed `Outcome` and a sentence to show the user.
  - **Android:** `AndroidInstall` tries four sources in order:
    1. The APK library.
    2. Google Play, where the user presses Install or Update.
    3. APKPure through apkeep, once the user has accepted APKPure's risk.
    4. A store page opened in the browser, with the file picked up from Downloads.
  - **Steam:** `steam://install` and `steam://validate`.
  - **Lutris:** Lutris's own installer. Lutris has no update command, and the result says so.
  - **Heroic:** an Epic game installs and updates through the `legendary` that Heroic bundles. A GOG or Amazon game is handed to Heroic's window.
- **The APK library** (`emulator.ApkLibrary`): `<data>/apps/<package>/<versionCode>_<versionName>.<apk|xapk|apks>`, keeping the two newest versions of each package. It can also find a file the user just downloaded.
- **`emulator.ApkDownload`:** downloads a game with EFF's apkeep from APKPure, but only with the user's acknowledgement (`ApkDownload.DANGERS`). It also gives the APKPure and APKMirror search pages.
- **`ManagedTools` pins apkeep 1.1.0** by sha256 for Linux x86_64, Linux aarch64 and Windows x86_64. macOS has no release binary, so it uses one on `PATH`.
- **Versions are read:**
  - `ApkFile` gains `versionCode` and `versionName`, read from the binary manifest, or from an XAPK's `manifest.json`.
  - `AdbDevice.installedVersion` gives the installed version.
  - `EmulatorInstall.facts` reports the installed version, whether Play is present, and the ABI.
  - `EmulatorInstall.openStorePage` opens the game's Play page.
  - `EmulatorInstall.fromFile` refuses a version older than the installed one.
- **`GameReadiness`** now also answers for a Lutris game, from Lutris's installed list, and for an emulator app, from the apps last read off its instance.
- **`Spawn.streamed`** runs a long child process and hands back each line as it is written.
- **`emulator.SystemDialog`** tells Android's own dialogs over an app from the focused window: "isn't responding",
  "keeps stopping" and a runtime permission. It also says whether the dialog is about the app in focus, and where its
  button is (Wait, Close app, Allow, or "While using the app" for a location). `AdbDevice.systemDialog()` asks the
  device.
- **`emulator.QuietRun`** turns Do Not Disturb on for a run and puts it back afterwards. It also grants an app every
  runtime permission it asks for and does not hold yet, so the app never asks.
- **`emulator.PlayDownload`** gets an Android game's own Google Play files with goopdl, through Aurora Store's
  anonymous accounts: the base APK, its splits and asset packs, and its OBB files, packed into one `.xapk` in the APK
  library. It tries the device's processors in order (`ro.product.cpu.abilist`), so an ARM game reaches Waydroid's
  x86_64. `ManagedTools.installGoopdl` makes BotMaker's own venv for it with Python 3.11+, every wheel pinned by its
  digest. `AndroidInstall` now tries the library, goopdl, the Play app, APKPure, then a store page, and every result
  ends with where the file came from (`AndroidInstall.Source`). `EmulatorInstall.DeviceFacts` carries `abis`.

### Removed

- **`WaydroidDiagnostics`**: its probes are `WaydroidChecks`, and its rule that nothing runs a remedy is gone
  (2026-11-01): a fix runs on the user's click.

### Fixed

- **The focused app is read from each display's focus now** (`AdbDevice.focusedPackage`). `dumpsys window` starts
  with a snapshot taken at the last ANR, and its focus line kept naming the app long after. A dialog over the app
  then read as the app.
- **A tree read's first answer has a WebView's nodes** (`TreeReaders`). A new `u2.jar` server reads the tree once
  before it answers, because a WebView builds its accessibility nodes only once a client asks. A game's consent
  page was nearly empty on its first read.
- **Installing from Google Play waits as long as Play is downloading** (`EmulatorInstall.fromStore`). The 15
  minutes are counted from the install session's last progress, read from `dumpsys package`, not from the press of
  Install. A 3 GB game failed while Play was still downloading it.
- **Waydroid's Google Play steps work on an X11 desktop** (`PlayStoreSetup`). They stop the session and let
  BotMaker start Waydroid again. They no longer run `waydroid session start`, which needs Wayland.

## [0.6.1] — 2026-11-01

### Changed

- **The macOS CI jobs run on `macos-15`** (2026-11-01). The macOS 14 runner images retire on 2026-11-02, and their brownout had cancelled the macOS package leg of Studio's v1.11.0 tag. The change is to `.github/workflows/ci.yml` and one line of `pom.xml`. No API or behaviour of the jar changes.

## [0.6.0] — 2026-11-01

### Added

- **Android Studio's emulators are a product** (2026-10-31, `AvdPlatform`, `PlatformId.AVD`).
  - Every AVD is listed, running or not, as *Android Studio emulator: <id>*.
  - Start runs `emulator -avd <id> -port <P>` and stop runs `adb -s emulator-<P> emu kill`.
  - A running AVD is one row, never also the generic *Android device* row.
  - Discovery starts no process: it reads the AVD files, the emulator processes' arguments and the adb server's
    list.
  - `AndroidSdk.home()` finds the SDK in Android Studio's folder on every OS, so an installed SDK's adb now wins over
    the downloaded one on Linux and Windows too.
  - `AvdPlatform.kvmNeed()` says what a Linux machine lacks to boot one: no `/dev/kvm`, or no access to it.

- **An Android screen's accessibility tree** (2026-10-31, `emulator.tree`). `TreeReaders.open(AdbDevice)` reads it
  through openatx's `u2.jar` (MIT, 0.4.1, bundled with its `u2.jar.NOTICE`, pinned by sha256), pushed to
  `/data/local/tmp` beside BotMaker's `tree-stdio.jar` and run with `app_process`. Nothing is installed and **no
  port is opened**: u2's own server, which listens on every interface with no password, is never started; the tree
  comes back on the stdin and stdout of the adb stream, and closing it ends the process. 60–90 ms a read on
  Waydroid, where `uiautomator dump`, the fallback once u2 cannot start or dies twice, takes 2 s. `UiTree.parse`
  gives immutable `UiNode`s (ids, text, label, bounds, `Trait`s); `app(package)` keeps the focused app's windows,
  `at(point)` the nodes under a point, smallest first. `AdbDevice.focusedPackage()` reads the focused window's
  package.

### Changed

- **Linux launches games through Lutris** (2026-10-29). `LaunchKind.runsOn(LINUX)` is false for Heroic, Faugus,
  Bottles and a launcher's link; they still parse, `LaunchKind.retiredOn` and `LaunchSpec.notHere` say "add the
  game to Lutris, then pick it again", and `Launcher.start` refuses them with that sentence. Heroic and links
  still run on Windows and macOS. `GameLibraries.pickable(Os)` lists Lutris alone on Linux;
  `LutrisLibraryScanner` lists a game it runs through Steam as `steam:<appid>`, matched by title against Steam's
  library, so a target stays portable. `GameLauncher.openLutris()` opens Lutris's window to add a game.

### Fixed

- Android Studio emulators are found (2026-10-31): `DevicePlatform` lists the adb server's `emulator-*` devices it
  used to skip, and `Platforms.dedupe` drops one only when a product reports its adbd (`emulator-5554` is
  `127.0.0.1:5555`, `Platforms.adbdOf`).
- A launcher running in another private display BotMaker started is found (2026-10-30, TrackMania's launch while
  Balatro's display ran Steam): `HostLauncherProbe.inSessions` names each session holding it and its display, and
  `sessionRefusal` says so instead of "check your real desktop". `ProcessOrigin.sessionDraws` tells whether a
  session still draws on a display, whatever other session reused its number.
- `GitHubAuth` builds its HTTP client on its first request, one for every instance: Studio built one on the FX
  thread as its bot list showed, a few hundred ms of a 1.2 s stall (2026-10-30).
- **A Steam game with several launch options starts** (2026-10-30, measured on TrackMania Nations Forever).
  `GameLauncher.steam` opened `steam://rungameid/`, which stops at Steam's "Select launch option" waiting for a
  click; it runs `steam -applaunch` first now (an installed form only), the link after.
- **A Lutris game run through Steam is Steam's game** (2026-10-30). Its `lutris-wrapper` only runs
  `steam steam://rungameid/<appid>`, two seconds with Steam open and Steam itself with Steam closed, so it read the
  game as running before it started and after it closed. `Launcher` starts, probes and stops such a `lutris:`
  target as `steam:<appid>`, and so do the private display's `LaunchCommands.childLadder` and
  `HostLauncherProbe.launchersOf`. The app id is `LutrisLibraryScanner.steamAppId`: the title's Steam game, only
  when Lutris has a `steam-<appid>-*.yml` config of it (`LutrisLibrary.steamAppIds`); the picker lists by the same
  rule.
- **`steam:57` is no longer running while game 570 is** (2026-10-30): its running token is `AppId=<id> --`, the
  form `stopOnHost` already used.

- **A Heroic game's title decodes its JSON escapes** (2026-10-25): legendary writes a non-ASCII character as
  `–`, and the title kept it as written (`Firestone – Idle Clicker`). Every escape is decoded now.

## [0.5.1] — 2026-10-25

### Fixed

- **A Heroic game's title decodes its JSON escapes** (2026-10-25): legendary writes a non-ASCII character as
  `–`, and the title kept it as written (`Firestone – Idle Clicker`). Every escape is decoded now.

## [0.5.0] — 2026-10-25

### Added

- **`GitHubClient.uploadAsset`** (2026-10-25): a file attached to a GitHub Release, streamed, for Studio's publish
  of a bot's `.bmk`.
- **`UserDirs.data()`** (2026-10-25): the per-user data folder, for what BotMaker keeps for the user that is
  not a setting (the runner's values per bot, bots opened from a file). Linux `$XDG_DATA_HOME/botmaker`, else
  `~/.local/share/botmaker`; Windows and macOS a `data` folder inside the config one. The property
  `botmaker.data.dir` overrides it.

- **`GitHubConfig.CATALOG_OWNER`, `CATALOG_REPO`, `CATALOG_BRANCH`**: the catalog repository
  `BotMakerDev/botmaker-catalog`, which lists bots and plugins. `catalogRawUrls()` now names its `catalog.json`
  (one URL) instead of the gallery's. The gallery's and the registry's addresses are removed: `INDEX_*`,
  `REGISTRY_*`, `PREVIOUS_OWNER`, `ENTRIES_DIR`, `VETTED_DIR`, `indexRawUrls()`, `registryIndexRawUrls()`,
  `entryPath()`, `vettedPath()`, `isGalleryConfigured()` and `isRegistryConfigured()`. `GitHubConfig.TOPIC`
  (`botmaker-bot`) is removed too: the catalog lists bots, and nothing writes or reads the topic.

- **`NativeController.grabWindow`**: a window's frames read again and again into a caller's `int[]`
  (`FrameGrab`, `FrameSink`), for a live feed. On X11 (`XShmGrab`) it works the way OBS reads a window:
  - It reads through MIT-SHM into one shared-memory segment, on an X connection of its own.
  - It keeps the composite pixmap named until the size changes.
  - A window the compositor does not redirect, as rootless XWayland's, is read directly.
  - A frame that still reads black goes to `captureWindow`.

  A 1280×692 game window takes 1.5–5 ms a frame, where `captureWindow` takes 17–27 ms. Other platforms read
  each frame by `captureWindow` and copy it.
- **`GameReadiness`**: whether a target's game can start now, off its launcher's files — Steam's
  `appmanifest_<id>.acf` `StateFlags` (installed, update pending, downloading while the client runs) and, while
  Steam is closed, a remembered account in `config/loginusers.vdf` (signed out), a Heroic game installed; other kinds `UNKNOWN`. `awaitLaunchable` waits out
  a download (`UPDATE_WAIT`, 30 min) and throws for a game not installed or a launcher signed out; `installLink`
  (`steam://install/<id>`) and `signInLink`. `SteamLibraryScanner.root()` and `manifest(root, id)`.
- **More launchers** (`docs/display-pipeline.md` §2 has where each runs):
  - **Bottles** (Linux): `LaunchKind.BOTTLES`, `bottles:<bottle>/<program>`, read off each `bottle.yml`
    (`BottlesLibrary`, native and Flatpak) and started with `bottles-cli run` as our child, so in a private display
    too.
  - **Steam's non-Steam shortcuts**: `SteamShortcuts` reads each account's binary `shortcuts.vdf`; each is a
    `steam:` game by its 64-bit game id (`SteamIds`), started by `steam://rungameid/`, found running by its
    32-bit app id.
  - **Windows' Start menu and Store apps**: `desktop:` on Windows is the AppUserModelID `Get-StartApps` lists
    (`WindowsApps`), started through `shell:AppsFolder`, with its program's icon. A Start menu shortcut to a
    Steam, Epic, Ubisoft Connect or Battle.net game is listed under its launcher.
  - **Ubisoft Connect and Battle.net** (Windows): `LaunchKind.URL`, `url:<link>`, opened by the launcher's
    handler; `UbisoftLibraryScanner` (its `Installs` key) and `BattleNetLibraryScanner` (uninstall entries, by a
    table of product codes).
  - **itch** (Windows): `ItchLibraryScanner`, each game's receipt for its title and its folder's largest program
    as an `exe:` target.
  - The EA app keeps no readable library; its games come through the Start menu.
- `GameLibraries.findGame` asks every provider of a platform (GOG and itch are both `exe`); `forPlatform` is gone.

### Fixed

- **Lutris's game list is read again only when its library changes**: `LutrisLibrary.games` keeps its list while
  `pga.db` (native or Flatpak) keeps its modified time, and for a minute only when no `pga.db` is found. Before, it
  ran `lutris -l` (about three seconds) whenever the last read was a minute old.
- **Lutris games were never listed** where Vulkan warns on start: `LutrisLibrary.parse` read from the first `[`,
  inside `WARNING: [Loader Message]`; it now reads from a `[` that starts a line.
- **A Lutris game on the Steam runner counts an open Steam**: `HostLauncherProbe.launchersOf`/`openLauncher`
  (Lutris's `runner`, `LutrisLibrary.Game.throughSteam`); before, the game went to the desktop's Steam.
- **A path under a launcher's Flatpak data is not the launcher**: the Flatpak id must be a whole argument
  (`runsFlatpakApp`), so `ls ~/.var/app/com.heroicgameslauncher.hgl/…` no longer reads as Heroic open.
- **`GameLauncher.kill` ends what a match started**: a Steam game outlived the kill of its `reaper`; our own
  tree and its children stay spared.
- **A Flatpak menu app runs without a Wayland socket** in a private display (`LaunchCommands.withoutWayland`), so
  a `fallback-x11` app draws on X where the session sees it.
- **Waydroid's container refused by SELinux** gets its own finding: `restorecon` before the restart.

### Added

- **`HostLauncherProbe.closeAndWait`**: closes a launcher open on the desktop and waits for it to go; Steam is
  asked with its own `-shutdown` (through the Flatpak when that is the one running) before a terminate.
- **`Launcher.stopOnHost`**: stops a game's host copy by the tokens `isRunning` counts it by.

### Fixed

- **`lutris-wrapper` is no longer Lutris.** A launcher's name followed by a separator now needs a version or a
  packaging word after it (`heroic-2.15.2.AppImage`, `heroic_amd64`): a Lutris game's own wrapper read as Lutris's
  UI and refused every private launch while a game was open.

- **`PhoneState`**: where a phone stands with this computer (online, unauthorized, offline, not connected), with
  each state's line and advice, so every picker words a phone waiting on "Allow USB debugging?" alike.
- **`AdbTools.wake()`**: starts the adb server when none runs and a binary can, and says whether it did. Pickers
  call it as they open: a phone on a cable is invisible without a server.

### Changed

- **`EmulatorInstances.byName` is `find`**, matching `EmulatorInstance.reference()` first — a phone's serial, any
  other instance's name — then the name. A phone's model name appears only after USB debugging is allowed, so a
  saved name lost the phone.

### Added

- **`RunningProbe.launcherUi(pid)`**: whether a process is a launcher's own UI (Steam, Heroic, Faugus, an Electron
  helper), so a window it owns is not taken for the game.

## [0.4.0] — 2026-10-23

### Added

- **`GitHubConfig.CATALOG_OWNER`, `CATALOG_REPO`, `CATALOG_BRANCH`**: the catalog repository
  `BotMakerDev/botmaker-catalog`, which lists bots and plugins. `catalogRawUrls()` now names its `catalog.json`
  (one URL) instead of the gallery's. The gallery's and the registry's addresses are removed: `INDEX_*`,
  `REGISTRY_*`, `PREVIOUS_OWNER`, `ENTRIES_DIR`, `VETTED_DIR`, `indexRawUrls()`, `registryIndexRawUrls()`,
  `entryPath()`, `vettedPath()`, `isGalleryConfigured()` and `isRegistryConfigured()`. `GitHubConfig.TOPIC`
  (`botmaker-bot`) is removed too: the catalog lists bots, and nothing writes or reads the topic.

- **`NativeController.grabWindow`**: a window's frames read again and again into a caller's `int[]`
  (`FrameGrab`, `FrameSink`), for a live feed. On X11 (`XShmGrab`) it works the way OBS reads a window:
  - It reads through MIT-SHM into one shared-memory segment, on an X connection of its own.
  - It keeps the composite pixmap named until the size changes.
  - A window the compositor does not redirect, as rootless XWayland's, is read directly.
  - A frame that still reads black goes to `captureWindow`.

  A 1280×692 game window takes 1.5–5 ms a frame, where `captureWindow` takes 17–27 ms. Other platforms read
  each frame by `captureWindow` and copy it.
- **`GameReadiness`**: whether a target's game can start now, off its launcher's files — Steam's
  `appmanifest_<id>.acf` `StateFlags` (installed, update pending, downloading while the client runs) and, while
  Steam is closed, a remembered account in `config/loginusers.vdf` (signed out), a Heroic game installed; other kinds `UNKNOWN`. `awaitLaunchable` waits out
  a download (`UPDATE_WAIT`, 30 min) and throws for a game not installed or a launcher signed out; `installLink`
  (`steam://install/<id>`) and `signInLink`. `SteamLibraryScanner.root()` and `manifest(root, id)`.
- **More launchers** (`docs/display-pipeline.md` §2 has where each runs):
  - **Bottles** (Linux): `LaunchKind.BOTTLES`, `bottles:<bottle>/<program>`, read off each `bottle.yml`
    (`BottlesLibrary`, native and Flatpak) and started with `bottles-cli run` as our child, so in a private display
    too.
  - **Steam's non-Steam shortcuts**: `SteamShortcuts` reads each account's binary `shortcuts.vdf`; each is a
    `steam:` game by its 64-bit game id (`SteamIds`), started by `steam://rungameid/`, found running by its
    32-bit app id.
  - **Windows' Start menu and Store apps**: `desktop:` on Windows is the AppUserModelID `Get-StartApps` lists
    (`WindowsApps`), started through `shell:AppsFolder`, with its program's icon. A Start menu shortcut to a
    Steam, Epic, Ubisoft Connect or Battle.net game is listed under its launcher.
  - **Ubisoft Connect and Battle.net** (Windows): `LaunchKind.URL`, `url:<link>`, opened by the launcher's
    handler; `UbisoftLibraryScanner` (its `Installs` key) and `BattleNetLibraryScanner` (uninstall entries, by a
    table of product codes).
  - **itch** (Windows): `ItchLibraryScanner`, each game's receipt for its title and its folder's largest program
    as an `exe:` target.
  - The EA app keeps no readable library; its games come through the Start menu.
- `GameLibraries.findGame` asks every provider of a platform (GOG and itch are both `exe`); `forPlatform` is gone.

### Fixed

- **Lutris's game list is read again only when its library changes**: `LutrisLibrary.games` keeps its list while
  `pga.db` (native or Flatpak) keeps its modified time, and for a minute only when no `pga.db` is found. Before, it
  ran `lutris -l` (about three seconds) whenever the last read was a minute old.
- **Lutris games were never listed** where Vulkan warns on start: `LutrisLibrary.parse` read from the first `[`,
  inside `WARNING: [Loader Message]`; it now reads from a `[` that starts a line.
- **A Lutris game on the Steam runner counts an open Steam**: `HostLauncherProbe.launchersOf`/`openLauncher`
  (Lutris's `runner`, `LutrisLibrary.Game.throughSteam`); before, the game went to the desktop's Steam.
- **A path under a launcher's Flatpak data is not the launcher**: the Flatpak id must be a whole argument
  (`runsFlatpakApp`), so `ls ~/.var/app/com.heroicgameslauncher.hgl/…` no longer reads as Heroic open.
- **`GameLauncher.kill` ends what a match started**: a Steam game outlived the kill of its `reaper`; our own
  tree and its children stay spared.
- **A Flatpak menu app runs without a Wayland socket** in a private display (`LaunchCommands.withoutWayland`), so
  a `fallback-x11` app draws on X where the session sees it.
- **Waydroid's container refused by SELinux** gets its own finding: `restorecon` before the restart.

### Added

- **`HostLauncherProbe.closeAndWait`**: closes a launcher open on the desktop and waits for it to go; Steam is
  asked with its own `-shutdown` (through the Flatpak when that is the one running) before a terminate.
- **`Launcher.stopOnHost`**: stops a game's host copy by the tokens `isRunning` counts it by.

### Fixed

- **`lutris-wrapper` is no longer Lutris.** A launcher's name followed by a separator now needs a version or a
  packaging word after it (`heroic-2.15.2.AppImage`, `heroic_amd64`): a Lutris game's own wrapper read as Lutris's
  UI and refused every private launch while a game was open.

- **`PhoneState`**: where a phone stands with this computer (online, unauthorized, offline, not connected), with
  each state's line and advice, so every picker words a phone waiting on "Allow USB debugging?" alike.
- **`AdbTools.wake()`**: starts the adb server when none runs and a binary can, and says whether it did. Pickers
  call it as they open: a phone on a cable is invisible without a server.

### Changed

- **`EmulatorInstances.byName` is `find`**, matching `EmulatorInstance.reference()` first — a phone's serial, any
  other instance's name — then the name. A phone's model name appears only after USB debugging is allowed, so a
  saved name lost the phone.

### Added

- **`RunningProbe.launcherUi(pid)`**: whether a process is a launcher's own UI (Steam, Heroic, Faugus, an Electron
  helper), so a window it owns is not taken for the game.

## [0.3.0] — 2026-10-18

### Added

- **Many pictures on one frame: `OpencvManager.findBestEach`.** Each `Search` (a template, its authored size, an
  optional area) gets its best match as `findBest` gives it, in order. The frame is prepared once instead of once
  a picture, and the pictures are matched in parallel on a pool of half the cores, kept off the common pool:
  190 pictures on a 1920×1080 frame went from 25.5 s to 8.3 s on 12 cores. All the cores were slower (9.2 s),
  since each full-frame match is bound by memory. An area bounds the search, and its match comes back in the
  frame's pixels. A search that cannot be matched (none, empty, unreadable) answers null alone. OpenCV's
  `matchTemplate` takes one template a call, so there is no native call for this.
- **A window carries its class and its process.** `GenericWindow.getWindowClass()` is X11's `WM_CLASS` (the
  application, the same on every computer whatever the title says), the owning program's file name on Windows
  and the owning app on macOS; `getPid()` the owning process.
- **`launch.GameWindows` says which window is a launch target's game:** a window of the class the bot names,
  else one the game's processes own (a Flatpak sandbox's pids included). A window only titled after the game is
  `Unsure`, for a person to be asked about — never the game's by default.
- **`launch.WindowIdentity` names a window on every computer:** its class, plus its exact title only when the
  class is one unrelated programs share (`steam_app_0`, every Proton game without a Steam id; `wine`,
  `explorer.exe`, the JVM's frames) — written `steam_app_0|Firestone`; such a class with no title names nothing.
  `GameWindows.named` finds the window one
  names, with no process scan. A game VM's guest window now carries its program as its class.

### Changed

- **A window titled after a game no longer counts as the game running** (`Launcher.isRunning`). Only an open
  window the bot names does (`isRunning(spec, WindowIdentity)`); a title-only one is traced. Studio's "BotMaker
  Blocks - Firestone" had made a closed Firestone look running. `RunningProbe.windowTitled` is gone.

### Fixed

- **A picture missing from a frame of its own size costs one match, not seven.** `findBestMatch` tried six
  scales around the authored one on every miss; a frame the size the picture was cut in shows it pixel for pixel or
  not at all, so it now stops after the first pass. A bot's popup check, which misses on almost every look, went
  from ~135 ms to ~20 ms per picture on a 1920×1080 frame.
- **`UriLauncher` no longer uses AWT on Linux.** `Desktop.browse` inside a JavaFX process could hang its caller;
  called from a menu on the FX thread, it froze the desktop under the menu's pointer grab. Linux goes straight
  to `xdg-open`.
- **A window title never matches BotMaker's own windows** (`WindowMatch.OWN_TITLE_PREFIX`), unless the title
  you name starts with BotMaker. A project named after its game made "Firestone" match Studio's "BotMaker Blocks
  - Firestone" while the game was closed. The launch was skipped as already running, and the bot clicked in
  Studio.
- **A masked picture match can no longer score Infinity.** A flat region (a toolbar) under a template with
  transparency left the whole-frame correlation dividing by zero. The score came out as ±Infinity, passed every
  threshold, and was clicked. A score outside [-1, 1] now counts as 0.

### Build

- **JitPack builds with `.jitpack/build.sh`**, the umbrella's `tools/jitpack/build.sh`: Maven 3.9.9 and every
  dependency from Google's mirror of Maven Central first, with backoff and Maven's 429 retry, so Central's
  `429 Too Many Requests` no longer loses a tag. The statx shim comes with it. v0.2.4 never built on JitPack:
  all five tries of the Maven tarball from Central got 429.

### Added

- **`LaunchSpec.runsOn(Os)` / `LaunchKind.runsOn(Os)`**: whether a system can launch a target at all — Faugus and
  Lutris are Linux's, a desktop entry not Windows', Epic's own launcher Windows' and the Mac's, an executable by
  its file (`.exe` Windows, `.app` Mac, else Linux or Mac), an app in Waydroid Linux's. What a bot listing several
  launchers picks its first workable one by.

## [0.2.5] — 2026-10-12

### Build

- **JitPack builds with `.jitpack/build.sh`**, the umbrella's `tools/jitpack/build.sh`: Maven 3.9.9 and every
  dependency from Google's mirror of Maven Central first, with backoff and Maven's 429 retry, so Central's
  `429 Too Many Requests` no longer loses a tag. The statx shim comes with it. v0.2.4 never built on JitPack:
  all five tries of the Maven tarball from Central got 429.

### Added

- **`LaunchSpec.runsOn(Os)` / `LaunchKind.runsOn(Os)`**: whether a system can launch a target at all — Faugus and
  Lutris are Linux's, a desktop entry not Windows', Epic's own launcher Windows' and the Mac's, an executable by
  its file (`.exe` Windows, `.app` Mac, else Linux or Mac), an app in Waydroid Linux's. What a bot listing several
  launchers picks its first workable one by.

## [0.2.4] — 2026-10-12

### Changed

- `ResolutionScaler` scales a template by the smaller axis' ratio when the live frame has another aspect ratio
  than the one it was cut from (a game fits its art and gives the rest to the edges); the mean otherwise.

### Added

- `Diag.info(source, message)`: a line printed and traced at the info level whether diagnostics are on or off,
  for a fact the host acts on (the SDK's "setup done").
- A manual `macos` CI job (Actions tab) runs the suite on Apple Silicon, the first step of the macOS port.
- **macOS window plumbing (`capture.mac.MacController`)**, through C APIs only. Windows are listed from
  CoreGraphics, captured with `CGWindowListCreateImage` (works on covered windows), and raised, moved and
  resized through Accessibility. Input has the two Windows paths. Background (the default) posts events into
  the app's own queue (`CGEventPostToPid`), so the cursor never moves. Take over posts real input at the HID
  tap. Coordinates are pixels (Retina 2×), and a window's rect is its frame, title bar included. Keys arrive
  as X keysyms and are translated to Mac key codes (Alt is Option, Meta is Command). A missing Screen
  Recording or Accessibility grant is named once, with its System Settings pane. Untried on a Mac.
- **A global input listener on macOS (`input.mac.MacInputListener`)**, a listen-only CoreGraphics event tap,
  so `InputListenerFactory.isSupported()` is true on a Mac. Events read as Linux's: pixels, X button numbers,
  and X keysyms that follow the keyboard layout and Shift. It refuses to start without Input Monitoring,
  naming the pane (`MacPermission.INPUT_MONITORING`). Untried on a Mac.
- `Executables.locate` and `resolve`: on macOS they also search `/opt/homebrew/bin`, `/usr/local/bin` and
  `/opt/local/bin`, since an app opened from Finder gets launchd's short `PATH`. They are for callers that
  spawn the path they get back; `find`, `onPath` and `exists` still search `PATH` only, so their yes is a
  spawn by name that works. `AdbTools` uses `locate`, and also looks in Android Studio's
  `~/Library/Android/sdk` when `ANDROID_HOME` is unset or blank.
- **A Mac's apps are `desktop:` targets.** `DesktopEntries` lists the `.app` bundles in `/Applications`,
  `~/Applications` and `/System/Applications`, one folder deep, so a GOG or native Mac game reaches the
  picker. The id is the bundle's path, started with `open -a`, whose refusal (a moved app) fails the launch. A
  running copy is known by its executable's whole path, never the app's bare name, and
  `LSApplicationCategoryType` files games under Game. An `exe:` target naming a `.app` runs the bundle's own
  executable, in every start path (`LaunchCommands.program`), so the process handle is the game's. Untried on
  a Mac.
- **Game VMs on an Apple Silicon Mac: `Hypervisor.TART`, `GuestOs.MACOS`** (umbrella doc 45). `vm.Tart`
  downloads Tart 2.38.0 itself (pinned SHA-256, unpacked into the cache, VMs under `<config>/vm/.tart`).
  `vm.TartSetup` clones Cirrus Labs' macOS `-base` image for the host's release, sizes it, and boots it until
  its guest agent answers. A start runs `tart run --no-graphics --vnc-experimental`, the Virtualization
  framework's own VNC server; its per-run address and password are read from `tart.log` (mode 600) in the VM's
  folder. Launches (`GuestLaunch.macCommand`, `open` as the signed-in user) and game processes
  (`GuestGame.macScript`) go through `tart exec`. `VmSetup`'s entry points hand a Tart VM to `TartSetup`;
  `VmRecord` gains `image`. A macOS guest's window list and auto-stop are open (`ROADMAP.md`). Untried on a Mac.
- **Linux game VMs on a Mac** (doc 45 §2.3). `Tart.image(LINUX)` is Cirrus Labs' Ubuntu 24.04 (arm64); after its
  agent answers, setup runs `LinuxAutoinstall.tartSetupScript` once: the `botmaker` account, the display packages,
  Canonical's arm64 Steam snap (x86 through FEX), the image's published `admin` password replaced and SSH off.
  No Wine or Legendary (x86): `Legendary` refuses a Tart VM. The guest channel is a new `GuestShell`, implemented
  by `GuestAgent` and by `TartGuest` (`tart exec … sudo -n`, files on standard input). `LinuxDisplay`,
  `LinuxGameCopy` and `VmSetup.guestHas` use it. On Tart a display is reached at `Tart.ip` (port 5900+N, keysyms),
  and a copy is served on the Mac's address on the VM's network (`Tart.hostSide`,
  `FolderServer.serve(folder, address)`). `GuestLauncher.linuxExecutable` takes the hypervisor (the snap's
  `/snap/bin/steam`), and `LinuxDisplay.requireLinuxOnQemu` is now `requireDisplays`. Untried on a Mac.
- `input.KeyNames`: X's names for function and editing keys (`Pause`, `F12`, `Scroll Lock`) where there is no
  libX11; a character is named by itself.

### Changed

- `IgnoredClickWatch` moved from `capture.windows` to `capture`, since macOS's background path uses it too.
- JitPack's Temurin download retries in a shell loop: one builder image has a curl too old for
  `--retry-all-errors`, which v0.2.2's `jitpack.yml` used.
- JitPack builds with a Maven 3.9.9 the build downloads itself as well: a broken builder's Maven could not
  start.

## [0.2.3] — 2026-10-10

### Changed

- JitPack's Temurin download retries in a shell loop: one builder image has a curl too old for
  `--retry-all-errors`, which v0.2.2's `jitpack.yml` used.
- JitPack builds with a Maven 3.9.9 the build downloads itself as well: a broken builder's Maven could not
  start.

## [0.2.2] — 2026-10-10

No source changes since v0.2.0. v0.2.0 and v0.2.1 never built on JitPack: its JDK download failed, and a tag
that built `Error` stays broken. This is the first of the three that resolves.

### Changed

- JitPack builds with a Temurin 25 the build downloads itself, not JitPack's SDKMan JDK.

## [0.2.1] — 2026-10-10

No source changes since v0.2.0; re-released for updated upstream pins.

### Added

- **A screen of its own for each bot in a Linux game VM: `vm.LinuxDisplay`.** `open(vm, title)` gives the bot
  an X display of its own in the guest, so several bots share the VM, each with its own pointer, keyboard and
  windows.
  - In the guest, each display is two systemd units run as the VM's user. `botmaker-display-N` runs Xvnc with
    the display's own VNC password, Openbox, and a loop that lists its windows and its game's processes into
    files each second. `botmaker-game-N` runs the game, whose control group holds every process the launch
    started, so a stop ends them all.
  - From the host, the display is reached through a loopback port QEMU forwards while the VM runs
    (`hostfwd_add`). Its password goes into the guest as a file, never a command line, which the guest agent
    logs.
  - `launch(spec)` starts the game there (`GuestLaunch.linuxCommand`): `steam -applaunch`, `legendary launch`,
    a Windows program through Wine, a path or a command line.
  - `game(stop)` reads the listed processes, or ends them. `screen()` is the display's `VncController`, whose
    windows are the display's own, framed as Windows lists them.
  - `close()` ends the display and its game. Xvnc also ends by itself a minute after its last viewer left.
  - Two displays at once worked live: each listed its own window and game, and a click or a stop on one
    reached that one alone.
  - The scripts are written at each `open`, so a VM set up before them gets them.
  - Each display's game has a Wine prefix of its own (`~/.wine-display-N`): one prefix's `wineserver` would
    be the first game's, and stopping it would end the others'. A stop kills what is left after 15 s, as
    Wine's services ignore SIGTERM.
- **A Linux guest's store launchers are found where its setup put them** (`GuestLauncher.linuxExecutable`,
  `VmSetup.guestHas`).
- **`GameCopy` copies into a Linux game VM on QEMU** (`LinuxGameCopy`). The guest fetches the game with `curl`
  from the same loopback `FolderServer`, skipping files already there whole.
  - A Steam game goes into `~/.steam/steam/steamapps/common` with this PC's `.acf`.
  - An Epic game goes into `~/Games`, then `legendary import` once Legendary is signed in.
  - `copy` returns an `Outcome`, whose `said(game)` tells the user what to do next.
  - Firestone, 754 MB, was copied live in 70 s. On a bot's display it ran under Wine, in software, up to its
    sign-in.
- **`Legendary` signs a Linux VM's Legendary in to Epic.** `SIGN_IN_PAGE` opens in this PC's browser, and
  `code(pasted)` reads the one-time code the page shows. `signIn(vm, code)` hands that code to the guest as a
  file, never a command line, and `signedIn(vm)` answers only yes or no.
- **A Linux game VM installs Wine at its setup**; a VM set up before that gets it at its first Epic copy.
- **A Linux game VM, set up unattended (QEMU).** `VmSetup.prepare` takes a `vm.GuestOs`, `WINDOWS` or
  `LINUX`. `VmSpec` and `VmRecord` carry it, and a record without it reads as Windows. For Linux:
  - Studio downloads Ubuntu Server 24.04.5 itself, checked against Canonical's SHA-256
    (`LinuxAutoinstall.UBUNTU`, 4 GB, cached once). It tries the current releases' folder, then the archive
    the disc moves to once the next point release replaces it.
  - The answer is a cloud-init `CIDATA` disc with an autoinstall. It creates the account, and installs the
    guest agent (or open-vm-tools), TigerVNC, Openbox, `xdotool` and `wmctrl`.
  - Ubuntu's installer asks before it writes the disk unless `autoinstall` is on the kernel's command line. QEMU
    therefore boots the disc's own kernel (`Qemu.Kernel`, copied off the disc by `IsoFiles`); no key is
    pressed. It does so until the installer has restarted the VM (`installer-done`), so a start that ended
    halfway installs again from the start.
  - The first start installs Steam (with its i386 libraries and its licence answered) and Legendary 0.21.1,
    checked against its SHA-256. A unit of its own then waits for cloud-init to finish, deletes the copies
    of the answer (cloud-init's, and `/var/log/installer`; they hold the password), turns cloud-init off, and
    writes `/var/lib/botmaker/ready`.
  - Live on QEMU: the install took 9 minutes after the download. Steam, Legendary, Xvnc, Openbox, `xdotool`
    and `wmctrl` were there, and no file or log in the guest held the password.
  - QEMU keeps a Linux guest's clock in UTC, and a `.vmx` names it `ubuntu-64`. A Linux VM on VMware is
    refused for now, since VMware can't put `autoinstall` on the installer's command line.
  - A Linux VM's desktop launches, store launchers, game processes, window list and game copies are refused
    with a sentence (`VmSetup.requireWindows`) until its displays exist.
- **A game's processes inside a game VM.** `VmSetup.game(vm, credentials, spec, stop)` runs a PowerShell
  check in a Windows guest, through the guest agent or vmrun. It returns the target's processes (`vm.GuestGame`)
  and, with `stop`, ends each one's process tree first (`taskkill /F /T`).
  - A Steam or Epic game is every process whose program lies in its install folder, as the guest's launcher
    records it (`appmanifest_<id>.acf` in each Steam library, Epic's `.item` by `AppName`).
  - An `exe:` target is every process in its program's folder, so a stub that starts the game beside it
    counts. A folder of Windows', a folder right under a drive, and a bare name use the program's file name
    instead, as a packaged app (Notepad) runs from elsewhere.
  - A command line, or a game its launcher has no record of, is `RunState.UNKNOWN`.
  - A process that outlives the stop is reported: the call fails rather than say it stopped.
  - `VmSetup.installInGuest` and `game` share one guest PowerShell runner, which also reads vmrun's timeout.
  - A check takes 2–4 s through QEMU's agent and about 5 s through vmrun.
- **`launch.RunState`** (`RUNNING`, `STOPPED`, `UNKNOWN`): whether a target runs where it was launched.
- **The windows inside a game VM.** `vm.GuestWindows` writes a hidden PowerShell loop into a Windows guest and
  starts it on the signed-in desktop. Each second it lists the guest's visible top-level windows (handle,
  process, visible frame, title, which one has the focus) into `C:\BotMaker\windows.tsv`. The host reads that
  file through the guest tools, once a second in the background. A read takes about 7 ms through QEMU's agent
  and 0.6 s through vmrun, so no capture waits on it. A list that can't be read for 10 s is dropped. A named mutex
  keeps one loop running, so starting it at every connection is harmless. `VncController.connect` takes the
  list (`vnc.GuestWindow`). `getAllWindows` returns the guest's windows, each captured as its part of the
  screen and clicked relative to it. `getForegroundWindow` is the guest's, and `focusWindow` clicks a window's
  title bar. A guest that lists nothing still shows the whole screen as one window. `VmSetup.start` passes the
  list. Live on `vmw` (VMware) and `live` (QEMU): Notepad listed at its frame and captured as it is.
- **A game of this PC copied into a game VM.** `vm.GameCopy.onThisPc()` lists the Steam and Epic games here;
  `GameCopy.copy` has the guest copy one's folder into the folder its launcher installs to, skipping files
  already there whole, then writes the launcher's record (Steam's `.acf`; Epic's `.item` and
  `LauncherInstalled.dat` entry) so it checks rather than downloads. No account on this PC. A QEMU guest
  fetches the folder from a loopback `FolderServer` (token, read-only, at `10.0.2.2`); a VMware guest reads it
  from a VMware shared folder, read-only, shared with that VM for the copy's length only
  (`VmwareWorkstation.shareFolder`), and writes its progress in the guest for this PC to read. Measured:
  Firestone, 754 MB, in 47 s (QEMU) and 26 s (VMware). `GuestAgent.readFile`; `SteamLibraryScanner.manifestOf`,
  `EpicLibraryScanner.manifestOf`.
- **A VM's screen as a `NativeController`.** `vnc.VncController` connects to the VNC server a hypervisor
  serves for a virtual machine on this computer. It captures the screen and sends clicks, drags, the wheel,
  keys and text as VNC messages, so this computer's cursor and keyboard are never touched. The protocol is
  `vnc.RfbClient`'s (RFB 3.3–3.8, None or VNC Authentication, Raw and CopyRect). It decodes pixels in the
  format the server sends: VMware's server ignores a client's SetPixelFormat, and the library used before
  showed white as magenta there. `Keysyms` turns the Windows
  virtual-key codes a bot passes into the X keysyms VNC sends. Once the server is gone, it degrades rather
  than throws.

- **The parts of a game VM, for VMware Workstation and QEMU** (`vm`). `Hypervisor.detect()` picks VMware
  when it is installed, else QEMU. `VmwareWorkstation` drives `vmrun` and `vmware-vdiskmanager`. `Qemu`
  installs from winget and builds a headless command line: the Windows Hypervisor Platform, UEFI, NVMe, a USB
  tablet, and VNC and QMP on loopback. `QmpClient` speaks QMP. `VmxFile` edits a `.vmx` in place, in its own
  encoding. `GuestUnattend` writes the `autounattend.xml` that installs Windows 11 with nobody at the keyboard:
  - it skips the TPM and Secure Boot checks;
  - it creates a local account that signs in automatically;
  - at first sign-in it installs the guest tools and creates a launch task.

  `IsoImage` writes the ISO 9660 + Joliet disc that carries that file. `VmCredentials` keeps the guest and
  VNC passwords encrypted with DPAPI.

- **Setting a game VM up, end to end** (`vm.VmSetup`). `problems()` names what stops it: no hypervisor, the
  Windows Hypervisor Platform off for QEMU (`enableHypervisorPlatform()` turns it on), too little disk or
  memory, no Windows disc. `prepare()` makes the VM's folder under `UserDirs.config()/vm`:
  - its passwords;
  - its answer disc, in the Windows disc's own language, carrying virtio-win's guest tools for QEMU;
  - its disk and configuration.

  `install()` starts the VM, presses the key the Windows disc waits for, and follows Setup over VNC until the
  guest says the first sign-in is done. It resumes after a restart of the host, and ejects and deletes the
  answer disc at the end. QEMU runs with `-no-reboot` on the Hypervisor Platform's own interrupt controller:
  a restart inside it hangs the firmware or stops the processor, so `install()` starts QEMU again each time
  Windows restarts, and when QEMU pauses the VM (umbrella doc 44 §4b.2.1). Under VMware the firmware waits
  10 s and boots the discs first, and the key is pressed only once the disc's prompt is on screen: a key
  pressed earlier opens VMware's Boot Manager. The Tools disc is found by its `VMwareToolsUpgrader.exe`, and
  its installer is `setup64.exe` on older discs, `setup.exe` on current ones. A VM's disk is 64 GB by default,
  Windows 11's minimum, and takes only what Windows writes.
  `start()` starts a VM and connects to its screen, choosing new ports for any that were taken since.
  `VmRecord` keeps each VM's record and `VmInventory` lists them (`find(name)` reads one). `GuestAgent` reads,
  writes and runs inside a QEMU guest. `guestReady()` says whether a guest has signed in and its tools
  answer, and `runOnDesktop()` runs a command on the guest's desktop: it writes the launch script and starts
  the launch task, through the guest agent under QEMU and through vmrun under VMware, which creates the task in
  a VM that lacks it. It returns once the script has run its command (the script deletes
  `C:\BotMaker\launch.pending`), one launch at a time. Live, a second launch written sooner took the first one's
  place, and `vmrun -interactive` was no way to launch. It mangled the command's quotes, and it ended whatever
  `start` handed off once its own program exited. `GuestLaunch` turns a launch target into that
  command: a path, a command line, Steam or Epic, each handed off with `start ""`.
- **A game VM's store launchers** (`vm.GuestLauncher`, Steam and Epic). `VmSetup.guestHas()` says whether the
  guest has one, and `installInGuest()` downloads its installer in the guest and runs it silently, waiting for
  it (both installed on the `live` VM; Steam's bootstrapper took 5 s; Epic on the VMware VM in 102 s). Epic's
  installer of 2026-10 puts it under `Program Files`, older ones under `Program Files (x86)`: both are looked
  for. `GuestAgent.run()` waits for a program and hands back its exit code and output.
  `VmwareWorkstation.runPowerShell()` does the same under VMware: PowerShell started straight by `vmrun` has
  no output to write to and exits 1 at once, so the script goes into the guest as a file and `cmd` runs it with
  its output sent to another, which comes back.
- **Shutting a game VM down, and knowing why one stopped.** `VmSetup.shutDown()` presses the VM's power
  button (QEMU's `system_powerdown`, VMware's `stop soft`), waits for Windows, and powers it off after three
  minutes. A QEMU VM has a second QMP port (`VmRecord.eventsPort`, given to an older record at its next
  start): `QmpEvents` listens there and says why QEMU ended (a Windows restart, a shutdown, ended from
  outside). `VmAutoStop` keeps a VM's own settings in its folder: shut down when Studio closes, which a
  PowerShell process watching Studio's process does even after a crash, and after some minutes with no VNC
  client (`QmpClient.vncClients()`, QEMU only).

- **Installing a game on an emulator, and making a new instance.** `PlayStoreSearch` finds an app on Google
  Play by name from this computer. `EmulatorInstall` starts the instance if needed, then either opens the app's
  Google Play page there and waits for the install, or installs an `.apk`, `.xapk` or `.apks` file (splits
  and OBB data included, `ApkFile`). `Platforms.newInstances()` lists how each installed product adds an
  instance: the LDPlayer, MEmu and MuMu consoles create one; BlueStacks and GameLoop open their own manager.
  `EmulatorReadiness.bringUp` is the start-and-wait step that installing and app launches now share.

- **Phones found on the network, and QR pairing.** `AdbTools.mdnsServices()` reads what a running adb server
  has heard announced (`host:mdns:services`, over its socket, so it starts nothing), and `unconnected` keeps the
  phones announcing a debugging port that adb isn't connected to. `AdbTools.pairByQr` pairs the phone that
  scans a `QrPairing` code: it waits for the phone to announce the code's pairing port, runs `adb pair`, then
  connects to the port the phone announces next.

- **`WindowsLiveInputTest`: the Windows input and capture paths against a real window.** Opt-in
  (`-Dbotmaker.live=true`, Windows only), since the take-over part moves the real cursor and types. It uses a
  bare Win32 stand-in with a title bar that records what its window procedure receives. It checks every
  button, a drag, the wheel, keys, Alt+Enter and text in the background, and that the cursor never moves there.
  It checks the click through a covering window, the capture's size, and that no title bar or covering window
  ends up in it. It checks the ignored-click warning (once for a window that never repaints, never for one
  that does), WGC on a covered window and across a resize, and take-over clicks, drags, the wheel, relative
  moves, AltGr `@` and a character with no key on the layout. It also lists the installed launchers' games. A
  fullscreen stand-in checks the screen-sized capture and a click through a click-through overlay box, and
  that an overlay excluded from capture (`WDA_EXCLUDEFROMCAPTURE`) stays out of the game's frame.

- **Lutris and the app menu are launch targets.**
  - `lutris:<id>` starts a Lutris game the way its own shortcut does (`lutris lutris:rungameid/<id>`, then the
    Flatpak). `LutrisLibrary` lists the installed games through `lutris -l -o -j`, cached for a minute, and a
    running one is found by the title its `lutris-wrapper` carries.
  - `desktop:<id>` starts a menu entry with `gtk-launch`. `DesktopEntries` reads the XDG `applications/` folders
    the way a menu does. It recognises the shortcuts Steam, Faugus, Lutris, Heroic and Waydroid write for their
    games, so each game is that launcher's target, not a second entry.
- **More game libraries:** `LutrisLibraryScanner`, `DesktopEntryScanner` and, on Windows, `GogLibraryScanner`,
  which reads GOG's registry key and lists each game as an `exe:` target.
- `FaugusEntries` adds a Windows program to Faugus Launcher's `games.json` with Faugus's own default prefix and
  runner, and gives the Flathub command that installs Faugus.
- **Windows: every gesture runs in the background.** Right and middle clicks, the side buttons, moves, drags,
  the wheel and keys are now posted to the game window, the way left clicks already were. The cursor and the
  keyboard stay the user's. Before, all of them moved the real pointer or pressed the real keys. A key carries its
  scan code, and Alt, F10 and Alt-held keys go as `WM_SYSKEY*`. A click on a window reaches it even when it is
  covered.
- **Windows: background clicks that change nothing are reported.** The first three background clicks of a run
  are checked against the window before and after. If none changed it, the run warns once and names "Take over
  the mouse and keyboard" (`IgnoredClickWatch`). `Diag.warn` prints such a line whether debug output is on or off.
- **Windows: Windows.Graphics.Capture, opt-in.** `-Dbotmaker.windows.capture=wgc` reads a window through the
  compositor, which covers a DirectX game and a covered window. It has not run on Windows yet, so it is off by
  default.

### Fixed

- **A new VMware game VM installs Windows unattended.** `VmSetup.install` pressed Space for 45 s to boot the
  Windows disc; on VMware, Setup's first screen shows within that time with Cancel focused, so a later key
  ended Setup and the VM restarted to its Boot Manager, live. Once the disc's prompt has shown, the keys now stop
  when it has been gone for two frames in a row (`VmSetup.PromptKeys`), on QEMU too.
- **A download that takes over 30 s no longer fails.** `Downloads.fetch` set the request's 30 s timeout, and
  the JDK closes the response body when that runs out, even mid-download: Ubuntu's 4 GB disc stopped at 1.8 GB,
  live. That limit now covers only the server's answer; the body then reads for as long as it takes, and fails
  only when no byte arrives for 30 s.
- **An emulator app has its name, not its package.** `AdbDevice.appLabel` reads `<application android:label>` out
  of the installed APK's binary manifest and follows it into `resources.arsc` (default language, then English),
  over the same ranged reads as the icon (`ApkZip`), so "Clash of Clans" instead of `com.supercell.clashofclans`.
  `EmulatorProbe` lists apps with their names, reading each once and remembering it, and `EmulatorProbe.refresh`
  keeps an instance's apps, names and icons in `EmulatorAppCache` (`iconPath` gives the picture as a file).
  A BlueStacks or GameLoop with no engine process running anywhere is stopped, so MuMu, which also answers on
  5555, no longer passes for it.

- **Emulator discovery finds current LDPlayer, MEmu, MuMu, MSI App Player and GameLoop installs.** Each was
  looked for under a registry key its current version no longer writes; a product is now also found by its
  *Apps & features* entry and default folder, and every BlueStacks edition is read. Instances carry the names
  the product's own console shows (`ldconsole list2`, `memuc listvms`, `MuMuManager info`), MuMu's port is the
  one its config forwards, and two products asking for the same port are both listed instead of one hiding the
  other. A GameLoop with no Android engine yet says so. Registry reads no longer spawn `reg.exe`.

- **An emulator is running when its product says so, not when its port answers.** BlueStacks, LDPlayer's
  first instance and GameLoop share `127.0.0.1:5555`, so one running made all of them look running, and a launch
  aimed at a stopped LDPlayer drove BlueStacks. Each instance now carries the `EmulatorState` its console tool
  or engine process reports, and `EmulatorLiveness` combines it with the port: a stopped instance whose port
  answers names who holds it ("port 5555 is in use by BlueStacks: Pie64"), two products both up on one address
  are both refused, and a product up with its port
  closed has its ADB off and says where to turn it on (LDPlayer 14 ships that way). `EmulatorProbe.isRunning`,
  `EmulatorReadiness.isReady` and `EmulatorAppLauncher` use it.

- **Game covers: Steam's are found again, and an Epic game has one.** A newer Steam client keeps each library
  picture one folder down, under a content hash (`librarycache/<appid>/<hash>/library_capsule.jpg`), so
  `SteamLibraryScanner` found no cover for a game it had cached that way; both levels are looked at now, the
  portrait capsule first. Epic keeps no cover on disk, so an Epic game's `artwork()` is its program's own icon,
  read from the program's icon resource at 256 px into the cache's `game-icons/` (Windows only). A game Epic
  launches through its online-services bootstrapper, whose icon is Epic's logo on every game, gets the icon of
  its own program beside it.
- **Windows: an arrow key is an arrow, not number-pad 4.** Windows 11 maps `VK_LEFT` to a bare `0x4B`, with
  no extended prefix. So a background arrow arrived without the extended bit, and a take-over arrow arrived as
  `VK_NUMPAD4`, typing a `4`. Every key with an `E0` scan code is now always sent extended, on both paths:
  arrows, Insert, Delete, Home, End, Page Up/Down, Win, the menu key, and the media keys
  (`WindowMessages.ScanCode.of(vk, vscEx)`).

- **Windows: clicks on a windowed game no longer land a title bar too high.** A window's rect was its outer
  rect, while the capture was its client area. `PrintWindow` also drew the title bar into the client-sized frame.
  The rect is now the client area, `PrintWindow` draws the client area only, and `moveWindow`/`resizeWindow` place
  and size the client area.
- **Windows: scaled screens.** Every coordinate call runs per-monitor DPI aware, and the process asks for
  per-monitor v2 at start-up, so the window rect, the capture and the click agree at 125% and 150%. A screen copy
  is taken in device pixels.
- **Windows: a covered window is never captured as the window on top of it.** A screen copy is taken only when
  the window is on top at its own rect. A black frame is detected on a fixed grid, not 10 random pixels.
- **Windows: take-over input uses `SendInput` with scan codes**, extended keys included, in place of
  `mouse_event`/`keybd_event`. Before, the arrow keys arrived as the numeric keypad's. A character with no key on
  the layout is typed as Unicode, and one behind AltGr (an AZERTY `@`) gets its Ctrl+Alt. Relative motion, for mouselook, is a real relative event.

- **A scaled desktop is read in device pixels.** Under `GDK_SCALE=2` (KDE's 200% on X11), AWT reported a
  1920×1080 screen as 960×540 and Robot grabbed it at that size, while XTEST clicks in 1920×1080, so a match was
  clicked at half its distance from the corner. `ScreenCapture` (`getVirtualScreenBounds`, `monitorBounds`,
  `screens`) and `RobotCapture` now answer in device pixels, through the new `ScreenGeometry`, which multiplies
  each screen's logical rectangle by that screen's own scale. `RobotCapture.capture(robot, rect)` grabs any
  device rectangle at full resolution.
- **The window capture's composite rung works.** It reads a pixmap, whose image Xlib returns with every colour
  mask 0, and decoding masked with 0 gave pure black. So every capture fell through to the rungs that miss covered
  pixels, and inside gamescope the frame was black.
- **Clicks inside gamescope land on the pixel.** The focus-relative warp correction now uses the focused window's
  top-level. Before, it used the input-focus window itself, and AWT keeps focus on a 1×1 child at (-1,-1), so
  every click on such a game landed 1 px right and down.

### Changed

- `launch.LaunchIsolation` and `capture.GamescopeHost` moved to botmaker-session (`session.launch`,
  `session.display`): the isolation policy is the session module's, and nothing here used either.
- Steam's own tools are no longer listed as games: Proton, the Steam Linux Runtimes and the Steamworks
  redistributables (`SteamLibraryScanner.isTool`).

- The pom carries a real version, `-SNAPSHOT` on `main` and the release version on a tag, instead of the
  cosmetic `0.0.0-SNAPSHOT` (umbrella `docs/refactor/43-real-versions.md`).
- Published as `com.github.BotMakerDev:botmaker-shared` (was `com.github.LiQiyeDev`). Tags already built
  under the old groupId still resolve under it.

### Added

- **Click-through windows.** `NativeController.makeInputTransparent(title)` gives a shown window an empty
  input region (X11 Shape extension, libXext), so every click, the user's and the bot's own, reaches the
  window beneath; it answers false where it cannot (Windows, Wayland, no libXext). For an overlay drawn over a
  running bot.
- **Where the bot is in its program.** `TelemetryEvent.Step(activity, action, line)`, tag 8. An older host
  skips the new tag, as it does any tag it does not know.

## [0.2.0] — 2026-10-10

### Added

- **A screen of its own for each bot in a Linux game VM: `vm.LinuxDisplay`.** `open(vm, title)` gives the bot
  an X display of its own in the guest, so several bots share the VM, each with its own pointer, keyboard and
  windows.
  - In the guest, each display is two systemd units run as the VM's user. `botmaker-display-N` runs Xvnc with
    the display's own VNC password, Openbox, and a loop that lists its windows and its game's processes into
    files each second. `botmaker-game-N` runs the game, whose control group holds every process the launch
    started, so a stop ends them all.
  - From the host, the display is reached through a loopback port QEMU forwards while the VM runs
    (`hostfwd_add`). Its password goes into the guest as a file, never a command line, which the guest agent
    logs.
  - `launch(spec)` starts the game there (`GuestLaunch.linuxCommand`): `steam -applaunch`, `legendary launch`,
    a Windows program through Wine, a path or a command line.
  - `game(stop)` reads the listed processes, or ends them. `screen()` is the display's `VncController`, whose
    windows are the display's own, framed as Windows lists them.
  - `close()` ends the display and its game. Xvnc also ends by itself a minute after its last viewer left.
  - Two displays at once worked live: each listed its own window and game, and a click or a stop on one
    reached that one alone.
  - The scripts are written at each `open`, so a VM set up before them gets them.
  - Each display's game has a Wine prefix of its own (`~/.wine-display-N`): one prefix's `wineserver` would
    be the first game's, and stopping it would end the others'. A stop kills what is left after 15 s, as
    Wine's services ignore SIGTERM.
- **A Linux guest's store launchers are found where its setup put them** (`GuestLauncher.linuxExecutable`,
  `VmSetup.guestHas`).
- **`GameCopy` copies into a Linux game VM on QEMU** (`LinuxGameCopy`). The guest fetches the game with `curl`
  from the same loopback `FolderServer`, skipping files already there whole.
  - A Steam game goes into `~/.steam/steam/steamapps/common` with this PC's `.acf`.
  - An Epic game goes into `~/Games`, then `legendary import` once Legendary is signed in.
  - `copy` returns an `Outcome`, whose `said(game)` tells the user what to do next.
  - Firestone, 754 MB, was copied live in 70 s. On a bot's display it ran under Wine, in software, up to its
    sign-in.
- **`Legendary` signs a Linux VM's Legendary in to Epic.** `SIGN_IN_PAGE` opens in this PC's browser, and
  `code(pasted)` reads the one-time code the page shows. `signIn(vm, code)` hands that code to the guest as a
  file, never a command line, and `signedIn(vm)` answers only yes or no.
- **A Linux game VM installs Wine at its setup**; a VM set up before that gets it at its first Epic copy.
- **A Linux game VM, set up unattended (QEMU).** `VmSetup.prepare` takes a `vm.GuestOs`, `WINDOWS` or
  `LINUX`. `VmSpec` and `VmRecord` carry it, and a record without it reads as Windows. For Linux:
  - Studio downloads Ubuntu Server 24.04.5 itself, checked against Canonical's SHA-256
    (`LinuxAutoinstall.UBUNTU`, 4 GB, cached once). It tries the current releases' folder, then the archive
    the disc moves to once the next point release replaces it.
  - The answer is a cloud-init `CIDATA` disc with an autoinstall. It creates the account, and installs the
    guest agent (or open-vm-tools), TigerVNC, Openbox, `xdotool` and `wmctrl`.
  - Ubuntu's installer asks before it writes the disk unless `autoinstall` is on the kernel's command line. QEMU
    therefore boots the disc's own kernel (`Qemu.Kernel`, copied off the disc by `IsoFiles`); no key is
    pressed. It does so until the installer has restarted the VM (`installer-done`), so a start that ended
    halfway installs again from the start.
  - The first start installs Steam (with its i386 libraries and its licence answered) and Legendary 0.21.1,
    checked against its SHA-256. A unit of its own then waits for cloud-init to finish, deletes the copies
    of the answer (cloud-init's, and `/var/log/installer`; they hold the password), turns cloud-init off, and
    writes `/var/lib/botmaker/ready`.
  - Live on QEMU: the install took 9 minutes after the download. Steam, Legendary, Xvnc, Openbox, `xdotool`
    and `wmctrl` were there, and no file or log in the guest held the password.
  - QEMU keeps a Linux guest's clock in UTC, and a `.vmx` names it `ubuntu-64`. A Linux VM on VMware is
    refused for now, since VMware can't put `autoinstall` on the installer's command line.
  - A Linux VM's desktop launches, store launchers, game processes, window list and game copies are refused
    with a sentence (`VmSetup.requireWindows`) until its displays exist.
- **A game's processes inside a game VM.** `VmSetup.game(vm, credentials, spec, stop)` runs a PowerShell
  check in a Windows guest, through the guest agent or vmrun. It returns the target's processes (`vm.GuestGame`)
  and, with `stop`, ends each one's process tree first (`taskkill /F /T`).
  - A Steam or Epic game is every process whose program lies in its install folder, as the guest's launcher
    records it (`appmanifest_<id>.acf` in each Steam library, Epic's `.item` by `AppName`).
  - An `exe:` target is every process in its program's folder, so a stub that starts the game beside it
    counts. A folder of Windows', a folder right under a drive, and a bare name use the program's file name
    instead, as a packaged app (Notepad) runs from elsewhere.
  - A command line, or a game its launcher has no record of, is `RunState.UNKNOWN`.
  - A process that outlives the stop is reported: the call fails rather than say it stopped.
  - `VmSetup.installInGuest` and `game` share one guest PowerShell runner, which also reads vmrun's timeout.
  - A check takes 2–4 s through QEMU's agent and about 5 s through vmrun.
- **`launch.RunState`** (`RUNNING`, `STOPPED`, `UNKNOWN`): whether a target runs where it was launched.
- **The windows inside a game VM.** `vm.GuestWindows` writes a hidden PowerShell loop into a Windows guest and
  starts it on the signed-in desktop. Each second it lists the guest's visible top-level windows (handle,
  process, visible frame, title, which one has the focus) into `C:\BotMaker\windows.tsv`. The host reads that
  file through the guest tools, once a second in the background. A read takes about 7 ms through QEMU's agent
  and 0.6 s through vmrun, so no capture waits on it. A list that can't be read for 10 s is dropped. A named mutex
  keeps one loop running, so starting it at every connection is harmless. `VncController.connect` takes the
  list (`vnc.GuestWindow`). `getAllWindows` returns the guest's windows, each captured as its part of the
  screen and clicked relative to it. `getForegroundWindow` is the guest's, and `focusWindow` clicks a window's
  title bar. A guest that lists nothing still shows the whole screen as one window. `VmSetup.start` passes the
  list. Live on `vmw` (VMware) and `live` (QEMU): Notepad listed at its frame and captured as it is.
- **A game of this PC copied into a game VM.** `vm.GameCopy.onThisPc()` lists the Steam and Epic games here;
  `GameCopy.copy` has the guest copy one's folder into the folder its launcher installs to, skipping files
  already there whole, then writes the launcher's record (Steam's `.acf`; Epic's `.item` and
  `LauncherInstalled.dat` entry) so it checks rather than downloads. No account on this PC. A QEMU guest
  fetches the folder from a loopback `FolderServer` (token, read-only, at `10.0.2.2`); a VMware guest reads it
  from a VMware shared folder, read-only, shared with that VM for the copy's length only
  (`VmwareWorkstation.shareFolder`), and writes its progress in the guest for this PC to read. Measured:
  Firestone, 754 MB, in 47 s (QEMU) and 26 s (VMware). `GuestAgent.readFile`; `SteamLibraryScanner.manifestOf`,
  `EpicLibraryScanner.manifestOf`.
- **A VM's screen as a `NativeController`.** `vnc.VncController` connects to the VNC server a hypervisor
  serves for a virtual machine on this computer. It captures the screen and sends clicks, drags, the wheel,
  keys and text as VNC messages, so this computer's cursor and keyboard are never touched. The protocol is
  `vnc.RfbClient`'s (RFB 3.3–3.8, None or VNC Authentication, Raw and CopyRect). It decodes pixels in the
  format the server sends: VMware's server ignores a client's SetPixelFormat, and the library used before
  showed white as magenta there. `Keysyms` turns the Windows
  virtual-key codes a bot passes into the X keysyms VNC sends. Once the server is gone, it degrades rather
  than throws.

- **The parts of a game VM, for VMware Workstation and QEMU** (`vm`). `Hypervisor.detect()` picks VMware
  when it is installed, else QEMU. `VmwareWorkstation` drives `vmrun` and `vmware-vdiskmanager`. `Qemu`
  installs from winget and builds a headless command line: the Windows Hypervisor Platform, UEFI, NVMe, a USB
  tablet, and VNC and QMP on loopback. `QmpClient` speaks QMP. `VmxFile` edits a `.vmx` in place, in its own
  encoding. `GuestUnattend` writes the `autounattend.xml` that installs Windows 11 with nobody at the keyboard:
  - it skips the TPM and Secure Boot checks;
  - it creates a local account that signs in automatically;
  - at first sign-in it installs the guest tools and creates a launch task.

  `IsoImage` writes the ISO 9660 + Joliet disc that carries that file. `VmCredentials` keeps the guest and
  VNC passwords encrypted with DPAPI.

- **Setting a game VM up, end to end** (`vm.VmSetup`). `problems()` names what stops it: no hypervisor, the
  Windows Hypervisor Platform off for QEMU (`enableHypervisorPlatform()` turns it on), too little disk or
  memory, no Windows disc. `prepare()` makes the VM's folder under `UserDirs.config()/vm`:
  - its passwords;
  - its answer disc, in the Windows disc's own language, carrying virtio-win's guest tools for QEMU;
  - its disk and configuration.

  `install()` starts the VM, presses the key the Windows disc waits for, and follows Setup over VNC until the
  guest says the first sign-in is done. It resumes after a restart of the host, and ejects and deletes the
  answer disc at the end. QEMU runs with `-no-reboot` on the Hypervisor Platform's own interrupt controller:
  a restart inside it hangs the firmware or stops the processor, so `install()` starts QEMU again each time
  Windows restarts, and when QEMU pauses the VM (umbrella doc 44 §4b.2.1). Under VMware the firmware waits
  10 s and boots the discs first, and the key is pressed only once the disc's prompt is on screen: a key
  pressed earlier opens VMware's Boot Manager. The Tools disc is found by its `VMwareToolsUpgrader.exe`, and
  its installer is `setup64.exe` on older discs, `setup.exe` on current ones. A VM's disk is 64 GB by default,
  Windows 11's minimum, and takes only what Windows writes.
  `start()` starts a VM and connects to its screen, choosing new ports for any that were taken since.
  `VmRecord` keeps each VM's record and `VmInventory` lists them (`find(name)` reads one). `GuestAgent` reads,
  writes and runs inside a QEMU guest. `guestReady()` says whether a guest has signed in and its tools
  answer, and `runOnDesktop()` runs a command on the guest's desktop: it writes the launch script and starts
  the launch task, through the guest agent under QEMU and through vmrun under VMware, which creates the task in
  a VM that lacks it. It returns once the script has run its command (the script deletes
  `C:\BotMaker\launch.pending`), one launch at a time. Live, a second launch written sooner took the first one's
  place, and `vmrun -interactive` was no way to launch. It mangled the command's quotes, and it ended whatever
  `start` handed off once its own program exited. `GuestLaunch` turns a launch target into that
  command: a path, a command line, Steam or Epic, each handed off with `start ""`.
- **A game VM's store launchers** (`vm.GuestLauncher`, Steam and Epic). `VmSetup.guestHas()` says whether the
  guest has one, and `installInGuest()` downloads its installer in the guest and runs it silently, waiting for
  it (both installed on the `live` VM; Steam's bootstrapper took 5 s; Epic on the VMware VM in 102 s). Epic's
  installer of 2026-10 puts it under `Program Files`, older ones under `Program Files (x86)`: both are looked
  for. `GuestAgent.run()` waits for a program and hands back its exit code and output.
  `VmwareWorkstation.runPowerShell()` does the same under VMware: PowerShell started straight by `vmrun` has
  no output to write to and exits 1 at once, so the script goes into the guest as a file and `cmd` runs it with
  its output sent to another, which comes back.
- **Shutting a game VM down, and knowing why one stopped.** `VmSetup.shutDown()` presses the VM's power
  button (QEMU's `system_powerdown`, VMware's `stop soft`), waits for Windows, and powers it off after three
  minutes. A QEMU VM has a second QMP port (`VmRecord.eventsPort`, given to an older record at its next
  start): `QmpEvents` listens there and says why QEMU ended (a Windows restart, a shutdown, ended from
  outside). `VmAutoStop` keeps a VM's own settings in its folder: shut down when Studio closes, which a
  PowerShell process watching Studio's process does even after a crash, and after some minutes with no VNC
  client (`QmpClient.vncClients()`, QEMU only).

- **Installing a game on an emulator, and making a new instance.** `PlayStoreSearch` finds an app on Google
  Play by name from this computer. `EmulatorInstall` starts the instance if needed, then either opens the app's
  Google Play page there and waits for the install, or installs an `.apk`, `.xapk` or `.apks` file (splits
  and OBB data included, `ApkFile`). `Platforms.newInstances()` lists how each installed product adds an
  instance: the LDPlayer, MEmu and MuMu consoles create one; BlueStacks and GameLoop open their own manager.
  `EmulatorReadiness.bringUp` is the start-and-wait step that installing and app launches now share.

- **Phones found on the network, and QR pairing.** `AdbTools.mdnsServices()` reads what a running adb server
  has heard announced (`host:mdns:services`, over its socket, so it starts nothing), and `unconnected` keeps the
  phones announcing a debugging port that adb isn't connected to. `AdbTools.pairByQr` pairs the phone that
  scans a `QrPairing` code: it waits for the phone to announce the code's pairing port, runs `adb pair`, then
  connects to the port the phone announces next.

- **`WindowsLiveInputTest`: the Windows input and capture paths against a real window.** Opt-in
  (`-Dbotmaker.live=true`, Windows only), since the take-over part moves the real cursor and types. It uses a
  bare Win32 stand-in with a title bar that records what its window procedure receives. It checks every
  button, a drag, the wheel, keys, Alt+Enter and text in the background, and that the cursor never moves there.
  It checks the click through a covering window, the capture's size, and that no title bar or covering window
  ends up in it. It checks the ignored-click warning (once for a window that never repaints, never for one
  that does), WGC on a covered window and across a resize, and take-over clicks, drags, the wheel, relative
  moves, AltGr `@` and a character with no key on the layout. It also lists the installed launchers' games. A
  fullscreen stand-in checks the screen-sized capture and a click through a click-through overlay box, and
  that an overlay excluded from capture (`WDA_EXCLUDEFROMCAPTURE`) stays out of the game's frame.

- **Lutris and the app menu are launch targets.**
  - `lutris:<id>` starts a Lutris game the way its own shortcut does (`lutris lutris:rungameid/<id>`, then the
    Flatpak). `LutrisLibrary` lists the installed games through `lutris -l -o -j`, cached for a minute, and a
    running one is found by the title its `lutris-wrapper` carries.
  - `desktop:<id>` starts a menu entry with `gtk-launch`. `DesktopEntries` reads the XDG `applications/` folders
    the way a menu does. It recognises the shortcuts Steam, Faugus, Lutris, Heroic and Waydroid write for their
    games, so each game is that launcher's target, not a second entry.
- **More game libraries:** `LutrisLibraryScanner`, `DesktopEntryScanner` and, on Windows, `GogLibraryScanner`,
  which reads GOG's registry key and lists each game as an `exe:` target.
- `FaugusEntries` adds a Windows program to Faugus Launcher's `games.json` with Faugus's own default prefix and
  runner, and gives the Flathub command that installs Faugus.
- **Windows: every gesture runs in the background.** Right and middle clicks, the side buttons, moves, drags,
  the wheel and keys are now posted to the game window, the way left clicks already were. The cursor and the
  keyboard stay the user's. Before, all of them moved the real pointer or pressed the real keys. A key carries its
  scan code, and Alt, F10 and Alt-held keys go as `WM_SYSKEY*`. A click on a window reaches it even when it is
  covered.
- **Windows: background clicks that change nothing are reported.** The first three background clicks of a run
  are checked against the window before and after. If none changed it, the run warns once and names "Take over
  the mouse and keyboard" (`IgnoredClickWatch`). `Diag.warn` prints such a line whether debug output is on or off.
- **Windows: Windows.Graphics.Capture, opt-in.** `-Dbotmaker.windows.capture=wgc` reads a window through the
  compositor, which covers a DirectX game and a covered window. It has not run on Windows yet, so it is off by
  default.

### Fixed

- **A new VMware game VM installs Windows unattended.** `VmSetup.install` pressed Space for 45 s to boot the
  Windows disc; on VMware, Setup's first screen shows within that time with Cancel focused, so a later key
  ended Setup and the VM restarted to its Boot Manager, live. Once the disc's prompt has shown, the keys now stop
  when it has been gone for two frames in a row (`VmSetup.PromptKeys`), on QEMU too.
- **A download that takes over 30 s no longer fails.** `Downloads.fetch` set the request's 30 s timeout, and
  the JDK closes the response body when that runs out, even mid-download: Ubuntu's 4 GB disc stopped at 1.8 GB,
  live. That limit now covers only the server's answer; the body then reads for as long as it takes, and fails
  only when no byte arrives for 30 s.
- **An emulator app has its name, not its package.** `AdbDevice.appLabel` reads `<application android:label>` out
  of the installed APK's binary manifest and follows it into `resources.arsc` (default language, then English),
  over the same ranged reads as the icon (`ApkZip`), so "Clash of Clans" instead of `com.supercell.clashofclans`.
  `EmulatorProbe` lists apps with their names, reading each once and remembering it, and `EmulatorProbe.refresh`
  keeps an instance's apps, names and icons in `EmulatorAppCache` (`iconPath` gives the picture as a file).
  A BlueStacks or GameLoop with no engine process running anywhere is stopped, so MuMu, which also answers on
  5555, no longer passes for it.

- **Emulator discovery finds current LDPlayer, MEmu, MuMu, MSI App Player and GameLoop installs.** Each was
  looked for under a registry key its current version no longer writes; a product is now also found by its
  *Apps & features* entry and default folder, and every BlueStacks edition is read. Instances carry the names
  the product's own console shows (`ldconsole list2`, `memuc listvms`, `MuMuManager info`), MuMu's port is the
  one its config forwards, and two products asking for the same port are both listed instead of one hiding the
  other. A GameLoop with no Android engine yet says so. Registry reads no longer spawn `reg.exe`.

- **An emulator is running when its product says so, not when its port answers.** BlueStacks, LDPlayer's
  first instance and GameLoop share `127.0.0.1:5555`, so one running made all of them look running, and a launch
  aimed at a stopped LDPlayer drove BlueStacks. Each instance now carries the `EmulatorState` its console tool
  or engine process reports, and `EmulatorLiveness` combines it with the port: a stopped instance whose port
  answers names who holds it ("port 5555 is in use by BlueStacks: Pie64"), two products both up on one address
  are both refused, and a product up with its port
  closed has its ADB off and says where to turn it on (LDPlayer 14 ships that way). `EmulatorProbe.isRunning`,
  `EmulatorReadiness.isReady` and `EmulatorAppLauncher` use it.

- **Game covers: Steam's are found again, and an Epic game has one.** A newer Steam client keeps each library
  picture one folder down, under a content hash (`librarycache/<appid>/<hash>/library_capsule.jpg`), so
  `SteamLibraryScanner` found no cover for a game it had cached that way; both levels are looked at now, the
  portrait capsule first. Epic keeps no cover on disk, so an Epic game's `artwork()` is its program's own icon,
  read from the program's icon resource at 256 px into the cache's `game-icons/` (Windows only). A game Epic
  launches through its online-services bootstrapper, whose icon is Epic's logo on every game, gets the icon of
  its own program beside it.
- **Windows: an arrow key is an arrow, not number-pad 4.** Windows 11 maps `VK_LEFT` to a bare `0x4B`, with
  no extended prefix. So a background arrow arrived without the extended bit, and a take-over arrow arrived as
  `VK_NUMPAD4`, typing a `4`. Every key with an `E0` scan code is now always sent extended, on both paths:
  arrows, Insert, Delete, Home, End, Page Up/Down, Win, the menu key, and the media keys
  (`WindowMessages.ScanCode.of(vk, vscEx)`).

- **Windows: clicks on a windowed game no longer land a title bar too high.** A window's rect was its outer
  rect, while the capture was its client area. `PrintWindow` also drew the title bar into the client-sized frame.
  The rect is now the client area, `PrintWindow` draws the client area only, and `moveWindow`/`resizeWindow` place
  and size the client area.
- **Windows: scaled screens.** Every coordinate call runs per-monitor DPI aware, and the process asks for
  per-monitor v2 at start-up, so the window rect, the capture and the click agree at 125% and 150%. A screen copy
  is taken in device pixels.
- **Windows: a covered window is never captured as the window on top of it.** A screen copy is taken only when
  the window is on top at its own rect. A black frame is detected on a fixed grid, not 10 random pixels.
- **Windows: take-over input uses `SendInput` with scan codes**, extended keys included, in place of
  `mouse_event`/`keybd_event`. Before, the arrow keys arrived as the numeric keypad's. A character with no key on
  the layout is typed as Unicode, and one behind AltGr (an AZERTY `@`) gets its Ctrl+Alt. Relative motion, for mouselook, is a real relative event.

- **A scaled desktop is read in device pixels.** Under `GDK_SCALE=2` (KDE's 200% on X11), AWT reported a
  1920×1080 screen as 960×540 and Robot grabbed it at that size, while XTEST clicks in 1920×1080, so a match was
  clicked at half its distance from the corner. `ScreenCapture` (`getVirtualScreenBounds`, `monitorBounds`,
  `screens`) and `RobotCapture` now answer in device pixels, through the new `ScreenGeometry`, which multiplies
  each screen's logical rectangle by that screen's own scale. `RobotCapture.capture(robot, rect)` grabs any
  device rectangle at full resolution.
- **The window capture's composite rung works.** It reads a pixmap, whose image Xlib returns with every colour
  mask 0, and decoding masked with 0 gave pure black. So every capture fell through to the rungs that miss covered
  pixels, and inside gamescope the frame was black.
- **Clicks inside gamescope land on the pixel.** The focus-relative warp correction now uses the focused window's
  top-level. Before, it used the input-focus window itself, and AWT keeps focus on a 1×1 child at (-1,-1), so
  every click on such a game landed 1 px right and down.

### Changed

- `launch.LaunchIsolation` and `capture.GamescopeHost` moved to botmaker-session (`session.launch`,
  `session.display`): the isolation policy is the session module's, and nothing here used either.
- Steam's own tools are no longer listed as games: Proton, the Steam Linux Runtimes and the Steamworks
  redistributables (`SteamLibraryScanner.isTool`).

- The pom carries a real version, `-SNAPSHOT` on `main` and the release version on a tag, instead of the
  cosmetic `0.0.0-SNAPSHOT` (umbrella `docs/refactor/43-real-versions.md`).
- Published as `com.github.BotMakerDev:botmaker-shared` (was `com.github.LiQiyeDev`). Tags already built
  under the old groupId still resolve under it.

### Added

- **Click-through windows.** `NativeController.makeInputTransparent(title)` gives a shown window an empty
  input region (X11 Shape extension, libXext), so every click, the user's and the bot's own, reaches the
  window beneath; it answers false where it cannot (Windows, Wayland, no libXext). For an overlay drawn over a
  running bot.
- **Where the bot is in its program.** `TelemetryEvent.Step(activity, action, line)`, tag 8. An older host
  skips the new tag, as it does any tag it does not know.

## [0.1.2] — 2026-10-01

### Added

- **The telemetry channel works both ways.** A bot sends a question (`TelemetryEvent.Ask`, tag 6) with
  `TelemetryClient.ask`, and the host answers it with `TelemetryServer.reply` (`TelemetryEvent.Answer`, tag 7)
  on the same socket. A question still open when the connection drops fails. `TelemetryFrame.ask(frame)`
  reads a question out of a relayed frame. An older host skips the new tags, as it does any tag it does not
  know.

### Changed

- **`Diag.error` prints and traces whatever the debug switch says.** The switch governs debug lines only, so a
  run with debugging off still shows its crashes.
- **A repeated line prints its count once**: `Diag` appends `(×N)` to the console line, so a caller no longer
  writes the count into its text, where the trace showed it a second time.

## [0.1.1] — 2026-09-29

### Added

- **`EmulatorSurface.key(int)` and `text(String)`**, so the remote pilot's keyboard reaches the emulator
  route: `input keyevent` and `input text` over the held ADB connection (the scrcpy surface uses its ADB
  floor for both). Both default to doing nothing, so a test double needs no code.

### Fixed

- **`AdbDevice.text` single-quotes what it types.** The text went into the device's shell bare, with only
  spaces escaped, so `&`, `;`, a quote or `$(…)` broke the command or ran what followed. Non-ASCII and
  control characters, which `input text` cannot type, are dropped.

## [0.1.0] — 2026-09-29

### Added

- **`Diag.Callers`**, the one walk of the stack for "who called us": `first(skip)` returns the first frame the
  caller's own plumbing does not account for, and `method(name)` names a lambda after the method it was
  written in. `Diag` finds a line's writer with it, and the SDK's trace sources and telemetry use it too. A
  line written from a lambda is now attributed to its method (`body`, not `lambda$body$0`) for every caller.
- **`GitHubClient.getOrFail`**: a GET that fails its future with a `GitHubError` on anything but 200. The error
  carries the status, GitHub's own message and `X-RateLimit-Remaining`, and says plainly when the rate limit is
  used up. `get` is unchanged and still answers `null`.
- **Conditional GETs.** `GitHubClient.get` and `getOrFail` remember each 200's `ETag` in memory and send
  `If-None-Match` next time. An unchanged resource comes back as a 304, which does not spend the rate limit,
  and is read as the body it stands for.
- **`GitHubAuth.pollForToken(code, cancelled)`** stops the device-flow poll when asked. Cancelling the future did
  not stop the loop, so a closed sign-in dialog kept polling and could still store a token.
- **Debug lines cross the telemetry wire.** `TelemetryEvent.Log` (frame tag 5) carries a line's level, source,
  text, repeat count, time, desktop rectangle, the class and method that wrote it, and the bot's class and line
  it was written for. An older reader skips the frame and keeps reading.
- **`Diag.Origin(source, className, method)`** and `Diag.log(Origin, …)`/`Diag.error(Origin, …)`: a caller that
  knows where a line was written passes it. Otherwise the writer is the first caller outside `Diag`, looked up
  only while a trace sink is set.
- **Frames can be relayed without being decoded.** `TelemetryFrame.readFrame` reads one whole frame as bytes,
  `decode` reads those bytes back, and `isLog`/`log` pick out a debug line without decoding anything else.
  `TelemetryServer.relaying(token, onFrame, onError)` hands each frame on as bytes, for a host that passes
  frames to plugins without reading them.
- **`Diag.setSink`**: each diagnostic printed while debugging is on also goes to the sink as a `Log`, with its
  source taken from the leading `[Name]`. The printed output is unchanged.
- **`Diag.log(source, message, count, where)` and `Diag.error(source, message[, t])`** print and trace a line
  under a source the caller names. A message's own leading `[Name]` still wins.
- **`-Dbotmaker.debug=true|false`** (`Diag.RUN_PROPERTY`) sets whether diagnostics start on; `Diag.runOverride()`
  reads it.

### Changed

- **`TelemetryFrame`'s javadoc no longer says shared has no Jackson.** It does, for the GitHub client; the
  frames are binary because every published SDK writes them and a host must keep reading them.
- **Desktop capture under Wayland uses grim (Sway, Hyprland) or gnome-screenshot (GNOME) when Spectacle is not
  installed**, instead of falling back to Robot, which returns black or asks the portal on every grab.
  `SpectacleCapture` is replaced by `ToolCapture`, one constant per program.

### Removed

- **`config.ProjectProperties`, `config.ProjectFile` and `config.CaptureSourceKind`.** A bot has no
  `botmaker-project.properties` any more: its tuning is the SDK's `@Managed("settings")` value in its own
  Java, and what it launches on this machine arrives as the `botmaker.launch.target` system property.

## [0.0.28] — 2026-09-27

### Changed

- **uinput presses every key the SDK's `Key` names.** Punctuation, Home/End/Page Up/Page Down/Insert, Caps
  and Num Lock and the numpad were dropped silently under real input on Linux; each now has its evdev code.
  Keypad Enter is `KEY_KPENTER` rather than the main Enter.

### Fixed

- **uinput follows the keyboard layout.** It emitted the US board's positions, so on AZERTY `a` typed `q`
  (and `z`/`w`, `m` and punctuation landed on the wrong keys) while XTest and Windows typed what was asked.
  The virtual device now reads the X keyboard mapping once when it is created and sends each key where the
  layout puts it, falling back to the US position for a key the layout lacks. A layout switched mid-run is not
  followed; as with XTest, only the key is pressed — a character on a shifted level (AZERTY's digits) gets no
  Shift added.

### Added

- **`ColorMatcher.matchMask(image, target, tolerance)`** — the per-pixel ΔE mask `findClusters` labels,
  row-major, so an editor (the SDK's Precision overlay) draws exactly what a search sees rather than a second
  threshold of its own.

- **`ProjectFile.set(resourcesDir, key, value)`** — one key written into
  `botmaker-project.properties`, load-modify-store, `false` rather than a throw when it cannot be written.
  This class was deliberately read-only, deferring every write to the schema ledger that owned the file
  being written beside; that ledger (`Authoring`, `capture.json`) is deleted, so what the rule protected no
  longer exists and the one caller left — the SDK's emulator picker naming the instance it just chose — had
  nowhere to write. A blank or null value removes the key rather than storing an empty one, so *unset* and
  *set to nothing* stay the same state they have always been for every reader here.

### Removed

- **The project-wide capture resolution, both halves of it.** `ProjectProperties.KEY_CAPTURE_WIDTH`,
  `KEY_CAPTURE_HEIGHT` and `defaultResolution()`, `ProjectFile.captureSize`, and `ResolutionScaler`'s
  fallback onto them. **Nothing in any module ever wrote either key**, so every reader took its own default
  on every call and always had: `primaryScale` returned `1.0`, and a background session started at
  `BackgroundLauncher`'s own size. The authoring half of the same fact — `capture.json`'s `reference` — was
  written by nothing either, so both halves went together rather than one of them acquiring a writer to
  justify the other. A template's own `captureWidth`/`captureHeight`, recorded beside the picture by the
  capture that made it, **is** written and is untouched: it is the `authored` argument `OpencvManager`
  already passes, and the only resolution scaling that has ever happened.

No source changes since v0.0.26; re-released for updated upstream pins.

No source changes since v0.0.25; re-released for updated upstream pins.

### Changed

- **Every repository is `BotMakerDev`'s now.** `GitHubConfig`'s gallery, registry, Studio, CLI and issue
  owners name the organization the repositories moved to on 2026-09-18. `STUDIO_REPO` is spelled
  `botmaker-studio`, the repository's real name. The raw index URLs still fall back to the old owner,
  now `PREVIOUS_OWNER`, which is `NEXT_OWNER`'s replacement.

### Added

- **`GitHubConfig.MAINTAINER`**, the maintainer's GitHub login, for the two places that ask "is this the
  maintainer?". They compared a login with the repository owner, and since an owner can now be an
  organization, no login would ever match.

## [0.0.27] — 2026-09-23

### Added

- **`ProjectFile.set(resourcesDir, key, value)`** — one key written into
  `botmaker-project.properties`, load-modify-store, `false` rather than a throw when it cannot be written.
  This class was deliberately read-only, deferring every write to the schema ledger that owned the file
  being written beside; that ledger (`Authoring`, `capture.json`) is deleted, so what the rule protected no
  longer exists and the one caller left — the SDK's emulator picker naming the instance it just chose — had
  nowhere to write. A blank or null value removes the key rather than storing an empty one, so *unset* and
  *set to nothing* stay the same state they have always been for every reader here.

### Removed

- **The project-wide capture resolution, both halves of it.** `ProjectProperties.KEY_CAPTURE_WIDTH`,
  `KEY_CAPTURE_HEIGHT` and `defaultResolution()`, `ProjectFile.captureSize`, and `ResolutionScaler`'s
  fallback onto them. **Nothing in any module ever wrote either key**, so every reader took its own default
  on every call and always had: `primaryScale` returned `1.0`, and a background session started at
  `BackgroundLauncher`'s own size. The authoring half of the same fact — `capture.json`'s `reference` — was
  written by nothing either, so both halves went together rather than one of them acquiring a writer to
  justify the other. A template's own `captureWidth`/`captureHeight`, recorded beside the picture by the
  capture that made it, **is** written and is untouched: it is the `authored` argument `OpencvManager`
  already passes, and the only resolution scaling that has ever happened.

No source changes since v0.0.26; re-released for updated upstream pins.

No source changes since v0.0.25; re-released for updated upstream pins.

### Changed

- **Every repository is `BotMakerDev`'s now.** `GitHubConfig`'s gallery, registry, Studio, CLI and issue
  owners name the organization the repositories moved to on 2026-09-18. `STUDIO_REPO` is spelled
  `botmaker-studio`, the repository's real name. The raw index URLs still fall back to the old owner,
  now `PREVIOUS_OWNER`, which is `NEXT_OWNER`'s replacement.

### Added

- **`GitHubConfig.MAINTAINER`**, the maintainer's GitHub login, for the two places that ask "is this the
  maintainer?". They compared a login with the repository owner, and since an owner can now be an
  organization, no login would ever match.

## [0.0.26] — 2026-09-21

No source changes since v0.0.25; re-released for updated upstream pins.

### Changed

- **Every repository is `BotMakerDev`'s now.** `GitHubConfig`'s gallery, registry, Studio, CLI and issue
  owners name the organization the repositories moved to on 2026-09-18. `STUDIO_REPO` is spelled
  `botmaker-studio`, the repository's real name. The raw index URLs still fall back to the old owner,
  now `PREVIOUS_OWNER`, which is `NEXT_OWNER`'s replacement.

### Added

- **`GitHubConfig.MAINTAINER`**, the maintainer's GitHub login, for the two places that ask "is this the
  maintainer?". They compared a login with the repository owner, and since an owner can now be an
  organization, no login would ever match.

## [0.0.25] — 2026-09-19

### Changed

- **Every repository is `BotMakerDev`'s now.** `GitHubConfig`'s gallery, registry, Studio, CLI and issue
  owners name the organization the repositories moved to on 2026-09-18. `STUDIO_REPO` is spelled
  `botmaker-studio`, the repository's real name. The raw index URLs still fall back to the old owner,
  now `PREVIOUS_OWNER`, which is `NEXT_OWNER`'s replacement.

### Added

- **`GitHubConfig.MAINTAINER`**, the maintainer's GitHub login, for the two places that ask "is this the
  maintainer?". They compared a login with the repository owner, and since an owner can now be an
  organization, no login would ever match.

## [0.0.24] — 2026-09-18

### Changed

- **The gallery and plugin-registry indexes are read from `BotMakerDev` first, then `LiQiyeDev`.**
  `GitHubConfig.catalogRawUrls()`, `indexRawUrls()` and `registryIndexRawUrls()` return both in that order,
  and `GitHubClient.getFirstString` takes the first that answers. This is the first half of moving the
  repositories into the organization; nothing has moved yet, so today the first URL answers 404 and the
  second serves. The single-URL methods are gone.

## [0.0.23] — 2026-09-18

No source changes since v0.0.22; re-released for updated upstream pins.

### Added

- **The gallery's tiered catalog.** `GitHubConfig.CATALOG_PATH` and `catalogRawUrl()` name `catalog.json`,
  which lists every bot with its tier (Vetted or Community). `VETTED_DIR` and `vettedPath(owner, repo)` name
  the maintainer-only records saying which release of a bot is vetted. `indexRawUrl()` is unchanged: that
  file now holds Vetted bots only, for the Studios already installed.

## [0.0.22] — 2026-09-17

### Added

- **The gallery's tiered catalog.** `GitHubConfig.CATALOG_PATH` and `catalogRawUrl()` name `catalog.json`,
  which lists every bot with its tier (Vetted or Community). `VETTED_DIR` and `vettedPath(owner, repo)` name
  the maintainer-only records saying which release of a bot is vetted. `indexRawUrl()` is unchanged: that
  file now holds Vetted bots only, for the Studios already installed.

## [0.0.21] — 2026-09-16

### Added

- **`com.botmaker.shared.github` — the GitHub layer.** `GitHubClient` (async REST over the JDK `HttpClient`),
  `GitHubAuth` (the OAuth device flow, with the token stored `0600` under the cache dir), `GitHubConfig` (the
  gallery / plugin-registry / Studio / CLI repository names and the raw-CDN URLs) and `SemVer`. Moved
  verbatim from `botmaker-studio`, which is no longer the only operator of those repositories — the coming
  `botmaker-dashboard` reads the same registry and the same pull requests, and a device flow with token
  storage is not code that may exist twice.

## [0.0.20] — 2026-09-02

- **Compiled for Java 25 (LTS).** Every consumer — the SDK, session, Studio and any plugin depending on this
  module directly — needs a 25 runtime. Nothing about the native plumbing changed.

## [0.0.19] — 2026-09-02

- **Installed-game discovery moved in from Studio** (`com.botmaker.shared.game`): the Steam, Epic, Heroic and
  Faugus library scanners, `GameLibraries`, `GameLibraryProvider` and `InstalledGame`. Enumerating what is
  installed on the machine is host-platform work, like enumerating windows and emulators, and it had to leave
  Studio because the SDK's game-launch editors need it and a plugin cannot see Studio's classes.
- Adds `jackson-databind` (2.17.0), because the Epic and Faugus launchers keep their catalogues as JSON. The
  SDK and Studio already declared the same version themselves; `botmaker-session` is the one consumer for
  which it is genuinely new.

## [0.0.18] — 2026-08-22

- **OCR stops depending on the host.** The Linux Tesseract natives are bundled instead of borrowed, so a
  machine with no `libtesseract` installed reads text correctly rather than failing at the first OCR call.

## [0.0.17] — 2026-08-19

- Re-tagged so JitPack rebuilt it for its consumers. No source change.

## [0.0.16] — 2026-08-19

- **A phone is an address, not a host and a port**, and a saved phone is a shared thing rather than a Studio
  preference.
- **The fast path**: continuous scrcpy video plus a control socket, and a capture floor that no longer pays
  for an encode and a fork per frame.
- **The managed tools became findable** — BotMaker fetches its own `adb` and `scrcpy-server` and a bot
  self-serves rather than requiring a hand-installed toolchain.
- Waydroid gained a child command so it can run on a private display, and gamescope is never launched unsized
  (so its framebuffer is not scaled).
- Template matching stopped scoring 0.89 on things that are not on screen; the launcher deny-list learned
  Electron and AppImage; the Windows side buttons stopped clicking left; a swipe is a telemetry event.

## [0.0.15] — 2026-08-04

- CI only: one `ci.yml` per repo, compile-only.

## [0.0.14] — 2026-08-04

- **A timed-out spawn kills the whole process tree** rather than leaking the shell's child.

## [0.0.13] — 2026-08-02

- **The bot's runtime tuning became eight project keys**, so it is configuration rather than generated source.
- **No spawn can hang on a full pipe**, and a throwing telemetry listener no longer kills the channel.
- The session stack moved out to `botmaker-session`; a closed session stops existing; a click inside a session
  keeps the pointer on its target; `ColorMatcher` gained a count gate beside the area filter.

## [0.0.12] — 2026-07-19

- **OCR core in shared** (OpenCV + Tess4J), shared by the SDK and Studio.
- **Emulator discovery** across platforms — Android emulator, MEmu, MuMu — plus `EmulatorLauncher` and the
  dadb transport.

## [0.0.11] — 2026-07-14

- Studio overlays are promoted above fullscreen windows on X11, and remapped so the window manager re-reads
  `_NET_WM_WINDOW_TYPE`.

## Earlier

v0.0.10 and below predate this file. `ROADMAP.md` has the dated log.
