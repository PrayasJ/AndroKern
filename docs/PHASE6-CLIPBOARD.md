# Phase 6: clipboard sharing (text first)

Status: implemented and host-tested; not yet run on a device.

## Design

```
Android ClipboardManager <-> ClipboardBridge.kt <-JNI-> clipboard.rs <-> Smithay selections <-> guest clients
```

Compositor (`compositor/src/clipboard.rs`, hooks in `state.rs`, `jni_api.rs`, `host.rs`, `android/run.rs`):

* Globals: `wl_data_device_manager` (CLIPBOARD), `zwp_primary_selection_device_manager_v1` and `zwlr_data_control_manager_v1`
  (so `wl-copy`/`wl-paste` and clipboard managers work). Data-control is open to every guest client (one trusted session).
* Guest to Android: `SelectionHandler::new_selection` picks a readable type (`text/plain;charset=utf-8`, `text/plain`,
  `UTF8_STRING`, `TEXT`, in that order; `STRING` (Latin-1) is not read). Smithay stores the selection only after the
  handler returns, so the read starts from `State::clipboard_poll()` (called after every `dispatch_clients`): a pipe is handed
  to the source, a worker thread reads it (1 MiB cap, 3 s timeout, over the cap is dropped, not truncated) and posts the result
  to the compositor thread (`Cmd::ClipboardGuest`). A generation counter drops results of superseded copies. The text is
  published through `CompositorHost.onClipboardText(text, sensitive)`.
* Android to guest: `nativeClipboardSet` queues `Cmd::ClipboardAndroid`; the text becomes a compositor-owned CLIPBOARD
  selection offering the four text types; `send_selection` serves it from memory on a worker thread (3 s write timeout).
* Loop prevention (`ClipboardCore`): one canonical current value. A text equal to it is not news, otherwise it is routed
  to every side except its origin (`Routing { to_android, to_wayland, to_x11 }`). Kotlin keeps the same rule on its side
  (`ClipboardPolicy`). Both are unit-tested.
* Sensitive: a source offering `x-kde-passwordManagerHint` (KeePassXC and others) is flagged; Android gets
  `ClipDescription.EXTRA_IS_SENSITIVE` so previews are hidden.
* Primary selection works between guest apps but is NOT bridged (`BRIDGE_PRIMARY = false`): merely highlighting text
  must not overwrite Android's clipboard.
* Nested labwc mode: labwc is the compositor's client and forwards selections like any client, so the same path applies.

Hooks prepared, not active:

* Images: `pick_mime(.., images)` and `Kind::Png` behind `IMAGES_ENABLED = false`; nothing reads or offers images yet
  (needs a bytes path in the JNI, a `FileProvider`/`ClipData` URI on the Android side, a larger cap).
* Xwayland / X11: `Origin::X11` and `Routing::to_x11`. The X11 selection bridge reads an X selection, calls
  `State::clipboard_route(Origin::X11, text, sensitive)` and offers text to X when `to_x11` is set. Nothing else changes.

## Privacy

* Android's clipboard is read only when the desktop window has focus (once on focus gain, and on the system change callback
  while focused). Never polled, never read in the background (Android 10+ forbids it anyway), listener removed on focus loss and stop.
* Guest clients never read Android's clipboard directly; they only see what the app pushed while the desktop had focus.
* Clipboard contents are never logged (only sizes, MIME types and error kinds), never persisted, never sent anywhere but the
  two clipboards.
* Android 12+ shows its own "pasted from clipboard" toast when the app reads another app's clip: expected.
* Everything a guest copies goes to Android's clipboard (and is visible to other Android apps and clipboard history). That is
  the feature; sensitive sources are flagged.

## Done

* Rust: MIME negotiation, text decode, capped and timed pipe read/write, core (loop prevention, size cap, stale reads),
  Wayland glue, JNI entry points. 12 unit tests in `clipboard.rs`, 6 end-to-end tests in `compositor/tests/clipboard.rs`
  (wayland-client over a socketpair: guest copy to sink, Android text read by a guest in two types, no bounce, replacement of a
  guest selection, sensitive hint, unsupported type, oversize, stale read).
* Kotlin: `ClipboardBridge`, `ClipboardPolicy`, `AndroidClipboardPort`, wired to the desktop view's window focus; 6 JVM tests.

## Device checks needed

1. Copy in a guest app (GTK, Qt, terminal, Firefox), paste in an Android app; and the reverse, nested labwc and inner WM.
2. `wl-copy`/`wl-paste` in the guest (data-control), including `wl-paste --watch`.
3. Multi-line, non-ASCII and emoji text; a value near 1 MiB; one over (nothing should change).
4. Leave the desktop, copy in another Android app, return: pasted on the first focus; no read happens while away (check logcat for
   clipboard access toasts).
5. KeePassXC (or `wl-copy --sensitive` equivalent) copy: Android preview hidden on API 33+.
6. Guest copy while the desktop is behind another app: Android may refuse the write from the background; confirm behavior.
7. Window focus semantics with the soft keyboard and with split-screen (the Activity window must report focus).

## Risks

* `setPrimaryClip` from the background may be rejected on some Android versions; the write is then lost (caught, no crash).
* A guest client that never answers a transfer stalls only its worker thread (3 s timeout), not the compositor.
* Rich content (HTML, files, `text/uri-list`) is ignored; apps offering only those copy nothing to Android.
* Android 13+ auto-clears clips after a while on some OEMs; the next focus will not re-send the cleared value.
* The guest's Wayland selection is replaced when Android text arrives (the former source is cancelled), which is the
  expected clipboard semantics.
