// SPDX-License-Identifier: GPL-3.0-or-later
//! Clipboard sharing between the Android clipboard and the guest desktop (Phase 6), text first.
//!
//! Two layers:
//! * Pure logic (`pick_mime`, `decode_text`, `ClipboardCore`, `read_capped`): MIME negotiation, the size cap, loop
//!   prevention and change tracking. Host-unit-tested, no Wayland or JNI types.
//! * The Wayland glue (`impl State`): reads a guest client's selection into text (data_device, primary selection and
//!   data-control all arrive through `SelectionHandler::new_selection`) and serves Android's text back as a
//!   compositor-owned selection.
//!
//! Privacy rules: the guest never reads Android's clipboard (the app pushes text in, and only while the desktop has
//! window focus, see `ClipboardBridge.kt`); nothing here logs clipboard contents, only sizes and MIME types.
//!
//! Xwayland / X11 selections plug in through `Origin::X11`: a future X11 bridge calls `State::clipboard_route` with
//! the text it read from the X selection and offers whatever `Routing::to_x11` asks for.

use std::io::Read;
use std::os::fd::{FromRawFd, OwnedFd, RawFd};
use std::sync::Arc;
use std::time::{Duration, Instant};

use log::{debug, info, warn};
use smithay::wayland::selection::data_device::{
    request_data_device_client_selection, set_data_device_selection,
};
use smithay::wayland::selection::primary_selection::{
    request_primary_client_selection, PrimarySelectionHandler, PrimarySelectionState,
};
use smithay::wayland::selection::wlr_data_control::{DataControlHandler, DataControlState};
use smithay::wayland::selection::{SelectionSource, SelectionTarget};

use crate::state::State;

/// Largest clipboard value that is shared, in bytes. Larger values are dropped, never truncated.
pub const MAX_BYTES: usize = 1 << 20;
/// How long a guest client gets to deliver (or take) the data of one transfer.
pub const TRANSFER_TIMEOUT: Duration = Duration::from_secs(3);
/// Image sharing (image/png) is prepared in the negotiation but off: nothing publishes or offers images yet.
pub const IMAGES_ENABLED: bool = false;
/// Whether the primary selection (middle-click paste, set by merely highlighting text) is bridged to Android. Off:
/// highlighting text must not overwrite the Android clipboard. The primary selection still works between guest apps.
pub const BRIDGE_PRIMARY: bool = false;
/// A source offering this MIME type (KeePassXC, other password managers) holds a secret.
pub const SENSITIVE_HINT: &str = "x-kde-passwordManagerHint";

/// MIME types offered for Android's text, most preferred first. `STRING` (Latin-1) is deliberately absent.
pub const TEXT_OFFER: [&str; 4] = [
    "text/plain;charset=utf-8",
    "text/plain",
    "UTF8_STRING",
    "TEXT",
];

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Origin {
    Wayland,
    X11,
    Android,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Kind {
    Text,
    Png,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Pick {
    pub mime: String,
    pub kind: Kind,
}

fn normalize(m: &str) -> String {
    m.chars()
        .filter(|c| !c.is_whitespace())
        .collect::<String>()
        .to_ascii_lowercase()
}

/// The MIME type to read from a source that offers `offered`: UTF-8 text first, then plain text (assumed UTF-8),
/// then the X11-style names; `image/png` only when `images` is set and no text is offered.
pub fn pick_mime(offered: &[String], images: bool) -> Option<Pick> {
    let norm: Vec<(String, &String)> = offered.iter().map(|m| (normalize(m), m)).collect();
    // (normalized name, tolerated alternatives)
    let order: [&[&str]; 4] = [
        &["text/plain;charset=utf-8", "text/plain;charset=\"utf-8\""],
        &["text/plain"],
        &["utf8_string"],
        &["text"],
    ];
    for names in order {
        for n in names {
            if let Some((_, orig)) = norm.iter().find(|(k, _)| k == n) {
                return Some(Pick {
                    mime: (*orig).clone(),
                    kind: Kind::Text,
                });
            }
        }
    }
    if images {
        if let Some((_, orig)) = norm.iter().find(|(k, _)| k == "image/png") {
            return Some(Pick {
                mime: (*orig).clone(),
                kind: Kind::Png,
            });
        }
    }
    None
}

/// Whether the source marked its content as a secret.
pub fn is_sensitive(offered: &[String]) -> bool {
    offered
        .iter()
        .any(|m| normalize(m) == SENSITIVE_HINT.to_ascii_lowercase())
}

/// Text from the bytes a guest wrote: UTF-8 (invalid sequences replaced), one trailing NUL dropped. None when empty.
pub fn decode_text(bytes: &[u8]) -> Option<String> {
    let bytes = bytes.strip_suffix(&[0]).unwrap_or(bytes);
    if bytes.is_empty() {
        return None;
    }
    Some(String::from_utf8_lossy(bytes).into_owned())
}

#[derive(Debug, PartialEq, Eq)]
pub enum ReadErr {
    TooLarge,
    Timeout,
    Io,
}

/// Reads everything from `fd` (the read end of a pipe a client writes to) up to `cap` bytes within `timeout`.
/// More than `cap` bytes is `TooLarge`: the value is dropped, not truncated.
pub fn read_capped(fd: OwnedFd, cap: usize, timeout: Duration) -> Result<Vec<u8>, ReadErr> {
    use std::os::fd::AsRawFd;
    let raw: RawFd = fd.as_raw_fd();
    // SAFETY: plain fcntl on an fd we own.
    unsafe {
        let fl = libc::fcntl(raw, libc::F_GETFL);
        libc::fcntl(raw, libc::F_SETFL, fl | libc::O_NONBLOCK);
    }
    let mut file = std::fs::File::from(fd);
    let end = Instant::now() + timeout;
    let mut out = Vec::new();
    let mut buf = [0u8; 16384];
    loop {
        let left = end.saturating_duration_since(Instant::now());
        if left.is_zero() {
            return Err(ReadErr::Timeout);
        }
        let mut p = libc::pollfd {
            fd: raw,
            events: libc::POLLIN,
            revents: 0,
        };
        // SAFETY: one valid pollfd.
        let n = unsafe { libc::poll(&mut p, 1, left.as_millis().min(i32::MAX as u128) as i32) };
        if n < 0 {
            if std::io::Error::last_os_error().kind() == std::io::ErrorKind::Interrupted {
                continue;
            }
            return Err(ReadErr::Io);
        }
        if n == 0 {
            return Err(ReadErr::Timeout);
        }
        match file.read(&mut buf) {
            Ok(0) => return Ok(out),
            Ok(k) => {
                if out.len() + k > cap {
                    return Err(ReadErr::TooLarge);
                }
                out.extend_from_slice(&buf[..k]);
            }
            Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => {}
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => {}
            Err(_) => return Err(ReadErr::Io),
        }
    }
}

/// Writes `data` to `fd` (the write end handed over by a reading client) within `timeout`, then closes it.
pub fn write_all_timeout(fd: OwnedFd, data: &[u8], timeout: Duration) {
    use std::io::Write;
    use std::os::fd::AsRawFd;
    let raw = fd.as_raw_fd();
    // SAFETY: plain fcntl on an fd we own.
    unsafe {
        let fl = libc::fcntl(raw, libc::F_GETFL);
        libc::fcntl(raw, libc::F_SETFL, fl | libc::O_NONBLOCK);
    }
    let mut file = std::fs::File::from(fd);
    let end = Instant::now() + timeout;
    let mut off = 0;
    while off < data.len() {
        let left = end.saturating_duration_since(Instant::now());
        if left.is_zero() {
            return;
        }
        match file.write(&data[off..]) {
            Ok(0) => return,
            Ok(k) => off += k,
            Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                let mut p = libc::pollfd {
                    fd: raw,
                    events: libc::POLLOUT,
                    revents: 0,
                };
                // SAFETY: one valid pollfd.
                unsafe { libc::poll(&mut p, 1, left.as_millis().min(i32::MAX as u128) as i32) };
            }
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => {}
            Err(_) => return,
        }
    }
}

/// Where a new value has to go.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Routing {
    pub to_android: bool,
    pub to_wayland: bool,
    pub to_x11: bool,
    pub sensitive: bool,
}

/// Change tracking and loop prevention. One canonical current value: a value equal to it is not news (this is what
/// stops an Android clipboard change we caused from bouncing back, and a client that re-asserts the text we offered
/// from being published again); a different value is routed to every side except where it came from.
#[derive(Debug, Default)]
pub struct ClipboardCore {
    current: Option<String>,
    gen: u64,
}

impl ClipboardCore {
    pub fn new() -> Self {
        Self::default()
    }

    /// Starts an asynchronous read of a guest selection; the result is accepted only while this is still the latest.
    pub fn begin_read(&mut self) -> u64 {
        self.gen += 1;
        self.gen
    }

    /// Forgets in-flight reads (the guest cleared or replaced the selection with something unreadable).
    pub fn cancel_reads(&mut self) {
        self.gen += 1;
    }

    pub fn is_latest(&self, gen: u64) -> bool {
        gen == self.gen
    }

    pub fn current(&self) -> Option<&str> {
        self.current.as_deref()
    }

    /// A new text from `origin`. None when it must be ignored (empty, over the cap, or not a change).
    ///
    /// A value equal to the current one is only ignored when it comes from Android (what we wrote there is read back on
    /// the next focus). When a guest client (Wayland or X11) sets it again it is a real copy: Android's clipboard may
    /// have lost it meanwhile (Android 13+ auto-clear, another app), so it goes to Android again, and only there.
    pub fn route(&mut self, origin: Origin, text: &str, sensitive: bool) -> Option<Routing> {
        if text.is_empty() || text.len() > MAX_BYTES {
            return None;
        }
        if self.current.as_deref() == Some(text) {
            if origin == Origin::Android {
                return None;
            }
            return Some(Routing {
                to_android: true,
                to_wayland: false,
                to_x11: false,
                sensitive,
            });
        }
        self.current = Some(text.to_owned());
        if origin == Origin::Android {
            // Android's text replaces the guest's selection: a guest read still in flight is stale.
            self.cancel_reads();
        }
        Some(Routing {
            to_android: origin != Origin::Android,
            to_wayland: origin != Origin::Wayland,
            to_x11: origin != Origin::X11,
            sensitive,
        })
    }
}

/// The result of reading a guest selection, produced on a reader thread and handed to the compositor thread.
#[derive(Debug)]
pub struct GuestRead {
    pub gen: u64,
    /// Which guest selection was read (Wayland client, or an X11 client through Xwayland).
    pub origin: Origin,
    pub text: Option<String>,
    pub sensitive: bool,
}

/// Delivers a `GuestRead` to the compositor thread (the Android build queues a command and wakes the loop).
pub type Poster = Arc<dyn Fn(GuestRead) + Send + Sync>;

struct PendingRead {
    /// An X11 client's selection (read through the X window manager), not a Wayland client's.
    x11: bool,
    ty: SelectionTarget,
    mime: String,
    sensitive: bool,
    gen: u64,
}

/// Wayland-side clipboard state, one per compositor.
pub struct Clipboard {
    pub core: ClipboardCore,
    pub primary_state: PrimarySelectionState,
    pub data_control: DataControlState,
    /// What the compositor currently offers to guests (Android's text), served on `send_selection`.
    pub offered: Arc<String>,
    pub poster: Option<Poster>,
    pending: Option<PendingRead>,
    /// Receives text copied in the guest, for Android: (text, sensitive). The JNI bridge on Android.
    #[allow(clippy::type_complexity)]
    pub sink: Option<Box<dyn FnMut(&str, bool)>>,
}

impl Clipboard {
    pub fn new(dh: &smithay::reexports::wayland_server::DisplayHandle) -> Clipboard {
        let primary_state = PrimarySelectionState::new::<State>(dh);
        // The guest is one trusted desktop session: any client may use data-control (wl-copy, clipboard managers).
        let data_control = DataControlState::new::<State, _>(dh, Some(&primary_state), |_| true);
        Clipboard {
            core: ClipboardCore::new(),
            primary_state,
            data_control,
            offered: Arc::new(String::new()),
            poster: None,
            pending: None,
            sink: None,
        }
    }
}

impl PrimarySelectionHandler for State {
    fn primary_selection_state(&self) -> &PrimarySelectionState {
        &self.clipboard.primary_state
    }
}

impl DataControlHandler for State {
    fn data_control_state(&self) -> &DataControlState {
        &self.clipboard.data_control
    }
}

impl State {
    /// `SelectionHandler::new_selection`: a guest client set (or cleared) a selection.
    pub fn clipboard_new_selection(
        &mut self,
        ty: SelectionTarget,
        source: Option<SelectionSource>,
    ) {
        if ty == SelectionTarget::Primary && !BRIDGE_PRIMARY {
            return;
        }
        let Some(source) = source else {
            self.clipboard.core.cancel_reads();
            return;
        };
        let offered = source.mime_types();
        let Some(pick) = pick_mime(&offered, IMAGES_ENABLED) else {
            debug!(
                "clipboard: no readable type among {} offered",
                offered.len()
            );
            self.clipboard.core.cancel_reads();
            return;
        };
        if pick.kind != Kind::Text {
            // Image sharing is a prepared hook only.
            self.clipboard.core.cancel_reads();
            return;
        }
        // `new_selection` runs before Smithay stores the selection, so the read is started from `clipboard_poll`.
        let sensitive = is_sensitive(&offered);
        let gen = self.clipboard.core.begin_read();
        self.clipboard.pending = Some(PendingRead {
            x11: false,
            ty,
            mime: pick.mime,
            sensitive,
            gen,
        });
    }

    /// Starts the read queued by `clipboard_new_selection`. Call after every `dispatch_clients`.
    pub fn clipboard_poll(&mut self) {
        let Some(p) = self.clipboard.pending.take() else {
            return;
        };
        let Some(poster) = self.clipboard.poster.clone() else {
            return;
        };
        if !self.clipboard.core.is_latest(p.gen) {
            return;
        }
        let mut fds = [0i32; 2];
        // SAFETY: pipe2 fills two fds on success.
        if unsafe { libc::pipe2(fds.as_mut_ptr(), libc::O_CLOEXEC) } != 0 {
            return;
        }
        // SAFETY: freshly created fds we own.
        let (rd, wr) = unsafe { (OwnedFd::from_raw_fd(fds[0]), OwnedFd::from_raw_fd(fds[1])) };
        let r = if p.x11 {
            self.clipboard_x_request(p.ty, p.mime, wr)
        } else {
            match p.ty {
                SelectionTarget::Clipboard => {
                    request_data_device_client_selection(&self.seat, p.mime, wr)
                        .map_err(|e| format!("{e}"))
                }
                SelectionTarget::Primary => {
                    request_primary_client_selection(&self.seat, p.mime, wr)
                        .map_err(|e| format!("{e}"))
                }
            }
        };
        if let Err(e) = r {
            debug!("clipboard: cannot read the guest selection: {e}");
            return;
        }
        let (gen, sensitive) = (p.gen, p.sensitive);
        let origin = if p.x11 { Origin::X11 } else { Origin::Wayland };
        std::thread::spawn(move || {
            let text = match read_capped(rd, MAX_BYTES, TRANSFER_TIMEOUT) {
                Ok(b) => decode_text(&b),
                Err(e) => {
                    info!("clipboard: guest selection not shared ({e:?})");
                    None
                }
            };
            poster(GuestRead {
                gen,
                origin,
                text,
                sensitive,
            });
        });
    }

    /// Compositor thread: a reader thread finished.
    pub fn clipboard_guest_read(&mut self, r: GuestRead) {
        if !self.clipboard.core.is_latest(r.gen) {
            return;
        }
        if let Some(text) = r.text {
            self.clipboard_route(r.origin, &text, r.sensitive);
        }
    }

    /// Routes a new text through the loop-prevention core and performs the deliveries this build knows: Android (the
    /// sink) and Wayland guests (compositor-owned selection). X11 is the hook for the Xwayland bridge.
    pub fn clipboard_route(&mut self, origin: Origin, text: &str, sensitive: bool) {
        let Some(r) = self.clipboard.core.route(origin, text, sensitive) else {
            return;
        };
        debug!("clipboard: new value, {} bytes from {origin:?}", text.len());
        // What the compositor serves to X11 clients (and to Wayland clients while it owns their selection).
        if self.clipboard.offered.as_str() != text {
            self.clipboard.offered = Arc::new(text.to_owned());
        }
        if r.to_android {
            if let Some(sink) = self.clipboard.sink.as_mut() {
                sink(text, r.sensitive);
            }
        }
        if r.to_wayland {
            self.offer_to_wayland();
        }
        if r.to_x11 {
            self.offer_to_x11();
        }
    }

    fn offer_to_wayland(&mut self) {
        let mimes = TEXT_OFFER.iter().map(|s| s.to_string()).collect();
        set_data_device_selection(&self.dh, &self.seat, mimes, ());
    }

    /// An X11 client (Xwayland) set or cleared a selection. Only CLIPBOARD is bridged; the text is read in
    /// `clipboard_poll` like a Wayland client's.
    pub fn clipboard_x_selection(&mut self, ty: SelectionTarget, mimes: Option<Vec<String>>) {
        if ty != SelectionTarget::Clipboard {
            return;
        }
        let Some(mimes) = mimes else {
            self.clipboard.core.cancel_reads();
            return;
        };
        let Some(pick) = pick_mime(&mimes, false) else {
            debug!(
                "clipboard: no readable X11 type among {} offered",
                mimes.len()
            );
            self.clipboard.core.cancel_reads();
            return;
        };
        let sensitive = is_sensitive(&mimes);
        let gen = self.clipboard.core.begin_read();
        self.clipboard.pending = Some(PendingRead {
            x11: true,
            ty,
            mime: pick.mime,
            sensitive,
            gen,
        });
    }

    /// Android's clipboard text (pushed by the app while the desktop has focus).
    pub fn clipboard_android_text(&mut self, text: &str) {
        if text.len() > MAX_BYTES {
            warn!(
                "clipboard: Android text over the size cap ({} bytes), ignored",
                text.len()
            );
            return;
        }
        self.clipboard_route(Origin::Android, text, false);
    }

    #[cfg(feature = "xwayland")]
    fn clipboard_x_request(
        &mut self,
        ty: SelectionTarget,
        mime: String,
        fd: OwnedFd,
    ) -> Result<(), String> {
        self.xwl_request_selection(ty, mime, fd)
    }
    #[cfg(not(feature = "xwayland"))]
    fn clipboard_x_request(
        &mut self,
        _ty: SelectionTarget,
        _mime: String,
        _fd: OwnedFd,
    ) -> Result<(), String> {
        Err("built without xwayland".into())
    }
    #[cfg(feature = "xwayland")]
    fn offer_to_x11(&mut self) {
        self.xwl_offer_text();
    }
    #[cfg(not(feature = "xwayland"))]
    fn offer_to_x11(&mut self) {}

    /// `SelectionHandler::send_selection`: a guest client reads the selection we own.
    pub fn clipboard_send_selection(&mut self, ty: SelectionTarget, mime: &str, fd: OwnedFd) {
        if ty != SelectionTarget::Clipboard || pick_mime(&[mime.to_owned()], false).is_none() {
            return; // dropping the fd closes it: an empty read
        }
        let text = self.clipboard.offered.clone();
        std::thread::spawn(move || write_all_timeout(fd, text.as_bytes(), TRANSFER_TIMEOUT));
    }
}

/// The bytes served for the X11 target `STRING` (Latin-1): characters above U+00FF become `?`.
pub fn latin1_bytes(text: &str) -> Vec<u8> {
    text.chars()
        .map(|c| u8::try_from(u32::from(c)).unwrap_or(b'?'))
        .collect()
}

/// MIME types offered to X11 clients for Android's / a Wayland client's text (`STRING` is served as Latin-1).
pub const X_TEXT_OFFER: [&str; 3] = ["text/plain;charset=utf-8", "text/plain", "STRING"];

#[cfg(test)]
mod tests {
    use super::*;

    fn v(a: &[&str]) -> Vec<String> {
        a.iter().map(|s| s.to_string()).collect()
    }

    #[test]
    fn mime_preference_order() {
        let p = pick_mime(
            &v(&[
                "TEXT",
                "text/plain",
                "UTF8_STRING",
                "text/plain;charset=utf-8",
            ]),
            false,
        )
        .unwrap();
        assert_eq!(p.mime, "text/plain;charset=utf-8");
        let p = pick_mime(&v(&["TEXT", "UTF8_STRING", "text/plain"]), false).unwrap();
        assert_eq!(p.mime, "text/plain");
        let p = pick_mime(&v(&["TEXT", "UTF8_STRING"]), false).unwrap();
        assert_eq!(p.mime, "UTF8_STRING");
        assert_eq!(pick_mime(&v(&["TEXT"]), false).unwrap().mime, "TEXT");
    }

    #[test]
    fn mime_matching_is_tolerant_but_returns_the_offered_spelling() {
        let p = pick_mime(&v(&["text/plain; charset=UTF-8"]), false).unwrap();
        assert_eq!(p.mime, "text/plain; charset=UTF-8");
        assert_eq!(p.kind, Kind::Text);
    }

    #[test]
    fn no_text_no_pick_and_latin1_string_is_not_read() {
        assert!(pick_mime(&v(&["STRING", "text/html", "image/png"]), false).is_none());
        assert!(pick_mime(&[], true).is_none());
    }

    #[test]
    fn images_only_behind_the_flag_and_text_wins() {
        let o = v(&["image/png", "text/uri-list"]);
        assert!(pick_mime(&o, false).is_none());
        let p = pick_mime(&o, true).unwrap();
        assert_eq!((p.mime.as_str(), p.kind), ("image/png", Kind::Png));
        let both = v(&["image/png", "text/plain"]);
        assert_eq!(pick_mime(&both, true).unwrap().kind, Kind::Text);
    }

    #[test]
    fn sensitive_hint_detected() {
        assert!(is_sensitive(&v(&[
            "text/plain",
            "x-kde-passwordManagerHint"
        ])));
        assert!(!is_sensitive(&v(&["text/plain"])));
    }

    #[test]
    fn decode_handles_nul_empty_and_invalid_utf8() {
        assert_eq!(decode_text(b"hello\0").as_deref(), Some("hello"));
        assert_eq!(decode_text("héllo".as_bytes()).as_deref(), Some("héllo"));
        assert_eq!(decode_text(b""), None);
        assert_eq!(decode_text(b"\0"), None);
        assert_eq!(decode_text(&[b'a', 0xff]).as_deref(), Some("a\u{fffd}"));
    }

    #[test]
    fn core_routes_to_the_other_sides() {
        let mut c = ClipboardCore::new();
        let r = c.route(Origin::Wayland, "a", false).unwrap();
        assert!(r.to_android && !r.to_wayland && r.to_x11);
        let r = c.route(Origin::Android, "b", false).unwrap();
        assert!(!r.to_android && r.to_wayland && r.to_x11);
        let r = c.route(Origin::X11, "c", true).unwrap();
        assert!(r.to_android && r.to_wayland && !r.to_x11 && r.sensitive);
    }

    #[test]
    fn core_does_not_bounce_values_back() {
        let mut c = ClipboardCore::new();
        assert!(c.route(Origin::Wayland, "a", false).is_some());
        // Android reads its clipboard (which now holds "a") on the next focus: not news.
        assert!(c.route(Origin::Android, "a", false).is_none());
        assert!(c.route(Origin::Android, "b", false).is_some());
        // Copying the earlier value again is a real change.
        assert!(c.route(Origin::Wayland, "a", false).is_some());
        assert_eq!(c.current(), Some("a"));
    }

    #[test]
    fn guest_recopy_of_the_current_text_goes_to_android_only() {
        // Android may have cleared its clip (auto-clear) or another app replaced it: the guest copies the same text again.
        let mut c = ClipboardCore::new();
        c.route(Origin::Wayland, "a", false).unwrap();
        let r = c.route(Origin::Wayland, "a", true).unwrap();
        assert!(r.to_android && !r.to_wayland && !r.to_x11 && r.sensitive);
        let r = c.route(Origin::X11, "a", false).unwrap();
        assert!(r.to_android && !r.to_wayland && !r.to_x11);
        c.route(Origin::Android, "b", false).unwrap();
        // A client that re-asserts the text we offered is forwarded (harmless: Android ignores an equal read-back).
        assert!(c.route(Origin::Wayland, "b", false).unwrap().to_android);
    }

    #[test]
    fn android_text_makes_in_flight_guest_reads_stale() {
        let mut c = ClipboardCore::new();
        let g = c.begin_read();
        c.route(Origin::Android, "from android", false).unwrap();
        assert!(!c.is_latest(g));
        let g = c.begin_read();
        c.route(Origin::Wayland, "x", false).unwrap();
        assert!(c.is_latest(g));
    }

    #[test]
    fn latin1_for_the_string_target() {
        assert_eq!(latin1_bytes("aé€"), vec![b'a', 0xe9, b'?']);
        assert!(X_TEXT_OFFER.contains(&"STRING"));
    }

    #[test]
    fn core_size_cap_and_empty() {
        let mut c = ClipboardCore::new();
        assert!(c.route(Origin::Android, "", false).is_none());
        let big = "x".repeat(MAX_BYTES + 1);
        assert!(c.route(Origin::Android, &big, false).is_none());
        assert!(c.current().is_none());
        let max = "x".repeat(MAX_BYTES);
        assert!(c.route(Origin::Android, &max, false).is_some());
        // The cap is in bytes, not characters.
        let mut c = ClipboardCore::new();
        let multi = "é".repeat(MAX_BYTES / 2 + 1);
        assert!(c.route(Origin::Android, &multi, false).is_none());
    }

    #[test]
    fn stale_reads_are_dropped() {
        let mut c = ClipboardCore::new();
        let g1 = c.begin_read();
        let g2 = c.begin_read();
        assert!(!c.is_latest(g1) && c.is_latest(g2));
        c.cancel_reads();
        assert!(!c.is_latest(g2));
    }

    fn pipe() -> (OwnedFd, OwnedFd) {
        let mut f = [0i32; 2];
        assert_eq!(unsafe { libc::pipe2(f.as_mut_ptr(), libc::O_CLOEXEC) }, 0);
        unsafe { (OwnedFd::from_raw_fd(f[0]), OwnedFd::from_raw_fd(f[1])) }
    }

    #[test]
    fn read_capped_reads_small_values() {
        let (r, w) = pipe();
        std::thread::spawn(move || write_all_timeout(w, b"hi there", Duration::from_secs(1)));
        assert_eq!(
            read_capped(r, 100, Duration::from_secs(1)).unwrap(),
            b"hi there"
        );
    }

    #[test]
    fn read_capped_rejects_over_cap_and_times_out() {
        let (r, w) = pipe();
        std::thread::spawn(move || write_all_timeout(w, &[b'x'; 5000], Duration::from_secs(1)));
        assert_eq!(
            read_capped(r, 4096, Duration::from_secs(1)),
            Err(ReadErr::TooLarge)
        );
        let (r, _w) = pipe(); // writer stays open and silent
        assert_eq!(
            read_capped(r, 10, Duration::from_millis(50)),
            Err(ReadErr::Timeout)
        );
    }
}
