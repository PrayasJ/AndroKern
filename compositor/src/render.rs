// SPDX-License-Identifier: GPL-3.0-or-later
//! Scene rendering: Smithay's `GlesRenderer` + `OutputDamageTracker`.
//!
//! The shm-to-texture path is `FramePath`. The default, `ShmUpload`, relies on Smithay importing `wl_shm` buffers with
//! the surface damage (it uploads only the damaged rectangles with `glTexSubImage2D`), which is the damage-only copy
//! the plan asks for. S4's AHardwareBuffer path would be a second `FramePath` that supplies its own textures.

use std::collections::{HashMap, HashSet};
use std::time::Duration;

use smithay::backend::egl::EGLSurface;
use smithay::backend::renderer::damage::OutputDamageTracker;
use smithay::backend::renderer::element::solid::{SolidColorBuffer, SolidColorRenderElement};
use smithay::backend::renderer::element::surface::{
    render_elements_from_surface_tree, WaylandSurfaceRenderElement,
};
use smithay::backend::renderer::element::utils::{CropRenderElement, RescaleRenderElement};
use smithay::backend::renderer::element::Kind;
use smithay::render_elements;
use smithay::utils::{Rectangle, Scale};
use smithay::wayland::shell::wlr_layer::Layer;

use crate::chrome::{self, Color, Quad};
use crate::inner::client_geometry;
use crate::pacing::{Clock, MonotonicClock};
use crate::responsive::Rect;
use smithay::backend::renderer::gles::GlesRenderer;
use smithay::backend::renderer::Bind;
use smithay::desktop::utils::{send_frames_surface_tree, take_presentation_feedback_surface_tree, OutputPresentationFeedback};
use smithay::desktop::PopupManager;
use smithay::output::Output;
use smithay::reexports::wayland_protocols::wp::presentation_time::server::wp_presentation_feedback::Kind as FeedbackKind;
use smithay::reexports::wayland_server::protocol::wl_surface::WlSurface;
use smithay::reexports::wayland_server::Resource;
use smithay::utils::{Transform, Monotonic, Physical, Point};
use smithay::wayland::compositor::with_states;
use smithay::wayland::presentation::Refresh;
use smithay::wayland::shell::xdg::SurfaceCachedState;

use crate::state::State;

/// Where client pixels come from. Today only the Smithay `wl_shm` import; see the module docs.
pub trait FramePath {
    fn name(&self) -> &'static str;
}

pub struct ShmUpload;

impl FramePath for ShmUpload {
    fn name(&self) -> &'static str {
        "wl_shm (Smithay, damage-only upload)"
    }
}

/// Key space of the cursor's solid quads (window chrome uses id*64, the switcher 0x1_0000_0000 and up).
const CURSOR_KEY: u64 = 0x2_0000_0000;

type Element = WaylandSurfaceRenderElement<GlesRenderer>;

render_elements! {
    /// What the inner window manager draws: client surfaces, scaled and clipped client windows, solid chrome quads.
    pub InnerElement<=GlesRenderer>;
    Surface=WaylandSurfaceRenderElement<GlesRenderer>,
    Win=CropRenderElement<RescaleRenderElement<WaylandSurfaceRenderElement<GlesRenderer>>>,
    Solid=SolidColorRenderElement,
}

pub struct SceneRenderer {
    pub gles: GlesRenderer,
    tracker: OutputDamageTracker,
    /// Never advertised to clients: mirrors the real output's mode and scale but is flipped, because an EGL window surface
    /// has its origin at the bottom left (the real output stays `Normal` so clients are not told to pre-rotate).
    flipped: Output,
    pub path: Box<dyn FramePath + Send>,
    /// Stable solid-colour buffers (ids must persist for damage tracking), keyed by (window, slot).
    solids: HashMap<u64, SolidColorBuffer>,
    used: HashSet<u64>,
}

fn window_geometry_offset(surface: &WlSurface) -> Point<i32, smithay::utils::Logical> {
    with_states(surface, |s| {
        s.cached_state
            .get::<SurfaceCachedState>()
            .current()
            .geometry
            .map(|g| g.loc)
            .unwrap_or_default()
    })
}

impl SceneRenderer {
    pub fn new(gles: GlesRenderer, output: &Output) -> Self {
        let flipped = Output::new(
            "androkern-render".into(),
            smithay::output::PhysicalProperties {
                size: (0, 0).into(),
                subpixel: smithay::output::Subpixel::Unknown,
                make: "AndroKern".into(),
                model: "render".into(),
            },
        );
        flipped.change_current_state(
            output.current_mode(),
            Some(Transform::Flipped180),
            Some(output.current_scale()),
            None,
        );
        Self {
            gles,
            tracker: OutputDamageTracker::from_output(&flipped),
            flipped,
            path: Box::new(ShmUpload),
            solids: HashMap::new(),
            used: HashSet::new(),
        }
    }

    /// Render elements, front to back: each window's popups, then the window itself, topmost window first.
    fn elements(&mut self, state: &State) -> Vec<Element> {
        let scale = state.scale;
        let mut out: Vec<Element> = Vec::new();
        for w in state.windows.iter().rev() {
            let surface = w.toplevel.wl_surface();
            let origin: Point<i32, smithay::utils::Logical> = (w.rect.x, w.rect.y).into();
            for (popup, off) in PopupManager::popups_for_surface(surface) {
                let loc = origin - window_geometry_offset(surface) + off - popup.geometry().loc;
                let phys: Point<i32, Physical> = loc.to_f64().to_physical_precise_round(scale);
                out.extend(render_elements_from_surface_tree(
                    &mut self.gles,
                    popup.wl_surface(),
                    phys,
                    scale,
                    1.0,
                    Kind::Unspecified,
                ));
            }
            let loc = origin - window_geometry_offset(surface);
            let phys: Point<i32, Physical> = loc.to_f64().to_physical_precise_round(scale);
            out.extend(render_elements_from_surface_tree(
                &mut self.gles,
                surface,
                phys,
                scale,
                1.0,
                Kind::Unspecified,
            ));
        }
        out
    }

    fn draw<E: smithay::backend::renderer::element::RenderElement<GlesRenderer>>(
        &mut self,
        target: &mut EGLSurface,
        age: usize,
        elements: &[E],
        clear: Color,
    ) -> Result<Option<Vec<Rectangle<i32, Physical>>>, String> {
        let mut fb = self.gles.bind(target).map_err(|e| format!("bind: {e}"))?;
        let res = self
            .tracker
            .render_output(&mut self.gles, &mut fb, age, elements, clear)
            .map_err(|e| format!("render: {e:?}"))?;
        Ok(res.damage.cloned())
    }

    fn solid(&mut self, key: u64, r: Rect, color: Color, scale: f64) -> SolidColorRenderElement {
        self.used.insert(key);
        // The GL blend is premultiplied: translucent theme colours (hover, shadow, snap overlay) need rgb * alpha.
        let color = [
            color[0] * color[3],
            color[1] * color[3],
            color[2] * color[3],
            color[3],
        ];
        let buf = self
            .solids
            .entry(key)
            .or_insert_with(|| SolidColorBuffer::new((r.w.max(1), r.h.max(1)), color));
        buf.update((r.w.max(1), r.h.max(1)), color);
        let loc: Point<i32, Physical> =
            Point::<f64, smithay::utils::Logical>::from((r.x as f64, r.y as f64))
                .to_physical_precise_round(scale);
        SolidColorRenderElement::from_buffer(buf, loc, scale, 1.0, Kind::Unspecified)
    }

    fn quads(&mut self, out: &mut Vec<InnerElement>, base: u64, quads: Vec<Quad>, scale: f64) {
        // Front to back: later quads (glyphs) first.
        for (i, q) in quads.into_iter().enumerate().rev() {
            out.push(self.solid(base + i as u64, q.rect, q.color, scale).into());
        }
    }

    /// A window's surface tree scaled by `fit_scale` about `anchor` (logical) and clipped to `clip` (logical).
    #[allow(clippy::too_many_arguments)]
    fn window_surface(
        &mut self,
        out: &mut Vec<InnerElement>,
        surface: &WlSurface,
        origin: Point<f64, smithay::utils::Logical>,
        anchor: Point<f64, smithay::utils::Logical>,
        fit_scale: f64,
        clip: Rect,
        scale: f64,
    ) {
        let loc: Point<i32, Physical> = origin.to_physical_precise_round(scale);
        let anchor_px: Point<i32, Physical> = anchor.to_physical_precise_round(scale);
        let clip_px: Rectangle<i32, Physical> = Rectangle::new(
            Point::<f64, smithay::utils::Logical>::from((clip.x as f64, clip.y as f64))
                .to_physical_precise_round(scale),
            smithay::utils::Size::<i32, smithay::utils::Logical>::from((clip.w, clip.h))
                .to_physical_precise_round(scale),
        );
        let elems: Vec<WaylandSurfaceRenderElement<GlesRenderer>> =
            render_elements_from_surface_tree(
                &mut self.gles,
                surface,
                loc,
                scale,
                1.0,
                Kind::Unspecified,
            );
        for e in elems {
            let r = RescaleRenderElement::from_element(e, anchor_px, Scale::from(fit_scale));
            if let Some(c) = CropRenderElement::from_element(r, scale, clip_px) {
                out.push(c.into());
            }
        }
    }

    fn layers_front_to_back(
        &mut self,
        out: &mut Vec<InnerElement>,
        state: &State,
        layers: &[Layer],
        scale: f64,
    ) {
        for l in layers {
            for (ls, g) in state.layers_on(*l).into_iter().rev() {
                let origin: Point<f64, smithay::utils::Logical> = (g.x as f64, g.y as f64).into();
                let phys: Point<i32, Physical> = origin.to_physical_precise_round(scale);
                out.extend(render_elements_from_surface_tree::<_, InnerElement>(
                    &mut self.gles,
                    ls.wl_surface(),
                    phys,
                    scale,
                    1.0,
                    Kind::Unspecified,
                ));
            }
        }
    }

    /// The mouse cursor, in front of everything: the client's cursor surface at its hotspot, or the built-in arrow.
    fn cursor_elements(
        &mut self,
        out: &mut Vec<InnerElement>,
        state: &State,
        input: crate::responsive::InputMode,
        scale: f64,
    ) {
        use smithay::input::pointer::{CursorImageAttributes, CursorImageStatus};
        let hidden = matches!(state.cursor, CursorImageStatus::Hidden);
        if !crate::cursor::visible(input, hidden) {
            return;
        }
        let at = (state.inner.pointer.x, state.inner.pointer.y);
        if let CursorImageStatus::Surface(s) = &state.cursor {
            if s.is_alive() {
                let hot = with_states(s, |d| {
                    d.data_map
                        .get::<std::sync::Mutex<CursorImageAttributes>>()
                        .and_then(|m| m.lock().ok().map(|a| (a.hotspot.x, a.hotspot.y)))
                        .unwrap_or((0, 0))
                });
                let o = crate::cursor::image_origin(at, hot);
                let phys: Point<i32, Physical> =
                    Point::<f64, smithay::utils::Logical>::from(o).to_physical_precise_round(scale);
                let before = out.len();
                out.extend(render_elements_from_surface_tree::<_, InnerElement>(
                    &mut self.gles,
                    s,
                    phys,
                    scale,
                    1.0,
                    Kind::Cursor,
                ));
                if out.len() > before {
                    return;
                }
            }
        }
        let tip = (at.0.round() as i32, at.1.round() as i32);
        self.quads(out, CURSOR_KEY, crate::cursor::arrow_quads(tip), scale);
    }

    /// The demo scene of `nativeChromePreview`: a snap overlay over an active window over an inactive one, built from
    /// the same chrome code as real windows. Drawn behind real windows and in front of the bottom layers.
    fn preview_elements(
        &mut self,
        out: &mut Vec<InnerElement>,
        state: &State,
        th: &crate::chrome_theme::ChromeTheme,
        real: &crate::responsive::Layout,
        scale: f64,
    ) {
        let sc = chrome::preview_scene(real);
        let cx = chrome::ChromeCtx {
            wm: &state.inner.wm,
            layout: &sc.layout,
            theme: th,
            floating: true,
            pointer: None,
        };
        let snap = chrome::snap_preview_quads(sc.snap, th.snap_preview);
        self.quads(
            out,
            (chrome::PREVIEW_IDS.1 + 1) * chrome::KEYS_PER_WINDOW,
            snap,
            scale,
        );
        for (p, accent) in [
            (sc.front, [0.24, 0.86, 0.59, 1.0]),
            (sc.back, [0.30, 0.55, 0.95, 1.0]),
        ] {
            let base = p.id * chrome::KEYS_PER_WINDOW;
            let quads = chrome::preview_window(&cx, &p, accent);
            self.quads(out, base, quads, scale);
            let shadow = chrome::window_shadow(&sc.layout, &p, th);
            self.quads(out, base + chrome::SHADOW_KEY, shadow, scale);
        }
    }

    /// Everything of the inner window manager, front to back: overlay and top layers, the task switcher, windows with
    /// their chrome, bottom and background layers.
    fn inner_elements(&mut self, state: &mut State) -> Vec<InnerElement> {
        self.used.clear();
        let scale = state.scale;
        let now = MonotonicClock.now_ns();
        let mut out: Vec<InnerElement> = Vec::new();
        let layout = *state.inner.wm.layout();
        let theme = state.chrome;
        self.cursor_elements(&mut out, state, layout.input, scale);
        // Popups are above everything but the cursor, whatever they belong to.
        for (s, loc) in state.all_popups(now) {
            let phys: Point<i32, Physical> = loc.to_physical_precise_round(scale);
            out.extend(render_elements_from_surface_tree::<_, InnerElement>(
                &mut self.gles,
                &s,
                phys,
                scale,
                1.0,
                Kind::Unspecified,
            ));
        }
        self.layers_front_to_back(&mut out, state, &[Layer::Overlay, Layer::Top], scale);
        let places = state.inner.wm.place();

        if state.inner.switcher {
            let cards = state.switcher_rects();
            let focused = state.inner.wm.focused();
            for (id, r) in cards.iter().rev() {
                let Some(w) = state.windows.iter().find(|w| w.id == *id) else {
                    continue;
                };
                let surface = w.toplevel.wl_surface().clone();
                let accent = chrome::accent_for(&crate::inner::app_id_of(&surface));
                let b = layout.chrome.button.max(24).min(r.w / 2);
                let stripe = (b / 4).max(4);
                let key = 0x1_0000_0000 + id * 64;
                let close = Rect::new(r.right() - b, r.y, b, b);
                let mut quads = vec![Quad {
                    rect: close,
                    color: theme.close_bg,
                }];
                quads.extend(chrome::close_glyph_c(close, theme.close_fg));
                quads.push(Quad {
                    rect: Rect::new(r.x, r.y, r.w - b, stripe),
                    color: accent,
                });
                self.quads(&mut out, key, quads, scale);
                // live thumbnail, scaled to fit under the stripe
                let inner = Rect::new(r.x, r.y + stripe.max(b), r.w, (r.h - stripe.max(b)).max(1));
                let (geo, client) = client_geometry(&surface);
                let s = (inner.w as f64 / client.0 as f64)
                    .min(inner.h as f64 / client.1 as f64)
                    .min(1.0);
                let (tw, th) = (
                    (client.0 as f64 * s).round() as i32,
                    (client.1 as f64 * s).round() as i32,
                );
                let anchor: Point<f64, smithay::utils::Logical> = (
                    (inner.x + (inner.w - tw) / 2) as f64,
                    (inner.y + (inner.h - th) / 2) as f64,
                )
                    .into();
                let origin = anchor
                    - Point::<f64, smithay::utils::Logical>::from((geo.x as f64, geo.y as f64));
                self.window_surface(
                    &mut out,
                    &surface,
                    origin,
                    anchor,
                    s,
                    Rect::new(anchor.x as i32, anchor.y as i32, tw.max(1), th.max(1)),
                    scale,
                );
                let bg = if Some(*id) == focused {
                    theme.card_active
                } else {
                    theme.card
                };
                out.push(self.solid(key + 40, *r, bg, scale).into());
            }
            out.push(
                self.solid(0x1_0000_0000 - 1, layout.usable, theme.scrim, scale)
                    .into(),
            );
        }

        for p in places.iter().rev().filter(|p| p.visible) {
            let Some(v) = state.visual_of(p.id, p, now) else {
                continue;
            };
            let Some(w) = state.windows.iter().find(|w| w.id == p.id) else {
                continue;
            };
            let surface = w.toplevel.wl_surface().clone();
            let accent = chrome::accent_for(&crate::inner::app_id_of(&surface));
            let origin = State::origin_of(&v);
            let anchor = State::anchor_of(&v);
            self.window_surface(
                &mut out,
                &surface,
                origin,
                anchor,
                v.fit.scale,
                v.content,
                scale,
            );
            // chrome follows the displayed frame (the old one while a synced resize is pending)
            let shown = crate::wm::Placement {
                frame: v.frame,
                ..*p
            };
            let cx = chrome::ChromeCtx {
                wm: &state.inner.wm,
                layout: &layout,
                theme: &theme,
                floating: layout.wm == crate::responsive::WmMode::Floating,
                pointer: (layout.input == crate::responsive::InputMode::Pointer)
                    .then_some((state.inner.pointer.x, state.inner.pointer.y)),
            };
            let quads = chrome::window_chrome_ctx(&cx, &shown, accent);
            let base = p.id * chrome::KEYS_PER_WINDOW;
            self.quads(&mut out, base, quads, scale);
            let shadow = chrome::window_shadow(&layout, &shown, &theme);
            self.quads(&mut out, base + chrome::SHADOW_KEY, shadow, scale);
        }
        if state.chrome_preview && state.windows.len() <= 1 {
            self.preview_elements(&mut out, state, &theme, &layout, scale);
        }
        self.layers_front_to_back(&mut out, state, &[Layer::Bottom, Layer::Background], scale);
        let used = std::mem::take(&mut self.used);
        self.solids.retain(|k, _| used.contains(k));
        self.used = used;
        out
    }

    /// Draws one frame into `target`, swaps, then sends frame callbacks and presentation feedback.
    /// `vsync_ns` is the Choreographer timestamp (CLOCK_MONOTONIC) of the frame being produced.
    pub fn render_frame(
        &mut self,
        state: &mut State,
        target: &mut EGLSurface,
        vsync_ns: u64,
    ) -> Result<(), String> {
        let (mode, scale) = (state.output.current_mode(), state.output.current_scale());
        if self.flipped.current_mode() != mode
            || self.flipped.current_scale().fractional_scale() != scale.fractional_scale()
        {
            self.flipped
                .change_current_state(mode, Some(Transform::Flipped180), Some(scale), None);
        }
        let age = target.buffer_age().unwrap_or(0).max(0) as usize;
        let damage = if state.inner.active {
            let elements = self.inner_elements(state);
            let clear = state.chrome.clear;
            self.draw(target, age, &elements, clear)?
        } else {
            let elements = self.elements(state);
            self.draw(target, age, &elements, crate::chrome_theme::CLEAR)?
        };
        match damage {
            Some(mut d) if !d.is_empty() => target.swap_buffers(Some(&mut d)),
            _ => target.swap_buffers(None),
        }
        .map_err(|e| format!("swap: {e}"))?;

        let output = state.output.clone();
        let time = Duration::from_nanos(vsync_ns);
        let refresh = output
            .current_mode()
            .filter(|m| m.refresh > 0)
            .map(|m| Refresh::fixed(Duration::from_nanos(1_000_000_000_000 / m.refresh as u64)))
            .unwrap_or(Refresh::Unknown);
        let mut feedback = OutputPresentationFeedback::new(&output);
        let surfaces: Vec<WlSurface> = state
            .windows
            .iter()
            .flat_map(|w| {
                let s = w.toplevel.wl_surface().clone();
                let popups = PopupManager::popups_for_surface(&s)
                    .map(|(p, _)| p.wl_surface().clone())
                    .collect::<Vec<_>>();
                std::iter::once(s).chain(popups)
            })
            .collect();
        let mut surfaces = surfaces;
        if state.inner.active {
            surfaces.extend(state.inner_layer_surfaces());
            #[cfg(feature = "xwayland")]
            surfaces.extend(state.xwl_popup_surfaces());
            if let smithay::input::pointer::CursorImageStatus::Surface(c) = &state.cursor {
                surfaces.push(c.clone());
            }
        }
        for s in &surfaces {
            take_presentation_feedback_surface_tree(
                s,
                &mut feedback,
                |_, _| Some(output.clone()),
                |_, _| FeedbackKind::Vsync,
            );
            send_frames_surface_tree(s, &output, time, Some(Duration::ZERO), |_, _| {
                Some(output.clone())
            });
        }
        feedback.presented::<_, Monotonic>(time, refresh, 0, FeedbackKind::Vsync);
        Ok(())
    }
}
