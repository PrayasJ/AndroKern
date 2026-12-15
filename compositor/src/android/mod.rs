// SPDX-License-Identifier: GPL-3.0-or-later
//! Everything that needs Android: EGL on an `ANativeWindow`, the Choreographer vsync thread and the compositor loop.

pub mod egl;
pub mod run;
pub mod vsync;
