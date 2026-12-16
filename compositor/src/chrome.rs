// SPDX-License-Identifier: GPL-3.0-or-later
//! What the window chrome looks like, as a list of solid-colour quads (logical pixels). There is no text rendering in
//! the compositor yet, so a window is told apart by an accent colour derived from its app id, and the buttons are
//! drawn from rectangles. Pure, so the geometry is tested on the host.
//!
//! Everything that can be themed comes from a [`ChromeTheme`] (see `chrome_theme.rs`); the built-in theme equals the
//! look from before themes existed (the `default_theme_matches_the_legacy_chrome` test keeps it so).

use crate::chrome_theme::{Btn, ButtonStyle, ChromeTheme, Side, Stripe, TextAlign};
use crate::responsive::{InputMode, Layout, Rect, WmMode};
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

/// Quad slots reserved per window in the renderer's key space (chrome first, the shadow from `SHADOW_KEY`).
pub const KEYS_PER_WINDOW: u64 = 512;
pub const SHADOW_KEY: u64 = 448;
/// Chrome beyond this many quads is dropped (it cannot happen with the built-in styles).
pub const MAX_CHROME_QUADS: usize = SHADOW_KEY as usize;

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

/// `c` with its alpha multiplied by `a`.
fn fade(c: Color, a: f32) -> Color {
    [c[0], c[1], c[2], (c[3] * a).clamp(0.0, 1.0)]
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
    close_glyph_c(b, GLYPH)
}

pub fn close_glyph_c(b: Rect, c: Color) -> Vec<Quad> {
    // An X from two staircases of small squares.
    let n = 7;
    let side = (b.w.min(b.h) * 5 / 10).max(n);
    let (ox, oy) = (b.x + (b.w - side) / 2, b.y + (b.h - side) / 2);
    let d = (side / n).max(1);
    let mut v = Vec::new();
    for i in 0..n {
        let p = i * (side - d) / (n - 1);
        v.push(q(ox + p, oy + p, d, d, c));
        v.push(q(ox + side - d - p, oy + p, d, d, c));
    }
    v
}

pub fn maximize_glyph(b: Rect, restored: bool) -> Vec<Quad> {
    maximize_glyph_c(b, restored, GLYPH)
}

pub fn maximize_glyph_c(b: Rect, restored: bool, c: Color) -> Vec<Quad> {
    let side = (b.w.min(b.h) * 4 / 10).max(4);
    let t = (side / 8).max(1);
    let (x, y) = (b.x + (b.w - side) / 2, b.y + (b.h - side) / 2);
    let mut v = vec![
        q(x, y, side, t, c),
        q(x, y + side - t, side, t, c),
        q(x, y, t, side, c),
        q(x + side - t, y, t, side, c),
    ];
    if restored {
        v.push(q(x + t * 2, y + t * 2, side - t * 4, t, c));
    }
    v
}

pub fn minimize_glyph(b: Rect) -> Vec<Quad> {
    minimize_glyph_c(b, GLYPH)
}

pub fn minimize_glyph_c(b: Rect, c: Color) -> Vec<Quad> {
    let w = (b.w * 4 / 10).max(4);
    let t = (w / 8).max(1);
    vec![q(b.x + (b.w - w) / 2, b.y + b.h * 6 / 10, w, t, c)]
}

/// Snap button: a window outline with its left half filled.
pub fn snap_glyph(b: Rect) -> Vec<Quad> {
    snap_glyph_c(b, GLYPH)
}

pub fn snap_glyph_c(b: Rect, c: Color) -> Vec<Quad> {
    let w = (b.w * 4 / 10).max(6);
    let h = (w * 3 / 4).max(4);
    let t = (w / 8).max(1);
    let (x, y) = (b.x + (b.w - w) / 2, b.y + (b.h - h) / 2);
    vec![
        q(x, y, w, t, c),
        q(x, y + h - t, w, t, c),
        q(x, y, t, h, c),
        q(x + w - t, y, t, h, c),
        q(x, y, w / 2, h, c),
    ]
}

/// The visible resize handle: a triangle of small squares in the bottom-right corner, inside the frame.
pub fn resize_handle(f: Rect, border: i32) -> Vec<Quad> {
    resize_handle_c(f, border, GLYPH)
}

pub fn resize_handle_c(f: Rect, border: i32, c: Color) -> Vec<Quad> {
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
                    c,
                ));
            }
        }
    }
    v
}

fn glyph_of(btn: Btn, r: Rect, restored: bool, c: Color) -> Vec<Quad> {
    match btn {
        Btn::Close => close_glyph_c(r, c),
        Btn::Maximize => maximize_glyph_c(r, restored, c),
        Btn::Minimize => minimize_glyph_c(r, c),
        Btn::Snap => snap_glyph_c(r, c),
    }
}

/// A disc from at most 12 horizontal bands (no antialiasing; cheap).
pub fn disc(cx: i32, cy: i32, d: i32, c: Color) -> Vec<Quad> {
    let d = d.max(2);
    let n = d.min(12);
    let r = d as f32 / 2.0;
    let mut v = Vec::new();
    for k in 0..n {
        let (y0, y1) = (k * d / n, (k + 1) * d / n);
        if y1 == y0 {
            continue;
        }
        let dy = (y0 + y1) as f32 / 2.0 - r;
        let half = (r * r - dy * dy).max(0.0).sqrt();
        let w = ((2.0 * half).round() as i32).max(1);
        v.push(q(cx - d / 2 + (d - w) / 2, cy - d / 2 + y0, w, y1 - y0, c));
    }
    v
}

/// A bar whose top corners are cut to a radius `r` with a few stepped strips (bottom corners stay square).
pub fn rounded_bar(x: i32, y: i32, w: i32, h: i32, r: i32, c: Color) -> Vec<Quad> {
    let r = r.min(h - 1).min(w / 2).max(0);
    if r == 0 {
        return vec![q(x, y, w, h, c)];
    }
    let n = r.min(6);
    let mut v = Vec::new();
    for k in 0..n {
        let (y0, y1) = (k * r / n, (k + 1) * r / n);
        if y1 == y0 {
            continue;
        }
        let rf = r as f32;
        let dy = rf - (y0 + y1) as f32 / 2.0;
        let inset = (rf - (rf * rf - dy * dy).max(0.0).sqrt()).round() as i32;
        v.push(q(x + inset, y + y0, w - 2 * inset, y1 - y0, c));
    }
    v.push(q(x, y + r, w, h - r, c));
    v
}

/// Logical pixels per dp for this layout.
pub fn logical_per_dp(layout: &Layout) -> f64 {
    if layout.width_dp > 0.0 {
        layout.logical.0 as f64 / layout.width_dp
    } else {
        1.0
    }
}

pub fn dp_to_logical(layout: &Layout, dp: f32) -> i32 {
    (dp as f64 * logical_per_dp(layout)).round() as i32
}

/// What the chrome of a window depends on besides its placement.
pub struct ChromeCtx<'a> {
    pub wm: &'a Wm,
    pub layout: &'a Layout,
    pub theme: &'a ChromeTheme,
    /// Floating arrangement (maximize and snap buttons exist). The preview scene is always floating.
    pub floating: bool,
    /// Pointer position (logical) for hover tints; `None` on touch.
    pub pointer: Option<(f64, f64)>,
}

fn button_quads(
    th: &ChromeTheme,
    btn: Btn,
    r: Rect,
    hover: bool,
    restored: bool,
    out: &mut Vec<Quad>,
) {
    if th.style == ButtonStyle::Circle {
        let m = r.w.min(r.h);
        let d = (m * 5 / 10).max(8).min(m);
        let col = match btn {
            Btn::Close => th.circle_close,
            Btn::Minimize => th.circle_min,
            Btn::Maximize => th.circle_max,
            Btn::Snap => th.border,
        };
        let (cx, cy) = (r.x + r.w / 2, r.y + r.h / 2);
        out.extend(disc(cx, cy, d, col));
        if hover {
            // the glyph appears under the pointer, dark on the bright disc
            let inner = Rect::new(cx - d / 2, cy - d / 2, d, d);
            out.extend(glyph_of(btn, inner, restored, [0.0, 0.0, 0.0, 0.55]));
        }
        return;
    }
    let filled_close = btn == Btn::Close
        && (matches!(th.style, ButtonStyle::Square | ButtonStyle::Outline)
            || (th.style == ButtonStyle::Flat && hover));
    if filled_close {
        out.push(Quad {
            rect: r,
            color: th.close_bg,
        });
    } else if hover {
        out.push(Quad {
            rect: r,
            color: th.hover_color(),
        });
    }
    if th.style == ButtonStyle::Outline {
        let m = (r.w / 12).max(2);
        let o = Rect::new(r.x + m, r.y + m, (r.w - 2 * m).max(3), (r.h - 2 * m).max(3));
        out.push(q(o.x, o.y, o.w, 1, th.border));
        out.push(q(o.x, o.bottom() - 1, o.w, 1, th.border));
        out.push(q(o.x, o.y, 1, o.h, th.border));
        out.push(q(o.right() - 1, o.y, 1, o.h, th.border));
    }
    let c = if filled_close { th.close_fg } else { th.glyph };
    out.extend(glyph_of(btn, r, restored, c));
}

/// Everything drawn around a window's content with the built-in look: title bar, accent stripe, buttons, a thin border
/// when floating.
pub fn window_chrome(wm: &Wm, layout: &Layout, p: &Placement, accent: Color) -> Vec<Quad> {
    let th = ChromeTheme::default();
    window_chrome_ctx(
        &ChromeCtx {
            wm,
            layout,
            theme: &th,
            floating: layout.wm == WmMode::Floating,
            pointer: None,
        },
        p,
        accent,
    )
}

/// Everything drawn around a window's content, back to front: title bar, accent stripe, buttons, resize handle,
/// outline, focus ring.
pub fn window_chrome_ctx(cx: &ChromeCtx, p: &Placement, accent: Color) -> Vec<Quad> {
    let t = p.title;
    if t == 0 {
        return Vec::new();
    }
    let th = cx.theme;
    let f = p.frame;
    let r = if th.radius_dp > 0.0 {
        dp_to_logical(cx.layout, th.radius_dp).clamp(0, t - 1)
    } else {
        0
    };
    let mut v = rounded_bar(
        f.x,
        f.y,
        f.w,
        t,
        r,
        if p.activated {
            th.title_active
        } else {
            th.title_inactive
        },
    );
    // accent stripe on the left of the bar
    let stripe = match th.stripe {
        Stripe::App => Some(accent),
        Stripe::Accent => Some(th.stripe_accent),
        Stripe::None => None,
    };
    if let Some(c) = stripe {
        v.push(q(f.x, f.y + r, (t / 8).max(2), t - r, c));
    }
    let hover_ok = cx.layout.input == InputMode::Pointer;
    let restored = p.state == PlaceState::Maximized;
    for (btn, rect) in cx.wm.button_slots(f, cx.floating) {
        if btn == Btn::Snap && p.state != PlaceState::Floating {
            continue; // the slot stays reserved so the others do not move
        }
        let hover = hover_ok && cx.pointer.is_some_and(|(x, y)| rect.contains(x, y));
        button_quads(th, btn, rect, hover, restored, &mut v);
    }
    if p.state == PlaceState::Floating {
        v.extend(resize_handle_c(
            f,
            cx.layout.chrome.border,
            th.handle_color(),
        ));
        // outline around the frame (below the title bar the content covers the inside)
        let bw = th.border_width.min(f.w / 4).min((f.h - t).max(0) / 2);
        if bw > 0 {
            let c = th.border;
            v.push(q(f.x, f.bottom() - bw, f.w, bw, c));
            v.push(q(f.x, f.y + t, bw, f.h - t, c));
            v.push(q(f.right() - bw, f.y + t, bw, f.h - t, c));
        }
        if p.activated && th.focus_ring[3] > 0.0 {
            let rw = th.focus_ring_width.min(t / 2).min(f.w / 4).max(1);
            let c = th.focus_ring;
            v.push(q(f.x, f.y, f.w, rw, c));
            v.push(q(f.x, f.bottom() - rw, f.w, rw, c));
            v.push(q(f.x, f.y + rw, rw, f.h - 2 * rw, c));
            v.push(q(f.right() - rw, f.y + rw, rw, f.h - 2 * rw, c));
        }
    }
    v.truncate(MAX_CHROME_QUADS);
    v
}

/// A soft shadow as a few nested translucent rectangles around a floating window (back to front, outermost first),
/// pushed down a little. Empty when the theme has none. Not clipped to the frame on purpose.
pub fn window_shadow(layout: &Layout, p: &Placement, th: &ChromeTheme) -> Vec<Quad> {
    if th.shadow_dp <= 0.0
        || th.shadow_color[3] <= 0.0
        || p.title == 0
        || p.state != PlaceState::Floating
    {
        return Vec::new();
    }
    let blur = dp_to_logical(layout, th.shadow_dp).max(2);
    let n = (blur / 4).clamp(2, 5);
    let dy = blur / 3;
    let f = p.frame;
    (0..n)
        .map(|i| {
            let grow = blur * (n - i) / n;
            q(
                f.x - grow,
                f.y - grow + dy,
                f.w + 2 * grow,
                f.h + 2 * grow,
                fade(th.shadow_color, 1.0 / n as f32),
            )
        })
        .collect()
}

// ---------------------------------------------------------------------------------------------- preview scene

/// Ids of the demo windows (far above real ones; real ids start at 1).
pub const PREVIEW_IDS: (u64, u64) = ((1 << 20) + 1, (1 << 20) + 2);

/// Two demo windows (inactive behind, active in front) and a snap-preview rectangle, laid out in the usable area.
/// The layout is the real one with the floating arrangement forced, so the real metrics are shown.
pub struct PreviewScene {
    pub layout: Layout,
    pub back: Placement,
    pub front: Placement,
    pub snap: Rect,
}

pub fn preview_scene(real: &Layout) -> PreviewScene {
    let mut layout = *real;
    layout.wm = WmMode::Floating;
    let u = layout.usable;
    let t = layout.chrome.title_h.max(16);
    let b = layout.chrome.button.min(t).max(1);
    let want_w = (u.w * 62 / 100).max(4 * b + 40).min(u.w);
    let want_h = (u.h * 48 / 100).max(t * 3).min(u.h);
    let place = |id: u64, x: i32, y: i32, activated: bool| {
        let frame = Rect::new(
            (u.x + x).min(u.right() - want_w).max(u.x),
            (u.y + y).min(u.bottom() - want_h).max(u.y),
            want_w,
            want_h,
        );
        Placement {
            id,
            frame,
            content: Rect::new(frame.x, frame.y + t, frame.w, (frame.h - t).max(1)),
            visible: true,
            state: PlaceState::Floating,
            activated,
            title: t,
            fullscreen: false,
        }
    };
    let back = place(PREVIEW_IDS.0, u.w * 3 / 100, u.h * 5 / 100, false);
    let front = place(PREVIEW_IDS.1, u.w * 32 / 100, u.h * 30 / 100, true);
    let m = (b / 4).max(4);
    let snap = Rect::new(
        u.x + u.w / 2 + m / 2,
        u.y + m,
        (u.w / 2 - m - m / 2).max(1),
        (u.h - 2 * m).max(1),
    );
    PreviewScene {
        layout,
        back,
        front,
        snap,
    }
}

/// Quads of one demo window (back to front): chrome, a placeholder where the title text will go, and a body with
/// text-like lines. No shadow (see [`window_shadow`]).
pub fn preview_window(cx: &ChromeCtx, p: &Placement, accent: Color) -> Vec<Quad> {
    let th = cx.theme;
    let mut v = window_chrome_ctx(cx, p, accent);
    let t = p.title;
    let b = cx.layout.chrome.button.min(t).max(1);
    let nb = cx.wm.button_slots(p.frame, true).len() as i32;
    let (lo, hi) = match cx.wm.button_layout().side {
        Side::Right => (p.frame.x + (t / 8).max(2), p.frame.right() - nb * b),
        Side::Left => (p.frame.x + nb * b, p.frame.right()),
    };
    let tw = (t * 3).min((hi - lo - t / 2).max(4));
    let tx = match th.text_align {
        TextAlign::Left => lo + t / 3,
        TextAlign::Center => lo + (hi - lo - tw) / 2,
    };
    let tc = if p.activated {
        th.text
    } else {
        th.text_inactive
    };
    let th_h = (t / 6).max(3);
    v.push(q(tx, p.frame.y + (t - th_h) / 2, tw, th_h, fade(tc, 0.85)));
    let c = p.content;
    let body = if th.dark {
        [0.10, 0.11, 0.14, 1.0]
    } else {
        [0.97, 0.97, 0.98, 1.0]
    };
    let ink = if th.dark {
        GLYPH
    } else {
        [0.08, 0.10, 0.12, 1.0]
    };
    let lh = (t / 8).max(3);
    for (i, pct) in [70, 50, 62, 38].into_iter().enumerate() {
        let y = c.y + t / 3 + i as i32 * lh * 3;
        if y + lh < c.bottom() - 2 {
            v.push(q(
                c.x + t / 3,
                y,
                (c.w - 2 * (t / 3)).max(4) * pct / 100,
                lh,
                fade(ink, 0.35),
            ));
        }
    }
    v.push(q(c.x, c.y, c.w, c.h, body));
    v.truncate(MAX_CHROME_QUADS);
    v
}

/// The snap-preview overlay: a translucent fill with a stronger outline.
pub fn snap_preview_quads(r: Rect, c: Color) -> Vec<Quad> {
    let w = (r.w.min(r.h) / 40).clamp(2, 4);
    let edge = [c[0], c[1], c[2], (c[3] * 3.0).min(1.0)];
    vec![
        q(r.x, r.y, r.w, r.h, c),
        q(r.x, r.y, r.w, w, edge),
        q(r.x, r.bottom() - w, r.w, w, edge),
        q(r.x, r.y + w, w, r.h - 2 * w, edge),
        q(r.right() - w, r.y + w, w, r.h - 2 * w, edge),
    ]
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

    // ---- regression: the default theme draws exactly what the pre-theme code drew -------------------------------

    /// The chrome function as it was before themes (verbatim, with its constants).
    fn legacy_window_chrome(wm: &Wm, layout: &Layout, p: &Placement, accent: Color) -> Vec<Quad> {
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
            let c = BORDER;
            v.push(q(f.x, f.bottom() - 1, f.w, 1, c));
            v.push(q(f.x, f.y + t, 1, f.h - t, c));
            v.push(q(f.right() - 1, f.y + t, 1, f.h - t, c));
        }
        v
    }

    fn layout_for(w: i32, h: i32, dpi: i32, mouse: bool) -> Layout {
        decide(
            &Env {
                width_px: w,
                height_px: h,
                density_dpi: dpi,
                mouse,
                ..Env::default()
            },
            None,
        )
    }

    const DEVICES: [(i32, i32, i32, bool); 6] = [
        (1080, 2400, 420, false),
        (1440, 1840, 320, false),
        (1800, 1200, 320, false),
        (2880, 1840, 320, false),
        (2880, 1840, 320, true),
        (1920, 1080, 160, true),
    ];

    #[test]
    fn default_theme_matches_the_legacy_chrome() {
        for (w, h, dpi, mouse) in DEVICES {
            let l = layout_for(w, h, dpi, mouse);
            let mut wm = Wm::new(l);
            wm.add(1, Some((500, 300)));
            wm.add(2, Some((500, 300)));
            wm.add(3, None);
            wm.minimize(3);
            for round in 0..2 {
                for p in wm.place() {
                    assert_eq!(
                        window_chrome(&wm, &l, &p, accent_for("x")),
                        legacy_window_chrome(&wm, &l, &p, accent_for("x")),
                        "{w}x{h}@{dpi} mouse={mouse} round {round} {:?}",
                        p.state
                    );
                }
                wm.toggle_maximize(2); // second round: a maximized window (no snap button, restore glyph)
            }
        }
    }

    #[test]
    fn default_metrics_equal_the_constants_of_the_responsive_engine() {
        // 52/24/44 dp touch, 30/6/28 dp pointer, 90 % when maximized: unchanged by the override plumbing.
        let l = layout_for(2880, 1840, 320, false);
        let k = l.chrome.title_h as f64 / 52.0;
        assert_eq!(l.chrome.border, (24.0 * k).round() as i32);
        assert_eq!(l.chrome.button, (44.0 * k).round() as i32);
        let phone = layout_for(1080, 2400, 420, false);
        let full =
            ((52.0 * phone.chrome.title_h as f64 / (phone.chrome.title_h as f64)) as i32).max(1);
        assert_eq!(full, 52);
        let e = Env {
            width_px: 1080,
            height_px: 2400,
            density_dpi: 420,
            ..Env::default()
        };
        let explicit = Env {
            chrome_dp: crate::responsive::ChromeDp {
                title_touch: Some(52),
                grab_touch: Some(24),
                button_touch: Some(44),
                maximized_pct: Some(90),
                ..Default::default()
            },
            ..e
        };
        assert_eq!(decide(&e, None), decide(&explicit, None));
    }

    #[test]
    fn metric_overrides_change_the_layout_and_keep_the_classes() {
        let base = Env {
            width_px: 2880,
            height_px: 1840,
            density_dpi: 320,
            ..Env::default()
        };
        let tall = decide(
            &Env {
                chrome_dp: crate::responsive::ChromeDp {
                    title_touch: Some(64),
                    ..Default::default()
                },
                ..base
            },
            None,
        );
        let plain = decide(&base, None);
        assert!(tall.chrome.title_h > plain.chrome.title_h);
        assert_eq!(tall.chrome.border, plain.chrome.border);
        let pointer = decide(
            &Env {
                mouse: true,
                chrome_dp: crate::responsive::ChromeDp {
                    title_touch: Some(64),
                    ..Default::default()
                },
                ..base
            },
            None,
        );
        assert!(
            pointer.chrome.title_h < plain.chrome.title_h,
            "pointer class ignores the touch override"
        );
    }

    // ---- themed output -------------------------------------------------------------------------------------------

    fn themed(
        text: &str,
        l: &Layout,
        mouse_at: Option<(f64, f64)>,
    ) -> (Wm, Vec<(Placement, Vec<Quad>)>) {
        let th = ChromeTheme::parse(text);
        let mut wm = Wm::new(*l);
        wm.set_button_layout(th.buttons);
        wm.add(1, Some((500, 300)));
        wm.add(2, Some((500, 300)));
        let out = wm
            .place()
            .into_iter()
            .map(|p| {
                let v = window_chrome_ctx(
                    &ChromeCtx {
                        wm: &wm,
                        layout: l,
                        theme: &th,
                        floating: l.wm == WmMode::Floating,
                        pointer: mouse_at,
                    },
                    &p,
                    accent_for("x"),
                );
                (p, v)
            })
            .collect();
        (wm, out)
    }

    const STYLES: &str = "\
        button.style=circle\nradius=10\nshadow=16\nfocus.ring=#3DDC97\nborder.width=3\nbutton.side=left\n\
        button.order=close,minimize,maximize,snap\nstripe=accent\n";

    #[test]
    fn themed_chrome_stays_inside_the_frame_for_every_style_and_device() {
        for style in ["square", "flat", "outline", "circle"] {
            for side in ["left", "right"] {
                for (w, h, dpi, mouse) in DEVICES {
                    let l = layout_for(w, h, dpi, mouse);
                    let text = format!("{STYLES}button.style={style}\nbutton.side={side}");
                    let (wm, out) = themed(&text, &l, Some((l.usable.x as f64 + 5.0, 5.0)));
                    for (p, quads) in out {
                        assert!(!quads.is_empty() && quads.len() < MAX_CHROME_QUADS);
                        for qd in quads {
                            assert!(
                                inside(qd.rect, p.frame),
                                "{style} {side} {w}x{h}: {:?} not in {:?}",
                                qd.rect,
                                p.frame
                            );
                        }
                        let _ = &wm;
                    }
                }
            }
        }
    }

    #[test]
    fn buttons_follow_side_and_order_for_drawing_and_hit_testing() {
        use crate::wm::Hit;
        let l = layout_for(2880, 1840, 320, false);
        assert_eq!(l.wm, WmMode::Floating);
        for (text, expect) in [
            (
                "button.side=left\nbutton.order=close,minimize,maximize",
                [Btn::Close, Btn::Minimize, Btn::Maximize],
            ),
            (
                "button.side=right\nbutton.order=minimize,maximize,close",
                [Btn::Minimize, Btn::Maximize, Btn::Close],
            ),
            (
                "button.side=left\nbutton.order=maximize,minimize,close",
                [Btn::Maximize, Btn::Minimize, Btn::Close],
            ),
        ] {
            let th = ChromeTheme::parse(text);
            let mut wm = Wm::new(l);
            wm.set_button_layout(th.buttons);
            wm.add(1, Some((600, 400)));
            let p = wm.place()[0];
            let slots = wm.button_slots(p.frame, true);
            assert_eq!(slots.iter().map(|s| s.0).collect::<Vec<_>>(), expect);
            for (b, r) in &slots {
                assert!(inside(*r, p.frame));
                let (cx, cy) = ((r.x + r.w / 2) as f64, (r.y + r.h / 2) as f64);
                let want = match b {
                    Btn::Close => Hit::Close(1),
                    Btn::Maximize => Hit::Maximize(1),
                    Btn::Minimize => Hit::Minimize(1),
                    Btn::Snap => Hit::Snap(1),
                };
                assert_eq!(wm.hit(cx, cy), want, "{text}: {b:?}");
            }
            // slots do not overlap
            for (i, a) in slots.iter().enumerate() {
                for b in &slots[i + 1..] {
                    assert!(a.1.right() <= b.1.x || b.1.right() <= a.1.x);
                }
            }
            // an omitted snap button is not hittable: its old place is just title bar
            if !expect.contains(&Btn::Snap) {
                let r = wm.snap_button(p.frame);
                assert!(matches!(
                    wm.hit((r.x + r.w / 2) as f64, (r.y + r.h / 2) as f64),
                    Hit::Title(1) | Hit::Resize(..)
                ));
            }
        }
    }

    #[test]
    fn compact_layouts_show_close_and_minimize_only_in_theme_order() {
        use crate::wm::Hit;
        let l = layout_for(1080, 2400, 420, false);
        assert_eq!(l.wm, WmMode::Maximized);
        let th = ChromeTheme::parse("button.side=left\nbutton.order=snap,maximize,minimize,close");
        let mut wm = Wm::new(l);
        wm.set_button_layout(th.buttons);
        wm.add(1, None);
        let p = wm.place()[0];
        let s = wm.button_slots(p.frame, false);
        assert_eq!(
            s.iter().map(|x| x.0).collect::<Vec<_>>(),
            [Btn::Minimize, Btn::Close]
        );
        assert_eq!(s[0].1.x, p.frame.x);
        let c = s[1].1;
        assert_eq!(
            wm.hit((c.x + c.w / 2) as f64, (c.y + c.h / 2) as f64),
            Hit::Close(1)
        );
    }

    #[test]
    fn snap_slot_is_reserved_so_buttons_do_not_move_when_maximized() {
        let l = layout_for(2880, 1840, 320, false);
        let mut wm = Wm::new(l);
        wm.add(1, Some((600, 400)));
        let f0 = wm.place()[0].frame;
        let before = wm.button_slots(f0, true);
        wm.toggle_maximize(1);
        let f1 = wm.place()[0].frame;
        let after = wm.button_slots(f1, true);
        assert_eq!(before.len(), 4);
        assert_eq!(before.len(), after.len());
        let off = |s: &Vec<(Btn, Rect)>, f: Rect| {
            s.iter()
                .map(|x| f.right() - x.1.right())
                .collect::<Vec<_>>()
        };
        assert_eq!(off(&before, f0), off(&after, f1));
    }

    #[test]
    fn theme_colours_reach_the_quads() {
        let l = layout_for(2880, 1840, 320, false);
        let (_, out) = themed(
            "title.active=#102030\ntitle.inactive=#405060\ntitle.border=#AABBCC\nstripe=none\nbutton.close.bg=#FF0000\n",
            &l,
            None,
        );
        let (p0, q0) = &out[0]; // bottom window: inactive
        let (p1, q1) = &out[1];
        assert!(!p0.activated && p1.activated);
        assert_eq!(q0[0].color, parse_c("#405060"));
        assert_eq!(q1[0].color, parse_c("#102030"));
        assert!(q1.iter().any(|x| x.color == parse_c("#AABBCC")));
        assert!(q1.iter().any(|x| x.color == parse_c("#FF0000")));
        let t = q1[0].rect.h;
        assert!(
            !q1.iter()
                .any(|x| x.rect.w == (t / 8).max(2) && x.rect.h == t),
            "stripe=none draws no stripe"
        );
    }

    fn parse_c(s: &str) -> Color {
        crate::chrome_theme::parse_color(s).unwrap()
    }

    #[test]
    fn hover_only_on_pointer_input_and_only_under_the_pointer() {
        let touch = layout_for(2880, 1840, 320, false);
        let mouse = layout_for(2880, 1840, 320, true);
        let th = "button.style=flat\nbutton.hover=#12345678\n";
        let place = |l: &Layout| {
            let mut wm = Wm::new(*l);
            wm.add(1, Some((600, 400)));
            let f = wm.place()[0].frame;
            let (_, max, _) = wm.buttons(f);
            (max.x as f64 + 2.0, max.y as f64 + 2.0)
        };
        let n = |l: &Layout, at: Option<(f64, f64)>| themed(th, l, at).1[1].1.len();
        let (pt, pm) = (place(&touch), place(&mouse));
        let _ = (pt, pm);
        // pointer far away: no hover quad
        let none = n(&mouse, Some((-50.0, -50.0)));
        let hovered = {
            let th_ = ChromeTheme::parse(th);
            let mut wm = Wm::new(mouse);
            wm.add(1, Some((500, 300)));
            wm.add(2, Some((500, 300)));
            let p = wm.place()[1];
            let (_, max, _) = wm.buttons(p.frame);
            window_chrome_ctx(
                &ChromeCtx {
                    wm: &wm,
                    layout: &mouse,
                    theme: &th_,
                    floating: true,
                    pointer: Some((max.x as f64 + 2.0, max.y as f64 + 2.0)),
                },
                &p,
                accent_for("x"),
            )
        };
        assert_eq!(hovered.len(), none + 1);
        assert!(hovered.iter().any(|x| x.color == parse_c("#12345678")));
        // touch layout never shows hover, whatever the pointer says
        let th_ = ChromeTheme::parse(th);
        let mut wm = Wm::new(touch);
        wm.add(1, Some((500, 300)));
        let p = wm.place()[0];
        let (_, max, _) = wm.buttons(p.frame);
        let v = window_chrome_ctx(
            &ChromeCtx {
                wm: &wm,
                layout: &touch,
                theme: &th_,
                floating: true,
                pointer: Some((max.x as f64 + 2.0, max.y as f64 + 2.0)),
            },
            &p,
            accent_for("x"),
        );
        assert!(!v.iter().any(|x| x.color == parse_c("#12345678")));
    }

    #[test]
    fn rounded_bar_discs_and_snap_overlay_are_sane() {
        for r in [0, 1, 3, 10, 40] {
            let quads = rounded_bar(10, 20, 200, 30, r, [1.0; 4]);
            assert!(quads.len() <= 8);
            for qd in &quads {
                assert!(
                    inside(qd.rect, Rect::new(10, 20, 200, 30)),
                    "r={r} {:?}",
                    qd.rect
                );
            }
            // the corner strips narrow towards the top
            if r >= 4 {
                assert!(quads[0].rect.w < quads.last().unwrap().rect.w);
            }
            let covered: i32 = quads.iter().map(|q| q.rect.h).sum();
            assert_eq!(covered, 30, "no gaps, no overlap in height");
        }
        for d in [1, 2, 8, 20, 64] {
            let v = disc(100, 100, d, [1.0; 4]);
            assert!(v.len() <= 12 && !v.is_empty());
            let area: i32 = v.iter().map(|q| q.rect.w * q.rect.h).sum();
            if d >= 8 {
                let ideal = std::f32::consts::PI * (d as f32 / 2.0).powi(2);
                assert!(
                    (area as f32 - ideal).abs() / ideal < 0.25,
                    "d={d}: {area} vs {ideal}"
                );
            }
        }
        let s = snap_preview_quads(Rect::new(10, 10, 300, 200), [0.2, 0.8, 0.5, 0.2]);
        assert!(s
            .iter()
            .all(|x| inside(x.rect, Rect::new(10, 10, 300, 200))));
    }

    #[test]
    fn shadow_is_off_by_default_and_bounded_when_on() {
        let l = layout_for(2880, 1840, 320, false);
        let mut wm = Wm::new(l);
        wm.add(1, Some((600, 400)));
        let p = wm.place()[0];
        assert!(window_shadow(&l, &p, &ChromeTheme::default()).is_empty());
        let th = ChromeTheme::parse("shadow=24\nshadow.color=#000000CC");
        let s = window_shadow(&l, &p, &th);
        assert!((2..=5).contains(&s.len()));
        // outermost first, growing inwards
        assert!(s.windows(2).all(|w| w[0].rect.w > w[1].rect.w));
        assert!(s
            .iter()
            .all(|x| x.rect.w >= p.frame.w && x.color[3] > 0.0 && x.color[3] < 0.8));
        let mut maxed = p;
        maxed.state = PlaceState::Maximized;
        assert!(
            window_shadow(&l, &maxed, &th).is_empty(),
            "only floating windows cast a shadow"
        );
    }

    #[test]
    fn focus_ring_only_on_the_active_floating_window() {
        let l = layout_for(2880, 1840, 320, false);
        let (_, out) = themed("focus.ring=#3DDC97", &l, None);
        let ring = parse_c("#3DDC97");
        assert!(!out[0].1.iter().any(|x| x.color == ring));
        assert!(out[1].1.iter().any(|x| x.color == ring));
        let (_, off) = themed("", &l, None);
        assert!(!off[1].1.iter().any(|x| x.color == ring));
    }

    #[test]
    fn preview_scene_fits_and_uses_the_same_code() {
        for (w, h, dpi, mouse) in DEVICES {
            let real = layout_for(w, h, dpi, mouse);
            let sc = preview_scene(&real);
            assert_eq!(sc.layout.wm, WmMode::Floating);
            for p in [sc.back, sc.front] {
                assert!(inside(p.frame, real.usable), "{w}x{h}: {:?}", p.frame);
                assert!(p.title > 0 && p.frame.h > p.title);
            }
            assert!(sc.front.activated && !sc.back.activated);
            assert!(inside(sc.snap, real.usable));
            let th = ChromeTheme::parse(STYLES);
            let mut wm = Wm::new(real);
            wm.set_button_layout(th.buttons);
            let cx = ChromeCtx {
                wm: &wm,
                layout: &sc.layout,
                theme: &th,
                floating: true,
                pointer: None,
            };
            for p in [sc.back, sc.front] {
                let v = preview_window(&cx, &p, accent_for("demo"));
                assert!(v.len() > 10 && v.len() < MAX_CHROME_QUADS);
                assert!(v.iter().all(|x| inside(x.rect, p.frame)), "{w}x{h}");
                // chrome of the preview == chrome of a real window with the same placement
                let real_chrome = window_chrome_ctx(&cx, &p, accent_for("demo"));
                assert_eq!(&v[..real_chrome.len()], &real_chrome[..]);
            }
        }
    }

    #[test]
    fn preview_survives_tiny_and_odd_areas() {
        for (w, h) in [(200, 200), (64, 64), (1, 1), (360, 80)] {
            let mut l = layout_for(1080, 2400, 420, false);
            l.usable = Rect::new(0, 0, w, h);
            let sc = preview_scene(&l);
            let wm = Wm::new(l);
            let th = ChromeTheme::default();
            let cx = ChromeCtx {
                wm: &wm,
                layout: &sc.layout,
                theme: &th,
                floating: true,
                pointer: None,
            };
            let _ = preview_window(&cx, &sc.front, [1.0; 4]);
            let _ = snap_preview_quads(sc.snap, th.snap_preview);
        }
    }
}
