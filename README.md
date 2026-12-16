<p align="center">
  <img src="assets/branding/logo.svg" alt="AndroKern logo: a green hexagon outline with an amber core" width="128" height="128">
</p>

<h1 align="center">AndroKern</h1>

<p align="center">
  <strong>Debian 13 on Android, with a terminal first and a GPU-accelerated Linux desktop when you want it.</strong><br>
  One app. No root. Your files stay on the device.
</p>

<p align="center">
  <a href="https://github.com/PrayasJ/AndroKern/releases/latest"><img src="https://img.shields.io/github/v/release/PrayasJ/AndroKern?label=release&color=3DDC97" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/PrayasJ/AndroKern?color=FFB454" alt="License: GPL-3.0-or-later"></a>
  <img src="https://img.shields.io/badge/Android-13%2B-3DDC97?logo=android&logoColor=white" alt="Android 13 or newer">
  <img src="https://img.shields.io/badge/ABI-arm64-FFB454" alt="arm64">
  <img src="https://img.shields.io/badge/Debian-13%20trixie-A81D33?logo=debian&logoColor=white" alt="Debian 13 trixie">
  <img src="https://img.shields.io/badge/desktop-XFCE%20%2B%20Wayland-151A21" alt="XFCE desktop on Wayland">
</p>

<p align="center">
  <img src="docs/screenshots/home-tablet.png" alt="AndroKern Home on a tablet: Debian 13 ready, terminal and desktop cards" width="860">
</p>

<p align="center">
  <a href="#install">Install</a> ·
  <a href="#screenshots">Screenshots</a> ·
  <a href="#features">Features</a> ·
  <a href="#how-it-works">How it works</a> ·
  <a href="#requirements">Requirements</a> ·
  <a href="#known-limits">Known limits</a>
</p>

> **Status: v0.1.2, current public release.** The terminal, installer, backups, updater and GPU desktop work and were tested on a Snapdragon 8s Gen 3 tablet. v0.1.2 adds Look Studio, so the desktop can be restyled option by option. The desktop is still early and has been used on a few devices. Look Studio has host tests and has not yet been applied on a device. See [Status](#status) and [Known limits](#known-limits).

## 📷 Screenshots

App screens below are the real Compose interface, captured from the debug screen gallery. Desktop look images are real XFCE renders of the shipped looks.

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/screenshots/setup-welcome.png" alt="Welcome step: notifications, battery and storage"><br>
      <sub><b>Setup.</b> Welcome, account, then a resumable Debian install.</sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/screenshots/setup-account.png" alt="Create your account: username, password, zsh or bash"><br>
      <sub><b>Account.</b> Linux user, password for sudo, zsh or bash.</sub>
    </td>
  </tr>
  <tr>
    <td align="center">
      <img src="docs/screenshots/setup-install.png" alt="Installing Debian with stages, time left and a live log"><br>
      <sub><b>Install.</b> Checksum-verified download, live log, resume if you leave.</sub>
    </td>
    <td align="center">
      <img src="docs/screenshots/home-phone.png" alt="Home on a phone with terminal and desktop cards"><br>
      <sub><b>Home on a phone.</b> Terminal, desktop, apps, and a health pill.</sub>
    </td>
  </tr>
  <tr>
    <td align="center">
      <img src="docs/screenshots/setup-desktop.png" alt="Optional desktop setup with browser and editor choice"><br>
      <sub><b>Desktop add-on.</b> XFCE, Xwayland, audio, and your choice of apps.</sub>
    </td>
    <td align="center">
      <img src="docs/screenshots/sessions.png" alt="Sessions list with several running zsh tabs"><br>
      <sub><b>Sessions.</b> Several terminals, each still running in the background.</sub>
    </td>
  </tr>
  <tr>
    <td align="center">
      <img src="docs/screenshots/look-studio.png" alt="Look Studio: pick a look, appearance and accent colour"><br>
      <sub><b>Look Studio.</b> Mix the look and preview it on the real desktop.</sub>
    </td>
    <td align="center">
      <img src="docs/screenshots/look-studio-panel.png" alt="Look Studio panel layouts: bottom bar, dock, taskbar, GNOME top"><br>
      <sub><b>Panel layouts.</b> Bottom bar, dock, centred taskbar, GNOME-style top bar.</sub>
    </td>
  </tr>
  <tr>
    <td align="center">
      <img src="docs/screenshots/settings-appearance.png" alt="Settings Appearance with Dark, Light, Follow system, and Look Studio"><br>
      <sub><b>Settings.</b> App theme, desktop look, updates, doctor, about.</sub>
    </td>
    <td align="center">
      <img src="docs/screenshots/settings-doctor.png" alt="Doctor page with passed checks for layout, proot, Debian, disk, compositor and Vulkan"><br>
      <sub><b>Doctor.</b> Layout, proot, Debian, disk, compositor and GPU checks.</sub>
    </td>
  </tr>
</table>

### Desktop looks

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/screenshots/desktop-light.png" alt="AndroKern light desktop with Thunar and a terminal"><br>
      <sub><b>AndroKern Light.</b> Default palette, light windows.</sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/screenshots/desktop-dark.png" alt="AndroKern dark desktop with Thunar and a terminal"><br>
      <sub><b>AndroKern Dark.</b> Default palette, dark windows.</sub>
    </td>
  </tr>
  <tr>
    <td align="center">
      <img src="docs/screenshots/desktop-dock.png" alt="Dock look with a top bar and a launcher dock"><br>
      <sub><b>Dock.</b> Top bar and a launcher dock.</sub>
    </td>
    <td align="center">
      <img src="docs/screenshots/desktop-mocha.png" alt="Catppuccin Mocha desktop look"><br>
      <sub><b>Catppuccin Mocha.</b> One of the downloadable theme packs.</sub>
    </td>
  </tr>
</table>

## 📦 What AndroKern is

AndroKern is one Android app that installs **Debian 13 (arm64)** into its own private storage with **proot**. It needs no root, no second terminal app, and no Linux chroot image that you manage yourself.

You get two products in the same install:

1. **A Linux terminal** with tabs, a hardware keyboard, and a foreground service so shells keep running when you leave the app.
2. **An optional XFCE desktop**, drawn by AndroKern's own Rust Wayland compositor. On Qualcomm Adreno GPUs the desktop can use Mesa Turnip for Vulkan and Zink for OpenGL. Without that package, the desktop falls back to software rendering.

The design goal is a Linux machine that lives on a phone or tablet: install once, keep your home folder through app updates, and open either a shell or a full desktop from the same Home screen.

## ✨ Features

### 🛠️ Setup and first run

- Welcome step for notifications, battery, and free space, so long installs can finish.
- Account form: username, password used for `sudo` (never saved or logged), and a shell choice. The account can use `sudo`, and the base install includes `ssh`.
- **zsh** is the default, with Oh My Zsh, plugins, autosuggestions and the Powerlevel10k theme. **bash** is the plain Debian default.
- Resumable, checksum-verified downloads. Leaving the app pauses the install; opening it again continues from the last finished stage.
- Clear failure screens for no space, no network, a cancelled install, safe mode, and data from a newer app version.
- After zsh is ready, a one-time offer types `p10k configure` into the terminal so the Powerlevel10k wizard can run. You can still run `p10k configure` later.
- The base system is about 300 to 450 MB. The terminal is usable as soon as setup finishes; the desktop is a later, optional step.

### ⌨️ Terminal

- Tabs, a new-session button, and a Sessions page that lists every running shell.
- Extra-keys row for Esc, Tab, Ctrl, Alt, arrows, Home, End, Page Up and Page Down, with sticky modifiers.
- Hardware keyboard support, including keys sent over adb.
- A foreground service keeps sessions alive while tabs are open.
- Terminal output stays on the device. There is no remote shell service and no account.

### 🖥️ Desktop

The desktop is an add-on. Home offers it after Debian is installed, and Settings can add or repair it later.

- **XFCE** with a panel, file manager, terminal, and the usual desktop session.
- **Xwayland**, so X11 apps run beside Wayland apps.
- Sound, shared folders, and opening links in the Android browser.
- A thin handle on the right edge opens the desktop menu: keyboard, back to Home, stop the desktop, and gesture help.
- Window title bars sized for touch. Maximized windows stop above the dock so the panel stays reachable.
- Rounded display corners are padded so controls stay inside the usable screen.

Two compositor modes:

| Mode | When to use it | What you get |
|---|---|---|
| **Inner window manager** (default) | Everyday use on a phone or tablet | Our compositor manages windows itself: touch-friendly title bars, snapping, resizing, a clipboard bridge in both directions, and a faster path at high scales. |
| **Nested labwc** (opt-in) | If you want the labwc session | The compositor hosts labwc. Put the word `nested` in `files/androkern-wm` in the app's private storage (`adb shell run-as dev.androkern`). Delete the file to return to the default. |

### 🌐 Apps: browser and editor

When you set up the desktop, and later from the Desktop card, you choose:

| Kind | Choices |
|---|---|
| Web browser | none, Firefox ESR, Google Chrome, or both |
| Code editor | none, Visual Studio Code, Zed, or Cursor |

Firefox comes from Debian and is tuned for touch and proot. Chrome, VS Code and Cursor come from the vendors' signed arm64 apt repositories; the signing keys ship in the app. Zed comes from its checksum-pinned release tarball and needs Vulkan.

Removing an app leaves profiles, settings and projects in your home folder. Approximate extra sizes: Firefox about 250 MB, Chrome about 450 MB, VS Code about 700 MB, Zed about 300 MB, Cursor about 700 MB.

### 🎨 Look Studio

After the desktop is installed, Settings and a one-time offer after desktop setup open **Look Studio**. You mix the desktop per area and see the change on the real session:

| Area | What you choose |
|---|---|
| Appearance | Dark, light, or follow the phone; accent colour from a palette or a custom hex |
| Widgets | AndroKern generated theme, Adwaita, Orchis, Arc, Greybird, Breeze, Nordic, Nord, Catppuccin, Dracula, Gruvbox, high contrast |
| Icons and cursor | Adwaita and other catalog sets, plus cursor size |
| Fonts | UI font and code font, with sizes |
| Panel | Bottom bar, top bar and dock, centred taskbar, GNOME top bar, classic top panel, minimal bar, tablet XL |
| Window title bars | AndroKern, Windows-like, Mac-like, GNOME, Material, flat, classic, tablet XL, high contrast |
| Wallpaper and terminal | Generated wallpapers and terminal colour schemes, each with a light or dark variant where it applies |

Everything except the AndroKern default is downloaded only when you pick it. The size is shown first. Download leftovers are removed after apply. Options you only tried are removed on **Done** unless you keep them. **Skip** leaves today's desktop unchanged. An existing desktop is not restyled until you finish or skip Look Studio.

The desktop add-on (v14) includes the Look Studio guest script and the packages it needs: theme compiler, settings tools, default fonts, and the whisker menu. The desktop alone is about 650 MB.

### 🎮 GPU acceleration

Mesa **Turnip** (Vulkan) and **Zink** (OpenGL) ship as a separate download of about 9 MB. The app installs and checks the package. The desktop then uses the GPU on supported Adreno devices. If the package is missing or the GPU path cannot start, the desktop uses software rendering.

The GPU path is aimed at Qualcomm Adreno. Other GPUs still get a desktop through software rendering.

### 👆 Touch and input

| Gesture | Desktop action |
|---|---|
| Tap | Click |
| Long press | Right click |
| Long press, then drag | Drag |
| Two fingers | Scroll and pinch |
| Two-finger tap | Middle click |
| Stylus barrel button | Right click |

Palm touches are ignored. Buttons are released if a lift is missed. A mouse does not draw a second cursor. Swipe typing and suggestion commits reach the desktop.

### 🔒 Safety, backups and updates

AndroKern treats your files as the part that must survive app updates.

| Layer | Role |
|---|---|
| `runtime/<version>/` | App runtime, swapped by an atomic `current` link |
| `rootfs/` | Debian system |
| `home/` | Your files, stored outside the root filesystem |
| `state/` | Versioned app state, with migrations |

- **Doctor** checks layout, proot, Debian, free space, the compositor and Vulkan.
- **Safe mode** after repeated bad starts, so a broken update does not loop forever.
- **Backup and restore** of `home/` to a file you choose, with a SHA-256 you can verify. Restore keeps the previous files.
- **Updates** from GitHub releases (Settings, Updates). The app checks the APK checksum and that the APK is signed with the same key as the installed app. Certificate SHA-256: `6F:22:E1:EC:3A:74:29:F9:95:C0:25:3F:0B:94:8D:80:DC:7B:E2:4D:0E:33:FA:DA:00:65:B6:86:CD:85:B1:D7`.
- **Move to another device** can send or receive a setup over the local network. That path needs a second device to be fully exercised.
- Debug builds use a different key from release builds. A release APK cannot update a debug install in place.

### 🕵️ Privacy

- No account, no analytics, no telemetry.
- Data stays in app-private storage unless you export a backup or share a folder yourself.
- Network use is downloads you start (Debian, packages, GPU package, Look Studio options) and the update check.

## 📥 Install

1. Download `androkern-X.Y.Z.apk` from the [latest release](https://github.com/PrayasJ/AndroKern/releases/latest). The matching `.sha256` file is next to it.
2. Allow your browser or file manager to install unknown apps, then open the APK.
3. Open AndroKern, complete Welcome, choose a username, password and shell, and tap **Install Debian 13**.
4. Optional: on Home, set up the desktop (about 650 MB, plus the browser and editor you pick), then GPU acceleration (about 9 MB). After that, Look Studio can restyle the desktop.

Later versions update from inside the app. Keep a backup of `home/` somewhere safe: uninstalling the app, or clearing its data, deletes the Debian install and your files.

## 📋 Requirements

| Item | Need |
|---|---|
| Android | 13 or newer (`minSdk` 33) |
| CPU | arm64 |
| Storage | A few GB free. Debian needs hundreds of MB; the desktop and each extra app add more. |
| GPU path | Qualcomm Adreno for Turnip + Zink. Other GPUs use software rendering. |
| Network | Needed for the first Debian install, add-on packages, Look Studio downloads, GPU package, and update checks. |

## ⚙️ How it works

```
Android app (Kotlin)  ──  setup UI, sessions, services, IME bridge
        │
        ├─ proot (shipped as lib*.so) ── Debian arm64 rootfs ── XFCE, apps (Wayland / Xwayland)
        │                                      │ Turnip (Vulkan, KGSL) + Zink (OpenGL)
        │                                      ▼
        └─ Rust compositor (Smithay 0.7, cdylib) ◄─ Wayland socket ── wl_shm frames (CPU copy)
                 │
                 ▼
           EGL / GLES on the app's Surface (renders on change, idle when nothing moves)
```

- **proot** runs Debian as the app user. There is no `chroot` and no kernel module.
- The **Rust compositor** is a Smithay 0.7 library inside the app. Guest frames are copied to the app surface. The compositor draws when something changes and stays idle otherwise.
- **Catalog files** describe distros, shells, add-ons, optional apps, Look Studio options, and the Mesa component, so package lists stay data rather than hard-coded UI.
- Two build flavors share the same application id `dev.androkern`: `github` has the in-app updater; `fdroid` has no updater and no install permission.

## 📊 Status

The project follows a phased plan ([`PLAN.md`](PLAN.md)). Spikes, foundations, installer and terminal, the compositor and GPU desktop, audio, clipboard, files, Firefox, safety, the updater and migration are built. Remaining work is mostly polish and testing, listed in [`docs/HANDOFF.md`](docs/HANDOFF.md).

Measurements from the Phase 0 spikes (Snapdragon 8s Gen 3 tablet, Adreno 735, Android 16):

| Spike | Result |
|---|---|
| Debian arm64 under proot from app storage, no root | Works, including `apt` over the network |
| Vulkan 1.4 and OpenGL 4.6 / GLES 3.2 in the guest (Turnip + Zink) | Works |
| Smithay 0.7 compositor in an Android app rendering guest Wayland clients | Works |
| Frame path (CPU copy), full-screen 2880×1840 | 60 FPS at 60 Hz, about 100 FPS at 120 Hz with touch active |
| proot overhead | None for compute; 13x to 22x slower on syscall-heavy file work |

Desktop performance (nested compositor): window drag at about 112 FPS with 8 to 14 ms frames, no frames rendered while idle, and Turnip with Zink uses about half the CPU of software rendering at the same frame rate. Details: [`docs/PHASE3-PROGRESS.md`](docs/PHASE3-PROGRESS.md).

## ⚠️ Known limits

- Desktop touch and the soft keyboard are still being polished. v0.1.1 fixed adb keys waiting for a first tap, palm touches, stuck buttons, swipe typing, and a second mouse cursor; those paths still need more real-device use.
- Rounded display corners are handled by an inset, which has been checked on one tablet only.
- Android may kill background processes. In-app handling of the phantom-process limit is designed and not shipped yet.
- Device-to-device migration exists and needs a second device to be tested. Rate limiting and low-storage handling are tested on the host.
- Browser and editor installs, the redesigned screens, and the logo loaders still need a full device pass. See the checklists in `docs/`.
- Look Studio has host tests. Applying a look on the real desktop under our compositor has not been tried on a device yet.
- Testing so far is one tablet and one phone. A Snapdragon 8 Elite phone is planned.

## 📚 Documents

| File | Contents |
|---|---|
| [`PLAN.md`](PLAN.md) | Phases 0 to 8 with tasks, exit criteria and verification |
| [`BASELINE.md`](BASELINE.md) | Architecture, feasibility and decisions, update-safe design |
| [`RESEARCH.md`](RESEARCH.md) | Survey of related projects and measured device facts |
| [`CHANGELOG.md`](CHANGELOG.md) | What changed in each release |
| [`docs/HANDOFF.md`](docs/HANDOFF.md) | Current state, open problems and test-device notes |
| [`docs/screenshots/`](docs/screenshots/) | README screenshots of the app UI and desktop looks |
| [`docs/LOOK-STUDIO-SPEC.md`](docs/LOOK-STUDIO-SPEC.md) | Look Studio engine, catalog, guest script and UI contract |
| [`docs/LOOK-OPTIONS.md`](docs/LOOK-OPTIONS.md) | Look Studio option research, sizes and licences |
| [`docs/SCREEN-INVENTORY.md`](docs/SCREEN-INVENTORY.md) | Debug screen gallery and the last programmatic run |
| [`docs/RELEASING.md`](docs/RELEASING.md) | Versioning, signing, the release workflow |
| [`docs/SECURITY.md`](docs/SECURITY.md) | Threat model and security and licensing review |
| [`docs/PHASE9-APPS.md`](docs/PHASE9-APPS.md) | Optional browsers and editors |
| `docs/PHASE0-SUMMARY.md` to `docs/PHASE9-APPS.md` | Per-phase notes: storage and safety, installer, compositor and session, input, window manager, Xwayland, audio, clipboard, files, Firefox, Shizuku, updates, migration, optional browsers and editors |
| [`docs/migrations/`](docs/migrations/) | Add-on and schema migration history |
| [`design/`](design/) | Logo, loader, splash and screen boards for phone and tablet, plus generator tools |
| [`docs/spikes/`](docs/spikes/) | One write-up per Phase 0 spike |

## 🗂️ Repository layout

```
app/         The Android app (Kotlin, Compose): setup, terminal, sessions, home, desktop, add-on, GPU and backup UI, shared theme (ui/)
installer/   Core logic (plain Kotlin/JVM): atomic files, journal, state, migrations, layout, doctor, installer, add-on and GPU component runners
compositor/  The Rust Wayland compositor (Smithay 0.7) as an Android library, with JNI bindings to the app
catalog/     Data-driven definitions: distros, shells, add-ons, optional apps (browsers, editors), Look Studio options, components (Mesa)
runtime/     Reproducible builds of what we ship (proot, Mesa, libxkbcommon) and the guest session scripts
design/      Logo, splash, screen boards and their generator tools
spikes/      Phase 0 proof-of-concept apps; not production code
third_party/ Vendored terminal libraries and bundled fonts
docs/        Phase notes, spike write-ups, screenshots
scripts/     Developer environment, CI entry point, native staging, device tests, debug screen gallery
tools/       Release-time generators (Look Studio catalog)
```

## 🧪 Running the tests

```sh
. scripts/env.sh
scripts/ci.sh all                 # everything CI runs (needs the Android SDK/NDK, Rust, cargo-ndk)
scripts/ci.sh kotlin              # just the Kotlin tests (host JVM)
cargo test -p androkern_compositor   # compositor tests (after compositor/prepare-deps.sh)
scripts/stage-native.sh           # proot + compositor library into build/native (the app's jniLibs)
scripts/device-tests.sh           # instrumented tests on a connected device (not run by CI)
```

Never run Gradle connected tests on a device that holds a real Debian install. Those tests wipe app data.

## 🛠️ Building the native pieces and the spikes

Requirements: Linux x86_64, Android SDK (platform 36, build-tools 36.0.0), NDK 27.3.13750724, Rust with the `aarch64-linux-android` target and `cargo-ndk`, Java 17+, Docker (for the Mesa build), `python3`, `bison`, `flex`. Adjust `scripts/env.sh` to your paths, then `. scripts/env.sh`.

```sh
runtime/proot/build.sh            # proot  -> build/jniLibs
runtime/xkbcommon/build.sh        # static libxkbcommon for the compositor
runtime/mesa/build.sh             # Mesa Turnip + Zink for the guest (Docker, about 5 min)
spikes/s3-compositor/compositor/prepare-deps.sh && spikes/s3-compositor/compositor/build.sh
cd spikes/s2-gpu && ./gradlew assembleDebug
```

The spikes also need a Debian arm64 rootfs asset and the Mesa package pushed to the device; see `docs/spikes/` for the exact steps. The spike apps are debug builds for development devices only. Build outputs under `build/` are not committed.

The day-to-day app install is `./gradlew :app:installDebug` (github debug). `:app:assembleDebug` builds both flavors. Releases are built only by the tag-triggered workflow; see [`docs/RELEASING.md`](docs/RELEASING.md).

## 🤝 Contributing

The project is in active early development. Issues and discussion are welcome. Before sending a change, run `scripts/ci.sh all` and describe how you tested it on a device. Read [`PLAN.md`](PLAN.md) and [`docs/HANDOFF.md`](docs/HANDOFF.md) first so a change fits the current work.

## 📜 License

GPL-3.0-or-later. See [`LICENSE`](LICENSE). Third-party components keep their own licenses (see `runtime/*/NOTICE`): proot (GPL-2.0-or-later), talloc (LGPL-3.0), Mesa (MIT), libxkbcommon (MIT), Smithay (MIT). Code adapted from other projects is attributed in the file headers and NOTICE files.

## 🙏 Acknowledgements

AndroKern builds on ideas and code studied from these projects:

- [Local Desktop](https://github.com/localdesktop/localdesktop.github.io) (GPL-3.0): the Mesa patch that lets Zink run without a DRM render node, and the overall GPU approach.
- [tawc](https://github.com/wmww/tawc) (GPL-3.0 / MIT): Smithay on Android, EGL setup, window handling.
- [Tessera](https://github.com/daryan044/tessera-linux) (GPL-3.0-or-later): proot and Mesa build scripts, per-app touch handling.
- [Termux:X11](https://github.com/termux/termux-x11) and Termux (proot).
- [android-wayland-bridge](https://github.com/JoolsHattey/android-wayland-bridge): synchronized resize ideas.
- [Smithay](https://github.com/Smithay/smithay) and [Mesa](https://www.mesa3d.org/) (Turnip, Zink).
- [Termux terminal libraries](https://github.com/termux/termux-app) (Apache-2.0), vendored in `third_party/termux/`.
- [Inter](https://github.com/rsms/inter) and [JetBrains Mono](https://github.com/JetBrains/JetBrainsMono) (SIL OFL 1.1), bundled as UI fonts; see `third_party/fonts/`.

See `RESEARCH.md` for the full survey.
