// SPDX-License-Identifier: GPL-3.0-or-later
//! The inner window manager wired into the compositor state (`ANDROKERN_WM=inner`): xdg toplevels and popups,
//! wlr-layer-shell clients (xfce4-panel, xfdesktop), xdg-decoration, the responsive layout, the coalesced
//! configure/synced-resize pipeline and touch routing (chrome buttons, move/resize grips, switcher, clients).
//!
//! The pure parts live in `responsive`, `wm`, `resize` and `chrome`; this file only connects them to Smithay.
//! Coordinates are logical unless a name says `_px`.

use std::collections::HashMap;

use log::{info, warn};
use smithay::backend::input::ButtonState;
use smithay::desktop::utils::under_from_surface_tree;
use smithay::desktop::{layer_map_for_output, LayerSurface as DesktopLayer, PopupKind, PopupManager, WindowSurfaceType};
use smithay::input::pointer::{ButtonEvent, MotionEvent};
use smithay::input::touch::{DownEvent, MotionEvent as TouchMotion, UpEvent};
use smithay::output::{Mode, Scale};
use smithay::reexports::wayland_protocols::xdg::decoration::zv1::server::zxdg_toplevel_decoration_v1::Mode as DecoMode;
use smithay::reexports::wayland_protocols::xdg::shell::server::xdg_toplevel;
use smithay::reexports::wayland_server::protocol::wl_surface::WlSurface;
use smithay::reexports::wayland_server::Resource;
use smithay::utils::{Logical, Point, Transform, SERIAL_COUNTER};
use smithay::wayland::compositor::with_states;
use smithay::wayland::shell::wlr_layer::{Layer, LayerSurface, LayerSurfaceCachedState};
use smithay::wayland::shell::xdg::{
    SurfaceCachedState, ToplevelSurface, XdgToplevelSurfaceData,
};

use crate::input::{TOUCH_CANCEL, TOUCH_DOWN, TOUCH_MOVE, TOUCH_UP};
use crate::pacing::{Clock, MonotonicClock};
use crate::resize::{fit, Debounce, Fit, OutputSync, SYNC_TIMEOUT_NS};
use crate::responsive::{decide, Env, InsetsPx, Layout, Posture, PxRect, Rect, WindowMode, WmMode};
use crate::state::{announce_scale, State};
use crate::wm::{switcher_cards, wants_chrome, Deco, Edges, Hit, PlaceState, Placement, WinId, Wm};

/// Keyboard animation insets are applied once they stop changing for this long.
const IME_SETTLE_NS: u64 = 48_000_000;

/// Parses the `ANDROKERN_WM` value: `inner` selects the inner window manager, anything else the nested labwc path.
pub fn wm_mode_is_inner(v: Option<&str>) -> bool {
    v.is_some_and(|s| s.trim().eq_ignore_ascii_case("inner"))
}

/// (surface, its origin in the unscaled frame, scale-to-fit anchor, fit scale)
type HoverTarget = (WlSurface, Point<f64, Logical>, Point<f64, Logical>, f64);

/// Finger id used for the (mouse-like) pointer in the touch bookkeeping.
pub const POINTER_ID: i32 = -1;

/// `nativeWmAction` codes.
pub const ACTION_SWITCHER: i32 = 0;
pub const ACTION_CLOSE: i32 = 1;
pub const ACTION_MINIMIZE: i32 = 2;
pub const ACTION_MAXIMIZE: i32 = 3;
pub const ACTION_NEXT: i32 = 4;
/// Snap the focused window: left half, right half, back.
pub const ACTION_SNAP: i32 = 5;

/// Window state changes a client asks for.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ClientRequest {
    Maximize(bool),
    Fullscreen(bool),
    Minimize,
}

/// `xdg_toplevel.resize_edge` to the window manager's edges.
pub fn edges_from_xdg(e: xdg_toplevel::ResizeEdge) -> Edges {
    use xdg_toplevel::ResizeEdge as R;
    let (l, r, t, b) = match e {
        R::Top => (false, false, true, false),
        R::Bottom => (false, false, false, true),
        R::Left => (true, false, false, false),
        R::Right => (false, true, false, false),
        R::TopLeft => (true, false, true, false),
        R::TopRight => (false, true, true, false),
        R::BottomLeft => (true, false, false, true),
        R::BottomRight => (false, true, false, true),
        _ => (false, false, false, false),
    };
    Edges {
        left: l,
        right: r,
        top: t,
        bottom: b,
    }
}

fn deco_mode(d: Deco) -> DecoMode {
    if d == Deco::Client {
        DecoMode::ClientSide
    } else {
        DecoMode::ServerSide
    }
}

/// The toplevel (or layer) surface a subsurface belongs to.
fn root_of(s: &WlSurface) -> WlSurface {
    let mut r = s.clone();
    while let Some(p) = smithay::wayland::compositor::get_parent(&r) {
        r = p;
    }
    r
}

/// Android-side facts besides the output size and density (see `nativeSetEnvironment`).
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct EnvUpdate {
    pub rotation: i32,
    pub insets: [i32; 4],
    pub ime_px: i32,
    pub mouse: bool,
    pub hw_keyboard: bool,
    /// 0 fullscreen, 1 split-screen, 2 freeform, 3 picture-in-picture.
    pub window_mode: i32,
    /// 0 flat, 1 tabletop, 2 book.
    pub posture: i32,
    /// Hinge strip `[left, top, right, bottom]` in window px, all zero when there is none.
    pub hinge: [i32; 4],
}

/// Who owns a finger that is down.
#[derive(Clone)]
pub enum Owner {
    Client {
        surface: WlSurface,
        origin: Point<f64, Logical>,
        /// Fixed point of the scale-to-fit transform (where the buffer's top-left is on screen).
        anchor: Point<f64, Logical>,
        scale: f64,
    },
    /// Dragging a window (move or resize) or pressing chrome.
    Chrome,
    Ignored,
}

pub struct Inner {
    pub active: bool,
    initialised: bool,
    pub env: Env,
    hz: f32,
    /// What clients are told and the window manager lays out with.
    pub applied: Layout,
    want: Layout,
    want_px: (i32, i32),
    applied_px: (i32, i32),
    ime_applied: i32,
    ime: Debounce<i32>,
    osync: OutputSync,
    env_dirty: bool,
    pub wm: Wm,
    pub(crate) next_id: WinId,
    pub switcher: bool,
    fingers: HashMap<i32, Owner>,
    layers: Vec<LayerSurface>,
    /// Layer surface that holds the keyboard (a panel entry, say), until a window is touched.
    layer_focus: Option<WlSurface>,
    /// Soonest time the loop must wake up for (hold timeouts, settling).
    pub deadline: Option<u64>,
    /// Last pointer position (logical), for button events that carry none.
    pub pointer: Point<f64, Logical>,
    pub dtap: crate::wm::DoubleTap,
    /// Log lines worth keeping for "decision logging".
    pub last_decision: String,
}

impl Inner {
    pub fn new() -> Inner {
        let env = Env::default();
        let l = decide(&env, None);
        Inner {
            active: false,
            initialised: false,
            env,
            hz: 60.0,
            applied: l,
            want: l,
            want_px: (env.width_px, env.height_px),
            applied_px: (env.width_px, env.height_px),
            ime_applied: 0,
            ime: Debounce::new(IME_SETTLE_NS),
            osync: OutputSync::new(l.scale, l.logical),
            env_dirty: false,
            wm: Wm::new(l),
            next_id: 1,
            switcher: false,
            fingers: HashMap::new(),
            layers: Vec::new(),
            layer_focus: None,
            deadline: None,
            pointer: (0.0, 0.0).into(),
            dtap: Default::default(),
            last_decision: String::new(),
        }
    }
}

impl Default for Inner {
    fn default() -> Self {
        Self::new()
    }
}

/// Where a window's client is drawn.
#[derive(Clone, Copy, Debug)]
pub struct Visual {
    pub frame: Rect,
    pub content: Rect,
    pub fit: Fit,
    /// Size of the client's window geometry (logical).
    pub client: (i32, i32),
    /// Offset of the window geometry inside the buffer's surface coordinates.
    pub geo_off: (i32, i32),
}

pub fn client_geometry(surface: &WlSurface) -> (Rect, (i32, i32)) {
    let geo = with_states(surface, |s| {
        s.cached_state
            .get::<SurfaceCachedState>()
            .current()
            .geometry
    });
    match geo {
        Some(g) if g.size.w > 0 && g.size.h > 0 => (
            Rect::new(g.loc.x, g.loc.y, g.size.w, g.size.h),
            (g.size.w, g.size.h),
        ),
        _ => {
            let b = smithay::desktop::utils::bbox_from_surface_tree(surface, (0, 0));
            (
                Rect::new(b.loc.x, b.loc.y, b.size.w.max(1), b.size.h.max(1)),
                (b.size.w.max(1), b.size.h.max(1)),
            )
        }
    }
}

pub fn app_id_of(surface: &WlSurface) -> String {
    with_states(surface, |s| {
        s.data_map
            .get::<XdgToplevelSurfaceData>()
            .and_then(|d| {
                d.lock()
                    .ok()
                    .map(|d| d.app_id.clone().or_else(|| d.title.clone()))
            })
            .flatten()
            .unwrap_or_default()
    })
}

fn layer_cached(s: &WlSurface) -> LayerSurfaceCachedState {
    with_states(s, |st| {
        *st.cached_state.get::<LayerSurfaceCachedState>().current()
    })
}

fn intersect(a: Rect, b: Rect) -> Rect {
    let x = a.x.max(b.x);
    let y = a.y.max(b.y);
    let r = a.right().min(b.right());
    let bt = a.bottom().min(b.bottom());
    if r > x && bt > y {
        Rect::new(x, y, r - x, bt - y)
    } else {
        a
    }
}

impl State {
    /// The scale clients are told (the render scale lags it by up to one frame on a scale change).
    pub fn client_scale(&self) -> f64 {
        if self.inner.active {
            self.inner.osync.scale()
        } else {
            self.scale
        }
    }

    pub fn set_wm_inner(&mut self, on: bool) {
        if !self.windows.is_empty() {
            warn!("window manager mode can only change while no window exists; ignored");
            return;
        }
        self.inner.active = on;
        self.preview_restore_nested = false; // an explicit choice wins over the preview's own switch
        info!("window manager: {}", if on { "inner" } else { "nested" });
    }

    // ------------------------------------------------------------------ chrome theme and preview

    /// Applies a `chrome.v1` theme (see `chrome_theme`). Idempotent: an unchanged theme changes nothing and draws
    /// nothing. Colours and shapes take effect on the next frame; metric overrides go through the responsive engine
    /// (a normal layout change, windows get a configure); the button order and side apply at once.
    pub fn set_chrome_theme(&mut self, kv: &str) {
        let t = crate::chrome_theme::ChromeTheme::parse(kv);
        if t == self.chrome {
            return;
        }
        if t.dp != self.chrome.dp {
            self.inner.env.chrome_dp = t.dp;
            self.inner.env_dirty = true;
        }
        self.inner.wm.set_button_layout(t.buttons);
        self.chrome = t;
        self.dirty = true;
        info!("chrome theme applied");
    }

    /// Shows or hides the demo windows (active + inactive window and a snap overlay, drawn behind any real window).
    /// With no window and the nested window manager selected, it starts the inner one itself and puts the nested one
    /// back when the preview ends and still no window exists.
    pub fn set_chrome_preview(&mut self, on: bool) {
        if on == self.chrome_preview {
            return;
        }
        if on && !self.inner.active && self.windows.is_empty() {
            self.set_wm_inner(true);
            self.preview_restore_nested = true;
            if self.size_px.0 > 0 {
                let (px, dpi, hz) = (self.size_px, self.last_dpi, self.refresh_hz);
                self.inner_set_display(px, dpi, hz);
            }
        }
        if !on && self.preview_restore_nested {
            self.preview_restore_nested = false;
            if self.windows.is_empty() {
                self.set_wm_inner(false);
                let (px, dpi, hz) = (self.size_px, self.last_dpi, self.refresh_hz);
                self.set_output(px, dpi, hz);
            }
        }
        self.chrome_preview = on;
        self.dirty = true;
    }

    // ------------------------------------------------------------------ display and environment

    pub(crate) fn inner_set_display(&mut self, size_px: (i32, i32), dpi: i32, hz: f32) {
        let i = &mut self.inner;
        i.env.width_px = size_px.0.max(1);
        i.env.height_px = size_px.1.max(1);
        i.env.density_dpi = dpi;
        i.hz = if hz >= 1.0 { hz } else { 60.0 };
        self.refresh_hz = self.inner.hz;
        if !self.inner.initialised {
            self.inner.initialised = true;
            let l = decide(&self.inner.env, None);
            self.inner.osync = OutputSync::new(l.scale, l.logical);
            self.inner.want = l;
            self.inner.want_px = size_px;
            self.apply_layout(l);
        } else {
            self.inner.env_dirty = true;
            self.dirty = true;
        }
    }

    pub fn inner_set_env(&mut self, u: EnvUpdate) {
        let e = &mut self.inner.env;
        e.rotation = (u.rotation & 3) as u8;
        e.insets = InsetsPx {
            left: u.insets[0],
            top: u.insets[1],
            right: u.insets[2],
            bottom: u.insets[3],
        };
        e.ime_px = u.ime_px.max(0);
        e.mouse = u.mouse;
        e.hw_keyboard = u.hw_keyboard;
        e.window_mode = match u.window_mode {
            1 => WindowMode::SplitScreen,
            2 => WindowMode::Freeform,
            3 => WindowMode::PictureInPicture,
            _ => WindowMode::Fullscreen,
        };
        e.posture = match u.posture {
            1 => Posture::Tabletop,
            2 => Posture::Book,
            _ => Posture::Flat,
        };
        e.hinge = (u.hinge[2] > u.hinge[0] && u.hinge[3] > u.hinge[1]).then(|| PxRect {
            x: u.hinge[0],
            y: u.hinge[1],
            w: u.hinge[2] - u.hinge[0],
            h: u.hinge[3] - u.hinge[1],
        });
        self.inner.env_dirty = true;
        self.dirty = true;
    }

    /// Applies a decided layout: output mode and scale, layer map, window manager. Never called in the same frame
    /// as a scale announcement that still has a size change pending (see `inner_tick`).
    fn apply_layout(&mut self, l: Layout) {
        self.inner.applied = l;
        self.inner.applied_px = self.inner.want_px;
        self.size_px = self.inner.want_px;
        self.scale = l.scale;
        let mode = Mode {
            size: self.size_px.into(),
            refresh: (self.inner.hz * 1000.0).round() as i32,
        };
        self.output.change_current_state(
            Some(mode),
            Some(Transform::Normal),
            Some(Scale::Fractional(l.scale)),
            Some((0, 0).into()),
        );
        self.output.set_preferred(mode);
        layer_map_for_output(&self.output).arrange();
        self.refresh_wm_layout();
        self.dirty = true;
        self.inner.last_decision = format!(
            "{}x{}px scale {:.3} logical {}x{} {:?} {:?} {:?} ime {} usable {:?}",
            self.size_px.0,
            self.size_px.1,
            l.scale,
            l.logical.0,
            l.logical.1,
            l.size_class,
            l.wm,
            l.input,
            l.ime,
            l.usable
        );
        info!("layout: {}", self.inner.last_decision);
    }

    /// The window manager's layout: the decided one with the usable area reduced by panels' exclusive zones.
    fn refresh_wm_layout(&mut self) {
        let zone = layer_map_for_output(&self.output).non_exclusive_zone();
        let mut l = self.inner.applied;
        let z = Rect::new(zone.loc.x, zone.loc.y, zone.size.w, zone.size.h);
        if z.w > 0 && z.h > 0 {
            l.usable = intersect(l.usable, z);
        }
        if l.usable != self.inner.wm.layout().usable
            || self.inner.wm.layout().wm != l.wm
            || *self.inner.wm.layout() != l
        {
            self.inner.wm.set_layout(l);
            self.dirty = true;
        }
    }

    // ------------------------------------------------------------------ the per-iteration tick

    /// Runs once per loop iteration after clients were dispatched and before drawing: settles the keyboard inset,
    /// takes a layout decision, announces scale before size, sends the coalesced configures and works out the next
    /// time the loop has to wake up.
    pub fn inner_tick(&mut self, now: u64) {
        if !self.inner.active || !self.inner.initialised {
            return;
        }
        let ime_now = self.inner.env.ime_px;
        self.inner.ime.set(ime_now, now);
        if let Some(v) = self.inner.ime.poll(now) {
            self.inner.ime_applied = v;
            self.inner.env_dirty = true;
        }
        if self.inner.env_dirty {
            self.inner.env_dirty = false;
            let mut env = self.inner.env;
            env.ime_px = self.inner.ime_applied;
            self.inner.want_px = (env.width_px, env.height_px);
            self.inner.want = decide(&env, Some(&self.inner.applied));
        }
        let want = self.inner.want;
        let want_px = self.inner.want_px;
        let (plan, more) = self.inner.osync.plan(want.scale, want.logical);
        if let Some(s) = plan.announce_scale {
            let surfaces: Vec<WlSurface> = self
                .windows
                .iter()
                .map(|w| w.toplevel.wl_surface().clone())
                .chain(self.inner.layers.iter().map(|l| l.wl_surface().clone()))
                .collect();
            for sf in &surfaces {
                announce_scale(sf, s);
            }
            info!(
                "preferred scale {s:.3} announced{}",
                if more {
                    "; size follows next frame"
                } else {
                    ""
                }
            );
        }
        let pending_apply = more;
        if pending_apply {
            self.dirty = true; // come back next iteration to apply the size
        } else if want != self.inner.applied || want_px != self.inner.applied_px {
            self.apply_layout(want);
        }
        // A fresh layer map arrangement (panel appeared, size changed) can change the usable area.
        self.refresh_wm_layout();
        self.flush_configures(now);
        self.inner.deadline = [
            self.inner.ime.deadline(),
            self.windows.iter().filter_map(|w| w.sync.deadline()).min(),
            pending_apply.then_some(now),
        ]
        .into_iter()
        .flatten()
        .min();
        if self.inner.deadline.is_some_and(|d| d <= now) {
            self.dirty = true;
        }
        self.publish_grips();
    }

    /// Shares where a touch should go straight to the window manager (title bars, resize grips) with the Android
    /// gesture layer: physical px, empty while the switcher is open.
    fn publish_grips(&mut self) {
        let zones: Vec<[i32; 4]> = if self.inner.switcher {
            Vec::new()
        } else {
            let s = self.scale;
            self.inner
                .wm
                .grab_zones()
                .into_iter()
                .map(|r| {
                    [
                        (r.x as f64 * s).floor() as i32,
                        (r.y as f64 * s).floor() as i32,
                        (r.right() as f64 * s).ceil() as i32,
                        (r.bottom() as f64 * s).ceil() as i32,
                    ]
                })
                .collect()
        };
        if let Ok(mut g) = self.grips.lock() {
            if *g != zones {
                *g = zones;
            }
        }
    }

    /// One coalesced configure per window and frame; states follow the window manager.
    fn flush_configures(&mut self, now: u64) {
        let places = self.inner.wm.place();
        let dragging = self.inner.wm.dragging();
        let Self { windows, inner, .. } = self;
        for p in &places {
            let Some(win) = windows.iter_mut().find(|w| w.id == p.id) else {
                continue;
            };
            win.rect = p.frame.into_layout();
            win.sync.resolve(now, p.frame);
            win.sync.want((p.content.w.max(1), p.content.h.max(1)));
            let resizing = dragging == Some(p.id) && inner.wm.layout().wm == WmMode::Floating;
            #[cfg(feature = "xwayland")]
            if let Some(x) = win.toplevel.x11().cloned() {
                let size = win.sync.next_configure(now);
                if let Some(sz) = size {
                    win.sync.assume_settled(sz);
                }
                crate::xwayland::configure_x11(&x, p, resizing);
                continue;
            }
            let Some(tl) = win.toplevel.xdg().cloned() else {
                continue;
            };
            let size = if tl.is_initial_configure_sent() {
                win.sync.next_configure(now)
            } else {
                None
            };
            tl.with_pending_state(|s| {
                if let Some(sz) = size {
                    s.size = Some(sz.into());
                }
                use xdg_toplevel::State as St;
                let set =
                    |s: &mut smithay::wayland::shell::xdg::ToplevelState, st: St, on: bool| {
                        if on {
                            s.states.set(st)
                        } else {
                            s.states.unset(st)
                        };
                    };
                set(s, St::Maximized, p.state == PlaceState::Maximized);
                for t in [St::TiledLeft, St::TiledRight, St::TiledTop, St::TiledBottom] {
                    set(s, t, p.state == PlaceState::Tiled);
                }
                set(s, St::Activated, p.activated);
                set(s, St::Resizing, resizing);
                set(s, St::Fullscreen, p.fullscreen);
                s.decoration_mode = Some(deco_mode(win.deco));
            });
            if !tl.is_initial_configure_sent() {
                continue;
            }
            match (tl.send_pending_configure(), size) {
                (Some(serial), Some(sz)) => win.sync.sent(serial.into(), sz, now),
                (None, Some(sz)) => win.sync.assume_settled(sz),
                _ => {}
            }
        }
    }

    // ------------------------------------------------------------------ windows

    fn win_id_of(&self, t: &ToplevelSurface) -> Option<WinId> {
        self.windows
            .iter()
            .find(|w| w.toplevel.is_xdg(t))
            .map(|w| w.id)
    }

    /// The client bound xdg-decoration or changed its mode: answer, and show or hide the title bar to match.
    pub(crate) fn inner_negotiate_decoration(&mut self, t: &ToplevelSurface, deco: Deco) {
        if let Some(w) = self.windows.iter_mut().find(|w| w.toplevel.is_xdg(t)) {
            w.deco = deco;
        }
        t.with_pending_state(|s| s.decoration_mode = Some(deco_mode(deco)));
        if t.is_initial_configure_sent() {
            t.send_pending_configure();
        }
        self.inner_sync_chrome(t.wl_surface());
        info!("inner: decoration {deco:?}");
    }

    /// Title bar on or off from what is known about the window (negotiated mode, window geometry, move requests).
    pub(crate) fn inner_sync_chrome(&mut self, surface: &WlSurface) {
        let Some(w) = self
            .windows
            .iter()
            .find(|w| w.toplevel.wl_surface() == surface && !w.toplevel.is_x11())
        else {
            return;
        };
        let has_geo = with_states(surface, |s| {
            s.cached_state
                .get::<SurfaceCachedState>()
                .current()
                .geometry
                .is_some()
        });
        let (id, want) = (w.id, wants_chrome(w.deco, has_geo, w.csd_hint));
        if self.inner.wm.has_chrome(id) != want {
            self.inner.wm.set_chrome(id, want);
            info!(
                "inner: window {id} title bar {}",
                if want {
                    "on"
                } else {
                    "off (client-side decoration)"
                }
            );
            self.dirty = true;
        }
    }

    /// A client asked to move (`edges` None) or resize the window interactively. It only makes sense while the pointer
    /// or a finger is down on the window: that touch is taken over by the window manager.
    pub(crate) fn inner_client_drag(&mut self, t: &ToplevelSurface, edges: Option<Edges>) {
        if !self.inner.active {
            return;
        }
        let Some(id) = self.win_id_of(t) else { return };
        if let Some(w) = self.windows.iter_mut().find(|w| w.id == id) {
            w.csd_hint = true;
        }
        self.inner_sync_chrome(t.wl_surface());
        self.inner_client_drag_id(id, t.wl_surface().clone(), edges);
    }

    /// [`Self::inner_client_drag`] for any window kind (xdg toplevel or X11 `_NET_WM_MOVERESIZE`).
    pub(crate) fn inner_client_drag_id(
        &mut self,
        id: WinId,
        root: WlSurface,
        edges: Option<Edges>,
    ) {
        if !self.inner.active {
            return;
        }
        let finger = self
            .inner
            .fingers
            .iter()
            .find(|(_, o)| matches!(o, Owner::Client { surface, .. } if root_of(surface) == root))
            .map(|(k, _)| *k);
        let Some(fid) = finger else {
            info!("inner: move/resize request without a press ignored");
            return;
        };
        let p = self.inner.pointer;
        let ok = match edges {
            None => self.inner.wm.begin_move(id, p.x, p.y),
            Some(e) => self.inner.wm.begin_resize(id, e, p.x, p.y),
        };
        if !ok {
            return;
        }
        // The client no longer gets the touch or the button.
        if fid == POINTER_ID {
            if let Some(ptr) = self.seat.get_pointer() {
                ptr.button(
                    self,
                    &ButtonEvent {
                        button: 0x110,
                        state: ButtonState::Released,
                        serial: SERIAL_COUNTER.next_serial(),
                        time: 0,
                    },
                );
                ptr.frame(self);
            }
        } else if let Some(touch) = self.seat.get_touch() {
            touch.cancel(self);
        }
        self.inner.fingers.insert(fid, Owner::Chrome);
        self.inner.wm.focus(id);
        self.dirty = true;
        info!(
            "inner: client {} window {id}",
            if edges.is_some() { "resize" } else { "move" }
        );
    }

    /// maximize, fullscreen and minimize requests of a client.
    pub(crate) fn inner_client_state(&mut self, t: &ToplevelSurface, r: ClientRequest) {
        let Some(id) = self.win_id_of(t) else { return };
        self.inner_client_state_id(id, r);
    }

    pub(crate) fn inner_client_state_id(&mut self, id: WinId, r: ClientRequest) {
        match r {
            ClientRequest::Maximize(on) => self.inner.wm.set_maximized(id, on),
            ClientRequest::Fullscreen(on) => self.inner.wm.set_fullscreen(id, on),
            ClientRequest::Minimize => self.minimize_window(id),
        }
        self.dirty = true;
    }

    pub(crate) fn minimize_window(&mut self, win: WinId) {
        self.inner.wm.minimize(win);
        // Nothing left to look at: show the switcher instead of an empty desktop (phones).
        if !self.inner.wm.place().iter().any(|q| q.visible)
            && self.inner.wm.layout().wm != WmMode::Floating
        {
            self.inner.switcher = true;
        }
        self.inner_refocus();
    }

    pub(crate) fn inner_new_toplevel(&mut self, surface: ToplevelSurface) {
        let now = MonotonicClock.now_ns();
        announce_scale(surface.wl_surface(), self.client_scale());
        let id = self.inner.next_id;
        self.inner.next_id += 1;
        self.inner.wm.add(id, None);
        self.inner.wm.focus(id);
        self.inner.switcher = false;
        self.windows.push(crate::state::Win {
            toplevel: surface.clone().into(),
            rect: crate::layout::Rect {
                x: 0,
                y: 0,
                w: 0,
                h: 0,
            },
            id,
            sync: Default::default(),
            deco: Deco::Unbound,
            csd_hint: false,
        });
        // First configure with the size the window manager gives it, so it never draws at a wrong size first.
        if let Some(p) = self.inner.wm.place().into_iter().find(|p| p.id == id) {
            let size = (p.content.w.max(1), p.content.h.max(1));
            surface.with_pending_state(|s| {
                s.size = Some(size.into());
                s.decoration_mode = Some(DecoMode::ServerSide);
            });
            let serial = surface.send_configure();
            if let Some(w) = self.windows.iter_mut().find(|w| w.id == id) {
                w.sync.want(size);
                w.sync.sent(serial.into(), size, now);
            }
        }
        self.inner_refocus();
        self.dirty = true;
        info!("inner: new toplevel {id} ({} windows)", self.windows.len());
    }

    /// Removes a window by id (an X11 window that was unmapped or destroyed).
    pub(crate) fn inner_remove_window(&mut self, id: WinId) {
        let Some(gone) = self
            .windows
            .iter()
            .find(|w| w.id == id)
            .map(|w| w.toplevel.wl_surface().clone())
        else {
            return;
        };
        self.inner.wm.remove(id);
        self.windows.retain(|w| w.id != id);
        for o in self.inner.fingers.values_mut() {
            if matches!(o, Owner::Client { surface: s, .. } if *s == gone) {
                *o = Owner::Ignored;
            }
        }
        self.inner_refocus();
        self.dirty = true;
    }

    pub(crate) fn inner_toplevel_destroyed(&mut self, surface: &ToplevelSurface) {
        if let Some(w) = self.windows.iter().find(|w| w.toplevel.is_xdg(surface)) {
            let id = w.id;
            self.inner.wm.remove(id);
        }
        self.windows.retain(|w| !w.toplevel.is_xdg(surface));
        let gone = surface.wl_surface().clone();
        for o in self.inner.fingers.values_mut() {
            if matches!(o, Owner::Client { surface: s, .. } if *s == gone) {
                *o = Owner::Ignored;
            }
        }
        self.inner_refocus();
        self.dirty = true;
        info!("inner: toplevel destroyed ({} windows)", self.windows.len());
    }

    pub(crate) fn inner_commit(&mut self, surface: &WlSurface) {
        // A toplevel answering a configure?
        let mut min: Option<(WinId, Option<(i32, i32)>)> = None;
        if let Some(w) = self
            .windows
            .iter_mut()
            .find(|w| w.toplevel.wl_surface() == surface && !w.toplevel.is_x11())
        {
            let serial = with_states(surface, |s| {
                s.data_map
                    .get::<XdgToplevelSurfaceData>()
                    .and_then(|d| d.lock().ok().and_then(|d| d.current_serial))
            });
            w.sync.on_commit(serial.map(Into::into));
            let m = with_states(surface, |s| {
                s.cached_state
                    .get::<SurfaceCachedState>()
                    .current()
                    .min_size
            });
            min = Some((w.id, (m.w > 0 || m.h > 0).then_some((m.w, m.h))));
        }
        if let Some((id, m)) = min {
            self.inner.wm.set_min(id, m);
            self.inner_sync_chrome(surface);
        }
        // A layer surface (panel, background)?
        let layer = {
            let map = layer_map_for_output(&self.output);
            map.layer_for_surface(surface, WindowSurfaceType::TOPLEVEL)
                .cloned()
        };
        if let Some(layer) = layer {
            layer_map_for_output(&self.output).arrange();
            // The first commit must be answered with a configure (ensure_configured only checks and posts an error).
            layer.layer_surface().send_pending_configure();
            self.refresh_wm_layout();
            // Its keyboard interactivity is only known now; take focus if nothing has it.
            if self
                .seat
                .get_keyboard()
                .is_some_and(|k| k.current_focus().is_none())
            {
                self.inner_refocus();
            }
        }
        self.dirty = true;
    }

    pub(crate) fn inner_new_layer(&mut self, surface: LayerSurface, namespace: String) {
        announce_scale(surface.wl_surface(), self.client_scale());
        let l = DesktopLayer::new(surface.clone(), namespace);
        if let Err(e) = layer_map_for_output(&self.output).map_layer(&l) {
            warn!("layer surface not mapped: {e}");
            return;
        }
        info!(
            "inner: layer surface {:?} {}",
            layer_cached(surface.wl_surface()).layer,
            l.namespace()
        );
        self.inner.layers.push(surface);
        self.dirty = true;
    }

    pub(crate) fn inner_layer_destroyed(&mut self, surface: &LayerSurface) {
        let found = {
            let map = layer_map_for_output(&self.output);
            let f = map.layers().find(|l| l.layer_surface() == surface).cloned();
            f
        };
        if let Some(l) = found {
            layer_map_for_output(&self.output).unmap_layer(&l);
        }
        self.inner.layers.retain(|l| l != surface);
        let gone = surface.wl_surface().clone();
        if self.inner.layer_focus.as_ref() == Some(&gone) {
            self.inner.layer_focus = None;
        }
        self.refresh_wm_layout();
        self.inner_refocus();
        self.dirty = true;
    }

    /// Keyboard focus: the layer surface the user last touched when it wants the keyboard, else the top window.
    pub fn inner_refocus(&mut self) {
        let focus = match self.inner.layer_focus.clone() {
            Some(s) if s.is_alive() => Some(s),
            _ => self
                .inner
                .wm
                .focused()
                .and_then(|id| self.windows.iter().find(|w| w.id == id))
                .map(|w| w.toplevel.wl_surface().clone())
                // Nothing else to type into (no window, nothing touched yet): the newest layer surface that takes the
                // keyboard, so keys work before the first tap (adb `input text`, a hardware keyboard).
                .or_else(|| self.default_layer_focus()),
        };
        if let Some(kb) = self.seat.get_keyboard() {
            kb.set_focus(self, focus, SERIAL_COUNTER.next_serial());
        }
        #[cfg(feature = "xwayland")]
        self.xwl_sync_focus();
    }

    // ------------------------------------------------------------------ visuals

    /// Where a window is drawn right now (honouring a pending synced resize and scale-to-fit).
    pub fn visual_of(&self, id: WinId, p: &Placement, now: u64) -> Option<Visual> {
        let w = self.windows.iter().find(|w| w.id == id)?;
        let frame = match (w.sync.holding(now), w.sync.shown()) {
            (true, Some(old)) => old,
            _ => p.frame,
        };
        let t = p.title.min(frame.h - 1).max(0);
        let content = Rect::new(frame.x, frame.y + t, frame.w, frame.h - t);
        let (geo, client) = client_geometry(w.toplevel.wl_surface());
        let f = fit((content.w, content.h), client);
        Some(Visual {
            frame,
            content,
            fit: f,
            client,
            geo_off: (geo.x, geo.y),
        })
    }

    /// Where the top-left of the window geometry is drawn on screen: the fixed point of the scale-to-fit transform.
    pub fn anchor_of(v: &Visual) -> Point<f64, Logical> {
        (
            (v.content.x + v.fit.offset.0) as f64,
            (v.content.y + v.fit.offset.1) as f64,
        )
            .into()
    }

    /// Where the surface's own (0,0) is when the window is shown unscaled at `anchor_of` (the "virtual" frame clients
    /// get touch coordinates in).
    pub fn origin_of(v: &Visual) -> Point<f64, Logical> {
        Self::anchor_of(v) - Point::<f64, Logical>::from((v.geo_off.0 as f64, v.geo_off.1 as f64))
    }

    pub fn switcher_rects(&self) -> Vec<(WinId, Rect)> {
        let l = self.inner.wm.layout();
        let ids: Vec<WinId> = self.inner.wm.ids().into_iter().rev().collect();
        let touch = l.chrome.button.max(24);
        switcher_cards(l.usable, ids.len(), touch)
            .into_iter()
            .zip(ids)
            .map(|(r, id)| (id, r))
            .collect()
    }

    /// Surfaces that can own popups, front to back, with the screen position of their window geometry origin.
    pub fn popup_roots(&self, now: u64) -> Vec<(WlSurface, Point<f64, Logical>)> {
        let mut v = Vec::new();
        fn layers(this: &State, v: &mut Vec<(WlSurface, Point<f64, Logical>)>, ls: &[Layer]) {
            for l in ls {
                for (s, g) in this.layers_on(*l).into_iter().rev() {
                    v.push((s.wl_surface().clone(), (g.x as f64, g.y as f64).into()));
                }
            }
        }
        layers(self, &mut v, &[Layer::Overlay, Layer::Top]);
        for pl in self.inner.wm.place().iter().rev().filter(|p| p.visible) {
            let (Some(w), Some(vis)) = (
                self.windows.iter().find(|w| w.id == pl.id),
                self.visual_of(pl.id, pl, now),
            ) else {
                continue;
            };
            v.push((w.toplevel.wl_surface().clone(), Self::anchor_of(&vis)));
        }
        layers(self, &mut v, &[Layer::Bottom, Layer::Background]);
        v
    }

    /// Every popup of every root, front-most first, with its on-screen draw origin (the popup surface's own (0,0)).
    pub fn all_popups(&self, now: u64) -> Vec<(WlSurface, Point<f64, Logical>)> {
        let mut out = Vec::new();
        #[cfg(feature = "xwayland")]
        out.extend(self.xwl_popups());
        for (root, origin) in self.popup_roots(now) {
            for (popup, off) in PopupManager::popups_for_surface(&root) {
                let g = popup.geometry().loc;
                let (x, y) =
                    crate::popup::draw_origin((origin.x, origin.y), (off.x, off.y), (g.x, g.y));
                out.push((popup.wl_surface().clone(), (x, y).into()));
            }
        }
        out
    }

    /// Screen position of the window geometry origin of a popup parent (toplevel, layer surface or popup).
    fn popup_parent_origin(&self, parent: &WlSurface) -> Option<(i32, i32)> {
        let now = MonotonicClock.now_ns();
        for (root, origin) in self.popup_roots(now) {
            if &root == parent {
                return Some((origin.x.round() as i32, origin.y.round() as i32));
            }
            for (popup, off) in PopupManager::popups_for_surface(&root) {
                if popup.wl_surface() == parent {
                    return Some((
                        (origin.x.round() as i32) + off.x,
                        (origin.y.round() as i32) + off.y,
                    ));
                }
            }
        }
        None
    }

    /// Places a new or repositioned popup from its positioner, relative to where the parent really is, kept on screen.
    pub(crate) fn inner_place_popup(
        &mut self,
        popup: &smithay::wayland::shell::xdg::PopupSurface,
        parent: &WlSurface,
        positioner: Option<smithay::wayland::shell::xdg::PositionerState>,
    ) {
        let origin = self.popup_parent_origin(parent).unwrap_or((0, 0));
        let positioner = positioner.unwrap_or_else(|| popup.with_pending_state(|s| s.positioner));
        let (lw, lh) = self.inner.wm.layout().logical;
        let geo = crate::popup::constrain(positioner, Rect::new(0, 0, lw, lh), origin);
        popup.with_pending_state(|s| {
            s.geometry = geo;
            s.positioner = positioner;
        });
        info!(
            "inner: popup at {:?} (parent origin {origin:?}) size {:?}",
            geo.loc, geo.size
        );
    }

    /// Layer surfaces and their popups, for frame callbacks and presentation feedback.
    pub fn inner_layer_surfaces(&self) -> Vec<WlSurface> {
        self.inner
            .layers
            .iter()
            .flat_map(|l| {
                let s = l.wl_surface().clone();
                let popups = PopupManager::popups_for_surface(&s)
                    .map(|(p, _)| p.wl_surface().clone())
                    .collect::<Vec<_>>();
                std::iter::once(s).chain(popups)
            })
            .collect()
    }

    pub fn layer_geometry(&self, layer: &LayerSurface) -> Option<Rect> {
        let map = layer_map_for_output(&self.output);
        let l = map.layers().find(|l| l.layer_surface() == layer)?;
        map.layer_geometry(l)
            .map(|g| Rect::new(g.loc.x, g.loc.y, g.size.w, g.size.h))
    }

    /// Layer surfaces on a layer, bottom to top, with their geometry.
    pub fn layers_on(&self, layer: Layer) -> Vec<(LayerSurface, Rect)> {
        let map = layer_map_for_output(&self.output);
        map.layers_on(layer)
            .filter_map(|l| {
                map.layer_geometry(l).map(|g| {
                    (
                        l.layer_surface().clone(),
                        Rect::new(g.loc.x, g.loc.y, g.size.w, g.size.h),
                    )
                })
            })
            .collect()
    }

    // ------------------------------------------------------------------ actions

    pub fn wm_action(&mut self, action: i32) {
        if !self.inner.active {
            return;
        }
        let focused = self.inner.wm.focused();
        match action {
            ACTION_SWITCHER => self.inner.switcher = !self.inner.switcher,
            ACTION_CLOSE => {
                if let Some(w) = focused.and_then(|id| self.windows.iter().find(|w| w.id == id)) {
                    w.toplevel.send_close();
                }
            }
            ACTION_MINIMIZE => {
                if let Some(id) = focused {
                    self.inner.wm.minimize(id);
                }
            }
            ACTION_MAXIMIZE => {
                if let Some(id) = focused {
                    self.inner.wm.toggle_maximize(id);
                }
            }
            ACTION_SNAP => {
                if let Some(id) = focused {
                    self.inner.wm.cycle_snap(id);
                }
            }
            ACTION_NEXT => {
                // Bring the least recently used visible window up: Alt+Tab.
                if let Some(id) = self
                    .inner
                    .wm
                    .ids()
                    .into_iter()
                    .find(|i| self.inner.wm.win(*i).is_some_and(|w| !w.minimized))
                {
                    self.inner.wm.focus(id);
                }
            }
            _ => {}
        }
        self.inner_refocus();
        self.dirty = true;
    }

    // ------------------------------------------------------------------ touch

    fn dismiss_popups(&mut self, keep: Option<&WlSurface>) {
        let roots: Vec<WlSurface> = self
            .windows
            .iter()
            .map(|w| w.toplevel.wl_surface().clone())
            .chain(self.inner.layers.iter().map(|l| l.wl_surface().clone()))
            .collect();
        for r in roots {
            for (popup, _) in PopupManager::popups_for_surface(&r) {
                if let PopupKind::Xdg(p) = popup {
                    if keep.is_none_or(|k| k != p.wl_surface()) {
                        p.send_popup_done();
                    }
                }
            }
        }
    }

    /// The surface under a point in a root surface tree plus its popups (popups first).
    fn pick_in_root(
        &self,
        root: &WlSurface,
        origin: Point<f64, Logical>,
        geo_off: Point<i32, Logical>,
        p: Point<f64, Logical>,
    ) -> Option<(WlSurface, Point<f64, Logical>)> {
        for (popup, off) in PopupManager::popups_for_surface(root) {
            let loc = origin + (off - popup.geometry().loc).to_f64();
            if let Some((s, o)) =
                under_from_surface_tree(popup.wl_surface(), p - loc, (0, 0), WindowSurfaceType::ALL)
            {
                return Some((s, loc + o.to_f64()));
            }
        }
        let _ = geo_off;
        under_from_surface_tree(root, p - origin, (0, 0), WindowSurfaceType::ALL)
            .map(|(s, o)| (s, origin + o.to_f64()))
    }

    /// The popup under a point, whatever it belongs to: popups are above everything else.
    fn pick_popups(
        &self,
        p: Point<f64, Logical>,
        now: u64,
    ) -> Option<(WlSurface, Point<f64, Logical>)> {
        self.all_popups(now).into_iter().find_map(|(s, loc)| {
            under_from_surface_tree(&s, p - loc, (0, 0), WindowSurfaceType::ALL)
                .map(|(hit, o)| (hit, loc + o.to_f64()))
        })
    }

    fn pick_layers(
        &self,
        layer: Layer,
        p: Point<f64, Logical>,
    ) -> Option<(LayerSurface, WlSurface, Point<f64, Logical>)> {
        for (ls, g) in self.layers_on(layer).into_iter().rev() {
            let origin: Point<f64, Logical> = (g.x as f64, g.y as f64).into();
            if let Some((s, o)) = self.pick_in_root(ls.wl_surface(), origin, (0, 0).into(), p) {
                return Some((ls, s, o));
            }
        }
        None
    }

    /// Surface under the pointer for hover: (surface, its origin in the unscaled frame, anchor, fit scale).
    fn hover_target(&self, p: Point<f64, Logical>, now: u64) -> Option<HoverTarget> {
        if self.inner.switcher {
            return None;
        }
        if let Some((s, o)) = self.pick_popups(p, now) {
            return Some((s, o, o, 1.0));
        }
        if let Some((_, s, o)) = [Layer::Overlay, Layer::Top]
            .into_iter()
            .find_map(|l| self.pick_layers(l, p))
        {
            return Some((s, o, o, 1.0));
        }
        let places = self.inner.wm.place();
        for pl in places.iter().rev().filter(|pl| pl.visible) {
            let Some(w) = self.windows.iter().find(|w| w.id == pl.id) else {
                continue;
            };
            let Some(v) = self.visual_of(pl.id, pl, now) else {
                continue;
            };
            let root = w.toplevel.wl_surface().clone();
            let origin = Self::origin_of(&v);
            let anchor = Self::anchor_of(&v);
            match self.inner.wm.hit(p.x, p.y) {
                Hit::Content(win) if win == pl.id => {
                    let virt = anchor + (p - anchor).downscale(v.fit.scale);
                    return under_from_surface_tree(
                        &root,
                        virt - origin,
                        (0, 0),
                        WindowSurfaceType::ALL,
                    )
                    .map(|(s, o)| (s, origin + o.to_f64(), anchor, v.fit.scale));
                }
                Hit::None => continue,
                _ => return None, // chrome: no client focus
            }
        }
        [Layer::Bottom, Layer::Background]
            .into_iter()
            .find_map(|l| self.pick_layers(l, p))
            .map(|(_, s, o)| (s, o, o, 1.0))
    }

    /// Mouse-like pointer motion (also what touch gestures produce) in inner mode. `x`, `y` are physical pixels.
    pub fn inner_pointer_motion(&mut self, x: f32, y: f32, time_ms: u32) {
        let p: Point<f64, Logical> = (x as f64 / self.scale, y as f64 / self.scale).into();
        self.inner.pointer = p;
        let now = MonotonicClock.now_ns();
        if self.inner.fingers.contains_key(&POINTER_ID) {
            self.inner_move(POINTER_ID, p, time_ms, now);
            self.dirty = true;
            return;
        }
        let target = self.hover_target(p, now);
        let virt = target
            .as_ref()
            .map(|(_, _, a, sc)| *a + (p - *a).downscale(*sc))
            .unwrap_or(p);
        if let Some(ptr) = self.seat.get_pointer() {
            ptr.motion(
                self,
                target.map(|(s, o, _, _)| (s, o)),
                &MotionEvent {
                    location: virt,
                    serial: SERIAL_COUNTER.next_serial(),
                    time: time_ms,
                },
            );
            ptr.frame(self);
        }
        self.dirty = true;
    }

    /// A pointer button in inner mode. The left button runs the same press/release handling as a finger (chrome,
    /// switcher, focus, clients); other buttons go to the surface under the pointer.
    pub fn inner_pointer_button(&mut self, button: u32, down: bool, time_ms: u32) {
        info!(
            "inner: pointer button {button:#x} down={down} at {:.0},{:.0}",
            self.inner.pointer.x, self.inner.pointer.y
        );
        let now = MonotonicClock.now_ns();
        if button == 0x110 {
            if down {
                let p = self.inner.pointer;
                self.inner_down(POINTER_ID, p, time_ms, now);
            } else {
                self.inner_up(POINTER_ID, time_ms);
            }
        } else if let Some(ptr) = self.seat.get_pointer() {
            let state = if down {
                ButtonState::Pressed
            } else {
                ButtonState::Released
            };
            ptr.button(
                self,
                &ButtonEvent {
                    button,
                    state,
                    serial: SERIAL_COUNTER.next_serial(),
                    time: time_ms,
                },
            );
            ptr.frame(self);
        }
        self.dirty = true;
    }

    /// Touch input in inner mode. `x`, `y` are physical pixels.
    pub fn inner_touch(&mut self, action: i32, id: i32, x: f32, y: f32, time_ms: u32) {
        let p: Point<f64, Logical> = (x as f64 / self.scale, y as f64 / self.scale).into();
        let now = MonotonicClock.now_ns();
        match action {
            TOUCH_DOWN => self.inner_down(id, p, time_ms, now),
            TOUCH_MOVE => self.inner_move(id, p, time_ms, now),
            TOUCH_UP => self.inner_up(id, time_ms),
            TOUCH_CANCEL => {
                if let Some(t) = self.seat.get_touch().filter(|_| id != POINTER_ID) {
                    t.cancel(self);
                }
                if self.inner.wm.end_drag().is_some() {
                    self.dirty = true;
                }
                self.inner.fingers.clear();
            }
            _ => {}
        }
        self.dirty = true;
    }

    #[allow(clippy::too_many_arguments)]
    fn client_touch_down(
        &mut self,
        id: i32,
        surface: WlSurface,
        origin: Point<f64, Logical>,
        anchor: Point<f64, Logical>,
        scale: f64,
        p: Point<f64, Logical>,
        time_ms: u32,
    ) {
        let virt = anchor + (p - anchor).downscale(scale);
        if let Some(t) = self.seat.get_touch().filter(|_| id != POINTER_ID) {
            let slot = Some(id.max(0) as u32).into();
            t.down(
                self,
                Some((surface.clone(), origin)),
                &DownEvent {
                    slot,
                    location: virt,
                    serial: SERIAL_COUNTER.next_serial(),
                    time: time_ms,
                },
            );
            t.frame(self);
        }
        if (self.pointer_emulation && id == 0) || id == POINTER_ID {
            if let Some(ptr) = self.seat.get_pointer() {
                ptr.motion(
                    self,
                    Some((surface.clone(), origin)),
                    &MotionEvent {
                        location: virt,
                        serial: SERIAL_COUNTER.next_serial(),
                        time: time_ms,
                    },
                );
                ptr.button(
                    self,
                    &ButtonEvent {
                        button: 0x110,
                        state: ButtonState::Pressed,
                        serial: SERIAL_COUNTER.next_serial(),
                        time: time_ms,
                    },
                );
                ptr.frame(self);
            }
        }
        self.inner.fingers.insert(
            id,
            Owner::Client {
                surface,
                origin,
                anchor,
                scale,
            },
        );
    }

    fn inner_down(&mut self, id: i32, p: Point<f64, Logical>, time_ms: u32, now: u64) {
        self.inner.pointer = p;
        // Task switcher: it covers the usable area and eats the touch.
        if self.inner.switcher {
            self.inner.fingers.insert(id, Owner::Chrome);
            let hit = self
                .switcher_rects()
                .into_iter()
                .find(|(_, r)| r.contains(p.x, p.y));
            match hit {
                Some((win, r)) => {
                    let b = (self.inner.wm.layout().chrome.button).max(24).min(r.w / 2);
                    let close = Rect::new(r.right() - b, r.y, b, b);
                    if close.contains(p.x, p.y) {
                        if let Some(w) = self.windows.iter().find(|w| w.id == win) {
                            w.toplevel.send_close();
                        }
                    } else {
                        self.inner.wm.focus(win);
                        self.inner.switcher = false;
                    }
                }
                None => self.inner.switcher = false,
            }
            self.inner_refocus();
            return;
        }
        // Popups are above everything: a touch on one goes to it.
        if let Some((s, o)) = self.pick_popups(p, now) {
            self.inner.layer_focus = None;
            self.dismiss_popups(Some(&s));
            self.client_touch_down(id, s, o, o, 1.0, p, time_ms);
            return;
        }
        // Popups of any surface dismiss when the touch lands elsewhere.
        let over_layer = [Layer::Overlay, Layer::Top]
            .into_iter()
            .find_map(|l| self.pick_layers(l, p));
        if let Some((ls, s, o)) = over_layer {
            self.dismiss_popups(Some(&s));
            self.focus_layer(&ls);
            self.client_touch_down(id, s, o, o, 1.0, p, time_ms);
            return;
        }
        // Windows, topmost first; popups of a window sit above everything of it.
        let places = self.inner.wm.place();
        for pl in places.iter().rev().filter(|pl| pl.visible) {
            let Some(w) = self.windows.iter().find(|w| w.id == pl.id) else {
                continue;
            };
            let Some(v) = self.visual_of(pl.id, pl, now) else {
                continue;
            };
            let root = w.toplevel.wl_surface().clone();
            let origin = Self::origin_of(&v);
            let anchor = Self::anchor_of(&v);
            if !v.frame.contains(p.x, p.y)
                && !matches!(self.inner.wm.hit(p.x, p.y), Hit::Resize(w2, _) if w2 == pl.id)
            {
                continue;
            }
            let hit = self.inner.wm.hit(p.x, p.y);
            info!("inner: down id {id} at {:.0},{:.0} -> {hit:?}", p.x, p.y);
            match hit {
                Hit::Content(win) if win == pl.id => {
                    self.dismiss_popups(None);
                    if self.inner.wm.focused() != Some(win) || self.inner.layer_focus.is_some() {
                        self.inner.wm.focus(win);
                        self.inner.layer_focus = None;
                        self.inner_refocus();
                    }
                    let virt = anchor + (p - anchor).downscale(v.fit.scale);
                    match under_from_surface_tree(
                        &root,
                        virt - origin,
                        (0, 0),
                        WindowSurfaceType::ALL,
                    ) {
                        Some((s, o)) => self.client_touch_down(
                            id,
                            s,
                            origin + o.to_f64(),
                            anchor,
                            v.fit.scale,
                            p,
                            time_ms,
                        ),
                        None => {
                            self.inner.fingers.insert(id, Owner::Ignored);
                        }
                    }
                }
                Hit::Close(win) => {
                    if let Some(w) = self.windows.iter().find(|w| w.id == win) {
                        w.toplevel.send_close();
                    }
                    self.inner.fingers.insert(id, Owner::Chrome);
                }
                Hit::Minimize(win) => {
                    self.minimize_window(win);
                    self.inner.fingers.insert(id, Owner::Chrome);
                }
                Hit::Maximize(win) => {
                    self.inner.wm.toggle_maximize(win);
                    self.inner.fingers.insert(id, Owner::Chrome);
                }
                Hit::Snap(win) => {
                    self.inner.wm.focus(win);
                    self.inner.wm.cycle_snap(win);
                    self.inner_refocus();
                    self.inner.fingers.insert(id, Owner::Chrome);
                }
                Hit::Title(win) => {
                    self.dismiss_popups(None);
                    self.inner.wm.focus(win);
                    self.inner.layer_focus = None;
                    self.inner_refocus();
                    if self.inner.dtap.press(win, now, p.x, p.y) {
                        // Double tap on the title bar: maximize or restore.
                        self.inner.wm.toggle_maximize(win);
                    } else {
                        self.inner.wm.begin_move(win, p.x, p.y);
                    }
                    self.inner.fingers.insert(id, Owner::Chrome);
                }
                Hit::Resize(win, e) => {
                    self.dismiss_popups(None);
                    self.inner.wm.focus(win);
                    self.inner.layer_focus = None;
                    self.inner_refocus();
                    self.inner.wm.begin_resize(win, e, p.x, p.y);
                    self.inner.fingers.insert(id, Owner::Chrome);
                }
                _ => continue,
            }
            return;
        }
        // Panels below windows and the desktop background.
        let under = [Layer::Bottom, Layer::Background]
            .into_iter()
            .find_map(|l| self.pick_layers(l, p));
        if let Some((ls, s, o)) = under {
            self.dismiss_popups(Some(&s));
            self.focus_layer(&ls);
            self.client_touch_down(id, s, o, o, 1.0, p, time_ms);
            return;
        }
        self.dismiss_popups(None);
        self.inner.fingers.insert(id, Owner::Ignored);
    }

    /// The newest live layer surface that accepts keyboard focus, if any.
    fn default_layer_focus(&self) -> Option<WlSurface> {
        use smithay::wayland::shell::wlr_layer::KeyboardInteractivity;
        self.inner
            .layers
            .iter()
            .rev()
            .map(|l| l.wl_surface())
            .find(|s| {
                s.is_alive()
                    && layer_cached(s).keyboard_interactivity != KeyboardInteractivity::None
            })
            .cloned()
    }

    fn focus_layer(&mut self, ls: &LayerSurface) {
        use smithay::wayland::shell::wlr_layer::KeyboardInteractivity;
        if layer_cached(ls.wl_surface()).keyboard_interactivity != KeyboardInteractivity::None {
            self.inner.layer_focus = Some(ls.wl_surface().clone());
            self.inner_refocus();
        }
    }

    fn inner_move(&mut self, id: i32, p: Point<f64, Logical>, time_ms: u32, _now: u64) {
        self.inner.pointer = p;
        match self.inner.fingers.get(&id).cloned() {
            Some(Owner::Client {
                surface,
                origin,
                anchor,
                scale,
            }) => {
                if !surface.is_alive() {
                    return;
                }
                let virt = anchor + (p - anchor).downscale(scale);
                if let Some(t) = self.seat.get_touch().filter(|_| id != POINTER_ID) {
                    t.motion(
                        self,
                        Some((surface.clone(), origin)),
                        &TouchMotion {
                            slot: Some(id.max(0) as u32).into(),
                            location: virt,
                            time: time_ms,
                        },
                    );
                    t.frame(self);
                }
                if (self.pointer_emulation && id == 0) || id == POINTER_ID {
                    if let Some(ptr) = self.seat.get_pointer() {
                        ptr.motion(
                            self,
                            Some((surface, origin)),
                            &MotionEvent {
                                location: virt,
                                serial: SERIAL_COUNTER.next_serial(),
                                time: time_ms,
                            },
                        );
                        ptr.frame(self);
                    }
                }
            }
            Some(Owner::Chrome) if self.inner.wm.drag_to(p.x, p.y) => self.dirty = true,
            _ => {}
        }
    }

    fn inner_up(&mut self, id: i32, time_ms: u32) {
        match self.inner.fingers.remove(&id) {
            Some(Owner::Client {
                surface, origin, ..
            }) => {
                if let Some(t) = self.seat.get_touch().filter(|_| id != POINTER_ID) {
                    t.up(
                        self,
                        &UpEvent {
                            slot: Some(id.max(0) as u32).into(),
                            serial: SERIAL_COUNTER.next_serial(),
                            time: time_ms,
                        },
                    );
                    t.frame(self);
                }
                if (self.pointer_emulation && id == 0) || id == POINTER_ID {
                    if let Some(ptr) = self.seat.get_pointer() {
                        let _ = (&surface, origin);
                        ptr.button(
                            self,
                            &ButtonEvent {
                                button: 0x110,
                                state: ButtonState::Released,
                                serial: SERIAL_COUNTER.next_serial(),
                                time: time_ms,
                            },
                        );
                        ptr.frame(self);
                    }
                }
            }
            Some(Owner::Chrome) if self.inner.wm.end_drag().is_some() => self.dirty = true,
            _ => {}
        }
    }

    /// Time of the hold timeout constant, for the docs/tests.
    pub fn sync_timeout_ns() -> u64 {
        SYNC_TIMEOUT_NS
    }
}

impl Rect {
    /// Converts to the nested-mode layout rectangle type (only used for the stats and the legacy field).
    fn into_layout(self) -> crate::layout::Rect {
        crate::layout::Rect {
            x: self.x,
            y: self.y,
            w: self.w,
            h: self.h,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rig() -> (smithay::reexports::wayland_server::Display<State>, State) {
        let display: smithay::reexports::wayland_server::Display<State> =
            smithay::reexports::wayland_server::Display::new().unwrap();
        let s = State::new(&display.handle(), (2880, 1840), 320, 60.0, None);
        (display, s)
    }

    #[test]
    fn chrome_theme_applies_live_is_idempotent_and_reaches_the_layout() {
        use crate::chrome_theme::Side;
        let (_d, mut s) = rig();
        s.set_wm_inner(true);
        s.set_output((2880, 1840), 320, 60.0);
        let mut now = 0u64;
        let mut settle = |s: &mut State| {
            for _ in 0..6 {
                now += 50_000_000;
                s.inner_tick(now);
            }
        };
        settle(&mut s);
        let base = s.inner.wm.layout().chrome;
        s.dirty = false;
        s.set_chrome_theme("");
        s.set_chrome_theme("future.key=1\nversion=1");
        assert!(
            !s.dirty,
            "an unchanged theme draws nothing (idle stays idle)"
        );
        s.set_chrome_theme("title.height.touch=64\nbutton.side=left\ntitle.active=#102030");
        assert!(s.dirty, "a changed theme redraws");
        assert_eq!(
            s.inner.wm.button_layout().side,
            Side::Left,
            "order and side apply at once"
        );
        settle(&mut s);
        let now_chrome = s.inner.wm.layout().chrome;
        assert!(
            now_chrome.title_h > base.title_h,
            "{now_chrome:?} vs {base:?}"
        );
        assert_eq!(now_chrome.border, base.border);
        s.dirty = false;
        s.set_chrome_theme("title.height.touch=64\nbutton.side=left\ntitle.active=#102030");
        assert!(!s.dirty);
        // a colour-only change does not touch the layout
        s.set_chrome_theme("title.height.touch=64\nbutton.side=left\ntitle.active=#001122");
        assert!(s.dirty && !s.inner.env_dirty);
        // empty text goes back to the built-in look and its metrics
        s.set_chrome_theme("");
        settle(&mut s);
        assert_eq!(s.inner.wm.layout().chrome, base);
        assert_eq!(s.inner.wm.button_layout().side, Side::Right);
    }

    #[test]
    fn chrome_preview_is_off_by_default_and_switches_the_inner_wm_for_its_lifetime() {
        let (_d, mut s) = rig();
        assert!(!s.chrome_preview && !s.inner.active);
        s.dirty = false;
        s.set_chrome_preview(false);
        assert!(!s.dirty);
        s.set_chrome_preview(true);
        assert!(s.chrome_preview && s.inner.active && s.dirty);
        s.inner_tick(1_000_000);
        assert!(s.inner.wm.layout().usable.w > 0);
        s.set_chrome_preview(true); // idempotent
        s.set_chrome_preview(false);
        assert!(
            !s.chrome_preview && !s.inner.active,
            "nested window manager restored"
        );
        // an explicit window manager choice made while previewing is kept
        s.set_chrome_preview(true);
        s.set_wm_inner(true);
        s.set_chrome_preview(false);
        assert!(s.inner.active);
    }

    #[test]
    fn wm_mode_parsing() {
        assert!(wm_mode_is_inner(Some("inner")));
        assert!(wm_mode_is_inner(Some(" Inner\n")));
        assert!(!wm_mode_is_inner(Some("nested")));
        assert!(!wm_mode_is_inner(Some("")));
        assert!(!wm_mode_is_inner(None), "default is nested");
    }

    #[test]
    fn intersect_falls_back_to_the_first_rect_when_disjoint() {
        let a = Rect::new(0, 0, 100, 100);
        assert_eq!(
            intersect(a, Rect::new(50, 50, 100, 100)),
            Rect::new(50, 50, 50, 50)
        );
        assert_eq!(intersect(a, Rect::new(200, 200, 5, 5)), a);
    }

    #[test]
    fn resize_edges_map_to_the_window_manager_edges() {
        use xdg_toplevel::ResizeEdge as R;
        let e = edges_from_xdg(R::TopLeft);
        assert!(e.top && e.left && !e.bottom && !e.right);
        let e = edges_from_xdg(R::Right);
        assert!(e.right && !e.left && !e.top && !e.bottom);
        assert!(edges_from_xdg(R::BottomRight).bottom);
        assert!(!edges_from_xdg(R::None).any());
    }

    #[test]
    fn decoration_modes() {
        assert_eq!(deco_mode(Deco::Client), DecoMode::ClientSide);
        assert_eq!(deco_mode(Deco::Server), DecoMode::ServerSide);
        assert_eq!(deco_mode(Deco::Unbound), DecoMode::ServerSide);
    }

    #[test]
    fn inner_state_defaults_to_nested() {
        assert!(!Inner::new().active);
    }
}
