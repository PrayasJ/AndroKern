// SPDX-License-Identifier: GPL-3.0-or-later
//! What the window chrome looks like, as a list of solid-colour quads (logical pixels). There is no text rendering in
//! the compositor yet, so a window is told apart by an accent colour derived from its app id, and the buttons are
//! drawn from rectangles. Pure, so the geometry is tested on the host.

use crate::responsive::{Layout, Rect, WmMode};
use crate::wm::{PlaceState, Placement, Wm};

pub type Color = [f32; 4];

pub const TITLE_ACTIVE: Color = [0.16, 0.18, 0.24, 1.0];
pub const TITLE_INACTIVE: Color = [0.11, 0.12, 0.16, 1.0];
pub const BORDER: Color = [0.28, 0.31, 0.40, 1.0];
pub const GLYPH: Color = [0.88, 0.90, 0.95, 1.0];
pub const CLOSE_BG: Color = [0.78, 0.22, 0.24, 1.0];
pub const SCRIM: Color = [0.0, 0.0, 0.0, 0.72];
pub const CARD_BG: Color = [0.13, 0.15, 0.20, 1.0];
pub const CARD_ACTIVE: Color = [0.30, 0.55, 0.95, 1.0];

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Quad {
    pub rect: Rect,
    pub color: Color,
}

fn q(x: i32, y: i32, w: i32, h: i32, color: Color) -> Quad {
    Quad {
        rect: Rect::new(x, y, w.max(1), h.max(1)),
        color,
    }
}

/// A stable colour for an app id or title (FNV hash to a hue).
pub fn accent_for(name: &str) -> Color {
    let mut h: u32 = 0x811c_9dc5;
    for b in name.bytes() {
        h ^= b as u32;
        h = h.wrapping_mul(0x0100_0193);
    }
    hsv((h % 360) as f32, 0.55, 0.85)
}

fn hsv(h: f32, s: f32, v: f32) -> Color {
    let c = v * s;
    let x = c * (1.0 - ((h / 60.0) % 2.0 - 1.0).abs());
    let m = v - c;
    let (r, g, b) = match (h / 60.0) as u32 {
        0 => (c, x, 0.0),
        1 => (x, c, 0.0),
        2 => (0.0, c, x),
        3 => (0.0, x, c),
        4 => (x, 0.0, c),
        _ => (c, 0.0, x),
    };
    [r + m, g + m, b + m, 1.0]
}

/// Glyph quads inside a square button rectangle.
pub fn close_glyph(b: Rect) -> Vec<Quad> {
    // An X from two staircases of small squares.
    let n = 7;
    let side = (b.w.min(b.h) * 5 / 10).max(n);
    let (ox, oy) = (b.x + (b.w - side) / 2, b.y + (b.h - side) / 2);
    let d = (side / n).max(1);
    let mut v = Vec::new();
    for i in 0..n {
        let p = i * (side - d) / (n - 1);
        v.push(q(ox + p, oy + p, d, d, GLYPH));
        v.push(q(ox + side - d - p, oy + p, d, d, GLYPH));
    }
    v
}

pub fn maximize_glyph(b: Rect, restored: bool) -> Vec<Quad> {
    let side = (b.w.min(b.h) * 4 / 10).max(4);
    let t = (side / 8).max(1);
    let (x, y) = (b.x + (b.w - side) / 2, b.y + (b.h - side) / 2);
    let mut v = vec![
        q(x, y, side, t, GLYPH),
        q(x, y + side - t, side, t, GLYPH),
        q(x, y, t, side, GLYPH),
        q(x + side - t, y, t, side, GLYPH),
    ];
    if restored {
        v.push(q(x + t * 2, y + t * 2, side - t * 4, t, GLYPH));
    }
    v
}

pub fn minimize_glyph(b: Rect) -> Vec<Quad> {
    let w = (b.w * 4 / 10).max(4);
    let t = (w / 8).max(1);
    vec![q(b.x + (b.w - w) / 2, b.y + b.h * 6 / 10, w, t, GLYPH)]
}

/// Snap button: a window outline with its left half filled.
pub fn snap_glyph(b: Rect) -> Vec<Quad> {
    let w = (b.w * 4 / 10).max(6);
    let h = (w * 3 / 4).max(4);
    let t = (w / 8).max(1);
    let (x, y) = (b.x + (b.w - w) / 2, b.y + (b.h - h) / 2);
    vec![
        q(x, y, w, t, GLYPH),
        q(x, y + h - t, w, t, GLYPH),
        q(x, y, t, h, GLYPH),
        q(x + w - t, y, t, h, GLYPH),
        q(x, y, w / 2, h, GLYPH),
    ]
}

/// The visible resize handle: a triangle of small squares in the bottom-right corner, inside the frame.
pub fn resize_handle(f: Rect, border: i32) -> Vec<Quad> {
    let d = (border / 8).max(2);
    let gap = d;
    let step = d + gap;
    let mut v = Vec::new();
    for i in 0..3 {
        for j in 0..3 {
            if i + j >= 2 {
                v.push(q(
                    f.right() - 3 - (i + 1) * step + gap,
                    f.bottom() - 3 - (j + 1) * step + gap,
                    d,
                    d,
                    GLYPH,
                ));
            }
        }
    }
    v
}

/// Everything drawn around a window's content: title bar, accent stripe, buttons, a thin border when floating.
pub fn window_chrome(wm: &Wm, layout: &Layout, p: &Placement, accent: Color) -> Vec<Quad> {
    let t = p.title;
    if t == 0 {
        return Vec::new();
    }
    let f = p.frame;
    let mut v = vec![q(
        f.x,
        f.y,
        f.w,
        t,
        if p.activated {
            TITLE_ACTIVE
        } else {
            TITLE_INACTIVE
        },
    )];
    // accent stripe on the left of the bar
    v.push(q(f.x, f.y, (t / 8).max(2), t, accent));
    let (close, max, min) = wm.buttons(f);
    let floating = layout.wm == WmMode::Floating;
    v.push(Quad {
        rect: close,
        color: CLOSE_BG,
    });
    v.extend(close_glyph(close));
    if floating {
        v.extend(maximize_glyph(max, p.state == PlaceState::Maximized));
        v.extend(minimize_glyph(min));
        if p.state == PlaceState::Floating {
            v.extend(snap_glyph(wm.snap_button(f)));
        }
    } else {
        v.extend(minimize_glyph(max));
    }
    if p.state == PlaceState::Floating {
        v.extend(resize_handle(f, layout.chrome.border));
        // 1 logical px outline around the frame (below the title bar the content covers the inside).
        let c = BORDER;
        v.push(q(f.x, f.bottom() - 1, f.w, 1, c));
        v.push(q(f.x, f.y + t, 1, f.h - t, c));
        v.push(q(f.right() - 1, f.y + t, 1, f.h - t, c));
    }
    v
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::responsive::{decide, Env};

    fn inside(r: Rect, o: Rect) -> bool {
        r.x >= o.x && r.y >= o.y && r.right() <= o.right() && r.bottom() <= o.bottom()
    }

    #[test]
    fn accent_is_stable_and_valid() {
        assert_eq!(accent_for("xfce4-terminal"), accent_for("xfce4-terminal"));
        assert_ne!(accent_for("a"), accent_for("b"));
        for n in ["", "x", "org.xfce.Thunar", "ünï"] {
            let c = accent_for(n);
            assert!(c.iter().all(|v| (0.0..=1.0).contains(v)), "{n} {c:?}");
        }
    }

    #[test]
    fn resize_handle_and_snap_glyph_stay_inside_their_area() {
        let f = Rect::new(100, 100, 400, 300);
        for q in resize_handle(f, 24) {
            assert!(inside(q.rect, f), "{:?}", q.rect);
            assert!(q.rect.x > f.right() - 30 && q.rect.y > f.bottom() - 30);
        }
        assert_eq!(resize_handle(f, 24).len(), 6);
        let b = Rect::new(10, 10, 40, 40);
        for q in snap_glyph(b) {
            assert!(inside(q.rect, b));
        }
    }

    #[test]
    fn glyphs_stay_inside_their_button() {
        for s in [10, 20, 28, 40, 56] {
            let b = Rect::new(100, 50, s, s);
            for g in close_glyph(b)
                .into_iter()
                .chain(maximize_glyph(b, false))
                .chain(maximize_glyph(b, true))
                .chain(minimize_glyph(b))
            {
                assert!(inside(g.rect, b), "size {s}: {:?}", g.rect);
            }
        }
    }

    #[test]
    fn chrome_quads_lie_inside_the_frame_for_every_mode() {
        for (w, h, dpi, mouse) in [
            (1080, 2400, 420, false),
            (1440, 1840, 320, false),
            (2880, 1840, 320, false),
            (2880, 1840, 320, true),
        ] {
            let l = decide(
                &Env {
                    width_px: w,
                    height_px: h,
                    density_dpi: dpi,
                    mouse,
                    ..Env::default()
                },
                None,
            );
            let mut wm = Wm::new(l);
            wm.add(1, Some((500, 300)));
            wm.add(2, Some((500, 300)));
            for p in wm.place() {
                let quads = window_chrome(&wm, &l, &p, accent_for("x"));
                assert!(!quads.is_empty());
                for qd in quads {
                    assert!(
                        inside(qd.rect, p.frame),
                        "{w}x{h}: {:?} not in {:?}",
                        qd.rect,
                        p.frame
                    );
                }
            }
        }
    }

    #[test]
    fn no_chrome_without_a_title_bar() {
        let l = decide(
            &Env {
                window_mode: crate::responsive::WindowMode::PictureInPicture,
                ..Env::default()
            },
            None,
        );
        let mut wm = Wm::new(l);
        wm.add(1, None);
        let p = wm.place()[0];
        assert!(window_chrome(&wm, &l, &p, [1.0; 4]).is_empty());
    }
}
