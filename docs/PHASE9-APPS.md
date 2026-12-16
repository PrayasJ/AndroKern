# Phase 9: choose your browser and code editor

The desktop add-on no longer installs Firefox by default-and-always. Where the desktop is set up (Home > Desktop) the user picks:

- **Web browser**: None / Firefox / Google Chrome / Both
- **Code editor**: None / Visual Studio Code / Zed / Cursor

The same two choices are in the installed Desktop card (Apps), so apps can be added or removed later. Repair only ever brings back
apps that are chosen.

Host-tested only (catalog, installer logic, kill-injection, upgrade matrix, the guest scripts run with bash against stub programs,
the choice model). **Nothing here has run on a device**; "To verify on device" at the end lists what that means.

## Facts checked on 2026-12-16 (arm64 Debian 13)

Checked with curl against the vendors' servers, `gpg --verify` of the repository metadata, and `readelf`/`strings` on the Zed binary.

| App | Source | What was verified |
|---|---|---|
| Firefox | Debian 13 `firefox-esr` (apt), 153.5.1esr-1~deb13u1 in trixie | Debian has no plain `firefox`. Same as before. |
| Google Chrome | Google's apt repository `https://dl.google.com/linux/chrome-stable/deb/ stable main`, package `google-chrome-stable` 159.0.8154.107-1, `Architectures: amd64 arm64` | **An official Linux arm64 Chrome exists** (the brief assumed it does not): `dl.google.com/linux/direct/google-chrome-stable_current_arm64.deb` serves an arm64 .deb (141,664,564 bytes, installed about 447 MB), the repo's `binary-arm64/Packages` lists it, and `last-known-good-versions-with-downloads.json` has a `linux-arm64` build. `Release.gpg` verifies with Google's key `EB4C 1BFD 4F04 2F6D DDCC EC91 7721 F63B D38B 4796` (signing subkey FD533C07C264648F). So the choice is labelled **Google Chrome**, not Chromium. The fallback, if Google withdraws it, is Debian's `chromium` (156.0.8078.79-1~deb13u1 in trixie): one new `catalog/apps/chromium.conf` plus a line in `index.conf`, no code. |
| Visual Studio Code | Microsoft's apt repository `https://packages.microsoft.com/repos/code stable main`, package `code` 1.151.0-1797317939, `Architectures: amd64 arm64 armhf` | `code.visualstudio.com/sha/download?build=stable&os=linux-deb-arm64` redirects to `code_1.151.0-1797317939_arm64.deb` (236,761,386 bytes, SHA-256 `60c4a8f639727b73e179e742841f3acb975606746a0f907fedb2c461753af607`, identical to the repository's `Packages` entry and to the `sha256hash` of `update.code.visualstudio.com/api/update/linux-deb-arm64/stable/latest`). `InRelease` verifies with `BC52 8686 B50D 79E3 39D3 721C EB3E 94AD BE12 29CF`. |
| Cursor | Anysphere's apt repository `https://downloads.cursor.com/aptrepo stable main`, package `cursor` 3.34.23-1797264440 (arm64 deb 168,158,568 bytes, SHA-256 in `Packages`: `89194b7e5f54310cb88601a611853a962dec19422443561a2555e65ecb24ab04`) | `api2.cursor.sh/updates/api/download/stable/linux-arm64/cursor` answers with `debUrl` (`.../linux/arm64/deb/arm64/deb/cursor_3.34.23_arm64.deb`), an AppImage URL and the version, but **no checksum**, and the URLs roll with every release (a `.sha256` next to the deb is 403). The apt repository is signed, though: `InRelease` verifies with `380F F4BC DC34 A4BD 92A3 5653 42A1 772E 62E4 92D6` (key from `downloads.cursor.com/keys/anysphere.asc`). |
| Zed | GitHub release `zed-industries/zed` v1.32.0, asset `zed-linux-aarch64.tar.gz` (88,330,565 bytes) | SHA-256 `5d173bfe96b879093257d32e0aaa0d4c80911cb9ac553626a10f151d1eae1372`: the digest GitHub lists for the asset **and** the one of the file downloaded and hashed here. Unpacks to about 194 MB: `zed.app/bin/zed` (CLI), `libexec/zed-editor` (aarch64 PIE, RPATH `$ORIGIN/../lib:/usr/lib/aarch64-linux-gnu`), a few bundled libs (libxcb, libxkbcommon, libstdc++), icons and a `.desktop` file. System libraries it needs: `libasound.so.2`, glib/gio/gobject (already there with GTK). It `dlopen`s Vulkan and Wayland. The binary reads `ZED_ALLOW_EMULATED_GPU`, `ZED_WINDOW_DECORATIONS` and `WAYLAND_DISPLAY` (found with `strings`). |

## How each app is installed and how the download is trusted

Everything is data in `catalog/apps/` (`index.conf` lists the apps in display order, one `<id>.conf` each). The parser rejects an
entry as a whole when anything is off (bad hash, non-https URL, unknown group, key that does not match its pinned fingerprint,
path outside the allowed places).

| App | Method | Integrity chain |
|---|---|---|
| Firefox | apt, Debian archive | Debian's archive signature (same as every other package). |
| Chrome, VS Code, Cursor | apt, vendor repository added by AndroKern | The vendor's armored public key is **checked into `catalog/apps/keys/`**; its OpenPGP fingerprint is pinned in the app's `.conf` and verified when the catalog is read (`PgpKey.fingerprint`, no gpg needed; a unit test also compares them with `gpg`'s output). The guest gets `/etc/apt/sources.list.d/androkern-<name>.sources` with `Signed-By: /opt/androkern/share/keys/<name>.asc`, so apt checks the repository signature (and, through it, every package hash) against that key only. Updates then come with `apt upgrade`. |
| Zed | tarball downloaded by the app | Pinned URL (a release tag), size and SHA-256 in `catalog/apps/zed.conf`; the existing resumable `Downloader` verifies before the file gets its name. Unpacked with Android's tar under proot into a staging directory, checked (`zed.app/bin/zed` exists), then swapped in with one rename (the old tree is put back if that fails). Not updated by apt: a newer pin in the catalog is offered as an update (repair). |

Decisions and why:

- **Signed apt repository rather than a pinned .deb** for VS Code and Cursor: Microsoft's URLs are immutable per commit but a pin
  would go stale with every release and would need an app update to move; Cursor publishes no checksum at all. A checked-in key
  needs an app update only when a vendor rotates it. Nothing relies on TLS alone.
- **The vendors' own repository hooks are switched off** so there is exactly one source entry, owned by AndroKern and removed with
  the app: debconf answers `code code/add-microsoft-repo false`, `code code/add-copilot-command false`, `cursor cursor/add-cursor-repo
  false` (all three templates exist in the packages' control data; checked), and `/etc/default/google-chrome` with
  `repo_add_once="false"` written before the install (Chrome's postinst only adds its source when that file says `true` or does not
  exist; read in the package's postinst). Without this apt would see the same repository twice with different keys and refuse.
- Key rotation: Google's key block lists subkeys that expire 2027-01-29, 2028-01-07 and 2029-03-09; if a vendor signs with a key not in
  the file, `apt-get update` fails with NO_PUBKEY and the fix is a catalog update (new key file and fingerprint).
- The Cursor .deb postinst creates `/usr/bin/cursor` and also `/usr/bin/grok-build` (its template text says "Grok Build"); AndroKern
  only uses `/usr/bin/cursor`.

## State and migration

No schema bump. New keys, all additive and ignored by older builds:

| Key | Meaning |
|---|---|
| `addon.gui-xfce.apps` | Chosen app ids, sorted, comma separated. An **empty value means none**. **Absent means the legacy default `firefox`**: every install made before the choice existed had Firefox, so `selectedApps()` reads it that way and nothing needs to be rewritten. The key is first written when the user installs with a choice or changes it. |
| `component.app.<id>` | Installed version of a tarball app (Zed). |
| `component.gui-xfce.packages` | As before, but now the recorded list is core packages plus the chosen apps' packages. |

Add-on `version` is 13 (`catalog/addons/gui-xfce.conf`): `androkern-session` and `androkern-firefox-env` changed, and two files are new
(`androkern-app`, `androkern-apps-env`). The recorded `component.gui-xfce` version only moves the shipped scripts (`syncFiles`, by content);
it is not an apt operation. `disk.mb` of the add-on is 600 (it was 850 with Firefox); each app has its own `disk.mb`.
`docs/migrations/HISTORY.md` has the row; the upgrade matrix runs fixtures for v1-v13 (with and without a package record) plus
`addon-v13+apps-chrome-vscode`, and asserts that an install which never chose still means Firefox, one that chose keeps exactly
its choice, and no unselected app's package is ever part of the add-on.

Rules the code follows:

- `AddonRunner.effectivePackages()` = core + chosen apps. `missingPackages()` and `repair()` use it, so **repair never reinstalls an
  unselected app** (tested: a lost package record with the choice "none" still installs no browser).
- `setApps(desired)` (Settings > Desktop > Apps) installs the new apps and removes the dropped ones in one journaled operation, killable
  at any point (kill-injection test). Removal marks the app's packages `auto` (except those that were manual before the add-on, the
  base's and shell's packages, the core's and the ones other chosen apps still use) and runs `apt-get autoremove --purge`; it deletes
  the app's source entry, key, `/etc/default` file and (Zed) the unpacked tree. **`home/` is never touched**: browser profiles,
  editor settings, extensions and projects stay.
- Removing the whole desktop also removes the chosen apps the same way.
- Space checks count the chosen apps (installed size, plus the download for a tarball app).

## In the guest (proot)

Two new shipped files, both harmless with no app installed:

- `androkern-app` (`/opt/androkern/bin`, 755): `androkern-app <chrome|vscode|cursor|zed> [args]`, or through a link named like the program.
- `androkern-apps-env` (sourced by `androkern-session` after the Firefox env, under `set -eu`): every session it (a) links
  `google-chrome-stable`, `google-chrome`, `code`, `cursor`, `zed` in `~/.local/share/androkern/bin` (ahead of `/usr/bin` in PATH) for the installed apps and
  deletes the links of removed ones; (b) writes menu entries to `~/.local/share/applications` (copies of the vendors' with the `Exec` line pointing at
  `androkern-app`, marked `# androkern-managed`; a file without the mark is the user's and never touched; Zed gets one built from the
  one in its tarball with an absolute icon path); (c) when Firefox is not installed and Chrome is, makes Chrome the default browser
  (`BROWSER`, `xdg-settings`/`xdg-mime`, `~/.config/xfce4/helpers.rc` only if absent or still holding the Firefox value) once, and replaces a default that points to a
  browser that is gone. With both browsers Firefox keeps the role; the user can switch in XFCE.
  `androkern-firefox-env` is unchanged for those who have Firefox, except that `BROWSER=firefox-esr` is exported only when Firefox exists.

Flags `androkern-app` adds (Chromium-based: Chrome, VS Code, Cursor):

| Flag | Why |
|---|---|
| `--no-sandbox` | Chromium's sandbox needs user namespaces or a setuid helper; proot has neither, so the app aborts at start without it. The guest (Android app sandbox + proot) is the isolation boundary, as for Firefox (`PHASE6-FIREFOX.md`). Chrome shows its "unsupported command-line flag" bar. Opt back in: file `~/.config/androkern/<id>-sandbox`. |
| `--disable-dev-shm-usage` | Keep shared memory in /tmp; `/dev/shm` under proot can be small or missing. |
| `--password-store=basic` | No keyring daemon exists; otherwise the app waits for one. |
| `--ozone-platform=wayland --enable-features=UseOzonePlatform --enable-wayland-ime` | Wayland client of our compositor (text input goes through its text-input protocol). `--ozone-platform=x11` when `~/.config/androkern/<id>-x11` exists or there is no Wayland socket. All features go in **one** `--enable-features` (Chromium honours only the last). |
| `--disable-gpu` | The default, like Firefox's software WebRender: software rendering. |
| `--use-gl=angle --use-angle=vulkan --ignore-gpu-blocklist` + feature `Vulkan` | Only when `androkern-gpu-env` selected `turnip-zink` (it exports `ANDROKERN_GPU`, and honours `gpu-off`) **and** the file `~/.config/androkern/apps-gpu` exists. Experimental opt-in. |
| `--no-first-run --no-default-browser-check` | Chrome only. |

Zed (no sandbox, no Chromium flags): `ZED_ALLOW_EMULATED_GPU=1` unless the GPU stack is in use and `apps-gpu` exists (Zed refuses to start without a
real Vulkan device otherwise; `mesa-vulkan-drivers` is in its package list for lavapipe); `zed-x11` hides `WAYLAND_DISPLAY` to force X11.
Extra arguments for any app: `~/.config/androkern/<id>-flags`, one per line.

## To verify on device

1. Each app starts at all under proot: Chrome, VS Code, Cursor (Electron; `--no-sandbox` is the expected requirement, not proven) and Zed.
2. `apt-get update` accepts the `.asc` `Signed-By` files and the three repositories (apt 3.0 with sqv should; Google's key has expired subkeys, which sqv ignores).
3. The debconf answers and `/etc/default/google-chrome` really stop the vendors' own source entries (`ls /etc/apt/sources.list.d` shows only `androkern-*`), and that `debconf-set-selections` for a template of a package not yet installed is accepted.
4. Rendering: software (`--disable-gpu`) is usable; `apps-gpu` with Turnip works or crashes (our compositor offers no dmabuf; Chromium's Wayland GPU path may need it); text input through `--enable-wayland-ime`; touch.
5. Zed: Vulkan device found (lavapipe, then Turnip), window opens on Wayland, tarball swap and `libasound2t64`; `ZED_WINDOW_DECORATIONS` may be needed if the inner window manager draws no decorations.
6. Removal: `apt-get autoremove --purge` removes the app and its now-unused libraries but nothing the desktop needs; the app disappears from the menu (`androkern-apps-env` runs at the next desktop start, so a stale menu entry for a removed app can remain until then).
7. Cursor and VS Code `code` / `cursor` CLI wrappers forward the extra flags to the Electron process they spawn.
8. Sizes: the estimates (Firefox 250, Chrome 450, VS Code 700, Cursor 700, Zed 300 MB) come from the packages' Installed-Size and the unpacked tarball, not from a device.

## Not done / decisions for the owner

- Chrome, VS Code and Cursor are proprietary freeware installed from the vendors' servers at the user's request; nothing is shipped in the
  APK. `THIRD_PARTY_NOTICES.md` is generated and its check rejects proprietary licenses, so they are not listed there; `docs/SECURITY.md` has a section. Whether
  the F-Droid flavor needs an anti-feature label (NonFreeAdd) is the owner's call.
- Editors are one-at-a-time in the picker (as specified); the data model and `setApps` allow several, and a state with several is preserved until the user picks.
- Not offered: Chromium. Chrome's arm64 build exists, so it is not needed; see the fallback above.
