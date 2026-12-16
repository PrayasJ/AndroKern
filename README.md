<p align="center">
  <img src="assets/branding/logo.svg" alt="AndroKern logo: a green hexagon outline with an amber core" width="120" height="120">
</p>

<h1 align="center">AndroKern</h1>

A single Android app that installs Debian **without root** and gives you a terminal session plus an optional **GPU-accelerated, touch-first Linux desktop** (XFCE) that adapts to phones and tablets.

> **Status: early development.** The installer, terminal and a first GPU-accelerated desktop work on a test tablet (Snapdragon 8s Gen 3, Android 16). There is no public release yet, and input, window management and a few integrations are still in progress. See [Status](#status).

## Goals

- **One app, simple setup.** Install, create an account, choose a shell (zsh by default, with Oh My Zsh and optional Powerlevel10k, or bash), and get a Debian terminal. The desktop is a separate, optional add-on step.
- **Smooth GPU desktop.** Turnip (Vulkan on Adreno) plus Zink (OpenGL), presented through our own Rust Wayland compositor.
- **Touch first, responsive.** A continuous responsive layout for phones and tablets (size classes, rotation, split screen, hardware keyboard and mouse), not fixed display modes.
- **Update-safe.** An app update never breaks the installation or loses data: layered storage, schema-versioned migrations, safe mode, prompted backups. Later, signed updates through GitHub Releases.
- **Private.** No telemetry. Data stays in app-private storage.

## Status

Progress by phase (details in [`PLAN.md`](PLAN.md)): Phase 0 spikes, Phase 1 foundations, Phase 2 installer and terminal, and Phase 3 compositor and GPU desktop are done and verified on the tablet. Phase 4 (touch gestures, IME) and Phase 5 (responsive window manager) are in progress.

The Phase 0 proof-of-concept spikes ran on a Snapdragon 8s Gen 3 tablet (Adreno 735, Android 16):

| Spike | Result |
|---|---|
| Run Debian arm64 under proot from app storage, no root | Works, incl. `apt` over the network |
| Vulkan 1.4 and OpenGL 4.6 / GLES 3.2 in the guest (Turnip + Zink) | Works |
| Smithay 0.7 compositor in an Android app rendering guest Wayland clients | Works |
| Frame path (CPU copy): full-screen 2880x1840 | 60 FPS at 60 Hz, about 100 FPS at 120 Hz (touch active) |
| proot overhead | None for compute; 13x to 22x slower on syscall-heavy file work |

The app now does more than the spikes:

| Area | State |
|---|---|
| First-run setup | Username, password, zsh (Oh My Zsh, plugins, Powerlevel10k) or bash; resumable, checksum-verified install of Debian |
| Terminal | Tabs, extra-keys row, hardware keyboard, foreground service so sessions survive leaving the app |
| Desktop add-on | Installs the XFCE packages and removes them cleanly; the desktop view (our Rust compositor in the app) opens from the Desktop card in Settings; the Desktop scale setting (Auto, 1x, 2x, 3x) applies the next time the desktop starts |
| GPU component | Mesa (Turnip and Zink) is a separate download installed and checked by the app (Settings, Desktop); without it the desktop falls back to software rendering |
| Backup and restore | `home/` to a file you choose, SHA-256 shown, restore with the previous files kept |
| Look and feel | Shared theme from the design boards (dark and light, Inter and JetBrains Mono), Appearance setting (Dark by default, Light, or Follow system, applied at once), animated launch splash, home screen with bottom bar (phone) or rail (tablet) |

Desktop performance on the tablet (Phase 3, nested compositor): window drag runs at about 112 FPS with a 8 to 14 ms frame time, an idle desktop renders no frames, and Turnip with Zink uses about half the CPU of software rendering for the same frame rate. At desktop scales above 1x the nested window manager is the limit (about 47, 31 and 23 FPS at 2x, 2.5x and 3x); the planned inner window manager removes it. Details: [`docs/PHASE3-PROGRESS.md`](docs/PHASE3-PROGRESS.md).

Not done yet: desktop touch gestures and soft-keyboard input (in progress), the responsive inner window manager (in progress), audio, clipboard and Android file access, the in-app fix for the phantom-process limit (designed), device-to-device migration, the update mechanism, and testing on other devices (a Snapdragon 8 Elite phone is planned). See the progress notes under [Documents](#documents).

## Documents

| File | Contents |
|---|---|
| [`PLAN.md`](PLAN.md) | Phases 0 to 8 with tasks, exit criteria and verification |
| [`BASELINE.md`](BASELINE.md) | Architecture, feasibility and decisions, update-safe design |
| [`RESEARCH.md`](RESEARCH.md) | Survey of Local Desktop, Termux:X11, Tessera, tawc, Andronix, AVF and others; measured device facts |
| [`docs/PHASE0-SUMMARY.md`](docs/PHASE0-SUMMARY.md) | Spike results and go/no-go |
| [`docs/PHASE1-PROGRESS.md`](docs/PHASE1-PROGRESS.md) | Phase 1: storage layers, migrations, doctor, safe mode, verification |
| [`docs/PHASE2-PROGRESS.md`](docs/PHASE2-PROGRESS.md) | Phase 2: catalog, downloader, proot launcher, account and shell setup, install orchestrator |
| [`docs/PHASE3-PROGRESS.md`](docs/PHASE3-PROGRESS.md) | Phase 3: compositor, GPU path, measurements and pacing analysis |
| [`docs/PHASE3-SESSION.md`](docs/PHASE3-SESSION.md) | The guest desktop session (labwc, XFCE, GPU environment) |
| [`design/`](design/) | Logo, loader, splash and 71 screen boards for phone and tablet, plus the generator tools |
| [`docs/spikes/`](docs/spikes/) | One write-up per spike (S1 to S4) |

## Architecture

```
Android app (Kotlin)  ──  setup UI, sessions, services, IME bridge
        │
        ├─ proot (shipped as lib*.so) ── Debian arm64 rootfs ── XFCE, apps (Wayland / Xwayland)
        │                                      │ Turnip (Vulkan, KGSL) + Zink (OpenGL)
        │                                      ▼
        └─ Rust compositor (Smithay 0.7, cdylib) ◄── Wayland socket ── wl_shm frames (CPU copy)
                 │
                 ▼
           EGL / GLES on the app's Surface (renders on change, idle when nothing moves)
```

Storage layers (so updates cannot break data): `runtime/<version>/` (atomic `current` link), `rootfs/`, `home/` (outside the rootfs), `state/` (versioned, with migrations).

## Repository layout

```
app/         The Android app (Kotlin, Compose): setup, terminal, sessions, home, desktop, add-on, GPU and backup UI, shared theme (ui/)
installer/   Core logic (plain Kotlin/JVM): atomic files, journal, state, migrations, layout, doctor, installer, add-on and GPU component runners
compositor/  The Rust Wayland compositor (Smithay 0.7) as an Android library, with JNI bindings to the app
catalog/     Data-driven definitions: distros, shells, add-ons, components (Mesa)
runtime/     Reproducible builds of what we ship (proot, Mesa, libxkbcommon) and the guest session scripts
design/      Logo, splash, screen boards and their generator tools
spikes/      Phase 0 proof-of-concept apps; not production code
third_party/ Vendored terminal libraries and bundled fonts
docs/        Phase notes, spike write-ups
scripts/     Developer environment, CI entry point, native staging, device tests
```

## Running the tests

```sh
. scripts/env.sh
scripts/ci.sh all                 # everything CI runs (needs the Android SDK/NDK, Rust, cargo-ndk)
scripts/ci.sh kotlin              # just the Kotlin tests (host JVM)
cargo test -p androkern_compositor   # compositor tests (after compositor/prepare-deps.sh)
scripts/stage-native.sh           # proot + compositor library into build/native (the app's jniLibs)
scripts/device-tests.sh           # instrumented tests on a connected device (not run by CI)
```

## Building the native pieces and the spikes

Requirements: Linux x86_64, Android SDK (platform 36, build-tools 36.0.0), NDK 27.3.13750724, Rust with the `aarch64-linux-android` target and `cargo-ndk`, Java 17+, Docker (for the Mesa build), `python3`, `bison`, `flex`. Adjust `scripts/env.sh` to your paths, then `. scripts/env.sh`.

```sh
runtime/proot/build.sh            # proot  -> build/jniLibs
runtime/xkbcommon/build.sh        # static libxkbcommon for the compositor
runtime/mesa/build.sh             # Mesa Turnip + Zink for the guest (Docker, about 5 min)
spikes/s3-compositor/compositor/prepare-deps.sh && spikes/s3-compositor/compositor/build.sh
cd spikes/s2-gpu && ./gradlew assembleDebug
```

The spikes also need a Debian arm64 rootfs asset and the Mesa package pushed to the device; see `docs/spikes/` for the exact steps. The spike apps are debug builds for development devices only. Build outputs under `build/` are not committed.

## Contributing

The project is in active early development and the APK is debug-signed for development devices only. Issues and discussion are welcome. Before sending a change, run `scripts/ci.sh all` (formatting, lint, unit tests) and describe how you tested it on a device. Read [`PLAN.md`](PLAN.md) first so a change fits the current phase. The app has two build flavors (`github` with the in-app updater, `fdroid` without); `./gradlew :app:installDebug` installs the github debug build and `:app:assembleDebug` builds both, see [`docs/RELEASING.md`](docs/RELEASING.md).

## License

GPL-3.0-or-later. See [`LICENSE`](LICENSE). Third-party components keep their own licenses (see `runtime/*/NOTICE`): proot (GPL-2.0-or-later), talloc (LGPL-3.0), Mesa (MIT), libxkbcommon (MIT), Smithay (MIT). Code adapted from other projects is attributed in the file headers and NOTICE files.

## Acknowledgements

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
