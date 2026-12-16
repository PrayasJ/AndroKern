# AndroKern: Full Project Plan

## Context

AndroKern is a single Android app (sideload / F-Droid first, GPL-3.0) that installs Debian without root and offers a **GPU-accelerated, touch-first, responsive Linux desktop** (XFCE) plus a **terminal session**. Existing projects each cover part of this: Local Desktop (smooth render path, weak compositor, no layouts), Tessera (per-app windows, real touch, X11 fork burden), tawc (strong compositor, libhybris GPU), Andronix (setup UX, no GPU). Nobody combines single-app setup, smooth GPU rendering, real touch, phone/tablet-adaptive layout and update-safe data handling.

Inputs: `RESEARCH.md` (findings, sections 1-22) and `BASELINE.md` (architecture, decisions) in the repo. This plan turns them into ordered phases with concrete tasks, exit criteria and verification.

## Settled decisions (from discussion)

- Compositor: own Rust compositor on **Smithay 0.7, spike first**; own module for buffers/render/presentation; fall back to hand-built `wayland-server` only if the spike fails.
- GPU: **Turnip + Zink, software-WSI (CPU-copy) present** on Adreno first; llvmpipe fallback; libhybris/zero-copy is a later spike.
- Responsive (continuous) layout, single Android surface with an inner window manager first; per-app Android tasks later.
- v1: Debian + XFCE only; audio, clipboard sharing, Android file access; terminal session inside the app (no separate icon).
- Min Android 13; test devices OnePlus 13 (SD 8 Elite, Adreno 830, Android 15) and Brave Ark tablet (SD 8s Gen 3, Android 15, desktop mode).
- Data in app-private storage, prompted backups; sideload now, F-Droid-style repo later; one permanent signing key; no telemetry.
- Update-safe layered storage (runtime / rootfs / home), schema-versioned migrations, safe mode (BASELINE.md section 11).
- App theme: **dark by default**, ignoring the system setting; Settings has an Appearance choice (Dark, Light, Follow system), saved on the device and applied at once. Designed in `PhoneSettingsTheme*` and `TabletSettingsTheme*`.

## Current environment (checked read-only)

Present: adb (`~/platform-tools`), Rust 1.96.1 with `aarch64-linux-android` target, Java 25, Docker 29, ninja, zstd, python3, git. 12 cores, 14 GB RAM (about 4 GB free), 134 GB disk free.
Missing: Android SDK and NDK (`~/Android/Sdk` is empty), cargo-ndk, Gradle, clang, meson. No device connected over adb.
Scratch clones of the studied repos may exist under `/tmp/claude-1000/s/091589594401/scratchpad/{ld,tawc,awb,tessera,tx11}`; they can be cleared, re-clone with `git clone --depth 1` if needed.

## Repo layout (to create)

```
AndroKern/
  app/            Kotlin + Compose Android app (Gradle): setup UI, sessions, services, IME bridge
  compositor/     Rust cdylib (Smithay 0.7): compositor, responsive policy, inner WM, input
  runtime/        proot build, Mesa/Turnip build (Docker), guest helper scripts, rootfs build
  catalog/        distros/*.conf, addons/*.conf, desktops/*.conf (data-driven, Andronix-style)
  installer/      resumable checksum-verified rootfs installer + migrations (Rust, shared lib)
  tests/          unit, integration (on-device), upgrade/migration tests
  docs/           RESEARCH.md, BASELINE.md, design notes (notes/*.md like tawc)
  scripts/        dev tooling (adb install, perf capture, bench)
```
Build: Gradle drives `cargo ndk` (tawc approach), not a custom APK builder (Local Desktop's `cargo apk`), because we need a Kotlin/Compose shell, services and manifests.

## Phase 0: Environment and spikes (go/no-go)

Goal: retire the biggest risks cheaply before real code. Each spike has a written result in `docs/spikes/`.

Setup (needs user approval for downloads): install Android SDK (platform 35+, build-tools), NDK (r27+), cargo-ndk, Gradle wrapper; connect OnePlus 13 and Brave Ark over adb; enable developer options.

- **S0 Baselines:** install Local Desktop and Tessera on both devices; record frame pacing, glmark2/glxgears, idle CPU/battery, touch feel, rotation behavior. These are the "smooth" targets to beat.
- **S1 Exec and proot:** minimal APK with proot as `lib*.so` in jniLibs (`useLegacyPackaging=true`), run a Debian rootfs from app-private storage at **targetSdk 28 and 34+** on Android 15. Answer: does exec from app data work, what breaks on Android 14/15 restrictions, which proot flags are needed (`--link2symlink`, `--change-id`), phantom-process-killer behavior, how the native lib path changes across `adb install -r` updates.
- **S2 GPU stack:** build Mesa Turnip + Zink for the guest (Docker, Debian aarch64 glibc target); run `vkprobe`-style device enumeration and glxgears/glmark2 on **Adreno 830** and the Brave Ark's GPU; test Turnip KGSL support for both; try the Local Desktop and Tessera Mesa patches. Record needed env vars (`MESA_VK_WSI_DEBUG=sw`, `LIBGL_KOPPER_DRI2=1`, `TU_DEBUG=noubwc`, etc.) and any black-window GPU quirks.
- **S3 Smithay on Android:** Smithay 0.7 compositor in a Rust cdylib in an Android surface; solve `xkbcommon` (bundle libxkbcommon + xkb data like tawc); render one wl_shm client (weston-terminal or foot) via GLES with AHardwareBuffer upload and Choreographer pacing. Decision output: keep Smithay or switch to hand-built `wayland-server`.
- **S4 Frame-path microbenchmark:** wl_shm to AHardwareBuffer damage-copy cost vs frame size at 60/120 Hz on both devices, to size the CPU-copy ceiling (OnePlus 13 panel is 120 Hz).

Exit criteria: S1 works on both devices (else redesign execution model); S2 gives GPU-rendered glxgears on at least the OnePlus 13 (else Phase 3 launches on llvmpipe and GPU is a milestone); S3 renders a client at the display refresh rate; documented list of per-device quirks.

## Phase 1: Foundations and update-safety scaffolding

- Project skeleton: Gradle app (Kotlin/Compose), Rust workspace, CI (build, lint, unit tests, cargo-ndk, Docker for Mesa/rootfs builds).
- **Signing key and package ID** created and securely backed up before the first shareable build (ask the user; never generated silently). Version codes monotonic.
- On-disk layout: `runtime/<version>/` + atomic `current` symlink, `rootfs/`, `home/` (bind-mounted, outside rootfs), `state/` (schema-versioned config + journal).
- Libraries (in `installer/`): atomic file writes (temp, fsync, rename), journal for multi-step operations, schema-versioned state, forward-only idempotent migrations with pre-migration backup, downgrade guard, runtime-path resolution at every launch (no hardcoded install paths).
- `doctor` scaffold: checks layers, storage space, proot execution, Vulkan probe, compositor startup; safe-mode flag and crash-loop detector.
- Logging with local-only reports (no telemetry).
- Tests: unit tests for atomic writes, journal replay, migrations (fixtures), downgrade guard.

Exit: app launches, creates layout, runs a no-op migration, survives kill -9 mid-operation, `doctor` reports.

## Phase 2: Runtime, installer and terminal session

- Bundle proot (`libproot*.so`, loader, talloc static) built reproducibly in `runtime/`; launcher builds the argv (binds for /dev /proc /sys /tmp /dev/shm, `/proc` shims, `env -i`), resolved at launch.
- **Debian rootfs pipeline:** CI builds Debian arm64 rootfs tarball (+ XFCE profile), sha256, hosted on GitHub releases; installer is resumable (HTTP range, verify, extract with journal), checks free space, fallback mirror. Catalog files `catalog/distros/debian.conf`, `catalog/desktops/xfce.conf` (data-driven so more entries need no code).
- First-run setup UI: choose username/password, progress, error recovery, storage warnings.
- **Terminal-only by default; GUI is a separate, optional step.** The default install is a minimal Debian base plus the account and shell setup, which gives a working terminal session. Everything the desktop needs is a separate **"Set up desktop" add-on step**, offered at the end of first run ("now / later") and available any time from settings. A GUI session stays disabled until the add-on is installed. This keeps the first install small and fast (Andronix's numbers for reference: about 0.5 GB for CLI against 1.5 to 2 GB for a desktop) and makes the terminal a complete product on its own.
  - The catalog is layered: `catalog/distros/debian.conf` (base) and `catalog/addons/gui-xfce.conf` (add-on); an add-on lists its guest packages, files, post-install steps, disk and RAM estimates and the minimum runtime version it needs.
  - The installer handles add-ons as resumable, journaled, idempotent stages, records installed components and versions in the schema-versioned state, shows size and free-space checks before starting, and supports removing the GUI add-on without touching `home/` or the base system.
- **First-run account and shell setup:** the setup flow asks for a **username and password** (validated, no default password; the password is passed to `chpasswd` inside the guest and never stored or logged by the app; the user is created with a home under the persistent `home/` layer and added to `sudo`). It then asks which shell to use: **zsh (default)** or bash.
  - **If zsh:** install zsh, **Oh My Zsh** and a common plugin set (git, sudo, `zsh-autosuggestions`, `zsh-syntax-highlighting`, `zsh-completions`, history-substring-search, **fzf** and **z**; final list agreed later), with sources pinned to specific tags/commits and downloaded with checksum or commit verification, resumable if the network drops, and an offline fallback to plain zsh with a note.
  - **Powerlevel10k:** offer to configure it natively right after install: install the theme and launch the `p10k configure` wizard in the terminal session (skippable, re-runnable from settings). It needs a Nerd Font, so bundle **MesloLGS NF** (the font p10k recommends) in the app's terminal view and install it in the guest for the desktop terminals; licensing of the font and the theme is checked in the licensing audit. Note: Powerlevel10k's maintenance status is limited; keep the theme choice swappable (for example starship) behind the same setup step.
  - **Update-safety:** these dotfiles (`.zshrc`, `.p10k.zsh`, `.oh-my-zsh`) belong to the user. Setup writes them only on first run (marker file) and never overwrites them on app updates; "re-run shell setup" is an explicit user action that backs up existing files first.
  - **Tests:** setup completes on both devices with zsh and with bash; interrupted network mid-plugin install resumes; the account works for `sudo`; the wizard renders correctly with the bundled font on phone and tablet sizes.
- Session manager: terminal and GUI session types; foreground service with notification; graceful shutdown (SIGTERM, flush, sync); multiple sessions/tabs.
- **Terminal session:** PTY + terminal view (evaluate Termux terminal libraries, license check, vs Rust `alacritty_terminal`/`vte`), extra-keys row, hardware keyboard modifiers, resize with IME inset.
- Phantom process killer: detect and guide (adb/developer-options instructions) with a clear help screen; foreground service type.
  - **Shizuku path (no computer needed):** the guidance card detects [Shizuku](https://github.com/RikkaApps/Shizuku) (installed, running, permission granted) and, when available, offers "Fix it for me": the app asks for the Shizuku permission and runs the limit-lifting commands itself (`device_config put activity_manager max_phantom_processes 2147483647` and `settings put global settings_enable_monitor_phantom_procs false`) through Shizuku's shell, then re-reads the values to confirm. If Shizuku is missing the card explains the two ways to get it running (wireless debugging on the device itself, or one adb command from a computer) and links to it; the existing copy-the-adb-command and the Android 14+ "Disable child process restrictions" toggle stay as the other two options. Uses the Shizuku API library (Apache-2.0, added to the third-party notices); no extra permission beyond Shizuku's own; nothing runs without an explicit tap; the change is undoable from the same card. To verify on the Brave Ark (Android 16) and OnePlus 13: that Shizuku can write these settings, whether the values survive a reboot, and what the card shows in each state (not installed, installed but stopped, running without permission, granted, applied).
  - Design: boards for these states on phone and tablet (`PhoneKeepRunning`, `TabletKeepRunning`).
- **Backup/restore v1:** export/import of `home/` (optionally rootfs) to a user-chosen folder via Storage Access Framework, checksummed, with prompts before migrations. Built as a streaming engine with staging-then-swap, so Phase 7c (device-to-device migration) reuses it.
- `doctor`/`tune` commands, apt-update guidance, package-manager compatibility range check.

Exit: fresh install to a working Debian shell on both devices in a few steps (account created, zsh + Oh My Zsh + plugins installed, p10k wizard offered; terminal-only by default, with the desktop add-on offered as a separate step); backup, wipe, restore verified; app update (`adb install -r`) keeps data and sessions restart cleanly.

## Phase 3: Compositor core and GPU render path

- Smithay compositor service (calloop loop, Wayland display fd, `TawcState`-like single state type), separate from the Activity lifecycle (service pattern from tawc); socket in app-private dir bound into the guest.
- Protocols: xdg-shell, wl_shm, seat, output + xdg-output, data-device, viewporter, fractional-scale, presentation-time, text-input-v3 (stub), subcompositor, popups, input regions; Xwayland (required for X11 apps and clipboard bridging).
- **Buffer path (own module):** wl_shm to AHardwareBuffer (RGBA8, CPU-write + GPU-sample) bound as EGLImage; damage-only row copies with merged damage; per-slot fences so a buffer is not overwritten while the GPU reads it (idea from Local Desktop `hardware_buffer.rs`).
- **Pacing:** Choreographer thread (ALooper + `AChoreographer_postFrameCallback64`), frame-done callbacks first then render, sleep when idle, timer fallback if a callback is lost (Local Desktop `frame_clock.rs`, tawc `vsync.rs`); `wp_presentation` feedback from vsync timestamps.
- **GUI add-on install step (separate from the base install):** installs XFCE, Xwayland, fonts, audio (PipeWire) and the other guest packages the desktop needs, activates the GPU stack (`/opt/androkern/<ver>`, vkprobe gate and env scripts), and registers the desktop session. Re-runnable and repairable; failures roll back to the terminal-only state, never to a broken base.
- **GPU in guest:** bundled Mesa Turnip + Zink under `/opt/androkern/<ver>`, `vkprobe` gate (pass = Zink, fail = llvmpipe), env scripts, device quirk table (UBWC, Adreno model whitelist/blacklist, black-window handling), user opt-out switch.
- **Firefox as the default browser:** the GUI add-on installs Firefox and makes it the desktop's default web browser (`x-www-browser`, `xdg-settings set default-web-browser`, XFCE preferred-application helper, and the `.desktop` association so links from other apps and from Android hand-offs open it). Debian ships it as `firefox-esr` (Debian 13 has no plain `firefox` package), so the add-on lists `firefox-esr` and the catalog may later offer a newer channel. It is installed with the add-on (about 250 MB, shown in the size estimate before starting), is part of the add-on repair and removal, and never overwrites a browser choice the user changed later (written once, marker file). Needs per-profile touch tuning: `MOZ_ENABLE_WAYLAND=1` when running on the Wayland path, `MOZ_USE_XINPUT2=1` for touch under Xwayland, a sensible default zoom from the desktop scale, and a profile under the persistent `home/`. Verified later by the Phase 4 and Phase 6 exits (touch, typing, audio in Firefox).
- Guest session bring-up: XFCE under a nested session (labwc or direct Wayland/X11 clients), launched by the session manager; Xwayland socket wiring.
- Perf tooling: frame stats via `dumpsys gfxinfo`/SurfaceFlinger latency, Perfetto traces, in-guest glmark2, idle CPU/battery capture scripts.

Exit: XFCE desktop renders on both devices at display refresh rate during window drag; GPU-accelerated glmark2 on Adreno via Zink; idle CPU near zero; meets or beats S0 Local Desktop baseline.

## Phase 4: Input and IME

- Real `wl_touch` multitouch routed through placement/transform and input regions; per-app pointer-emulation modes (None/Hover/Full) as in tawc, with `MOZ_USE_XINPUT2=1` for Firefox real touch.
- Gestures (compositor-private, since Wayland has none for touchscreens): tap/long-press right click, two-finger scroll (value120 high-res), pinch, edge swipes for switcher/keyboard, drag with long press; trackpad mode for external display.
- Hardware mouse/trackpad (pointer capture, relative pointer, constraints), keyboard with xkb layouts (bundled xkb data), Alt+Tab/Meta handling, stylus pressure/tilt/eraser (ideas from Termux:X11 `StylusListener`).
- **IME:** `zwp_text_input_v3` bridged to an Android InputConnection (preedit, commit, delete; convert standalone deletes to Backspace for terminals), honor `show_input_panel` (GTK 4.24) and Qt v2 `disable` semantics, report keyboard rectangle.
- Input-mode detection by last-used device, debounced (about 1 s), manual override.

Exit: Firefox and a GTK and a Qt app scroll/pinch/type correctly by touch on both devices; Gboard composes text; hardware keyboard/mouse work on the tablet.

## Phase 5: Responsive engine and window manager

- `decide(Env, prev) -> Layout` pure function in `compositor/`: scale from density (1/120 snap, logical width at least 360), size classes (compact < 600, medium 600-840, expanded 840+, about 20 dp hysteresis), input mode, window mode, insets. Unit-tested with table cases (rotation, split-screen, IME on/off, mouse plugged in, fold posture).
- Live resize pipeline: send `preferred_scale` then configure, one coalesced configure per frame, **synced resize** (withhold frames until ack_configure commit, 100 ms timeout; idea from android-wayland-bridge), debounce IME-animation resize storms, rotation transform handling, no scale/size change in the same frame.
- Inner window manager: maximized (compact), tiled/split (medium), floating (expanded); touch-sized chrome vs compact chrome by input mode; touch-friendly panel/dock/switcher; snap, move, resize by touch handles.
- Apps that will not shrink: do not trust min-size hints; scale-to-fit via viewporter or letterbox/scroll after the first commit reveals true minimum; per-app overrides.
- **Touch window resizing and moving:** floating windows get large invisible grips (at least 24 dp, inside the window so they are not swallowed by the reserved screen-edge strip), a visible corner handle, drag to resize with a minimum size and screen clamp, double-tap on the title bar to maximize, and snap left/right/maximize from a chrome menu on medium and wider layouts. Client-drawn (GTK header bar) windows use their own `xdg_toplevel.move/resize` requests. Phones keep one maximized window (no resizing); the docs say so. The gesture layer hands grip touches to the window manager instead of treating them as edge swipes or right-click.
- **IME inset handling: the viewport resizes when the soft keyboard opens.** The desktop's usable area shrinks by the keyboard height (the Android window inset, with the existing 48 ms settle), the window manager re-lays out and sends one coalesced configure per window so a focused window and its text cursor stay above the keyboard, and the area grows back when the keyboard closes (no leftover gap, no stale frame). A maximized or tiled window resizes; a floating window is moved up just enough to keep the cursor visible (`set_cursor_rectangle`) and restored afterwards. Per-app toggle to pan instead of resize for apps that cannot shrink. Exit check: open and close Gboard repeatedly on the phone and tablet in portrait and landscape with a terminal and Firefox focused.
- Android integration: `configChanges`, WindowMetrics, Jetpack WindowManager for fold posture, window size classes, split-screen, multi-window, external display via Presentation API, Brave Ark desktop mode behavior.
- Overrides and decision logging for debugging.

Exit: rotation, split-screen, fold and keyboard show/hide never leave blurry, tiny or stale-scale frames; phone portrait and tablet landscape both usable with touch; the layout engine's unit tests and on-device resize torture tests pass.

## Phase 6: Integrations (v1 extras)

- **Audio:** PipeWire (or PulseAudio compat) in the guest to an AAudio sink on the Android side (Local Desktop pattern), latency tuning, USB audio later.
- **Clipboard:** Smithay data-device to Android ClipboardManager bridge, text first (images later), Xwayland selection bridging, privacy: no background clipboard reads.
- **Android file access:** bind Android shared storage into the guest respecting scoped storage on Android 13+ (SAF/MediaStore/all-files decision), document picker for import/export, open Linux files from Android and the reverse; symlink/permission limitations documented.
- Notifications from guest apps (later), URL opening from guest to Android browser.

Exit: YouTube/audio in Firefox works, copy/paste both directions, files shared both ways, none of it breaks updates or backups.

## Phase 7: Hardening and release

- Update tests in CI: upgrade from each of the last N versions with fixture rootfs/home, kill mid-migration, downgrade attempts, low storage, interrupted install; rollback via runtime layer and safe mode verified.
- Performance and battery: thermal throttling behavior, 120 Hz handling, wakeups when idle, memory use, low-RAM behavior; regression benchmarks vs S0 baselines.
- Security review: proot is not a sandbox (document), exported components and intents, backup file handling, rootfs download integrity (sha256 pinned), no PII logging, no telemetry.
- Crash recovery: compositor service restart, session restore, stale socket cleanup, guest process cleanup.
- Accessibility and UX polish; first-run help; error messages; docs (user guide, developer notes in `docs/notes/`, architecture).
- Licensing audit: GPL-3.0 headers, third-party notices (proot GPL-2.0+, talloc LGPL-3.0, Mesa MIT, Xwayland MIT, reused LD/tawc/Tessera code with attribution, Termux libraries if used).
- Release engineering (auto-update comes later in Phase 7b): signing key backup verified, F-Droid-style repo (or GitHub releases) with reproducible-ish builds, changelog, version policy.

Exit: v1.0 candidate passes the upgrade matrix and performance gates on both devices.

## Phase 7b: Auto-update via GitHub Releases (future, after v1 stabilizes)

Goal: the app can check GitHub Releases for newer versions and install them safely, without breaking data (builds on the update-safe design, BASELINE.md section 11).

- **Release pipeline:** CI publishes a signed APK as a GitHub Release asset with a version tag, a `sha256` file (and a small JSON manifest: version name/code, minimum supported previous version, changelog, channel). Signing key stays the permanent one; version codes only increase.
- **Update check:** app queries the GitHub Releases API over HTTPS (unauthenticated limit is 60 requests/hour per IP, so check at most every few hours and cache with ETag), compares version codes, supports `stable` and optional `beta` channels, user-controlled (off / notify / auto-download).
- **Verify before install:** download to private storage, verify sha256 against the release manifest, verify the APK signing certificate matches the installed app's pinned cert, refuse downgrades, refuse if the manifest's minimum-from version is newer than the installed one (then require an intermediate release).
- **Install:** Android `PackageInstaller` session API with the `REQUEST_INSTALL_PACKAGES` permission and the user's "install unknown apps" grant for AndroKern. Android verifies that an update is signed with the same key as the installed app. Whether Android 12+ allows updates without a confirmation prompt (installer-of-record, `USER_ACTION_NOT_REQUIRED`) must be verified on the Brave Ark and OnePlus 13; plan for a one-tap confirmation as the default.
- **Update-safety integration:** before applying, prompt for a backup if the new version carries a data migration; stop sessions gracefully (SIGTERM guest, flush, sync) or ask the user to; after update, run migrations, `doctor` health check, and safe-mode rollback to the previous runtime layer on failure. Never update while an install/migration/backup is running.
- **Two build flavors:** a `github` flavor with the updater, and an `fdroid` flavor without it (F-Droid policy does not allow in-app updaters; verify current F-Droid inclusion rules before choosing the F-Droid route).
- **Security and privacy:** HTTPS only, no tokens embedded, no telemetry (only the release query to GitHub, disclosed in settings), pinned signing cert, optional separate update-manifest signature, clear UI showing version, changelog and source.
- **Tests:** update from each of the last N versions through the real installer path on both devices, interrupted download, corrupted download (bad hash), wrong-signature APK, downgrade attempt, low storage, offline, API rate limit.

Exit: a release published on GitHub is detected, verified, installed and migrated on both devices with data intact, and a deliberately bad release (wrong hash/signature) is rejected.

## Phase 7c: Migrate to another device (local transfer, after backup/restore is solid)

Goal: move your Linux setup to a new phone or tablet without any cloud: two devices running AndroKern on the same Wi-Fi find each other, you confirm on both, choose what to bring, and it transfers directly.

- **Flow:** on the old device "Transfer to another device"; on the new device "Receive from another device". The sender shows a QR code and a short 6-digit code; the receiver scans or types it. Both screens then show the other device's name and the same verification words ("Brave Ark -> OnePlus 13, check that both show: maple-river-seven") and the transfer starts only after **both** users confirm.
- **Discovery and connection:** local network only. Discovery with Android NSD (mDNS, `_androkern._tcp`); fallback when the router isolates clients or there is no Wi-Fi: Wi-Fi Direct or one device's hotspot. Nothing goes through the internet or any server, no telemetry.
- **Security:** TLS with a per-session self-signed certificate whose fingerprint travels in the QR code (or is derived from the short code through a PAKE such as SPAKE2 when scanning is not possible), so a device that merely knows the Wi-Fi cannot join or read it. The code expires after about 2 minutes, a few wrong attempts lock the session, the sender is strictly read-only (it never deletes or changes anything), and a transfer never starts without an explicit confirm on both sides. The account password is never sent as such; the guest's password hash lives in `/etc/shadow` and only travels if the user chooses to bring the system.
- **Choose what to transfer** (a checklist with sizes, estimated time and a free-space check on the receiver before anything starts):
  - Home folder, with a per-folder pick (for example everything except `Downloads`).
  - Shell and dotfiles (zsh, Oh My Zsh, Powerlevel10k config) on their own, for people who only want their setup.
  - The installed system (rootfs, including installed packages), or **just the package list** so the new device reinstalls the same packages fresh (smaller, and works across Debian versions).
  - The desktop add-on and its settings.
  - App settings and layout preferences.
  - Sensitive items (SSH keys, GPG keys, browser profiles, saved passwords in tools) are listed separately and are off by default, each with a warning.
- **Transfer engine:** reuses the backup/restore format and staging-then-swap logic from Phase 2 (so it is built once and tested twice). Streaming archive in chunks with a per-chunk checksum and an overall SHA-256, resumable by offset after a Wi-Fi drop or a screen-off, progress with speed and time left, pause and cancel. Runs in a foreground service with a Wi-Fi lock and a wake lock so it survives the screen turning off.
- **Safe on the receiving side:** everything is written to a staging area and verified first; the existing data is swapped out only at the end and kept as `*.before-restore` until the user deletes it. A failed or cancelled transfer leaves the new device exactly as it was.
- **Compatibility handshake:** both sides exchange app version, data schema, CPU architecture and Debian version. The receiver must support the sender's schema (otherwise "update the app on the new device first"); a system (rootfs) transfer needs the same architecture, otherwise only home, dotfiles and the package list are offered.
- **Edge cases:** different Android versions and user ids (files are re-owned by the new app's id on extraction); symlink and hard-link conversion by proot; very large homes (warn, allow selecting a subset); receiver low on space (refuse before starting, say how much is needed); both devices in a call, in battery saver or with Wi-Fi sleep policy (guidance screen).
- **Design:** about 8 screens to add to the design boards (choose role, pairing with code/QR, confirm with verification words, choose what to transfer, progress, interrupted/resume, done with summary, errors), phone and tablet.
- **Tests:** two real devices on one Wi-Fi (Brave Ark and OnePlus 13), plus loopback integration tests in CI with two app instances; wrong code, expired code, router that blocks device-to-device traffic, Wi-Fi dropped and resumed mid-transfer, process killed mid-transfer on either side, receiver out of space, tampered chunk (must be rejected), user cancels on either side, version mismatch.

Exit: a full migration (home, dotfiles, system) between the two test devices completes with a checksum-verified result; an interrupted transfer resumes; a deliberately tampered or wrong-code attempt is rejected; neither device loses data on cancel or failure.

## Phase 8: Post-v1 research and expansion

- Zero-copy buffer path (dmabuf / AHardwareBuffer from guest GPU client; tawc `android_wlegl` and Termux:X11 AHardwareBuffer ideas) to remove the CPU copy.
- Non-Adreno GPUs (Mali, PowerVR, Xclipse): libhybris vendor-driver route, ANGLE-over-Vulkan; probe and per-SoC support matrix.
- Per-app Android tasks / freeform windows (tawc and Tessera pattern), hybrid with the inner WM by size class; DeX and Brave Ark desktop mode polish.
- More distros (Arch, Ubuntu, Fedora) via the catalog, more desktops (LXQt, KDE Plasma for tablets), prebuilt images.
- x86/x86_64 app translation (FEX/box64), Flatpak-like app store limited by proot, root/chroot optional mode, VM backend via AVF, play-store-compatible execution model if one becomes viable.

## Cross-cutting: performance targets (to calibrate after S0)

Proposed, to be set against measured Local Desktop/Tessera baselines on the two devices: p95 frame time under the refresh budget during window drag; near-zero idle CPU (compositor sleeps when nothing changes); input-to-photon latency no worse than baseline; cold start to desktop; battery drain per hour idle and active. Targets are placeholders until S0 numbers exist.

## Key risks and mitigations

| Risk | Mitigation |
|---|---|
| Exec from app storage fails or changes on Android 15+ (targetSdk 28 trick) | S1 first; alternate execution model before building more |
| Turnip lacks support for Adreno 830 / Brave Ark GPU | S2; llvmpipe fallback; quirk table; Mesa version bump or patches |
| CPU-copy present too slow at 120 Hz | S4 numbers; damage-only copies; later zero-copy spike |
| Smithay on Android pain (xkbcommon, forks) | S3; keep own buffer module; hand-built fallback decided at the spike |
| IME/toolkit differences (GTK, Qt) | Dedicated IME test matrix in Phase 4 |
| Apps with large fixed minimum sizes on phones | Scale-to-fit/letterbox policy, per-app overrides |
| Phantom process killer / background kills | Foreground service, guided setup with a one-tap Shizuku fix or adb command, doctor checks |
| Data loss on uninstall/clear data | Prompted backups, clear warnings, home outside rootfs |
| Signing key lost or changed | Generated with user approval, backed up from day one |
| Brave Ark software unfinished / no update promise | Use OnePlus 13 as primary; treat the tablet as a second target |
| Auto-updater installs a bad or malicious APK | sha256 + pinned signing cert + HTTPS, Android's same-signature rule, downgrade refusal, tested bad-release rejection |
| Migration transfer intercepted or accepted by the wrong device | PAKE/pinned-fingerprint TLS, short-lived code, explicit confirm with verification words on both devices, sender read-only, staging then atomic swap |
| Scope creep (Wayland protocols, Xwayland) | Phase exits are measurable; extras deferred to Phase 8 |

## Verification (end to end)

- **Each phase:** run the phase exit criteria on both devices via `adb` (install, launch, capture logs/traces).
- **Rendering and pacing:** `adb shell dumpsys gfxinfo <pkg> framestats`, `dumpsys SurfaceFlinger --latency`, Perfetto trace of a window-drag session, in-guest glmark2/glxgears; compare with S0 baselines.
- **Input:** manual touch/keyboard/stylus checklist on Firefox, a GTK4 app, a Qt app, a terminal; automated InputConnection and gesture tests where possible.
- **Responsive:** unit tests for `decide`; on-device resize torture (rotate, split-screen, fold, keyboard toggle, DeX/external display) checking for stale scale or blurry frames.
- **Update safety:** CI upgrade matrix (N-1, N-2, N-3 fixtures), kill -9 during install and migration, downgrade guard, low-storage, backup/restore round trip, runtime rollback and safe mode.
- **Install flow:** wipe-and-install from scratch on each device; time and step count; recovery from interrupted download.
- **Security/licensing:** third-party notice review, exported-component audit, checksum verification tests.

## Immediate next steps after approval

1. Ask the user to approve installing the Android SDK/NDK/cargo-ndk/Gradle here and to connect the OnePlus 13 and Brave Ark over adb.
2. Run S0 baselines and S1 (proot exec) first; write results to `docs/spikes/`.
3. Decide, with the user, the S2/S3 results before starting Phase 1 code.
