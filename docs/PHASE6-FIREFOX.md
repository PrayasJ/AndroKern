# Phase 6: Firefox ESR as the default browser

> Since add-on v13 Firefox is one of the optional apps (`catalog/apps/firefox.conf`, chosen at desktop setup or later in the Desktop card), not part of every desktop. Everything below still applies to an install that has it; see `PHASE9-APPS.md`.

Host-tested only (shell syntax, catalog tests, a scripted run of the once-only setup with stubs). **Nothing here has run on a device.**

## What ships
- `gui-xfce` add-on: `firefox-esr` added (Debian 13 has no plain `firefox`), add-on `version=6` (so repair offers the new package; shipped files sync by content), `disk.mb` 600 to 850 (Firefox is about 250 MB installed). Repair's space check adds 250 MB when `firefox-esr` is among the missing packages.
- Debian's `firefox-esr` registers `x-www-browser` and `gnome-www-browser` in `update-alternatives` itself, and it is the only browser installed, so the system alternative is Firefox without extra root steps. `BROWSER=firefox-esr` is exported in the session.
- New sourced script `runtime/session/androkern-firefox-env` (installed to `/opt/androkern/bin/`, sourced by `androkern-session` after the GPU env).

## Written once (marker `~/.config/androkern/firefox-defaults-v1`)
`xdg-settings set default-web-browser firefox-esr.desktop`, `xdg-mime default` for `x-scheme-handler/http(s)`, `text/html`, `application/xhtml+xml` (all go to `~/.config/mimeapps.list`), `~/.config/xfce4/helpers.rc` with `WebBrowser=firefox` (only if absent), and, only if the user has no `~/.mozilla/firefox/profiles.ini`, a profile `androkern.default` with a `user.js`. The marker makes a later user choice permanent; delete it to reapply.

## Environment (every session)
| Variable | Value | When |
|---|---|---|
| `MOZ_ENABLE_WAYLAND` | 1 | Wayland path (inner and nested); unset when `~/.config/androkern/firefox-x11` exists |
| `MOZ_USE_XINPUT2` | 1 | always (only acts under X11/Xwayland) |
| `MOZ_FAKE_NO_SANDBOX`, `MOZ_DISABLE_{CONTENT,GMP,RDD,SOCKET_PROCESS}_SANDBOX` | 1 | unless `~/.config/androkern/firefox-sandbox` exists |

## proot sandbox research
The Linux content sandbox needs a seccomp-bpf filter (and optionally user namespaces for the file broker). proot has no user namespaces, and proot itself is a ptrace tracer that uses seccomp for syscall filtering, so a second filter in the tracee and the namespace calls proot emulates badly are a known cause of content-process crashes ("tab crashed" at once). The documented knobs are the `MOZ_DISABLE_*_SANDBOX` / `MOZ_FAKE_NO_SANDBOX` environment variables and the pref `security.sandbox.content.level` (0 = off); the defaults relax all of them and the user can opt back in. Consequence: web content is not sandboxed from the guest user; the guest itself is the isolation boundary (Android app sandbox plus proot).

## user.js defaults (profile created once)
`security.sandbox.content.level=0`, `media.ffmpeg.vaapi.enabled=false`, `media.hardware-video-decoding.enabled=false`, `gfx.webrender.software=true`, no default-browser nag, `apz.allow_zooming`, `apz.allow_double_tap_zooming`, `dom.w3c_touch_events.enabled=1`. A block between `// androkern-begin` and `// androkern-end` is rewritten each session: `layout.css.devPixelsPerPx` = `ANDROKERN_SCALE` on the X11 backend, `-1.0` (automatic) on Wayland, where the compositor's output scale already scales Firefox. A `user.js` without the markers is never touched.

## To verify on device
1. Firefox starts at all with `firefox-esr` under proot; no immediate tab crashes with the sandbox off; whether it also starts with the sandbox on (remove the env by creating `firefox-sandbox`).
2. `gfx.webrender.software=true` is the safe choice; try `false` with Turnip+Zink (GPU mode) and compare scroll smoothness; also `layers.acceleration`, `widget.dmabuf.enabled=false` may be required (our compositor offers no dmabuf).
3. `MOZ_DISABLE_RDD_SANDBOX` and the other `MOZ_DISABLE_*` names are accepted by ESR 140.
4. Whether `layout.css.devPixelsPerPx` should be a string pref as written (Firefox stores it as a string) and whether Wayland fractional scales (2.5) look sharp or are rendered at the next integer scale.
5. The profile created by hand (`profiles.ini` without an `[Install...]` section) is picked up on first run and does not trigger the profile chooser; a profile created by Firefox earlier is left alone.
6. `xdg-settings` works headless in the guest (needs `xdg-utils`, pulled in by xfce4); links from XFCE (`exo-open`) and Android hand-offs open Firefox.
7. `MOZ_USE_XINPUT2` real touch under Xwayland (needs the Phase 6 Xwayland work, see `docs/PHASE6-XWAYLAND.md`); on Wayland check `wl_touch` scrolling and pinch.
8. `/dev/shm` exists and is large enough inside proot (Firefox needs it; a tiny or missing one crashes content processes).
9. Repair offers `firefox-esr` on an existing install and the space check is right; the add-on card shows 850 MB.

## Scrolling (touch pans)
The compositor sends a finger pan as `axis_source=finger` with pixel values and no `axis_value120`/`axis_discrete` (those are for wheels; GTK3 turns each `axis_discrete` into an extra full notch). Mouse-wheel notches are `axis_source=wheel` with `v120`. Firefox's GTK pan-gesture path multiplies `GDK delta (= value/10)` by `apz.gtk.pangesture.pixel_delta_mode_multiplier` (default 40) and the output scale, which moved the page 4x the finger; the managed user.js block now sets that pref to `"10.0"` on the Wayland backend (1:1). Verify on device: `docs/CLIPBOARD-FIREFOX-TEST-CHECKLIST.md`.
