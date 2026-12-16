// SPDX-License-Identifier: GPL-3.0-or-later
//! Input routing from the Android side into the Wayland seat. Real gesture handling is Phase 4; this is the
//! plumbing: raw touch points become `wl_touch` (optionally also a single emulated pointer) and evdev key codes
//! become `wl_keyboard` events.

use smithay::backend::input::{Axis, AxisSource, ButtonState, KeyState};
use smithay::desktop::utils::under_from_surface_tree;
use smithay::desktop::WindowSurfaceType;
use smithay::input::keyboard::FilterResult;
use smithay::input::pointer::{AxisFrame, ButtonEvent, MotionEvent};
use smithay::input::touch::{DownEvent, MotionEvent as TouchMotion, UpEvent};
use smithay::reexports::wayland_server::protocol::wl_surface::WlSurface;
use smithay::utils::{Logical, Point, SERIAL_COUNTER};

use crate::state::State;

/// Action codes of `nativeTouch` (Kotlin passes these as plain ints).
pub const TOUCH_DOWN: i32 = 0;
pub const TOUCH_UP: i32 = 1;
pub const TOUCH_MOVE: i32 = 2;
pub const TOUCH_CANCEL: i32 = 3;

/// Continuous scroll distance (logical pixels) of one wheel notch, the value GTK and others expect.
const PX_PER_NOTCH: f64 = 15.0;

/// True when the scroll is whole wheel notches (every non-zero axis a multiple of 120) and not a gesture end: a mouse
/// wheel, as opposed to a finger pan whose steps are arbitrary fractions of a notch.
pub fn is_wheel_scroll(v120x: i32, v120y: i32, stop: bool) -> bool {
    !stop && (v120x != 0 || v120y != 0) && v120x % 120 == 0 && v120y % 120 == 0
}

/// The `wl_pointer` axis frame for a scroll.
///
/// * Wheel notches: source `wheel` with the pixel `value` and the `v120` step (clients that take discrete steps use it).
/// * Finger pans and trackpad-like scrolling: source `finger` with the pixel `value` only, never `v120`/`axis_discrete`.
///   The protocol reserves discrete steps for wheels, and GTK3 (Firefox ESR) turns every `axis_discrete` into an extra
///   full wheel notch on top of the smooth delta, so a pan used to jump by a notch each time the accumulated v120 crossed
///   120. `stop` sends `axis_stop` for the axes without movement, which ends the gesture (kinetic scrolling).
pub fn axis_frame(v120x: i32, v120y: i32, stop: bool, time_ms: u32) -> AxisFrame {
    let wheel = is_wheel_scroll(v120x, v120y, stop);
    let mut frame = AxisFrame::new(time_ms).source(if wheel {
        AxisSource::Wheel
    } else {
        AxisSource::Finger
    });
    for (axis, v) in [(Axis::Horizontal, v120x), (Axis::Vertical, v120y)] {
        if v != 0 {
            frame = frame.value(axis, v as f64 * PX_PER_NOTCH / 120.0);
            if wheel {
                frame = frame.v120(axis, v);
            }
        } else if stop {
            frame = frame.stop(axis);
        }
    }
    frame
}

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
            }
            TOUCH_CANCEL => {
                touch.cancel(self);
            }
            _ => {}
        }
        self.dirty = true;
    }

    /// Moves the pointer to `x`, `y` (physical pixels) and gives pointer focus to the surface under it.
    pub fn pointer_motion(&mut self, x: f32, y: f32, time_ms: u32) {
        if self.inner.active {
            self.inner_pointer_motion(x, y, time_ms);
            return;
        }
        let Some(ptr) = self.seat.get_pointer() else {
            return;
        };
        let p: Point<f64, Logical> = (x as f64 / self.scale, y as f64 / self.scale).into();
        let focus = self.surface_under(p).map(|(s, o, _)| (s, o));
        ptr.motion(
            self,
            focus,
            &MotionEvent {
                location: p,
                serial: SERIAL_COUNTER.next_serial(),
                time: time_ms,
            },
        );
        ptr.frame(self);
        self.dirty = true;
    }

    /// `button` is a Linux evdev button code (BTN_LEFT = 0x110). A press raises and focuses the window under the
    /// pointer, like a touch down does.
    pub fn pointer_button(&mut self, button: u32, down: bool, time_ms: u32) {
        if self.inner.active {
            self.inner_pointer_button(button, down, time_ms);
            return;
        }
        let Some(ptr) = self.seat.get_pointer() else {
            return;
        };
        if down {
            let hit = ptr.current_location();
            if let Some((s, _, _)) = self.surface_under(hit) {
                self.raise(&s);
            }
        }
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
        self.dirty = true;
    }

    /// Scroll by `v120x`, `v120y` high-resolution steps (120 = one wheel notch, positive = down/right). `stop` ends a
    /// touch/trackpad gesture (clients start kinetic scrolling on it). See [`axis_frame`] for the source choice.
    pub fn pointer_scroll(&mut self, v120x: i32, v120y: i32, stop: bool, time_ms: u32) {
        let Some(ptr) = self.seat.get_pointer() else {
            return;
        };
        ptr.axis(self, axis_frame(v120x, v120y, stop, time_ms));
        ptr.frame(self);
        self.dirty = true;
    }

    /// `keycode` is a Linux evdev code (KEY_A = 30). xkb keycodes are evdev + 8. Modifier state comes from the keys
    /// themselves (xkb tracks it), so Android's meta state is not needed. Without xkb data there is no keyboard.
    pub fn key_event(&mut self, keycode: i32, down: bool, time_ms: u32) {
        // Inner window manager: the Super key (KEY_LEFTMETA) opens and closes the task switcher and is not forwarded.
        if self.inner.active && (keycode == 125 || keycode == 126) {
            if down {
                self.wm_action(crate::inner::ACTION_SWITCHER);
            }
            return;
        }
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

#[cfg(test)]
mod scroll_tests {
    use super::*;

    #[test]
    fn a_finger_pan_has_pixel_values_and_no_discrete_steps() {
        let f = axis_frame(0, 45, false, 7);
        assert_eq!(f.source, Some(AxisSource::Finger));
        assert_eq!(f.v120, None, "axis_discrete would add a full notch in GTK3");
        assert_eq!(f.axis, (0.0, 45.0 * PX_PER_NOTCH / 120.0));
        assert_eq!(f.stop, (false, false));
    }

    #[test]
    fn whole_notches_are_a_wheel_with_v120() {
        let f = axis_frame(0, 120, false, 1);
        assert_eq!(f.source, Some(AxisSource::Wheel));
        assert_eq!(f.v120, Some((0, 120)));
        assert_eq!(f.axis.1, PX_PER_NOTCH);
        let f = axis_frame(-240, 120, false, 1);
        assert_eq!(f.v120, Some((-240, 120)));
        assert!(
            !is_wheel_scroll(120, 60, false),
            "a partial notch on one axis is a pan"
        );
    }

    #[test]
    fn the_end_of_a_gesture_stops_the_idle_axes() {
        let f = axis_frame(0, 0, true, 3);
        assert_eq!(f.source, Some(AxisSource::Finger));
        assert_eq!(f.stop, (true, true));
        assert_eq!(f.axis, (0.0, 0.0));
        assert!(!is_wheel_scroll(0, 0, false));
    }
}
