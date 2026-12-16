# Phase 6: Xwayland in the inner window manager

Host-tested only (pure model tests, `cargo check` for the host and `aarch64-linux-android`). **Nothing here has run on a device.** Cargo feature `xwayland` (default on) in `compositor/Cargo.toml`; without it the crate builds as before and the session script falls back to Wayland-only toolkits.

## Result of the build check
Smithay 0.7's `xwayland` feature (x11rb with pure-Rust `RustConnection`, `encoding_rs`, `scopeguard`) **compiles for `aarch64-linux-android`** with `cargo ndk -t arm64-v8a -P 33 check`. No C dependency is added. One Smithay patch is needed (`compositor/patches/0002-xwayland-external-client-data.patch`): `XWaylandClientData::external()` builds the client data without a child process, and `disconnected` no longer unwraps a missing child.

## Why not `XWayland::spawn`
Smithay's `XWayland::spawn` starts the `Xwayland` binary itself and hands it listening sockets, a window manager socketpair and a `WAYLAND_SOCKET` as inherited file descriptors. Here the compositor is a thread in the Android app and Xwayland runs in the guest under proot, started by the session script (which is started by Kotlin through `su -l`/proot). No file descriptor can be inherited across that. So the roles are inverted, using only the filesystem (guest `/tmp` is `<rootfs>/tmp` on the app side, the same trick as the Wayland socket):

```
 app (Rust compositor)                                guest (proot, user session)
 ---------------------------------------------------  ---------------------------------------------
 listens  <rootfs>/tmp/xdg/wayland-0   (all clients)   androkern-session (inner mode):
 listens  <rootfs>/tmp/xdg/wayland-xwl (Xwayland only)   WAYLAND_DISPLAY=wayland-xwl \
   connection -> XWaylandClientData::external()            Xwayland :0 -rootless -noreset -shm -nolisten tcp
   (makes xwayland_shell_v1 visible to it)
 Link::Connecting: connect() to <rootfs>/tmp/.X11-unix/X0  (Xwayland's socket, retried every 100 ms, 10 s)
   X11Wm::start_wm(UnixStream, client)  -> becomes the X11 window manager over an ordinary X connection
 writes <rootfs>/tmp/xdg/xwm-ready                    waits for xwm-ready (10 s), exports DISPLAY=:0,
                                                       then starts dbus-run-session / the desktop
```
- Xwayland is started **without** `-wm <fd>`: the window manager is just an X client that selects `SubstructureRedirect` on the root and takes `WM_S0`, which is what `start_wm` does. Early clients are avoided by the session script not exporting `DISPLAY` before `xwm-ready` exists.
- `-shm` disables glamor (our compositor offers no dmabuf); X11 windows are plain `wl_shm` buffers. `-noreset` keeps the X server alive when the last client leaves (no `-terminate`).
- X11 events: `X11Wm` needs a calloop `LoopHandle`. The compositor thread keeps its own `poll(2)` loop; a calloop `EventLoop` is created beside it, its fd is one more entry in the poll set, and `dispatch(Some(0))` runs after each wake-up. The compositor still sleeps indefinitely when idle; the handshake retry adds a deadline only while `Link::Connecting`.
- If Xwayland dies, `XwmHandler::disconnected` removes its windows, clears the marker and the link returns to `Idle`; a new Xwayland connection starts over. Restarting Xwayland during a session is not done by the script (the session would need to re-export `DISPLAY`; it is stable at `:0`, so apps started later work).
- The user can disable it with `~/.config/androkern/no-xwayland`.

## Window manager role
- `winsurface.rs`: `Win.toplevel` is now a `WinSurface` (xdg toplevel or X11 window plus its associated `wl_surface`); render, input, popups, focus, close all use it unchanged. `flush_configures` branches: X11 windows get `X11Surface::configure(content rect)` (position = content origin on the desktop, so override-redirect menus a client places from its own position land beside it), maximized/fullscreen/activated state, no `WinSync` hold.
- A window is managed when both the X server mapped it and Xwayland associated its `wl_surface` (`xwayland_shell_v1`), in either order (`xwm::Pairing`). Unmap or destroy removes it (a re-map with the same surface shows it again).
- Chrome rules (`xwm::wants_chrome`): same title bar and grips as Wayland windows unless the client draws its own decorations (`_MOTIF_WM_HINTS`), is a splash screen or is fullscreen. Chrome is re-evaluated on a `MotifHints`/`WindowType` property change; `inner_sync_chrome` and `inner_commit` leave X11 windows alone (they use xdg-only state).
- Requests honoured: `map`, `configure` (answered with the managed geometry; unmapped windows get what they ask for), maximize/unmaximize, fullscreen, minimize, `_NET_WM_MOVERESIZE` move and resize (take over the pressed finger like `xdg_toplevel.move/resize`), close from our chrome (`WM_DELETE_WINDOW` through `X11Surface::close`), minimum size from `WM_NORMAL_HINTS`.
- Override-redirect windows and menu/tooltip/notification types (`xwm::role_of`) are popups: drawn at their X position in `all_popups` above every layer and window, hit-tested and given frame callbacks like xdg popups, never framed or focused.
- Focus: `inner_refocus` also activates the focused X11 window (`_NET_ACTIVE_WINDOW`) and raises it.
- Clipboard: `xwayland::XClipboard` is the hook for the clipboard fork (`Xwl::clipboard`, default `NoClipboard` refuses all selection access). Nothing is bridged yet.

## Environment in the session
With Xwayland up: `DISPLAY=:0`, `GDK_BACKEND=wayland,x11`, `QT_QPA_PLATFORM=wayland;xcb`, `SDL_VIDEODRIVER=wayland,x11` (Wayland first, X11 as fallback), Firefox stays on Wayland (`MOZ_ENABLE_WAYLAND=1`). Without it, the old Wayland-only values (X11-only apps do not start).

## Known limits
- X11 windows are scale 1: the compositor upscales them by the output scale (blurry at 2.5x). Telling X clients the scale (XSettings `Xft/DPI`, `Gdk/WindowScalingFactor` through `X11Wm::set_xsettings`) is a follow-up. X pixel coordinates equal logical desktop coordinates.
- Scale-to-fit transforms move a window's drawn position away from its X position; override-redirect menus of such windows can be offset.
- No title text on the chrome (no text rendering yet), no X cursor shapes (`X11Wm::set_cursor`), no clipboard, no drag and drop between X11 and Wayland, no `wl_touch` multi-touch XInput2 verification.
- `override_redirect` stacking follows map order, not `_NET_WM_STATE_ABOVE`/configure_notify restacking.

## Tests
`xwm.rs` (11 pure tests): roles, chrome rules, initial size, configure merging, the mapping model in both orders, the link retry and give-up state machine. Run `cargo test -p androkern_compositor`.

## To verify on device
1. `ANDROKERN_WM=inner`: the log (`logcat`, tag AndroKernCompositor) shows `xwayland: X server connected` then `window manager started`; `xwm-ready` appears in `/tmp/xdg`; `~/.cache/androkern-xwayland.log` is clean. If `-shm` is rejected by the packaged Xwayland, the script reports it and falls back.
2. `xterm`, `xeyes`, `xclock` (X11-only) start and appear with our title bar; `xmessage` and a GTK3 app with `GDK_BACKEND=x11`.
3. Menus (override-redirect) appear at the right place above windows, also for a moved window; tooltips; they close on click outside.
4. Move/resize/maximize/close by touch on an X11 window; client-requested move/resize (`_NET_WM_MOVERESIZE`, e.g. GTK CSD via X11).
5. Focus: typing goes to the focused X11 window, switching windows moves the keyboard focus; Firefox (Wayland) and an X11 app side by side.
6. Xwayland being killed mid-session: windows disappear and the compositor survives; later X11 apps fail cleanly.
7. Touch input to X11 clients (pointer emulation) and `MOZ_USE_XINPUT2` real touch with Firefox forced to X11 (`~/.config/androkern/firefox-x11`).
8. The 10 s wait does not delay session start noticeably; the abstract/file socket `/tmp/.X11-unix/X0` is reachable from the app process (SELinux: the app connects to a file in its own data dir, like the Wayland socket).

## Risks
- Xwayland without `-wm`: an X client could map a window before the window manager takes the root (the session script prevents it for the session's own clients). Window-manager state for already-mapped windows is not scanned after a restart.
- `X11Wm` panics if `xwm_state` is called with no manager (cannot happen: it is only called by `X11Wm` itself).
- The Smithay patch must be kept when updating Smithay (re-run `compositor/prepare-deps.sh`).
