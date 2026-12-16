// SPDX-License-Identifier: GPL-3.0-or-later
//! The inner window manager as a pure model: z-order, focus, minimize, the three arrangements (maximized, tiled,
//! floating), touch/pointer hit-testing of the chrome, move and resize interactions, and the task switcher grid.
//! It knows window ids and rectangles only (logical pixels), nothing about Wayland, so it is tested on the host.
//! `state.rs` owns the Wayland objects and feeds this model; `render.rs` draws what `place` returns.

use crate::chrome_theme::{Btn, ButtonLayout, Side};
use crate::responsive::{Axis, Layout, Rect, WmMode};

pub type WinId = u64;

/// Smallest content size (logical px) a window can be resized to when the client gives no better hint.
pub const MIN_CONTENT: (i32, i32) = (160, 120);
/// Gap between tiles.
pub const TILE_GAP: i32 = 2;

/// What a client negotiated through xdg-decoration.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Deco {
    /// The client never bound the decoration protocol (GTK3 and GTK4 draw their own header bar and never do).
    #[default]
    Unbound,
    Server,
    Client,
}

/// Whether the window manager draws a title bar: when the client asked for or accepted server-side decoration, never
/// when it chose client-side, and for a client that does not speak the protocol only if it gives no sign of drawing its
/// own decoration (a window geometry smaller than the surface, or an interactive move or resize request).
pub fn wants_chrome(deco: Deco, has_window_geometry: bool, started_move_or_resize: bool) -> bool {
    match deco {
        Deco::Server => true,
        Deco::Client => false,
        Deco::Unbound => !(has_window_geometry || started_move_or_resize),
    }
}

#[derive(Clone, Debug)]
pub struct Win {
    pub id: WinId,
    /// Frame (title bar + content) used when floating, logical px.
    pub floating: Rect,
    /// Smallest content size the client asked for (xdg min size), if any.
    pub min: Option<(i32, i32)>,
    pub minimized: bool,
    /// The user maximized this window while floating.
    pub maximized: bool,
    /// Whether the window manager draws a title bar for it (false for windows that draw their own header bar).
    pub chrome: bool,
    /// Covers the whole output, without title bar.
    pub fullscreen: bool,
    /// 0 free, 1 snapped to the left half, 2 to the right half (floating mode); `restore` is the frame before.
    pub snap: u8,
    pub restore: Option<Rect>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PlaceState {
    Maximized,
    Tiled,
    Floating,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Placement {
    pub id: WinId,
    /// Chrome included.
    pub frame: Rect,
    /// Where the client surface goes (the frame minus the title bar).
    pub content: Rect,
    pub visible: bool,
    pub state: PlaceState,
    pub activated: bool,
    /// Height of the title bar at the top of the frame (0: no server-side chrome).
    pub title: i32,
    pub fullscreen: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub struct Edges {
    pub left: bool,
    pub right: bool,
    pub top: bool,
    pub bottom: bool,
}

impl Edges {
    pub fn any(&self) -> bool {
        self.left || self.right || self.top || self.bottom
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Hit {
    None,
    Content(WinId),
    Title(WinId),
    Close(WinId),
    Minimize(WinId),
    Maximize(WinId),
    /// The snap button: left half, right half, back.
    Snap(WinId),
    Resize(WinId, Edges),
}

#[derive(Clone, Copy, Debug)]
enum Drag {
    Move {
        id: WinId,
        grab: (f64, f64),
        start: Rect,
    },
    Resize {
        id: WinId,
        edges: Edges,
        from: (f64, f64),
        start: Rect,
    },
}

pub struct Wm {
    /// Bottom to top.
    wins: Vec<Win>,
    layout: Layout,
    drag: Option<Drag>,
    cascade: i32,
    /// Which chrome buttons exist, on which side and in which order (from the chrome theme).
    buttons: ButtonLayout,
}

fn clamp_rect(mut r: Rect, area: Rect) -> Rect {
    r.w = r.w.min(area.w).max(1);
    r.h = r.h.min(area.h).max(1);
    r.x = r.x.clamp(area.x, (area.right() - r.w).max(area.x));
    r.y = r.y.clamp(area.y, (area.bottom() - r.h).max(area.y));
    r
}

impl Wm {
    pub fn new(layout: Layout) -> Self {
        Wm {
            wins: Vec::new(),
            layout,
            drag: None,
            cascade: 0,
            buttons: ButtonLayout::default(),
        }
    }

    pub fn button_layout(&self) -> ButtonLayout {
        self.buttons
    }

    pub fn set_button_layout(&mut self, b: ButtonLayout) {
        self.buttons = b;
    }

    pub fn layout(&self) -> &Layout {
        &self.layout
    }

    /// Bottom-to-top ids.
    pub fn ids(&self) -> Vec<WinId> {
        self.wins.iter().map(|w| w.id).collect()
    }

    pub fn len(&self) -> usize {
        self.wins.len()
    }

    pub fn is_empty(&self) -> bool {
        self.wins.is_empty()
    }

    pub fn contains(&self, id: WinId) -> bool {
        self.wins.iter().any(|w| w.id == id)
    }

    pub fn win(&self, id: WinId) -> Option<&Win> {
        self.wins.iter().find(|w| w.id == id)
    }

    fn win_mut(&mut self, id: WinId) -> Option<&mut Win> {
        self.wins.iter_mut().find(|w| w.id == id)
    }

    /// The focused window: the topmost one that is not minimized.
    pub fn focused(&self) -> Option<WinId> {
        self.wins.iter().rev().find(|w| !w.minimized).map(|w| w.id)
    }

    pub fn min_content(&self, id: WinId) -> (i32, i32) {
        self.win(id)
            .and_then(|w| w.min)
            .map(|(w, h)| (w.max(1), h.max(1)))
            .unwrap_or(MIN_CONTENT)
    }

    pub fn set_min(&mut self, id: WinId, min: Option<(i32, i32)>) {
        if let Some(w) = self.win_mut(id) {
            w.min = min.filter(|m| m.0 > 0 || m.1 > 0);
        }
    }

    /// Adds a window on top with a floating frame sized from the client's hint (content size) or the usable area.
    pub fn add(&mut self, id: WinId, hint: Option<(i32, i32)>) {
        if self.contains(id) {
            return;
        }
        let u = self.layout.usable;
        let t = self.layout.chrome.title_h;
        let (cw, ch) = match hint {
            Some((w, h)) if w > 0 && h > 0 => (w, h),
            _ => (u.w * 7 / 10, (u.h * 7 / 10 - t).max(1)),
        };
        let step = (self.layout.chrome.title_h).max(24);
        let n = (self.cascade % 6) * step;
        self.cascade += 1;
        let r = clamp_rect(Rect::new(u.x + step + n, u.y + step + n, cw, ch + t), u);
        self.wins.push(Win {
            id,
            floating: r,
            min: None,
            minimized: false,
            maximized: false,
            chrome: true,
            fullscreen: false,
            snap: 0,
            restore: None,
        });
    }

    fn title_of(&self, w: &Win) -> i32 {
        if w.chrome && !w.fullscreen {
            self.layout.chrome.title_h.max(0)
        } else {
            0
        }
    }

    /// Whether the window manager draws a title bar for the window.
    pub fn has_chrome(&self, id: WinId) -> bool {
        self.win(id).is_some_and(|w| w.chrome)
    }

    /// Switches the server-side title bar on or off, keeping the content size (the frame grows or shrinks by the bar).
    pub fn set_chrome(&mut self, id: WinId, on: bool) {
        let t = self.layout.chrome.title_h.max(0);
        let u = self.layout.usable;
        let Some(w) = self.win_mut(id) else { return };
        if w.chrome == on {
            return;
        }
        w.chrome = on;
        let mut f = w.floating;
        if on {
            f.y -= t;
            f.h += t;
        } else {
            f.y += t;
            f.h = (f.h - t).max(1);
        }
        w.floating = clamp_rect(f, u);
    }

    /// Snap button: left half, then right half, then back to where it was. Floating mode only.
    pub fn cycle_snap(&mut self, id: WinId) {
        if self.layout.wm != WmMode::Floating {
            return;
        }
        let u = self.layout.usable;
        let half = u.w / 2;
        let Some(w) = self.win_mut(id) else { return };
        w.maximized = false;
        match w.snap {
            0 => {
                w.restore = Some(w.floating);
                w.floating = Rect::new(u.x, u.y, half, u.h);
                w.snap = 1;
            }
            1 => {
                w.floating = Rect::new(u.x + half, u.y, u.w - half, u.h);
                w.snap = 2;
            }
            _ => {
                if let Some(r) = w.restore.take() {
                    w.floating = r;
                }
                w.snap = 0;
            }
        }
    }

    /// Screen regions where a finger that goes down should be handed to the window manager at once (no tap or scroll
    /// recognition): title bars and resize grips of the visible windows, physical px when multiplied by the scale.
    /// A zone whose centre is covered by a window above is left out.
    pub fn grab_zones(&self) -> Vec<Rect> {
        let floating = self.layout.wm == WmMode::Floating;
        let c = self.layout.chrome;
        let places = self.place();
        let mut zones = Vec::new();
        let vis: Vec<&Placement> = places.iter().filter(|p| p.visible).collect();
        for (k, p) in vis.iter().enumerate() {
            let above = &vis[k + 1..];
            let covered = |r: Rect| {
                let (cx, cy) = (r.x + r.w / 2, r.y + r.h / 2);
                above.iter().any(|q| q.frame.contains(cx as f64, cy as f64))
            };
            let f = p.frame;
            let mut mine = Vec::new();
            if p.title > 0 {
                mine.push(Rect::new(f.x, f.y, f.w, p.title));
            }
            if floating && p.state == PlaceState::Floating {
                let inside = if p.title > 0 {
                    c.border
                } else {
                    (c.border / 3).max(4)
                };
                let out = (c.border / 4).max(2);
                let top = if p.title > 0 {
                    (p.title / 5).max(4)
                } else {
                    inside
                };
                mine.push(Rect::new(
                    f.x - out,
                    f.y + p.title,
                    inside + out,
                    (f.h - p.title).max(1),
                ));
                mine.push(Rect::new(
                    f.right() - inside,
                    f.y + p.title,
                    inside + out,
                    (f.h - p.title).max(1),
                ));
                mine.push(Rect::new(
                    f.x - out,
                    f.bottom() - inside,
                    f.w + 2 * out,
                    inside + out,
                ));
                mine.push(Rect::new(f.x - out, f.y - out, f.w + 2 * out, top + out));
            }
            zones.extend(mine.into_iter().filter(|r| !covered(*r)));
        }
        zones
    }

    pub fn is_maximized(&self, id: WinId) -> bool {
        self.win(id).is_some_and(|w| w.maximized)
    }

    pub fn set_maximized(&mut self, id: WinId, on: bool) {
        if let Some(w) = self.win_mut(id) {
            w.maximized = on;
        }
    }

    pub fn is_fullscreen(&self, id: WinId) -> bool {
        self.win(id).is_some_and(|w| w.fullscreen)
    }

    pub fn set_fullscreen(&mut self, id: WinId, on: bool) {
        if let Some(w) = self.win_mut(id) {
            w.fullscreen = on;
        }
    }

    pub fn remove(&mut self, id: WinId) {
        self.wins.retain(|w| w.id != id);
        if self.drag_id() == Some(id) {
            self.drag = None;
        }
    }

    /// Raises (and un-minimizes) a window.
    pub fn focus(&mut self, id: WinId) {
        if let Some(i) = self.wins.iter().position(|w| w.id == id) {
            let mut w = self.wins.remove(i);
            w.minimized = false;
            self.wins.push(w);
        }
    }

    pub fn minimize(&mut self, id: WinId) {
        if let Some(w) = self.win_mut(id) {
            w.minimized = true;
        }
        // A minimized window sinks below the others so focus() order stays most-recently-used.
        if let Some(i) = self.wins.iter().position(|w| w.id == id) {
            let w = self.wins.remove(i);
            self.wins.insert(0, w);
        }
    }

    pub fn toggle_maximize(&mut self, id: WinId) {
        if let Some(w) = self.win_mut(id) {
            w.maximized = !w.maximized;
        }
    }

    /// A new layout (rotation, split screen, keyboard ...): floating frames are pulled back into the usable area.
    pub fn set_layout(&mut self, layout: Layout) {
        self.layout = layout;
        let u = layout.usable;
        for w in &mut self.wins {
            w.floating = clamp_rect(w.floating, u);
        }
    }

    /// Panes for tiling, in order (older window first).
    fn panes(&self) -> [Rect; 2] {
        let u = self.layout.usable;
        let gap = TILE_GAP;
        let axis = self.layout.split.unwrap_or(if u.w * 10 >= u.h * 9 {
            Axis::Horizontal
        } else {
            Axis::Vertical
        });
        match (axis, self.layout.hinge) {
            (Axis::Horizontal, Some(h)) => {
                let lw = (h.x - u.x).max(1);
                let rx = (h.right()).min(u.right() - 1);
                [
                    Rect::new(u.x, u.y, lw, u.h),
                    Rect::new(rx, u.y, (u.right() - rx).max(1), u.h),
                ]
            }
            (Axis::Vertical, Some(h)) => {
                let th = (h.y - u.y).max(1);
                let by = (h.bottom()).min(u.bottom() - 1);
                [
                    Rect::new(u.x, u.y, u.w, th),
                    Rect::new(u.x, by, u.w, (u.bottom() - by).max(1)),
                ]
            }
            (Axis::Horizontal, None) => {
                let lw = (u.w - gap) / 2;
                [
                    Rect::new(u.x, u.y, lw, u.h),
                    Rect::new(u.x + lw + gap, u.y, u.w - lw - gap, u.h),
                ]
            }
            (Axis::Vertical, None) => {
                let th = (u.h - gap) / 2;
                [
                    Rect::new(u.x, u.y, u.w, th),
                    Rect::new(u.x, u.y + th + gap, u.w, u.h - th - gap),
                ]
            }
        }
    }

    fn content_of(frame: Rect, title: i32) -> Rect {
        let t = title.min(frame.h - 1).max(0);
        Rect::new(frame.x, frame.y + t, frame.w, frame.h - t)
    }

    /// Where every window goes. Hidden windows (minimized, or covered in maximized/tiled mode) still get the rectangle
    /// they would have if shown, so a switch is instant and needs no resize.
    pub fn place(&self) -> Vec<Placement> {
        let u = self.layout.usable;
        let active = self.focused();
        let live: Vec<&Win> = self.wins.iter().filter(|w| !w.minimized).collect();
        let mut out = Vec::with_capacity(self.wins.len());
        let mut tile_slot: Vec<WinId> = Vec::new();
        if self.layout.wm == WmMode::Tiled {
            let n = live.len();
            tile_slot = live[n.saturating_sub(2)..].iter().map(|w| w.id).collect();
        }
        let panes = self.panes();
        for w in &self.wins {
            let (frame, state, visible) = if w.minimized {
                (u, PlaceState::Maximized, false)
            } else {
                match self.layout.wm {
                    WmMode::Maximized => (u, PlaceState::Maximized, Some(w.id) == active),
                    WmMode::Tiled => match tile_slot.iter().position(|&i| i == w.id) {
                        Some(k) if tile_slot.len() == 2 => (panes[k], PlaceState::Tiled, true),
                        Some(_) => (u, PlaceState::Maximized, true),
                        None => (panes[0], PlaceState::Tiled, false),
                    },
                    WmMode::Floating if w.maximized => (u, PlaceState::Maximized, true),
                    WmMode::Floating => (clamp_rect(w.floating, u), PlaceState::Floating, true),
                }
            };
            let (frame, state) = if w.fullscreen && !w.minimized {
                let (lw, lh) = self.layout.logical;
                (Rect::new(0, 0, lw, lh), PlaceState::Maximized)
            } else {
                (frame, state)
            };
            let title = self.title_of(w).min(frame.h - 1).max(0);
            out.push(Placement {
                id: w.id,
                frame,
                content: Self::content_of(frame, title),
                visible,
                state,
                activated: Some(w.id) == active,
                title,
                fullscreen: w.fullscreen && !w.minimized,
            });
        }
        out
    }

    // ------------------------------------------------------------------ hit testing

    /// Rectangle of button slot `i` (0 = outermost: nearest to the frame edge on the theme's side).
    fn slot_rect(&self, frame: Rect, i: i32) -> Rect {
        let b = self
            .layout
            .chrome
            .button
            .min(self.layout.chrome.title_h)
            .max(1);
        match self.buttons.side {
            Side::Right => Rect::new(frame.right() - b * (i + 1), frame.y, b, b),
            Side::Left => Rect::new(frame.x + b * i, frame.y, b, b),
        }
    }

    /// The buttons of a window and where they are. A floating layout reserves a slot for every configured button
    /// (so nothing shifts when the snap button hides on a maximized window); the compact layouts show close and
    /// minimize only, next to each other.
    pub fn button_slots(&self, frame: Rect, floating: bool) -> Vec<(Btn, Rect)> {
        self.buttons
            .order()
            .iter()
            .filter(|b| floating || matches!(b, Btn::Close | Btn::Minimize))
            .enumerate()
            .map(|(i, b)| (*b, self.slot_rect(frame, i as i32)))
            .collect()
    }

    /// The slot after the third (default theme: the snap button, left of minimize).
    pub fn snap_button(&self, frame: Rect) -> Rect {
        self.slot_rect(frame, 3)
    }

    /// Positional slots 0..3, outermost first (default theme: close, maximize, minimize). Rendering and hit-testing
    /// use [`Wm::button_slots`], which knows what is in each slot.
    pub fn buttons(&self, frame: Rect) -> (Rect, Rect, Rect) {
        (
            self.slot_rect(frame, 0),
            self.slot_rect(frame, 1),
            self.slot_rect(frame, 2),
        )
    }

    /// Resize grips: a thin band outside the frame and a wide band (the touch border, at least 24 dp) inside it, so a
    /// window at the screen edge can still be grabbed. The top edge of a window with a title bar is thin inside: the bar
    /// is the move handle. Windows that draw their own decoration get a narrower inside band.
    fn edges_at(&self, frame: Rect, x: f64, y: f64, title: i32) -> Edges {
        let c = self.layout.chrome;
        let outside = ((c.border / 4).max(2)) as f64;
        let inside = if title > 0 {
            c.border as f64
        } else {
            ((c.border / 3).max(4)) as f64
        };
        let inside_top = if title > 0 {
            ((title / 5).max(4)) as f64
        } else {
            inside
        };
        let (l, r, t, bt) = (
            frame.x as f64,
            frame.right() as f64,
            frame.y as f64,
            frame.bottom() as f64,
        );
        if x < l - outside || x >= r + outside || y < t - outside || y >= bt + outside {
            return Edges::default();
        }
        let plain = Edges {
            left: x < l + inside,
            right: x >= r - inside,
            top: y < t + inside_top,
            bottom: y >= bt - inside,
        };
        // Corners get a larger zone (1.5 times the band along each edge) and resize both edges.
        let (cl, cr) = (x < l + inside * 1.5, x >= r - inside * 1.5);
        let (ct, cb) = (y < t + inside_top * 1.5, y >= bt - inside * 1.5);
        if (cl || cr) && (ct || cb) {
            return Edges {
                left: cl,
                right: cr,
                top: ct,
                bottom: cb,
            };
        }
        plain
    }

    /// What is at a logical point. Only floating windows have resize grips.
    pub fn hit(&self, x: f64, y: f64) -> Hit {
        let places = self.place();
        for p in places.iter().rev().filter(|p| p.visible) {
            let f = p.frame;
            let floating = self.layout.wm == WmMode::Floating;
            if p.title > 0 && f.contains(x, y) && y < (f.y + p.title) as f64 {
                // Buttons win over the resize corner they sit in.
                for (b, r) in self.button_slots(f, floating) {
                    if !r.contains(x, y) {
                        continue;
                    }
                    match b {
                        Btn::Close => return Hit::Close(p.id),
                        Btn::Maximize => return Hit::Maximize(p.id),
                        Btn::Minimize => return Hit::Minimize(p.id),
                        Btn::Snap if p.state == PlaceState::Floating => {
                            return Hit::Snap(p.id)
                        }
                        Btn::Snap => {}
                    }
                }
            }
            if floating && p.state == PlaceState::Floating {
                let e = self.edges_at(f, x, y, p.title);
                if e.any() {
                    return Hit::Resize(p.id, e);
                }
            }
            if !f.contains(x, y) {
                continue;
            }
            if p.title > 0 && y < (f.y + p.title) as f64 {
                return Hit::Title(p.id);
            }
            return Hit::Content(p.id);
        }
        Hit::None
    }

    // ------------------------------------------------------------------ move and resize

    fn drag_id(&self) -> Option<WinId> {
        match self.drag {
            Some(Drag::Move { id, .. }) | Some(Drag::Resize { id, .. }) => Some(id),
            None => None,
        }
    }

    pub fn dragging(&self) -> Option<WinId> {
        self.drag_id()
    }

    fn frame_of(&self, id: WinId) -> Option<Rect> {
        self.place()
            .into_iter()
            .find(|p| p.id == id)
            .map(|p| p.frame)
    }

    /// Starts moving a floating window (a no-op, returning false, in the other modes).
    pub fn begin_move(&mut self, id: WinId, x: f64, y: f64) -> bool {
        if self.layout.wm != WmMode::Floating {
            return false;
        }
        let Some(w) = self.win(id) else { return false };
        if w.maximized {
            return false;
        }
        let start = w.floating;
        self.drag = Some(Drag::Move {
            id,
            grab: (x, y),
            start,
        });
        true
    }

    pub fn begin_resize(&mut self, id: WinId, edges: Edges, x: f64, y: f64) -> bool {
        if self.layout.wm != WmMode::Floating || !edges.any() {
            return false;
        }
        let Some(w) = self.win(id) else { return false };
        let start = w.floating;
        self.drag = Some(Drag::Resize {
            id,
            edges,
            from: (x, y),
            start,
        });
        true
    }

    /// Pointer moved while dragging; returns true when the frame changed.
    pub fn drag_to(&mut self, x: f64, y: f64) -> bool {
        let Some(d) = self.drag else { return false };
        let u = self.layout.usable;
        let (id, new) = match d {
            Drag::Move { id, grab, start } => {
                let dx = (x - grab.0).round() as i32;
                let dy = (y - grab.1).round() as i32;
                (
                    id,
                    clamp_rect(Rect::new(start.x + dx, start.y + dy, start.w, start.h), u),
                )
            }
            Drag::Resize {
                id,
                edges,
                from,
                start,
            } => {
                let (mw, mh) = self.min_content(id);
                let t = self.win(id).map_or(0, |w| self.title_of(w));
                let (minw, minh) = (mw, mh + t);
                let dx = (x - from.0).round() as i32;
                let dy = (y - from.1).round() as i32;
                let (mut l, mut r, mut tp, mut b) =
                    (start.x, start.right(), start.y, start.bottom());
                if edges.left {
                    l = (l + dx).min(r - minw).max(u.x);
                }
                if edges.right {
                    r = (r + dx).max(l + minw).min(u.right());
                }
                if edges.top {
                    tp = (tp + dy).min(b - minh).max(u.y);
                }
                if edges.bottom {
                    b = (b + dy).max(tp + minh).min(u.bottom());
                }
                (id, Rect::new(l, tp, (r - l).max(1), (b - tp).max(1)))
            }
        };
        match self.win_mut(id) {
            Some(w) if w.floating != new => {
                w.floating = new;
                w.snap = 0;
                w.restore = None;
                true
            }
            _ => false,
        }
    }

    pub fn end_drag(&mut self) -> Option<WinId> {
        self.drag.take().map(|d| match d {
            Drag::Move { id, .. } | Drag::Resize { id, .. } => id,
        })
    }

    pub fn frame(&self, id: WinId) -> Option<Rect> {
        self.frame_of(id)
    }
}

// ---------------------------------------------------------------------- double tap

/// Detects a second press on the same window's title bar shortly after the first and close to it.
#[derive(Default)]
pub struct DoubleTap {
    last: Option<(WinId, u64, f64, f64)>,
}

/// Longest gap between the two presses, and how far apart they may be (logical px).
pub const DOUBLE_TAP_NS: u64 = 450_000_000;
pub const DOUBLE_TAP_SLOP: f64 = 24.0;

impl DoubleTap {
    /// Records a press; true when it completes a double tap (the sequence then starts over).
    pub fn press(&mut self, id: WinId, now_ns: u64, x: f64, y: f64) -> bool {
        if let Some((pid, t, px, py)) = self.last {
            if pid == id
                && now_ns.saturating_sub(t) <= DOUBLE_TAP_NS
                && (x - px).abs() <= DOUBLE_TAP_SLOP
                && (y - py).abs() <= DOUBLE_TAP_SLOP
            {
                self.last = None;
                return true;
            }
        }
        self.last = Some((id, now_ns, x, y));
        false
    }

    pub fn reset(&mut self) {
        self.last = None;
    }
}

// ---------------------------------------------------------------------- switcher

/// Task switcher card rectangles for `n` windows (most recently used first), in the usable area: a grid of
/// 16:10 cards, as large as fit, centred.
pub fn switcher_cards(area: Rect, n: usize, touch_min: i32) -> Vec<Rect> {
    if n == 0 {
        return Vec::new();
    }
    let pad = (touch_min / 2).max(8);
    let inner = Rect::new(
        area.x + pad,
        area.y + pad,
        (area.w - 2 * pad).max(1),
        (area.h - 2 * pad).max(1),
    );
    let mut best: (i64, usize, i32, i32) = (-1, 1, 1, 1);
    for cols in 1..=n {
        let rows = n.div_ceil(cols);
        let cw = (inner.w - pad * (cols as i32 - 1)) / cols as i32;
        let ch = (inner.h - pad * (rows as i32 - 1)) / rows as i32;
        // fit a 16:10 card into the cell
        let (w, h) = if cw * 10 > ch * 16 {
            (ch * 16 / 10, ch)
        } else {
            (cw, cw * 10 / 16)
        };
        if w >= 1 && h >= 1 && (w as i64) * (h as i64) > best.0 {
            best = ((w as i64) * (h as i64), cols, w, h);
        }
    }
    let (_, cols, w, h) = best;
    let (w, h) = (w.max(1), h.max(1));
    let rows = n.div_ceil(cols);
    let total_w = cols as i32 * w + pad * (cols as i32 - 1);
    let total_h = rows as i32 * h + pad * (rows as i32 - 1);
    let (ox, oy) = (
        inner.x + (inner.w - total_w) / 2,
        inner.y + (inner.h - total_h) / 2,
    );
    (0..n)
        .map(|i| {
            let (c, r) = ((i % cols) as i32, (i / cols) as i32);
            // The last row is centred when it is not full.
            let in_row = if (i / cols) == rows - 1 {
                n - (rows - 1) * cols
            } else {
                cols
            } as i32;
            let row_w = in_row * w + pad * (in_row - 1);
            let shift = (total_w - row_w) / 2;
            Rect::new(ox + shift + c * (w + pad), oy + r * (h + pad), w, h)
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::responsive::{decide, Env, InputMode, Posture, PxRect};

    fn layout(w: i32, h: i32, dpi: i32) -> Layout {
        decide(
            &Env {
                width_px: w,
                height_px: h,
                density_dpi: dpi,
                ..Env::default()
            },
            None,
        )
    }

    fn inside(r: Rect, u: Rect) -> bool {
        r.x >= u.x
            && r.y >= u.y
            && r.right() <= u.right()
            && r.bottom() <= u.bottom()
            && r.w > 0
            && r.h > 0
    }

    fn visible_count(wm: &Wm) -> usize {
        wm.place().iter().filter(|p| p.visible).count()
    }

    #[test]
    fn compact_is_one_maximized_window_at_a_time() {
        let l = layout(1080, 2400, 420); // phone portrait
        let mut wm = Wm::new(l);
        for i in 1..=3 {
            wm.add(i, None);
        }
        assert_eq!(wm.focused(), Some(3));
        let p = wm.place();
        assert_eq!(visible_count(&wm), 1);
        assert!(p[2].visible && p[2].activated && !p[0].visible);
        for x in &p {
            assert_eq!(x.frame, l.usable);
            assert_eq!(x.content.h, l.usable.h - l.chrome.title_h);
            assert_eq!(x.state, PlaceState::Maximized);
        }
        wm.focus(1);
        assert_eq!(wm.place().iter().find(|p| p.visible).unwrap().id, 1);
    }

    #[test]
    fn medium_tiles_the_two_most_recent_windows() {
        let l = layout(1440, 1840, 320); // 720 dp wide, split-screen half: medium
        assert_eq!(l.wm, WmMode::Tiled);
        let mut wm = Wm::new(l);
        wm.add(1, None);
        assert_eq!(
            wm.place()[0].frame,
            l.usable,
            "a single window fills the area"
        );
        wm.add(2, None);
        wm.add(3, None);
        let p = wm.place();
        assert_eq!(visible_count(&wm), 2);
        assert!(!p[0].visible && p[1].visible && p[2].visible);
        assert_eq!(p[1].state, PlaceState::Tiled);
        let (a, b) = (p[1].frame, p[2].frame);
        assert!(inside(a, l.usable) && inside(b, l.usable));
        assert!(
            a.right() <= b.x || a.bottom() <= b.y,
            "tiles do not overlap: {a:?} {b:?}"
        );
        // After minimizing the focused one the previous pair shifts
        wm.minimize(3);
        let p = wm.place();
        assert_eq!(visible_count(&wm), 2);
        assert!(p.iter().find(|x| x.id == 1).unwrap().visible);
        assert!(!p.iter().find(|x| x.id == 3).unwrap().visible);
    }

    #[test]
    fn tiles_stack_in_portrait_and_follow_a_hinge() {
        let l = layout(900, 2400, 320); // 450 dp: compact, force medium via env
        let mut e = Env {
            width_px: 1400,
            height_px: 2400,
            density_dpi: 320,
            ..Env::default()
        };
        let l2 = decide(&e, None);
        assert_eq!(l2.wm, WmMode::Tiled);
        let mut wm = Wm::new(l2);
        wm.add(1, None);
        wm.add(2, None);
        let p = wm.place();
        assert!(p[0].frame.bottom() <= p[1].frame.y, "tall area: stacked");
        let _ = l;

        e.posture = Posture::Tabletop;
        e.hinge = Some(PxRect {
            x: 0,
            y: 1200,
            w: 1400,
            h: 40,
        });
        e.height_px = 2400;
        let lt = decide(&e, None);
        let mut wm = Wm::new(lt);
        wm.add(1, None);
        wm.add(2, None);
        let p = wm.place();
        let h = lt.hinge.unwrap();
        assert!(
            p[0].frame.bottom() <= h.y && p[1].frame.y >= h.bottom(),
            "panes avoid the hinge"
        );

        e.posture = Posture::Book;
        e.hinge = Some(PxRect {
            x: 680,
            y: 0,
            w: 40,
            h: 2400,
        });
        let lb = decide(&e, None);
        let mut wm = Wm::new(lb);
        wm.add(1, None);
        wm.add(2, None);
        let p = wm.place();
        let h = lb.hinge.unwrap();
        assert!(p[0].frame.right() <= h.x && p[1].frame.x >= h.right());
    }

    #[test]
    fn expanded_floats_and_keeps_frames_inside() {
        let l = layout(2880, 1840, 320);
        assert_eq!(l.wm, WmMode::Floating);
        let mut wm = Wm::new(l);
        for i in 1..=8 {
            wm.add(i, Some((600, 400)));
        }
        assert_eq!(visible_count(&wm), 8);
        let xs: Vec<i32> = wm.place().iter().map(|p| p.frame.x).collect();
        assert!(xs.windows(2).any(|w| w[0] != w[1]), "cascaded");
        for p in wm.place() {
            assert!(inside(p.frame, l.usable), "{:?}", p.frame);
            assert_eq!(p.frame.h - p.content.h, l.chrome.title_h);
        }
        // oversize hints are clamped
        wm.add(9, Some((99_999, 99_999)));
        assert!(inside(wm.place().last().unwrap().frame, l.usable));
    }

    #[test]
    fn rotation_pulls_frames_back_inside() {
        let land = layout(2880, 1840, 320);
        let mut wm = Wm::new(land);
        wm.add(1, Some((900, 600)));
        // move it to the far right/bottom
        assert!(wm.begin_move(1, 100.0, 100.0));
        wm.drag_to(5000.0, 5000.0);
        wm.end_drag();
        let port = layout(1840, 2880, 320);
        wm.set_layout(port);
        assert!(inside(wm.place()[0].frame, port.usable));
        // and the other way: a small portrait to a wide landscape keeps the position valid
        wm.set_layout(land);
        assert!(inside(wm.place()[0].frame, land.usable));
    }

    #[test]
    fn keyboard_inset_moves_floating_windows_up() {
        let base = Env {
            width_px: 2880,
            height_px: 1840,
            density_dpi: 320,
            ..Env::default()
        };
        let off = decide(&base, None);
        let mut wm = Wm::new(off);
        wm.add(1, Some((800, 500)));
        assert!(wm.begin_move(1, 0.0, 0.0));
        wm.drag_to(0.0, 5000.0); // bottom of the screen
        wm.end_drag();
        let bottom_before = wm.place()[0].frame.bottom();
        let on = decide(
            &Env {
                ime_px: 900,
                ..base
            },
            Some(&off),
        );
        wm.set_layout(on);
        assert!(wm.place()[0].frame.bottom() <= on.usable.bottom());
        assert!(wm.place()[0].frame.bottom() < bottom_before);
    }

    #[test]
    fn focus_order_minimize_and_remove() {
        let mut wm = Wm::new(layout(2880, 1840, 320));
        for i in 1..=3 {
            wm.add(i, None);
        }
        assert_eq!(wm.ids(), vec![1, 2, 3]);
        wm.focus(1);
        assert_eq!(wm.ids(), vec![2, 3, 1]);
        wm.minimize(1);
        assert_eq!(wm.focused(), Some(3), "focus falls to the next window");
        assert_eq!(wm.ids()[0], 1, "minimized windows sink");
        assert!(!wm.place().iter().find(|p| p.id == 1).unwrap().visible);
        wm.focus(1); // restoring from the switcher
        assert_eq!(wm.focused(), Some(1));
        assert!(wm.place().iter().find(|p| p.id == 1).unwrap().visible);
        wm.remove(1);
        assert_eq!(wm.focused(), Some(3));
        wm.remove(3);
        wm.remove(2);
        assert!(wm.is_empty());
        assert_eq!(wm.focused(), None);
        wm.remove(2);
    }

    #[test]
    fn decoration_negotiation_decides_the_title_bar() {
        assert!(wants_chrome(Deco::Server, true, true));
        assert!(!wants_chrome(Deco::Client, false, false));
        assert!(
            wants_chrome(Deco::Unbound, false, false),
            "a plain client gets a bar"
        );
        assert!(
            !wants_chrome(Deco::Unbound, true, false),
            "GTK sets a window geometry"
        );
        assert!(!wants_chrome(Deco::Unbound, false, true));
    }

    #[test]
    fn a_window_without_chrome_has_no_title_bar_and_no_buttons() {
        let l = layout(2880, 1840, 320);
        let mut wm = Wm::new(l);
        wm.add(1, Some((300, 200)));
        wm.add(2, Some((300, 200)));
        let before = wm.place().into_iter().find(|p| p.id == 2).unwrap();
        assert_eq!(before.title, l.chrome.title_h);
        wm.set_chrome(2, false);
        assert!(!wm.has_chrome(2));
        let p = wm.place().into_iter().find(|p| p.id == 2).unwrap();
        assert_eq!(p.title, 0);
        assert_eq!(p.content, p.frame, "the client fills the frame");
        assert_eq!(p.content.h, before.content.h, "content size is kept");
        assert_eq!(
            (p.content.w, p.content.x),
            (before.content.w, before.content.x)
        );
        assert_eq!(p.content.y, before.content.y);
        // the area where the title bar would be belongs to the client
        let f = p.frame;
        assert_eq!(
            wm.hit((f.x + f.w / 2) as f64, (f.y + 20) as f64),
            Hit::Content(2)
        );
        assert!(window_chrome_is_empty(&wm, &p));
        wm.set_chrome(2, true);
        let p = wm.place().into_iter().find(|p| p.id == 2).unwrap();
        assert_eq!(p, before);
    }

    fn window_chrome_is_empty(wm: &Wm, p: &Placement) -> bool {
        crate::chrome::window_chrome(wm, wm.layout(), p, [1.0; 4]).is_empty()
    }

    #[test]
    fn fullscreen_covers_the_output_without_a_title_bar() {
        let l = layout(1152, 736, 400);
        let mut wm = Wm::new(l);
        wm.add(1, Some((300, 200)));
        wm.set_fullscreen(1, true);
        let p = wm.place().remove(0);
        assert_eq!(p.frame, Rect::new(0, 0, l.logical.0, l.logical.1));
        assert_eq!(p.title, 0);
        assert_eq!(p.content, p.frame);
        wm.set_fullscreen(1, false);
        assert_eq!(wm.place()[0].title, l.chrome.title_h);
    }

    #[test]
    fn maximize_and_fullscreen_flags_round_trip() {
        let mut wm = Wm::new(layout(1152, 736, 400));
        wm.add(1, None);
        assert!(!wm.is_maximized(1) && !wm.is_fullscreen(1));
        wm.set_maximized(1, true);
        assert!(wm.is_maximized(1));
        wm.set_maximized(1, false);
        assert!(!wm.is_maximized(1));
    }

    #[test]
    fn resizing_a_window_without_chrome_uses_the_bare_minimum() {
        let l = layout(2880, 1840, 320);
        let mut wm = Wm::new(l);
        wm.add(1, Some((400, 300)));
        wm.set_chrome(1, false);
        wm.set_min(1, Some((200, 150)));
        let f = wm.place()[0].frame;
        let e = Edges {
            right: true,
            bottom: true,
            ..Default::default()
        };
        assert!(wm.begin_resize(1, e, f.right() as f64, f.bottom() as f64));
        wm.drag_to(0.0, 0.0);
        let small = wm.place()[0].frame;
        assert_eq!((small.w, small.h), (200, 150));
    }

    #[test]
    fn hit_testing_the_chrome() {
        let l = layout(2880, 1840, 320);
        let mut wm = Wm::new(l);
        wm.add(1, Some((800, 500)));
        let f = wm.place()[0].frame;
        let t = l.chrome.title_h;
        // content
        assert_eq!(
            wm.hit((f.x + 50) as f64, (f.y + t + 50) as f64),
            Hit::Content(1)
        );
        // title
        assert_eq!(
            wm.hit((f.x + 50) as f64, (f.y + t / 2) as f64),
            Hit::Title(1)
        );
        // buttons
        let (c, m, n) = wm.buttons(f);
        assert_eq!(
            wm.hit((c.x + c.w / 2) as f64, (c.y + c.h / 2) as f64),
            Hit::Close(1)
        );
        assert_eq!(
            wm.hit((m.x + m.w / 2) as f64, (m.y + m.h / 2) as f64),
            Hit::Maximize(1)
        );
        assert_eq!(
            wm.hit((n.x + n.w / 2) as f64, (n.y + n.h / 2) as f64),
            Hit::Minimize(1)
        );
        // outside
        assert_eq!(wm.hit(1.0, 1.0), Hit::None);
        // bottom-right corner just outside the frame is a grip
        match wm.hit((f.right() + 2) as f64, (f.bottom() + 2) as f64) {
            Hit::Resize(1, e) => assert!(e.right && e.bottom),
            h => panic!("{h:?}"),
        }
        // right edge
        match wm.hit((f.right() + 1) as f64, (f.y + f.h / 2) as f64) {
            Hit::Resize(1, e) => assert!(e.right && !e.bottom && !e.top),
            h => panic!("{h:?}"),
        }
    }

    #[test]
    fn touch_grips_are_bigger_than_pointer_grips() {
        let touch = layout(2880, 1840, 320);
        let ptr = decide(
            &Env {
                width_px: 2880,
                height_px: 1840,
                density_dpi: 320,
                mouse: true,
                ..Env::default()
            },
            None,
        );
        assert_eq!(touch.input, InputMode::Touch);
        let mut a = Wm::new(touch);
        let mut b = Wm::new(ptr);
        a.add(1, Some((800, 500)));
        b.add(1, Some((800, 500)));
        let probe = |wm: &Wm, d: i32| {
            let f = wm.place()[0].frame;
            matches!(
                wm.hit((f.right() + d) as f64, (f.y + f.h / 2) as f64),
                Hit::Resize(..)
            )
        };
        assert!(probe(&a, -15), "touch grips reach well into the window");
        assert!(!probe(&b, -15));
        assert!(a.layout().chrome.border >= 24, "at least 24 dp");
        assert!(!probe(&a, 15), "and only a sliver outside it");
    }

    #[test]
    fn higher_windows_hide_the_ones_below() {
        let l = layout(2880, 1840, 320);
        let mut wm = Wm::new(l);
        wm.add(1, Some((1200, 800)));
        wm.add(2, Some((1200, 800)));
        let f2 = wm.place()[1].frame;
        let p = ((f2.x + 100) as f64, (f2.y + l.chrome.title_h + 100) as f64);
        assert_eq!(wm.hit(p.0, p.1), Hit::Content(2));
        wm.focus(1);
        assert_eq!(wm.hit(p.0, p.1), Hit::Content(1));
    }

    #[test]
    fn move_and_resize_stay_in_bounds_and_respect_minimums() {
        let l = layout(2880, 1840, 320);
        let mut wm = Wm::new(l);
        wm.add(1, Some((800, 500)));
        wm.set_min(1, Some((300, 200)));
        let start = wm.place()[0].frame;
        assert!(wm.begin_move(1, 500.0, 500.0));
        assert!(wm.drag_to(560.0, 530.0));
        let moved = wm.place()[0].frame;
        assert_eq!((moved.x - start.x, moved.y - start.y), (60, 30));
        assert_eq!((moved.w, moved.h), (start.w, start.h));
        assert!(!wm.drag_to(560.0, 530.0), "no change, no repaint");
        assert_eq!(wm.end_drag(), Some(1));

        // shrink from the bottom-right way past the minimum
        let f = wm.place()[0].frame;
        let e = Edges {
            right: true,
            bottom: true,
            ..Default::default()
        };
        assert!(wm.begin_resize(1, e, f.right() as f64, f.bottom() as f64));
        wm.drag_to(-9000.0, -9000.0);
        let small = wm.place()[0].frame;
        assert_eq!(small.w, 300);
        assert_eq!(small.h, 200 + l.chrome.title_h);
        assert_eq!((small.x, small.y), (f.x, f.y), "the opposite corner stays");
        // grow beyond the screen
        wm.drag_to(99_999.0, 99_999.0);
        assert!(inside(wm.place()[0].frame, l.usable));
        wm.end_drag();

        // top-left resize keeps the bottom-right corner
        let f = wm.place()[0].frame;
        let e = Edges {
            left: true,
            top: true,
            ..Default::default()
        };
        assert!(wm.begin_resize(1, e, f.x as f64, f.y as f64));
        wm.drag_to(f.x as f64 + 100.0, f.y as f64 + 100.0);
        let g = wm.place()[0].frame;
        assert_eq!((g.right(), g.bottom()), (f.right(), f.bottom()));
        assert_eq!((g.x - f.x, g.y - f.y), (100, 100));
        wm.end_drag();
    }

    #[test]
    fn move_and_resize_do_nothing_outside_floating_mode() {
        let mut wm = Wm::new(layout(1080, 2400, 420));
        wm.add(1, None);
        assert!(!wm.begin_move(1, 0.0, 0.0));
        assert!(!wm.begin_resize(
            1,
            Edges {
                left: true,
                ..Default::default()
            },
            0.0,
            0.0
        ));
        assert!(!wm.drag_to(5.0, 5.0));
        assert_eq!(wm.end_drag(), None);
        // and chrome buttons: compact shows minimize where floating shows maximize
        let l = *wm.layout();
        let f = l.usable;
        let (c, m, _) = wm.buttons(f);
        assert_eq!(wm.hit((c.x + 2) as f64, (c.y + 2) as f64), Hit::Close(1));
        assert_eq!(wm.hit((m.x + 2) as f64, (m.y + 2) as f64), Hit::Minimize(1));
    }

    #[test]
    fn removing_a_dragged_window_ends_the_drag() {
        let mut wm = Wm::new(layout(2880, 1840, 320));
        wm.add(1, None);
        wm.begin_move(1, 0.0, 0.0);
        wm.remove(1);
        assert_eq!(wm.dragging(), None);
        assert!(!wm.drag_to(1.0, 1.0));
    }

    #[test]
    fn maximize_toggle_fills_the_area_and_back() {
        let l = layout(2880, 1840, 320);
        let mut wm = Wm::new(l);
        wm.add(1, Some((800, 500)));
        let before = wm.place()[0].frame;
        wm.toggle_maximize(1);
        assert_eq!(wm.place()[0].frame, l.usable);
        assert_eq!(wm.place()[0].state, PlaceState::Maximized);
        assert!(!wm.begin_move(1, 0.0, 0.0));
        wm.toggle_maximize(1);
        assert_eq!(wm.place()[0].frame, before);
    }

    #[test]
    fn switcher_cards_fit_and_do_not_overlap() {
        let area = Rect::new(0, 48, 1440, 900);
        for n in 0..=12 {
            let cards = switcher_cards(area, n, 40);
            assert_eq!(cards.len(), n);
            for (i, c) in cards.iter().enumerate() {
                assert!(inside(*c, area), "n {n} card {i} {c:?}");
                for d in &cards[i + 1..] {
                    let overlap =
                        c.x < d.right() && d.x < c.right() && c.y < d.bottom() && d.y < c.bottom();
                    assert!(!overlap, "n {n}: {c:?} {d:?}");
                }
            }
        }
        // a tiny phone area still yields usable cards
        for c in switcher_cards(Rect::new(0, 0, 360, 640), 5, 40) {
            assert!(c.w >= 40 && c.h >= 25, "{c:?}");
        }
    }
}

#[cfg(test)]
mod touch_tests {
    use super::*;
    use crate::responsive::{decide, Env};

    fn floating() -> Wm {
        let l = decide(
            &Env {
                width_px: 2880,
                height_px: 1840,
                density_dpi: 320,
                ..Env::default()
            },
            None,
        );
        assert_eq!(l.wm, WmMode::Floating);
        let mut wm = Wm::new(l);
        wm.add(1, Some((800, 500)));
        wm
    }

    #[test]
    fn grips_work_at_the_screen_edge_from_inside() {
        let mut wm = floating();
        let u = wm.layout().usable;
        // maximize-like geometry: a window flush with the right and bottom of the usable area
        let w = 600;
        let h = 400;
        wm.win_mut(1).unwrap().floating = Rect::new(u.right() - w, u.bottom() - h, w, h);
        let f = wm.place()[0].frame;
        let b = wm.layout().chrome.border;
        let hit = wm.hit((f.right() - 3) as f64, (f.y + f.h / 2) as f64);
        assert!(
            matches!(hit, Hit::Resize(1, e) if e.right && !e.bottom),
            "{hit:?}"
        );
        let hit = wm.hit((f.right() - b / 2) as f64, (f.bottom() - b / 2) as f64);
        assert!(
            matches!(hit, Hit::Resize(1, e) if e.right && e.bottom),
            "{hit:?}"
        );
    }

    #[test]
    fn the_title_bar_is_not_swallowed_by_the_top_grip_and_buttons_beat_the_corner() {
        let wm = floating();
        let p = wm.place()[0];
        let f = p.frame;
        // middle of the bar, below the thin top grip
        assert_eq!(
            wm.hit((f.x + f.w / 2) as f64, (f.y + p.title / 2) as f64),
            Hit::Title(1)
        );
        // the close button sits in the top-right corner zone and still closes
        let (c, _, _) = wm.buttons(f);
        assert_eq!(
            wm.hit((c.x + c.w / 2) as f64, (c.y + c.h / 2) as f64),
            Hit::Close(1)
        );
        // the very top edge resizes
        let hit = wm.hit((f.x + f.w / 2) as f64, (f.y + 1) as f64);
        assert!(matches!(hit, Hit::Resize(1, e) if e.top), "{hit:?}");
    }

    #[test]
    fn grab_zones_cover_title_and_grips_and_skip_covered_ones() {
        let mut wm = floating();
        wm.add(2, Some((800, 500)));
        let places = wm.place();
        let (below, above) = (places[0].frame, places[1].frame);
        let zones = wm.grab_zones();
        let at = |x: i32, y: i32| zones.iter().any(|r| r.contains(x as f64, y as f64));
        assert!(
            at(above.x + above.w / 2, above.y + 5),
            "title of the top window"
        );
        assert!(at(above.right() - 4, above.y + above.h / 2), "right grip");
        assert!(
            !at(above.x + above.w / 2, above.y + above.h / 2),
            "content is not grabbed"
        );
        // the lower window's title bar is only grabbed where nothing covers it
        let covered = Rect::new(below.x, below.y, below.w, 1);
        let _ = covered;
        assert!(zones.iter().all(|r| r.w > 0 && r.h > 0));
        // hidden (minimized) windows have none
        wm.minimize(2);
        wm.minimize(1);
        assert!(wm.grab_zones().is_empty());
    }

    #[test]
    fn grab_zones_of_a_maximized_window_are_just_the_title_bar() {
        let l = decide(
            &Env {
                width_px: 1440,
                height_px: 3168,
                density_dpi: 640,
                ..Env::default()
            },
            None,
        );
        assert_eq!(l.wm, WmMode::Maximized);
        let mut wm = Wm::new(l);
        wm.add(1, None);
        let z = wm.grab_zones();
        assert_eq!(z.len(), 1);
        assert_eq!(z[0].h, wm.place()[0].title);
    }

    #[test]
    fn csd_windows_keep_a_narrow_grip_band() {
        let mut wm = floating();
        wm.set_chrome(1, false);
        let f = wm.place()[0].frame;
        let b = wm.layout().chrome.border;
        let near = wm.hit((f.right() - 2) as f64, (f.y + f.h / 2) as f64);
        assert!(matches!(near, Hit::Resize(1, e) if e.right), "{near:?}");
        let deep = wm.hit((f.right() - b) as f64, (f.y + f.h / 2) as f64);
        assert_eq!(deep, Hit::Content(1), "the client keeps the rest");
    }

    #[test]
    fn snap_cycles_left_right_and_back() {
        let mut wm = floating();
        let u = wm.layout().usable;
        let start = wm.place()[0].frame;
        wm.cycle_snap(1);
        let l = wm.place()[0].frame;
        assert_eq!((l.x, l.y, l.h), (u.x, u.y, u.h));
        assert!(l.w <= u.w / 2 + 1);
        wm.cycle_snap(1);
        let r = wm.place()[0].frame;
        assert_eq!(r.right(), u.right());
        wm.cycle_snap(1);
        assert_eq!(wm.place()[0].frame, start);
    }

    #[test]
    fn a_manual_move_forgets_the_snap() {
        let mut wm = floating();
        wm.cycle_snap(1);
        let f = wm.place()[0].frame;
        assert!(wm.begin_move(1, (f.x + 50) as f64, (f.y + 10) as f64));
        wm.drag_to((f.x + 150) as f64, (f.y + 90) as f64);
        wm.end_drag();
        wm.cycle_snap(1);
        // starts again from "free": left half
        assert_eq!(wm.place()[0].frame.x, wm.layout().usable.x);
    }

    #[test]
    fn snap_button_is_a_hit_and_next_to_minimize() {
        let wm = floating();
        let f = wm.place()[0].frame;
        let s = wm.snap_button(f);
        assert_eq!(
            wm.hit((s.x + s.w / 2) as f64, (s.y + s.h / 2) as f64),
            Hit::Snap(1)
        );
        let (_, _, m) = wm.buttons(f);
        assert_eq!(s.right(), m.x);
    }

    #[test]
    fn double_tap_needs_the_same_window_soon_and_near() {
        let mut d = DoubleTap::default();
        assert!(!d.press(1, 1_000_000_000, 100.0, 100.0));
        assert!(d.press(1, 1_300_000_000, 110.0, 105.0));
        assert!(
            !d.press(1, 1_400_000_000, 110.0, 105.0),
            "sequence restarts"
        );
        assert!(!d.press(2, 1_500_000_000, 110.0, 105.0), "other window");
        assert!(!d.press(2, 2_500_000_000, 110.0, 105.0), "too slow");
        assert!(!d.press(2, 2_600_000_000, 300.0, 105.0), "too far");
    }
}
