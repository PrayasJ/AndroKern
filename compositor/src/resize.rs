// SPDX-License-Identifier: GPL-3.0-or-later
//! The resize pipeline, as pure state machines driven by an explicit clock (nanoseconds), so the timing rules are
//! tested on the host:
//!
//! * [`WinSync`]: one coalesced configure per frame per window, synced resize (the window keeps showing its previous
//!   geometry until the client commits a buffer for the new configure, or [`SYNC_TIMEOUT_NS`] passes).
//! * [`OutputSync`]: scale and size never change in the same frame (the scale is announced first, the size follows
//!   on a later frame), so a client never has to guess which of the two a configure belongs to.
//! * [`Debounce`]: settles bursts of values (keyboard animation insets) before they are applied.
//! * [`fit`]: scale-to-fit or letterbox for clients whose buffer does not match the content rectangle.

use crate::responsive::Rect;

/// How long the old frame is kept while waiting for the client to answer a configure.
pub const SYNC_TIMEOUT_NS: u64 = 100_000_000;

pub type Size = (i32, i32);

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Inflight {
    size: Size,
    serial: u32,
    at: u64,
}

/// Per-window configure and synced-resize state.
#[derive(Debug, Default)]
pub struct WinSync {
    desired: Option<Size>,
    inflight: Option<Inflight>,
    /// The size the client last confirmed (or the size it was first given).
    settled: Option<Size>,
    /// The frame rectangle currently shown (the old one while a resize is pending).
    shown: Option<Rect>,
}

impl WinSync {
    /// Records the size the window should have. Later calls before the next frame replace earlier ones (coalescing).
    pub fn want(&mut self, size: Size) {
        self.desired = Some(size);
    }

    pub fn desired(&self) -> Option<Size> {
        self.desired
    }

    /// Called at most once per frame. Returns the size to send in a configure, if one is due now. While an earlier
    /// configure is unanswered, nothing is sent until it is answered or has timed out (this is what prevents a
    /// configure storm while a window is dragged or the keyboard animates).
    pub fn next_configure(&mut self, now: u64) -> Option<Size> {
        let want = self.desired?;
        if let Some(f) = self.inflight {
            if want == f.size {
                return None; // already asked for exactly this
            }
            if now.saturating_sub(f.at) < SYNC_TIMEOUT_NS {
                return None; // wait for the answer, then send the latest value once
            }
        } else if self.settled == Some(want) {
            return None;
        }
        Some(want)
    }

    /// The configure with `serial` and `size` was sent at `now`.
    pub fn sent(&mut self, serial: u32, size: Size, now: u64) {
        self.inflight = Some(Inflight {
            size,
            serial,
            at: now,
        });
    }

    /// The client committed a buffer after acking `acked_serial` (the last configure serial it acknowledged).
    /// Returns true when this answers the pending configure.
    pub fn on_commit(&mut self, acked_serial: Option<u32>) -> bool {
        match (self.inflight, acked_serial) {
            (Some(f), Some(a)) if serial_ge(a, f.serial) => {
                self.settled = Some(f.size);
                self.inflight = None;
                true
            }
            _ => false,
        }
    }

    /// True while the old geometry must still be shown.
    pub fn holding(&self, now: u64) -> bool {
        matches!(self.inflight, Some(f) if now.saturating_sub(f.at) < SYNC_TIMEOUT_NS)
    }

    /// Deadline (monotonic ns) at which a hold ends by timeout, if any, so the event loop can wake up.
    pub fn deadline(&self) -> Option<u64> {
        self.inflight.map(|f| f.at + SYNC_TIMEOUT_NS)
    }

    /// The frame to draw: the previous one while holding, otherwise `target` (which then becomes the previous one).
    pub fn resolve(&mut self, now: u64, target: Rect) -> Rect {
        match (self.holding(now), self.shown) {
            (true, Some(prev)) => prev,
            _ => {
                self.shown = Some(target);
                target
            }
        }
    }

    /// Forget a pending configure (the window was unmapped or re-sent from scratch).
    pub fn reset(&mut self) {
        *self = WinSync::default();
    }

    /// The frame rectangle drawn last (what a hit test must use while holding).
    pub fn shown(&self) -> Option<Rect> {
        self.shown
    }

    /// A configure was due but nothing changed on the wire (the client already has that size): count it as answered.
    pub fn assume_settled(&mut self, size: Size) {
        self.settled = Some(size);
    }

    pub fn settled(&self) -> Option<Size> {
        self.settled
    }
}

/// Wrapping comparison of Wayland serials.
fn serial_ge(a: u32, b: u32) -> bool {
    a.wrapping_sub(b) < u32::MAX / 2
}

/// What to do on this frame for the output (scale and size).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct OutputPlan {
    /// Announce this preferred scale now.
    pub announce_scale: Option<f64>,
    /// Apply (configure windows to) this logical output size now.
    pub apply_size: Option<Size>,
}

/// Enforces "scale and size never change in the same frame".
#[derive(Debug)]
pub struct OutputSync {
    scale: f64,
    size: Size,
}

impl OutputSync {
    pub fn new(scale: f64, size: Size) -> Self {
        OutputSync { scale, size }
    }

    pub fn scale(&self) -> f64 {
        self.scale
    }

    pub fn size(&self) -> Size {
        self.size
    }

    /// Called once per frame with the wanted scale and logical size. When the scale changes it is announced and the
    /// size change (if any) waits for the next call; a size change on its own is applied at once. Returns the plan
    /// plus whether another frame is needed to finish the job.
    pub fn plan(&mut self, want_scale: f64, want_size: Size) -> (OutputPlan, bool) {
        if (want_scale - self.scale).abs() > 1e-9 {
            self.scale = want_scale;
            let more = want_size != self.size;
            return (
                OutputPlan {
                    announce_scale: Some(want_scale),
                    apply_size: None,
                },
                more,
            );
        }
        if want_size != self.size {
            self.size = want_size;
            return (
                OutputPlan {
                    announce_scale: None,
                    apply_size: Some(want_size),
                },
                false,
            );
        }
        (
            OutputPlan {
                announce_scale: None,
                apply_size: None,
            },
            false,
        )
    }
}

/// Emits a value once it has stopped changing for `quiet_ns`. The first value is emitted immediately.
#[derive(Debug)]
pub struct Debounce<T: PartialEq + Copy> {
    quiet_ns: u64,
    emitted: Option<T>,
    pending: Option<(T, u64)>,
    /// The next value is applied without waiting (nothing has been applied yet).
    immediate: bool,
}

impl<T: PartialEq + Copy> Debounce<T> {
    pub fn new(quiet_ns: u64) -> Self {
        Debounce {
            quiet_ns,
            emitted: None,
            pending: None,
            immediate: true,
        }
    }

    pub fn set(&mut self, v: T, now: u64) {
        match self.pending {
            Some((p, _)) if p == v => {}
            _ => self.pending = Some((v, now)),
        }
    }

    /// The value to apply now, if it settled and differs from the last applied one.
    pub fn poll(&mut self, now: u64) -> Option<T> {
        let (v, since) = self.pending?;
        if self.immediate || now.saturating_sub(since) >= self.quiet_ns {
            self.immediate = false;
            self.pending = None;
            if self.emitted != Some(v) {
                self.emitted = Some(v);
                return Some(v);
            }
        }
        None
    }

    /// When `poll` will next have something, for the event loop's timeout.
    pub fn deadline(&self) -> Option<u64> {
        self.pending.map(|(_, since)| {
            if self.immediate {
                0
            } else {
                since + self.quiet_ns
            }
        })
    }

    pub fn last(&self) -> Option<T> {
        self.emitted
    }
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Fit {
    /// Where the buffer's top-left goes relative to the content rectangle's top-left (logical px).
    pub offset: (i32, i32),
    /// Extra scale applied to the buffer (1.0 = unscaled).
    pub scale: f64,
}

/// Placement of a client buffer of logical size `buf` inside `content`:
/// * exact fit: unscaled;
/// * buffer larger than the content (an app that will not shrink): scale down uniformly to fit, centred (letterbox);
/// * buffer smaller (the client has not grown yet): unscaled at the top-left, the rest stays background.
pub fn fit(content: Size, buf: Size) -> Fit {
    let (cw, ch) = (content.0.max(1), content.1.max(1));
    let (bw, bh) = (buf.0.max(1), buf.1.max(1));
    if bw <= cw && bh <= ch {
        return Fit {
            offset: (0, 0),
            scale: 1.0,
        };
    }
    let s = (cw as f64 / bw as f64).min(ch as f64 / bh as f64);
    let (w, h) = (
        (bw as f64 * s).round() as i32,
        (bh as f64 * s).round() as i32,
    );
    Fit {
        offset: ((cw - w) / 2, (ch - h) / 2),
        scale: s,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const MS: u64 = 1_000_000;

    #[test]
    fn coalesces_to_one_configure_per_answer() {
        let mut w = WinSync::default();
        w.want((100, 100));
        assert_eq!(w.next_configure(0), Some((100, 100)));
        w.sent(1, (100, 100), 0);
        // many wants while the first is unanswered: nothing is sent
        for (i, s) in [(110, 100), (120, 100), (130, 100)].into_iter().enumerate() {
            w.want(s);
            assert_eq!(w.next_configure((i as u64 + 1) * 16 * MS), None);
        }
        // the answer arrives: only the latest value goes out, once
        assert!(w.on_commit(Some(1)));
        assert_eq!(w.next_configure(60 * MS), Some((130, 100)));
        w.sent(2, (130, 100), 60 * MS);
        assert_eq!(w.next_configure(61 * MS), None);
    }

    #[test]
    fn same_size_is_never_resent() {
        let mut w = WinSync::default();
        w.want((50, 50));
        assert_eq!(w.next_configure(0), Some((50, 50)));
        w.sent(7, (50, 50), 0);
        w.want((50, 50));
        assert_eq!(w.next_configure(10 * MS), None);
        w.on_commit(Some(7));
        w.want((50, 50));
        assert_eq!(w.next_configure(20 * MS), None);
        assert_eq!(w.settled(), Some((50, 50)));
        w.want((60, 50));
        assert_eq!(w.next_configure(30 * MS), Some((60, 50)));
    }

    #[test]
    fn stale_acks_do_not_settle() {
        let mut w = WinSync::default();
        w.want((10, 10));
        w.sent(5, (10, 10), 0);
        assert!(!w.on_commit(Some(4)));
        assert!(!w.on_commit(None));
        assert!(w.holding(1));
        assert!(
            w.on_commit(Some(6)),
            "a later ack covers the earlier configure"
        );
        assert!(!w.holding(1));
    }

    #[test]
    fn hold_shows_the_old_frame_until_ack_or_timeout() {
        let mut w = WinSync::default();
        let old = Rect::new(0, 0, 100, 100);
        let new = Rect::new(0, 0, 200, 200);
        assert_eq!(w.resolve(0, old), old);
        w.want((200, 200));
        w.next_configure(0);
        w.sent(1, (200, 200), 0);
        assert_eq!(w.resolve(10 * MS, new), old, "old frame while waiting");
        assert_eq!(w.resolve(99 * MS, new), old);
        assert_eq!(w.deadline(), Some(100 * MS));
        // timeout: show the new geometry even though the client has not answered
        assert_eq!(w.resolve(100 * MS, new), new);
        assert!(!w.holding(100 * MS));
        // acked before the timeout
        let mut w = WinSync::default();
        w.resolve(0, old);
        w.sent(1, (200, 200), 0);
        w.on_commit(Some(1));
        assert_eq!(w.resolve(5 * MS, new), new);
        assert_eq!(w.deadline(), None);
    }

    #[test]
    fn a_timed_out_configure_allows_the_next_one() {
        let mut w = WinSync::default();
        w.want((10, 10));
        w.sent(1, (10, 10), 0);
        w.want((20, 20));
        assert_eq!(w.next_configure(99 * MS), None);
        assert_eq!(
            w.next_configure(100 * MS),
            Some((20, 20)),
            "an unresponsive client does not block resizing"
        );
    }

    #[test]
    fn serial_wraparound() {
        assert!(serial_ge(5, 5));
        assert!(serial_ge(6, 5));
        assert!(!serial_ge(5, 6));
        assert!(serial_ge(1, u32::MAX - 1));
        assert!(!serial_ge(u32::MAX - 1, 1));
    }

    #[test]
    fn scale_and_size_never_change_in_the_same_frame() {
        let mut o = OutputSync::new(2.0, (1000, 600));
        // nothing to do
        assert_eq!(
            o.plan(2.0, (1000, 600)).0,
            OutputPlan {
                announce_scale: None,
                apply_size: None
            }
        );
        // size only: applied at once
        let (p, more) = o.plan(2.0, (900, 600));
        assert_eq!(
            (p.announce_scale, p.apply_size, more),
            (None, Some((900, 600)), false)
        );
        // scale and size together: scale first, size on the next frame
        let (p, more) = o.plan(3.0, (600, 400));
        assert_eq!(
            (p.announce_scale, p.apply_size, more),
            (Some(3.0), None, true)
        );
        let (p, more) = o.plan(3.0, (600, 400));
        assert_eq!(
            (p.announce_scale, p.apply_size, more),
            (None, Some((600, 400)), false)
        );
        // scale only
        let (p, more) = o.plan(2.5, (600, 400));
        assert_eq!(
            (p.announce_scale, p.apply_size, more),
            (Some(2.5), None, false)
        );
        // a plan never has both
        for (s, z) in [
            (1.0, (10, 10)),
            (2.0, (20, 20)),
            (2.0, (30, 30)),
            (4.0, (30, 30)),
        ] {
            let (p, _) = o.plan(s, z);
            assert!(p.announce_scale.is_none() || p.apply_size.is_none());
        }
    }

    #[test]
    fn rotation_is_a_size_change_with_the_same_scale() {
        let mut o = OutputSync::new(2.0, (1440, 920));
        let (p, _) = o.plan(2.0, (920, 1440));
        assert_eq!(p.apply_size, Some((920, 1440)));
        assert_eq!(p.announce_scale, None);
    }

    #[test]
    fn debounce_settles_a_burst() {
        let mut d = Debounce::new(50 * MS);
        d.set(0, 0);
        assert_eq!(d.poll(0), Some(0), "the first value is immediate");
        // keyboard animation: values every 16 ms
        for (i, v) in [100, 300, 500, 700, 900].into_iter().enumerate() {
            let t = (i as u64 + 1) * 16 * MS;
            d.set(v, t);
            assert_eq!(d.poll(t), None, "still changing at {v}");
        }
        assert_eq!(d.poll(100 * MS), None);
        let settle = 5 * 16 * MS + 50 * MS;
        assert_eq!(d.deadline(), Some(settle));
        assert_eq!(d.poll(settle), Some(900));
        assert_eq!(d.poll(settle + 1), None);
        assert_eq!(d.deadline(), None);
        // back to the same value as already emitted: nothing to apply
        d.set(900, 300 * MS);
        assert_eq!(d.poll(400 * MS), None);
        assert_eq!(d.last(), Some(900));
    }

    #[test]
    fn debounce_ignores_a_revert_inside_the_window() {
        let mut d = Debounce::new(50 * MS);
        d.set(1, 0);
        d.poll(0);
        d.set(2, 10 * MS);
        d.set(1, 20 * MS);
        assert_eq!(d.poll(70 * MS), None, "settled back on the emitted value");
    }

    #[test]
    fn fit_cases() {
        // exact
        assert_eq!(
            fit((800, 600), (800, 600)),
            Fit {
                offset: (0, 0),
                scale: 1.0
            }
        );
        // smaller buffer: unscaled at the top-left
        assert_eq!(
            fit((800, 600), (400, 300)),
            Fit {
                offset: (0, 0),
                scale: 1.0
            }
        );
        // too wide: scaled to the width, centred vertically
        let f = fit((400, 600), (800, 600));
        assert_eq!(f.scale, 0.5);
        assert_eq!(f.offset, (0, 150));
        // too big both ways: the tighter one decides
        let f = fit((500, 500), (1000, 800));
        assert_eq!(f.scale, 0.5);
        assert_eq!(f.offset, (0, 50));
        // degenerate
        let f = fit((0, 0), (0, 0));
        assert_eq!(f.scale, 1.0);
        // the scaled buffer always fits inside the content
        for (c, b) in [
            ((300, 200), (1280, 720)),
            ((1000, 100), (50, 500)),
            ((7, 9), (999, 3)),
        ] {
            let f = fit(c, b);
            assert!(
                (b.0 as f64 * f.scale).round() as i32 <= c.0
                    && (b.1 as f64 * f.scale).round() as i32 <= c.1
            );
            assert!(f.offset.0 >= 0 && f.offset.1 >= 0);
        }
    }
}
