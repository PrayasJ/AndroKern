<p align="center">
  <img src="assets/branding/logo.svg" alt="AndroKern logo: a green hexagon outline with an amber core" width="120" height="120">
</p>

<h1 align="center">AndroKern</h1>

A single Android app that installs Debian **without root** and gives you a terminal session plus an optional **GPU-accelerated, touch-first Linux desktop** (XFCE) that adapts to phones and tablets.

> **Status: early development (Phase 0 complete, Phase 1 done, Phase 2 headless installer done and verified on a tablet).** There is no usable release yet. The repository currently holds research, the project plan and working proof-of-concept spikes. See [Status](#status).

## Goals

- **One app, simple setup.** Install, create an account, choose a shell (zsh by default, with Oh My Zsh and optional Powerlevel10k, or bash), and get a Debian terminal. The desktop is a separate, optional add-on step.
- **Smooth GPU desktop.** Turnip (Vulkan on Adreno) plus Zink (OpenGL), presented through our own Rust Wayland compositor.
- **Touch first, responsive.** A continuous responsive layout for phones and tablets (size classes, rotation, split screen, hardware keyboard and mouse), not fixed display modes.
- **Update-safe.** An app update never breaks the installation or loses data: layered storage, schema-versioned migrations, safe mode, prompted backups. Later, signed updates through GitHub Releases.
- **Private.** No telemetry. Data stays in app-private storage.

## Status

Phase 0 proof-of-concept spikes ran on a Snapdragon 8s Gen 3 tablet (Adreno 735, Android 16):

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

Not done yet: polishing the desktop (input and IME, frame pacing at higher scales), phantom-process guidance, device-to-device migration, the update mechanism, and testing on other devices (a Snapdragon 8 Elite phone is planned). Read [`docs/PHASE0-SUMMARY.md`](docs/PHASE0-SUMMARY.md) and [`docs/PHASE2-PROGRESS.md`](docs/PHASE2-PROGRESS.md) for details.

## Documents

| File | Contents |
|---|---|
| [`PLAN.md`](PLAN.md) | Phases 0 to 8 with tasks, exit criteria and verification |
| [`BASELINE.md`](BASELINE.md) | Architecture, feasibility and decisions, update-safe design |
| [`RESEARCH.md`](RESEARCH.md) | Survey of Local Desktop, Termux:X11, Tessera, tawc, Andronix, AVF and others; measured device facts |
| [`docs/PHASE0-SUMMARY.md`](docs/PHASE0-SUMMARY.md) | Spike results and go/no-go |
| [`docs/PHASE1-PROGRESS.md`](docs/PHASE1-PROGRESS.md) | Phase 1: storage layers, migrations, doctor, safe mode, verification |
| [`docs/PHASE2-PROGRESS.md`](docs/PHASE2-PROGRESS.md) | Phase 2: catalog, downloader, proot launcher, account and shell setup, install orchestrator |
| [`design/`](design/) | Logo, loader, splash and 63 screen boards for phone and tablet, plus the generator tools |
| [`docs/spikes/`](docs/spikes/) | One write-up per spike (S1 to S4) |

## Architecture (planned)

```
Android app (Kotlin)  ──  setup UI, sessions, services, IME bridge
        │
        ├─ proot (shipped as lib*.so) ── Debian arm64 rootfs ── XFCE, apps (Wayland / Xwayland)
        │                                      │ Turnip (Vulkan, KGSL) + Zink (OpenGL)
        │                                      ▼
        └─ Rust compositor (Smithay 0.7, cdylib) ◄── Wayland socket ── wl_shm frames (CPU copy)
                 │
                 ▼
           EGL / GLES on the app's Surface (vsync paced)
```

Storage layers (so updates cannot break data): `runtime/<version>/` (atomic `current` link), `rootfs/`, `home/` (outside the rootfs), `state/` (versioned, with migrations).

## Repository layout

```
app/         The Android app (Kotlin, Compose): setup, terminal, sessions, home, add-on and backup UI, shared theme (ui/)
installer/   Update-safety core (plain Kotlin/JVM): atomic files, journal, state, migrations, layout, doctor
runtime/     Reproducible builds of what we ship: proot, Mesa (Turnip + Zink), libxkbcommon
spikes/      Phase 0 proof-of-concept apps (s1-exec, s2-gpu, s3-compositor); not production code
docs/        Spike write-ups and the Phase 0 summary
scripts/     Developer environment (scripts/env.sh)
```

The production `compositor/` crate and the installer/session code arrive in Phases 2 and 3 (see the plan).

## Running the tests

```sh
. scripts/env.sh
scripts/ci.sh all                 # everything CI runs (needs the Android SDK/NDK, Rust, cargo-ndk)
scripts/ci.sh kotlin              # just the update-safety core tests (host JVM)
scripts/stage-native.sh           # proot + compositor library into build/native (the app's jniLibs)
scripts/device-tests.sh           # instrumented tests on a connected device (not run by CI)
```

## Building the spikes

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

The project is at the design and proof-of-concept stage. Issues and discussion about the plan are welcome; code contributions will make more sense once the Phase 1 skeleton lands.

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
