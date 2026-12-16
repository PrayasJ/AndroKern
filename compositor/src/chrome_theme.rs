// SPDX-License-Identifier: GPL-3.0-or-later
//! The window chrome theme (`chrome.v1`): a flat `key=value` text the app pushes with `nativeSetChromeTheme`.
//!
//! Rules: one `key=value` per line; blank lines and lines starting with `#` or `;` are comments; a value may carry a
//! trailing ` # comment`. Unknown keys are ignored, a missing key keeps the built-in default (which is exactly the
//! look before themes existed), a bad value falls back to the default of that key only. Parsing never panics and is
//! bounded (input over [`MAX_INPUT`] bytes is cut, long lines are skipped). Colours are `#RGB`, `#RRGGBB` or
//! `#RRGGBBAA`. See `docs/PHASE9-CHROME.md` for the key list.

use crate::chrome::{
    Color, BORDER, CARD_ACTIVE, CARD_BG, CLOSE_BG, GLYPH, SCRIM, TITLE_ACTIVE, TITLE_INACTIVE,
};
use crate::responsive::ChromeDp;

/// Longest theme text parsed (bytes); the rest is ignored.
pub const MAX_INPUT: usize = 16 * 1024;
const MAX_LINE: usize = 256;

/// Background behind the windows (today's value).
pub const CLEAR: Color = [0.055, 0.063, 0.086, 1.0];
/// Built-in snap-preview overlay colour (only shown by the preview scene today).
pub const SNAP_PREVIEW: Color = [0.24, 0.86, 0.59, 0.20];

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Btn {
    Close,
    Maximize,
    Minimize,
    Snap,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Side {
    Left,
    Right,
}

/// Which buttons exist and in which order, outermost (nearest to the frame edge on `side`) first.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ButtonLayout {
    pub side: Side,
    order: [Btn; 4],
    len: u8,
}

impl Default for ButtonLayout {
    /// Today: right side, close outermost, then maximize, minimize, snap.
    fn default() -> Self {
        ButtonLayout {
            side: Side::Right,
            order: [Btn::Close, Btn::Maximize, Btn::Minimize, Btn::Snap],
            len: 4,
        }
    }
}

impl ButtonLayout {
    pub fn order(&self) -> &[Btn] {
        &self.order[..self.len as usize]
    }

    /// Builds a layout from tokens; duplicates are dropped and `Close` is always present (appended if missing).
    pub fn from_order(side: Side, tokens: &[Btn]) -> ButtonLayout {
        let mut order = [Btn::Close; 4];
        let mut len = 0usize;
        for t in tokens {
            if len < 4 && !order[..len].contains(t) {
                order[len] = *t;
                len += 1;
            }
        }
        if !order[..len].contains(&Btn::Close) {
            if len == 4 {
                len = 3; // make room: close must stay reachable
            }
            order[len] = Btn::Close;
            len += 1;
        }
        ButtonLayout {
            side,
            order,
            len: len as u8,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ButtonStyle {
    /// Filled close button, bare glyphs (today).
    Square,
    /// No fills; the close button turns red under the pointer.
    Flat,
    /// Square with a thin outline around every button.
    Outline,
    /// Coloured discs (mac-like); the glyph shows under the pointer.
    Circle,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Stripe {
    /// Colour from the app id (today).
    App,
    /// One fixed accent colour.
    Accent,
    None,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TextAlign {
    Left,
    Center,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct ChromeTheme {
    /// Dark scheme (default) or light: picks the default hover tint.
    pub dark: bool,
    pub clear: Color,
    pub title_active: Color,
    pub title_inactive: Color,
    pub border: Color,
    /// Outline width in logical px, floating windows only (today 1).
    pub border_width: i32,
    // Parsed and kept for the day the compositor draws title text; no effect today (no text rendering).
    pub text: Color,
    pub text_inactive: Color,
    pub text_size: f32,
    pub text_weight: i32,
    pub text_align: TextAlign,
    pub dp: ChromeDp,
    pub buttons: ButtonLayout,
    pub style: ButtonStyle,
    pub glyph: Color,
    pub close_bg: Color,
    pub close_fg: Color,
    /// `None`: derived from `dark` (white 10 % on dark, black 8 % on light).
    pub hover: Option<Color>,
    pub circle_close: Color,
    pub circle_min: Color,
    pub circle_max: Color,
    pub stripe: Stripe,
    pub stripe_accent: Color,
    /// Corner radius of the title bar in dp (0 = square). The client area below stays square (no clip shader).
    pub radius_dp: f32,
    /// Shadow blur in dp (0 = none); floating windows with a title bar only.
    pub shadow_dp: f32,
    pub shadow_color: Color,
    /// Outline of the focused floating window; alpha 0 = off.
    pub focus_ring: Color,
    pub focus_ring_width: i32,
    pub snap_preview: Color,
    /// `None`: same as `glyph` (today).
    pub resize_handle: Option<Color>,
    pub scrim: Color,
    pub card: Color,
    pub card_active: Color,
}

impl Default for ChromeTheme {
    fn default() -> Self {
        ChromeTheme {
            dark: true,
            clear: CLEAR,
            title_active: TITLE_ACTIVE,
            title_inactive: TITLE_INACTIVE,
            border: BORDER,
            border_width: 1,
            text: GLYPH,
            text_inactive: [0.60, 0.64, 0.70, 1.0],
            text_size: 13.0,
            text_weight: 400,
            text_align: TextAlign::Left,
            dp: ChromeDp::default(),
            buttons: ButtonLayout::default(),
            style: ButtonStyle::Square,
            glyph: GLYPH,
            close_bg: CLOSE_BG,
            close_fg: GLYPH,
            hover: None,
            circle_close: [1.0, 0.373, 0.341, 1.0],
            circle_min: [0.996, 0.737, 0.18, 1.0],
            circle_max: [0.157, 0.784, 0.251, 1.0],
            stripe: Stripe::App,
            stripe_accent: [0.239, 0.863, 0.592, 1.0],
            radius_dp: 0.0,
            shadow_dp: 0.0,
            shadow_color: [0.0, 0.0, 0.0, 0.40],
            focus_ring: [0.0; 4],
            focus_ring_width: 2,
            snap_preview: SNAP_PREVIEW,
            resize_handle: None,
            scrim: SCRIM,
            card: CARD_BG,
            card_active: CARD_ACTIVE,
        }
    }
}

fn hex(c: u8) -> Option<u8> {
    (c as char).to_digit(16).map(|d| d as u8)
}

/// `#RGB`, `#RRGGBB` or `#RRGGBBAA` to RGBA in 0..=1.
pub fn parse_color(s: &str) -> Option<Color> {
    let b = s.strip_prefix('#')?.as_bytes();
    let mut v = [0u8; 4];
    v[3] = 255;
    match b.len() {
        3 => {
            for i in 0..3 {
                let d = hex(b[i])?;
                v[i] = d * 17;
            }
        }
        6 | 8 => {
            for i in 0..b.len() / 2 {
                v[i] = hex(b[2 * i])? * 16 + hex(b[2 * i + 1])?;
            }
        }
        _ => return None,
    }
    Some([
        v[0] as f32 / 255.0,
        v[1] as f32 / 255.0,
        v[2] as f32 / 255.0,
        v[3] as f32 / 255.0,
    ])
}

fn parse_f32(s: &str, lo: f32, hi: f32) -> Option<f32> {
    let v: f32 = s.parse().ok()?;
    v.is_finite().then(|| v.clamp(lo, hi))
}

fn parse_i32(s: &str, lo: i32, hi: i32) -> Option<i32> {
    // Accept "52" and "52.0"; reject text.
    let v: f64 = s.parse().ok()?;
    v.is_finite()
        .then(|| (v.round() as i64).clamp(lo as i64, hi as i64) as i32)
}

fn parse_btn(t: &str) -> Option<Btn> {
    match t {
        "close" => Some(Btn::Close),
        "maximize" | "max" => Some(Btn::Maximize),
        "minimize" | "min" => Some(Btn::Minimize),
        "snap" => Some(Btn::Snap),
        _ => None,
    }
}

impl ChromeTheme {
    /// The default hover tint for this scheme.
    pub fn hover_color(&self) -> Color {
        self.hover.unwrap_or(if self.dark {
            [1.0, 1.0, 1.0, 0.10]
        } else {
            [0.0, 0.0, 0.0, 0.08]
        })
    }

    pub fn handle_color(&self) -> Color {
        self.resize_handle.unwrap_or(self.glyph)
    }

    /// Parses `chrome.v1` text. Never fails: see the module docs.
    pub fn parse(text: &str) -> ChromeTheme {
        let mut t = ChromeTheme::default();
        let mut cut = text.len().min(MAX_INPUT);
        while !text.is_char_boundary(cut) {
            cut -= 1;
        }
        let mut side = t.buttons.side;
        let mut order: Option<Vec<Btn>> = None;
        for raw in text[..cut].lines() {
            if raw.len() > MAX_LINE {
                continue;
            }
            let line = raw.trim();
            if line.is_empty() || line.starts_with('#') || line.starts_with(';') {
                continue;
            }
            let Some((k, v)) = line.split_once('=') else {
                continue;
            };
            let key = k.trim().to_ascii_lowercase();
            let mut val = v.trim();
            // trailing comment: whitespace followed by '#'
            if let Some(i) = val.find(" #").or_else(|| val.find("\t#")) {
                val = val[..i].trim_end();
            }
            t.set(&key, val, &mut side, &mut order);
        }
        if let Some(o) = order {
            t.buttons = ButtonLayout::from_order(side, &o);
        } else {
            t.buttons.side = side;
        }
        t
    }

    fn set(&mut self, key: &str, v: &str, side: &mut Side, order: &mut Option<Vec<Btn>>) {
        macro_rules! col {
            ($f:ident) => {
                if let Some(c) = parse_color(v) {
                    self.$f = c;
                }
            };
        }
        macro_rules! opt_col {
            ($f:ident) => {
                if let Some(c) = parse_color(v) {
                    self.$f = Some(c);
                }
            };
        }
        match key {
            "scheme" => match v {
                "dark" => self.dark = true,
                "light" => self.dark = false,
                _ => {}
            },
            "clear" => col!(clear),
            "title.active" => col!(title_active),
            "title.inactive" => col!(title_inactive),
            "title.border" => col!(border),
            "border.width" => {
                if let Some(n) = parse_i32(v, 0, 8) {
                    self.border_width = n;
                }
            }
            "title.text" => col!(text),
            "title.text.inactive" => col!(text_inactive),
            "title.text.size" => {
                if let Some(n) = parse_f32(v, 8.0, 40.0) {
                    self.text_size = n;
                }
            }
            "title.text.weight" => {
                if let Some(n) = parse_i32(v, 100, 900) {
                    self.text_weight = n;
                }
            }
            "title.text.align" => match v {
                "left" => self.text_align = TextAlign::Left,
                "center" | "centre" => self.text_align = TextAlign::Center,
                _ => {}
            },
            "title.height.touch" => {
                if let Some(n) = parse_i32(v, 32, 96) {
                    self.dp.title_touch = Some(n);
                }
            }
            "title.height.pointer" => {
                if let Some(n) = parse_i32(v, 20, 64) {
                    self.dp.title_pointer = Some(n);
                }
            }
            "title.height.maximized.pct" => {
                if let Some(n) = parse_i32(v, 50, 100) {
                    self.dp.maximized_pct = Some(n);
                }
            }
            // Touch grab stays fat enough for a finger (>= 24 dp); pointer grab stays usable.
            "grab.touch" => {
                if let Some(n) = parse_i32(v, 24, 48) {
                    self.dp.grab_touch = Some(n);
                }
            }
            "grab.pointer" => {
                if let Some(n) = parse_i32(v, 3, 16) {
                    self.dp.grab_pointer = Some(n);
                }
            }
            "button.size.touch" => {
                if let Some(n) = parse_i32(v, 32, 72) {
                    self.dp.button_touch = Some(n);
                }
            }
            "button.size.pointer" => {
                if let Some(n) = parse_i32(v, 16, 48) {
                    self.dp.button_pointer = Some(n);
                }
            }
            "button.side" => match v {
                "left" => *side = Side::Left,
                "right" => *side = Side::Right,
                _ => {}
            },
            "button.order" => {
                let toks: Vec<Btn> = v
                    .split(|c: char| c == ',' || c.is_whitespace())
                    .filter(|s| !s.is_empty())
                    .filter_map(|s| parse_btn(&s.to_ascii_lowercase()))
                    .collect();
                if !toks.is_empty() {
                    *order = Some(toks);
                }
            }
            "button.style" => match v {
                "square" => self.style = ButtonStyle::Square,
                "flat" => self.style = ButtonStyle::Flat,
                "outline" | "classic" => self.style = ButtonStyle::Outline,
                "circle" => self.style = ButtonStyle::Circle,
                _ => {}
            },
            "button.glyph" => col!(glyph),
            "button.close.bg" => col!(close_bg),
            "button.close.fg" => col!(close_fg),
            "button.hover" => opt_col!(hover),
            "button.circle.close" => col!(circle_close),
            "button.circle.min" => col!(circle_min),
            "button.circle.max" => col!(circle_max),
            "stripe" => match v {
                "app" => self.stripe = Stripe::App,
                "accent" => self.stripe = Stripe::Accent,
                "none" => self.stripe = Stripe::None,
                _ => {}
            },
            "stripe.accent" => col!(stripe_accent),
            "radius" => {
                if let Some(n) = parse_f32(v, 0.0, 24.0) {
                    self.radius_dp = n;
                }
            }
            "shadow" => {
                if let Some(n) = parse_f32(v, 0.0, 48.0) {
                    self.shadow_dp = n;
                }
            }
            "shadow.color" => col!(shadow_color),
            "focus.ring" => col!(focus_ring),
            "focus.ring.width" => {
                if let Some(n) = parse_i32(v, 1, 6) {
                    self.focus_ring_width = n;
                }
            }
            "snap.preview" => col!(snap_preview),
            "resize.handle" => opt_col!(resize_handle),
            "switcher.scrim" => col!(scrim),
            "switcher.card" => col!(card),
            "switcher.card.active" => col!(card_active),
            _ => {} // version, csd.*, unknown keys of newer apps
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn empty_text_is_the_built_in_look() {
        assert_eq!(ChromeTheme::parse(""), ChromeTheme::default());
        assert_eq!(
            ChromeTheme::parse("\n\n# only comments\n; x\n"),
            ChromeTheme::default()
        );
    }

    #[test]
    fn defaults_are_todays_constants() {
        let t = ChromeTheme::default();
        assert_eq!(t.title_active, [0.16, 0.18, 0.24, 1.0]);
        assert_eq!(t.title_inactive, [0.11, 0.12, 0.16, 1.0]);
        assert_eq!(t.border, [0.28, 0.31, 0.40, 1.0]);
        assert_eq!(t.glyph, [0.88, 0.90, 0.95, 1.0]);
        assert_eq!(t.close_bg, [0.78, 0.22, 0.24, 1.0]);
        assert_eq!(t.clear, [0.055, 0.063, 0.086, 1.0]);
        assert_eq!(t.scrim, [0.0, 0.0, 0.0, 0.72]);
        assert_eq!(t.card, [0.13, 0.15, 0.20, 1.0]);
        assert_eq!(t.card_active, [0.30, 0.55, 0.95, 1.0]);
        assert_eq!(t.border_width, 1);
        assert_eq!(t.dp, ChromeDp::default());
        assert_eq!(
            t.buttons.order(),
            &[Btn::Close, Btn::Maximize, Btn::Minimize, Btn::Snap]
        );
        assert_eq!(t.buttons.side, Side::Right);
        assert_eq!(t.stripe, Stripe::App);
        assert_eq!((t.radius_dp, t.shadow_dp, t.focus_ring[3]), (0.0, 0.0, 0.0));
        assert_eq!(t.handle_color(), t.glyph);
    }

    #[test]
    fn parses_the_documented_example() {
        let t = ChromeTheme::parse(
            "version=1\nscheme=light   # hint\nclear=#0E1116\ntitle.active=#1C232C\ntitle.inactive=#151A21\n\
             title.border=#2A3340\nbutton.side=left\nbutton.order=close,minimize,maximize\nbutton.style=circle\n\
             radius=10\nshadow=16\nborder.width=2\nstripe=none\ntitle.height.touch=56\nbutton.close.bg=#FF5F57AA\n",
        );
        assert!(!t.dark);
        assert_eq!(t.title_active, parse_color("#1C232C").unwrap());
        assert_eq!(t.buttons.side, Side::Left);
        assert_eq!(
            t.buttons.order(),
            &[Btn::Close, Btn::Minimize, Btn::Maximize]
        );
        assert_eq!(t.style, ButtonStyle::Circle);
        assert_eq!((t.radius_dp, t.shadow_dp, t.border_width), (10.0, 16.0, 2));
        assert_eq!(t.stripe, Stripe::None);
        assert_eq!(t.dp.title_touch, Some(56));
        assert!((t.close_bg[3] - 170.0 / 255.0).abs() < 1e-6);
    }

    #[test]
    fn colours() {
        assert_eq!(parse_color("#fff"), Some([1.0, 1.0, 1.0, 1.0]));
        assert_eq!(parse_color("#000000"), Some([0.0, 0.0, 0.0, 1.0]));
        assert_eq!(parse_color("#00000000").unwrap()[3], 0.0);
        for bad in [
            "",
            "#",
            "#12",
            "#1234",
            "#12345",
            "#1234567",
            "#123456789",
            "123456",
            "#gggggg",
            "#ünï",
            "red",
        ] {
            assert_eq!(parse_color(bad), None, "{bad:?}");
        }
    }

    #[test]
    fn bad_values_fall_back_per_key() {
        let t = ChromeTheme::parse(
            "title.active=banana\ntitle.inactive=#010203\nradius=abc\nshadow=NaN\nborder.width=inf\n\
             button.style=weird\nbutton.side=up\ntitle.height.touch=-5\nscheme=purple\nstripe=7\n",
        );
        let d = ChromeTheme::default();
        assert_eq!(t.title_active, d.title_active);
        assert_eq!(t.title_inactive, parse_color("#010203").unwrap());
        assert_eq!(t.radius_dp, 0.0);
        assert_eq!(t.shadow_dp, 0.0);
        assert_eq!(t.border_width, 1);
        assert_eq!(t.style, ButtonStyle::Square);
        assert_eq!(t.buttons.side, Side::Right);
        assert_eq!(t.dp.title_touch, Some(32), "clamped, not rejected");
        assert!(t.dark);
        assert_eq!(t.stripe, Stripe::App);
    }

    #[test]
    fn numbers_are_clamped() {
        let t = ChromeTheme::parse(
            "radius=1e9\nshadow=-4\ngrab.touch=2\nbutton.size.touch=9999\nborder.width=99\n",
        );
        assert_eq!(t.radius_dp, 24.0);
        assert_eq!(t.shadow_dp, 0.0);
        assert_eq!(t.dp.grab_touch, Some(24), "touch grab never below 24 dp");
        assert_eq!(t.dp.button_touch, Some(72));
        assert_eq!(t.border_width, 8);
    }

    #[test]
    fn unknown_keys_and_junk_lines_are_ignored() {
        let t = ChromeTheme::parse(
            "future.key=1\ncsd.rule.org.gnome.*=never\nno equals sign\n=novalue\n====\nTitle.Active=#112233\n  clear = #010101  \n",
        );
        assert_eq!(
            t.title_active,
            parse_color("#112233").unwrap(),
            "keys are case-insensitive"
        );
        assert_eq!(
            t.clear,
            parse_color("#010101").unwrap(),
            "whitespace trimmed"
        );
    }

    #[test]
    fn button_order_is_sanitised() {
        let o = |s: &str| {
            ChromeTheme::parse(&format!("button.order={s}"))
                .buttons
                .order()
                .to_vec()
        };
        assert_eq!(
            o("min max close"),
            [Btn::Minimize, Btn::Maximize, Btn::Close]
        );
        assert_eq!(o("close,close,close"), [Btn::Close]);
        assert_eq!(
            o("minimize,maximize"),
            [Btn::Minimize, Btn::Maximize, Btn::Close],
            "close is never lost"
        );
        assert_eq!(
            o("snap,maximize,minimize,close,close"),
            [Btn::Snap, Btn::Maximize, Btn::Minimize, Btn::Close]
        );
        assert_eq!(
            o("nope,,"),
            ButtonLayout::default().order().to_vec(),
            "nothing valid: default"
        );
        assert_eq!(o(""), ButtonLayout::default().order().to_vec());
        // four non-close tokens cannot happen (only three exist besides close), but from_order stays safe anyway
        let l = ButtonLayout::from_order(
            Side::Left,
            &[
                Btn::Snap,
                Btn::Maximize,
                Btn::Minimize,
                Btn::Snap,
                Btn::Maximize,
            ],
        );
        assert!(l.order().contains(&Btn::Close) && l.order().len() <= 4);
    }

    #[test]
    fn side_without_order_keeps_the_default_order() {
        let t = ChromeTheme::parse("button.side=left");
        assert_eq!(t.buttons.side, Side::Left);
        assert_eq!(t.buttons.order(), ButtonLayout::default().order());
    }

    #[test]
    fn oversize_and_hostile_input_does_not_panic() {
        let big = "title.active=#112233\n".repeat(5000);
        let _ = ChromeTheme::parse(&big);
        // a monster line is skipped; text past the size cap is ignored
        let long = format!(
            "clear=#010101\ntitle.active={}\nglyph=#fff",
            "x".repeat(100_000)
        );
        let t = ChromeTheme::parse(&long);
        assert_eq!(t.clear, parse_color("#010101").unwrap());
        assert_eq!(t.title_active, ChromeTheme::default().title_active);
        // multibyte right at the cut
        let s = format!("{}{}", "a".repeat(MAX_INPUT - 1), "é".repeat(10));
        let _ = ChromeTheme::parse(&s);
        for s in [
            "\0",
            "\r\n\r\n",
            "=",
            "#",
            "\u{feff}clear=#000",
            "clear=\u{0}",
            "\u{202e}",
        ] {
            let _ = ChromeTheme::parse(s);
        }
    }

    /// A tiny deterministic generator: fuzz-ish coverage without a dependency.
    #[test]
    fn fuzzish_random_text_never_panics_and_keeps_invariants() {
        let mut x: u64 = 0x9E37_79B9_7F4A_7C15;
        let mut next = || {
            x ^= x << 13;
            x ^= x >> 7;
            x ^= x << 17;
            x
        };
        let words = [
            "title.active",
            "clear",
            "radius",
            "shadow",
            "button.order",
            "button.side",
            "button.style",
            "=",
            "\n",
            " ",
            "#",
            "#ff00ff",
            "close",
            ",",
            "min",
            "left",
            "-1",
            "1e400",
            "NaN",
            "ü",
            "9999999999999",
            "title.height.touch",
            "grab.touch",
            "focus.ring",
            "circle",
            "\t",
            "\r",
        ];
        for _ in 0..3000 {
            let n = (next() % 40) as usize;
            let mut s = String::new();
            for _ in 0..n {
                s.push_str(words[(next() % words.len() as u64) as usize]);
            }
            let t = ChromeTheme::parse(&s);
            assert!(t.buttons.order().contains(&Btn::Close), "{s:?}");
            assert!(t.buttons.order().len() <= 4);
            assert!(t.radius_dp.is_finite() && (0.0..=24.0).contains(&t.radius_dp));
            assert!(t.shadow_dp.is_finite() && (0.0..=48.0).contains(&t.shadow_dp));
            assert!((0..=8).contains(&t.border_width));
            if let Some(g) = t.dp.grab_touch {
                assert!(g >= 24);
            }
            for c in [t.title_active, t.glyph, t.clear, t.shadow_color] {
                assert!(c.iter().all(|v| (0.0..=1.0).contains(v)));
            }
        }
    }
}
