# Phase 5 progress: responsive engine and inner window manager

Branch `phase5-wm`. Host-tested only: **nothing here has run on a device.** Default stays nested labwc; `ANDROKERN_WM=inner` (env, or the debug file `files/androkern-wm` containing `inner`) selects the inner window manager.

## Design

| Module (`compositor/src`) | Role | Tests |
|---|---|---|
| `responsive` | Pure `decide(Env, prev) -> Layout`: scale from density (1/120 snap, logical width >= 360, never < 1), size class compact < 600 / medium 600-840 / expanded >= 840 dp with 20 dp hysteresis (up at once, down after 20 dp), input mode, window mode (maximized / tiled / floating, split-screen never floats, PiP maximized), insets, IME (replaces the bottom inset, output is not resized), fold posture and hinge, chrome metrics in dp | 18 table tests |
| `wm` | Pure window manager model: z-order, focus (MRU), minimize, maximize toggle, tiling (two panes, side by side or stacked, around a hinge), floating cascade, chrome hit-testing (touch grips 24 dp, pointer 6 dp), move and resize with minimum sizes and bounds, switcher card grid | 15 |
| `resize` | `WinSync` (one coalesced configure per answer, synced resize holds the old frame until the client commits the acked serial or 100 ms pass), `OutputSync` (scale announced first, size on a later frame, never both), `Debounce` (keyboard inset settles 48 ms), `fit` (scale-to-fit / letterbox for apps that will not shrink) | 11 |
| `chrome` | Title bar, buttons and switcher as solid quads (no text rendering yet; windows get an accent colour from the app id) | 4 |
| `inner` | Connects the above to Smithay: xdg toplevels and popups, wlr-layer-shell (panel, desktop; exclusive zones shrink the usable area), xdg-decoration (always server side), per-iteration tick, touch routing (chrome, grips, switcher, layers, clients, popup dismissal, scale-to-fit coordinate mapping) | few |
| `render` | `inner_elements`: GLES directly, front to back: overlay/top layers, switcher, windows (Rescale + Crop around the surface tree, chrome quads), bottom/background layers. Same `FramePath`, same OnCommit pacing, stable solid-colour ids for damage tracking | build only |

Layer-shell and decoration globals are only offered when the inner WM is on. `input.rs` has one early-return hook; `state.rs` branches on `inner.active`; the nested path is otherwise unchanged.

JNI (all new, separate functions): `nativeSetEnvironment` (rotation, insets, IME px, mouse, hw keyboard, window mode, posture, hinge), `nativeSetWindowManager`, `nativeWmAction` (switcher, close, minimize, maximize, next). Kotlin: `DesktopEnvironment` (pushes Android facts on layout and input-device changes), `WmChoice`, `Desktop.compositorDpi` (inner mode gets the real scale, nested keeps 160 dpi).

Session script: `ANDROKERN_WM=inner` starts xfdesktop and xfce4-panel directly under dbus-run-session, with Wayland toolkit variables, and skips `wlr-randr` scaling.

## XFCE protocol needs
xfdesktop and xfce4-panel need wlr-layer-shell (done), xdg-shell, xdg-output (done), wl_data_device (present). Not done: wlr-foreign-toplevel-management (Smithay 0.7 has only ext-foreign-toplevel-list), so the panel's task list stays empty; our switcher replaces it. Primary selection, xdg-activation, cursor-shape are not implemented.

## Gaps
- **Xwayland not done.** Smithay's `xwayland` feature needs an X11 window manager (`X11Wm`, x11rb) and a window mapping layer; too large for this pass. In inner mode X11-only apps do not start (toolkits are forced to Wayland). Use nested mode for them.
- Fold posture needs `androidx.window` (not a dependency): Kotlin always reports flat. The Rust side and tests handle tabletop/book.
- Freeform window mode needs a hidden API; multi-window is reported as split-screen.
- No title text, no window shadows, no snapping or tile divider drag.
- IME inset: windows are shrunk or moved by the usable area; `set_cursor_rectangle` panning and per-app toggle are not done (no text-input-v3 yet).
- External display (Presentation) and Brave Ark desktop-mode specifics untouched.

## Needs a device check
1. `ANDROKERN_WM=inner`: panel and desktop appear, layer exclusive zone respected, nested mode still works by default.
2. Touch: title drag, grips, close/minimize/maximize, switcher open (Alt+Tab key path is not wired; use `nativeWmAction` or minimize the last window), popup dismissal, panel menus.
3. Rotation, split-screen, IME show/hide: no blurry, tiny or stale-scale frames; the 100 ms hold looks right; no configure storms (watch `last_decision` log lines).
4. Scale change: preferred scale first, size next frame. GTK3 at fractional scales renders at the next integer scale and our GLES downscales: check sharpness and cost.
5. FPS at scale 2 / 2.5 / 3 with es2gears versus nested (47 / 31 / 23 FPS).
6. Window geometry with GTK CSD apps that ignore server-side decoration (shadow overflow is clipped by the content rectangle).

## Risks
- Touch coordinate mapping for scaled-to-fit windows and for popups of scaled windows is approximate.
- Frame callbacks are also sent to hidden and minimized windows (wasted work).
- `current_serial` is used to detect the configure answer; a client that never commits will be released by the timeout only.
- Layer surfaces with keyboard interactivity keep the keyboard until a window is touched.
- Keep `cargo test` after `compositor/prepare-deps.sh` on a fresh worktree.
