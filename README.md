<p align="center">
  <img src="assets/branding/logo.svg" alt="AndroKern logo: a green hexagon outline with an amber core" width="120" height="120">
</p>

<h1 align="center">AndroKern</h1>

<p align="center">Debian on Android without root, with an optional GPU-accelerated Linux desktop.</p>

AndroKern is one Android app that installs Debian 13 (arm64) into its own private storage using proot, so it needs no root and no
other app. You get a terminal with tabs and a hardware keyboard, and optionally a full **XFCE desktop** drawn by our own Rust
Wayland compositor, with the GPU (Turnip for Vulkan and Zink for OpenGL on Adreno) doing the rendering.

> **Status: v0.1.1, current public release.** The terminal, installer, backups, updater and a GPU desktop work and were tested on a
> Snapdragon 8s Gen 3 tablet. v0.1.1 made the inner window manager the default, added a browser and editor choice, and fixed desktop
> input. The desktop is still early and has only been tested on a few devices. Look Studio is on `main` and is not in a published
> release yet. See [Status](#status) and [Known limits](#known-limits).

## Install

1. Download `androkern-X.Y.Z.apk` from the [latest release](https://github.com/PrayasJ/AndroKern/releases/latest). Check it against
   the `.sha256` file next to it if you like.
2. Allow your browser or file manager to install unknown apps, open the APK and install it.
3. Open AndroKern, pick a username, password and shell (zsh or bash) and tap Install. The base system is about 300 MB and the
   install resumes where it stopped if you leave the app.
4. Optional: on the Home screen, set up the desktop (about 600 MB in v0.1.1; about 650 MB on current `main` with Look Studio, plus the browser and editor you pick: 250 to 700 MB each) and then the GPU acceleration (about 9 MB download).

Requirements: Android 13 or newer (minSdk 33), an arm64 device, and a few GB of free storage. The GPU path targets Qualcomm Adreno
GPUs; on other GPUs the desktop uses software rendering. Releases are signed with a permanent key (certificate SHA-256
`6F:22:E1:EC:3A:74:29:F9:95:C0:25:3F:0B:94:8D:80:DC:7B:E2:4D:0E:33:FA:DA:00:65:B6:86:CD:85:B1:D7`). Later versions update from
inside the app (Settings, Updates), verified by checksum and that signing key. Debug builds use another key and cannot be updated
to a release build in place.

## What you get

| Area | Details |
|---|---|
| Setup | Username, password, zsh (Oh My Zsh, plugins, Powerlevel10k theme) or bash. Resumable, checksum-verified downloads. The Powerlevel10k wizard is offered once when the terminal first opens; `p10k configure` still works later. |
| Terminal | Tabs, extra-keys row, hardware keyboard, a foreground service so sessions survive leaving the app. |
| Desktop | XFCE with Xwayland for X11 apps, sound, shared folders and link hand-off to the Android browser. A thin handle on the right edge opens the desktop menu (keyboard, back to home, stop). |
| Apps | You choose a web browser (none, Firefox, Google Chrome or both) and a code editor (none, VS Code, Zed or Cursor) when you set up the desktop, and can add or remove them later in the Desktop card. Chrome, VS Code and Cursor come from the vendors' signed arm64 apt repositories, Zed from its checksum-pinned release tarball, Firefox from Debian. Your home folder is never touched when an app is removed. See `docs/PHASE9-APPS.md` (not yet run on a device). |
| Look Studio | On current `main`, after the desktop is installed: mix light or dark, accent, GTK theme, icons, cursor, fonts, panel, window title bars, wallpaper and terminal colours, and preview on the real desktop. Options download when you pick them. Skip leaves the existing look. Not in v0.1.1, and not yet tried on a device. See `docs/LOOK-STUDIO-SPEC.md`. |
| GPU | Mesa Turnip + Zink, a separate download installed and checked by the app. Without it the desktop falls back to software rendering. |
| Touch | Tap is click, long press is right click, long press then drag is drag, two fingers scroll and pinch, two-finger tap is middle click. |
| Safe by design | Updates never touch your files: runtime, root filesystem, home and state live in separate layers with versioned migrations, plus a doctor, safe mode after repeated bad starts, and prompted backups. |
| Backup and restore | `home/` to a file you choose, with its SHA-256; restore keeps the previous files. |
| Private | No telemetry and no accounts. Data stays in app-private storage. The only network use is downloads you start (Debian, packages, GPU package) and the update check. |

### Two desktop modes

- **Inner window manager (default):** our compositor manages windows itself, with touch-friendly title bars, snapping and
  resizing, a working clipboard bridge in both directions, and a faster path at high scales.
- **Nested labwc (opt-in):** the compositor hosts a labwc session. The clipboard is not shared with Android and scales above 1x
  are slow. Turn it on by putting the word `nested` in `files/androkern-wm` in the app's private storage
  (`adb shell run-as dev.androkern`); delete the file to go back to the default.

## Known limits

- Desktop touch and the soft keyboard are still being polished. v0.1.1 fixed adb keys waiting for a first tap, palm touches, stuck buttons, swipe typing, and a second mouse cursor; those paths still need more real-device use.
- Rounded display corners are handled by an inset, which has been checked on one tablet only.
- Android may kill background processes; the in-app handling of the phantom-process limit is designed but not shipped.
- Device-to-device migration exists but needs a second device to be tested; rate limiting and low-storage handling are only tested
  on the host.
- Look Studio (current `main` only) has host tests and has not been applied on a device yet.
- Not yet tested beyond one tablet and one phone; a Snapdragon 8 Elite phone is planned.

## Status

The project follows a phased plan ([`PLAN.md`](PLAN.md)). Spikes, foundations, installer and terminal, the compositor and GPU
desktop, audio, clipboard, files, Firefox, safety, the updater and migration are built. Remaining work is mostly polish and
testing, listed in [`docs/HANDOFF.md`](docs/HANDOFF.md).

Measurements from the Phase 0 spikes (Snapdragon 8s Gen 3 tablet, Adreno 735, Android 16):

| Spike | Result |
|---|---|
| Debian arm64 under proot from app storage, no root | Works, including `apt` over the network |
| Vulkan 1.4 and OpenGL 4.6 / GLES 3.2 in the guest (Turnip + Zink) | Works |
| Smithay 0.7 compositor in an Android app rendering guest Wayland clients | Works |
| Frame path (CPU copy), full-screen 2880x1840 | 60 FPS at 60 Hz, about 100 FPS at 120 Hz with touch active |
| proot overhead | None for compute; 13x to 22x slower on syscall-heavy file work |

Desktop performance (nested compositor): window drag at about 112 FPS with 8 to 14 ms frames, no frames rendered while idle, and
Turnip with Zink uses about half the CPU of software rendering at the same frame rate. Details:
[`docs/PHASE3-PROGRESS.md`](docs/PHASE3-PROGRESS.md).

## Documents

| File | Contents |
|---|---|
| [`PLAN.md`](PLAN.md) | Phases 0 to 8 with tasks, exit criteria and verification |
| [`BASELINE.md`](BASELINE.md) | Architecture, feasibility and decisions, update-safe design |
| [`RESEARCH.md`](RESEARCH.md) | Survey of related projects and measured device facts |
| [`CHANGELOG.md`](CHANGELOG.md) | What changed in each release |
| [`docs/HANDOFF.md`](docs/HANDOFF.md) | Current state, open problems and test-device notes |
| [`docs/LOOK-STUDIO-SPEC.md`](docs/LOOK-STUDIO-SPEC.md) | Look Studio engine, catalog, guest script and UI contract (unreleased) |
| [`docs/LOOK-OPTIONS.md`](docs/LOOK-OPTIONS.md) | Look Studio option research, sizes and licences |
| [`docs/SCREEN-INVENTORY.md`](docs/SCREEN-INVENTORY.md) | Debug screen gallery and the last programmatic run |
| [`docs/RELEASING.md`](docs/RELEASING.md) | Versioning, signing, the release workflow |
| [`docs/SECURITY.md`](docs/SECURITY.md) | Threat model and security and licensing review |
| `docs/PHASE0-SUMMARY.md` to `docs/PHASE9-APPS.md` | Per-phase notes: storage and safety, installer, compositor and session, input, window manager, Xwayland, audio, clipboard, files, Firefox, Shizuku, updates, migration, optional browsers and editors |
| [`docs/migrations/`](docs/migrations/) | Add-on and schema migration history |
| [`design/`](design/) | Logo, loader, splash and screen boards for phone and tablet, plus generator tools |
| [`docs/spikes/`](docs/spikes/) | One write-up per Phase 0 spike |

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
catalog/     Data-driven definitions: distros, shells, add-ons, optional apps (browsers, editors), Look Studio options, components (Mesa)
runtime/     Reproducible builds of what we ship (proot, Mesa, libxkbcommon) and the guest session scripts
design/      Logo, splash, screen boards and their generator tools
spikes/      Phase 0 proof-of-concept apps; not production code
third_party/ Vendored terminal libraries and bundled fonts
docs/        Phase notes, spike write-ups
scripts/     Developer environment, CI entry point, native staging, device tests, debug screen gallery
tools/       Release-time generators (Look Studio catalog)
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

The project is in active early development. Issues and discussion are welcome. Before sending a change, run `scripts/ci.sh all` (formatting, lint, unit tests) and describe how you tested it on a device. Read [`PLAN.md`](PLAN.md) and [`docs/HANDOFF.md`](docs/HANDOFF.md) first so a change fits the current work. The app has two build flavors (`github` with the in-app updater, `fdroid` without); `./gradlew :app:installDebug` installs the github debug build and `:app:assembleDebug` builds both. Releases are built only by the tag-triggered workflow, see [`docs/RELEASING.md`](docs/RELEASING.md).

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
