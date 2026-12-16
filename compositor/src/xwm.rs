// SPDX-License-Identifier: GPL-3.0-or-later
//! The pure half of the X11 window manager role (no Smithay, no sockets): what kind of window an X11 window is,
//! when it becomes a managed window, how its geometry is answered, and the Xwayland link state machine. The glue to
//! Smithay's `X11Wm` is in `xwayland.rs` (cargo feature `xwayland`). Design and device checks: docs/PHASE6-XWAYLAND.md.

use crate::responsive::Rect;
use std::collections::HashMap;

/// `_NET_WM_WINDOW_TYPE` as far as the window manager cares.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind {
    Normal,
    Dialog,
    Utility,
    Splash,
    Toolbar,
    /// Dropdown, popup and plain menus.
    Menu,
    Tooltip,
    Notification,
}

/// What the window manager does with an X11 window.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Role {
    /// A window with our frame (title bar, grips), laid out by `wm.rs`.
    Managed,
    /// Drawn at the position the client asked for, above every window and layer, never framed or focused by us.
    Popup,
}

/// Override-redirect windows (menus, tooltips, drag icons) and menu-like types are popups; everything else is managed.
/// A splash screen is managed too (it is a real window users look at), but never gets a title bar (see [`wants_chrome`]).
pub fn role_of(override_redirect: bool, kind: Option<Kind>) -> Role {
    match (override_redirect, kind) {
        (true, _) => Role::Popup,
        (false, Some(Kind::Menu | Kind::Tooltip | Kind::Notification)) => Role::Popup,
        _ => Role::Managed,
    }
}

/// Our title bar: only for managed windows whose client does not draw its own decorations (`client_decorated` is
/// Smithay's `X11Surface::is_decorated`: `_MOTIF_WM_HINTS` asked for none), and never for a splash screen or a
/// fullscreen window.
pub fn wants_chrome(client_decorated: bool, kind: Option<Kind>, fullscreen: bool) -> bool {
    !client_decorated && !fullscreen && kind != Some(Kind::Splash)
}

/// Content size for a window's first placement: what the client asked for, at least its minimum, at most the usable
/// content area. `None` lets the window manager choose its default size.
pub fn initial_content(
    requested: (i32, i32),
    min: Option<(i32, i32)>,
    usable: (i32, i32),
) -> Option<(i32, i32)> {
    let (mut w, mut h) = requested;
    if w < 8 || h < 8 {
        return None;
    }
    if let Some((mw, mh)) = min {
        w = w.max(mw);
        h = h.max(mh);
    }
    Some((w.min(usable.0.max(1)), h.min(usable.1.max(1))))
}

/// A `ConfigureRequest` for an override-redirect window or an unmapped window: the fields it set replace the current ones.
pub fn merge_request(
    cur: Rect,
    x: Option<i32>,
    y: Option<i32>,
    w: Option<u32>,
    h: Option<u32>,
) -> Rect {
    Rect::new(
        x.unwrap_or(cur.x),
        y.unwrap_or(cur.y),
        w.map_or(cur.w, |v| v.min(i32::MAX as u32) as i32).max(1),
        h.map_or(cur.h, |v| v.min(i32::MAX as u32) as i32).max(1),
    )
}

/// Where the X server must think a managed window is: its content origin on the desktop, so a client that opens a
/// menu or dialog from its own position lands next to it. Size is the content size (at least 1x1).
pub fn x_geometry(content: Rect) -> Rect {
    Rect::new(content.x, content.y, content.w.max(1), content.h.max(1))
}

/// Which of the two events that make an X11 window visible have arrived: the X server says it is mapped, and Xwayland has
/// associated its `wl_surface` (`xwayland_surface_v1.set_serial`). The two come in either order.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
struct Flags {
    mapped: bool,
    associated: bool,
    shown: bool,
}

/// What the glue must do after an event.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Action {
    None,
    /// Both halves are there: add the window to the window manager.
    Show,
    /// Was shown, now unmapped or destroyed: remove it.
    Hide,
}

/// The mapping model: X11 window id to its two flags. Pure, tested on the host.
#[derive(Default, Debug)]
pub struct Pairing {
    w: HashMap<u32, Flags>,
}

impl Pairing {
    fn step(&mut self, id: u32, f: impl FnOnce(&mut Flags)) -> Action {
        let e = self.w.entry(id).or_default();
        f(e);
        if e.mapped && e.associated && !e.shown {
            e.shown = true;
            Action::Show
        } else if (!e.mapped || !e.associated) && e.shown {
            e.shown = false;
            Action::Hide
        } else {
            Action::None
        }
    }
    pub fn mapped(&mut self, id: u32) -> Action {
        self.step(id, |f| f.mapped = true)
    }
    pub fn associated(&mut self, id: u32) -> Action {
        self.step(id, |f| f.associated = true)
    }
    /// An unmapped window may be mapped again (same wl_surface), so only `mapped` is cleared.
    pub fn unmapped(&mut self, id: u32) -> Action {
        self.step(id, |f| f.mapped = false)
    }
    pub fn destroyed(&mut self, id: u32) -> Action {
        let a = self.step(id, |f| f.mapped = false);
        self.w.remove(&id);
        a
    }
    pub fn is_shown(&self, id: u32) -> bool {
        self.w.get(&id).is_some_and(|f| f.shown)
    }
    pub fn len(&self) -> usize {
        self.w.len()
    }
    pub fn is_empty(&self) -> bool {
        self.w.is_empty()
    }
}

/// The compositor's side of the link to a guest Xwayland (see the design in docs/PHASE6-XWAYLAND.md): Xwayland connects
/// to our second Wayland socket, then we connect to its X11 socket as the window manager. The guest session script waits
/// for the ready marker before it exports `DISPLAY`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Link {
    /// No Xwayland client yet.
    Idle,
    /// Xwayland connected to Wayland; trying to connect to its X11 socket (`tries` so far, next at `next_ns`).
    Connecting { tries: u32, next_ns: u64 },
    /// Window manager running; the ready marker is written.
    Running,
    /// Gave up (X socket never appeared, or X handshake failed repeatedly).
    Failed,
}

pub const CONNECT_RETRY_NS: u64 = 100_000_000;
pub const CONNECT_MAX_TRIES: u32 = 100;

impl Link {
    /// The Xwayland client appeared on the second socket.
    pub fn client_connected(self, now_ns: u64) -> Link {
        match self {
            Link::Idle | Link::Failed => Link::Connecting {
                tries: 0,
                next_ns: now_ns,
            },
            other => other,
        }
    }
    /// The Xwayland client went away (it exited or crashed): the window manager is gone with it.
    pub fn client_gone(self) -> Link {
        Link::Idle
    }
    /// True when the glue should try the X11 handshake now.
    pub fn should_try(self, now_ns: u64) -> bool {
        matches!(self, Link::Connecting { next_ns, .. } if next_ns <= now_ns)
    }
    /// The handshake failed: retry later, or give up.
    pub fn attempt_failed(self, now_ns: u64) -> Link {
        match self {
            Link::Connecting { tries, .. } if tries + 1 >= CONNECT_MAX_TRIES => Link::Failed,
            Link::Connecting { tries, .. } => Link::Connecting {
                tries: tries + 1,
                next_ns: now_ns + CONNECT_RETRY_NS,
            },
            other => other,
        }
    }
    /// Still waiting for the X server to answer (not a failure): check again at `now_ns + CONNECT_RETRY_NS`.
    pub fn wait_more(self, now_ns: u64) -> Link {
        match self {
            Link::Connecting { tries, .. } => Link::Connecting {
                tries,
                next_ns: now_ns + CONNECT_RETRY_NS,
            },
            other => other,
        }
    }
    pub fn started(self) -> Link {
        Link::Running
    }
    /// When the compositor loop must wake up to retry.
    pub fn deadline(self) -> Option<u64> {
        match self {
            Link::Connecting { next_ns, .. } => Some(next_ns),
            _ => None,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roles() {
        assert_eq!(role_of(false, None), Role::Managed);
        assert_eq!(role_of(false, Some(Kind::Dialog)), Role::Managed);
        assert_eq!(role_of(false, Some(Kind::Splash)), Role::Managed);
        assert_eq!(role_of(true, None), Role::Popup);
        assert_eq!(role_of(true, Some(Kind::Normal)), Role::Popup);
        assert_eq!(role_of(false, Some(Kind::Menu)), Role::Popup);
        assert_eq!(role_of(false, Some(Kind::Tooltip)), Role::Popup);
    }

    #[test]
    fn chrome_rules() {
        assert!(wants_chrome(false, None, false));
        assert!(
            !wants_chrome(true, None, false),
            "motif: the client draws its own"
        );
        assert!(!wants_chrome(false, None, true), "fullscreen");
        assert!(!wants_chrome(false, Some(Kind::Splash), false));
        assert!(wants_chrome(false, Some(Kind::Dialog), false));
    }

    #[test]
    fn initial_size() {
        assert_eq!(
            initial_content((640, 480), None, (1000, 700)),
            Some((640, 480))
        );
        assert_eq!(
            initial_content((640, 480), Some((700, 500)), (1000, 700)),
            Some((700, 500))
        );
        assert_eq!(
            initial_content((2000, 480), None, (1000, 700)),
            Some((1000, 480))
        );
        assert_eq!(
            initial_content((1, 1), None, (1000, 700)),
            None,
            "unmapped placeholder size"
        );
        assert_eq!(initial_content((0, 0), Some((100, 100)), (1000, 700)), None);
    }

    #[test]
    fn configure_requests_merge() {
        let cur = Rect::new(10, 20, 300, 200);
        assert_eq!(
            merge_request(cur, None, None, Some(400), None),
            Rect::new(10, 20, 400, 200)
        );
        assert_eq!(
            merge_request(cur, Some(-5), Some(7), None, None),
            Rect::new(-5, 7, 300, 200)
        );
        assert_eq!(
            merge_request(cur, None, None, Some(0), Some(0)),
            Rect::new(10, 20, 1, 1)
        );
        assert_eq!(x_geometry(Rect::new(3, 4, 0, -1)), Rect::new(3, 4, 1, 1));
    }

    #[test]
    fn pairing_in_either_order() {
        let mut p = Pairing::default();
        assert_eq!(p.mapped(1), Action::None);
        assert_eq!(p.associated(1), Action::Show);
        assert!(p.is_shown(1));
        assert_eq!(p.associated(1), Action::None, "no second show");
        assert_eq!(p.unmapped(1), Action::Hide);
        assert_eq!(
            p.mapped(1),
            Action::Show,
            "mapped again with the same surface"
        );
        assert_eq!(p.destroyed(1), Action::Hide);
        assert!(p.is_empty());

        assert_eq!(p.associated(2), Action::None);
        assert_eq!(p.mapped(2), Action::Show);
        assert_eq!(p.destroyed(2), Action::Hide);
        // destroyed without ever being shown
        assert_eq!(p.associated(3), Action::None);
        assert_eq!(p.destroyed(3), Action::None);
        assert_eq!(p.len(), 0);
    }

    #[test]
    fn link_retries_then_gives_up() {
        let mut l = Link::Idle;
        assert!(!l.should_try(0));
        l = l.client_connected(1000);
        assert!(l.should_try(1000));
        assert_eq!(l.deadline(), Some(1000));
        l = l.attempt_failed(1000);
        assert!(!l.should_try(1000 + CONNECT_RETRY_NS - 1));
        assert!(l.should_try(1000 + CONNECT_RETRY_NS));
        for _ in 0..CONNECT_MAX_TRIES {
            l = l.attempt_failed(5);
        }
        assert_eq!(l, Link::Failed);
        assert_eq!(l.deadline(), None);
        // a new Xwayland client starts over
        assert!(matches!(
            l.client_connected(9),
            Link::Connecting { tries: 0, .. }
        ));
        assert_eq!(Link::Running.client_connected(9), Link::Running);
        assert_eq!(Link::Running.client_gone(), Link::Idle);
    }

    #[test]
    fn waiting_for_the_server_does_not_use_up_tries() {
        let mut l = Link::Idle.client_connected(0);
        for i in 0..(CONNECT_MAX_TRIES * 3) {
            l = l.wait_more(i as u64);
        }
        assert!(matches!(l, Link::Connecting { tries: 0, .. }));
        assert!(!l.should_try(CONNECT_MAX_TRIES as u64 * 3 - 1));
        assert_eq!(Link::Running.wait_more(5), Link::Running);
    }
}
