// SPDX-License-Identifier: GPL-3.0-or-later
//! Pure logic of the IME bridge (no Wayland, no JNI): the `zwp_text_input_v3` double-buffered state of one client
//! object, the snapshot the Android side needs to show and drive the soft keyboard, and the translation of an Android
//! `InputConnection` edit into protocol events (or key taps for fields that cannot take protocol edits).

/// Linux evdev codes used when an edit has to be sent as key presses.
pub const KEY_BACKSPACE: u32 = 14;
pub const KEY_DELETE: u32 = 111;

/// `zwp_text_input_v3` content purpose value of "terminal".
pub const PURPOSE_TERMINAL: u32 = 13;

/// What the client set since its last `commit`, and what is current. All offsets are UTF-8 byte offsets as in the
/// protocol.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Field {
    pub enabled: bool,
    /// Surrounding text, cursor and anchor (bytes). `None` until the client sends it after `enable`.
    pub surrounding: Option<(String, i32, i32)>,
    pub hint: u32,
    pub purpose: u32,
    /// Cursor rectangle in surface-local logical pixels: x, y, w, h.
    pub rect: (i32, i32, i32, i32),
}

/// One `zwp_text_input_v3` object: requests are collected in `pending` and applied by `commit`.
#[derive(Debug, Default)]
pub struct TextInputModel {
    pending: Field,
    pub current: Field,
    /// Number of `commit` requests so far: the `serial` of every `done` event.
    pub commits: u32,
}

impl TextInputModel {
    /// `enable` starts from clean state: everything the client set before is forgotten.
    pub fn enable(&mut self) {
        self.pending = Field {
            enabled: true,
            ..Field::default()
        };
    }

    pub fn disable(&mut self) {
        self.pending = Field::default();
    }

    pub fn set_surrounding(&mut self, text: String, cursor: i32, anchor: i32) {
        self.pending.surrounding = Some((text, cursor, anchor));
    }

    pub fn set_content_type(&mut self, hint: u32, purpose: u32) {
        self.pending.hint = hint;
        self.pending.purpose = purpose;
    }

    pub fn set_cursor_rect(&mut self, x: i32, y: i32, w: i32, h: i32) {
        self.pending.rect = (x, y, w, h);
    }

    /// Applies the pending state. Returns true when the current state changed.
    pub fn commit(&mut self) -> bool {
        self.commits = self.commits.wrapping_add(1);
        let changed = self.pending != self.current;
        self.current = self.pending.clone();
        changed
    }

    /// The object left the focused surface (or the surface went away): the client has to enable again.
    pub fn reset(&mut self) {
        self.pending = Field::default();
        self.current = Field::default();
    }

    /// True when protocol deletes are not usable and Backspace/Delete key presses are sent instead: terminals, and
    /// clients that never sent surrounding text.
    pub fn use_keys(&self) -> bool {
        self.current.purpose == PURPOSE_TERMINAL || self.current.surrounding.is_none()
    }
}

/// What the Android side is told whenever the focused text field changes.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct ImeState {
    pub active: bool,
    pub hint: u32,
    pub purpose: u32,
    pub text: String,
    pub cursor: i32,
    pub anchor: i32,
    /// Cursor rectangle in physical pixels of the output.
    pub rect_px: (i32, i32, i32, i32),
    pub use_keys: bool,
}

impl ImeState {
    /// `origin` is the focused window's position (logical pixels) and `scale` the output scale.
    pub fn from_model(m: &TextInputModel, origin: (i32, i32), scale: f64) -> ImeState {
        let f = &m.current;
        if !f.enabled {
            return ImeState::default();
        }
        let (text, cursor, anchor) = f.surrounding.clone().unwrap_or_default();
        let px = |v: i32| (v as f64 * scale).round() as i32;
        ImeState {
            active: true,
            hint: f.hint,
            purpose: f.purpose,
            text,
            cursor,
            anchor,
            rect_px: (
                px(f.rect.0 + origin.0),
                px(f.rect.1 + origin.1),
                px(f.rect.2),
                px(f.rect.3),
            ),
            use_keys: m.use_keys(),
        }
    }
}

/// An edit from the Android `InputConnection`, already batched into what one `done` carries.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Edit {
    pub commit: Option<String>,
    /// `Some` replaces the preedit; an empty text clears it. Offsets are bytes into the text.
    pub preedit: Option<Preedit>,
    pub delete: Option<Delete>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Preedit {
    pub text: String,
    pub begin: i32,
    pub end: i32,
}

/// Text to delete around the cursor, in bytes (protocol) and in characters (key taps).
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct Delete {
    pub before_bytes: u32,
    pub after_bytes: u32,
    pub before_chars: u32,
    pub after_chars: u32,
}

/// One event for the client's `zwp_text_input_v3`.
#[derive(Debug, Clone, PartialEq)]
pub enum TiEvent {
    Preedit {
        text: Option<String>,
        begin: i32,
        end: i32,
    },
    Commit(String),
    DeleteSurrounding {
        before: u32,
        after: u32,
    },
    Done(u32),
}

#[derive(Debug, Clone, PartialEq, Default)]
pub struct Plan {
    /// Evdev key presses (press and release each) to send to the keyboard focus first.
    pub keys: Vec<u32>,
    pub events: Vec<TiEvent>,
}

/// Cap on synthesized key presses so a bad edit cannot flood a client.
const MAX_KEYS: u32 = 64;

/// Turns an edit into key taps and/or protocol events. `use_keys` selects Backspace/Delete for deletions;
/// `serial` is the model's commit count.
pub fn plan(edit: &Edit, use_keys: bool, serial: u32) -> Plan {
    let mut p = Plan::default();
    let mut delete = edit.delete.filter(|d| d.before_bytes + d.after_bytes > 0);
    if use_keys {
        if let Some(d) = delete.take() {
            p.keys.extend(std::iter::repeat_n(
                KEY_BACKSPACE,
                d.before_chars.min(MAX_KEYS) as usize,
            ));
            p.keys.extend(std::iter::repeat_n(
                KEY_DELETE,
                d.after_chars.min(MAX_KEYS) as usize,
            ));
        }
    }
    // Protocol order inside one `done`: preedit (replacing the old one), delete, commit, new preedit. The spec sends
    // the events in the order preedit, commit, delete; the client applies them in the order above.
    if let Some(pe) = &edit.preedit {
        if pe.text.is_empty() {
            p.events.push(TiEvent::Preedit {
                text: None,
                begin: 0,
                end: 0,
            });
        } else {
            p.events.push(TiEvent::Preedit {
                text: Some(pe.text.clone()),
                begin: pe.begin,
                end: pe.end,
            });
        }
    }
    if let Some(c) = &edit.commit {
        if !c.is_empty() {
            p.events.push(TiEvent::Commit(c.clone()));
        }
    }
    if let Some(d) = delete {
        p.events.push(TiEvent::DeleteSurrounding {
            before: d.before_bytes,
            after: d.after_bytes,
        });
    }
    if !p.events.is_empty() {
        p.events.push(TiEvent::Done(serial));
    }
    p
}

#[cfg(test)]
mod tests {
    use super::*;

    fn field_with_surrounding() -> TextInputModel {
        let mut m = TextInputModel::default();
        m.enable();
        m.set_surrounding("hello".into(), 5, 5);
        m.set_content_type(0, 0);
        m.set_cursor_rect(10, 20, 2, 16);
        assert!(m.commit());
        m
    }

    #[test]
    fn requests_apply_only_on_commit() {
        let mut m = TextInputModel::default();
        m.enable();
        assert!(!m.current.enabled, "nothing happens before commit");
        assert!(m.commit());
        assert!(m.current.enabled);
        m.set_cursor_rect(1, 2, 3, 4);
        assert_eq!(m.current.rect, (0, 0, 0, 0));
        assert!(m.commit());
        assert_eq!(m.current.rect, (1, 2, 3, 4));
        assert!(!m.commit(), "same state: no change");
        assert_eq!(m.commits, 3, "every commit counts for the serial");
    }

    #[test]
    fn enable_resets_what_was_set_before_and_disable_clears() {
        let mut m = field_with_surrounding();
        m.enable();
        m.commit();
        assert!(m.current.surrounding.is_none());
        assert_eq!(m.current.rect, (0, 0, 0, 0));
        m.disable();
        assert!(m.commit());
        assert!(!m.current.enabled);
    }

    #[test]
    fn terminal_and_missing_surrounding_use_keys() {
        let m = field_with_surrounding();
        assert!(!m.use_keys());
        let mut t = TextInputModel::default();
        t.enable();
        t.set_surrounding("x".into(), 1, 1);
        t.set_content_type(0, PURPOSE_TERMINAL);
        t.commit();
        assert!(t.use_keys());
        let mut n = TextInputModel::default();
        n.enable();
        n.commit();
        assert!(
            n.use_keys(),
            "no surrounding text: cannot delete by protocol"
        );
    }

    #[test]
    fn snapshot_maps_the_cursor_rectangle_to_output_pixels() {
        let m = field_with_surrounding();
        let s = ImeState::from_model(&m, (100, 50), 2.0);
        assert!(s.active && !s.use_keys);
        assert_eq!(s.text, "hello");
        assert_eq!((s.cursor, s.anchor), (5, 5));
        assert_eq!(s.rect_px, (220, 140, 4, 32));
        assert_eq!(
            ImeState::from_model(&TextInputModel::default(), (0, 0), 1.0),
            ImeState::default()
        );
    }

    #[test]
    fn commit_and_preedit_become_one_done_with_the_serial() {
        let e = Edit {
            commit: Some("hi".into()),
            preedit: Some(Preedit {
                text: "wor".into(),
                begin: 3,
                end: 3,
            }),
            delete: None,
        };
        let p = plan(&e, false, 7);
        assert!(p.keys.is_empty());
        assert_eq!(
            p.events,
            vec![
                TiEvent::Preedit {
                    text: Some("wor".into()),
                    begin: 3,
                    end: 3
                },
                TiEvent::Commit("hi".into()),
                TiEvent::Done(7)
            ]
        );
    }

    #[test]
    fn empty_preedit_clears_and_empty_edit_sends_nothing() {
        let clear = Edit {
            preedit: Some(Preedit {
                text: String::new(),
                begin: 0,
                end: 0,
            }),
            ..Edit::default()
        };
        assert_eq!(
            plan(&clear, false, 1).events,
            vec![
                TiEvent::Preedit {
                    text: None,
                    begin: 0,
                    end: 0
                },
                TiEvent::Done(1)
            ]
        );
        assert_eq!(plan(&Edit::default(), false, 1), Plan::default());
        let zero_delete = Edit {
            delete: Some(Delete::default()),
            ..Edit::default()
        };
        assert_eq!(plan(&zero_delete, false, 1), Plan::default());
    }

    #[test]
    fn deletes_use_the_protocol_in_bytes() {
        let e = Edit {
            delete: Some(Delete {
                before_bytes: 3,
                after_bytes: 0,
                before_chars: 1,
                after_chars: 0,
            }),
            commit: Some("x".into()),
            ..Edit::default()
        };
        let p = plan(&e, false, 2);
        assert!(p.keys.is_empty());
        assert_eq!(
            p.events,
            vec![
                TiEvent::Commit("x".into()),
                TiEvent::DeleteSurrounding {
                    before: 3,
                    after: 0
                },
                TiEvent::Done(2)
            ]
        );
    }

    #[test]
    fn standalone_delete_in_a_terminal_becomes_backspaces_by_character() {
        let e = Edit {
            delete: Some(Delete {
                before_bytes: 6,
                after_bytes: 1,
                before_chars: 2,
                after_chars: 1,
            }),
            ..Edit::default()
        };
        let p = plan(&e, true, 9);
        assert_eq!(p.keys, vec![KEY_BACKSPACE, KEY_BACKSPACE, KEY_DELETE]);
        assert!(p.events.is_empty(), "no protocol event, no stray done");
    }

    #[test]
    fn key_deletes_come_before_a_replacement_commit() {
        let e = Edit {
            delete: Some(Delete {
                before_bytes: 1,
                before_chars: 1,
                ..Delete::default()
            }),
            commit: Some("é".into()),
            ..Edit::default()
        };
        let p = plan(&e, true, 4);
        assert_eq!(p.keys, vec![KEY_BACKSPACE]);
        assert_eq!(
            p.events,
            vec![TiEvent::Commit("é".into()), TiEvent::Done(4)]
        );
    }

    #[test]
    fn key_presses_are_capped() {
        let e = Edit {
            delete: Some(Delete {
                before_bytes: 10_000,
                before_chars: 10_000,
                ..Delete::default()
            }),
            ..Edit::default()
        };
        assert_eq!(plan(&e, true, 0).keys.len(), MAX_KEYS as usize);
    }
}
