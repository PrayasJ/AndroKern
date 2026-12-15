// SPDX-License-Identifier: GPL-3.0-or-later
//! Vsync pacing as a pure state machine. Time is passed in (monotonic nanoseconds), so tests use a fake clock.
//!
//! Rules (PLAN.md Phase 3): render only on a vsync, only when something changed; when nothing changed there is
//! no pending vsync request, so the process has no timers and no wakeups (idle). A lost Choreographer callback
//! is recovered by a timeout that behaves like a late vsync.

pub trait Clock {
    fn now_ns(&self) -> u64;
}

/// CLOCK_MONOTONIC, the clock Choreographer timestamps and `wp_presentation` use on Android.
pub struct MonotonicClock;

impl Clock for MonotonicClock {
    fn now_ns(&self) -> u64 {
        let mut ts = libc::timespec {
            tv_sec: 0,
            tv_nsec: 0,
        };
        // SAFETY: clock_gettime writes into the struct we own.
        unsafe { libc::clock_gettime(libc::CLOCK_MONOTONIC, &mut ts) };
        ts.tv_sec as u64 * 1_000_000_000 + ts.tv_nsec as u64
    }
}

/// How frames are started.
///
/// `OnCommit`: render as soon as a client change has been dispatched; `eglSwapBuffers` blocks until the display can take
/// the frame, so the rate is still capped at the refresh rate, but a change never waits for a vsync callback first.
/// (Measured on the Brave Ark: with `Vsync`, a commit waited 11 to 14 ms on average at 120 Hz, which capped a
/// nested client at 60 FPS and below.) `Vsync`: wait for a Choreographer callback after each change (kept for
/// devices where blocking in the swap is a problem).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Mode {
    OnCommit,
    Vsync,
}

/// Immediate-mode decision: draw now when there is a surface to draw on and something changed. Idle (nothing changed)
/// never draws, so there are still no frames and no wakeups when nothing moves.
pub fn render_now(mode: Mode, has_surface: bool, changed: bool) -> bool {
    mode == Mode::OnCommit && has_surface && changed
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum State {
    /// Nothing to draw, nothing requested.
    Idle,
    /// A vsync callback has been requested at this time and has not arrived.
    Waiting { since: u64 },
}

#[derive(Debug)]
pub struct Pacer {
    state: State,
    dirty: bool,
    lost_after_ns: u64,
}

impl Pacer {
    pub fn new(lost_after_ns: u64) -> Self {
        Self {
            state: State::Idle,
            dirty: false,
            lost_after_ns,
        }
    }

    pub fn state(&self) -> State {
        self.state
    }

    pub fn is_dirty(&self) -> bool {
        self.dirty
    }

    /// Something changed. Returns true when the caller must now request a vsync callback.
    pub fn mark_dirty(&mut self, now: u64) -> bool {
        self.dirty = true;
        match self.state {
            State::Idle => {
                self.state = State::Waiting { since: now };
                true
            }
            State::Waiting { .. } => false,
        }
    }

    /// A vsync arrived. Returns true when the caller should render a frame now.
    pub fn on_vsync(&mut self) -> bool {
        self.state = State::Idle;
        self.dirty
    }

    /// Call after rendering. Clears the dirty flag; anything that changed during the render stays dirty via
    /// `mark_dirty` calls that follow.
    pub fn rendered(&mut self) {
        self.dirty = false;
    }

    /// How long the caller may sleep: None while idle (sleep until a file descriptor wakes us), otherwise the time
    /// left before a requested callback is considered lost.
    pub fn timeout_ns(&self, now: u64) -> Option<u64> {
        match self.state {
            State::Idle => None,
            State::Waiting { since } => Some((since + self.lost_after_ns).saturating_sub(now)),
        }
    }

    /// The loss timeout fired: behave like a late vsync. Returns true when the caller should render now. A further
    /// vsync is requested afterwards only if something is still pending (the caller calls `mark_dirty` for that).
    pub fn on_timeout(&mut self, now: u64) -> bool {
        match self.state {
            State::Waiting { since } if now >= since + self.lost_after_ns => {
                self.state = State::Idle;
                self.dirty
            }
            _ => false,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::cell::Cell;

    struct FakeClock(Cell<u64>);
    impl Clock for FakeClock {
        fn now_ns(&self) -> u64 {
            self.0.get()
        }
    }
    const MS: u64 = 1_000_000;

    #[test]
    fn on_commit_mode_draws_only_for_changes_with_a_surface() {
        assert!(render_now(Mode::OnCommit, true, true));
        assert!(
            !render_now(Mode::OnCommit, true, false),
            "idle: nothing drawn"
        );
        assert!(!render_now(Mode::OnCommit, false, true), "no surface yet");
        assert!(
            !render_now(Mode::Vsync, true, true),
            "vsync mode waits for the callback"
        );
    }

    #[test]
    fn idle_has_no_pending_work_and_no_timeout() {
        let p = Pacer::new(100 * MS);
        assert_eq!(p.state(), State::Idle);
        assert_eq!(p.timeout_ns(0), None);
        assert!(!p.is_dirty());
    }

    #[test]
    fn dirty_requests_exactly_one_vsync_until_it_arrives() {
        let c = FakeClock(Cell::new(0));
        let mut p = Pacer::new(100 * MS);
        assert!(p.mark_dirty(c.now_ns()), "first change requests a vsync");
        assert!(
            !p.mark_dirty(c.now_ns()),
            "second change reuses the pending request"
        );
        assert!(matches!(p.state(), State::Waiting { .. }));
        assert!(p.on_vsync(), "renders because dirty");
        p.rendered();
        assert_eq!(p.state(), State::Idle);
        assert_eq!(p.timeout_ns(c.now_ns()), None, "idle again: no wakeups");
    }

    #[test]
    fn vsync_without_changes_does_not_render() {
        let mut p = Pacer::new(100 * MS);
        p.mark_dirty(0);
        p.rendered(); // e.g. surface detached, nothing to draw
        assert!(!p.on_vsync());
    }

    #[test]
    fn change_during_render_asks_for_the_next_frame() {
        let mut p = Pacer::new(100 * MS);
        p.mark_dirty(0);
        assert!(p.on_vsync());
        // a client committed while we were drawing
        p.rendered();
        assert!(p.mark_dirty(16 * MS), "next vsync requested");
    }

    #[test]
    fn lost_callback_is_recovered_by_timeout() {
        let c = FakeClock(Cell::new(0));
        let mut p = Pacer::new(100 * MS);
        p.mark_dirty(c.now_ns());
        assert_eq!(p.timeout_ns(c.now_ns()), Some(100 * MS));
        c.0.set(60 * MS);
        assert_eq!(p.timeout_ns(c.now_ns()), Some(40 * MS));
        assert!(!p.on_timeout(c.now_ns()), "too early: nothing happens");
        c.0.set(101 * MS);
        assert_eq!(p.timeout_ns(c.now_ns()), Some(0));
        assert!(p.on_timeout(c.now_ns()), "fires and renders");
        assert_eq!(p.state(), State::Idle);
        p.rendered();
        assert!(p.mark_dirty(c.now_ns()), "pacing works again afterwards");
    }

    #[test]
    fn timeout_while_idle_is_a_no_op() {
        let mut p = Pacer::new(100 * MS);
        assert!(!p.on_timeout(10_000 * MS));
    }
}
