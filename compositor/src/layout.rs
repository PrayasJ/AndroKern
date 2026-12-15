// SPDX-License-Identifier: GPL-3.0-or-later
//! Window placement policy. A pure function of the output size and the number of toplevels, so Phase 5's
//! responsive engine can replace it without touching the Wayland code. Coordinates are logical pixels.

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Rect {
    pub x: i32,
    pub y: i32,
    pub w: i32,
    pub h: i32,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Placement {
    pub rect: Rect,
    /// True when the window should be told it is maximized (it then fills the output).
    pub maximized: bool,
}

/// Cascade step between floating windows, in logical pixels.
const STEP: i32 = 32;
/// Floating windows take this share of the output (numerator/denominator).
const FLOAT_NUM: i32 = 7;
const FLOAT_DEN: i32 = 10;

/// Places `n` toplevels, index 0 being the oldest. The first one is maximized; later ones float, cascaded,
/// and always stay inside the output. Returns an empty list for `n == 0` or an empty output.
pub fn layout(output: (i32, i32), n: usize) -> Vec<Placement> {
    let (ow, oh) = output;
    if n == 0 || ow <= 0 || oh <= 0 {
        return Vec::new();
    }
    let mut out = Vec::with_capacity(n);
    out.push(Placement {
        rect: Rect {
            x: 0,
            y: 0,
            w: ow,
            h: oh,
        },
        maximized: true,
    });
    let (fw, fh) = (
        (ow * FLOAT_NUM / FLOAT_DEN).max(1),
        (oh * FLOAT_NUM / FLOAT_DEN).max(1),
    );
    // Room left for cascading, in whole steps (at least one slot so the modulo below is defined).
    let slots = (((ow - fw).min(oh - fh) / STEP) + 1).max(1);
    for i in 1..n {
        let off = ((i as i32 - 1) % slots) * STEP;
        let x = (STEP + off).min(ow - fw).max(0);
        let y = (STEP + off).min(oh - fh).max(0);
        out.push(Placement {
            rect: Rect { x, y, w: fw, h: fh },
            maximized: false,
        });
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn inside(r: Rect, o: (i32, i32)) -> bool {
        r.x >= 0 && r.y >= 0 && r.x + r.w <= o.0 && r.y + r.h <= o.1 && r.w > 0 && r.h > 0
    }

    #[test]
    fn empty_cases() {
        assert!(layout((1000, 800), 0).is_empty());
        assert!(layout((0, 800), 3).is_empty());
        assert!(layout((1000, -1), 3).is_empty());
    }

    #[test]
    fn first_window_is_maximized() {
        let l = layout((2880, 1840), 1);
        assert_eq!(
            l,
            vec![Placement {
                rect: Rect {
                    x: 0,
                    y: 0,
                    w: 2880,
                    h: 1840
                },
                maximized: true
            }]
        );
    }

    #[test]
    fn later_windows_float_inside_the_output_and_cascade() {
        let o = (1280, 800);
        let l = layout(o, 6);
        assert_eq!(l.len(), 6);
        assert!(l[0].maximized);
        for p in &l[1..] {
            assert!(!p.maximized);
            assert!(inside(p.rect, o), "{:?}", p.rect);
        }
        assert_ne!(l[1].rect.x, l[2].rect.x, "cascade moves each window");
        assert_eq!(l[1].rect.w, 896);
    }

    #[test]
    fn tiny_outputs_never_produce_empty_or_overflowing_rects() {
        for o in [(1, 1), (50, 30), (320, 200), (3000, 40)] {
            for p in layout(o, 20) {
                assert!(inside(p.rect, o), "{o:?} {:?}", p.rect);
            }
        }
    }

    #[test]
    fn is_deterministic() {
        assert_eq!(layout((1920, 1080), 9), layout((1920, 1080), 9));
    }
}
