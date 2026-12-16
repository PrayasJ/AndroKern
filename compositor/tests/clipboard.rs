// SPDX-License-Identifier: GPL-3.0-or-later
//! End to end on the host: a real Wayland client (wayland-client) over a socket pair against the compositor's `State`.
//! Guest copy reaches the Android sink; Android text becomes a compositor-owned selection a guest can read; loop
//! prevention, the sensitive hint, the size cap and unsupported types.

use std::cell::RefCell;
use std::io::{Read, Write};
use std::os::fd::OwnedFd;
use std::os::unix::net::UnixStream;
use std::rc::Rc;
use std::sync::atomic::AtomicUsize;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use androkern_compositor::clipboard::{GuestRead, MAX_BYTES};
use androkern_compositor::state::{new_client_state, State};
use smithay::reexports::wayland_server::Display;
use wayland_client::protocol::{
    wl_compositor, wl_data_device, wl_data_device_manager, wl_data_offer, wl_data_source,
    wl_registry, wl_seat, wl_surface,
};
use wayland_client::Proxy;
use wayland_client::{
    delegate_noop, event_created_child, Connection, Dispatch, EventQueue, QueueHandle,
};
use wayland_protocols::xdg::shell::client::{xdg_surface, xdg_toplevel, xdg_wm_base};

#[derive(Default)]
struct OfferData(Mutex<Vec<String>>);

#[derive(Default)]
struct App {
    compositor: Option<wl_compositor::WlCompositor>,
    wm: Option<xdg_wm_base::XdgWmBase>,
    seat: Option<wl_seat::WlSeat>,
    mgr: Option<wl_data_device_manager::WlDataDeviceManager>,
    /// What this client serves when the compositor asks (our own source).
    serve: Vec<u8>,
    cancelled: bool,
    selection: Option<wl_data_offer::WlDataOffer>,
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
                "wl_data_device_manager" => app.mgr = Some(reg.bind(name, 3, qh, ())),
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
impl Dispatch<wl_data_device::WlDataDevice, ()> for App {
    fn event(
        app: &mut Self,
        _: &wl_data_device::WlDataDevice,
        e: wl_data_device::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let wl_data_device::Event::Selection { id } = e {
            app.selection = id;
        }
    }
    event_created_child!(App, wl_data_device::WlDataDevice, [
        wl_data_device::EVT_DATA_OFFER_OPCODE => (wl_data_offer::WlDataOffer, OfferData::default()),
    ]);
}
impl Dispatch<wl_data_offer::WlDataOffer, OfferData> for App {
    fn event(
        _: &mut Self,
        _: &wl_data_offer::WlDataOffer,
        e: wl_data_offer::Event,
        d: &OfferData,
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let wl_data_offer::Event::Offer { mime_type } = e {
            d.0.lock().unwrap().push(mime_type);
        }
    }
}
impl Dispatch<wl_data_source::WlDataSource, ()> for App {
    fn event(
        app: &mut Self,
        _: &wl_data_source::WlDataSource,
        e: wl_data_source::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        match e {
            wl_data_source::Event::Send { fd, .. } => {
                let mut f = std::fs::File::from(fd);
                let _ = f.write_all(&app.serve);
            }
            wl_data_source::Event::Cancelled => app.cancelled = true,
            _ => {}
        }
    }
}
delegate_noop!(App: ignore wl_compositor::WlCompositor);
delegate_noop!(App: ignore wl_surface::WlSurface);
delegate_noop!(App: ignore xdg_toplevel::XdgToplevel);
delegate_noop!(App: ignore wl_seat::WlSeat);
delegate_noop!(App: ignore wl_data_device_manager::WlDataDeviceManager);

struct Rig {
    display: Display<State>,
    state: State,
    conn: Connection,
    queue: EventQueue<App>,
    app: App,
    sunk: Rc<RefCell<Vec<(String, bool)>>>,
    posted: Arc<Mutex<Vec<GuestRead>>>,
    dd: Option<wl_data_device::WlDataDevice>,
    _surface: Option<wl_surface::WlSurface>,
}

impl Rig {
    fn pump(&mut self) {
        for _ in 0..6 {
            let _ = self.conn.flush();
            self.display.dispatch_clients(&mut self.state).unwrap();
            self.state.clipboard_poll();
            self.display.flush_clients().unwrap();
            if let Some(g) = self.queue.prepare_read() {
                let _ = g.read();
            }
            self.queue.dispatch_pending(&mut self.app).unwrap();
        }
    }

    /// Waits for the reader thread's result (if one is expected) and applies it on the "compositor thread".
    fn settle(&mut self, expect_read: bool) {
        self.settle_n(usize::from(expect_read));
    }

    fn settle_n(&mut self, want: usize) {
        let mut seen = 0;
        let end = Instant::now() + Duration::from_secs(5);
        loop {
            self.pump();
            let reads: Vec<GuestRead> = std::mem::take(&mut *self.posted.lock().unwrap());
            seen += reads.len();
            for r in reads {
                self.state.clipboard_guest_read(r);
            }
            if seen >= want || Instant::now() > end {
                return;
            }
            std::thread::sleep(Duration::from_millis(5));
        }
    }

    /// The guest copies `data` offering `mimes`.
    fn guest_copy(&mut self, mimes: &[&str], data: &[u8]) {
        let qh = self.queue.handle();
        let src = self.app.mgr.clone().unwrap().create_data_source(&qh, ());
        for m in mimes {
            src.offer(m.to_string());
        }
        self.app.serve = data.to_vec();
        self.dd.as_ref().unwrap().set_selection(Some(&src), 1);
        self.pump();
    }

    /// The guest pastes: reads the offered selection in `mime`.
    fn guest_paste(&mut self, mime: &str) -> (Vec<String>, String) {
        self.pump();
        let offer = self.app.selection.clone().expect("a selection offer");
        let mimes = offer.data::<OfferData>().unwrap().0.lock().unwrap().clone();
        let mut fds = [0i32; 2];
        assert_eq!(unsafe { libc::pipe2(fds.as_mut_ptr(), libc::O_CLOEXEC) }, 0);
        use std::os::fd::FromRawFd;
        let (rd, wr) = unsafe { (OwnedFd::from_raw_fd(fds[0]), OwnedFd::from_raw_fd(fds[1])) };
        use std::os::fd::AsFd;
        offer.receive(mime.to_string(), wr.as_fd());
        drop(wr);
        self.pump();
        let mut s = String::new();
        std::fs::File::from(rd).read_to_string(&mut s).unwrap();
        (mimes, s)
    }
}

fn rig() -> Rig {
    let display: Display<State> = Display::new().unwrap();
    let dh = display.handle();
    let mut state = State::new(&dh, (1000, 800), 160, 60.0, None);
    let sunk = Rc::new(RefCell::new(Vec::new()));
    let s2 = sunk.clone();
    state.clipboard.sink = Some(Box::new(move |t, sens| {
        s2.borrow_mut().push((t.to_string(), sens))
    }));
    let posted = Arc::new(Mutex::new(Vec::new()));
    let p2 = posted.clone();
    state.clipboard.poster = Some(Arc::new(move |r| p2.lock().unwrap().push(r)));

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
    conn.display().get_registry(&qh, ());
    let mut r = Rig {
        display,
        state,
        conn: conn.clone(),
        queue,
        app: App::default(),
        sunk,
        posted,
        dd: None,
        _surface: None,
    };
    r.pump();
    let qh = r.queue.handle();
    let surface = r.app.compositor.clone().unwrap().create_surface(&qh, ());
    let xs = r.app.wm.clone().unwrap().get_xdg_surface(&surface, &qh, ());
    let _tl = xs.get_toplevel(&qh, ());
    surface.commit();
    r.pump();
    let dd = r
        .app
        .mgr
        .clone()
        .unwrap()
        .get_data_device(r.app.seat.as_ref().unwrap(), &qh, ());
    r.dd = Some(dd);
    r._surface = Some(surface);
    r.pump();
    r
}

#[test]
fn guest_copy_reaches_android_once_and_does_not_bounce() {
    let mut r = rig();
    r.guest_copy(
        &["text/plain;charset=utf-8", "text/html"],
        "héllo\nwörld".as_bytes(),
    );
    r.settle(true);
    assert_eq!(*r.sunk.borrow(), vec![("héllo\nwörld".to_string(), false)]);

    // The app mirrors it into Android's clipboard and reads it back on the next focus: not a change.
    r.state.clipboard_android_text("héllo\nwörld");
    r.pump();
    assert_eq!(r.sunk.borrow().len(), 1);
    assert!(
        !r.app.cancelled,
        "the guest's own selection was not replaced"
    );
}

#[test]
fn android_text_is_offered_and_served_to_the_guest() {
    let mut r = rig();
    r.state.clipboard_android_text("from android ✓");
    r.pump();
    assert!(r.sunk.borrow().is_empty(), "never sent back to Android");
    let (mimes, text) = r.guest_paste("text/plain;charset=utf-8");
    assert!(mimes.contains(&"text/plain;charset=utf-8".to_string()));
    assert!(mimes.contains(&"UTF8_STRING".to_string()));
    assert_eq!(text, "from android ✓");
    let (_, text) = r.guest_paste("UTF8_STRING");
    assert_eq!(text, "from android ✓");
}

#[test]
fn android_text_replaces_the_guests_selection_and_the_guest_can_copy_again() {
    let mut r = rig();
    r.guest_copy(&["text/plain"], b"one");
    r.settle(true);
    r.state.clipboard_android_text("two");
    r.pump();
    assert!(r.app.cancelled, "our offer replaced the guest's source");
    r.guest_copy(&["text/plain"], b"one");
    r.settle(true);
    let sunk: Vec<String> = r.sunk.borrow().iter().map(|x| x.0.clone()).collect();
    assert_eq!(sunk, ["one", "one"]);
}

#[test]
fn sensitive_hint_is_passed_on() {
    let mut r = rig();
    r.guest_copy(&["text/plain", "x-kde-passwordManagerHint"], b"s3cret");
    r.settle(true);
    assert_eq!(*r.sunk.borrow(), vec![("s3cret".to_string(), true)]);
}

#[test]
fn unsupported_types_and_oversized_values_are_not_shared() {
    let mut r = rig();
    r.guest_copy(&["text/html", "image/png"], b"<b>x</b>");
    r.settle(false);
    assert!(r.sunk.borrow().is_empty());

    let big = vec![b'x'; MAX_BYTES + 10];
    r.guest_copy(&["text/plain"], &big);
    r.settle(true);
    assert!(
        r.sunk.borrow().is_empty(),
        "over the cap: dropped, not truncated"
    );
    r.state.clipboard_android_text(&"y".repeat(MAX_BYTES + 1));
    r.pump();
    assert!(
        r.state.clipboard.core.current().is_none(),
        "oversized Android text ignored"
    );
}

#[test]
fn newer_copy_wins_over_a_slow_older_read() {
    let mut r = rig();
    r.guest_copy(&["text/plain"], b"first");
    r.guest_copy(&["text/plain"], b"second");
    r.settle_n(2);
    let sunk: Vec<String> = r.sunk.borrow().iter().map(|x| x.0.clone()).collect();
    assert_eq!(
        sunk,
        ["second"],
        "the stale read of the first copy is dropped"
    );
}

#[test]
fn guest_copying_the_same_text_again_reaches_android_again() {
    // Android's clip may have been auto-cleared (Android 13+) or replaced by another app in the meantime.
    let mut r = rig();
    r.guest_copy(&["text/plain"], b"same");
    r.settle(true);
    r.guest_copy(&["text/plain"], b"same");
    r.settle(true);
    let sunk: Vec<String> = r.sunk.borrow().iter().map(|x| x.0.clone()).collect();
    assert_eq!(sunk, ["same", "same"]);
}

#[test]
fn android_text_arriving_during_a_guest_read_wins() {
    let mut r = rig();
    r.guest_copy(&["text/plain"], b"guest");
    r.state.clipboard_android_text("android");
    r.settle(true);
    assert!(
        r.sunk.borrow().is_empty(),
        "the older guest copy is stale once Android's text replaced the selection"
    );
    assert_eq!(r.state.clipboard.core.current(), Some("android"));
}
