// SPDX-License-Identifier: GPL-3.0-or-later
//! X11 apps in the inner window manager (cargo feature `xwayland`). Smithay's `X11Wm` is the X11 window manager; the X
//! server (`Xwayland`) runs in the guest, started by `androkern-session`, and connects to our *second* Wayland socket
//! (`wayland-xwl`), so everything that connects there is Xwayland (it gets `XWaylandClientData`, which makes the
//! `xwayland_shell_v1` global visible to it). We then connect to its X11 socket (`<rootfs>/tmp/.X11-unix/X0`, the file
//! the guest sees as `/tmp/.X11-unix/X0`) and run the window manager over that connection. No file descriptor crosses
//! the proot boundary. Pure decisions are in `xwm.rs`; design, protocol notes and device checks in docs/PHASE6-XWAYLAND.md.

use std::os::unix::net::UnixStream;
use std::path::PathBuf;
use std::sync::Arc;

use log::{info, warn};
use smithay::reexports::calloop::LoopHandle;
use smithay::reexports::wayland_server::protocol::wl_surface::WlSurface;
use smithay::reexports::wayland_server::{Client, DisplayHandle};
use smithay::utils::{Logical, Point, Rectangle};
use smithay::wayland::selection::SelectionTarget;
use smithay::wayland::xwayland_shell::{XWaylandShellHandler, XWaylandShellState};
use smithay::xwayland::xwm::{Reorder, ResizeEdge as XEdge, WmWindowProperty, WmWindowType, XwmId};
use smithay::xwayland::{X11Surface, X11Wm, XWaylandClientData, XwmHandler};

use crate::inner::ClientRequest;
use crate::pacing::{Clock, MonotonicClock};
use crate::responsive::Rect;
use crate::state::State;
use crate::winsurface::WinSurface;
use crate::wm::{Edges, PlaceState, Placement};
use crate::xwm::{self, Action, Kind, Link, Pairing, Role};

/// Xwayland state inside [`State`].
pub struct Xwl {
    pub shell: XWaylandShellState,
    pub wm: Option<X11Wm>,
    pub link: Link,
    pub client: Option<Client>,
    pub pairing: Pairing,
    /// Surfaces Xwayland associated with X11 windows, by X window id (the association can precede the map).
    surfaces: std::collections::HashMap<u32, WlSurface>,
    /// Known windows by id (new and override-redirect windows are reported before they are mapped).
    windows: std::collections::HashMap<u32, X11Surface>,
    /// Mapped popup-role windows (override-redirect menus and tooltips), bottom to top.
    pub popups: Vec<X11Surface>,
    handle: Option<LoopHandle<'static, State>>,
    /// Host path of Xwayland's X11 socket and of the marker the session script waits for.
    pub x_socket: Option<PathBuf>,
    pub ready_marker: Option<PathBuf>,
    /// Readiness probe of the X server (see `xwl_tick`): `PROBE_PENDING`, `PROBE_READY` or `PROBE_FAILED`.
    probe: Option<Arc<std::sync::atomic::AtomicU8>>,
}

/// A stopped compositor must not leave the marker behind: the doctor reports leftovers of a stopped session.
impl Drop for Xwl {
    fn drop(&mut self) {
        if let Some(m) = &self.ready_marker {
            let _ = std::fs::remove_file(m);
        }
    }
}

impl Xwl {
    pub fn new(dh: &DisplayHandle) -> Self {
        Self {
            shell: XWaylandShellState::new::<State>(dh),
            wm: None,
            link: Link::Idle,
            client: None,
            pairing: Pairing::default(),
            surfaces: Default::default(),
            windows: Default::default(),
            popups: Vec::new(),
            handle: None,
            x_socket: None,
            ready_marker: None,
            probe: None,
        }
    }
    pub fn running(&self) -> bool {
        self.wm.is_some()
    }
}

fn kind_of(w: &X11Surface) -> Option<Kind> {
    Some(match w.window_type()? {
        WmWindowType::Normal => Kind::Normal,
        WmWindowType::Dialog => Kind::Dialog,
        WmWindowType::Utility => Kind::Utility,
        WmWindowType::Splash => Kind::Splash,
        WmWindowType::Toolbar => Kind::Toolbar,
        WmWindowType::Menu | WmWindowType::DropdownMenu | WmWindowType::PopupMenu => Kind::Menu,
        WmWindowType::Tooltip => Kind::Tooltip,
        WmWindowType::Notification => Kind::Notification,
    })
}

fn rect_of(r: Rectangle<i32, Logical>) -> Rect {
    Rect::new(r.loc.x, r.loc.y, r.size.w, r.size.h)
}

fn to_rectangle(r: Rect) -> Rectangle<i32, Logical> {
    Rectangle::new((r.x, r.y).into(), (r.w, r.h).into())
}

/// Tells an X11 window where it is and what state it is in (called from `flush_configures` for every placement).
pub fn configure_x11(x: &X11Surface, p: &Placement, resizing: bool) {
    let _ = resizing;
    let want = to_rectangle(xwm::x_geometry(p.content));
    if x.geometry() != want {
        let _ = x.configure(want);
    }
    let max = p.state == PlaceState::Maximized;
    if x.is_maximized() != max {
        let _ = x.set_maximized(max);
    }
    if x.is_fullscreen() != p.fullscreen {
        let _ = x.set_fullscreen(p.fullscreen);
    }
    if x.is_activated() != p.activated {
        let _ = x.set_activated(p.activated);
    }
}

const PROBE_PENDING: u8 = 0;
const PROBE_READY: u8 = 1;
const PROBE_FAILED: u8 = 2;

/// Waits (on its own thread) until the X server answers the X11 connection setup. Xwayland accepts connections on its
/// socket before it is initialised, and it can only finish initialising by talking to this compositor over Wayland. The
/// window manager handshake (`X11Wm::start_wm`) blocks on the compositor thread until the server answers, so starting it
/// too early deadlocks the whole compositor: no client is ever served again. The probe takes the wait off that thread.
fn spawn_x_probe(path: PathBuf, out: Arc<std::sync::atomic::AtomicU8>) {
    use std::io::{Read, Write};
    use std::sync::atomic::Ordering;
    std::thread::spawn(move || {
        let r = (|| -> std::io::Result<()> {
            let mut s = UnixStream::connect(&path)?;
            s.set_read_timeout(Some(std::time::Duration::from_secs(20)))?;
            // Byte order 'l', protocol 11.0, no authorization.
            s.write_all(&[b'l', 0, 11, 0, 0, 0, 0, 0, 0, 0, 0, 0])?;
            let mut head = [0u8; 8];
            s.read_exact(&mut head)?;
            Ok(())
        })();
        out.store(
            if r.is_ok() { PROBE_READY } else { PROBE_FAILED },
            Ordering::Release,
        );
    });
}

impl State {
    /// Offers the clipboard text (`clipboard.offered`) to X11 clients: the compositor owns the X CLIPBOARD selection.
    pub fn xwl_offer_text(&mut self) {
        if let Some(wm) = self.xwl.wm.as_mut() {
            let mimes = crate::clipboard::X_TEXT_OFFER
                .iter()
                .map(|m| m.to_string())
                .collect();
            if let Err(e) = wm.new_selection(SelectionTarget::Clipboard, Some(mimes)) {
                warn!("xwayland: cannot offer the clipboard: {e}");
            }
        }
    }

    /// Starts reading the X11 client's selection into `fd` (the write end of a pipe the caller reads).
    pub fn xwl_request_selection(
        &mut self,
        ty: SelectionTarget,
        mime: String,
        fd: std::os::fd::OwnedFd,
    ) -> Result<(), String> {
        let handle = self.xwl.handle.clone().ok_or("no event loop")?;
        let wm = self.xwl.wm.as_mut().ok_or("no X window manager")?;
        wm.send_selection::<State>(ty, mime, fd, handle)
            .map_err(|e| e.to_string())
    }

    /// An X11 client pastes: writes the clipboard text we own (`Latin-1` for the `STRING` target).
    pub fn xwl_serve_selection(
        &mut self,
        ty: SelectionTarget,
        mime: &str,
        fd: std::os::fd::OwnedFd,
    ) {
        if ty != SelectionTarget::Clipboard {
            return; // dropping the fd: an empty transfer
        }
        let text = self.clipboard.offered.clone();
        let bytes = if mime == "STRING" {
            crate::clipboard::latin1_bytes(&text)
        } else if crate::clipboard::pick_mime(&[mime.to_owned()], false).is_some() {
            text.as_bytes().to_vec()
        } else {
            return;
        };
        std::thread::spawn(move || {
            crate::clipboard::write_all_timeout(fd, &bytes, crate::clipboard::TRANSFER_TIMEOUT)
        });
    }
}

impl State {
    /// Wires the Xwayland state to the calloop handle the compositor thread dispatches (X11 events arrive there) and to
    /// the host paths of the X11 socket and the ready marker (`socket_dir` is `<rootfs>/tmp/xdg`).
    pub fn xwl_setup(&mut self, handle: LoopHandle<'static, State>, socket_dir: &std::path::Path) {
        self.xwl.handle = Some(handle);
        self.xwl.x_socket = Some(socket_dir.join("../.X11-unix/X0"));
        let marker = socket_dir.join("xwm-ready");
        let _ = std::fs::remove_file(&marker);
        self.xwl.ready_marker = Some(marker);
    }

    /// A client connected to the Xwayland socket: it is the X server.
    pub fn xwl_client_connected(&mut self, stream: UnixStream) {
        match self
            .dh
            .clone()
            .insert_client(stream, Arc::new(XWaylandClientData::external()))
        {
            Ok(c) => {
                info!("xwayland: X server connected");
                self.xwl.client = Some(c);
                self.xwl.link = self.xwl.link.client_connected(MonotonicClock.now_ns());
            }
            Err(e) => warn!("xwayland: client rejected: {e}"),
        }
    }

    /// Wake-up time for the handshake retry.
    pub fn xwl_deadline(&self) -> Option<u64> {
        self.xwl.link.deadline()
    }

    /// Tries the X11 handshake when it is due: connects to Xwayland's socket and becomes the window manager.
    pub fn xwl_tick(&mut self, now: u64) {
        if !self.xwl.link.should_try(now) {
            return;
        }
        let (Some(path), Some(client), Some(handle)) = (
            self.xwl.x_socket.clone(),
            self.xwl.client.clone(),
            self.xwl.handle.clone(),
        ) else {
            return;
        };
        // Do not start the window manager before the server answers (see `spawn_x_probe`).
        match self.xwl.probe.clone() {
            None => {
                let out = Arc::new(std::sync::atomic::AtomicU8::new(PROBE_PENDING));
                spawn_x_probe(path, out.clone());
                self.xwl.probe = Some(out);
                self.xwl.link = self.xwl.link.wait_more(now);
                return;
            }
            Some(p) => match p.load(std::sync::atomic::Ordering::Acquire) {
                PROBE_PENDING => {
                    self.xwl.link = self.xwl.link.wait_more(now);
                    return;
                }
                PROBE_READY => self.xwl.probe = None,
                _ => {
                    self.xwl.probe = None;
                    self.xwl.link = self.xwl.link.attempt_failed(now);
                    return;
                }
            },
        }
        let attempt = UnixStream::connect(&path)
            .map_err(|e| e.to_string())
            .and_then(|s| X11Wm::start_wm(handle, s, client).map_err(|e| e.to_string()));
        match attempt {
            Ok(wm) => {
                info!("xwayland: window manager started on {}", path.display());
                self.xwl.wm = Some(wm);
                self.xwl.link = self.xwl.link.started();
                if let Some(m) = &self.xwl.ready_marker {
                    let _ = std::fs::write(m, b"ready\n");
                }
            }
            Err(e) => {
                let before = self.xwl.link;
                self.xwl.link = before.attempt_failed(now);
                if matches!(self.xwl.link, Link::Failed) {
                    warn!("xwayland: giving up on {}: {e}", path.display());
                }
            }
        }
    }

    /// Keyboard focus changed: the focused X11 window is activated, every other one is not.
    pub fn xwl_sync_focus(&mut self) {
        let focus = self.inner.wm.focused();
        for w in &self.windows {
            if let Some(x) = w.toplevel.x11() {
                let on = Some(w.id) == focus;
                if x.is_activated() != on {
                    let _ = x.set_activated(on);
                }
                if on {
                    if let Some(wm) = self.xwl.wm.as_mut() {
                        let _ = wm.raise_window(x);
                    }
                }
            }
        }
    }

    /// Override-redirect windows, front-most first, with the screen position of their origin (X root coordinates are
    /// desktop coordinates, because managed windows are told their content origin).
    pub fn xwl_popups(&self) -> Vec<(WlSurface, Point<f64, Logical>)> {
        self.xwl
            .popups
            .iter()
            .rev()
            .filter_map(|x| {
                let g = x.geometry();
                x.wl_surface()
                    .map(|s| (s, (g.loc.x as f64, g.loc.y as f64).into()))
            })
            .collect()
    }

    fn xwl_show(&mut self, window: X11Surface) {
        let id = window.window_id();
        let Some(wl) = self
            .xwl
            .surfaces
            .get(&id)
            .cloned()
            .or_else(|| window.wl_surface())
        else {
            return;
        };
        let kind = kind_of(&window);
        match xwm::role_of(window.is_override_redirect(), kind) {
            Role::Popup => {
                self.xwl.popups.retain(|p| p.window_id() != id);
                self.xwl.popups.push(window);
                self.dirty = true;
            }
            Role::Managed => self.xwl_new_managed(window, wl, kind),
        }
    }

    fn xwl_new_managed(&mut self, window: X11Surface, wl: WlSurface, kind: Option<Kind>) {
        if self.windows.iter().any(|w| w.toplevel.wl_surface() == &wl) {
            return;
        }
        let id = self.inner.next_id;
        self.inner.next_id += 1;
        let l = *self.inner.wm.layout();
        let usable = (l.usable.w, (l.usable.h - l.chrome.title_h).max(1));
        let g = window.geometry();
        let hint = xwm::initial_content(
            (g.size.w, g.size.h),
            window.min_size().map(|s| (s.w, s.h)),
            usable,
        );
        self.inner.wm.add(id, hint);
        self.inner
            .wm
            .set_min(id, window.min_size().map(|s| (s.w, s.h)));
        self.inner.wm.set_chrome(
            id,
            xwm::wants_chrome(window.is_decorated(), kind, window.is_fullscreen()),
        );
        self.inner.wm.focus(id);
        self.inner.switcher = false;
        self.windows.push(crate::state::Win {
            toplevel: WinSurface::X11 {
                window: window.clone(),
                wl,
            },
            rect: crate::layout::Rect {
                x: 0,
                y: 0,
                w: 0,
                h: 0,
            },
            id,
            sync: Default::default(),
            deco: crate::wm::Deco::Server,
            csd_hint: false,
        });
        if let Some(p) = self.inner.wm.place().into_iter().find(|p| p.id == id) {
            let _ = window.configure(to_rectangle(xwm::x_geometry(p.content)));
        }
        self.inner_refocus();
        self.dirty = true;
        info!("xwayland: window {id} ({} windows)", self.windows.len());
    }

    fn xwl_hide(&mut self, window: &X11Surface) {
        let wid = window.window_id();
        self.xwl.popups.retain(|p| p.window_id() != wid);
        let found = self
            .windows
            .iter()
            .find(|w| w.toplevel.x11().is_some_and(|x| x.window_id() == wid))
            .map(|w| w.id);
        if let Some(id) = found {
            self.inner_remove_window(id);
        }
        self.dirty = true;
    }

    fn xwl_apply(&mut self, a: Action, window: X11Surface) {
        match a {
            Action::Show => self.xwl_show(window),
            Action::Hide => self.xwl_hide(&window),
            Action::None => {}
        }
    }

    fn xwl_id_of(&self, window: &X11Surface) -> Option<u64> {
        let wid = window.window_id();
        self.windows
            .iter()
            .find(|w| w.toplevel.x11().is_some_and(|x| x.window_id() == wid))
            .map(|w| w.id)
    }

    /// Frame callbacks and presentation feedback also go to X11 popups.
    pub fn xwl_popup_surfaces(&self) -> Vec<WlSurface> {
        self.xwl
            .popups
            .iter()
            .filter_map(|p| p.wl_surface())
            .collect()
    }
}

impl XWaylandShellHandler for State {
    fn xwayland_shell_state(&mut self) -> &mut XWaylandShellState {
        &mut self.xwl.shell
    }

    fn surface_associated(&mut self, _xwm: XwmId, wl_surface: WlSurface, window: X11Surface) {
        let id = window.window_id();
        self.xwl.surfaces.insert(id, wl_surface);
        let a = self.xwl.pairing.associated(id);
        self.xwl_apply(a, window);
    }
}

impl XwmHandler for State {
    fn xwm_state(&mut self, _xwm: XwmId) -> &mut X11Wm {
        self.xwl
            .wm
            .as_mut()
            .expect("xwm_state called without a window manager")
    }

    fn new_window(&mut self, _xwm: XwmId, window: X11Surface) {
        self.xwl.windows.insert(window.window_id(), window);
    }

    fn new_override_redirect_window(&mut self, _xwm: XwmId, window: X11Surface) {
        self.xwl.windows.insert(window.window_id(), window);
    }

    fn map_window_request(&mut self, _xwm: XwmId, window: X11Surface) {
        if let Err(e) = window.set_mapped(true) {
            warn!("xwayland: map failed: {e}");
            return;
        }
        let a = self.xwl.pairing.mapped(window.window_id());
        self.xwl_apply(a, window);
    }

    fn mapped_override_redirect_window(&mut self, _xwm: XwmId, window: X11Surface) {
        let a = self.xwl.pairing.mapped(window.window_id());
        self.xwl_apply(a, window);
    }

    fn unmapped_window(&mut self, _xwm: XwmId, window: X11Surface) {
        let a = self.xwl.pairing.unmapped(window.window_id());
        self.xwl_apply(a, window);
    }

    fn destroyed_window(&mut self, _xwm: XwmId, window: X11Surface) {
        let id = window.window_id();
        let a = self.xwl.pairing.destroyed(id);
        self.xwl.windows.remove(&id);
        self.xwl.surfaces.remove(&id);
        self.xwl_apply(a, window);
    }

    fn configure_request(
        &mut self,
        _xwm: XwmId,
        window: X11Surface,
        x: Option<i32>,
        y: Option<i32>,
        w: Option<u32>,
        h: Option<u32>,
        _reorder: Option<Reorder>,
    ) {
        if window.is_override_redirect() {
            return;
        }
        if self.xwl_id_of(&window).is_some() {
            // Mapped and managed: the window manager decides size and place; answer with the current geometry (ICCCM).
            let _ = window.configure(None);
        } else {
            let want = xwm::merge_request(rect_of(window.geometry()), x, y, w, h);
            let _ = window.configure(to_rectangle(want));
        }
    }

    fn configure_notify(
        &mut self,
        _xwm: XwmId,
        _window: X11Surface,
        _geometry: Rectangle<i32, Logical>,
        _above: Option<u32>,
    ) {
        // Override-redirect windows move themselves; their geometry is read when drawing.
        self.dirty = true;
    }

    fn property_notify(&mut self, _xwm: XwmId, window: X11Surface, property: WmWindowProperty) {
        let Some(id) = self.xwl_id_of(&window) else {
            return;
        };
        match property {
            WmWindowProperty::MotifHints | WmWindowProperty::WindowType => {
                let on = xwm::wants_chrome(
                    window.is_decorated(),
                    kind_of(&window),
                    window.is_fullscreen(),
                );
                self.inner.wm.set_chrome(id, on);
            }
            WmWindowProperty::NormalHints => {
                self.inner
                    .wm
                    .set_min(id, window.min_size().map(|s| (s.w, s.h)));
            }
            _ => return,
        }
        self.dirty = true;
    }

    fn maximize_request(&mut self, _xwm: XwmId, window: X11Surface) {
        if let Some(id) = self.xwl_id_of(&window) {
            self.inner_client_state_id(id, ClientRequest::Maximize(true));
        }
    }
    fn unmaximize_request(&mut self, _xwm: XwmId, window: X11Surface) {
        if let Some(id) = self.xwl_id_of(&window) {
            self.inner_client_state_id(id, ClientRequest::Maximize(false));
        }
    }
    fn fullscreen_request(&mut self, _xwm: XwmId, window: X11Surface) {
        if let Some(id) = self.xwl_id_of(&window) {
            self.inner_client_state_id(id, ClientRequest::Fullscreen(true));
        }
    }
    fn unfullscreen_request(&mut self, _xwm: XwmId, window: X11Surface) {
        if let Some(id) = self.xwl_id_of(&window) {
            self.inner_client_state_id(id, ClientRequest::Fullscreen(false));
        }
    }
    fn minimize_request(&mut self, _xwm: XwmId, window: X11Surface) {
        if let Some(id) = self.xwl_id_of(&window) {
            self.inner_client_state_id(id, ClientRequest::Minimize);
        }
    }

    fn resize_request(&mut self, _xwm: XwmId, window: X11Surface, _button: u32, edge: XEdge) {
        let Some(id) = self.xwl_id_of(&window) else {
            return;
        };
        let Some(wl) = window.wl_surface() else {
            return;
        };
        let e = match edge {
            XEdge::Top => Edges {
                top: true,
                ..Default::default()
            },
            XEdge::Bottom => Edges {
                bottom: true,
                ..Default::default()
            },
            XEdge::Left => Edges {
                left: true,
                ..Default::default()
            },
            XEdge::Right => Edges {
                right: true,
                ..Default::default()
            },
            XEdge::TopLeft => Edges {
                top: true,
                left: true,
                ..Default::default()
            },
            XEdge::TopRight => Edges {
                top: true,
                right: true,
                ..Default::default()
            },
            XEdge::BottomLeft => Edges {
                bottom: true,
                left: true,
                ..Default::default()
            },
            XEdge::BottomRight => Edges {
                bottom: true,
                right: true,
                ..Default::default()
            },
        };
        self.inner_client_drag_id(id, wl, Some(e));
    }

    fn move_request(&mut self, _xwm: XwmId, window: X11Surface, _button: u32) {
        let Some(id) = self.xwl_id_of(&window) else {
            return;
        };
        let Some(wl) = window.wl_surface() else {
            return;
        };
        self.inner_client_drag_id(id, wl, None);
    }

    fn allow_selection_access(&mut self, _xwm: XwmId, selection: SelectionTarget) -> bool {
        // Only CLIPBOARD is bridged (the primary selection stays inside X11, see clipboard.rs).
        selection == SelectionTarget::Clipboard
    }
    fn send_selection(
        &mut self,
        _xwm: XwmId,
        selection: SelectionTarget,
        mime_type: String,
        fd: std::os::fd::OwnedFd,
    ) {
        self.xwl_serve_selection(selection, &mime_type, fd);
    }
    fn new_selection(&mut self, _xwm: XwmId, selection: SelectionTarget, mime_types: Vec<String>) {
        self.clipboard_x_selection(selection, Some(mime_types));
    }
    fn cleared_selection(&mut self, _xwm: XwmId, selection: SelectionTarget) {
        self.clipboard_x_selection(selection, None);
    }

    fn disconnected(&mut self, _xwm: XwmId) {
        warn!("xwayland: X server connection lost");
        let ids: Vec<_> = self
            .windows
            .iter()
            .filter(|w| w.toplevel.is_x11())
            .map(|w| w.id)
            .collect();
        for id in ids {
            self.inner_remove_window(id);
        }
        self.xwl.popups.clear();
        self.xwl.pairing = Pairing::default();
        self.xwl.surfaces.clear();
        self.xwl.windows.clear();
        self.xwl.wm = None;
        self.xwl.client = None;
        self.xwl.link = self.xwl.link.client_gone();
        if let Some(m) = &self.xwl.ready_marker {
            let _ = std::fs::remove_file(m);
        }
        self.dirty = true;
    }
}

smithay::delegate_xwayland_shell!(State);
