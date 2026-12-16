// SPDX-License-Identifier: GPL-3.0-or-later
//! The single compositor state type and the Wayland protocol handlers.
//!
//! Globals: wl_compositor + wl_subcompositor, xdg_wm_base (toplevels and popups), wl_shm, wl_seat (pointer, touch and,
//! when xkb data is available, keyboard), wl_output + xdg_output, wl_data_device_manager, wp_viewporter,
//! wp_fractional_scale_manager_v1 and wp_presentation. Coordinates in this file are logical unless a name says `_px`.

use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};

use log::{info, warn};
use smithay::backend::renderer::utils::on_commit_buffer_handler;
use smithay::delegate_compositor;
use smithay::delegate_data_device;
use smithay::delegate_fractional_scale;
use smithay::delegate_layer_shell;
use smithay::delegate_output;
use smithay::delegate_presentation;
use smithay::delegate_seat;
use smithay::delegate_shm;
use smithay::delegate_viewporter;
use smithay::delegate_xdg_decoration;
use smithay::delegate_xdg_shell;
use smithay::desktop::{PopupKind, PopupManager};
use smithay::input::pointer::CursorImageStatus;
use smithay::input::{Seat, SeatHandler, SeatState};
use smithay::output::{Mode, Output, PhysicalProperties, Scale, Subpixel};
use smithay::reexports::wayland_protocols::xdg::shell::server::xdg_toplevel;
use smithay::reexports::wayland_server::backend::{ClientData, ClientId, DisconnectReason};
use smithay::reexports::wayland_server::protocol::wl_buffer;
use smithay::reexports::wayland_server::protocol::wl_seat::WlSeat;
use smithay::reexports::wayland_server::protocol::wl_surface::WlSurface;
use smithay::reexports::wayland_server::{Client, DisplayHandle, Resource};
use smithay::utils::{Serial, Transform, SERIAL_COUNTER};
use smithay::wayland::buffer::BufferHandler;
use smithay::wayland::compositor::{
    with_states, CompositorClientState, CompositorHandler, CompositorState,
};
use smithay::wayland::fractional_scale::{
    with_fractional_scale, FractionalScaleHandler, FractionalScaleManagerState,
};
use smithay::wayland::output::{OutputHandler, OutputManagerState};
use smithay::wayland::presentation::PresentationState;
use smithay::wayland::selection::data_device::{
    set_data_device_focus, ClientDndGrabHandler, DataDeviceHandler, DataDeviceState,
    ServerDndGrabHandler,
};
use smithay::wayland::selection::{SelectionHandler, SelectionSource, SelectionTarget};
use smithay::wayland::shell::wlr_layer::{Layer, WlrLayerShellHandler, WlrLayerShellState};
use smithay::wayland::shell::xdg::decoration::{XdgDecorationHandler, XdgDecorationState};
use smithay::wayland::shell::xdg::{
    PopupSurface, PositionerState, ToplevelSurface, XdgShellHandler, XdgShellState,
};
use smithay::wayland::shm::{ShmHandler, ShmState};
use smithay::wayland::viewporter::ViewporterState;

use crate::inner::Inner;
use crate::layout::{layout, Rect};
use crate::resize::WinSync;
use crate::stats::FrameStats;

pub struct ClientState {
    pub compositor: CompositorClientState,
    /// Number of connected clients, shared with `nativeStats`.
    count: Arc<AtomicUsize>,
    /// Whether the inner window manager is on: gates the layer-shell and decoration globals.
    pub inner_wm: bool,
}

impl ClientData for ClientState {
    fn initialized(&self, _id: ClientId) {
        self.count.fetch_add(1, Ordering::Relaxed);
    }
    fn disconnected(&self, id: ClientId, reason: DisconnectReason) {
        match &reason {
            DisconnectReason::ConnectionClosed => info!("client {id:?} disconnected"),
            DisconnectReason::ProtocolError(e) => {
                warn!("client {id:?} killed for a protocol error: {e:?}")
            }
        }
        self.count.fetch_sub(1, Ordering::Relaxed);
    }
}

/// A toplevel and where the layout policy put it (logical pixels).
pub struct Win {
    pub toplevel: crate::winsurface::WinSurface,
    pub rect: Rect,
    /// Id in the inner window manager (`inner.rs`); unused in nested mode.
    pub id: u64,
    pub sync: WinSync,
    /// What the client negotiated through xdg-decoration (inner mode).
    pub deco: crate::wm::Deco,
    /// The client asked for an interactive move or resize, so it draws its own decoration.
    pub csd_hint: bool,
}

pub struct State {
    pub dh: DisplayHandle,
    pub compositor_state: CompositorState,
    pub xdg_shell_state: XdgShellState,
    pub shm_state: ShmState,
    pub seat_state: SeatState<State>,
    pub data_device_state: DataDeviceState,
    pub output_manager_state: OutputManagerState,
    pub viewporter_state: ViewporterState,
    pub fractional_scale_state: FractionalScaleManagerState,
    pub presentation_state: PresentationState,
    pub layer_shell_state: WlrLayerShellState,
    pub decoration_state: XdgDecorationState,
    pub popups: PopupManager,
    pub seat: Seat<State>,
    pub output: Output,
    /// Bottom to top: the last entry is the focused, topmost window.
    pub windows: Vec<Win>,
    pub size_px: (i32, i32),
    pub scale: f64,
    /// Set by handlers when the next vsync needs a frame; the loop reads and clears it.
    pub dirty: bool,
    /// Shared with `nativeStats`, which reads it from the JNI thread.
    pub stats: Arc<Mutex<FrameStats>>,
    /// Legacy touch-to-pointer stub used by the inner WM touch path. Always false: Phase 4 gestures (Kotlin) drive the pointer.
    pub pointer_emulation: bool,
    /// The inner window manager (`ANDROKERN_WM=inner`); inactive in the default nested-labwc mode.
    pub inner: Inner,
    /// Window chrome theme (Look Studio); the built-in look until the app pushes one.
    pub chrome: crate::chrome_theme::ChromeTheme,
    /// Draw the demo windows of `nativeChromePreview`.
    pub chrome_preview: bool,
    /// Window manager to go back to when the preview switched to the inner one itself.
    pub preview_restore_nested: bool,
    /// Density of the last `set_output`, kept so the preview can start the inner window manager late.
    pub last_dpi: i32,
    pub refresh_hz: f32,
    /// `zwp_text_input_v3` objects and the last state published to the Android side.
    pub text_inputs: crate::textinput::TextInputs,
    /// Receives the focused text field's state whenever it changes (the JNI bridge on Android).
    pub ime_sink: Option<Box<dyn FnMut(crate::ime::ImeState)>>,
    /// What the client asked the pointer to look like (`wl_pointer.set_cursor`); drawn by the inner window manager.
    pub cursor: CursorImageStatus,
    /// Touch-grab zones (x0, y0, x1, y1 in physical px) for the Android gesture layer, see `publish_grips`.
    pub grips: Arc<Mutex<Vec<[i32; 4]>>>,
    /// Clipboard sharing with Android (`clipboard.rs`).
    pub clipboard: crate::clipboard::Clipboard,
    /// Xwayland: the X11 window manager role (inner window manager only), see xwayland.rs.
    #[cfg(feature = "xwayland")]
    pub xwl: crate::xwayland::Xwl,
}

/// 1/120 steps, the granularity wp_fractional_scale uses.
pub fn snap_scale(s: f64) -> f64 {
    ((s.clamp(1.0, 4.0)) * 120.0).round() / 120.0
}

/// Android density (dpi) to a compositor scale: 160 dpi is 1.0.
pub fn scale_for_dpi(dpi: i32) -> f64 {
    if dpi <= 0 {
        1.0
    } else {
        snap_scale(dpi as f64 / 160.0)
    }
}

impl State {
    /// `xkb_root` is searched for keyboard data when the environment does not provide it (see `keyboard`).
    pub fn new(
        dh: &DisplayHandle,
        size_px: (i32, i32),
        dpi: i32,
        refresh_hz: f32,
        xkb_root: Option<&str>,
    ) -> State {
        let output = Output::new(
            "android-0".into(),
            PhysicalProperties {
                size: (0, 0).into(),
                subpixel: Subpixel::Unknown,
                make: "AndroKern".into(),
                model: "Display".into(),
            },
        );
        let _ = output.create_global::<State>(dh);
        crate::textinput::create_global(dh);
        let mut seat_state = SeatState::new();
        let mut seat = seat_state.new_wl_seat(dh, "seat0");
        let _ = seat.add_pointer();
        seat.add_touch();
        add_keyboard(&mut seat, xkb_root);

        let mut s = State {
            dh: dh.clone(),
            compositor_state: CompositorState::new::<State>(dh),
            xdg_shell_state: XdgShellState::new::<State>(dh),
            shm_state: ShmState::new::<State>(dh, vec![]),
            seat_state,
            data_device_state: DataDeviceState::new::<State>(dh),
            output_manager_state: OutputManagerState::new_with_xdg_output::<State>(dh),
            viewporter_state: ViewporterState::new::<State>(dh),
            fractional_scale_state: FractionalScaleManagerState::new::<State>(dh),
            // CLOCK_MONOTONIC: the clock of Choreographer timestamps.
            presentation_state: PresentationState::new::<State>(dh, libc::CLOCK_MONOTONIC as u32),
            // The layer-shell and decoration globals exist only when the inner window manager runs: in nested mode the
            // only client is labwc, which has no use for them.
            layer_shell_state: WlrLayerShellState::new_with_filter::<State, _>(dh, |c| {
                c.get_data::<ClientState>().is_some_and(|d| d.inner_wm)
            }),
            decoration_state: XdgDecorationState::new_with_filter::<State, _>(dh, |c| {
                c.get_data::<ClientState>().is_some_and(|d| d.inner_wm)
            }),
            popups: PopupManager::default(),
            seat,
            output,
            windows: Vec::new(),
            size_px: (0, 0),
            scale: 1.0,
            dirty: false,
            stats: Arc::new(Mutex::new(FrameStats::new())),
            pointer_emulation: false,
            inner: Inner::new(),
            chrome: Default::default(),
            chrome_preview: false,
            preview_restore_nested: false,
            last_dpi: dpi,
            refresh_hz: 60.0,
            text_inputs: Default::default(),
            ime_sink: None,
            cursor: CursorImageStatus::default_named(),
            grips: Arc::new(Mutex::new(Vec::new())),
            clipboard: crate::clipboard::Clipboard::new(dh),
            #[cfg(feature = "xwayland")]
            xwl: crate::xwayland::Xwl::new(dh),
        };
        s.set_output(size_px, dpi, refresh_hz);
        s
    }

    pub fn logical_size(&self) -> (i32, i32) {
        (
            (self.size_px.0 as f64 / self.scale).round() as i32,
            (self.size_px.1 as f64 / self.scale).round() as i32,
        )
    }

    /// New physical size, density or refresh rate: updates the output, tells clients their preferred scale and
    /// re-lays out the windows.
    pub fn set_output(&mut self, size_px: (i32, i32), dpi: i32, refresh_hz: f32) {
        self.last_dpi = dpi;
        if self.inner.active {
            self.inner_set_display(size_px, dpi, refresh_hz);
            return;
        }
        self.refresh_hz = refresh_hz;
        self.size_px = (size_px.0.max(1), size_px.1.max(1));
        self.scale = scale_for_dpi(dpi);
        let hz = if refresh_hz >= 1.0 { refresh_hz } else { 60.0 };
        let mode = Mode {
            size: self.size_px.into(),
            refresh: (hz * 1000.0).round() as i32,
        };
        self.output.change_current_state(
            Some(mode),
            Some(Transform::Normal),
            Some(Scale::Fractional(self.scale)),
            Some((0, 0).into()),
        );
        self.output.set_preferred(mode);
        let scale = self.scale;
        for w in &self.windows {
            announce_scale(w.toplevel.wl_surface(), scale);
        }
        self.relayout();
        self.dirty = true;
        info!(
            "output {}x{} px, scale {:.3}, {:.1} Hz",
            self.size_px.0, self.size_px.1, self.scale, hz
        );
    }

    /// Applies the layout policy and sends configures for windows whose size or state changed.
    pub fn relayout(&mut self) {
        if self.inner.active {
            self.dirty = true;
            return;
        }
        let placements = layout(self.logical_size(), self.windows.len());
        let top = self.windows.len().saturating_sub(1);
        for (i, (w, p)) in self.windows.iter_mut().zip(placements).enumerate() {
            w.rect = p.rect;
            let active = i == top;
            let Some(tl) = w.toplevel.xdg().cloned() else {
                continue;
            };
            tl.with_pending_state(|s| {
                s.size = Some((p.rect.w, p.rect.h).into());
                if p.maximized {
                    s.states.set(xdg_toplevel::State::Maximized)
                } else {
                    s.states.unset(xdg_toplevel::State::Maximized)
                };
                if active {
                    s.states.set(xdg_toplevel::State::Activated)
                } else {
                    s.states.unset(xdg_toplevel::State::Activated)
                };
            });
            if tl.is_initial_configure_sent() {
                tl.send_pending_configure();
            }
        }
        self.dirty = true;
    }

    /// Gives keyboard focus to the topmost window (or nobody).
    pub fn refocus(&mut self) {
        if self.inner.active {
            self.inner_refocus();
            return;
        }
        let focus = self.windows.last().map(|w| w.toplevel.wl_surface().clone());
        if let Some(kb) = self.seat.get_keyboard() {
            kb.set_focus(self, focus, SERIAL_COUNTER.next_serial());
        }
    }

    /// Brings the window owning `surface` to the top.
    pub fn raise(&mut self, surface: &WlSurface) {
        if self.inner.active {
            return; // the inner window manager raises through its own hit-testing
        }
        if let Some(i) = self
            .windows
            .iter()
            .position(|w| w.toplevel.wl_surface() == surface)
        {
            if i + 1 != self.windows.len() {
                let w = self.windows.remove(i);
                self.windows.push(w);
                self.relayout();
                self.refocus();
            }
        }
    }
}

/// Keyboard needs xkb data files at runtime. Android has none, so look in `XKB_CONFIG_ROOT`, then the guest's
/// `/usr/share/X11/xkb` (the xkb-data package comes with the desktop add-on). Without data the seat simply has no
/// keyboard capability; `nativeKey` is then ignored.
fn add_keyboard(seat: &mut Seat<State>, xkb_root: Option<&str>) {
    if std::env::var_os("XKB_CONFIG_ROOT").is_none() {
        if let Some(root) = xkb_root.filter(|r| std::path::Path::new(r).join("rules").is_dir()) {
            std::env::set_var("XKB_CONFIG_ROOT", root);
        }
    }
    match seat.add_keyboard(Default::default(), 300, 30) {
        Ok(_) => info!("keyboard ready"),
        Err(e) => warn!("no keyboard (xkb data missing?): {e:?}"),
    }
}

pub(crate) fn announce_scale(surface: &WlSurface, scale: f64) {
    with_states(surface, |states| {
        with_fractional_scale(states, |fs| fs.set_preferred_scale(scale))
    });
}

// ---------------------------------------------------------------- compositor, buffers, shm

impl CompositorHandler for State {
    fn compositor_state(&mut self) -> &mut CompositorState {
        &mut self.compositor_state
    }

    fn client_compositor_state<'a>(&self, client: &'a Client) -> &'a CompositorClientState {
        #[cfg(feature = "xwayland")]
        if let Some(x) = client.get_data::<smithay::xwayland::XWaylandClientData>() {
            return &x.compositor_state;
        }
        match client.get_data::<ClientState>() {
            Some(c) => &c.compositor,
            // Every client is inserted with ClientState (see the accept loop); anything else is a bug, not a crash.
            None => {
                static FALLBACK: std::sync::OnceLock<CompositorClientState> =
                    std::sync::OnceLock::new();
                FALLBACK.get_or_init(CompositorClientState::default)
            }
        }
    }

    fn commit(&mut self, surface: &WlSurface) {
        on_commit_buffer_handler::<Self>(surface);
        self.popups.commit(surface);
        if self.inner.active {
            self.inner_commit(surface);
        }
        self.stats.lock().unwrap_or_else(|e| e.into_inner()).commits += 1;
        self.dirty = true;
    }
}

impl BufferHandler for State {
    fn buffer_destroyed(&mut self, _buffer: &wl_buffer::WlBuffer) {}
}

impl ShmHandler for State {
    fn shm_state(&self) -> &ShmState {
        &self.shm_state
    }
}

impl OutputHandler for State {}

// ---------------------------------------------------------------- seat and selection

impl SeatHandler for State {
    type KeyboardFocus = WlSurface;
    type PointerFocus = WlSurface;
    type TouchFocus = WlSurface;

    fn seat_state(&mut self) -> &mut SeatState<State> {
        &mut self.seat_state
    }

    fn focus_changed(&mut self, seat: &Seat<State>, focused: Option<&WlSurface>) {
        let client = focused.and_then(|s| self.dh.get_client(s.id()).ok());
        set_data_device_focus(&self.dh, seat, client.clone());
        // Without this, primary-selection devices never see a selection (middle-click / Shift+Insert paste).
        smithay::wayland::selection::primary_selection::set_primary_focus(&self.dh, seat, client);
        self.text_input_focus(focused);
    }

    fn cursor_image(&mut self, _seat: &Seat<State>, image: CursorImageStatus) {
        self.cursor = image;
        self.dirty = true;
    }
}

impl SelectionHandler for State {
    type SelectionUserData = ();

    fn new_selection(
        &mut self,
        ty: SelectionTarget,
        source: Option<SelectionSource>,
        _seat: Seat<State>,
    ) {
        self.clipboard_new_selection(ty, source);
    }

    fn send_selection(
        &mut self,
        ty: SelectionTarget,
        mime_type: String,
        fd: std::os::fd::OwnedFd,
        _seat: Seat<State>,
        _user_data: &(),
    ) {
        self.clipboard_send_selection(ty, &mime_type, fd);
    }
}

impl DataDeviceHandler for State {
    fn data_device_state(&self) -> &DataDeviceState {
        &self.data_device_state
    }
}

impl ClientDndGrabHandler for State {}
impl ServerDndGrabHandler for State {}

impl FractionalScaleHandler for State {
    fn new_fractional_scale(&mut self, surface: WlSurface) {
        announce_scale(&surface, self.client_scale());
    }
}

// ---------------------------------------------------------------- xdg shell

impl State {
    /// Tracks a popup and answers its initial commit with a configure carrying the placed geometry.
    fn track_and_configure_popup(&mut self, popup: PopupSurface) {
        if let Err(e) = self.popups.track_popup(PopupKind::Xdg(popup.clone())) {
            warn!("popup not tracked: {e}");
        }
        if !popup.is_initial_configure_sent() {
            let _ = popup.send_configure();
        }
    }
}

impl XdgShellHandler for State {
    fn xdg_shell_state(&mut self) -> &mut XdgShellState {
        &mut self.xdg_shell_state
    }

    fn new_toplevel(&mut self, surface: ToplevelSurface) {
        if self.inner.active {
            self.inner_new_toplevel(surface);
            return;
        }
        announce_scale(surface.wl_surface(), self.scale);
        self.windows.push(Win {
            toplevel: surface.clone().into(),
            rect: Rect {
                x: 0,
                y: 0,
                w: 0,
                h: 0,
            },
            id: 0,
            sync: WinSync::default(),
            deco: Default::default(),
            csd_hint: false,
        });
        self.relayout();
        // relayout only sends for windows that already had their first configure; this is the first one.
        surface.send_configure();
        self.refocus();
        info!("new toplevel ({} windows)", self.windows.len());
    }

    fn toplevel_destroyed(&mut self, surface: ToplevelSurface) {
        if self.inner.active {
            self.inner_toplevel_destroyed(&surface);
            return;
        }
        self.windows.retain(|w| !w.toplevel.is_xdg(&surface));
        self.relayout();
        self.refocus();
        info!("toplevel destroyed ({} windows)", self.windows.len());
    }

    fn move_request(&mut self, surface: ToplevelSurface, _seat: WlSeat, _serial: Serial) {
        self.inner_client_drag(&surface, None);
    }

    fn resize_request(
        &mut self,
        surface: ToplevelSurface,
        _seat: WlSeat,
        _serial: Serial,
        edges: xdg_toplevel::ResizeEdge,
    ) {
        self.inner_client_drag(&surface, Some(crate::inner::edges_from_xdg(edges)));
    }

    fn show_window_menu(
        &mut self,
        _surface: ToplevelSurface,
        _seat: WlSeat,
        _serial: Serial,
        _location: smithay::utils::Point<i32, smithay::utils::Logical>,
    ) {
        // No window menu: maximize, minimize and close are in the switcher and on the server-side title bar.
        info!("inner: show_window_menu ignored");
    }

    fn maximize_request(&mut self, surface: ToplevelSurface) {
        if self.inner.active {
            self.inner_client_state(&surface, crate::inner::ClientRequest::Maximize(true));
        } else {
            surface.send_configure();
        }
    }

    fn unmaximize_request(&mut self, surface: ToplevelSurface) {
        if self.inner.active {
            self.inner_client_state(&surface, crate::inner::ClientRequest::Maximize(false));
        }
    }

    fn fullscreen_request(
        &mut self,
        surface: ToplevelSurface,
        _output: Option<smithay::reexports::wayland_server::protocol::wl_output::WlOutput>,
    ) {
        if self.inner.active {
            self.inner_client_state(&surface, crate::inner::ClientRequest::Fullscreen(true));
        } else {
            surface.send_configure();
        }
    }

    fn unfullscreen_request(&mut self, surface: ToplevelSurface) {
        if self.inner.active {
            self.inner_client_state(&surface, crate::inner::ClientRequest::Fullscreen(false));
        }
    }

    fn minimize_request(&mut self, surface: ToplevelSurface) {
        if self.inner.active {
            self.inner_client_state(&surface, crate::inner::ClientRequest::Minimize);
        }
    }

    fn new_popup(&mut self, surface: PopupSurface, positioner: PositionerState) {
        if self.inner.active {
            // A popup of a layer surface has no parent yet; the layer-shell handler places it once it is known.
            if let Some(parent) = surface.get_parent_surface() {
                self.inner_place_popup(&surface, &parent, Some(positioner));
                self.track_and_configure_popup(surface);
            }
            self.dirty = true;
            return;
        }
        surface.with_pending_state(|s| s.geometry = positioner.get_geometry());
        if let Err(e) = self.popups.track_popup(PopupKind::Xdg(surface)) {
            warn!("popup not tracked: {e}");
        }
        self.dirty = true;
    }

    fn reposition_request(
        &mut self,
        surface: PopupSurface,
        positioner: PositionerState,
        token: u32,
    ) {
        if self.inner.active {
            if let Some(parent) = surface.get_parent_surface() {
                self.inner_place_popup(&surface, &parent, Some(positioner));
            }
        } else {
            surface.with_pending_state(|s| {
                s.geometry = positioner.get_geometry();
                s.positioner = positioner;
            });
        }
        surface.send_repositioned(token);
        self.dirty = true;
    }

    fn grab(&mut self, _surface: PopupSurface, _seat: WlSeat, _serial: Serial) {
        // Popup grabs (click outside to dismiss) arrive with the real input work in Phase 4.
    }
}

// ---------------------------------------------------------------- layer shell and decorations (inner window manager)

impl WlrLayerShellHandler for State {
    fn shell_state(&mut self) -> &mut WlrLayerShellState {
        &mut self.layer_shell_state
    }

    fn new_layer_surface(
        &mut self,
        surface: smithay::wayland::shell::wlr_layer::LayerSurface,
        _output: Option<smithay::reexports::wayland_server::protocol::wl_output::WlOutput>,
        _layer: Layer,
        namespace: String,
    ) {
        self.inner_new_layer(surface, namespace);
    }

    fn new_popup(
        &mut self,
        _parent: smithay::wayland::shell::wlr_layer::LayerSurface,
        popup: PopupSurface,
    ) {
        let parent = _parent.wl_surface().clone();
        self.inner_place_popup(&popup, &parent, None);
        self.track_and_configure_popup(popup);
        self.dirty = true;
    }

    fn layer_destroyed(&mut self, surface: smithay::wayland::shell::wlr_layer::LayerSurface) {
        self.inner_layer_destroyed(&surface);
    }
}

impl XdgDecorationHandler for State {
    fn new_decoration(&mut self, toplevel: ToplevelSurface) {
        // We prefer server-side until the client says otherwise.
        self.inner_negotiate_decoration(&toplevel, crate::wm::Deco::Server);
    }
    fn request_mode(
        &mut self,
        toplevel: ToplevelSurface,
        mode: smithay::reexports::wayland_protocols::xdg::decoration::zv1::server::zxdg_toplevel_decoration_v1::Mode,
    ) {
        use smithay::reexports::wayland_protocols::xdg::decoration::zv1::server::zxdg_toplevel_decoration_v1::Mode;
        // Honour the request: the title bar is ours only when the client asks for or accepts server-side.
        let d = if mode == Mode::ClientSide {
            crate::wm::Deco::Client
        } else {
            crate::wm::Deco::Server
        };
        self.inner_negotiate_decoration(&toplevel, d);
    }
    fn unset_mode(&mut self, toplevel: ToplevelSurface) {
        self.inner_negotiate_decoration(&toplevel, crate::wm::Deco::Server);
    }
}

delegate_layer_shell!(State);
delegate_xdg_decoration!(State);
delegate_compositor!(State);
delegate_shm!(State);
delegate_xdg_shell!(State);
delegate_output!(State);
delegate_seat!(State);
delegate_data_device!(State);
smithay::delegate_primary_selection!(State);
smithay::delegate_data_control!(State);
delegate_viewporter!(State);
delegate_fractional_scale!(State);
delegate_presentation!(State);

/// Per-client data for a freshly accepted connection; `count` tracks how many clients are connected.
pub fn new_client_state(count: Arc<AtomicUsize>, inner_wm: bool) -> Arc<ClientState> {
    Arc::new(ClientState {
        compositor: CompositorClientState::default(),
        count,
        inner_wm,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn scale_snaps_to_120ths_and_clamps() {
        assert_eq!(scale_for_dpi(160), 1.0);
        assert_eq!(scale_for_dpi(0), 1.0);
        assert_eq!(scale_for_dpi(-5), 1.0);
        assert_eq!(scale_for_dpi(100), 1.0, "never below 1");
        assert!((scale_for_dpi(420) - 2.625).abs() < 1.0 / 240.0);
        assert_eq!(scale_for_dpi(10_000), 4.0);
        let s = scale_for_dpi(333);
        assert!(((s * 120.0).round() - s * 120.0).abs() < 1e-9);
    }
}
