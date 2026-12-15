// SPDX-License-Identifier: GPL-3.0-or-later
//! Input routing from the Android side into the Wayland seat. Real gesture handling is Phase 4; this is the
//! plumbing: raw touch points become `wl_touch` (optionally also a single emulated pointer) and evdev key codes
//! become `wl_keyboard` events.

use smithay::backend::input::KeyState;
use smithay::desktop::utils::under_from_surface_tree;
use smithay::desktop::WindowSurfaceType;
use smithay::input::keyboard::FilterResult;
use smithay::input::pointer::{ButtonEvent, MotionEvent};
use smithay::input::touch::{DownEvent, MotionEvent as TouchMotion, UpEvent};
use smithay::reexports::wayland_server::protocol::wl_surface::WlSurface;
use smithay::utils::{Logical, Point, SERIAL_COUNTER};

use crate::state::State;

/// Action codes of `nativeTouch` (Kotlin passes these as plain ints).
pub const TOUCH_DOWN: i32 = 0;
pub const TOUCH_UP: i32 = 1;
pub const TOUCH_MOVE: i32 = 2;
pub const TOUCH_CANCEL: i32 = 3;

const BTN_LEFT: u32 = 0x110;

impl State {
    /// The surface under a logical point, with the surface origin in compositor coordinates.
    fn surface_under(
        &self,
        p: Point<f64, Logical>,
    ) -> Option<(WlSurface, Point<f64, Logical>, usize)> {
        for (i, w) in self.windows.iter().enumerate().rev() {
            let origin: Point<f64, Logical> = (w.rect.x as f64, w.rect.y as f64).into();
            if let Some((s, off)) = under_from_surface_tree(
                w.toplevel.wl_surface(),
                p - origin,
                (0, 0),
                WindowSurfaceType::ALL,
            ) {
                return Some((s, origin + off.to_f64(), i));
            }
        }
        None
    }

    /// `x`, `y` are physical pixels as Android reports them.
    pub fn touch_event(&mut self, action: i32, id: i32, x: f32, y: f32, time_ms: u32) {
        if self.inner.active {
            self.inner_touch(action, id, x, y, time_ms);
            return;
        }
        let Some(touch) = self.seat.get_touch() else {
            return;
        };
        let p: Point<f64, Logical> = (x as f64 / self.scale, y as f64 / self.scale).into();
        let slot = Some(id.max(0) as u32).into();
        let serial = SERIAL_COUNTER.next_serial();
        match action {
            TOUCH_DOWN => {
                let hit = self.surface_under(p);
                if let Some((s, _, _)) = &hit {
                    self.raise(s);
                }
                let focus = hit.map(|(s, o, _)| (s, o));
                touch.down(
                    self,
                    focus.clone(),
                    &DownEvent {
                        slot,
                        location: p,
                        serial,
                        time: time_ms,
                    },
                );
                touch.frame(self);
                if self.pointer_emulation && id == 0 {
                    self.pointer_button(focus, p, true, time_ms);
                }
            }
            TOUCH_MOVE => {
                let focus = self.surface_under(p).map(|(s, o, _)| (s, o));
                touch.motion(
                    self,
                    focus.clone(),
                    &TouchMotion {
                        slot,
                        location: p,
                        time: time_ms,
                    },
                );
                touch.frame(self);
                if self.pointer_emulation && id == 0 {
                    if let Some(ptr) = self.seat.get_pointer() {
                        ptr.motion(
                            self,
                            focus,
                            &MotionEvent {
                                location: p,
                                serial,
                                time: time_ms,
                            },
                        );
                        ptr.frame(self);
                    }
                }
            }
            TOUCH_UP => {
                touch.up(
                    self,
                    &UpEvent {
                        slot,
                        serial,
                        time: time_ms,
                    },
                );
                touch.frame(self);
                if self.pointer_emulation && id == 0 {
                    self.pointer_button(None, p, false, time_ms);
                }
            }
            TOUCH_CANCEL => {
                touch.cancel(self);
            }
            _ => {}
        }
        self.dirty = true;
    }

    fn pointer_button(
        &mut self,
        focus: Option<(WlSurface, Point<f64, Logical>)>,
        p: Point<f64, Logical>,
        down: bool,
        time_ms: u32,
    ) {
        let Some(ptr) = self.seat.get_pointer() else {
            return;
        };
        let serial = SERIAL_COUNTER.next_serial();
        if down {
            ptr.motion(
                self,
                focus,
                &MotionEvent {
                    location: p,
                    serial,
                    time: time_ms,
                },
            );
        }
        let state = if down {
            smithay::backend::input::ButtonState::Pressed
        } else {
            smithay::backend::input::ButtonState::Released
        };
        ptr.button(
            self,
            &ButtonEvent {
                button: BTN_LEFT,
                state,
                serial: SERIAL_COUNTER.next_serial(),
                time: time_ms,
            },
        );
        ptr.frame(self);
    }

    /// `keycode` is a Linux evdev code (KEY_A = 30). xkb keycodes are evdev + 8. Modifier state comes from the keys
    /// themselves (xkb tracks it), so Android's meta state is not needed. Without xkb data there is no keyboard.
    pub fn key_event(&mut self, keycode: i32, down: bool, time_ms: u32) {
        let Some(kb) = self.seat.get_keyboard() else {
            return;
        };
        if keycode <= 0 {
            return;
        }
        let st = if down {
            KeyState::Pressed
        } else {
            KeyState::Released
        };
        kb.input::<(), _>(
            self,
            ((keycode + 8) as u32).into(),
            st,
            SERIAL_COUNTER.next_serial(),
            time_ms,
            |_, _, _| FilterResult::Forward,
        );
        self.dirty = true;
    }
}
