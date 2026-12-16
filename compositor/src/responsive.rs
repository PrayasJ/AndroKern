// SPDX-License-Identifier: GPL-3.0-or-later
//! The responsive engine: one pure function from what Android tells us (`Env`) and the previous answer to the layout
//! the window manager and the clients should use (`Layout`). No Wayland, no Android: everything is unit-tested.
//!
//! Units: `*_px` are physical pixels as Android reports them, `*_dp` are density-independent pixels (160 dpi = 1.0),
//! unsuffixed rectangles in [`Layout`] are compositor logical pixels (physical / scale).

/// Logical width the desktop never goes below: a phone in portrait must still fit a desktop-sized panel.
pub const MIN_LOGICAL_WIDTH: f64 = 360.0;
/// Size class boundaries in dp (Material window size classes).
pub const MEDIUM_FROM_DP: f64 = 600.0;
pub const EXPANDED_FROM_DP: f64 = 840.0;
/// A width must move this far past a boundary, back into the old class, before the class changes back.
pub const HYSTERESIS_DP: f64 = 20.0;

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub enum SizeClass {
    Compact,
    Medium,
    Expanded,
}

/// How the app window is placed by Android.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub enum WindowMode {
    #[default]
    Fullscreen,
    /// One half (or any share) of a split screen.
    SplitScreen,
    /// Android freeform window (desktop mode on tablets / Brave Ark).
    Freeform,
    PictureInPicture,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub enum Posture {
    #[default]
    Flat,
    /// Half-open with a horizontal hinge: top half content, bottom half controls.
    Tabletop,
    /// Half-open with a vertical hinge: two pages side by side.
    Book,
}

/// A fold hinge or separator in physical pixels, in window coordinates (`Rect` of the occluded strip).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct PxRect {
    pub x: i32,
    pub y: i32,
    pub w: i32,
    pub h: i32,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub struct InsetsPx {
    pub left: i32,
    pub top: i32,
    pub right: i32,
    pub bottom: i32,
}

/// Per-theme overrides of the chrome metrics, in dp (`None` keeps the built-in value). The responsive logic stays: the
/// touch / pointer class and the maximized shrink still decide which number applies.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub struct ChromeDp {
    pub title_touch: Option<i32>,
    pub title_pointer: Option<i32>,
    /// Percentage of the title bar height kept in a phone-style maximized window (built-in 90).
    pub maximized_pct: Option<i32>,
    pub grab_touch: Option<i32>,
    pub grab_pointer: Option<i32>,
    pub button_touch: Option<i32>,
    pub button_pointer: Option<i32>,
}

/// Everything the decision depends on.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Env {
    pub width_px: i32,
    pub height_px: i32,
    pub density_dpi: i32,
    /// `Surface.ROTATION_*` as 0..=3 (quarter turns, counter-clockwise).
    pub rotation: u8,
    /// System bars and cutouts.
    pub insets: InsetsPx,
    /// Height of the visible soft keyboard (0 when hidden), measured from the bottom of the window.
    pub ime_px: i32,
    pub mouse: bool,
    pub hw_keyboard: bool,
    pub window_mode: WindowMode,
    pub posture: Posture,
    pub hinge: Option<PxRect>,
    /// User override of the scale (Settings), applied before clamping.
    pub scale_override: Option<f64>,
    /// Theme overrides of the chrome metrics (Look Studio); default = none.
    pub chrome_dp: ChromeDp,
}

impl Default for Env {
    fn default() -> Self {
        Env {
            width_px: 1280,
            height_px: 800,
            density_dpi: 160,
            rotation: 0,
            insets: InsetsPx::default(),
            ime_px: 0,
            mouse: false,
            hw_keyboard: false,
            window_mode: WindowMode::Fullscreen,
            posture: Posture::Flat,
            hinge: None,
            scale_override: None,
            chrome_dp: ChromeDp::default(),
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum InputMode {
    Touch,
    Pointer,
}

/// How the inner window manager arranges toplevels.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum WmMode {
    /// One window at a time, filling the usable area (phones, split-screen panes).
    Maximized,
    /// Up to two windows side by side (or top/bottom at a hinge).
    Tiled,
    /// Free windows with move and resize.
    Floating,
}

/// Window chrome metrics in logical pixels (= dp at scale = dp-per-logical-px, see `Layout::scale`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Chrome {
    pub title_h: i32,
    /// Width of the resize border / handle (touch gets a fat one).
    pub border: i32,
    pub button: i32,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Rect {
    pub x: i32,
    pub y: i32,
    pub w: i32,
    pub h: i32,
}

impl Rect {
    pub const fn new(x: i32, y: i32, w: i32, h: i32) -> Self {
        Rect { x, y, w, h }
    }
    pub fn contains(&self, x: f64, y: f64) -> bool {
        x >= self.x as f64
            && y >= self.y as f64
            && x < (self.x + self.w) as f64
            && y < (self.y + self.h) as f64
    }
    pub fn right(&self) -> i32 {
        self.x + self.w
    }
    pub fn bottom(&self) -> i32 {
        self.y + self.h
    }
}

/// The result of `decide`.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Layout {
    /// Physical pixels per logical pixel, 1/120 steps.
    pub scale: f64,
    /// Logical output size.
    pub logical: (i32, i32),
    pub width_dp: f64,
    pub size_class: SizeClass,
    pub input: InputMode,
    pub wm: WmMode,
    /// Area available to windows (logical), after system insets and the keyboard.
    pub usable: Rect,
    /// The keyboard height in logical pixels (0 hidden); windows should keep the text cursor above it.
    pub ime: i32,
    pub chrome: Chrome,
    /// Fold hinge in logical pixels, when the window spans one and the device is half open.
    pub hinge: Option<Rect>,
    /// Splits the usable area in two panes along this hinge (tabletop: top/bottom, book: left/right).
    pub split: Option<Axis>,
    pub rotation: u8,
    pub window_mode: WindowMode,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Axis {
    /// Panes side by side (a vertical hinge).
    Horizontal,
    /// Panes stacked (a horizontal hinge).
    Vertical,
}

/// 1/120 steps, the granularity wp_fractional_scale uses.
pub fn snap_scale(s: f64) -> f64 {
    ((s.clamp(1.0, 4.0)) * 120.0).round() / 120.0
}

/// The scale for a density and a window width: density / 160, but never so large that the logical width drops below
/// `MIN_LOGICAL_WIDTH`, never below 1 (Wayland clients cannot render below 1x), snapped to 1/120.
pub fn scale_for(density_dpi: i32, width_px: i32, scale_override: Option<f64>) -> f64 {
    let by_density = match scale_override {
        Some(s) if s.is_finite() && s > 0.0 => s,
        _ if density_dpi > 0 => density_dpi as f64 / 160.0,
        _ => 1.0,
    };
    let cap = if width_px > 0 {
        (width_px as f64 / MIN_LOGICAL_WIDTH).max(1.0)
    } else {
        4.0
    };
    // Snap the cap down so the snapped scale cannot push the width below 360 again.
    let capped = by_density.min(((cap * 120.0).floor()) / 120.0);
    snap_scale(capped)
}

/// Size class from a width in dp, with hysteresis relative to the previous class.
pub fn size_class(width_dp: f64, prev: Option<SizeClass>) -> SizeClass {
    let plain = |w: f64| {
        if w >= EXPANDED_FROM_DP {
            SizeClass::Expanded
        } else if w >= MEDIUM_FROM_DP {
            SizeClass::Medium
        } else {
            SizeClass::Compact
        }
    };
    let Some(prev) = prev else {
        return plain(width_dp);
    };
    let fresh = plain(width_dp);
    if fresh >= prev {
        return fresh; // growing past a boundary switches at once
    }
    // Shrinking below a boundary needs HYSTERESIS_DP of margin: step down one class at a time while the width is
    // that far below the boundary of the class being left.
    let mut c = prev;
    if c == SizeClass::Expanded && width_dp < EXPANDED_FROM_DP - HYSTERESIS_DP {
        c = SizeClass::Medium;
    }
    if c == SizeClass::Medium && width_dp < MEDIUM_FROM_DP - HYSTERESIS_DP {
        c = SizeClass::Compact;
    }
    c
}

fn chrome_for(input: InputMode, wm: WmMode, window_mode: WindowMode, o: &ChromeDp) -> Chrome {
    // dp values; the caller converts them with the scale. Touch: 52 dp title bar (design: PhoneGestures 03) and 24 dp grab border; pointer 30 dp (design 02) and 6.
    // A phone-style maximized window keeps the bar (close/minimize live there) but slimmer than a floating one.
    let (mut title, border, button) = match input {
        InputMode::Touch => (
            o.title_touch.unwrap_or(52),
            o.grab_touch.unwrap_or(24),
            o.button_touch.unwrap_or(44),
        ),
        InputMode::Pointer => (
            o.title_pointer.unwrap_or(30),
            o.grab_pointer.unwrap_or(6),
            o.button_pointer.unwrap_or(28),
        ),
    };
    if wm == WmMode::Maximized {
        title = title * o.maximized_pct.unwrap_or(90) / 100;
    }
    if window_mode == WindowMode::PictureInPicture {
        return Chrome {
            title_h: 0,
            border: 0,
            button: 0,
        };
    }
    Chrome {
        title_h: title,
        border,
        button,
    }
}

fn wm_for(class: SizeClass, window_mode: WindowMode, posture: Posture) -> WmMode {
    let by_class = match class {
        SizeClass::Compact => WmMode::Maximized,
        SizeClass::Medium => WmMode::Tiled,
        SizeClass::Expanded => WmMode::Floating,
    };
    match (window_mode, posture) {
        (WindowMode::PictureInPicture, _) => WmMode::Maximized,
        // A half-open device presents two panes: tile them whatever the width says (unless there is no room).
        (_, Posture::Tabletop | Posture::Book) if by_class != WmMode::Maximized => WmMode::Tiled,
        // A split-screen pane is not a desktop: no free-floating windows in it.
        (WindowMode::SplitScreen, _) if by_class == WmMode::Floating => WmMode::Tiled,
        _ => by_class,
    }
}

fn to_logical(v: i32, scale: f64) -> i32 {
    (v as f64 / scale).round() as i32
}

/// The decision. `prev` is the layout this function returned last time (for hysteresis), if any.
pub fn decide(env: &Env, prev: Option<&Layout>) -> Layout {
    let width_px = env.width_px.max(1);
    let height_px = env.height_px.max(1);
    let scale = scale_for(env.density_dpi, width_px, env.scale_override);
    let logical = (
        to_logical(width_px, scale).max(1),
        to_logical(height_px, scale).max(1),
    );
    // dp of the window: physical / (density/160), independent of the user's scale override.
    let dp_per_px = if env.density_dpi > 0 {
        160.0 / env.density_dpi as f64
    } else {
        1.0
    };
    let width_dp = width_px as f64 * dp_per_px;
    let class = size_class(width_dp, prev.map(|p| p.size_class));
    let input = if env.mouse {
        InputMode::Pointer
    } else {
        InputMode::Touch
    };
    let hinge_active =
        matches!(env.posture, Posture::Tabletop | Posture::Book) && env.hinge.is_some();
    let wm = wm_for(
        class,
        env.window_mode,
        if hinge_active {
            env.posture
        } else {
            Posture::Flat
        },
    );
    let dp_to_logical = |dp: i32| {
        ((dp as f64 / scale) * (env.density_dpi.max(1) as f64 / 160.0))
            .round()
            .max(1.0) as i32
    };
    let base = chrome_for(input, wm, env.window_mode, &env.chrome_dp);
    let chrome = Chrome {
        title_h: if base.title_h == 0 {
            0
        } else {
            dp_to_logical(base.title_h)
        },
        border: if base.border == 0 {
            0
        } else {
            dp_to_logical(base.border)
        },
        button: if base.button == 0 {
            0
        } else {
            dp_to_logical(base.button)
        },
    };

    // The keyboard covers the bottom; it replaces the bottom system inset when it is taller (it already sits above it).
    let bottom_px = env.insets.bottom.max(env.ime_px.max(0));
    let left = to_logical(env.insets.left.max(0), scale);
    let top = to_logical(env.insets.top.max(0), scale);
    let right = to_logical(env.insets.right.max(0), scale);
    let bottom = to_logical(bottom_px, scale);
    let usable = Rect::new(
        left.min(logical.0 - 1),
        top.min(logical.1 - 1),
        (logical.0 - left - right).max(1),
        (logical.1 - top - bottom).max(1),
    );
    let hinge = if hinge_active {
        env.hinge.map(|h| {
            Rect::new(
                to_logical(h.x, scale),
                to_logical(h.y, scale),
                to_logical(h.w, scale).max(0),
                to_logical(h.h, scale).max(0),
            )
        })
    } else {
        None
    };
    let split = hinge.map(|_| match env.posture {
        Posture::Tabletop => Axis::Vertical,
        _ => Axis::Horizontal,
    });
    Layout {
        scale,
        logical,
        width_dp,
        size_class: class,
        input,
        wm,
        usable,
        ime: to_logical(env.ime_px.max(0), scale),
        chrome,
        hinge,
        split,
        rotation: env.rotation & 3,
        window_mode: env.window_mode,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn env(w: i32, h: i32, dpi: i32) -> Env {
        Env {
            width_px: w,
            height_px: h,
            density_dpi: dpi,
            ..Env::default()
        }
    }

    #[test]
    fn scale_table() {
        // (dpi, width_px, expected scale)
        for (dpi, w, want) in [
            (160, 1280, 1.0),
            (0, 1280, 1.0),
            (-4, 1280, 1.0),
            (420, 1080, 2.625),
            (320, 2880, 2.0),
            (440, 2880, 2.75),
            (640, 1080, 3.0), // 4.0 by density, capped so the logical width stays >= 360
            (640, 360, 1.0),  // already at the minimum
            (640, 200, 1.0),  // narrower than the minimum: scale never below 1
            (10_000, 8000, 4.0),
        ] {
            let got = scale_for(dpi, w, None);
            assert!(
                (got - want).abs() < 1.0 / 120.0 + 1e-9,
                "dpi {dpi} w {w}: {got} vs {want}"
            );
            assert!(((got * 120.0).round() - got * 120.0).abs() < 1e-9);
            if w >= 360 {
                assert!(
                    w as f64 / got >= 359.0,
                    "logical width {} at dpi {dpi}",
                    w as f64 / got
                );
            }
        }
    }

    #[test]
    fn scale_override_is_clamped_like_density() {
        assert_eq!(scale_for(420, 2880, Some(2.0)), 2.0);
        assert_eq!(scale_for(420, 2880, Some(0.2)), 1.0);
        assert_eq!(scale_for(420, 2880, Some(9.0)), 4.0);
        assert_eq!(
            scale_for(420, 2880, Some(f64::NAN)),
            scale_for(420, 2880, None)
        );
    }

    #[test]
    fn size_class_boundaries_and_hysteresis() {
        // (width dp, prev, expected)
        use SizeClass::*;
        for (w, prev, want) in [
            (359.0, None, Compact),
            (599.9, None, Compact),
            (600.0, None, Medium),
            (839.9, None, Medium),
            (840.0, None, Expanded),
            // growing switches immediately
            (600.0, Some(Compact), Medium),
            (840.0, Some(Medium), Expanded),
            (900.0, Some(Compact), Expanded),
            // shrinking holds for 20 dp
            (595.0, Some(Medium), Medium),
            (580.1, Some(Medium), Medium),
            (579.9, Some(Medium), Compact),
            (830.0, Some(Expanded), Expanded),
            (820.1, Some(Expanded), Expanded),
            (819.9, Some(Expanded), Medium),
            (500.0, Some(Expanded), Compact),
            // within the same class: unchanged
            (700.0, Some(Medium), Medium),
        ] {
            assert_eq!(size_class(w, prev), want, "{w} from {prev:?}");
        }
    }

    #[test]
    fn jittering_around_a_boundary_does_not_flap() {
        let mut prev: Option<Layout> = None;
        let mut flips = 0;
        let mut last = None;
        // A split-screen divider being dragged back and forth around 600 dp (density 320: 2 px per dp).
        for w_dp in [590, 598, 602, 596, 604, 592, 601, 585, 603] {
            let l = decide(&env(w_dp * 2, 1600, 320), prev.as_ref());
            if last.is_some() && last != Some(l.size_class) {
                flips += 1;
            }
            last = Some(l.size_class);
            prev = Some(l);
        }
        assert_eq!(flips, 1, "one change (up) and no flapping");
    }

    #[test]
    fn phone_portrait_and_landscape() {
        // 1080x2400 at 420 dpi: scale 2.625, width 411 dp -> compact, maximized
        let p = decide(&env(1080, 2400, 420), None);
        assert_eq!(p.size_class, SizeClass::Compact);
        assert_eq!(p.wm, WmMode::Maximized);
        assert!((p.scale - 2.625).abs() < 0.01);
        assert!(p.logical.0 >= 360);
        // Rotate: 2400 px = 914 dp -> expanded, floating
        let l = decide(
            &Env {
                rotation: 1,
                ..env(2400, 1080, 420)
            },
            Some(&p),
        );
        assert_eq!(l.size_class, SizeClass::Expanded);
        assert_eq!(l.wm, WmMode::Floating);
        assert_eq!(l.rotation, 1);
        assert_eq!(l.logical, (914, 411));
    }

    #[test]
    fn tablet_landscape_and_portrait() {
        // Brave Ark-like 2880x1840 at 320 dpi (scale 2): 1440 dp wide -> expanded; portrait 920 dp -> still expanded
        assert_eq!(decide(&env(2880, 1840, 320), None).wm, WmMode::Floating);
        let portrait = decide(&env(1840, 2880, 320), None);
        assert_eq!(portrait.size_class, SizeClass::Expanded);
        // The same tablet in a half split: 1440 px = 720 dp -> medium, tiled
        let half = decide(
            &Env {
                window_mode: WindowMode::SplitScreen,
                ..env(1440, 1840, 320)
            },
            None,
        );
        assert_eq!(half.size_class, SizeClass::Medium);
        assert_eq!(half.wm, WmMode::Tiled);
        // A one-third split: 960 px = 480 dp -> compact
        let third = decide(
            &Env {
                window_mode: WindowMode::SplitScreen,
                ..env(960, 1840, 320)
            },
            None,
        );
        assert_eq!(third.wm, WmMode::Maximized);
    }

    #[test]
    fn split_screen_never_floats() {
        let l = decide(
            &Env {
                window_mode: WindowMode::SplitScreen,
                ..env(2880, 1840, 320)
            },
            None,
        );
        assert_eq!(l.size_class, SizeClass::Expanded);
        assert_eq!(l.wm, WmMode::Tiled);
    }

    #[test]
    fn freeform_follows_the_class() {
        let l = decide(
            &Env {
                window_mode: WindowMode::Freeform,
                ..env(2000, 1200, 320)
            },
            None,
        );
        assert_eq!(l.wm, WmMode::Floating);
    }

    #[test]
    fn pip_is_maximized_without_chrome() {
        let l = decide(
            &Env {
                window_mode: WindowMode::PictureInPicture,
                ..env(1200, 700, 320)
            },
            None,
        );
        assert_eq!(l.wm, WmMode::Maximized);
        assert_eq!(l.chrome.title_h, 0);
    }

    #[test]
    fn ime_shrinks_the_usable_area_and_restores() {
        let base = env(1080, 2400, 420);
        let off = decide(&base, None);
        let on = decide(
            &Env {
                ime_px: 900,
                ..base
            },
            Some(&off),
        );
        assert_eq!(
            on.logical, off.logical,
            "the output does not resize for the keyboard"
        );
        assert_eq!(on.scale, off.scale);
        assert!(on.usable.h < off.usable.h);
        assert_eq!(on.usable.h, off.usable.h - on.ime);
        assert_eq!(on.ime, (900.0f64 / on.scale).round() as i32);
        assert_eq!(on.size_class, off.size_class);
        let back = decide(&base, Some(&on));
        assert_eq!(back, off);
    }

    #[test]
    fn ime_replaces_the_nav_bar_inset_rather_than_adding_to_it() {
        let e = Env {
            insets: InsetsPx {
                bottom: 120,
                top: 96,
                ..Default::default()
            },
            ime_px: 900,
            ..env(1080, 2400, 420)
        };
        let l = decide(&e, None);
        let no_ime = decide(&Env { ime_px: 0, ..e }, None);
        assert_eq!(l.usable.y, no_ime.usable.y);
        assert!(l.usable.h < no_ime.usable.h);
        assert_eq!(
            l.usable.bottom(),
            l.logical.1 - (900.0f64 / l.scale).round() as i32
        );
        // A short keyboard under the nav bar inset changes nothing
        let short = decide(&Env { ime_px: 100, ..e }, None);
        assert_eq!(short.usable, no_ime.usable);
    }

    #[test]
    fn insets_are_converted_and_never_make_the_area_empty() {
        let e = Env {
            insets: InsetsPx {
                left: 100,
                top: 100,
                right: 100,
                bottom: 100,
            },
            ..env(1000, 1000, 320)
        };
        let l = decide(&e, None);
        assert_eq!(l.usable, Rect::new(50, 50, 400, 400));
        let silly = Env {
            insets: InsetsPx {
                left: 9000,
                top: 9000,
                right: 9000,
                bottom: 9000,
            },
            ..env(1000, 1000, 320)
        };
        let l = decide(&silly, None);
        assert!(l.usable.w >= 1 && l.usable.h >= 1);
    }

    #[test]
    fn mouse_switches_chrome_to_compact() {
        let touch = decide(&env(2880, 1840, 320), None);
        let mouse = decide(
            &Env {
                mouse: true,
                ..env(2880, 1840, 320)
            },
            Some(&touch),
        );
        assert_eq!(touch.input, InputMode::Touch);
        assert_eq!(mouse.input, InputMode::Pointer);
        assert!(mouse.chrome.title_h < touch.chrome.title_h);
        assert!(mouse.chrome.border < touch.chrome.border);
        assert_eq!(
            mouse.wm, touch.wm,
            "input mode does not change the window mode"
        );
        // Touch targets are at least 36 dp (320 dpi: 2 px per dp).
        assert!(touch.chrome.title_h as f64 * touch.scale / 2.0 >= 36.0);
    }

    #[test]
    fn chrome_is_in_logical_pixels_and_follows_the_scale() {
        let a = decide(&env(2880, 1840, 320), None); // scale 2 = 2 px per dp: 52 dp title = 52 logical
        assert_eq!(a.chrome.title_h, 52);
        let b = decide(
            &Env {
                scale_override: Some(1.0),
                ..env(2880, 1840, 320)
            },
            None,
        );
        // The override changes the logical size; the chrome stays 52 dp = 104 physical px = 104 logical px at scale 1.
        assert_eq!(b.chrome.title_h, 104);
    }

    #[test]
    fn fold_postures() {
        let hinge = PxRect {
            x: 0,
            y: 1100,
            w: 2000,
            h: 40,
        };
        let flat = decide(&env(2000, 2200, 320), None);
        assert_eq!(flat.wm, WmMode::Floating);
        assert!(flat.hinge.is_none() && flat.split.is_none());

        let tabletop = decide(
            &Env {
                posture: Posture::Tabletop,
                hinge: Some(hinge),
                ..env(2000, 2200, 320)
            },
            Some(&flat),
        );
        assert_eq!(tabletop.wm, WmMode::Tiled);
        assert_eq!(tabletop.split, Some(Axis::Vertical));
        assert_eq!(tabletop.hinge, Some(Rect::new(0, 550, 1000, 20)));

        let book = decide(
            &Env {
                posture: Posture::Book,
                hinge: Some(PxRect {
                    x: 980,
                    y: 0,
                    w: 40,
                    h: 2200,
                }),
                ..env(2000, 2200, 320)
            },
            None,
        );
        assert_eq!(book.split, Some(Axis::Horizontal));

        // A half-open posture without a hinge rectangle is just flat.
        let nohinge = decide(
            &Env {
                posture: Posture::Tabletop,
                ..env(2000, 2200, 320)
            },
            None,
        );
        assert!(nohinge.split.is_none());
        assert_eq!(nohinge.wm, WmMode::Floating);

        // On a compact window the posture does not force tiling.
        let small = decide(
            &Env {
                posture: Posture::Book,
                hinge: Some(hinge),
                ..env(800, 1600, 320)
            },
            None,
        );
        assert_eq!(small.wm, WmMode::Maximized);
    }

    #[test]
    fn degenerate_environments_do_not_panic_or_produce_zero_sizes() {
        for (w, h, dpi) in [
            (0, 0, 0),
            (1, 1, 1),
            (-5, 100, 320),
            (100, 100, 100_000),
            (3, 4000, 160),
        ] {
            let l = decide(&env(w, h, dpi), None);
            assert!(l.logical.0 >= 1 && l.logical.1 >= 1);
            assert!(l.scale >= 1.0 && l.scale <= 4.0);
            assert!(l.usable.w >= 1 && l.usable.h >= 1);
        }
    }

    #[test]
    fn is_deterministic_and_idempotent_with_prev() {
        let e = env(2400, 1080, 420);
        let a = decide(&e, None);
        assert_eq!(decide(&e, None), a);
        assert_eq!(decide(&e, Some(&a)), a);
    }

    #[test]
    fn rotation_is_normalised() {
        assert_eq!(
            decide(
                &Env {
                    rotation: 7,
                    ..env(1000, 600, 160)
                },
                None
            )
            .rotation,
            3
        );
    }
}
