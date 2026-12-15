// SPDX-License-Identifier: GPL-3.0-or-later
//! End to end on the host: a real Wayland client (wayland-client) talks to the compositor's `State` over a socket
//! pair. Covers zwp_text_input_v3 enter/leave, enable + commit publishing an `ImeState`, and the edits coming back
//! from the Android side as preedit / commit / delete events or Backspace key presses.

use std::cell::RefCell;
use std::os::unix::net::UnixStream;
use std::rc::Rc;
use std::sync::atomic::AtomicUsize;
use std::sync::Arc;

use androkern_compositor::ime::{Delete, Edit, ImeState, Preedit};
use androkern_compositor::state::{new_client_state, State};
use smithay::reexports::wayland_server::Display;
use wayland_client::protocol::{wl_compositor, wl_registry, wl_seat, wl_surface};
use wayland_client::{delegate_noop, Connection, Dispatch, EventQueue, QueueHandle};
use wayland_protocols::wp::text_input::zv3::client::{
    zwp_text_input_manager_v3::ZwpTextInputManagerV3,
    zwp_text_input_v3::{self, ZwpTextInputV3},
};
use wayland_protocols::xdg::shell::client::{xdg_surface, xdg_toplevel, xdg_wm_base};

#[derive(Debug, Clone, PartialEq)]
enum Ev {
    Enter,
    Leave,
    Preedit(Option<String>, i32, i32),
    Commit(String),
    Delete(u32, u32),
    Done(u32),
}

#[derive(Default)]
struct App {
    compositor: Option<wl_compositor::WlCompositor>,
    wm: Option<xdg_wm_base::XdgWmBase>,
    seat: Option<wl_seat::WlSeat>,
    manager: Option<ZwpTextInputManagerV3>,
    events: Vec<Ev>,
}

impl Dispatch<wl_registry::WlRegistry, ()> for App {
    fn event(
        app: &mut Self,
        reg: &wl_registry::WlRegistry,
        e: wl_registry::Event,
        _: &(),
        _: &Connection,
        qh: &QueueHandle<Self>,
    ) {
        if let wl_registry::Event::Global {
            name,
            interface,
            version,
        } = e
        {
            match interface.as_str() {
                "wl_compositor" => app.compositor = Some(reg.bind(name, version.min(4), qh, ())),
                "xdg_wm_base" => app.wm = Some(reg.bind(name, 1, qh, ())),
                "wl_seat" => app.seat = Some(reg.bind(name, version.min(7), qh, ())),
                "zwp_text_input_manager_v3" => app.manager = Some(reg.bind(name, 1, qh, ())),
                _ => {}
            }
        }
    }
}
impl Dispatch<xdg_surface::XdgSurface, ()> for App {
    fn event(
        _: &mut Self,
        s: &xdg_surface::XdgSurface,
        e: xdg_surface::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let xdg_surface::Event::Configure { serial } = e {
            s.ack_configure(serial);
        }
    }
}
impl Dispatch<ZwpTextInputV3, ()> for App {
    fn event(
        app: &mut Self,
        _: &ZwpTextInputV3,
        e: zwp_text_input_v3::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        use zwp_text_input_v3::Event as E;
        app.events.push(match e {
            E::Enter { .. } => Ev::Enter,
            E::Leave { .. } => Ev::Leave,
            E::PreeditString {
                text,
                cursor_begin,
                cursor_end,
            } => Ev::Preedit(text, cursor_begin, cursor_end),
            E::CommitString { text } => Ev::Commit(text.unwrap_or_default()),
            E::DeleteSurroundingText {
                before_length,
                after_length,
            } => Ev::Delete(before_length, after_length),
            E::Done { serial } => Ev::Done(serial),
            _ => return,
        });
    }
}
impl Dispatch<xdg_wm_base::XdgWmBase, ()> for App {
    fn event(
        _: &mut Self,
        wm: &xdg_wm_base::XdgWmBase,
        e: xdg_wm_base::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let xdg_wm_base::Event::Ping { serial } = e {
            wm.pong(serial);
        }
    }
}
delegate_noop!(App: ignore wl_compositor::WlCompositor);
delegate_noop!(App: ignore wl_surface::WlSurface);
delegate_noop!(App: ignore xdg_toplevel::XdgToplevel);
delegate_noop!(App: ignore wl_seat::WlSeat);
delegate_noop!(App: ignore ZwpTextInputManagerV3);

struct Rig {
    display: Display<State>,
    state: State,
    conn: Connection,
    queue: EventQueue<App>,
    app: App,
    states: Rc<RefCell<Vec<ImeState>>>,
    ti: Option<ZwpTextInputV3>,
    _surface: Option<wl_surface::WlSurface>,
}

impl Rig {
    fn ti(&self) -> &ZwpTextInputV3 {
        self.ti.as_ref().unwrap()
    }

    fn pump(&mut self) {
        for _ in 0..6 {
            let _ = self.conn.flush();
            self.display.dispatch_clients(&mut self.state).unwrap();
            self.display.flush_clients().unwrap();
            if let Some(g) = self.queue.prepare_read() {
                let _ = g.read();
            }
            self.queue.dispatch_pending(&mut self.app).unwrap();
        }
    }
}

fn rig() -> Rig {
    let display: Display<State> = Display::new().unwrap();
    let dh = display.handle();
    let mut state = State::new(&dh, (1000, 800), 160, 60.0, None);
    let states = Rc::new(RefCell::new(Vec::new()));
    let sink = states.clone();
    state.ime_sink = Some(Box::new(move |s| sink.borrow_mut().push(s)));

    let (server_end, client_end) = UnixStream::pair().unwrap();
    client_end.set_nonblocking(true).unwrap();
    dh.clone()
        .insert_client(
            server_end,
            new_client_state(Arc::new(AtomicUsize::new(0)), false),
        )
        .unwrap();
    let conn = Connection::from_socket(client_end).unwrap();
    let queue = conn.new_event_queue::<App>();
    let qh = queue.handle();
    let mut app = App::default();
    conn.display().get_registry(&qh, ());
    let mut pre = Rig {
        display,
        state,
        conn: conn.clone(),
        queue,
        app: App::default(),
        states,
        ti: None,
        _surface: None,
    };
    std::mem::swap(&mut pre.app, &mut app);
    pre.pump();
    let qh = pre.queue.handle();
    let comp = pre.app.compositor.clone().expect("wl_compositor");
    let wm = pre.app.wm.clone().expect("xdg_wm_base");
    let surface = comp.create_surface(&qh, ());
    let xs = wm.get_xdg_surface(&surface, &qh, ());
    let _tl = xs.get_toplevel(&qh, ());
    surface.commit();
    pre.pump();
    let seat = pre.app.seat.clone().expect("wl_seat");
    let ti = pre
        .app
        .manager
        .clone()
        .expect("text input manager")
        .get_text_input(&seat, &qh, ());
    pre._surface = Some(surface);
    pre.ti = Some(ti);
    pre.pump();
    pre
}

fn tap(r: &mut Rig) -> Vec<Ev> {
    std::mem::take(&mut r.app.events)
}

#[test]
fn focus_enters_and_enable_publishes_a_field_with_the_cursor_rect() {
    let mut r = rig();
    assert!(
        tap(&mut r).contains(&Ev::Enter),
        "enter follows keyboard focus"
    );
    assert!(r.states.borrow().is_empty(), "nothing enabled yet");

    r.ti().enable();
    r.ti().set_surrounding_text("héllo".into(), 6, 6);
    r.ti().set_content_type(
        zwp_text_input_v3::ContentHint::None,
        zwp_text_input_v3::ContentPurpose::Email,
    );
    r.ti().set_cursor_rectangle(10, 20, 2, 16);
    r.ti().commit();
    r.pump();
    let s = r.states.borrow().last().cloned().expect("published");
    assert!(s.active && !s.use_keys);
    assert_eq!(s.text, "héllo");
    assert_eq!((s.cursor, s.anchor), (6, 6));
    assert_eq!(s.purpose, 6, "email");
    assert_eq!((s.rect_px.2, s.rect_px.3), (2, 16));

    r.ti().disable();
    r.ti().commit();
    r.pump();
    assert!(!r.states.borrow().last().unwrap().active);
}

#[test]
fn edits_arrive_as_events_with_the_commit_serial() {
    let mut r = rig();
    tap(&mut r);
    r.ti().enable();
    r.ti().set_surrounding_text("ab".into(), 2, 2);
    r.ti().commit();
    r.pump();
    r.state.ime_edit(
        Edit {
            preedit: Some(Preedit {
                text: "wor".into(),
                begin: 3,
                end: 3,
            }),
            ..Edit::default()
        },
        1,
    );
    r.pump();
    assert_eq!(
        tap(&mut r),
        vec![Ev::Preedit(Some("wor".into()), 3, 3), Ev::Done(1)]
    );
    r.state.ime_edit(
        Edit {
            commit: Some("word".into()),
            preedit: Some(Preedit {
                text: String::new(),
                begin: 0,
                end: 0,
            }),
            delete: Some(Delete {
                before_bytes: 1,
                before_chars: 1,
                ..Delete::default()
            }),
        },
        2,
    );
    r.pump();
    assert_eq!(
        tap(&mut r),
        vec![
            Ev::Preedit(None, 0, 0),
            Ev::Commit("word".into()),
            Ev::Delete(1, 0),
            Ev::Done(1)
        ]
    );
}

#[test]
fn a_field_without_surrounding_text_gets_backspaces_not_a_protocol_delete() {
    let mut r = rig();
    tap(&mut r);
    r.ti().enable();
    r.ti().commit();
    r.pump();
    assert!(r.states.borrow().last().unwrap().use_keys);
    r.state.ime_edit(
        Edit {
            delete: Some(Delete {
                before_bytes: 1,
                before_chars: 1,
                ..Delete::default()
            }),
            ..Edit::default()
        },
        3,
    );
    r.pump();
    assert!(
        tap(&mut r).is_empty(),
        "no text-input event for a key-only edit"
    );
}

#[test]
fn edits_without_an_active_field_are_dropped() {
    let mut r = rig();
    tap(&mut r);
    r.state.ime_edit(
        Edit {
            commit: Some("x".into()),
            ..Edit::default()
        },
        1,
    );
    r.pump();
    assert!(tap(&mut r).is_empty());
}
