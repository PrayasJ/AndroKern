// SPDX-License-Identifier: GPL-3.0-or-later
//! The mouse cursor of the inner window manager: when it is shown, where a client's cursor image goes (hotspot) and
//! the built-in arrow used when the client names a cursor shape instead of giving an image. Pure, host-tested; the
//! drawing is in `render.rs`.

use crate::chrome::{Color, Quad};
use crate::responsive::{InputMode, Rect};

const OUTLINE: Color = [0.0, 0.0, 0.0, 1.0];
const FILL: Color = [1.0, 1.0, 1.0, 1.0];

/// The classic arrow, one cell per logical pixel. `X` outline, `.` fill. The tip (the hotspot) is the top-left cell.
const ARROW: [&str; 19] = [
    "X           ",
    "XX          ",
    "X.X         ",
    "X..X        ",
    "X...X       ",
    "X....X      ",
    "X.....X     ",
    "X......X    ",
    "X.......X   ",
    "X........X  ",
    "X.....XXXXX ",
    "X..X..X     ",
    "X.X X..X    ",
    "XX  X..X    ",
    "X    X..X   ",
    "     X..X   ",
    "      X..X  ",
    "      X..X  ",
    "       XX   ",
];

/// Size of the built-in arrow, logical px.
pub const ARROW_SIZE: (i32, i32) = (12, 19);

/// Whether a cursor is drawn at all: only while a pointer device is in use (a plain finger has no hover position) and
/// the client did not hide it.
pub fn visible(input: InputMode, hidden_by_client: bool) -> bool {
    input == InputMode::Pointer && !hidden_by_client
}

/// Top-left of the cursor image (logical) for a pointer position and the image's hotspot.
pub fn image_origin(pointer: (f64, f64), hotspot: (i32, i32)) -> (f64, f64) {
    (pointer.0 - hotspot.0 as f64, pointer.1 - hotspot.1 as f64)
}

/// The arrow as solid rectangles with its tip at `at`, back to front (outline first, then fill).
pub fn arrow_quads(at: (i32, i32)) -> Vec<Quad> {
    let mut outline = Vec::new();
    let mut fill = Vec::new();
    for (y, row) in ARROW.iter().enumerate() {
        let b = row.as_bytes();
        let mut x = 0;
        while x < b.len() {
            let c = b[x];
            if c != b'X' && c != b'.' {
                x += 1;
                continue;
            }
            let start = x;
            while x < b.len() && b[x] == c {
                x += 1;
            }
            let q = Quad {
                rect: Rect::new(at.0 + start as i32, at.1 + y as i32, (x - start) as i32, 1),
                color: if c == b'X' { OUTLINE } else { FILL },
            };
            if c == b'X' {
                outline.push(q)
            } else {
                fill.push(q)
            }
        }
    }
    outline.extend(fill);
    outline
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn shown_only_for_a_pointer_that_the_client_did_not_hide() {
        assert!(visible(InputMode::Pointer, false));
        assert!(!visible(InputMode::Pointer, true));
        assert!(!visible(InputMode::Touch, false));
    }

    #[test]
    fn the_hotspot_lands_on_the_pointer() {
        assert_eq!(image_origin((100.0, 50.5), (4, 6)), (96.0, 44.5));
        assert_eq!(image_origin((10.0, 10.0), (0, 0)), (10.0, 10.0));
    }

    #[test]
    fn the_arrow_tip_is_at_the_given_point_and_fits_its_box() {
        let q = arrow_quads((30, 40));
        assert!(!q.is_empty());
        let tip = q.iter().any(|q| q.rect.contains(30.0, 40.0));
        assert!(tip, "the tip cell is drawn");
        let b = Rect::new(30, 40, ARROW_SIZE.0, ARROW_SIZE.1);
        for q in &q {
            let r = q.rect;
            assert!(r.w > 0 && r.h > 0);
            assert!(r.x >= b.x && r.y >= b.y && r.right() <= b.right() && r.bottom() <= b.bottom());
        }
    }

    #[test]
    fn outline_is_drawn_behind_the_fill() {
        let q = arrow_quads((0, 0));
        let first_fill = q.iter().position(|q| q.color == FILL).unwrap();
        assert!(q[..first_fill].iter().all(|q| q.color == OUTLINE));
        assert!(q[first_fill..].iter().all(|q| q.color == FILL));
        // no overlap between quads of the same colour (stable damage, no double blending)
        for (i, a) in q.iter().enumerate() {
            for b in &q[i + 1..] {
                if a.color == b.color {
                    let sep = a.rect.right() <= b.rect.x
                        || b.rect.right() <= a.rect.x
                        || a.rect.bottom() <= b.rect.y
                        || b.rect.bottom() <= a.rect.y;
                    assert!(sep, "{:?} {:?}", a.rect, b.rect);
                }
            }
        }
    }
}
