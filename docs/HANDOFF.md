# Handoff (2026-12-16)

State of AndroKern at the v0.1.2 tag: Look Studio, add-on v14, the debug screen gallery, and the README screenshot rewrite. Read with `docs/RELEASING.md` and `CHANGELOG.md`.

## Released

- `v0.1.2` is the current public release (signed APK, `.sha256`, `androkern-update.json`). `v0.1.1`, `v0.1.0` and `gpu-mesa-26.2.8` stay published.
- v0.1.2 assets were checked after the workflow: APK SHA-256 `5e05dfba4033923fef481b79330713e3dd4efb76996663ea5f96effa2d93080e`, certificate SHA-256 `6F:22:E1:EC:3A:74:29:F9:95:C0:25:3F:0B:94:8D:80:DC:7B:E2:4D:0E:33:FA:DA:00:65:B6:86:CD:85:B1:D7`, version code 102. The tag points at `5ea4ccd`.
- v0.1.1 assets, checked after that workflow: APK SHA-256 `f0cfe0c3adfcd032640d9179f7869d524f41be09a222084cb59537fe83f56b20`, certificate SHA-256 `6F:22:E1:EC:3A:74:29:F9:95:C0:25:3F:0B:94:8D:80:DC:7B:E2:4D:0E:33:FA:DA:00:65:B6:86:CD:85:B1:D7`, version code 101.
- The first `v0.1.2` tag push failed shellcheck on an unused `ROOT` in `scripts/gallery.sh`. That line was removed, the tag was moved to `5ea4ccd`, and the second workflow run published the release.
- GitHub Actions runs only on tag pushes (`release.yml`); `mesa.yml` is manual. Nothing runs on commits to main, so run `scripts/ci.sh all` locally before tagging.
- The release keystore and its password are in `~/androkern-release/` and nowhere else. Back them up in at least two places.
- Debug builds and release builds use different signers. A release APK cannot update a debug install in place, and uninstalling wipes app data.

## In v0.1.2

- **Look Studio** (engine, catalog, guest `androkern-look`, Compose UI, adapter). After the desktop add-on is installed, Settings and a one-time offer after setup can open it. Options download on select, progress is shown, cache is cleaned after apply, and options tried but not kept are removed on Done unless "Keep for later". Skip writes `look.skipped` and does not restyle an existing desktop. Spec: `docs/LOOK-STUDIO-SPEC.md`. Option list: `docs/LOOK-OPTIONS.md`. Host tests passed. **Not run on a device or under our Wayland compositor.**
- Add-on **v14**: new packages `sassc`, `libglib2.0-bin`, `gsettings-desktop-schemas`, `adwaita-icon-theme-legacy`, `fonts-inter`, `fonts-jetbrains-mono`, `xfce4-whiskermenu-plugin`; `disk.mb` 650; script `androkern-look`. Repair of an existing desktop will offer this update. Until Look Studio is finished or skipped, the guest has no `look.conf` and keeps today's look.
- Doctor check `look-cache` for leftover download files. Removing the desktop add-on waits for Look Studio cleanup first.
- Licences: generated Adwaita GTK 3.24.49 sources (`catalog/looks/data/adwaita.scss`, LGPL-2.1-or-later) and the MIT colour palettes. Text in `licenses/LGPL-2.1.txt`.
- Debug-only **screen gallery** (`GalleryActivity`, `scripts/gallery.sh`, `docs/SCREEN-INVENTORY.md`). Full matrix on the tablet: 2448 combinations, 0 crashes, 0 hangs, 0 slow first frames. Programmatic findings (clipped text, missing labels, small targets) are listed in the inventory. Visual review of the screenshots was not finished. Gallery dialogs use fake callbacks. The gallery is debug-only and is not in the release APK.
- README rewritten with product sections, feature detail, badges, and screenshots in `docs/screenshots/`. App screens are gallery captures of the real Compose UI. Desktop look images are the existing XFCE theme renders.
- Inner window manager remains the default. Nested labwc is opt-in: put `nested` in `files/androkern-wm`.

## What v0.1.1 already shipped

See `CHANGELOG.md`. In short: inner mode as default, browser and editor choice (add-on v13), desktop input and clipboard fixes, Firefox scroll, design pass, logo loaders, one-time Powerlevel10k offer, API 35 guard on stylus handwriting (unguarded call would crash Android 13/14).

The 0.1.1 changelog still says the new screens, loaders and app installs were not tried on a device. That remains true for most of that list. Device checklists are in `docs/`.

## Open problems

- Guest `ssh` and sudo: the base catalog now installs `openssh-client`, account setup adds the user to group `sudo` and writes `/etc/sudoers.d/androkern`, and a finished install is repaired on the next app start without touching `home/`. Host tests cover the scripts. The tablet was not connected while this was written, so `sudo` with the setup password still needs a device check on the real guest. Do not uninstall the app to apply this.

- Look Studio has not applied a real option on the tablet. Needs a device pass: fetch and cancel, live GTK/panel/wallpaper/chrome, `xfsettingsd` on Xwayland, keyfile inotify under proot, Papirus/Bibata/Nordic end to end, doctor leftover check, desktop restart from the "Restart apps" banner.
- Exact size quotes (`apt-get -s` per card) are off; cards show catalog sizes.
- libadwaita accent, touch CSS for installed skins, and non-GTK apps need an app restart. The banner restarts the whole desktop session.
- CI-built themes from the research doc (Colloid, WhiteSur, Fluent, Tela, Phinger) are not in the catalog; they need a pinned archive first.
- Screen gallery visual review is unfinished. Programmatic `text-clipped` / `no-label` hits are not yet confirmed against screenshots. Fix confirmed layout bugs if they show on real screens.
- Powerlevel10k: new zsh installs disable the wizard in every new shell (`POWERLEVEL9K_DISABLE_CONFIGURATION_WIZARD`). The one-time dialog (`setup/P10kOffer.kt`) types `p10k configure` into a running terminal. On the tablet that path was checked on 2026-12-16. The offer flag `shell.p10k_offered` was already set on that install, so the dialog would not show again; `p10k configure` still works. If "Run the wizard" is tapped in the **gallery**, it does nothing: that screen uses empty callbacks.
- Tablet apps state previously included Zed (`addon.gui-xfce.apps=firefox,zed`). Cause of that choice is unclear.
- v0.1.1 known-untested items: browser/editor installs, redesigned screens, loaders, chrome.v1, most of the design pass.
- Deferred: turning "Install unknown apps" off for AndroKern. Device-to-device transfer needs two devices. Rate-limiting and low-storage handling are host-tested only. LXQt is a study only (`docs/PHASE9-LXQT.md`); KDE is dropped.
- On 2026-12-16 evening, `adb` on tablet `0a5de4d3` listed `dev.androkern.test` and did not list `dev.androkern`. Confirm the debug app and Debian data before the next device pass. Do not uninstall anything without asking.

## Open decisions

- Which Look Studio options ship as the default look.
- Whether to build LXQt, and in what order.
- Editor multi-select.
- Default of "Keep for later".
- Whether to uninstall a debug app to install the real release APK (wipes Debian and home unless backed up first).
- F-Droid anti-feature labelling for Chrome, VS Code and Cursor (proprietary downloads).

## Test devices

- Tablet `0a5de4d3` (Brave Ark, 1840x2880). Earlier the same day it had Debian user `prayas`, XFCE and GPU installed, inner mode, and a debug-signed app. A later `adb` check during the README rewrite found `dev.androkern` missing and only `dev.androkern.test` present. Always pass `-s` / `ANDROID_SERIAL` and check `adb devices` first. Do not install a release APK over a debug install.
- Phone `b44c7748`: older debug build, separate device.
- Never run Gradle connected tests on a device with real data (they wipe app data).
- `adb exec-out screencap` lags by about 10 s on the tablet and sometimes returns stale frames. Wait before judging, and use `uiautomator dump` for truth. Long-press drag over adb: `adb shell input motionevent DOWN/MOVE/UP` with a pause after DOWN.

## Next

1. Confirm tablet package and data, then device-test Look Studio and add-on v14 on a debug build of this `main`.
2. Finish the gallery visual review and fix confirmed screen bugs.
3. Run the remaining device checklists.
4. Install the published v0.1.2 APK only on a release-signed device. A debug install cannot be updated in place.
