# Handoff (2026-12-16)

State of AndroKern after v0.1.0. Read with `docs/RELEASING.md` and `CHANGELOG.md`.

## Released

- `v0.1.0` (signed APK, `.sha256`, `androkern-update.json`) and `gpu-mesa-26.2.8` are published and the assets were checked.
- GitHub Actions runs only on tag pushes (`release.yml`); `mesa.yml` is manual. Nothing runs on commits to main, so run `scripts/ci.sh all` locally before tagging.
- The release keystore and its password are in `~/androkern-release/` and nowhere else. Back them up in at least two places. The phone runs a debug-signed build: the release APK cannot update it in place, and uninstalling wipes its data.

## Unreleased on main (candidates for v0.1.1)

- Rounded display corners: the surface view is padded by `ceil(r * (1 - 1/sqrt 2))` (`DesktopEnvironment.cornerPad`, `DesktopScreen`). Unit-tested; looks right on the tablet (small corners), not yet checked on the phone.
- Desktop menu redesigned: a thin handle on the right edge opens a compact sheet (Keyboard, Back to home, Stop desktop). Notifications for the desktop and terminal restyled; the desktop one used to show raw compositor JSON, now `StatsSummary` ("60 fps · 2 windows").
- zsh setup sets `POWERLEVEL9K_DISABLE_CONFIGURATION_WIZARD=true`, so Powerlevel10k no longer starts its wizard in every new shell (`p10k configure` still works). Existing installs need that line added to `~/.zshrc` by hand (done on the tablet, not on the phone).
- Add-on v12: the session script turns the bottom dock's autohide off once per user (marker `~/.androkern/dock-reserve.done`) so maximized windows stop above the dock. Verified by hand-editing the config on the tablet; the script path itself was not run on a device.
- `DesktopSurfaceView` grabs focus on attach, window focus and touch, and disables stylus handwriting. Not shown to fix the problems below.

CHANGELOG.md has not been updated for these yet.

- Add-on v13 (not run on a device): browser (none/Firefox/Google Chrome/both) and editor (none/VS Code/Zed/Cursor) are choices at desktop setup and in the Desktop card; repair never installs unchosen apps. Details, verified download facts and the device checklist: `docs/PHASE9-APPS.md`.

## Open problems

- Typing over adb (`input text`, `keyevent`) does not reach the desktop until the window is tapped once. Android-side focus changes did not fix it. The compositor does give keyboard focus to new windows, so look at key dispatch in `DesktopInput.onKey` and the `evdevFor` mapping next.
- A floating bar (keyboard, emoji, menu icons) appears on the left edge after a tap. Probably Gboard's own bar; may not be controllable.
- Not tested: two-finger scroll, pinch, Gboard composition (need real fingers), clipboard in this session (earlier tests say it works in inner mode), Firefox scrolling.
- The Powerlevel10k wizard is offered once, in a dialog when the terminal first opens for a zsh account without `~/.p10k.zsh` (`setup/P10kOffer.kt`; accepting types `GuestScripts.P10K_WIZARD` into the tab). The board's preview panel is not built; see `docs/DESIGN-GAPS-SETUP.md`.
- Inner window manager is the default (changed after v0.1.0). Nested labwc is opt-in: put `nested` in `files/androkern-wm` (or set `ANDROKERN_WM=nested`).
- Deferred: turning "Install unknown apps" off for AndroKern. Also open: device-to-device transfer (needs two devices), rate-limiting and low-storage handling (host-tested only).

## Test devices

- Tablet `0a5de4d3` (Brave Ark, 1840x2880): fresh Debian (user `prayas`), XFCE and GPU installed, inner mode.
- Phone `b44c7748`: older debug build, probably still holds its Debian; inner mode file present. Not connected at the time of writing. Always pass `-s` / `ANDROID_SERIAL` and check `adb devices` first.
- Never run Gradle connected tests on a device with real data (they wipe app data).
- `adb exec-out screencap` lags by about 10 s on the tablet and sometimes returns stale frames. Wait before judging, and use `uiautomator dump` for truth. Long-press drag over adb: `adb shell input motionevent DOWN/MOVE/UP` with a pause after DOWN.
