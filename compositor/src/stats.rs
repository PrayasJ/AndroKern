// SPDX-License-Identifier: GPL-3.0-or-later
//! Frame statistics for `nativeStats`: render cadence and frame times over a short sliding window.

use std::collections::VecDeque;

const WINDOW_NS: u64 = 2_000_000_000;
const MAX_SAMPLES: usize = 480;
/// Gaps longer than this are idle time, not frame times.
const IDLE_GAP_NS: u64 = 250_000_000;

#[derive(Default)]
pub struct FrameStats {
    /// Timestamps (ns) of recent renders.
    renders: VecDeque<u64>,
    pub frames: u64,
    pub commits: u64,
    /// (timestamp, ms) of recent commit-to-render latencies and of the time spent drawing a frame.
    latency: VecDeque<(u64, f64)>,
    draw: VecDeque<(u64, f64)>,
}

fn push_sample(q: &mut VecDeque<(u64, f64)>, now_ns: u64, ms: f64) {
    q.push_back((now_ns, ms));
    while q.len() > MAX_SAMPLES {
        q.pop_front();
    }
}

/// Mean of the samples no older than the window, 0 when there are none.
fn recent_mean(q: &VecDeque<(u64, f64)>, now_ns: u64) -> f64 {
    let v: Vec<f64> = q
        .iter()
        .filter(|(t, _)| now_ns.saturating_sub(*t) <= WINDOW_NS)
        .map(|(_, ms)| *ms)
        .collect();
    if v.is_empty() {
        0.0
    } else {
        v.iter().sum::<f64>() / v.len() as f64
    }
}

/// Nearest-rank percentile of an ascending slice; 0 when empty.
pub fn percentile(sorted: &[f64], p: f64) -> f64 {
    if sorted.is_empty() {
        return 0.0;
    }
    sorted[(((sorted.len() - 1) as f64) * p).round() as usize]
}

impl FrameStats {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn record_render(&mut self, now_ns: u64) {
        self.frames += 1;
        self.renders.push_back(now_ns);
        while self.renders.len() > MAX_SAMPLES {
            self.renders.pop_front();
        }
    }

    /// Time from the first unrendered client change to the frame that showed it.
    pub fn record_latency(&mut self, now_ns: u64, ms: f64) {
        push_sample(&mut self.latency, now_ns, ms);
    }

    /// Time spent inside `render_frame` (elements, upload, draw, swap).
    pub fn record_draw(&mut self, now_ns: u64, ms: f64) {
        push_sample(&mut self.draw, now_ns, ms);
    }

    fn recent(&self, now_ns: u64) -> Vec<u64> {
        self.renders
            .iter()
            .copied()
            .filter(|t| now_ns.saturating_sub(*t) <= WINDOW_NS)
            .collect()
    }

    /// Renders per second over the last two seconds; 0 when nothing was drawn recently (idle).
    pub fn fps(&self, now_ns: u64) -> f64 {
        let r = self.recent(now_ns);
        if r.len() < 2 {
            return 0.0;
        }
        let span = (r[r.len() - 1] - r[0]) as f64 / 1e9;
        if span <= 0.0 {
            0.0
        } else {
            (r.len() - 1) as f64 / span
        }
    }

    /// (p50, p95) of the time between consecutive renders in the window, in ms; idle gaps are ignored.
    pub fn frame_ms(&self, now_ns: u64) -> (f64, f64) {
        let r = self.recent(now_ns);
        let mut d: Vec<f64> = r
            .windows(2)
            .map(|w| w[1] - w[0])
            .filter(|g| *g <= IDLE_GAP_NS)
            .map(|g| g as f64 / 1e6)
            .collect();
        d.sort_by(|a, b| a.partial_cmp(b).unwrap_or(std::cmp::Ordering::Equal));
        (percentile(&d, 0.50), percentile(&d, 0.95))
    }

    /// One-line JSON for the app. No external serializer: the fields are all numbers.
    pub fn json(&self, now_ns: u64, clients: usize, windows: usize) -> String {
        let (p50, p95) = self.frame_ms(now_ns);
        format!(
            "{{\"fps\":{:.1},\"p50_ms\":{:.2},\"p95_ms\":{:.2},\"clients\":{},\"windows\":{},\"frames\":{},\"commits\":{},\"lat_ms\":{:.2},\"draw_ms\":{:.2}}}",
            self.fps(now_ns),
            p50,
            p95,
            clients,
            windows,
            self.frames,
            self.commits,
            recent_mean(&self.latency, now_ns),
            recent_mean(&self.draw, now_ns)
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const MS: u64 = 1_000_000;

    #[test]
    fn latency_and_draw_means_use_the_recent_window_only() {
        let mut s = FrameStats::new();
        s.record_latency(0, 100.0); // too old
        s.record_latency(3_000 * MS, 4.0);
        s.record_latency(3_010 * MS, 6.0);
        s.record_draw(3_010 * MS, 2.0);
        let j = s.json(3_020 * MS, 1, 1);
        assert!(j.contains("\"lat_ms\":5.00"), "{j}");
        assert!(j.contains("\"draw_ms\":2.00"), "{j}");
        assert!(!j.contains('\n'));
        assert!(j.contains("\"fps\"") && j.contains("\"p95_ms\"") && j.contains("\"commits\""));
    }

    #[test]
    fn percentile_basics() {
        assert_eq!(percentile(&[], 0.5), 0.0);
        let v: Vec<f64> = (1..=100).map(|x| x as f64).collect();
        assert_eq!(percentile(&v, 0.0), 1.0);
        assert_eq!(percentile(&v, 1.0), 100.0);
        assert!((percentile(&v, 0.5) - 50.0).abs() <= 1.0);
    }

    #[test]
    fn steady_60_fps() {
        let mut s = FrameStats::new();
        for i in 0..90u64 {
            s.record_render(i * 16_666_667);
        }
        let now = 89 * 16_666_667;
        assert!((s.fps(now) - 60.0).abs() < 1.0, "{}", s.fps(now));
        let (p50, p95) = s.frame_ms(now);
        assert!((p50 - 16.667).abs() < 0.1 && (p95 - 16.667).abs() < 0.1);
    }

    #[test]
    fn idle_reads_zero_and_gaps_are_not_frame_times() {
        let mut s = FrameStats::new();
        s.record_render(0);
        s.record_render(16 * MS);
        s.record_render(5_000 * MS); // came back after 5 s idle
        s.record_render(5_016 * MS);
        let now = 5_016 * MS;
        let (p50, p95) = s.frame_ms(now);
        assert!(p50 <= 16.5 && p95 <= 16.5, "{p50} {p95}");
        assert_eq!(s.fps(now + 10_000 * MS), 0.0);
    }

    #[test]
    fn ring_is_bounded() {
        let mut s = FrameStats::new();
        for i in 0..10_000u64 {
            s.record_render(i * MS);
        }
        assert!(s.renders.len() <= MAX_SAMPLES);
        assert_eq!(s.frames, 10_000);
    }

    #[test]
    fn json_shape() {
        let mut s = FrameStats::new();
        s.commits = 7;
        let j = s.json(0, 2, 3);
        assert!(j.starts_with('{') && j.ends_with('}') && !j.contains('\n'));
        assert!(
            j.contains("\"clients\":2")
                && j.contains("\"windows\":3")
                && j.contains("\"commits\":7")
        );
    }
}
