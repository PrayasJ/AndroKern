// SPDX-License-Identifier: GPL-3.0-or-later
//! What a managed window is on the Wayland side: an xdg toplevel, or (feature `xwayland`) an X11 window whose
//! `wl_surface` Xwayland has associated. One type so the window manager, renderer and input code treat both alike.

use smithay::reexports::wayland_server::protocol::wl_surface::WlSurface;
use smithay::wayland::shell::xdg::ToplevelSurface;

#[derive(Clone)]
pub enum WinSurface {
    Xdg(ToplevelSurface),
    #[cfg(feature = "xwayland")]
    X11 {
        window: smithay::xwayland::X11Surface,
        wl: WlSurface,
    },
}

impl From<ToplevelSurface> for WinSurface {
    fn from(t: ToplevelSurface) -> Self {
        WinSurface::Xdg(t)
    }
}

impl WinSurface {
    pub fn wl_surface(&self) -> &WlSurface {
        match self {
            WinSurface::Xdg(t) => t.wl_surface(),
            #[cfg(feature = "xwayland")]
            WinSurface::X11 { wl, .. } => wl,
        }
    }

    /// The xdg toplevel, if this is one.
    pub fn xdg(&self) -> Option<&ToplevelSurface> {
        match self {
            WinSurface::Xdg(t) => Some(t),
            #[cfg(feature = "xwayland")]
            _ => None,
        }
    }

    pub fn is_xdg(&self, t: &ToplevelSurface) -> bool {
        self.xdg() == Some(t)
    }

    pub fn is_x11(&self) -> bool {
        !matches!(self, WinSurface::Xdg(_))
    }

    /// X11 windows need no initial configure handshake.
    pub fn is_initial_configure_sent(&self) -> bool {
        match self {
            WinSurface::Xdg(t) => t.is_initial_configure_sent(),
            #[cfg(feature = "xwayland")]
            _ => true,
        }
    }

    pub fn send_close(&self) {
        match self {
            WinSurface::Xdg(t) => t.send_close(),
            #[cfg(feature = "xwayland")]
            WinSurface::X11 { window, .. } => {
                let _ = window.close();
            }
        }
    }

    #[cfg(feature = "xwayland")]
    pub fn x11(&self) -> Option<&smithay::xwayland::X11Surface> {
        match self {
            WinSurface::X11 { window, .. } => Some(window),
            _ => None,
        }
    }
}
