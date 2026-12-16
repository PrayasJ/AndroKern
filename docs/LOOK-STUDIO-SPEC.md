# Look Studio: engine, catalog, guest contract (spec v1.1)

Status: **implemented** in `installer/.../look/`, `installer/.../catalog/Looks.kt`, `catalog/looks/`, `runtime/session/androkern-look` and `app/.../setup/look/LookController.kt`. Contract for the three builders: engine (this document), Compose UI (`app/.../setup/look/**`), compositor chrome (`compositor/src/**`, `docs/PHASE9-CHROME.md`).
Option research and sizes: `docs/LOOK-OPTIONS.md` (verified against the trixie arm64 index). Theme facts: `docs/XFCE-THEMES.md`. Section 10 says what was verified here and what only a device can answer.

## 0. Idea in one paragraph

After the base install and the desktop add-on, setup offers an optional **Make it yours** step. The user mixes options **per area** (appearance + accent, widgets, icons, cursor, fonts, panel, window title bars, wallpaper, terminal colours, apps) and sees each change on the **real desktop** (live apply into the running session; the compositor chrome through one JNI call). **Done** commits, **Skip** commits the defaults (the *AndroKern* look).
**Nothing is bundled.** Only the add-on core ships the defaults; every other option's packages or pinned download are fetched **when the user selects it**, with live progress, cancel, retry and a size shown before. Everything fetched only to preview is cleaned up (cache) and, unless kept, removed again (packages).
Existing installs are never changed silently: until `look.done` or `look.skipped` exists the guest has no `look.conf` and keeps today's desktop.

## 1. Areas

| Area id | Title | What it sets | Apply | Default option |
|---|---|---|---|---|
| `appearance` | Light or dark | `dark`, `light`, `auto` (follows the phone; the UI passes `systemDark`) | **live** | `dark` |
| accent (a value, not an area) | Accent colour | `look.accent=#RRGGBB`; ten catalog accents with a dark and a light hex (`accents.conf`), or any custom hex | GTK3 generated theme + panel + chrome live; **libadwaita: colour scheme live, accent after the app restarts** (10.1) | green `#3DDC97` dark / `#0B7A52` light |
| `gtk` | Widgets (GTK theme) | `androkern` (generated), `adwaita`, `orchis`, `arc`, `greybird`, `breeze`, `nordic`, `nord`, `catppuccin`, `dracula`, `gruvbox`, `high-contrast` | **live** | `androkern` |
| `icons` | Icons | `adwaita`, `papirus`, `elementary`, `tango`, `numix`, `breeze`, `suru`, `faenza` | live | `adwaita` |
| `cursor` | Cursor | `adwaita`, `dmz-white`, `dmz-black`, `breeze`, `bibata-classic`, `bibata-ice`, `whiteglass` + `look.cursor.size` | live for GTK clients, other clients on their next start | `adwaita` |
| `font` | UI font | `inter`, `noto-sans`, `roboto`, `open-sans`, `dejavu-sans`, `lato`, `source-sans`, `cantarell` + `look.font.size` | live (GTK) | `inter` |
| `mono` | Code font | `jetbrains-mono`, `dejavu-sans-mono`, `fira-code`, `hack`, `cascadia-code` + `look.mono.size` | live (terminal through xfconf) | `jetbrains-mono` |
| `panel` | Panel layout | `bottom-bar`, `top-bar-dock`, `taskbar-centered`, `gnome-top`, `classic-top`, `minimal-bar`, `tablet-xl`; sizes follow `touch` (S/M/L = 48/56/64) | live (panel is asked to quit, rewritten, started again) | `bottom-bar` |
| `chrome` | Window title bars | `androkern`, `windows`, `mac`, `gnome`, `material`, `flat-thin`, `classic`, `tablet-xl`, `high-contrast` + per-key overrides | live through `nativeSetChromeTheme`; no guest | `androkern` |
| `wallpaper` | Wallpaper | generated SVG gradients/patterns, a light and a dark variant each | live | `androkern` |
| `terminal` | Terminal colours | `androkern` (dark+light), `nord`, `catppuccin-mocha`, `catppuccin-latte`, `dracula`, `gruvbox-dark`, `gruvbox-light`, `solarized-dark`, `solarized-light`, `one-dark`, `github-dark`, `github-light`, `tango`, `tokyo-night` | live | `androkern` |
| `apps` | Apps | the existing `catalog/apps` choice via `AddonRunner.setApps`; not an engine area | n/a | Firefox |
| `desktop` | Desktop | `xfce` only; the id is reserved for LXQt (`docs/PHASE9-LXQT.md`) | restart desktop | `xfce` |

`touch` (`S|M|L`) is a value: panel 48/56/64, desktop icons 48/64/80, GTK minimum control sizes (touch CSS), L adds 2 pt to the UI font unless a size is set. Default `M`.

## 2. Catalog data (`catalog/looks/`)

```
index.conf                   area=<id> lines in display order
accents.conf                 accent=<id>|<name>|<#hex for dark>|<libadwaita accent name>|<#hex for light>
<area>/index.conf            title= note= live=live|restart-apps|restart-desktop default=<id> option=<id> (file order = popularity rank)
<area>/<id>.conf             one option (key=value, repeated keys make lists)
data/adwaita.scss            GTK 3.24 Adwaita sources in ONE file with @@placeholders@@ (tools/looks/bundle_adwaita_scss.py), LGPL-2.1-or-later
data/panel/<id>.panel        panel layouts (one xfconf property per line)
```

`tools/looks/gen_catalog.py` writes the option files and layouts from tables (palettes, sizes from the arm64 `Packages` index); edit the generator, then regenerate.

Option keys: `id area title note rank licence source swatch(2-4 #hex) package(repeated) download=url|sha256|size|guest-dir disk.mb download.mb file=src|guest-path|mode builtin=1 forces.appearance=dark|light requires/conflicts/suggests=<area>:<id> accent=free|adw-only|fixed r.<recipe key>`.

* `builtin=1`: needs nothing beyond the add-on core packages (its `package=` lines, if any, are core, which a test enforces). The **default of every area is builtin**, so Skip works offline.
* `download`: `.tar.xz`/`.tar.gz` only, https, 64-hex sha256 + size, unpacked in the guest into `/usr/share/themes`, `/usr/share/icons` or `/usr/share/fonts/truetype`. Options with a `.tar.xz` also list `xz-utils` (the guest's `tar` needs `xz`).
* `accent`: `free` = the accent recolours the generated theme; `adw-only` = only libadwaita, the panel highlight and the chrome (a packaged skin's colours are compiled in); `fixed` = the option decides (high contrast).
* Parser safety (tested): bad package names, non-https or non-whitelisted downloads, a `file=` outside `/opt/androkern/share/looks/`, a recipe value with `' " ` $ \` or control characters, repeated scalar keys, unknown `requires` targets, a default that is not an option: the **option is rejected as a whole**; unknown keys are ignored (forward compatible).

What the catalog deliberately does **not** contain: options that need a CI-built archive (Colloid, WhiteSur, Fluent, Tela, Phinger: `docs/LOOK-OPTIONS.md` 14 `ci` rows), Debian wallpaper packs, Noto Color Emoji, `docklike`. Add them when the pinned archive exists; no code change is needed (a new `.conf`).

## 3. State (`state/state.properties`; additive, **no schema bump**)

| Key | Value |
|---|---|
| `look.<area>` | option id, for `appearance gtk icons cursor font mono panel chrome wallpaper terminal desktop`; absent = the area default |
| `look.accent` | the chosen colour (a catalog accent's dark or light hex, or custom); absent = the theme's own default |
| `look.touch` | `S` `M` `L` (absent = `M`) |
| `look.font.size`, `look.mono.size`, `look.cursor.size` | integers; absent = the option's default |
| `look.chrome.<key>` | one `chrome.v1` override (whitelisted keys, section 7) |
| `look.done` / `look.skipped` | `1` after Done / Skip |
| `look.installed` | sorted `area:id` list of options whose packages/downloads the engine installed |
| `look.pkgs.<area>.<id>`, `look.files.<area>.<id>` | what was installed (packages; top-level entries unpacked into the guest), so removal works even if the catalog changes |
| `look.preview` | `area:id` installed since the last commit/revert (candidates for "remove unless kept") |
| `look.wanted` | an install that was interrupted or failed retryably: its partial download is kept for a resume |
| `look.data` | timestamp of the last data sync |

Preview (uncommitted) choices live only in the engine's memory and in the guest's `applied.conf`. A kill mid-preview leaves the committed state untouched; the guest re-applies `look.conf` at the next session start. Unknown keys and unknown option ids from a newer build are preserved, never interpreted. Fixtures `addon-v14+look-done` and `addon-v14+look-skipped` in the upgrade matrix prove the add-on runner's refresh and repair leave all of it alone. The guest-side files: `~/.config/androkern/look.conf` (committed), `~/.androkern/look/` (applied set, stamps, values we wrote), `~/.local/share/themes/AndroKern-*`, `~/.local/share/androkern/looks/`.

## 4. Kotlin API (`dev.androkern.installer.look`)

Host-tested JVM code. The UI depends on `LookEngine`, `LookCatalog`/`LookChrome` and the data classes of `LookEngine.kt`; the app-side wrapper is `app/.../setup/look/LookController.kt` (one worker thread, Compose state `progress`, `busy`, `lastResult`, `revision`).

### 4.1 Read (cheap, no guest access, any thread)

`areas(): List<AreaView>` (each option: `InstallState` BUILTIN/INSTALLED/NOT_INSTALLED, selected, committed, `blocked` reason, `previewedOnly`), `selection()`, `committed()`, `status()` (NotConfigured / Configuring / Done / Skipped), `chromeThemeText()`, `plan(area, option)` (pure: what would be installed, `sideEffects` such as "Dracula only has a dark variant, so Appearance switches to dark", or `refused`), `quote(area, option, simulate)` (**size before selecting**: catalog numbers, or the exact `Need to get` / `After this operation` of `apt-get -s install` plus the package list of the dependency closure when the guest answers), `sessionEnv()` (`ANDROKERN_SCHEME` for `auto`), `removable()`, `previewedUnused()`.

### 4.2 Change (blocking: call from the worker; `LookController` does)

`select(area, option, listener)`, `setAppearance(value)`, `setAccent(hex?)`, `setTouch(S|M|L)`, `setSize(kind, value?)`, `setChrome(key, value?)`, `setSystemDark(dark)` (re-applies only for `auto`), `resetToDefault()`, `cancel()` (any thread).
`select` is journaled (`look-select-<area>-<id>-<ms>`) and resumable, in order:

1. `plan`: requires / forced appearance / conflicts. A refusal returns `ok=false`, `error.kind=REFUSED`, a plain sentence.
2. **Preflight**: `quote` (simulated when possible) then free space = download + installed + 150 MB, re-checked **at install time** (`InsufficientSpaceException` -> `NO_SPACE`).
3. Packages: `snapshot of manual packages` (same file the add-on runner keeps), `dpkg --configure -a`, `apt-get update`, **`--download-only`** (stage DOWNLOADING with the `Get:` lines) then **install from the archives** (stages UNPACKING, INSTALLING). Only that option's packages are named.
4. Pinned downloads: `Downloader` (resumable, https, sha256 + size verified; stages DOWNLOADING then VERIFYING), copy into `rootfs/var/tmp/androkern-look/`, guest `tar -xf` into a staging tree, entries moved into the destination (recorded in `look.files.*`), the recipe's `check` file must exist.
5. `syncData()` then the guest apply as a **preview** (stage APPLYING); then `LookListener.chrome(text)`.
6. **Cleanup** (stage CLEANING), always, also on failure and cancel (3.1 below).

Guarantees: a failed or cancelled `select` leaves the previous selection active (in memory and in the guest); an option that is not selected is never installed by repair.

### 4.3 Progress, errors, retry (what the UI shows)

`LookProgress(option, stage, detail, bytesDone, bytesTotal, bytesPerSec, itemIndex, itemCount, packages)`; stages `RESOLVING, DOWNLOADING, VERIFYING, UNPACKING, INSTALLING, APPLYING, CLEANING, DONE`. Example: `Downloading 1 of 7 'papirus-icon-theme'`, `4.1 of 21.6 MB at 3.2 MB/s`. `itemCount` is the number of packages the simulation said (0 if unknown); `bytesTotal` is apt's `Need to get`. `LookListener.line(text)` forwards the raw apt/tar lines for a detail view.
Errors are `LookError(kind, message, retryable)`: `NO_NETWORK` (retryable), `NO_SPACE` (retryable after freeing space), `CHECKSUM` (file discarded; retry downloads again), `CANCELLED`, `PACKAGE_MANAGER`, `GUEST`, `REFUSED`, `OTHER`. **Retry = call the same `select` again**: a resumable partial download continues where it stopped; the install steps are idempotent. **Cancel** is immediate while downloading; during an apt step it takes effect when that step returns (the process runner cannot kill a running apt).

### 4.4 Lifecycle

* `commit(keepForLater, listener)`: persists state, guest `commit`, `look.done=1`, then **options installed only for previewing and not selected are removed** (`apt-mark auto` + `autoremove`, pinned trees deleted) unless in `keepForLater`. The UI offers a **"Keep for later"** toggle per entry of `previewedUnused()`; default = remove. Returns `CommitResult(removed, kept)`.
* `revert(keepForLater)`: back to the committed look (guest `revert --live`, chrome re-sent), same removal of preview-only installs.
* `skip()`: commits the defaults, `look.skipped=1`; installs nothing.
* `remove(refs)`: releases packages not needed by the add-on, the shell, chosen apps, built-in options or another installed option; deletes recorded unpacked entries; **never removes a selected option and never touches home**. The UI calls it for `removable()` ("Free N MB") and for a preview option the user switched away from (the UI may wait a grace period).
* `repair()`: reinstalls missing packages/files of **installed** options only, resyncs data, reapplies the committed look, cleans leftovers. `AddonRunner.repair()` is unchanged and independent.
* `recover()`: at app start after a crash: aborts open `look-*` journal entries, deletes leftovers (a partial download only while `look.wanted` says a retry is wanted), reports `Recovery(cleanedBytes, interruptedOps, pendingRetry, previewLeft)` so the UI can offer "resume" and "remove previewed options".
* `syncData()`: writes the shipped option data (all confs, `adwaita.scss`, panel layouts, ~0.5 MB of text) into `/opt/androkern/share/looks/` atomically when it differs; not add-on files, so a palette change never bumps the add-on version.
* Before removing the desktop add-on call `LookController.removeAllForAddonRemoval()`.

### 4.5 Cache cleanup (journaled, idempotent, also in repair and the doctor)

After every apply, on cancel, on failure, at `recover()` and in `repair()` the engine deletes **on the host side** (the rootfs is a plain directory): `.deb` files in `rootfs/var/cache/apt/archives` that were not there before the operation (all of them when the before-set is unknown, e.g. after a crash; the directory has no other user, and the add-on runner `apt-get clean`s it too), `archives/partial/*`, the staging tree `var/tmp/androkern-look`, finished tarballs `downloads/look-*`, and `.part` files except while `look.wanted` asks for a resume. Installed theme/icon/font files stay: they are what is applied. `home/` is never touched. The generated GTK theme in the home is the user's applied look, and sassc leaves no intermediates (a failed build's `.build.*` temp dir is removed). **Doctor check `look-cache`** (`lookCacheCheck(engine)`, `LookController.doctorChecks()`) reports leftover bytes; the fix is `engine.cleanLeftovers()`.

## 5. Guest contract: `/opt/androkern/bin/androkern-look`

```
androkern-look boot                      session start inside the D-Bus session: records the environment (DBUS address, DISPLAY, ...) for live applies, then `session`
androkern-look session                   apply look.conf (never fatal, exit 0; no look.conf = nothing happens)
androkern-look late                      second pass after xfdesktop wrote its monitor keys (wallpaper, terminal)
androkern-look apply [--live] [--preview] [--no-panel-restart] key=value ...
androkern-look commit | revert [--live] | status | env | strip
```

**Keys**: `appearance` (`dark|light|auto`), `scheme` (`dark|light`, the resolved value, needed for `auto`), `accent` (`#RRGGBB`, already resolved for the scheme), `gtk icons cursor font mono panel wallpaper terminal` (option ids), `touch`, `font.size mono.size cursor.size`, `decoration` (`left|right`, from the chrome button side). Values may only contain `[A-Za-z0-9#._,:; -]`, keys `[a-z.]`; anything else is refused with status 2 and nothing runs. Ids that fail the id pattern fall back to the area default. **No `eval`, no shell expansion of input** (a test asserts the script has no `eval`).
**Output lines** for the app: `look.session=live|none`, `look.restart=<tokens>` (`libadwaita` = accent or palette block changed; `gtk3-css` = touch sizes of an installed skin), `look.warn=<text>` (a missing theme/icon/font keeps the previous value), `look.user-override=<channel/key>`, `look.accent`, `look.scheme`, `look.gtk-theme`, `look.result=ok`.

**Semantics**

* **Idempotent**. The generated theme is named `AndroKern-<id>-<hash of palette, accent, scheme, touch, sources>`; if that directory exists nothing is compiled. A changed name is also what makes GTK reload the theme live. Older generated dirs are pruned (the current and one previous stay).
* **Preview** (`--preview`) applies without writing `look.conf`; `commit` writes it; `revert` re-applies it. Every session start applies `look.conf`, so an interrupted preview heals itself.
* **Live** (`--live`): reads `$XDG_RUNTIME_DIR/androkern-session.env` (allowlisted variables only), so `xfconf-query`, `gsettings` and the panel talk to the running session. Without a bus only files are written; `session` completes the rest at the next start.
* **Never overwrites user edits**: shared files (`gtk-3.0|4.0/settings.ini`, `gtk-3.0|4.0/gtk.css`) only inside marker blocks (a new block goes to the top of CSS and right after `[Settings]`, so the user's own rules and keys win); a symlinked file is the user's and is skipped; the one-line `gtk-icon-theme-name=Tango` file the session used to write is recognised as ours and replaced; xfconf keys are written when empty, when we never wrote them (xfconf's shipped defaults are not a user choice), or when they still hold what we last wrote; otherwise kept and reported as `look.user-override`. The panel layout is rewritten only when the **layout choice, touch size or scheme changes** (a stamp), so panel tweaks survive restarts. The wallpaper and terminal colours are explicit choices and are applied whenever they change.
* **Failure is never fatal**: exit 0 for per-area problems; 2 only for invalid arguments.

### 5.1 Recipe keys (`r.*` in the option conf; the script has no per-option branches)

| Area | Keys |
|---|---|
| `gtk` | `kind=generated` (compile `adwaita.scss` with `sassc` from `palette.dark|light`) or `installed` (`theme.light`, `theme.dark`); `palette.dark|light=name:#hex;...` (14 Adwaita colours); `accent.default.dark|light`; `libadwaita=stock` (no named-colour block); `prefer-dark` |
| `icons` | `theme` (+ `theme.dark|light`), `check` (path that must exist), `composite=1` + `fallback` (a two-line `AndroKern-<theme>` index so libadwaita's `-symbolic` icons fall back to Adwaita) |
| `cursor` | `theme` (+ variants), `size`, `check` |
| `font`, `mono` | `family`, `size`, `check` |
| `panel` | `layout` (file in `/opt/androkern/share/looks/panel/`: `property|type|value`, array = `a|int:1,2`; `{SIZE} {ICON} {DESK} {DARK}`), `position` |
| `wallpaper` | `kind=gradient|solid|pattern`, `dark.c1..c3`, `light.c1..c3`, `pattern=waves|dots|grid`; the SVG is generated into `~/.local/share/androkern/looks/wallpaper-<hash>.svg` |
| `terminal` | `bg fg cursor palette` or `dark.*` / `light.*` (16 colours `;`); the default scheme uses the accent as cursor |
| `chrome` | `chrome.<chrome.v1 key>` (read by the engine, not the guest) |

## 6. Session hooks (`androkern-session`, add-on v14)

1. exports `GSETTINGS_BACKEND=keyfile` and `ANDROKERN_BIN`, and `eval`s the output of `androkern-look env` (`XCURSOR_THEME`, `XCURSOR_SIZE` from the committed look, only for an installed theme);
2. the old one-time `gtk-icon-theme-name=Tango` write only happens when there is no `look.conf`;
3. inside `inner_cmd`, after the D-Bus session exists and **before** `xfdesktop`/`xfce4-panel`: `androkern-look boot`; then `xfsettingsd` (only when `DISPLAY` is set, i.e. Xwayland is up; `~/.config/androkern/no-xfsettingsd` turns it off); then `xfdesktop`, `xfce4-panel`, and `androkern-look late` after 6 s.
4. The app passes `ANDROKERN_SCHEME` (`LookEngine.sessionEnv()`) through `DesktopSession.command` when appearance is `auto`.

## 7. Compositor chrome contract (`chrome.v1`)

The engine produces one UTF-8 `key=value` text (keys and ranges: `docs/PHASE9-CHROME.md`) and the app calls `DesktopHost.setChromeTheme(text)` (remembered, re-applied on start; an **empty text resets** to the built-in look). `LookListener.chrome(text)` fires after every change; `LookController` forwards it to the host.
Colours are **derived** from the selected widget theme's palette: `headerbar_color` -> `title.active`, `bg_color` -> `title.inactive`, `borders_color` -> `title.border`, `fg_color` -> `title.text`/`button.glyph`, `error_color` -> `button.close.bg`, the resolved accent -> `stripe.accent`, `snap.preview` (20 %), `switcher.card.active`. The preset (`chrome/<id>.conf`, `r.chrome.*`) supplies geometry and style; the user's `look.chrome.<key>` win. Overridable keys: `title.height.touch|pointer`, `grab.touch|pointer`, `button.size.touch|pointer`, `button.side`, `button.order`, `button.style`, `stripe`, `radius`, `shadow`, `shadow.color`, `border.width`, `focus.ring`, `title.text.align|size`.
`button.side` also becomes `gtk-decoration-layout` (`decoration=` to the guest) so SSD and CSD windows agree.
**What the compositor really draws** (the catalog texts promise nothing more): no title text, `radius` rounds the top corners of the bar only, `shadow` is stepped rectangles (no blur), the snap overlay is a colour, `csd.*` is ignored.

**Recommended flow for the setup screen** (`LookController.beginPreview / endPreview`): start the compositor -> attach the surface -> `setChromeTheme(engine.chromeThemeText())` -> `setChromePreview(true)` (demo windows) -> every `LookListener.chrome` updates the theme -> `setChromePreview(false)` **before the real session starts** -> `sendCommittedChrome()` at each desktop start. `resetChrome()` sends an empty text.

## 8. Defaults (the *AndroKern* look)

`appearance=dark`, accent green, `gtk=androkern`, `icons=adwaita`, `cursor=adwaita` 32, `font=inter` 11, `mono=jetbrains-mono` 11, `panel=bottom-bar`, `chrome=androkern`, `wallpaper=androkern`, `terminal=androkern`, `touch=M`, apps as chosen in the desktop card. A test asserts every default is `builtin` and needs only add-on core packages.

## 9. Add-on v14: what changed

New core packages: `sassc`, `libglib2.0-bin` (the `gsettings` tool), `gsettings-desktop-schemas`, `adwaita-icon-theme-legacy`, `fonts-inter`, `fonts-jetbrains-mono`, `xfce4-whiskermenu-plugin` (about 41 MB installed, 9 MB download). **Deliberately not added:** `dconf-service` (the keyfile backend needs no daemon, 10.2), any `xdg-desktop-portal*` (10.3), `xfce4-settings` (already part of `xfce4`), Qt platform themes (no Qt app in the catalog). New file: `androkern-look`. `androkern-session` hooks (section 6). `disk.mb` 600 -> 650. `docs/migrations/HISTORY.md` row and two fixtures; no schema bump.

## 10. Live apply: research and what was verified

Verified with the **real** tools in the render rootfs (Debian 13.8 amd64 userland, Xvfb, private D-Bus; `~/.cache/androkern-themes`): real `sassc` 3.6.1, `gsettings` with the keyfile backend, `xfconf-query`, `xfsettingsd`, `xfce4-panel` 4.20.4, `xfdesktop`, `xfce4-terminal`, `gtk3-widget-factory`, `adwaita-1-demo` (libadwaita 1.7.6). Evidence image: `docs/look-studio/live-apply-x11.png` (AndroKern dark, Nord light, Catppuccin dark, Orchis dark changing under running windows) and `live-apply-panel-wallpaper.png`.

### 10.1 Who listens, and how live it is

| Client | How it learns | Live? | Verified |
|---|---|---|---|
| X11 GTK clients (Xwayland) | XSETTINGS from `xfsettingsd` (xfconf `xsettings` channel) | **yes** | **yes**, theme, font, icon changes in running `gtk3-widget-factory` |
| GTK 3 on Wayland | `gdkscreen-wayland.c` watches `org.gnome.desktop.interface` GSettings; `settings.ini` is the lower-priority fallback | yes, if the backend notifies | backend notification verified (below); **Wayland client itself not testable here** |
| GTK 4 on Wayland | GSettings (no portal) | yes for theme/icons/cursor/font | source-level |
| libadwaita | `AdwSettings`: with no portal, GSettings `color-scheme` | **colour scheme live** | **yes**: the `adwaita-1-demo` window flips light<->dark while running |
| libadwaita accent | portal `accent-color` only; **GSettings `accent-color` is not read** by 1.7.6, the named-colour block in `gtk-4.0/gtk.css` is read at start | **no: after the app restarts** (`look.restart=libadwaita`) | **yes** (screenshot diff after setting `accent-color` was empty) |
| xfce4-panel | xfconf (layout: quit, reset, write, start again), GTK theme | yes | **yes** (`bottom-bar` -> `top-bar-dock` -> `taskbar-centered` in a running session) |
| xfdesktop wallpaper, desktop icon size | xfconf | yes | **yes** (SVG generated per scheme, changed live) |
| xfce4-terminal colours and font | xfconf channel `xfce4-terminal` | yes | **yes** (open terminal changed through four schemes) |
| Firefox, Chrome, Zed, VS Code | GTK at start (Firefox reacts to a theme change in part) | **restart apps** | not tested |
| Qt | env at start | restart | n/a |

So `LiveMode` per area is `LIVE` for everything except the **accent in libadwaita apps** (the result carries `restartApps=["libadwaita"]`), the **touch sizes of an installed skin** (`gtk3-css`), and **non-GTK clients** (browsers, editors: the UI should say "applies to apps you open next").

### 10.2 Settings backend: GSettings `keyfile`, no dconf-service

`GSETTINGS_BACKEND=keyfile` (exported by `androkern-session` and by `androkern-look` itself) stores GSettings in `~/.config/glib-2.0/settings/keyfile`. **Verified**: a running reader (`Gio.Settings`, `changed` signal) receives changes made by *another process* (`gsettings set`) with no daemon running. This replaces the proposed `dconf-service` + `dbus` activation and works inside proot. It needs `gsettings-desktop-schemas` (schemas) and `libglib2.0-bin` (the CLI), both now core. A caveat of the backend: all GSettings users in the session share that one file; apps started from a terminal outside the session need the variable too (the user's login shell does not set it: unverified for non-session processes).
`xfsettingsd` (xfce4-settings 4.20.1) **mirrors xfconf `xsettings` into the same keyfile** (verified: it wrote `gtk-theme`, `icon-theme`, `font-name`, `cursor-*` and `gtk-key-theme`, `cursor-blink*` defaults), so the script writes both with identical values; with no Xwayland `xfsettingsd` is not started and the direct `gsettings` writes carry GTK 3/4/libadwaita.

### 10.3 Portal

None is installed and none is needed for scheme, theme, icons, cursor, font. A tiny `org.freedesktop.portal.Desktop` shim (Settings: `org.freedesktop.appearance` `color-scheme` and `accent-color`) would make the libadwaita **accent live**; it needs a D-Bus service in a language the guest has (Python adds ~30 MB), so it is **not built**. Open item, spec-ready.

### 10.4 What the script does on a real tree (summary of the run)

Generated `AndroKern-androkern-<hash>`, `-nord-`, `-catppuccin-` themes compile in about 0.3 s each (171 kB CSS); GTK 3 clients loaded them live; `gtk-4.0/gtk.css` blocks were written once each; the panel layout keys went through `xfconf-query` (arrays with `-a -t int -s ...`) and the panel re-created its launchers from the `.desktop` ids; `xfdesktop` followed the wallpaper key. One bug found by the run and fixed: `xfce4-panel -q` **hangs when no panel runs** (it starts one), so the script only calls it when a process named `xfce4-panel` exists (read from `/proc`, no `procps` needed). Another: xfconf ships default values for `xsettings` (Greybird, DejaVu), which must not be mistaken for a user's choice: the first write overwrites, later writes respect a changed value.

### 10.5 NOT verifiable here: needs the device

1. GTK 3 and GTK 4/libadwaita clients under **our Wayland compositor** reacting to the keyfile (no Wayland compositor exists on the research host; `weston`, `sway`, `cage`, `labwc` absent).
2. `xfsettingsd` against a rootless Xwayland whose window manager is our compositor (it printed "No window manager registered" under Xvfb and still worked).
3. inotify on the keyfile inside proot (bwrap is an ordinary Linux user namespace; proot rewrites paths with ptrace).
4. `xfdesktop` monitor key names under our layer-shell output (the script seeds `monitor0`/`monitorscreen` and repeats the pass 6 s later through `late`; names that the real desktop uses decide whether the wallpaper shows).
5. The panel's behaviour when asked to quit and restarted inside `bash -c ... wait` (`inner_cmd` waits for xfdesktop too, so the session survives; panel exits with a new process group member).
6. Launcher desktop ids (`xfce4-terminal-emulator.desktop`, `thunar.desktop`, `xfce4-web-browser.desktop`) exist in the guest (they do in Debian 13; a missing id shows no icon).
7. Pixel results of the compositor chrome presets (`docs/PHASE9-CHROME.md` lists its own).
8. Real `apt-get` output of `--download-only` and `-s` in the guest (parsers are written from Debian 13 apt 3.0 output; the fake guest produces the same line shapes). Cancel during a running apt step has no effect until the step ends.
9. The `Papirus`/`Bibata`/`Nordic` installs end to end (sizes and pins are from the index and from `docs/LOOK-OPTIONS.md`; Nordic's pin was re-verified there).

## 11. Tests

`installer`: `LooksCatalogTest` (shipped data, safety refusals, defaults builtin, placeholders, panel strings, chrome promises), `LookScriptsTest` (apt parsing, error classes, script validation), `LookRunnerTest` (plans, quotes, installs with cache assertions, failures: no network / checksum / cancel / no space / package manager, commit / keep-for-later / revert / skip / removal protection, accents, chrome text, doctor check, repair), `LookScriptTest` (the real script under bash with stub tools: idempotence, marker blocks, user edits, symlinks, live xfconf/gsettings, panel order, wallpaper, terminal, preview/commit/revert, strip, hostile input), `LookKillInjectionTest` (the data directory frozen at every guest command and download step of install, commit-with-removal and preview; recovery leaves no cache, journal is closed, a retry converges to the uninterrupted state), upgrade matrix fixtures v14. After every apply the tests assert apt archives, `downloads/look-*` and the staging tree are empty.
Run: `. scripts/env.sh; ANDROID_HOME=/home/prayas/Android/Sdk ./gradlew --offline :installer:test :app:testGithubDebugUnitTest`.

## 12. Not done / next

CI-built options (Colloid, WhiteSur, Fluent, Tela, Phinger: pin the CI archive's sha256, add a `.conf`), wallpaper packs and Noto Color Emoji (need a recipe kind for package-provided files), `docklike` once the compositor exports toplevels, the portal shim for a live libadwaita accent (10.3), appearance schedule, the LXQt `desktop` option, UI wiring of `lookCacheCheck` in the doctor page and the in-app open-source list entry for the generated Adwaita sources (`OpenSourceLicenses.kt`, UI-owned).
