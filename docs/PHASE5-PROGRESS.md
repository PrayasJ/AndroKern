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
- **Xwayland not done in Phase 5 (done in Phase 6, see `docs/PHASE6-XWAYLAND.md`).** Smithay's `xwayland` feature needs an X11 window manager (`X11Wm`, x11rb) and a window mapping layer; too large for this pass. In inner mode X11-only apps do not start (toolkits are forced to Wayland). Use nested mode for them.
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

## Device run on the Brave Ark (2880x1840, 120 Hz panel, GPU Turnip + Zink), branch `phase5-fix`

Enable with `adb shell run-as dev.androkern sh -c 'echo inner > files/androkern-wm'`. Debug aid: `touch ~/.config/androkern/wayland-debug` in the guest traces every client's Wayland traffic into `~/.cache/androkern-inner.log`.

- **Crash fixed.** The panel's layer surface was killed on its first commit with "layer_surface has never been configured": `inner_commit` called `LayerSurface::ensure_configured()`, which only checks and posts that error. It now calls `send_pending_configure()`. The compositor now logs protocol-error disconnects (`killed for a protocol error`).
- **Input fixed.** Phase 4's gesture layer delivers taps as pointer events (`nativePointerMotion/Button`), which bypassed the inner window manager; they are now routed through the same hit-testing as touch (`inner_pointer_motion/button`, pointer = finger id -1). Super key toggles the switcher (not testable over adb: Android keeps Super).
- **Works:** panel, desktop and dock appear (layer-shell, exclusive zone keeps windows below the top panel); tapping a dock launcher opens xfce4-terminal as a managed window with our title bar and chrome; the maximize button fills the usable area below the panel; es2gears runs.
- **es2gears (Turnip + Zink), client FPS:** scale 2: 60.0, 2.5: 60.0, 3: 60.0 (nested labwc: 47 / 31 / 23). 60 is the Android refresh cap for an idle-touch client noted in the Phase 3 notes, so the inner path is no longer the limit.
- **Layout log on rotation** (portrait 1840x2880): `Medium Tiled`, scale 2.5, logical 736x1152; landscape `Expanded Floating`, logical 1152x736.
- **Not verified on the device:** title drag, grips, minimize and switcher by touch (an injected `draganddrop` did not produce a drag; the gesture layer needs a real long-press drag), IME inset behaviour, a clean rotation round trip (the screen went to sleep during the test), split-screen.
- **Seen:** xfce4-terminal is GTK3 and draws its own header bar (GTK3 has no xdg-decoration), so there are two title bars. Hiding ours for client-decorated windows needs `xdg_toplevel.move/resize` requests implemented first.

## Cursor and client-side decorations (inner mode)

- **Cursor.** `State.cursor` stores what the client asked for through `wl_pointer.set_cursor` (surface plus hotspot, a named
  shape, or hidden). `render.rs` draws it front-most at `inner.pointer`: the client's surface offset by the hotspot, or a
  built-in arrow (`cursor.rs`) for named shapes and clients that set nothing. Hidden stays hidden. It is only drawn while
  the layout's input mode is Pointer (a mouse or stylus is in use), not for plain finger touch.
- **Title bar.** Per window: `Deco` (what xdg-decoration negotiated) decides `wants_chrome`. Server-side or no preference
  gets our bar; a client that chooses client-side gets none. A client that never binds the protocol (GTK3, GTK4) gets none
  as soon as it sets a window geometry or asks for an interactive move or resize. `Placement.title` is 0 for such windows.
- **Requests.** `xdg_toplevel` move and resize (taken over from the pressed pointer or finger, floating mode only),
  set/unset_maximized, set_minimized, set/unset_fullscreen are honoured. `show_window_menu` is ignored (maximize,
  minimize and close stay in the switcher and the Kotlin `nativeWmAction`).
- Not verified on a device yet.

## Popups and touch resizing (inner mode)

- **Popups.** `popup.rs`: the xdg_positioner is resolved against the parent's real on-screen position (layer surface,
  toplevel geometry origin, or nested popup) and kept inside the output with the client's flip/slide/resize flags.
  Layer-shell popups (xfdesktop, the panel) get their placement and initial configure when the layer-shell handler
  learns the parent. All popups of all roots are drawn and hit-tested above every layer and window, below the cursor.
- **Touch resize/move.** Floating windows have resize bands that are at least the touch border (24 dp) wide *inside*
  the frame (a thin sliver outside), larger corners, a thin top grip so the title bar stays the move handle; CSD windows
  get a narrow inside band and otherwise rely on `xdg_toplevel.resize`. A bottom-right handle is drawn on decorated
  floating windows. Double tap on a title bar toggles maximize; a snap button (left half, right half, back) sits left
  of minimize (`nativeWmAction(5)` does the same for the focused window).
- **Gesture hand-off.** The compositor publishes title-bar and grip rectangles (`State.grips`, physical px);
  `nativeGripAt` lets the Kotlin `GestureRecognizer` (`grabAt`) press the left button at once for a touch that
  starts there (before the screen-edge rule), so move and resize are plain press-and-drag.
- Phones (compact) keep one maximized window: there is nothing to resize, no split option.

## First device run of the inner window manager (Dec 2026)

Enabled with `echo inner > files/androkern-wm`. It showed a blank screen with 0 clients. Causes found and fixed:

- **Compositor deadlock.** `xwl_tick` ran `X11Wm::start_wm` on the compositor thread as soon as Xwayland connected to `wayland-xwl`. Xwayland accepts X11 connections before it is initialised, and it can only finish (xkbcomp, Wayland roundtrips) while the compositor thread serves it, so the blocking X handshake waited forever and no Wayland client was ever accepted again. A probe thread now waits for the X server's connection-setup reply first; the window manager starts only after it.
- **X11 setup refused** ("Authorization required"): the compositor connects from the app's real uid, which the guest's user does not match. The session now starts Xwayland with `-ac -nolisten tcp -nolisten local` (no abstract socket, so only the socket file in the private rootfs is reachable). Add-on v11.
- Xwayland needs about 15 s here (xkbcomp under proot); the session waits up to 30 s for `xwm-ready` instead of 10 s.

Checked on the OnePlus 13: panel, desktop icons and a maximized terminal show, X11 window manager starts, and the clipboard works in both directions in this mode (it does not in the nested labwc mode, see docs/SECURITY.md F11 and `clipboard.rs`).
