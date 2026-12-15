# Phase 3 progress: compositor core

Status: the production compositor crate (`compositor/`) is written, host-tested and builds for arm64 Android (2.9 MB release). **It has not run on a device yet**; the first device run happens after the Kotlin side (`dev.androkern.app.desktop.CompositorHost`) and the guest session land.

## What exists

`compositor/` (Rust, Smithay 0.7.0), split into modules:

| Module | Role | Host-tested |
|---|---|---|
| `state` | The single `State` type and all protocol handlers: wl_compositor + wl_subcompositor, xdg_shell (toplevels and popups), wl_shm, wl_seat (pointer, touch, keyboard when xkb data exists), wl_output + xdg_output, data_device (clipboard/dnd plumbing), wp_viewporter, wp_fractional_scale, wp_presentation | scale maths |
| `layout` | Pure placement policy: first toplevel maximized, later ones floating and cascaded, always inside the output. Phase 5 replaces it | yes |
| `pacing` | Vsync state machine with a `Clock` trait: render only on a vsync and only when something changed; no pending request means no timers and no wakeups; a lost callback is recovered by a 100 ms timeout | yes (fake clock) |
| `stats` | Sliding two-second window: fps, p50/p95 frame time (idle gaps ignored), clients, windows, frames, commits, as one-line JSON | yes |
| `handles` | Thread-safe opaque handle table (never 0, ids not reused) | yes |
| `host` | Command queue + eventfd wake-up shared between the JNI thread and the compositor thread | yes |
| `render` | `GlesRenderer` + `OutputDamageTracker`, popups, presentation feedback and frame callbacks after the swap. The shm-to-texture path is behind the `FramePath` trait | builds only |
| `input` | `nativeTouch` -> `wl_touch` (optional single-finger pointer emulation, off), `nativeKey` -> `wl_keyboard` | builds only |
| `jni_api` | The JNI contract below; every entry runs under `catch_unwind`, stale handles are ignored | yes |
| `android::{egl,vsync,run}` | EGL on `ANativeWindow`, Choreographer thread, the poll loop | Android only |

### JNI contract (class `dev.androkern.app.desktop.CompositorHost`, all static)

```
long   nativeStart(String socketDir)        // socket "wayland-0" inside socketDir; 0 on failure
void   nativeSetSurface(long h, Surface s /*nullable*/, int widthPx, int heightPx, int densityDpi, float refreshHz)
void   nativeResize(long h, int widthPx, int heightPx, int densityDpi)
void   nativeTouch(long h, int action /*0 down 1 up 2 move 3 cancel*/, int pointerId, float x, float y)   // px
void   nativeKey(long h, int keycode /*evdev*/, boolean down, int metaState)
String nativeStats(long h)                  // {"fps":..,"p50_ms":..,"p95_ms":..,"clients":..,"windows":..,"frames":..,"commits":..}
void   nativeStop(long h)                   // joins the thread, removes the socket; idempotent
```
`CompositorBridge.nativeVersion()` is unchanged. Everything is queued to the compositor thread through an eventfd, so none of these calls block on rendering.

## How it is built

`compositor/build.sh` runs `compositor/prepare-deps.sh` (copies Smithay 0.7.0 from the cargo registry into the git-ignored `compositor/deps/smithay` and applies `patches/0001-egl-load-libEGL.so-on-android.patch`), then `cargo ndk -t arm64-v8a -P 33 build --release`, linking the static libxkbcommon from `runtime/xkbcommon/build.sh` (`XKBCOMMON_LIB_DIR` overrides its location). The workspace `Cargo.toml` points `[patch.crates-io]` at `compositor/deps/smithay`, so **run `compositor/prepare-deps.sh` once before `cargo test`/`cargo check` on a fresh checkout** (CI needs that step before any cargo command; the CI file was not touched here). The Smithay patch is the same one-liner as the S3 spike (`libEGL.so.1` then `libEGL.so`).

Verified: `cargo test -p androkern_compositor` (26 tests pass), `cargo clippy --all-targets` on host and `cargo ndk ... clippy` for arm64 (no warnings in our code), release build 2.9 MB with the eight JNI symbols exported (`llvm-nm -D`).

## Decisions

- **Pacing:** Choreographer needs a looper, so a tiny `ak-vsync` thread owns one. The compositor writes to an eventfd to request a callback and polls another eventfd for the tick (timestamp in an atomic). One `poll(2)` in the compositor thread covers the Wayland display, the listening socket, the command wake-up and the vsync tick. Replaces S3's fixed 14 ms wait (S4 finding 2).
- **Damage-only upload:** Smithay's GLES renderer already imports `wl_shm` buffers with the surface damage (sub-image uploads), so the default path is damage-only. The `FramePath` trait is the seam for S4's AHardwareBuffer copy; only the default exists.
- **Keyboard data:** xkb files do not exist on Android. The seat looks in `XKB_CONFIG_ROOT`, then the guest's `usr/share/X11/xkb` (the `xkb-data` package, derived from the socket directory: `<rootfs>/tmp/xdg/../../usr/share/X11/xkb`). Without data there is no keyboard capability and `nativeKey` is ignored; this is logged. Fork F's guest session / add-on should make sure `xkb-data` is installed.
- **Scale:** density/160, clamped to 1..4 and snapped to 1/120, announced through `wp_fractional_scale` and the output; layout is in logical pixels, rendering in physical.
- **Surface handling:** the EGL context is created once without a surface; surfaces are created and dropped as the app attaches and detaches. With no surface nothing renders and changes are remembered until one is attached.
- **Idle:** no surface callbacks, no timers, `poll(-1)` when nothing is pending. Unmeasured on device.

## Not done

- **Never run on a device.** All of the loop, EGL, Choreographer and input code compiled and type-checked but is unexercised. Expect first-run fixes.
- Xwayland (needed for X11 apps and selection bridging), the AHardwareBuffer/dmabuf path, text-input-v3/IME bridge, real touch gestures and mouse/stylus, popup grabs, clipboard bridging to Android, layer-shell/server-side decorations, window move/resize by touch, per-app Android tasks.
- The data-device handlers are plumbing only (no Android clipboard bridge). `cursor_image` is ignored.
- Window geometry from `set_window_geometry` is only used to offset drawing; min/max size hints are not honoured.
- High refresh: the app must request it (`Surface.setFrameRate`); the compositor reports the value it is given.
- Per-device behaviour (OnePlus 13) untested.

## First run on the device (Brave Ark, 2026-12-16)

Add-on installed through the UI, then "Open desktop":

- labwc (nested, pixman) starts inside our compositor; xfdesktop, xfce4-panel and the dock appear; Debian 13 package names `labwc`, `xkb-data`, `libgtk-layer-shell0` all resolved.
- **Bug found and fixed:** the picture was upside down (an EGL window surface has its origin at the bottom left). The compositor now renders with a hidden, flipped output that mirrors the real one; the real output stays `Normal` so clients are not told to pre-rotate.
- Touch works end to end: a tap on the dock's terminal icon opened xfce4-terminal with a bash prompt.
- Idle: a static desktop produces no frames (15 frames in 15 s after start).
- Rendering is llvmpipe (software) for now; the private Mesa (Turnip + Zink) is not installed by the add-on yet.

Not measured yet: frame time during a window drag at 2880x1840 through labwc (two shm copies per frame), keyboard (needs the `xkb-data` the add-on now installs), long-run stability.

## Sharpness (2026-12-16)

Soft picture: labwc rendered at the logical size and our compositor stretched it by the density scale. Fixed by telling the compositor 160 dpi (scale 1, full physical size) and letting labwc apply the scale itself: the session script runs `wlr-randr --output <name> --custom-mode <WxH> --scale <S>` (labwc's nested output otherwise stays at wlroots' default 1280x720). The app passes `ANDROKERN_SCALE` (device density / 160 in quarter steps) and `ANDROKERN_SIZE`.

Low-resolution icons: GTK had no SVG loader (`librsvg2-common` is only a recommended package) and no icon theme. The add-on now installs `librsvg2-common`, `tango-icon-theme` and `wlr-randr`, and the session writes `~/.config/gtk-3.0/settings.ini` (icon theme Tango) once if the user has none.

Add-on files now sync by content (not only by version), so a changed script always reaches the guest.

**Open:** existing installs do not get packages added in a newer add-on version (only files are synced); the tablet test guest was patched by hand with offline `dpkg -i`. An add-on "repair" step that installs missing packages when the catalog version rises is still to do. The size is read once at start, so rotation or split-screen needs a resize path (Phase 5).

## First measurements (Brave Ark, 2880x1840 at 120 Hz, llvmpipe, labwc nested)

- **Keyboard:** typed commands (adb key events through the app, forwarded as evdev keys to labwc) reach xfce4-terminal; `echo hello` and `uname -m` ran (aarch64). Works with the `xkb-data` keymap.
- **Window drag (5 s, touch):** compositor rendered 112 FPS (display 120 Hz), frame interval p50 8.4 ms, p95 13.8 to 15.1 ms; labwc/xfce committed about 105 frames/s. So the double `wl_shm` copy through labwc is not a bottleneck at this resolution on this device, even with software rendering.
- **Idle:** no frames while nothing changes.

Not yet measured: GPU-rendered clients (Turnip + Zink, needs the private Mesa packaged), a heavy app (Firefox), battery and temperature over time, long-run stability, rotation.

## GPU (Turnip + Zink) vs software (llvmpipe) on the Brave Ark (2026-12-16)

Private Mesa 26.2.8 installed by hand into the test guest (not yet shipped by the add-on). The session's gate picks `turnip-zink`; glmark2 reports `zink Vulkan 1.4 (Turnip Adreno (TM) 735)`. Test: glmark2-es2-wayland, Phong shading, 1024x768, 40 s; CPU from /proc/stat, GPU busy from `/sys/class/kgsl/kgsl-3d0/gpubusy` (counts all GPU users, including the app's own compositor), battery from the charge counter (screen on, discharging).

| Client connected to | Renderer | FPS | CPU (of 8 cores) | GPU busy | Battery drain |
|---|---|---|---|---|---|
| our compositor directly | Turnip + Zink | **182** | 1.4 cores | 15% | about 2.1 A |
| our compositor directly | llvmpipe | 117 | 3.1 cores | 6% | about 3.1 A |
| nested in labwc (the real desktop) | Turnip + Zink | 97 | not meaningful | | |
| nested in labwc | llvmpipe | 5 | not meaningful | | |

Reading: direct, the GPU is 1.6x faster with less than half the CPU. Through the nested labwc path both modes are held back by frame pacing (es2gears sits at about 24 FPS = 120 Hz / 5 in both modes; llvmpipe glmark2 at 5 FPS while using almost no CPU), so those numbers show the nested chain, not the renderers. The battery counter is coarse and drifted between idle runs (385 to 1700 mA for the same idle load), so treat the battery column as indicative only; temperature did not move (32 C).

**Open (next):** find why the nested path paces clients at about 24 FPS (frame-callback chain labwc -> our compositor, buffer release timing of labwc's wayland-backend swapchain, pixman output at 2880x1840). Candidates: send frame callbacks and release buffers right after upload instead of at the next vsync; labwc output size / adaptive sync settings; compare with `WLR_RENDERER=gles2` is not possible (no dmabuf).

## Why the nested desktop paces clients at about 24 FPS (2026-12-16)

`es2gears` (a 1x client) nested in labwc, same window, only labwc's output scale changed with `wlr-randr`:

| labwc scale | es2gears FPS | = 60 / scale |
|---|---|---|
| 1 | 59 | 60 |
| 2 | 30 | 30 |
| 2.5 | 24 | 24 |
| 3 | 20 | 20 |

Directly on our compositor the same client runs at about 59 FPS in both renderers. So the limit is **labwc's CPU (pixman) compositing of clients that do not match its output scale**: a 1x client is stretched (X11 apps through Xwayland are always 1x), and a GTK3 client (integer scale only, so it renders at 3x for a 2.5x output) is shrunk. Each frame then costs about 4 ms x scale^2 and the chain (labwc commit, our vsync, callback) rounds that up to whole 60 Hz ticks. labwc cannot use GLES here because our host offers no dmabuf. This is a property of the nested-labwc stopgap, not of the GPU stack.

What it means:
- At scale 1 (no scaling work) the chain reaches 59 FPS, so scale-aware clients at an integer scale equal to labwc's are the fast case. XFCE panel, desktop and terminal are GTK3 and were fine in the drag test (112 FPS, small damage).
- Large non-aware windows (Xwayland apps, games, GL test clients) are the slow case, worse with a higher scale.
- Fix options: (1) the planned Phase 5 inner window manager in our own compositor (GLES scales for free; no nested CPU compositor); (2) `zwp_linux_dmabuf` in our compositor so labwc can use GLES; (3) as a stopgap, offer an integer desktop scale (1, 2 or 3) in settings so GTK3 clients blit 1:1.
- The compositor-side chain is also limited to two vsyncs per client frame (59 FPS at 120 Hz); sending frame callbacks as soon as a commit is accepted, instead of after the next render, could lift that.

## Pacing fix: render on commit (2026-12-16, branch phase3-pacing)

Measured with the new `nativeStats` fields `lat_ms` (first unrendered client change to the frame that showed it) and `draw_ms` (time inside `render_frame`). Before the change, at labwc scale 1 the compositor rendered exactly once per commit but each commit waited **13.6 ms** for the Choreographer callback (draw itself 1.75 ms); that wait plus labwc's own render fills one 16.7 ms cycle, which is the 60 FPS ceiling, and at higher scales the wait added a vsync tick on top of labwc's CPU render time.

Change: `pacing::Mode::OnCommit` (default). A dispatched client change renders immediately; `eglSwapBuffers` blocks until the display can take the frame, so the rate is still capped at the refresh rate. Idle is unchanged (no change, no render, no timers: frames stayed at 3876 over 6 s). `Mode::Vsync` (the Choreographer path) is kept for A/B and for devices where blocking in the swap is a problem. The window also asks Android for the panel rate with `ANativeWindow_setFrameRate` (looked up at run time: the symbol is in libnativewindow.so, a link-time reference stops the library from loading).

es2gears nested in labwc, es2gears client FPS (compositor-reported FPS equal):

| labwc scale | before | after | lat_ms before -> after |
|---|---|---|---|
| 1 | 59 | 60 | 13.6 -> 13.3 (see below) |
| 2 | 29.5 | **48** | n/a -> 1.5 |
| 2.5 | 24 | **30** | 11.0 -> 5.6 |
| 3 | 19.6 | **23.3** | n/a -> 1.9 |

Remaining limits:
- **labwc's own CPU (pixman) render** now dominates at scales above 1: about 4 ms x scale^2 per frame of a scaled 1x client. That is the 30 / 23 FPS floor and cannot be fixed compositor-side (Phase 5 inner window manager, or dmabuf so labwc can use GLES).
- **Panel refresh rate at scale 1:** the swap still blocks about 13 ms. `dumpsys display` shows the panel in the 60 Hz mode (`mActiveModeId=4`) with `frameRateOverride {uid=... 60 Hz}` while no one touches the screen, even though the window requested 120 Hz (`ANativeWindow_setFrameRate` returned 0). During touch the panel went to 120 Hz in the earlier drag test (112 FPS). So an idle-touch client such as es2gears is capped at 60 by Android's refresh policy, not by us. Things to try next (app side or ASurfaceTransaction, outside this fork): frame-rate category HIGH, `Surface.setFrameRate` from the app with CHANGE_FRAME_RATE_ALWAYS, `preferredDisplayModeId`, or checking the device's "smooth display" setting.

## Verified on the device after merging pacing, add-on repair, GPU component, scale and theme (2026-12-16)

- Dark by default; Settings > Appearance (Dark / Light / Follow system) switches live, system-bar icons follow.
- Add-on repair: the older install showed "set up by an older version", "Update desktop" finished in about 25 s and the note disappeared.
- GPU component: installed from a local `file://` override (a debug-only developer setting): state `component.gpu-mesa=26.2.8`, card shows "On"; a missing file produced a clear error with "Try again". The session gate then picks `turnip-zink`.
- Pacing (es2gears nested in labwc, FPS by labwc scale 1 / 2 / 2.5 / 3): 59 / 47 / 31 / 23 (was 59 / 30 / 24 / 20).
- UI nits seen: Settings order differs from the design (Report sits above Desktop; design: Appearance, Desktop, Keep running, Report, Doctor, About); on the Desktop card "Remove desktop packages" sits above "Open desktop".
  Both fixed afterwards: Settings now follows the design order and "Open desktop" sits above the add-on management.
