// SPDX-License-Identifier: GPL-3.0-or-later
//! Scene rendering: Smithay's `GlesRenderer` + `OutputDamageTracker`.
//!
//! The shm-to-texture path is `FramePath`. The default, `ShmUpload`, relies on Smithay importing `wl_shm` buffers with
//! the surface damage (it uploads only the damaged rectangles with `glTexSubImage2D`), which is the damage-only copy
//! the plan asks for. S4's AHardwareBuffer path would be a second `FramePath` that supplies its own textures.

use std::time::Duration;

use smithay::backend::egl::EGLSurface;
use smithay::backend::renderer::damage::OutputDamageTracker;
use smithay::backend::renderer::element::surface::{render_elements_from_surface_tree, WaylandSurfaceRenderElement};
use smithay::backend::renderer::element::Kind;
use smithay::backend::renderer::gles::GlesRenderer;
use smithay::backend::renderer::Bind;
use smithay::desktop::utils::{send_frames_surface_tree, take_presentation_feedback_surface_tree, OutputPresentationFeedback};
use smithay::desktop::PopupManager;
use smithay::output::Output;
use smithay::reexports::wayland_protocols::wp::presentation_time::server::wp_presentation_feedback::Kind as FeedbackKind;
use smithay::reexports::wayland_server::protocol::wl_surface::WlSurface;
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

type Element = WaylandSurfaceRenderElement<GlesRenderer>;

/// Background behind the windows.
const CLEAR: [f32; 4] = [0.055, 0.063, 0.086, 1.0];

pub struct SceneRenderer {
    pub gles: GlesRenderer,
    tracker: OutputDamageTracker,
    /// Never advertised to clients: mirrors the real output's mode and scale but is flipped, because an EGL window surface
    /// has its origin at the bottom left (the real output stays `Normal` so clients are not told to pre-rotate).
    flipped: Output,
    pub path: Box<dyn FramePath + Send>,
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

    /// Draws one frame into `target`, swaps, then sends frame callbacks and presentation feedback.
    /// `vsync_ns` is the Choreographer timestamp (CLOCK_MONOTONIC) of the frame being produced.
    pub fn render_frame(
        &mut self,
        state: &mut State,
        target: &mut EGLSurface,
        vsync_ns: u64,
    ) -> Result<(), String> {
        let elements = self.elements(state);
        let (mode, scale) = (state.output.current_mode(), state.output.current_scale());
        if self.flipped.current_mode() != mode
            || self.flipped.current_scale().fractional_scale() != scale.fractional_scale()
        {
            self.flipped
                .change_current_state(mode, Some(Transform::Flipped180), Some(scale), None);
        }
        let age = target.buffer_age().unwrap_or(0).max(0) as usize;
        let damage = {
            let mut fb = self.gles.bind(target).map_err(|e| format!("bind: {e}"))?;
            let res = self
                .tracker
                .render_output(&mut self.gles, &mut fb, age, &elements, CLEAR)
                .map_err(|e| format!("render: {e:?}"))?;
            res.damage.cloned()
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
