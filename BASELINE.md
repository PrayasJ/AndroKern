# AndroKern Baseline

Status: draft for discussion, 2026-12-15. Built on RESEARCH.md. Feasibility calls are judgment, not tested facts.

## 1. Vision

One Android app (sideloaded / F-Droid first) that installs a Linux distro with no root and gives either:

- a **GPU-accelerated, touch-friendly desktop** that adapts live to phone, tablet, foldable and external-display layouts, or
- a **terminal session** in the same runtime.

Smoothness target: match or beat Local Desktop on Adreno. License: GPL-3.0.

## 2. Confirmed decisions

| Topic | Decision |
|---|---|
| Test hardware | Snapdragon (Adreno) phone and tablet |
| Form factors | Phone and tablet equally important |
| Layout | Responsive (continuous), not user-selected modes |
| Compositor | Our own, in Rust (fresh code, reusing ideas and GPL code where useful) |
| GPU, first | A: Turnip + Zink, CPU-copy present, Adreno only; CPU (llvmpipe) fallback elsewhere |
| GPU, later | B: libhybris / zero-copy spike for non-Adreno |
| Window model, first | Single Android surface, inner window manager |
| Sessions | Terminal session and GUI session, chosen inside the app |
| License | GPL-3.0 |
| Distribution | Sideload / F-Droid first (targetSdk 28 + jniLibs exec trick) |

## 3. Architecture

```
AndroKern APK
├─ Android shell (Kotlin/Compose): first-run setup, distro catalog, settings,
│    session list, foreground service, IME bridge, insets/rotation/fold events
├─ Runtime: bundled proot (libproot*.so in nativeLibraryDir), session manager,
│    rootfs installer (resumable, sha256-verified, data-driven catalog)
├─ Terminal session: PTY + terminal view + extra-keys row
└─ GUI session
     ├─ Compositor (Rust, Smithay 0.7, calloop)
     │    wl_shm -> AHardwareBuffer (damage-only copy), Choreographer vsync pacing,
     │    wl_touch, text-input-v3, fractional-scale, viewporter, xdg-output,
     │    wp_presentation, Xwayland
     ├─ Responsive policy: pure function decide(Env, prev) -> Layout
     ├─ Inner window manager: maximized / tiled / floating by size class
     ├─ Mesa (Turnip + Zink) bundled, vkprobe gate -> llvmpipe fallback
     └─ Guest desktop (XFCE / LXQt first; KDE later) + audio (PipeWire -> AAudio)
```

## 4. Responsive design

Inputs: host size minus system bars, density, IME inset, pointer/keyboard presence, last touch time, rotation/cutouts/fold posture.

Outputs: fractional scale, logical size, form class (compact < 600 dp, medium 600-840, expanded 840+, about 20 dp hysteresis), input mode (Touch/Pointer, by last-used device, debounced ~1 s), window mode, insets.

Rules: scale from density snapped to 1/120 and capped so logical width stays at least 360; send `preferred_scale` before configure; one coalesced configure per frame; synced resize (withhold frames until ack_configure commit); IME resizes or pans to keep the cursor visible; apps that will not shrink are scaled down with viewporter or letterboxed; manual overrides and decision logging. `decide` is pure and unit-tested with table cases.

## 5. Feasibility

**Proven elsewhere (low risk):** single-APK proot rootfs, Smithay compositor in an Android app, AHardwareBuffer presentation with damage copies, Choreographer pacing, Turnip + Zink on Adreno, vkprobe fallback, wl_touch and text-input-v3 bridges, data-driven distro catalog, external display.

**New work (medium risk):** the responsive policy engine and live resize without session restart, rotation/fold correctness, touch-first window chrome and gestures (compositor-private: edge swipes, pinch, long-press), IME behavior across GTK and Qt, inner window manager, per-app scale-to-fit, phantom-process-killer guidance, doctor/backup/tune tools, terminal session.

**Hard / uncertain (research spikes):** zero-copy buffer path, non-Adreno GPU acceleration, x86 app translation (FEX/box64), Android 14+ behavior of exec from app storage with targetSdk 28, per-device Adreno quirks (UBWC, model whitelist).

**Not feasible without root or a VM:** Docker, Snap, real systemd, kernel modules, Flatpak (limited), real Linux kernel with GPU, Play Store distribution under the current model.

## 6. Reuse plan (GPL-3.0 allows code reuse; check headers and keep attribution)

| Piece | Source | Note |
|---|---|---|
| Damage-only AHardwareBuffer copy | Local Desktop `hardware_buffer.rs` | core of the smooth path |
| Choreographer frame clock | Local Desktop `frame_clock.rs`, tawc `vsync.rs` | frame-done first, then render |
| vkprobe + Mesa env gate | Local Desktop | falls back to llvmpipe |
| Mesa Zink-without-render-node patch | Local Desktop | per-Mesa-version maintenance |
| Compositor structure, text-input bridge, placement, touch | tawc | per-file license check |
| Synced resize | android-wayland-bridge (idea) | reimplement |
| Per-app touch mode, MOZ_USE_XINPUT2 | Tessera | idea |
| Distro/desktop catalog, installer design | Andronix (MIT) | data files |
| Terminal view | Termux libraries | verify license |
| Do not copy | Local Desktop Sentry with PII, forked winit | |

## 7. Phases

0. **Spikes (early, small):** exec from app storage at targetSdk 28 on your Android versions; build Mesa Turnip + Zink; Smithay 0.7 on Android with libxkbcommon.
1. **Runtime and terminal:** proot, installer, catalog (Debian, Arch), terminal session, foreground service, phantom-process guidance.
2. **Render path:** compositor with shm -> AHardwareBuffer, pacing, vkprobe gate, one XFCE session smooth on Adreno phone and tablet.
3. **Input and responsive core:** wl_touch + gestures, text-input-v3, fractional scale, `decide` function, synced resize, rotation and fold.
4. **Window manager and polish:** tiling/floating, scale-to-fit, external display, audio, doctor/backup.
5. **Research:** zero-copy path, non-Adreno, per-app Android tasks, FEX/box64.

## 8. Main risks

- Non-Adreno devices run on the CPU at launch.
- Android 14+ restrictions on exec / low targetSdk; no Play Store.
- CPU-copy present costs battery and bandwidth at high resolutions and refresh rates.
- Mesa patch and per-device quirk maintenance (UBWC, whitelists).
- IME and touch behavior differ between toolkits.
- Apps with large fixed minimum sizes on phones.
- Proot ptrace overhead and phantom process killer.
- Smithay on Android (xkbcommon, forks).
- GPL obligations for bundled components (PRoot GPL-2.0+, talloc LGPL-3.0, Mesa MIT, Xwayland MIT).

## 9. Open questions

1. Smithay 0.7 vs hand-built `wayland-server` (AWB approach)? Current lean: Smithay.
2. Distros and desktops at launch: Debian + Arch with XFCE/LXQt? KDE later?
3. Minimum Android version and exact test devices (SoC, Android version)?
4. Audio, clipboard, file sharing with Android storage in v1 or later?
5. Telemetry: none (recommended).

## 10. Decisions added after discussion (supersede section 9 where they conflict)

| Topic | Decision |
|---|---|
| Compositor | Smithay 0.7, spike first; own buffer/render/presentation module; fall back to hand-built `wayland-server` only if the spike fails |
| v1 distro / desktop | Debian only, XFCE only (Arch, LXQt, KDE later) |
| v1 extras | Audio (PipeWire to AAudio), clipboard sharing, Android file access |
| Minimum Android | 13+ (AHardwareBuffer and modern Choreographer APIs assumed, no legacy fallbacks) |
| Telemetry | None |

Still open: exact test devices (SoC, Android version); spike results.

Consequences: the catalog and installer start with a single entry (Debian) but stay data-driven; Xwayland is needed in v1 (X11 apps and clipboard bridging); clipboard goes through Smithay's data-device plus an Android clipboard bridge; file access needs a bind of Android shared storage into proot with scoped-storage handling on Android 13+.

## 11. Update-safe design (requirement)

Goal: an app update never breaks a working install and never loses user data; a failed update can be rolled back.

**Principles**

1. **Separate code from data.** App code, bundled runtime and our GPU stack are replaceable; user data is never touched by an update.
2. **Three layers on disk**
   - `runtime/<version>/`: proot, loaders, our Mesa/Turnip build, guest helper scripts. Unpacked from the APK, versioned, switched by an atomic symlink (`current`), previous version kept for rollback.
   - `rootfs/`: the distro (Debian). Owned by the user and apt. App updates never rewrite it.
   - `home/` (and a `data/` area): the user's files, **kept outside the rootfs tree and bind-mounted into the guest**, so the rootfs can be repaired or reset without losing data.
3. **Our code in the guest lives outside the distro's paths** (for example `/opt/androkern/<version>` bound from `runtime/`), so `apt upgrade` cannot break our Mesa and an app update cannot leave stale scripts behind. The guest-facing contract (env vars, socket paths, script names) is small and versioned.
4. **Never hardcode app install paths** inside the rootfs or in config. The native library directory can change across updates, so resolve proot and loader paths at every launch.
5. **Schema-versioned state.** Config and session metadata carry a schema version. Migrations are forward-only, idempotent and resumable (record progress, safe to rerun after a crash), run before the session starts, and back up the state file first. A downgrade guard refuses to start an older build on newer data and says so.
6. **Atomic writes everywhere:** write temp file, fsync, rename. Installer and migrations use a journal so a kill mid-way (Android can kill the app at any time, and updates kill it) leaves either the old or the new state, never a half state.
7. **Safe-mode fallback.** After an update, a health check runs (`doctor`: runtime layer present, Vulkan probe, compositor starts). On failure or a crash loop the app rolls back to the previous runtime layer, or falls back to llvmpipe, instead of a black screen. A terminal session always remains available as a recovery path.
8. **Backups are first-class.** Export and import of `home/` (and optionally rootfs) to a user-chosen location (Storage Access Framework), with checksums and optional compression; automatic backup prompt before any migration that touches data. Uninstalling or clearing app data deletes private storage, so the app tells users this and offers an export. Android cloud backup is not relied on for GB-sized data.
9. **Graceful shutdown.** App updates kill running processes. Sessions are stopped cleanly when possible (SIGTERM guest, flush, sync), and the installer verifies free space before updating or downloading.
10. **Guest updates are separate from app updates.** The user updates Debian with apt on their own schedule; the app only checks a compatibility range ("this runtime supports guest profile versions X to Y") and warns, never forces.
11. **Signing key and package identity are permanent.** The same applicationId and signing key must be used for every release, or Android refuses the update and users would have to uninstall (which loses data). Version codes only increase. The key is backed up securely from day one.
12. **Update tests in CI:** upgrade from each of the last N versions with a fixture rootfs and home, kill the process mid-migration, and verify data and launch.

**Honest limits**

- There are no cheap filesystem snapshots (no overlayfs/btrfs without root, and proot's `--link2symlink` complicates hardlink-based schemes). Rootfs rollback is therefore a tar-based backup, which is slow for several GB; the design avoids needing it by never modifying the rootfs during an app update.
- Android can still lose data if the user uninstalls or clears app data; only backups protect against that.

## 12. Test devices (summary)

OnePlus 13 (Snapdragon 8 Elite, Adreno 830, Android 15) and Brave Ark tablet (Snapdragon 8s Gen 3, Android 15, desktop mode). Spike 0 must verify Turnip on both GPUs.

## 13. Data and update-channel decisions

| Topic | Decision |
|---|---|
| Data location | App-private storage (rootfs/, home/, runtime/), fast and unaffected by scoped-storage limits |
| Backups | Prompted: export to a user-chosen folder before migrations and periodically; no background scheduler in v1 |
| Distribution during development | Sideload APKs (adb) |
| Later distribution | F-Droid-style repo (self-hosted) or GitHub releases, same applicationId and one permanent signing key from the first release |

## 14. Spike S1 outcome (supersedes the targetSdk 28 assumptions in sections 2 and 8)

proot from `nativeLibraryDir` works at targetSdk 36 on the Brave Ark (Android 16), including apt/dpkg and an update-install that preserved the rootfs. Therefore: target the current SDK from the start; distribution is no longer technically limited to sideload/F-Droid (Play Store policy still unverified); the runtime launcher must resolve the native library directory at every launch because it changes with each update. See `docs/spikes/S1-exec-proot.md`.

## 15. Auto-update via GitHub Releases (future, Phase 7b)

Release assets are the update source (signed APK, sha256, manifest). The updater verifies hash and pinned signing cert, refuses downgrades, installs through PackageInstaller, and plugs into the update-safe design (backup prompt before migrations, graceful session stop, `doctor` + safe-mode rollback). A `github` build flavor has the updater; an `fdroid` flavor does not. See PLAN.md Phase 7b.

## 16. Account and shell setup

First run: username + password (set via `chpasswd` in the guest, never stored or logged), shell choice with zsh default, Oh My Zsh + common plugins, optional Powerlevel10k wizard with bundled Nerd Font. User dotfiles are never overwritten by updates (see PLAN.md Phase 2 and section 11).

## 17. Terminal-first, GUI as an add-on

Base install = terminal only; the desktop (XFCE, Xwayland, fonts, audio, GPU stack activation) is a separate optional add-on step with its own catalog entry, size checks, journaled install and removal that never touches `home/`. See PLAN.md Phases 2 and 3.

## 18. Spike S2 outcome

GPU path A is confirmed on the Brave Ark: Turnip (KGSL) gives Vulkan 1.4 and Zink gives OpenGL 4.6 / GLES 3.2 in the proot guest; Wayland needs Local Desktop's kopper patch; present is CPU-copy. See `docs/spikes/S2-gpu-turnip-zink.md`. The GUI add-on package list and the Mesa build recipe (`runtime/mesa/`) come from this spike.

## 19. Spike S3 outcome

Smithay 0.7 is confirmed as the compositor foundation (patch: `libEGL.so` fallback; static libxkbcommon). The end-to-end render path works on the Brave Ark; frame pacing of the guest client (30 FPS), 144 Hz output, input and idle behavior are the next items (S4 and Phase 3/4). See `docs/spikes/S3-smithay-android.md`.

## 20. Spike S4 outcome

CPU-copy present is sufficient for v1 (60 FPS full screen at 60 Hz; 100 to 120 FPS at 120 Hz with touch on the Brave Ark). Needs Choreographer pacing, idle sleep and an explicit high-refresh request. proot slows file-heavy work a lot but not compute. See `docs/spikes/S4-frame-path-and-proot-overhead.md`.
