// SPDX-License-Identifier: GPL-3.0-or-later
//! Popup placement for the inner window manager: the xdg_positioner is resolved against the parent's real position on
//! the screen and the result kept inside the output (flip, slide, resize as the client allowed). Pure and host-tested;
//! `inner.rs` finds the parent, `render.rs` and the input code draw and pick at `draw_origin`.

use smithay::utils::{Logical, Point, Rectangle, Size};
use smithay::wayland::shell::xdg::PositionerState;

use crate::responsive::Rect;

/// The popup's window geometry, relative to its parent's window geometry origin, adjusted to fit `output` (logical,
/// screen coordinates) when the parent's geometry origin is at `parent_origin` on the screen.
pub fn constrain(
    positioner: PositionerState,
    output: Rect,
    parent_origin: (i32, i32),
) -> Rectangle<i32, Logical> {
    let target = Rectangle::new(
        Point::from((output.x - parent_origin.0, output.y - parent_origin.1)),
        Size::from((output.w.max(1), output.h.max(1))),
    );
    positioner.get_unconstrained_geometry(target)
}

/// Where the popup surface's own (0,0) is on the screen: `root_origin` is the screen position of the root's window
/// geometry origin, `offset` the popup geometry's location in the root's geometry space (what
/// `PopupManager::popups_for_surface` returns) and `popup_geo` the popup's own window geometry location.
pub fn draw_origin(
    root_origin: (f64, f64),
    offset: (i32, i32),
    popup_geo: (i32, i32),
) -> (f64, f64) {
    (
        root_origin.0 + (offset.0 - popup_geo.0) as f64,
        root_origin.1 + (offset.1 - popup_geo.1) as f64,
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use smithay::reexports::wayland_protocols::xdg::shell::server::xdg_positioner::{
        Anchor, ConstraintAdjustment as Adj, Gravity,
    };

    fn menu(anchor_at: (i32, i32), size: (i32, i32), adj: Adj) -> PositionerState {
        PositionerState {
            rect_size: size.into(),
            anchor_rect: Rectangle::new(anchor_at.into(), (1, 1).into()),
            anchor_edges: Anchor::BottomRight,
            gravity: Gravity::BottomRight,
            constraint_adjustment: adj,
            ..Default::default()
        }
    }

    const OUT: Rect = Rect {
        x: 0,
        y: 0,
        w: 1152,
        h: 736,
    };

    #[test]
    fn a_popup_of_a_full_screen_layer_opens_at_the_press() {
        // xfdesktop: parent is the background layer at (0,0), anchor rect at the press location
        let g = constrain(menu((320, 680), (180, 200), Adj::empty()), OUT, (0, 0));
        // unconstrained: the press is bottom-left of the menu after sliding; with no adjustment it stays at the anchor
        assert_eq!((g.loc.x, g.loc.y), (321, 681));
    }

    #[test]
    fn slide_and_flip_keep_menus_on_screen() {
        let slide = Adj::SlideX | Adj::SlideY;
        let g = constrain(menu((1100, 700), (180, 200), slide), OUT, (0, 0));
        assert!(
            g.loc.x + g.size.w <= 1152 && g.loc.y + g.size.h <= 736,
            "{g:?}"
        );
        assert!(g.loc.x >= 0 && g.loc.y >= 0);
        let g = constrain(
            menu((1100, 700), (180, 200), Adj::FlipX | Adj::FlipY),
            OUT,
            (0, 0),
        );
        assert!(
            g.loc.x + g.size.w <= 1152 && g.loc.y + g.size.h <= 736,
            "{g:?}"
        );
        assert!(
            g.loc.x < 1100 && g.loc.y < 700,
            "flipped to the other side of the anchor"
        );
    }

    #[test]
    fn the_parent_position_is_taken_into_account() {
        // a window at (400, 300): its popup anchored at (10, 10) in the window must be judged at screen (410, 310)
        let slide = Adj::SlideX | Adj::SlideY;
        let g = constrain(menu((10, 10), (180, 200), slide), OUT, (400, 300));
        assert_eq!((g.loc.x, g.loc.y), (11, 11));
        // near the screen's bottom right the same anchor needs a shift back
        let g = constrain(menu((700, 400), (180, 200), slide), OUT, (400, 300));
        assert!(
            400 + g.loc.x + g.size.w <= 1152 && 300 + g.loc.y + g.size.h <= 736,
            "{g:?}"
        );
    }

    #[test]
    fn draw_origin_adds_the_root_origin_and_removes_the_popup_geometry() {
        assert_eq!(draw_origin((100.0, 50.0), (30, 40), (0, 0)), (130.0, 90.0));
        // a popup with a 10 px shadow (geometry starts at 10,10) is drawn 10 px up and left
        assert_eq!(
            draw_origin((100.0, 50.0), (30, 40), (10, 10)),
            (120.0, 80.0)
        );
    }
}
