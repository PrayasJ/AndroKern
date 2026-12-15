// SPDX-License-Identifier: GPL-3.0-or-later
//! `zwp_text_input_v3` served to Wayland clients and bridged to the Android soft keyboard.
//!
//! The compositor plays the part of the "input method side" itself: when a client enables text input on the focused
//! surface, an [`ImeState`] goes to the Android side (which shows the keyboard and answers with an `InputConnection`);
//! edits coming back are turned into `preedit_string` / `commit_string` / `delete_surrounding_text` + `done`
//! (see [`crate::ime::plan`]). Text input focus follows keyboard focus.
//!
//! Limits: applications that run inside the nested `labwc` talk text-input to labwc, not to this compositor; the
//! bridge serves clients that connect here directly (the Phase 5 inner window manager, test clients).

use smithay::reexports::wayland_protocols::wp::text_input::zv3::server::zwp_text_input_manager_v3::{
    self, ZwpTextInputManagerV3,
};
use smithay::reexports::wayland_protocols::wp::text_input::zv3::server::zwp_text_input_v3::{
    self, ZwpTextInputV3,
};
use smithay::reexports::wayland_server::protocol::wl_surface::WlSurface;
use smithay::reexports::wayland_server::{
    Client, DataInit, Dispatch, DisplayHandle, GlobalDispatch, New, Resource,
};

use crate::ime::{plan, Edit, ImeState, TextInputModel, TiEvent};
use crate::state::State;

/// One client's `zwp_text_input_v3` object.
pub struct TiObj {
    pub res: ZwpTextInputV3,
    pub model: TextInputModel,
    /// The surface this object was told it entered.
    pub entered: Option<WlSurface>,
}

#[derive(Default)]
pub struct TextInputs {
    pub objs: Vec<TiObj>,
    /// What the Android side was last told.
    pub last: ImeState,
}

pub fn create_global(dh: &DisplayHandle) {
    dh.create_global::<State, ZwpTextInputManagerV3, _>(1, ());
}

impl State {
    /// Keyboard focus moved: objects of the new focus's client get `enter`, everyone else `leave`.
    pub fn text_input_focus(&mut self, focused: Option<&WlSurface>) {
        let focus_client = focused.and_then(|s| s.client().map(|c| c.id()));
        for o in &mut self.text_inputs.objs {
            let mine = match (&focus_client, o.res.client()) {
                (Some(f), Some(c)) => *f == c.id(),
                _ => false,
            };
            let target = if mine { focused.cloned() } else { None };
            if o.entered == target {
                continue;
            }
            if let Some(old) = o.entered.take() {
                if old.is_alive() {
                    o.res.leave(&old);
                }
            }
            o.model.reset();
            if let Some(s) = target {
                o.res.enter(&s);
                o.entered = Some(s);
            }
        }
        self.text_input_publish();
    }

    /// The enabled object on the focused surface, if any.
    fn active_text_input(&mut self) -> Option<&mut TiObj> {
        self.text_inputs
            .objs
            .iter_mut()
            .find(|o| o.entered.is_some() && o.model.current.enabled)
    }

    /// Tells the Android side when the focused field's state changed.
    pub fn text_input_publish(&mut self) {
        let scale = self.scale;
        let origin = self
            .text_inputs
            .objs
            .iter()
            .find(|o| o.entered.is_some() && o.model.current.enabled)
            .and_then(|o| o.entered.as_ref())
            .and_then(|s| self.windows.iter().find(|w| w.toplevel.wl_surface() == s))
            .map(|w| (w.rect.x, w.rect.y))
            .unwrap_or((0, 0));
        let state = self
            .text_inputs
            .objs
            .iter()
            .find(|o| o.entered.is_some() && o.model.current.enabled)
            .map(|o| ImeState::from_model(&o.model, origin, scale))
            .unwrap_or_default();
        if state != self.text_inputs.last {
            self.text_inputs.last = state.clone();
            if let Some(sink) = self.ime_sink.as_mut() {
                sink(state);
            }
        }
    }

    /// An edit from the Android `InputConnection`. Dropped when no field is active.
    pub fn ime_edit(&mut self, edit: Edit, time_ms: u32) {
        let Some(o) = self.active_text_input() else {
            return;
        };
        let p = plan(&edit, o.model.use_keys(), o.model.commits);
        for ev in &p.events {
            match ev {
                TiEvent::Preedit { text, begin, end } => {
                    o.res.preedit_string(text.clone(), *begin, *end)
                }
                TiEvent::Commit(t) => o.res.commit_string(Some(t.clone())),
                TiEvent::DeleteSurrounding { before, after } => {
                    o.res.delete_surrounding_text(*before, *after)
                }
                TiEvent::Done(serial) => o.res.done(*serial),
            }
        }
        for k in p.keys {
            self.key_event(k as i32, true, time_ms);
            self.key_event(k as i32, false, time_ms);
        }
        self.dirty = true;
    }
}

impl GlobalDispatch<ZwpTextInputManagerV3, ()> for State {
    fn bind(
        _: &mut State,
        _: &DisplayHandle,
        _: &Client,
        resource: New<ZwpTextInputManagerV3>,
        _: &(),
        data_init: &mut DataInit<'_, State>,
    ) {
        data_init.init(resource, ());
    }
}

impl Dispatch<ZwpTextInputManagerV3, ()> for State {
    fn request(
        state: &mut State,
        _client: &Client,
        _resource: &ZwpTextInputManagerV3,
        request: zwp_text_input_manager_v3::Request,
        _data: &(),
        _dh: &DisplayHandle,
        data_init: &mut DataInit<'_, State>,
    ) {
        if let zwp_text_input_manager_v3::Request::GetTextInput { id, .. } = request {
            let res = data_init.init(id, ());
            // A client created after the focus was set still has to get its `enter`.
            let focused = state.seat.get_keyboard().and_then(|k| k.current_focus());
            state.text_inputs.objs.push(TiObj {
                res,
                model: TextInputModel::default(),
                entered: None,
            });
            state.text_input_focus(focused.as_ref());
        }
    }
}

impl Dispatch<ZwpTextInputV3, ()> for State {
    fn request(
        state: &mut State,
        _client: &Client,
        resource: &ZwpTextInputV3,
        request: zwp_text_input_v3::Request,
        _data: &(),
        _dh: &DisplayHandle,
        _data_init: &mut DataInit<'_, State>,
    ) {
        use zwp_text_input_v3::Request as R;
        let Some(o) = state
            .text_inputs
            .objs
            .iter_mut()
            .find(|o| &o.res == resource)
        else {
            return;
        };
        match request {
            R::Enable => o.model.enable(),
            R::Disable => o.model.disable(),
            R::SetSurroundingText {
                text,
                cursor,
                anchor,
            } => o.model.set_surrounding(text, cursor, anchor),
            R::SetContentType { hint, purpose } => {
                o.model.set_content_type(hint.into(), purpose.into())
            }
            R::SetCursorRectangle {
                x,
                y,
                width,
                height,
            } => o.model.set_cursor_rect(x, y, width, height),
            R::Commit => {
                o.model.commit();
                state.text_input_publish();
            }
            _ => {}
        }
    }

    fn destroyed(
        state: &mut State,
        _client: smithay::reexports::wayland_server::backend::ClientId,
        resource: &ZwpTextInputV3,
        _data: &(),
    ) {
        state.text_inputs.objs.retain(|o| &o.res != resource);
        state.text_input_publish();
    }
}
