# AndroKern Research: GPU-Accelerated Linux GUI on Android

Date: 2026-12-15

## 1. Project goals

- GPU-accelerated Linux desktop/GUI on Android
- Touchscreen support (real touch, not only pointer emulation)
- Simple setup, **single application** (no Termux + Termux:X11 + helper apps)
- Support for tablet and phone (Android) layouts
- Smooth: the smoothest thing seen so far is Local Desktop

## 2. How to read this document

Evidence quality varies. Sources are project READMEs/sites (self-descriptions), search snippets and forum/user benchmarks. Nothing here was independently benchmarked. Items marked **(unverified)** need checking before they drive design decisions. See section 10 for gaps.

## 3. Key finding: Local Desktop is open source

Contrary to the initial assumption, Local Desktop is **GPL-3.0** and actively developed (about 1.7k stars, 90 forks, 238 commits, 38 open issues; an issue was opened 2026-12-15). Source: https://github.com/localdesktop/localdesktop.github.io (the repo holds both app and site). Site: https://localdesktop.github.io/

### Architecture (from its developer docs)

- Android app, arm64 only, Android 7+, no root, single APK.
- Installs Arch Linux ARM + Xfce into private app storage.
- **proot** (ptrace-based path/syscall rewriting), not chroot. Chroot support was requested and marked "Out of scope" (issue #174).
- Own **Wayland compositor in Rust using Smithay**, running inside an Android native activity (winit event loop), listening on `/tmp/wayland-0`.
- Xfce starts as a Wayland client and launches **labwc** as a nested compositor that connects to that socket. Xwayland is available for X11 apps.
- Audio: PipeWire on the Android side with an AAudio sink.

### Rendering path (why it feels smooth)

- Frames arrive from labwc as `wl_shm` (CPU shared memory).
- The compositor copies only damaged rows into **AHardwareBuffers**; the GPU samples them.
- Fallback without AHardwareBuffer (Android 7 and older): Smithay texture upload.
- Presentation is paced by **AChoreographer** vsync.
- Compositor sleeps when nothing changes (battery/CPU friendly).

### GPU acceleration

- Ships its own **Mesa build: Turnip (Vulkan, KGSL backend) + Zink (OpenGL over Vulkan)**.
- Android only exposes Qualcomm's `/dev/kgsl-3d0`; DRM nodes are not usable, hence the KGSL backend.
- **Requires Qualcomm Adreno 6xx or newer.** Other GPUs fall back to llvmpipe (CPU) automatically via a `vkprobe` check.
- Note: one search-engine summary claimed Local Desktop does not use Turnip; the developer docs say it does. Trust the docs.

### Touch / input

- Touch is converted to pointer events: tap = click, slide = scroll, long press = right click / drag.
- Android keyboard opens on text-field focus. Physical keyboards via winit. Alt+Tab / Meta need an optional accessibility service.
- External display via Android Presentation API: desktop goes to the monitor, phone becomes a trackpad (1-finger move, tap = left click, 2-finger tap = right click, 3-finger tap = middle click, 2-finger scroll, long-press drag).

### Tablet / DeX / multi-window

- No dedicated tablet or DeX mode; no multi-window support documented. One Xfce/labwc session = one desktop.
- Samsung DeX may take over HDMI; docs suggest disabling auto-start.

### Known issues (open)

- Phantom process killer on Android 12+ (#295 asks for a wiki entry on reversing the fix).
- Display tiny / 720p in a corner (#376, #218), scale changes on rotation (#279), cursor too large (#278).
- Bluetooth keyboard only partially supported (#293), QWERTZ layout (#313).
- Apps not opening / paste failing (#359), install problems (#304, #298, #292, #342).
- Dual-screen device screen switching (#378). Gamepad support planned (#213).

## 4. Termux + Termux:X11

Source: https://github.com/termux/termux-x11 (README read; GPU internals NOT read, see gaps).

- Termux:X11 is a full X server built with the Android NDK. Needs Android 7+. Two parts: Android APK + Termux package `termux-x11-nightly`. Latest nightly seen: 20261213.
- `sharedUid` APK variant avoids background throttling but only works with GitHub-installed Termux (not F-Droid/Play).
- Launch options: `-legacy-drawing`, `-force-bgra`, `-dpi`, `-tag <tag>` (separate Android window per display), `-xstartup`.
- Input modes: touchpad emulation and simulated touchscreen (single tap = left click, long tap = hold button; 2-finger tap = right click, 3-finger = middle, 2-finger swipe = scroll, 3-finger swipe down = extra keys bar). Back button toggles the on-screen keyboard.
- proot: `--shared-tmp` or `TMPDIR`. chroot: needs root, `XKB_CONFIG_ROOT`, `setenforce 0`, launch via `app_process`.
- Open issues of note: #841 DRI3 `xcb_dri3_buffers_from_pixmap` not working; #940 stylus button remap; #1212 external mouse pointer frozen after update.

### GPU options in the Termux ecosystem (from community sources / search, mostly unverified)

| Option | Notes |
|---|---|
| Turnip + Zink (Adreno 6xx/7xx) | Fastest. A DRI3 patch for Termux:X11 reportedly gave 2.5x to 5x over virgl / non-DRI3 in user glmark2 runs (Galaxy S23 Ultra: Turnip+DRI3 479, virgl 119, Zink+Turnip without DRI3 102). |
| VirGL (virgl_test_server_android) | Fallback; roughly 20 fps WebGL Aquarium in one proot Debian test. Broken on Mali per one guide. |
| ANGLE/Vulkan route | Mentioned for Mali; slower. |
| llvmpipe | CPU only; not fast enough. |
| Known breakage | Mesa issues report Zink-on-Android-Vulkan broke after "kopper" changes (kopper requests X11 WSI); "could not create texture from pixmap" on Termux:X11 (mesa #8460, #9903). |

Setup burden: multiple apps, CLI steps, version drift between Termux packages and Mesa. That is the opposite of "single application, simple setup."

## 5. Other open-source projects

### Tessera (https://github.com/daryan044/tessera-linux), GPL-3.0, v0.8.0 alpha

- Android (Compose) app; Debian 13 under PRoot (no root) or chroot (root); Droidspaces experimental.
- Each app gets its **own X server (a Termux:X11 fork)** and its own Android window + Recents card; pin to home screen.
- Desktop mode with xfwm4 (move, snap, dock, Start menu).
- GPU: own Mesa build, Turnip + Zink on Adreno; frames via shared memory. Claim: glxgears about 240 fps on Adreno 740.
- **Touch is first-class**: scroll and pinch in Firefox with fingers; per-app touchpad/mouse mode; phone-as-trackpad; game controls.
- Tested on Xiaomi 13 Ultra and Galaxy S26 Ultra (Android 16). Several 0.8.0 features "built and unit-tested, not yet confirmed on a phone."
- Not on Google Play (targets Android 9 API level deliberately). Stars: 441. Adreno-centric. Tablet: no formal claim (only a thank-you to a Pixel Tablet user).

### tawc, Tess's Android Wayland Compositor (https://github.com/wmww/tawc), GPL-3.0 / MIT

- `tawcroot` (single-process PRoot-like chroot emulator) + Smithay compositor + **libhybris fork** so glibc programs load Android's own graphics drivers (works on non-Adreno in principle).
- XWayland included. Linux apps pinned to the home screen and shown in the app switcher.
- Limits: **no desktop GL**, not optimized for games, arm64 only, Android 10+, tawcroot can be escaped (no sandboxing), Android 12+ phantom process killer (about 32 processes), Android 14+ child-process restriction needs disabling. Touch not documented. 324 stars. Self-description: "Perf is better than alternatives, but not native."

### android-wayland-bridge (https://github.com/JoolsHattey/android-wayland-bridge), MIT

- Rust Wayland compositor in an Android app, composites with Vulkan (CPU fallback).
- Chroot mode (root): dmabuf + explicit sync, Mesa Vulkan/GL. VM mode (no root): AVF + waypipe over vsock, llvmpipe only.
- Each Linux toplevel = its own Android desktop window (stub apps per Linux app); fractional scaling; IME via text-input-v3.
- 0 stars, 55 commits, one tested device (Googlebook 14), claims 90 fps on weston-simple-egl. Comparison table vs Android's Linux Terminal is the author's own.
- Limits: chroot needs root; VM mode software only; about 620 MB VM image; needs adb permission grant.

### WayLandIE (https://github.com/Haidarthamer/WayLandIE)

- Display target for gaming: Linux Wayland client -> dmabuf metadata -> bridge socket -> Android SurfaceControl / Vulkan presenter; AdrenoTools-loaded Turnip/DXVK. Experimental, 5 commits, 0 stars, license unverified. Useful mainly as a reference for the dmabuf-to-SurfaceControl idea.

### Others seen in search results (not investigated)

AptDesk (VNC to browser, VirGL), Ternux (Termux + PRoot Debian + Xfce, Zink/Turnip or VirGL), LinuxDroid (Ubuntu 24.04 KDE/XFCE, vendor Vulkan), OpenVM (rootless PRoot, experimental Smithay compositor, Turnip DRI3 patch), A1 Launcher (own Wayland compositor, each window an Android task). Maturity unknown.

## 6. Android's official Linux Terminal (AVF)

- Debian VM via the Android Virtualization Framework (crosvm/KVM/pKVM); "Show" button starts a Wayland desktop (Weston per secondary reports).
- GPU: secondary sources claim VirGL; low-quality sites mostly repeat each other.
- Availability: described as Pixel-centric and experimental; one report says AVF is mandatory on new Android 16+ devices **(unverified)**.
- The official AOSP AVF docs (source.android.com/docs/core/virtualization, /architecture, /microdroid) say nothing about GPU, Wayland, touch, desktop mode or device lists. Crosvm's documented virtual device list has no GPU or input device. Microdroid explicitly lacks "Graphics/UI."
- **Conclusion: cannot be relied on for GPU/touch claims. A VM approach is a possible future backend, not the foundation.**

## 7. Andronix

Sources: https://andronix.app/ , https://github.com/AndronixApp , https://github.com/AndronixApp/AndronixOrigin

### What it is

Distro/desktop installer for Android built on Termux + proot. Two entry points: a Google Play app (pick distro, desktop, username, password) and a Termux one-liner `curl -fsSL https://dl.andronix.app/get.sh ... && sh get.sh install debian --de xfce`. How the Play app maps to Termux is not confirmed.

### Design worth copying

- Installer is a **Go binary per CPU** (built with `GOOS=android`), sha256-verified downloads, **resumable by rerunning**.
- Rootfs tarballs on `dl.andronix.app` (built by `ci/build-rootfs.sh`), fallback to the distro's official Docker image.
- **Distros and desktops are plain `KEY=value` data files** (`distros/*.conf`, `desktops/*.conf`, `mods/packs/*.conf`), so adding one needs no code.
- Commands: install, start, desktop, update, backup/restore, pack add (python/node/java/go/db), tune (light/balanced), doctor, report, remove, telemetry on/off.

### Catalog

- Distros (9): Debian 13, Ubuntu 26.04 LTS, Ubuntu 24.04 LTS, Kali rolling, Fedora 44 (arm64/x86_64), Arch Linux ARM, Manjaro ARM (arm64/x86_64), Alpine 3.24, Void.
- Desktops: XFCE (recommended), LXQt, MATE, none. KDE Plasma only on Debian, Ubuntu 26.04 and Kali (needs 4 GB RAM). Window managers retired. Firefox included in every desktop install.
- Requirements: Android 7+ (Play build 11+), CLI 2 GB RAM, desktop 3 GB+, KDE 4 GB+; storage about 0.5 GB CLI, 1.5 to 2 GB desktop, about 3 GB KDE. Kernels older than 4.8: desktops stay black.

### Display, GPU, touch

- Display: Termux:X11 primary, VNC supported. XSDL not mentioned.
- GPU: the project's own README / limitations list says **no GPU acceleration** (no Snap, Flatpak, Docker either). A site testimonial mentions HW acceleration on a Snapdragon 8 Gen 5; conflicts with docs, unproven. An aggregator summary said the app has an experimental GPU toggle; that was not confirmed on primary sources.
- Tablet: two-pane home, desktop sized to fit, foldable posture (marketing). Touch inside the desktop is not documented in what was read.

### License, cost

- Installer (andronix) and AndronixOrigin (scripts, distro/desktop data): **MIT**. Docs site MIT; AndroNix-Web Apache-2.0.
- The **Android app is not in the public repos** (effectively closed source, license unstated).
- All 9 distros and all desktops are free. Modded OS (prebuilt styled images): $4.49 pass for all five editions or $2.99 each. Premium price not retrieved.
- Telemetry on by default (anonymous install events; opt-out `andronix telemetry off`).

## 8. Comparison

| Project | License | Setup | GPU path | Touch | Windows / layouts | Maturity |
|---|---|---|---|---|---|---|
| Local Desktop | GPL-3.0 | Single APK | Turnip+Zink (KGSL), Adreno 6xx+; AHardwareBuffer present | Pointer emulation + trackpad on external display | Single desktop; no tablet mode | 1.7k stars, active |
| Tessera | GPL-3.0 | Single APK (not on Play) | Turnip+Zink, shared-memory frames | Real touch (scroll, pinch) | Per-app windows + desktop mode | 441 stars, alpha |
| tawc | GPL-3.0/MIT | APK | libhybris to Android drivers (no desktop GL) | Undocumented | App switcher integration | 324 stars |
| android-wayland-bridge | MIT | APK (+ root or AVF) | Vulkan compositor; dmabuf (root) / llvmpipe (VM) | Not explicit | Per-window Android windows | 0 stars, 1 device |
| Termux + Termux:X11 | GPL (Termux), see repo | Multi-app + CLI | Turnip+Zink+DRI3 / VirGL / llvmpipe | Touchpad / touchscreen modes | X windows, `-tag` | Mature, fragile GPU stack |
| Andronix | App closed; installer MIT | App + Termux + Termux:X11 | None documented | Undocumented | Fit-to-screen | Established, no GPU |
| Android Linux Terminal | AOSP | Built in (limited devices) | VirGL claimed (unverified) | Unconfirmed | Weston | Experimental |

## 9. Implications for AndroKern

### Gap in the market

Nobody combines: single APK + GPU-accelerated smooth rendering + real touch + per-app windows + phone/tablet layout awareness + simple multi-distro catalog. Pieces exist separately.

### Proposed stack (for discussion)

1. **Rendering/compositor core: Local Desktop's design** (Smithay compositor in a native activity, AHardwareBuffer presentation, AChoreographer vsync pacing, damage-only copies). GPL-3.0: forking requires AndroKern to be GPL-compatible.
2. **Window model and touch: borrow from Tessera** (per-app Android windows, real touch gestures: scroll, pinch, touch-hold right-click) and android-wayland-bridge (one Android window per Wayland toplevel).
3. **Setup layer: Andronix-style catalog** (MIT): data-driven distro/desktop configs, resumable checksum-verified rootfs download, doctor/backup/tune. Start with Debian/Ubuntu, then Arch and Fedora; XFCE/LXQt first, KDE Plasma for tablet use.
4. **Layout layer (new work):** phone shell for narrow windows, windowed desktop for tablet/DeX; switch on Android window size classes. No existing project has this.
5. **GPU strategy:** Turnip+Zink via KGSL for Adreno (proven by Local Desktop/Tessera). Non-Adreno (Mali, PowerVR, Xclipse) is the open problem: candidates are tawc's libhybris approach, ANGLE-over-Vulkan, or accept llvmpipe at launch. Treat as a later research spike.

### Key risks

- Non-Adreno devices stay on CPU rendering (large share of Android devices).
- proot ptrace overhead is the performance ceiling; chroot needs root (rejected upstream as out of scope).
- Android 12+ phantom process killer; Android 14+ child-process restrictions.
- `wl_shm` -> AHardwareBuffer copies still cost CPU; true zero-copy needs dmabuf/GPU client buffers (WayLandIE, android-wayland-bridge chroot mode explore this).
- Mesa/kopper regressions and per-device driver quirks.
- GPL licensing of any forked code; distro/package licenses and telemetry/privacy choices.
- Distribution: Play Store targets (Tessera deliberately targets API 9 to avoid exec restrictions) vs. sideload/F-Droid.

### Open product questions

- Which licensing and distribution channel (GPL, Play vs F-Droid vs sideload)?
- Fork Local Desktop vs. build a compositor from scratch with Smithay?
- Minimum target: Adreno-only first, or require a fallback from day one?
- Root-optional chroot mode later?
- Paid features (Andronix sells prebuilt images) or fully free?

## 10. Gaps / things not verified

- Termux:X11 GPU internals (DRI3, AHardwareBuffer, KGSL, virgl) came from search snippets and community posts, not source; `lorie/src/main` and issue #841 were not read.
- Android Linux Terminal GPU/touch/device claims are unverified; check AOSP Terminal app source and Pixel/Android release notes.
- Last-commit dates for tawc, Tessera, android-wayland-bridge, WayLandIE were not visible.
- Andronix docs site, Premium pricing, in-app install docs and how the Play app maps onto Termux were not fetched.
- Whether any project does true touch inside a full desktop session beyond pointer emulation is only confirmed for Tessera (README text).
- All performance numbers are user-posted, not controlled benchmarks; not reproduced.
- Reports were produced by subagents reading web pages; one (Tessera) had a truncated page tail partly summarised by a model, so details like "no shared-buffer path" and the KGSL mention are lower confidence.

## 11. Sources

- Local Desktop: https://localdesktop.github.io/ , https://github.com/localdesktop/localdesktop.github.io , https://itsfoss.com/local-desktop/
- Tessera: https://github.com/daryan044/tessera-linux
- tawc: https://github.com/wmww/tawc
- android-wayland-bridge: https://github.com/JoolsHattey/android-wayland-bridge
- WayLandIE: https://github.com/Haidarthamer/WayLandIE
- Termux:X11: https://github.com/termux/termux-x11
- Turnip/DRI3 benchmark thread: https://red.bismuth.it/r/termux/comments/16dfdsw/proot_only_dri3_patch_freedreno_turnip_driver
- Mesa issues: https://gitlab.freedesktop.org/mesa/mesa/-/issues/8460 , https://gitlab.freedesktop.org/mesa/mesa/-/issues/9903
- Android AVF docs: https://source.android.com/docs/core/virtualization
- Andronix: https://andronix.app/ , https://github.com/AndronixApp , https://github.com/AndronixApp/AndronixOrigin , https://andronix.app/compare , https://andronix.app/blog/android-linux-terminal-vs-termux , https://play.google.com/store/apps/details?id=studio.com.techriz.andronix

---

# Part 2: Code-level study and design decisions (added 2026-12-15)

Method: three read-only passes. Repos were shallow-cloned into separate scratch directories and read; nothing was built or run. Reports were produced by subagents, so file/line references and claims are theirs and unverified by the main session. Performance claims are the authors' own.

## 12. Code study: Android + Rust compositors

### 12.1 Local Desktop (LD), commit Dec 2026

- **Wiring:** pure-Rust NativeActivity (`android_main` in `src/android/main.rs`), winit 0.30 with a vendored, patched winit and smithay 0.5 under `patches/`. No Gradle or cargo-ndk: a custom `cargo apk` tool in `apk/` builds and signs the APK. Java glue (accessibility keyboard service, clipboard, settings, wireless display) is in a committed `classes.dex`. `extractNativeLibs=true` so executables run from the native lib dir.
- **Compositor:** single-toplevel (`get_surface()`), GlesRenderer, winit loop with `ControlFlow::Wait` (no calloop), wayland-watcher thread posts `WaylandReady`. Presentation via `AChoreographer` (`frame_clock.rs`): dlopen, one vsync request at a time, timer fallback if a callback is lost for over 250 ms.
- **Buffers:** wl_shm only, no linux-dmabuf (guest labwc uses the pixman renderer). `hardware_buffer.rs` (415 lines) is the key idea: each shm surface gets an AHardwareBuffer (RGBA8, CPU-write + GPU-sample) bound as an EGLImage; only damaged rows are memcpy'd, damage merged, unlock/read fences tracked per slot. Avoids `glTexSubImage2D` re-tiling cost on Adreno.
- **GPU in the guest is NOT zero-copy:** Mesa is patched so Zink presents through wl_shm (`MESA_VK_WSI_DEBUG=sw`, `LIBGL_KOPPER_DRI2=1`, patch `0001-egl-wayland-zink-kopper-without-render-node.patch`). Frames are rendered on the GPU, then copied by the CPU.
- **Mesa/Turnip shipping:** `assets/guest-mesa.tar.xz`, built in Docker (`patches/build-mesa`), unpacked to `/opt/localdesktop-mesa` only if `/dev/kgsl-3d0` is openable. `vkprobe.c` enumerates Vulkan devices with `VK_DRIVER_FILES` pointing at the freedreno ICD; pass = Zink, fail = llvmpipe. Opt-out `LOCALDESKTOP_GPU=0`.
- **Input:** touch becomes `wl_pointer` only (state machine: Undecided/LongPress/Scroll/Drag/Move; two-finger scroll; long press = right click). No `wl_touch`. No text-input protocol server: IME is Squeekboard in the guest, or `PhoneKeyboard.java` (InputConnection overlay) whose inset resizes the desktop.
- **Resize:** `configChanges=...screenSize|orientation`, `adjustResize`; `resize_desktop` sets output mode to window size minus keyboard inset, **scale fixed at 1**, sends xdg configure and writes geometry to a file watched by an in-guest wlr-randr script. Comment: AConfiguration density is wrong on first launch. No rotation transform handling found.
- **Proot:** Rust rewrite in `proot/{tracer,loader}` built as `libproot*.so`; flags `-r --link2symlink --sysvipc --kill-on-exit`, many binds, `/proc` shims, `env -i`. Guest Arch Linux ARM via an 8-stage idempotent installer (`setup.rs`, 1540 lines) with a WebView progress page.
- **Quality:** about 5.7k lines compositor Rust + 1.5k setup; about 17 tests; repo bloated (gh-pages sites, vendored trees, prebuilt PipeWire blobs). Sentry telemetry with `send_default_pii: true` (do not copy).
- **Reusable ideas:** `frame_clock.rs`, `hardware_buffer.rs`, wayland-watcher thread, vkprobe gate, Mesa patch idea. **Risky:** forked winit/smithay 0.5, trackpad-only input.

### 12.2 tawc (wmww/tawc), commit Dec 2026 - closest fit for a phone

- **Wiring:** Kotlin + Gradle app (`me.phie.tawc`); Rust `compositor/` crate (about 13.5k lines, cdylib) built by Gradle tasks running `cargo ndk` (toolchain 1.93.0, NDK 27.2). JNI in `lib.rs`/`NativeBridge.kt`. **Smithay 0.7 fork** (`wmww/smithay`, branch `tawc-patches`) adds an external AHB buffer hook. Compositor is a bound `CompositorService` (socket-activated on first client connect, idle stop) separate from a foreground `SessionService`.
- **Loop:** calloop (`event_loop.rs`, 1.7k lines): Wayland fd, listener, touch/text-input/state channels, surface events, vsync ticks, 250 ms housekeeping. `TawcState` single state type, `DesktopRegistry`, a `Space<Window>` per Android host.
- **Buffers:** no linux-dmabuf. GPU clients use **libhybris + custom `android_wlegl` protocol**: client allocates gralloc buffers, compositor rebuilds them with `AHardwareBuffer_createFromHandle`, imports as EGLImage/GL textures. This is real buffer sharing (zero-copy). wl_shm goes through smithay's import; shm surfaces are tinted magenta on purpose to flag clients that fell back. gfxstream bridge experimental.
- **GPU:** production path is the stock Android driver loaded in the glibc guest through libhybris (forked `wmww/libhybris`) with a custom Vulkan WSI layer. Mesa-Zink on libhybris is an option. Turnip appears only in comparison notes. No vkprobe equivalent. Backend is a global setting with per-launcher-entry override.
- **Presentation:** process-lifetime thread with ALooper + `AChoreographer_postFrameCallback64`, armed on demand; sends `wl_surface.frame` done first, then renders (worth about 3 fps in Firefox); `wp_presentation` feedback from vsync timestamp; verified at 120 Hz for several clients.
- **Input:** real `wl_touch` multitouch, pointer emulation modes None/Hover/Full (global or per launcher entry); hit-testing through the placement transform and input regions. `zwp_text_input_v3` (970 lines) bridged to `TawcInputConnection` (preedit/commit/delete; standalone deletes converted to Backspace because terminals crash on `delete_surrounding_text`). libxkbcommon plus bundled xkb assets.
- **Scale/resize:** fractional scale 0.5-4x in 0.25 steps, wp_viewporter, xdg-output. Windows too large are scaled to fit and centered (`placement.rs`). Insets applied as view padding (system bars, cutout, IME max'd); surface resizes; per-host `surfaceChanged` leads to configure. Output mode advertised provisionally before a host exists so SDL/Xwayland do not fail (side effect: wl-clipboard can die).
- **Window model:** one Android task per Wayland toplevel (`documentLaunchMode=intoExisting`, empty taskAffinity, `tawc://activity/<uuid>`); Rust policy `assign_toplevel_to_host` spawns Activities by reverse JNI; dialogs share the parent's host with a scrim; only the foreground host renders.
- **Rootfs:** two methods: vendored Termux `libproot.so`, and its own C `libtawcroot.so` (about 18k lines, seccomp + SIGSYS single-process chroot emulation, "escapable"). Both shipped as jniLibs. Root chroot also supported.
- **Quality:** about 7k lines of notes (`notes/*.md`, `AGENTS.md`), about 200 integration tests (on-device suite), no compositor unit tests. Known issues: Firefox / GTK 4.18 AHB quirks, popups not re-constrained on placement change.
- **Risks:** tied to Qualcomm/Adreno + libhybris + glibc guests; depends on forked smithay, libhybris, Mesa, Xwayland; several parts experimental.
- **License note:** earlier README read said code outside `deps/` is MIT, with vendored GPLv3 termux-shared extra-keys making the whole project GPLv3. **Verify per-file headers before reusing any compositor code.**

### 12.3 android-wayland-bridge (AWB), JoolsHattey, Oct 2026

- Targets x86_64 Android desktop (Googlebook, Intel Arc, Android 17, minSdk 35), needs root for chroot mode; VM mode uses waypipe + software rendering. Not a phone project.
- Hand-built on `wayland-server` 0.31 (pure-Rust backend), **not Smithay**, partly because Smithay's xkbcommon dependency was a problem on Android (ships a precompiled US keymap). Plain poll() thread; `catch_unwind` per handler so a bad client does not kill the app.
- wl_shm copied once on commit with damage tracking (last 8 commits); `zwp_linux_dmabuf_v1` v4 import into Vulkan; explicit sync (`wp_linux_drm_syncobj`); Vulkan swapchain per window; pacing via `VK_GOOGLE_display_timing`; `wp_presentation` v2. A "direct mode" hands a single dmabuf to SurfaceFlinger with no blit but depends on minigbm private handle layout (fragile).
- **Synced resize** (most notable idea): compositor sends configure, withholds frames until `ack_configure` commit (100 ms timeout), then applies content and bounds in one SurfaceFlinger transaction.
- Input: `wl_pointer` only (no `wl_touch`), wl_seat v8 scroll with value120, kinetic touchpad scroll, relative pointer + pointer constraints via Android pointer capture. Text-input-v3 bridged but untested with real Gboard commits.
- One `ToplevelActivity` per toplevel (freeform window), stub APKs generated at runtime for launcher icons (`StubMaker.kt`). Known gaps: maximise/fullscreen ignored, popups cannot leave the window, clipboard text-only.
- About 16k lines, 4 tests; prototype quality, honest design doc.
- Reusable ideas: synced resize, shm damage design, per-handler `catch_unwind`, display-timing pacing.

### 12.4 Termux:X11 + Tessera (code level)

- **Exec constraint:** Tessera sets `targetSdk = 28` (`app/build.gradle.kts:41`) because from API 29 SELinux forbids `exec()` from the app data dir ("blocks Play Store, not F-Droid"). proot, `libproot-loader*.so` are packaged as `lib*.so` in jniLibs with `useLegacyPackaging = true` so they land in `nativeLibraryDir`. Android 14+ behavior with targetSdk 28 was not determined.
- **proot flags:** `--link2symlink` (SELinux blocks hard links), `--change-id=uid:gid` (seccomp rejects `setuid()`), binds for /dev /proc /sys /tmp /dev/shm.
- **GPU:** Tessera is not zero-copy: Mesa 26.2.4 Turnip + Zink, `MESA_VK_WSI_DEBUG=sw,noshm`, `LIBGL_KOPPER_DRI2=1`, `LIBGL_DRI3_DISABLE=1` (DRI3 hangs waiting on a fence the server never signals). Three Mesa patches: one-copy software presents, cached readback (Adreno KGSL returned stale cache lines), MSAA first-frame crash fix. Quirks: `TU_DEBUG=noubwc` (UBWC caused black blocks in Chromium apps), Adreno model whitelist (Adreno 710 shows a black window).
- **Upstream Termux:X11 does have a zero-copy design** (`InitOutput.c:1290-1380`: AHardwareBuffer over a socket, modifiers 1255-1257 and 1274; `buffer.c:433-441` EGLImage), plus a cursor drawn as a separate `ASurfaceControl` layer. The matching Mesa client side was not located; guests would need a patched Mesa (inference).
- **Touch/stylus (upstream `TouchInputHandler.java`, 1291 lines):** modes TRACKPAD / SIMULATED_TOUCH / TOUCH, pointer capture, `StylusListener` (pressure, tilt, eraser), `DexListener`. **Tessera keeps touch mode per app and applies it when that window comes to the front**; sets `MOZ_USE_XINPUT2=1` so Firefox uses real touch.
- **Per-app windows (Tessera):** X window as an Android task (`taskAffinity=""`, `documentLaunchMode="intoExisting"`, `autoRemoveFromRecents`), `setTaskDescription` for Recents title/icon; window discovery via a Python EWMH script inside the guest. `-tag` is fork-only (upstream has none); expect painful rebases.
- **Pitfalls:** fork pinned as a submodule, patched Xorg, targetSdk 28, Mesa rebuilt per upgrade, per-app Turnip workarounds, sandbox off in proot mode (`SANDBOX_OFF`), phantom-process killer needs foreground service and adb setup.
- **Licenses:** Tessera and Termux:X11 GPL-3.0 (PRoot GPL-2.0-or-later, talloc LGPL-3.0, shm shim BSD-style with notice).

## 13. Cross-cutting conclusions

1. **Nobody has real zero-copy GPU output for glibc/proot desktops except tawc.** LD and Tessera render on the GPU (Zink over Turnip) and then copy via CPU (software WSI). Smoothness there comes from vsync pacing, damage-only copies and AHardwareBuffer upload, not zero-copy.
2. **Two GPU architectures exist:**
   - **A. Turnip + Zink + software WSI** (LD, Tessera): proven, desktop GL via Zink, Adreno only, CPU copy cost, needs Mesa patches and per-device quirks.
   - **B. libhybris + vendor Android driver + `android_wlegl`** (tawc): real buffer sharing, does not depend on Turnip (so non-Adreno is plausible in principle, unverified), but no desktop GL, depends on forked libhybris/Mesa, glibc guests only, heavy and experimental.
3. **LD has the weakest compositor of the three** (single toplevel, pointer-only, no text-input, scale 1, forked smithay 0.5/winit). **tawc has the strongest** and is the model to learn from. AWB contributes the best resize protocol.
4. **Wayland gives us what X11 forks have to hack:** xdg_toplevel title/app-id for windows, per-window scale, wl_touch, text-input-v3. Fresh Wayland compositor avoids Termux:X11 fork rebases and the Python window watcher.
5. **Smithay on Android** works (tawc uses 0.7 with a fork; LD uses 0.5 patched); the xkbcommon crate was a pain point for AWB, tawc bundles libxkbcommon.
6. **Distribution:** sideload/F-Droid first (targetSdk 28 + jniLibs trick). Play Store is not realistic without a different execution model.

## 14. Responsive shell design (from shell research)

Adaptation normally lives in the toolkit (libadwaita `AdwBreakpoint`, GNOME HIG: phone-capable apps scale to 360 px width); compositors (phoc) mostly maximize and hand out a scale. Plasma Mobile swaps config at startup, not live. KWin tablet-mode relies on a hardware switch many convertibles never report. No off-the-shelf Rust responsive-policy crate was found. The `pointer-gestures` Wayland protocol is touchpad-only; touchscreen gestures are compositor-private.

Proposed design (subagent's own, not an existing implementation):

- One pure function `decide(Env, prev Layout) -> Layout`, re-evaluated on any change, coalesced per frame, one configure sent. Unit-testable with table cases.
- `Env`: host px size minus system bars, density dpi, IME inset, pointer/keyboard presence, last touch time, rotation/cutouts.
- `Layout`: fractional scale, logical size, form class, input mode (Touch/Pointer), window mode, content insets.
- Scale from density (dpi/160 baseline), snapped to 1/120, capped so logical width stays at least 360.
- Form class from logical width using Android size classes (compact under 600 dp, medium 600-840, expanded 840+), with about 20 dp hysteresis.
- Input mode is a separate axis from size, from last-used device (not hardware presence), debounced about 1 s; hardware switch only as a hint.
- IME: subtract inset and send one configure, or pan to keep the text cursor visible (`set_cursor_rectangle`); per-app toggle; debounce animation-driven resize storms.
- Configure pipeline: send `preferred_scale` before size configure; do not change scale and size in the same frame; honor `show_input_panel` (GTK 4.24 text-input v3 v2 only on user tap); handle Qt v2 `disable` semantics.
- Apps that will not shrink: do not rely on min-size hints; scale the surface down via viewporter (phoc scale-to-fit analogue) or letterbox/scroll after the first commit reveals the true minimum.
- Manual overrides (force Touch, force form class) and logging of every decision with inputs.

Complement from code study: AWB's synced resize (withhold frames until ack_configure commit, apply content and bounds in one transaction) and tawc's placement rules (scale-to-fit and center oversized windows) are directly usable ideas. Local Desktop's scale-fixed-at-1 and rotation gaps are the bugs this design must avoid.

## 15. Terminal session type

Requested addition: a terminal-only launch like Andronix's CLI-only option. Design: the runtime (proot + rootfs) is independent of the compositor, so a session is either a **terminal session** (PTY + shell in a terminal view) or a **GUI session**. Benefits: early deliverable that proves installer + proot execution before any render work; lighter footprint (Andronix CLI about 2 GB RAM / 0.5 GB storage); fallback when the GPU/compositor path fails on a device; responsive layout applies to it too.

Choices to settle: terminal widget (Termux's terminal emulator/view libraries, believed Apache-2.0 but unverified, vs. Rust `alacritty_terminal`/`vte`), extra-keys row, tabs/multi-session, foreground service for background survival (phantom process killer), optional separate launcher icon, optional SSH server and shared storage.

## 16. Decisions so far (user answers, 2026-12-15)

- Test devices: Snapdragon (Adreno) phone and tablet for now.
- First release targets phone and tablet **equally**.
- Layout is **responsive**, not discrete display modes.
- Shell: research existing approaches first (done above), then **build our own Rust compositor**.
- Base code: **read multiple compositors, then write our own** (done above); fork-vs-fresh effectively resolved toward fresh, pending licensing check.
- Terminal-only launch wanted. Open: separate launcher icon from day one or start option only.

## 17. Open questions

1. GPU architecture: A (Turnip+Zink+sw WSI), B (libhybris/vendor driver), or A first with B as a spike?
2. Compositor foundation: Smithay 0.7 (as tawc) vs. hand-built `wayland-server` (as AWB).
3. Window model: single surface inner WM vs. one Android task per toplevel (tawc/AWB/Tessera) vs. hybrid by window size class and freeform support.
4. Licensing: GPL-3.0 acceptable (allows code reuse from LD/Tessera/Termux:X11) vs. permissive (design reuse only; verify tawc's MIT claim per file).
5. Distribution: sideload/F-Droid first (targetSdk 28)?
6. Terminal: separate launcher icon from day one?
7. Android 14+ behavior of targetSdk 28 and `exec()` from app storage: test early on a real device.

## 18. Gaps in Part 2

- LD's winit/smithay patch diffs, tawc's smithay fork (cloned at build time), proot/tawcroot internals were not read.
- Nothing was run; all performance claims are the authors'.
- Whether LD handles rotation is unconfirmed (transform always Normal in what was read).
- Shell research: Phosh/phoc README fetch failed; niri, anvil internals, Smithay fractional-scale API got no usable hits (background knowledge only).
- Frame-level damage behavior for tawc's GL path was not examined beyond Smithay's.

## 19. Decisions confirmed by user (2026-12-15, after code study)

- GPU: architecture **A first** (Turnip + Zink + software-WSI present, Adreno), **B (libhybris / zero-copy) as a later spike**.
- License: **GPL-3.0** (code reuse from Local Desktop, Tessera, Termux:X11 and tawc is allowed, subject to each file's header and attribution).
- Terminal sessions: **option inside the app only** (no separate launcher icon for now).
- Window model first: **single surface with an inner window manager**; per-app Android tasks and hybrid mode come later.

## 20. Further decisions (user, 2026-12-15)

- Compositor foundation: **Smithay 0.7, spike first.** Keep buffers/render/presentation in our own module; carry only a small patch set; switch to a hand-built `wayland-server` only if the spike fails.
- v1 distro/desktop: **Debian only, XFCE only.**
- v1 extras: **audio, clipboard sharing, Android file access.**
- Minimum Android version: **13+** (no fallback paths for older versions).

Still open: exact test devices (SoC, Android version) and the spike results.

## 21. Test devices and update-safety requirement (user, 2026-12-15)

### Test devices

- **OnePlus 13:** Snapdragon 8 Elite (SM8750-AB), Adreno 830, 12-24 GB RAM, launched on OxygenOS 15 / Android 15, upgradeable (GSMArena lists OxygenOS 16). Sources: oneplus.com/global/13/specs, m.gsmarena.com/oneplus_13-13477.php.
- **Brave Ark tablet:** Snapdragon 8s Gen 3, Android 15 with a desktop mode, 12 GB RAM / 256 GB, 12.95 in 144 Hz display, 14,550 mAh. Sources: notebookcheck.net, smartprix.com. A Smartprix review calls the software unfinished and says no update promises were made; release status is unclear between sources. GPU model not stated in the sources read (Adreno 735 is background knowledge, unverified).
- Both satisfy the Android 13+ minimum. Adreno 830 is a newer generation than the Adreno 6xx/7xx that Local Desktop and Tessera document; **Turnip support for Adreno 830 and the Brave Ark's GPU must be verified in the first spike** (Tessera keeps an Adreno model whitelist and Adreno 710 gives a black window).
- The Brave Ark's desktop mode (Android freeform windows) is a good later test for per-app Android windows and external-display behavior.

### Update-safety requirement

The app must update without breaking anything or losing data. Design is recorded in BASELINE.md section 11.

## 22. Data and update-channel decisions (user, 2026-12-15)

- Data: rootfs and home in **app-private storage**, with **prompted backups** (export to a user-chosen folder before risky changes and periodically).
- Updates: **sideload APKs during development; F-Droid-style repo later**, with one permanent signing key and package ID from the first release.

## 23. Measured device facts and toolchain (2026-12-15)

### Brave Ark (measured over adb, supersedes web-sourced details in section 21)

| Property | Value |
|---|---|
| Model / product | Brave Ark (`BraveArk`), fingerprint `Brave/BraveArk/BraveArk:16/BQ2A.250721.001/105:user/release-keys` |
| Android | **16 (SDK 36)**, not 15 as web sources said |
| SoC | `ro.soc.model` SM8635 (Snapdragon 8s Gen 3), `ro.hardware` qcom, ABI arm64-v8a |
| GPU | **Adreno 735**, OpenGL ES 3.2 (Qualcomm driver V@0762.40, built 2025-07-16) |
| KGSL | `/dev/kgsl-3d0` exists with mode `crw-rw-rw-` (world-accessible from the shell; app access still to be confirmed from an app uid) |
| Display | 1840 x 2880, density 400 (about 248.6 x 270.9 dpi), modes 60 / 90 / 120 / 144 Hz, default mode id 1 (144 Hz), `presDeadline` 16.67 ms in the dump |

Implication: Android 16 on a tablet means S1 (exec from app storage, targetSdk 28 vs 34+) is tested on the newest restrictions from the start; the 144 Hz panel makes the CPU-copy ceiling (S4) more demanding than a 60 Hz target.

### Toolchain installed (this machine)

- Android SDK at `~/Android/Sdk`: cmdline-tools (Android CLI 1.1.17205650, used with `--no-metrics`), platform `android-36`, build-tools `36.0.0`, NDK `27.3.13750724` (clang 18.0.4). adb comes from `~/platform-tools`.
- `cargo-ndk 4.1.2`; Rust 1.96.1 with `aarch64-linux-android` (plus armv7, i686, x86_64 Android targets).
- Gradle is not installed system-wide; it will come from the project's Gradle wrapper in Phase 1.
- `scripts/env.sh` exports `ANDROID_HOME`, `ANDROID_SDK_ROOT`, `ANDROID_NDK_HOME` and PATH; shell profiles were not modified.
- Google's Android CLI collects usage data by default; it was run with `--no-metrics`.

### Devices

- Brave Ark: connected over wireless debugging.
- OnePlus 13: **not yet connected** at the time of writing.

## 24. Spike S1 result (2026-12-15): proot works at targetSdk 36 on Android 16

Full write-up: `docs/spikes/S1-exec-proot.md`. Summary: on the Brave Ark (Android 16), a static proot shipped as `libproot.so` runs a Debian 13 rootfs from app-private storage at **both targetSdk 28 and 36**; apt, dpkg and fork work; direct exec of a copy from `filesDir` is blocked at targetSdk 36 (error=13) but proot's loader approach is not affected. The native library path changes with every update (resolve at launch); the rootfs survived an update-install. **This supersedes the section 13 / 17 assumption that sideload-only (targetSdk 28) is required**; Play Store policy acceptance remains unverified. Not yet tested: background behavior, release builds, OnePlus 13.

## 25. Auto-update decision (user, 2026-12-15)

A future **auto-update facility using GitHub Releases** is wanted. Added to the plan as Phase 7b (PLAN.md): signed release assets with sha256 + manifest, HTTPS update check with caching, pinned-signing-cert verification, downgrade refusal, PackageInstaller-based install, integration with backups/migrations/safe-mode rollback, and a separate `fdroid` flavor without the updater. Unverified: whether Android 16 permits update installs without a confirmation prompt (to be tested on both devices); current F-Droid rules on in-app updaters. This replaces the earlier answer that preferred "sideload now, F-Droid-style repo later" as the only channel; sideload during development still applies.

## 26. First-run account and shell setup (user, 2026-12-15)

Added to PLAN.md Phase 2: first run asks for **username and password**, then offers **zsh (default) or bash**; zsh installs **Oh My Zsh** with common plugins and offers native **Powerlevel10k** configuration (wizard in the terminal session, bundled MesloLGS NF font). Dotfiles are user-owned: written once, never overwritten by updates. Unverified: Powerlevel10k's current maintenance status and exact font/theme licensing terms (checked in the licensing audit); plugin list to be agreed.

Addendum (user, 2026-12-15): **fzf** and **z** are also in the zsh plugin set. Note: the `fzf` Oh My Zsh plugin needs the fzf binary (install the Debian `fzf` package or fzf's own installer); `z` is the Oh My Zsh `z` plugin (jump-around), which needs no extra install.

## 27. Terminal-first install, GUI as a separate step (user, 2026-12-15)

Default install is terminal-only (minimal Debian + account + shell setup). Desktop support is an optional **"Set up desktop" add-on step**, offered at the end of first run and from settings; GUI sessions stay disabled until installed. Catalog gains `addons/`; the installer treats add-ons as resumable, journaled, idempotent stages with component/version tracking and a way to remove the GUI add-on without touching `home/`. Plan: PLAN.md Phase 2 (add-on framework, terminal-only default) and Phase 3 (the GUI add-on itself). Consequence for spikes: S2's guest packages (xcb libs, mesa utils) are the seed of the GUI add-on package list.

## 28. Spike S2 result (2026-12-15): Turnip + Zink work in the guest on the Brave Ark

Full write-up: `docs/spikes/S2-gpu-turnip-zink.md`. Summary: Mesa 26.2.8 cross-built in about 5 minutes (`runtime/mesa/`); `vulkaninfo` shows `Turnip Adreno (TM) 735`, Vulkan 1.4.354, conformant; Zink gives accelerated OpenGL 4.6 / GLES 3.2 through GLX on X11 (unpatched) and through EGL on Wayland (with Local Desktop's patch). Present path is CPU-copy (software WSI via kopper), not zero-copy. Not yet tested: OnePlus 13 (Adreno 830), our own compositor, real frame pacing, WebGL/Firefox, UBWC issues.

## 29. Spike S3 progress (2026-12-15)

Smithay 0.7.0 compiles for `aarch64-linux-android`; the unconditional `xkbcommon` dependency is solved by a static libxkbcommon 1.13.3 built with the NDK (`runtime/xkbcommon/build.sh`, 604 KB). See `docs/spikes/S3-smithay-android.md`. Not yet done: linking into a cdylib, EGL on the Android surface, serving a Wayland client, frame pacing.

## 30. Spike S3 result (2026-12-15): Smithay 0.7 works on Android

Full write-up: `docs/spikes/S3-smithay-android.md`. A Smithay compositor in a Rust cdylib renders Debian-guest Wayland clients on the Brave Ark at a steady 60 FPS (p95 about 17.7 ms), including a Zink-on-Turnip client (`weston-simple-egl`, correct output). Needs a one-line `libEGL.so` patch and a static libxkbcommon. Open: that client runs at exactly 30 FPS (pacing or proot overhead, to be examined in S4), 60 Hz instead of the panel's 144 Hz, no idle sleep, no input yet. Decision: keep Smithay.

## 31. Spike S4 result (2026-12-15): frame path and proot overhead

Full write-up: `docs/spikes/S4-frame-path-and-proot-overhead.md`. The 30 FPS client was my compositor's loop dispatching one frame late (fixed by waiting for commits after frame callbacks). Guest `weston-simple-egl` (Zink on Turnip, CPU-copy present) reaches 60 FPS at full 2880x1840 at 60 Hz and 120 FPS at 1920x1080 / about 100 FPS full-screen at 120 Hz; compositor cost 1.2 to 1.8 ms per frame. The panel only goes above 60 Hz while touched (vendor override), and 144 Hz is blocked by the 120 Hz user peak setting. proot: no overhead for CPU-bound work, 13x to 22x slower for syscall-heavy file traversal.
