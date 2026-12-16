# Clipboard and Firefox scrolling: device checklist

Everything below was changed after reading code and running host tests (`cargo test -p androkern_compositor`, `ClipboardTest`). **None of it has run on a device.** Use `adb -s <serial>`; never run Gradle connected tests (they wipe app data).

## Clipboard

Changes: guest copy of an unchanged text is delivered again; Android text invalidates a guest read in flight; Android clip auto-clear and unreadable-clip handling in `ClipboardPolicy`; failed Android writes are retried; the primary-selection focus was never set (`set_primary_focus`); X11 (Xwayland) CLIPBOARD is bridged in both directions (`xwayland.rs`, `clipboard.rs`).

1. Inner mode, Wayland app (Firefox, GTK4 or foot): copy text, paste in an Android app. Reverse: copy in Android, return to the desktop (window focus), paste in the guest.
2. Inner mode, **X11 app** (xterm, `GDK_BACKEND=x11 mousepad`, XFCE terminal if it runs under X): copy in it, paste in Android and in a Wayland app; copy in Android or a Wayland app, paste in it. Check `logcat` tag AndroKernCompositor for `clipboard: new value` lines (sizes only) and `xwayland: cannot offer the clipboard` warnings.
3. X11 old-style app that asks for `STRING` only (xterm with `-xrm 'XTerm*utf8:0'`): pasting ASCII works, non-Latin-1 characters become `?`.
4. Copy the same text twice in the guest with an Android app copying something else in between (and with the Android clip cleared by hand): the second copy must overwrite Android's clipboard again.
5. Android 13+ auto-clear (Pixel: the clip is cleared about an hour after copying; or clear it from the keyboard's clipboard panel): return to the desktop, copy the same text in the guest again: it reaches Android.
6. Rapid sequence: copy in the guest and immediately switch to Android and copy there before returning: the Android text must win in the guest (stale guest read dropped).
7. Primary selection between guest apps: select text in one app, middle-click paste in another (was broken: primary devices never got focus). Highlighting text must NOT touch Android's clipboard. X11 primary is not bridged to Wayland apps.
8. `wl-copy`/`wl-paste`, `wl-paste --watch`, a data-control clipboard manager (xfce4-clipman, wl-clip-persist): a manager that re-asserts the same text now forwards it to Android once more (harmless, Android ignores the read-back); confirm there is no loop (clip history does not fill with duplicates, no toast storm).
9. Sensitive copies from an X11 password manager (offers `x-kde-passwordManagerHint` as an X target): Android preview hidden on API 33+.
10. Guest copy while the desktop is in the background: Android may refuse `setPrimaryClip`; the write is now retried on the next copy (check by copying the same text again after returning).
11. Nested labwc mode: labwc bridges its own Xwayland; confirm copy/paste with an X11 app there too (the new bridge is inner-mode only).
12. Large value (about 1 MiB) in X11: INCR transfers are handled by Smithay; confirm it completes or is dropped, never hangs the compositor (the reader thread times out after 3 s).

## Firefox scrolling

Changes: touch pans are sent as `axis_source=finger` with pixel values only (no `axis_value120`/`axis_discrete`); whole notches from a mouse wheel are `axis_source=wheel` with `v120`; the Wayland-backend user.js block gets `apz.gtk.pangesture.pixel_delta_mode_multiplier = "10.0"`.

Why: GTK3 (Firefox ESR) emits a full discrete wheel notch for every `axis_discrete` on top of the smooth delta, and Smithay sends `axis_discrete` (accumulated v120) to GTK3's wl_pointer v5 whenever the sum crosses 120, so a pan produced notch jumps. Separately Firefox's touchpad pan path computes `delta/10 * multiplier(40) * scale`, so with logical-pixel values the page moved about 4x the finger; with the multiplier at 10 it is 1:1.

1. Firefox on a long page, one-finger-pan (or two-finger pan, whichever the gesture layer uses for scrolling): the page follows the finger 1:1 at scale 1 and at the device's real scale (2.5 on the tablet). If it is still too fast/slow, tune `apz.gtk.pangesture.pixel_delta_mode_multiplier` in `about:config` (value is a string).
2. Lifting the finger starts a fling (kinetic scroll, `apz.gtk.kinetic_scroll.enabled`); it must not jump by a whole notch at the start or end.
3. The first session after this build: `~/.mozilla/firefox/androkern.default/user.js` shows the multiplier line inside the `androkern-begin/end` block (it is rewritten each session). Profiles without the markers or a profile that is not `androkern.default` do not get it: set the pref by hand.
4. Mouse wheel (USB/Bluetooth mouse, Samsung DeX style): one notch scrolls one normal step (about 3 lines), no double scrolling. Detection is by value (multiples of 120 on every non-zero axis, not a gesture end); a touch pan that happens to yield exact multiples of 120 would be treated as a wheel (harmless). The clean fix is an explicit flag from Kotlin (see the report).
5. Ctrl+pan/pinch zoom in Firefox still works (the gesture layer sends Ctrl + scroll).
6. `wl_pointer` capture for proof: `WAYLAND_DEBUG=client firefox-esr 2>&1 | grep -E 'axis'` shows `axis_source(1)` (finger) with `axis` only for pans and no `axis_discrete`/`axis_value120`.
7. Firefox forced to X11 (`~/.config/androkern/firefox-x11`): scrolling under Xwayland uses the XInput2 smooth-scroll valuators and was not touched; the multiplier line is not written there. Check whether it over- or under-scrolls.
8. Other toolkits (GTK4, Qt, Chromium/Electron): pans should scroll by pixels, without notch jumps.
9. Open questions from before that this does not resolve: `dom.w3c_touch_events.enabled=1` forces touch events on although touches arrive as pointer input; consider `2` (auto) if sites misbehave. `GTK_USE_PORTAL` is not set (no portal in the guest), so file dialogs are GTK's own.
