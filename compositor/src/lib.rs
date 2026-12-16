// SPDX-License-Identifier: GPL-3.0-or-later
//! AndroKern compositor: a Smithay 0.7 Wayland compositor that runs inside the Android app, renders with
//! GLES on the app's `Surface` and serves clients running in the proot guest over a Unix socket.
//!
//! The pure logic (layout, pacing, statistics, handle table) and the protocol state compile and are tested on the
//! host; everything that touches Android (EGL on an `ANativeWindow`, Choreographer, the compositor thread) is in
//! the `android` module.

pub mod chrome;
pub mod chrome_theme;
pub mod clipboard;
pub mod cursor;
pub mod handles;
pub mod host;
pub mod ime;
pub mod inner;
pub mod input;
pub mod layout;
pub mod pacing;
pub mod popup;
pub mod render;
pub mod resize;
pub mod responsive;
pub mod state;
pub mod stats;
pub mod textinput;
pub mod winsurface;
pub mod wm;
#[cfg(feature = "xwayland")]
pub mod xwayland;
pub mod xwm;

#[cfg(target_os = "android")]
pub mod android;
pub mod jni_api;

/// Crate version, reported to the app so `doctor` can show which compositor build is installed.
pub fn version() -> &'static str {
    env!("CARGO_PKG_VERSION")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn version_is_semver_like() {
        let v = version();
        assert_eq!(v.split('.').count(), 3, "version {v}");
        assert!(v.split('.').all(|p| p.parse::<u32>().is_ok()));
    }
}
