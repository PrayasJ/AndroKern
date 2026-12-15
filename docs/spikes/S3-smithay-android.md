# Spike S3: Smithay 0.7 on Android

Date: 2026-12-15. Device: Brave Ark (Adreno 735, Android 16, panel 60/90/120/144 Hz).
Code: `spikes/s3-compositor/compositor/` (Rust cdylib), `CompositorActivity.java` + `Native.java` in `spikes/s2-gpu/` (the S2 app is reused so the Debian rootfs and Mesa are shared), `runtime/xkbcommon/build.sh`.

## What was built

A Smithay 0.7.0 compositor in a Rust cdylib running inside the Android app: EGL/GLES on the SurfaceView's `ANativeWindow` (Android's own Adreno driver), `GlesRenderer` + `OutputDamageTracker`, a Wayland socket in `rootfs/tmp/xdg/` (which is `/tmp/xdg` inside the proot guest), `wl_compositor`, `wl_subcompositor`, `xdg_shell`, `wl_shm`, `wl_output`, `wl_seat` (pointer only). Toplevels are configured fullscreen at the surface size, frame callbacks are sent after each swap, and the loop reports frame-time statistics. Wayland clients run in the proot guest and connect to the socket.

## Results

| Check | Result |
|---|---|
| Smithay 0.7.0 builds and links as an Android cdylib | **yes** (3.5 MB release). Needs two things below. |
| EGL/GLES context on `ANativeWindow`, `GlesRenderer::new` | **works**: `GL Renderer: "Adreno (TM) 735"` |
| Compositor frame pacing, empty scene and with clients | **60.0 FPS**, p50 16.7 ms, p95 17.6 to 17.9 ms, p99 18 to 19 ms, max 19 to 22 ms in steady state (first-seconds outliers up to 48 ms) |
| `weston-simple-shm` (xdg-shell + wl_shm) from the guest | **works**, screenshot shows the full test pattern; client committed about 21 to 25 frames/s |
| `weston-simple-egl` from the guest (Zink on Turnip via patched Mesa, software-WSI present through wl_shm) | **works**, correct colors; reports **30.0 FPS** steady |
| `es2gears_wayland` | connects but never creates a window: it does not bind `xdg_wm_base` (no shell), so it needs wl_shell or libdecor. Not a compositor defect; use xdg-shell clients for tests. |

So the full path (guest GPU render through Turnip and Zink, CPU-copy present over wl_shm, Smithay compositing, Android GLES, display) works on the Brave Ark without root.

## Needed to make Smithay work on Android

1. **A one-line patch**: Smithay loads `libEGL.so.1`; Android has `libEGL.so`. `patches/0001-egl-load-libEGL.so-on-android.patch` falls back to `libEGL.so`. Applied to a local copy via `[patch.crates-io]` (`prepare-deps.sh`). Worth sending upstream. tawc carries the same fix in its fork.
2. **libxkbcommon at link time**: the final link fails without it. `runtime/xkbcommon/build.sh` builds a static 1.13.3 (604 KB); `build.sh` passes `-L`. xkb data files (xkeyboard-config) must still be bundled for keymaps; not yet exercised because this spike creates no keyboard.
3. EGL setup follows tawc's `egl_android.rs` (own `EGLNativeSurface` for the window).

## Open questions and caveats

- **Client at exactly 30 FPS** with the compositor at 60: looks like a pacing artifact (frame-callback cadence or Mesa's Wayland software-WSI double buffering) or proot overhead on the client, not a GPU limit. Must be investigated in S4 with `wp_presentation`, buffer-release timing and an in-guest versus native comparison.
- **Refresh rate**: the app ran at 60 Hz although the panel supports up to 144 Hz. High refresh needs `Surface.setFrameRate` / preferred display mode; not tried.
- The loop renders every vsync even when nothing changes (no idle sleep yet), so idle CPU/battery is unmeasured and certainly poor for now.
- The frame loop is paced by `eglSwapBuffers` blocking, not by Choreographer; the Choreographer design from the plan is untested.
- Window did not cover the whole screen (the activity had the app's title bar; content looked cropped at the bottom): configure size and surface size need reconciling, plus insets and rotation.
- No input (touch, pointer, keyboard, IME), no Xwayland, no clipboard, no subsurfaces/popups tested, no resize/scale handling beyond a naive configure.
- Only `wl_shm` buffers; no AHardwareBuffer upload path, no damage-only copy optimization (S4). Smithay's default shm upload path was used.
- Not tested on the OnePlus 13.

## Decision

**Keep Smithay 0.7.** It builds, runs on Android's GLES driver, serves xdg-shell clients and renders Zink/Turnip output correctly, with only a one-line patch and a static xkbcommon. No evidence yet for a hand-built `wayland-server` fallback. Keep our own buffer/render module as planned so the shm-to-texture path can be replaced (S4). Revisit if input/IME/Xwayland work shows Smithay friction.
