# Android emulator (`com.botmaker.shared.emulator`)

**Six classes arrived here from Studio on 2026-08-30** and they are the editor-time half of this capability:
`EmulatorProbe` (liveness, `screencap`, installed apps), `EmulatorAppCache` (what was last seen on an
instance, on disk), `EmulatorInstanceScanner` (discovery across platforms), and the three capture surfaces
`EmulatorSurface`/`AdbEmulatorSurface`/`ScrcpyEmulatorSurface`. Their only dependency outside shared was a
cache directory, which came with them as `config/CacheDirs` — Studio's `BotMakerDirs` now delegates to it, so
there is still exactly one cache root and not two.

They moved because the Remote Pilot is becoming a plugin's feature and a plugin may not name a Studio type.
The rule that put them here rather than in the SDK is this module's own: **a capability the host and every
plugin it loads may consume**. A plugin wanting to screen-grab an emulator now can, and gets the same probe
Studio's own picker uses rather than a second one that drifts.

The rest of the package is the discovery + ADB transport, hosted in shared so **both** consumers reach it: the SDK's
`internal.emulator.Emulator` wraps it as a `CaptureSource` at runtime (a bot writes `CaptureSource.emulator(name)`), and a Studio capture picker can screen-grab an
emulator at edit time. `AdbDevice` is one dadb connection (`dev.mobile:dadb` — pure-JVM ADB, no `adb.exe`; `screencap()` plus
`tap`/`swipe`/`key`/`text`/`startApp`/`shell`). Capture has **two** paths and picks between them by
`AdbEndpoint.local()`: raw `exec:screencap` (no device-side encode, decoded by `RawFramebuffer`) on loopback,
`exec:screencap -p` everywhere else — raw skips the PNG encode but moves ~10 MB, which is a win on loopback
and a loss over a cable or a radio. Both are lossless, so it is a latency choice only. `shell()` runs through
one `sh` held open across calls (`AdbShellSession`, marker-framed) rather than forking one per command. Note the
Kotlin package is `dadb.*`, not the `dev.mobile` groupId, and dadb self-manages the RSA key (`~/.android/adbkey`).
Discovery (`Platforms.discoverAll()`) reads each product's local config/registry → `EmulatorInstance`s (name +
ADB port). A product's folder comes from `InstallLocator`: its own registry key, then its *Apps & features*
uninstall entry (current LDPlayer, MEmu and MuMu write no other key), then its default folder; registry reads go
through JNA, not `reg.exe`. `BlueStacksPlatform` reads every `HKLM\SOFTWARE\BlueStacks_*` edition's
`bluestacks.conf`, `LdPlayerPlatform` every version's `leidian<i>.config` (port 5555+2·i), `MemuPlatform` the
VirtualBox `.memu` NAT forwarding rule (host port of guest 5555) and `MuMuPlatform` `vms\MuMuPlayer*-<v>-<i>`
(the port `configs\vm_config.json` forwards, else 16384+32·i). Names come from each product's console
(`ldconsole list2`, `memuc listvms`, `MuMuManager info -v all`) when it answers, and from its last answer
(`UserDirs.cache()/emulator-names`) when it doesn't, so a saved name doesn't flip with a slow tool. GameLoop
was dropped on 2026-11-12 (elevated, one instance, no settings to write); an old `gameloop` id reads as `UNKNOWN`.
Several products ask for 5555; `Platforms.dedupe` keeps them all and only drops a phone a product already reported.
So the port can't say whether an instance is up: each one carries the `EmulatorState` its product reported in the
same console call that named it (LDPlayer's `list2` Android flag, `memuc listvms`, MuMu's `is_android_started`),
or that its engine process gives (`STARTING` — the process, not Android — for a BlueStacks edition with one
instance; `STOPPED` when no process by the engine's name runs anywhere, since MuMu also answers on
5555; `UNKNOWN` when one runs under another path), else `UNKNOWN`.
`EmulatorLiveness.check` puts that beside a port probe, over a discovery at most 2 s old (`Platforms.recent`;
`EmulatorLiveness.running`, which bots and launches poll, skips the discovery for a closed port and accepts one
10 s old): a stopped instance whose port answers names who holds it ("port 5555 is in use by BlueStacks: Pie64"),
two products both up on one address are both refused, and a product that says Android is up while its port is
closed has its ADB off (`PlatformId.adbSetting` says where; LDPlayer 14 ships that way). `EmulatorProbe.isRunning`, `EmulatorReadiness.isReady` and the launcher all go
through it, so nothing drives the emulator that happens to hold another's port.
`AvdPlatform` (2026-10-31) lists Android Studio's virtual devices on every OS. The SDK is `AndroidSdk.home()`:
`ANDROID_HOME`, else `ANDROID_SDK_ROOT`, else Android Studio's folder for the OS (adb's lookup uses it too). Each AVD
is one `*.ini` in `AndroidSdk.avdHome()`, named by its id and reached at the adb server's `emulator-<port>`.
- A running AVD's port comes from its emulator process's `-avd X -port P`, else from the AVD name its serial reports
  (`ro.boot.qemu.avd_name`, read once per serial).
- A stopped AVD is planned on the lowest free even port from 5554, and its start command passes that port, so its
  identity is the same before and after it starts.
- `dedupe` compares a product's address as the adbd it reaches, so the server's generic row of a running AVD drops.
Beyond discovery, each
`EmulatorInstance` also carries the host `launchCommand`/`stopCommand` its platform resolved (LDPlayer
`ldconsole`, MuMu `MuMuManager`, MEmu `memuc`, BlueStacks `HD-Player --instance`), which
`EmulatorLauncher` spawns to start/stop an instance the ADB transport can't reach until it's up. `AdbDevice`
also does app queries (`installedApps`/`isInstalled`/`currentApp`), and reads an app's icon and name out of its
installed APK without pulling it (`ApkZip` reads the ZIP backwards in a few `dd` ranges; `ApkIcon` takes the
largest `ic_launcher` raster, `ApkLabel` follows `<application android:label>` in the binary manifest into
`resources.arsc`, default language first). `EmulatorProbe.refresh` keeps an instance's apps, names and icons in
`EmulatorAppCache`, which is what the SDK's game dialog lists per instance, running or not. Windows-first, best-effort, never throws.
A game on no instance yet is found and installed from here too. `PlayStoreSearch` reads Google Play's public
search page on the host (no emulator, account or key; a pasted Play address or a package is taken as is), keyed on
the `details?id=` links rather than the page's generated class names. `EmulatorInstall.fromStore` brings the
instance up (`EmulatorReadiness.bringUp`, the start-and-wait the launcher uses too), opens `market://details` in
the instance's Google Play and polls `pm list packages` until the user has pressed Install there;
`fromFile` sends an `.apk`, or an `.xapk`/`.apks`'s splits (`install-multiple`) and `Android/obb` data, which
`ApkFile` unpacks and names out of the APKs' own manifests (`ApkLabel.manifestPackage`). Given a signer (the
SHA-256 of the certificate the bot's map was made on, 2026-12-11), `fromFile` refuses an APK whose verified signer
(`ApkSigner`, through Google's apksig: every scheme must verify and name one key or the keys it was rotated from)
is neither that key nor rotated from it, and any APK whose native
code (`ApkFile.abis`, its `lib/<abi>/` folders) the device's `ro.product.cpu.abilist` does not list. An installed
game's signer (`ApkSigner.installed`) is verified at the device's own API level, as its Android did at install; a copy
that does not verify there is `Installed.unverified()`, which a pinned run treats as another key. Google Play's newest
`versionCode` is kept an hour per package and processors (`PlayDownload.newestVersionKept`, `PlayVersions`), what a run
asks before it starts; `AndroidInstall.updateUnattended` updates from the library or Play's files only, never the Play
app or a store page, which would wait on the user. `AdbDevice.playServicesNeeded` reads the Google Play services
version an installed app was built against (its manifest's `com.google.android.gms.version`, literal or through
`resources.arsc`, `ApkLabel.metaData`), which a run compares with the device's `PLAY_SERVICES` version; `logOf` is
what the app's own process logged, for an app that does not declare it. Both read the instance's
apps again afterwards, so the game's card has its name and icon. `EmulatorPlatform.newInstance` says how a product
adds an instance (`NewInstance`): `ldconsole add`, `memuc create 96`, `MuMuManager create -n 1`, or the product's
own manager for BlueStacks (`HD-MultiInstanceManager`). A create counts as done when
discovery finds one more instance, since `ldconsole add` exits 1 after creating one.
`emulator.manage.InstanceManager` builds on it (2026-11-12): from the same console it creates, clones, renames and
deletes instances and gives one new device IDs (`InstanceConsole`, each argument read from the console's help on this
PC: `ldconsole add/copy/rename/remove/modify … auto`, `MuMuManager create/clone/rename/delete/simulation`, `memuc
create/clone/rename/remove/randomize`), and opens BlueStacks' manager otherwise. Each operation finds its instance
again by address and judges the console by what discovery lists after it. A clone gets new IDs and ADB on while
stopped, then a first start held from every bot (`HeldInstances`: `EmulatorLauncher.launch` and
`EmulatorReadiness.bringUp` refuse it to other threads), the Google accounts it copied removed, its configuration
applied, and is stopped again.
`emulator.google` signs an instance in to Google and out again by driving Android's own screens over ADB
(2026-11-12): `InstanceSignIn` opens `ADD_ACCOUNT_SETTINGS` for `com.google` and loops read, classify (`SignInScreen`,
by Google's page ids `identifierId`, `passwordNext`, `signinconsentNext` first, words second, since the WebView's ids
reach the uiautomator dump), act; `InstanceSignOut` goes through `SYNC_SETTINGS` (`SignOutScreen`). Both judge the end
by `dumpsys account` (`AccountDevice.accounts`), never by a screen. What only the user may answer (a 2-step check, a
captcha, a screen it doesn't know) goes to `Operation.Context.needsYou`, and the loop waits up to 15 minutes for the
screen to move. A password is typed once: a password screen still there after its Next is a wrong password, in any
language. `Passwords` holds one batch's passwords, asked through the caller's `Prompt` and cleared on close.
`InstanceChanges` runs, per instance, the accounts and games of a `ConfigDiff` that `Apply` (settings only) doesn't:
removals, sign-ins, then `AndroidInstall` for each missing game. Only the sign-in screens up to the email are captured
(MuMu, Android 15); the later ones and Settings' account page are built in tests from Google's ids and AOSP's
layouts, as no instance here holds an account.
A phone on Wi-Fi is found through the adb server's mDNS list (`AdbTools.mdnsServices`, `host:mdns:services` over
the server socket; never a reason to start a server). Android 11+ announces `_adb-tls-pairing._tcp` while its
pairing screen is open and `_adb-tls-connect._tcp` while Wireless debugging is on; a connected phone's serial is
its address or `<instance>._adb-tls-connect._tcp`, which is how `unconnected` tells the two apart. QR pairing
(`pairByQr`) shows `WIFI:T:ADB;S:<name>;P:<password>;;`; the phone announces its pairing port under `<name>`,
and `adb pair` takes the password as the code.
**The screen's accessibility tree** (`emulator.tree`, 2026-10-31) is what an app's inputs are found by, beside
pictures. `TreeReaders.open` gives one reader per device: `U2Reader` pushes the bundled `u2.jar` (openatx, MIT,
pinned by sha256) and BotMaker's own `tree-stdio.jar` (`src/android`, rebuilt by `src/android/build.sh`), each only
when the device's copy differs, and runs `TreeStdio` with `app_process` over an `exec:` stream. **No port is
opened:** u2's own server listens on every interface with no password, so anything that reaches it (the Wi-Fi, an
app on the device, a web page reaching an emulator's address) could tap, type and read the screen. `TreeStdio`
builds u2's tree reader instead and answers on the stream's stdin and stdout: a line asks, a length-prefixed
gzipped frame answers (75 KB of XML is 4 KB). Closing the stream ends the process, so nothing outlives the reader,
even a BotMaker that died. One failed read restarts it once; after that, or when it never starts,
`DumpReader` (`uiautomator dump`, 2 s, waits for idle) answers. A tree is never written anywhere: it holds what the
screen shows. `UiTree.app(focusedPackage)` drops systemui's and the keyboard's windows.
dadb pulls kotlin-stdlib, which now rides into every consumer (Studio included) — the accepted cost of
shipping no adb binary.

## Addresses: one per instance, and who answers (2026-11-14)

Spec `2026-11-14-end-to-end-instances-design.md` § Addresses.

- **An instance's address is its own.** `ConfigField.ADB_PORT` (`adb.port`) is an instance setting, never an
  emulator's and never copied (`EmulatorConfig.copyable`). Apply writes it into `bluestacks.conf`
  (`bst.instance.<name>.adb_port`), then starts, reads and stops the instance on the new port; an undo goes back.
  LDPlayer, MEmu and MuMu number their own ports and refuse it. `PortPlan` picks free ports for BlueStacks or MSI
  instances that share one (from 5565, two apart, keeping LDPlayer's `5555 + 2 × index` free); nothing calls it yet.
- **Who answers.** Each instance gets an ID file the first time BotMaker sees it, `/data/local/tmp/botmaker/instance`
  (a random ID, its product and its name, never a device ID); the ID this PC expects comes from the `InstanceIds` the
  SDK registers (`HostIds`, an `instance.id` row in `Instances.java`). `AdbDevice.connect(EmulatorInstance)` checks
  the device by `EmulatorIdentity`: a matching file passes with nothing more read; otherwise the product is told by
  its own packages (`EmulatorOwnApps`), then the file. Another instance is refused in words naming both. Apply, the
  sign-in, the account chooser, the launch, a bot's emulator and the core's `device` tool all connect this way.
- **A clash is shown.** `EmulatorLiveness.check` reads the address's ID file (kept 3 s). A file naming another
  instance makes this one *port clash* when its product says it is up, else stopped, with words naming who answers.
  A file holding this instance's ID under an older name is a rename, not a clash. *Mark as itself* gives a running
  clone that still carries its source's file an ID of its own.

## Making instances, the light profile and the memory budget (2026-11-15)

Spec § Making instances, § The light profile, § The RAM budget.

- **Make.** `InstanceManager.Console.make(name, upTo, Prepare, …)` creates a fresh instance and readies it for one
  account: new device IDs, ADB on, the light profile written while it is stopped (`Prepare.light`, through `Apply`,
  logged for Undo), a first start held from bots that writes its ID file (`ManageHost.mark`), then a stop.
  `missingNames` names what a product lacks up to a count (`LDPlayer-1`). The SDK's *Make two of each* runs it for
  every emulator the window shows; BlueStacks and MSI open their own manager. `newDeviceIds` refuses an instance
  BotMaker last saw holding a Google account.
- **The light profile** (`LightProfile`): 2048 MB, 2 cores and 30 fps, keeping the screen, written with each
  product's own fields only. No memory trim is written: no product documents a key for one.
- **The memory budget** (host's `MemoryBudget`, 2026-11-17, the user's calls: "it can run well despite hitting 100%
  memory", and the budget is not the emulators' but whatever this PC starts): a starter asks by a `Need` (who, what
  it commits, what it uses once up) and holds that room until it is up. Only what the OS can still commit, the page
  file included, less a reserve of a tenth of the PC's memory (1 to 2 GB) and less what is already starting, holds a
  start back: a VM that cannot commit its memory fails to start. Short free physical memory is a step ("… the PC may
  page and slow down."), not a wait. An instance is the first starter (`InstanceMemory`): it commits all its configured
  memory plus 0.5 GB (`takes`) and uses about half of it plus 0.5 GB (`uses`). The live `ApplyHost.start` waits
  there, saying "Waiting for memory to start X: …" through its `Operation.Context`; Cancel ends the wait, and an
  instance bigger than the PC allows is refused at once. `SdkPools`' offer counts by the same budget. Game VMs and
  private displays join when they need it.

## Pacing Google sign-ins (2026-11-15)

Spec § Lowering Google's risk score. Different accounts still share this PC's address, so the pace is the PC's, not
the account's.

- **`SignInPace`**: one Google sign-in from this PC at a time, the next a random 5 to 10 minutes after the last one
  ended, at most 8 in 24 hours. The count and the next start are kept in
  `UserDirs.config()/google-sign-in-pace.properties`, so a restart resets neither; `capped()` says when a day at its
  cap can go again. Instances still start and ready in parallel: only the sign-in itself waits its turn.
- **`SignInReady`**, before an instance's sign-ins: its model, Android ID and Google services ID kept as salted hashes
  only, one changed since its last sign-in refusing (`forget` and `renamed` carry it through a delete, make, clone or
  rename); Play services present; its clock set by the network and within 2 minutes of this PC's; its time zone this
  PC's and its region this PC's country, in English; then Android settled (`sys.boot_completed`, Play services
  running by `pidof`, `/proc/stat` below 25 % busy and no core at 60 % for 20 s), waited for at most 5 minutes, which goes on, said;
  an Android answering none of the three is not waited for.
- **`InstanceChanges`** readies each instance, waits each sign-in's turn, and starts no instance for sign-ins when the
  day is at its cap. Play services and the Play Store are not updated first: Play has no account to update them with
  until one is signed in.
- **The second step** of an account that follows `Verification.AUTHENTICATOR` is typed from the key `AuthenticatorKeys`
  holds in the OS credential store (`Totp`, RFC 6238), never shown, logged or exported; any other account's code is
  asked of the user.
- **Live check**: the SDK's `EndToEndLiveTest` (only with `BOTMAKER_LIVE_GOOGLE` set) makes two instances of each
  emulator shown, signs each into one account through this path, and checks each instance holds its account and only
  it.
