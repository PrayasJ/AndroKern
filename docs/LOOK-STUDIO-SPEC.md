# Look Studio: engine, catalog, guest contract (spec v1)

Status: **contract for the three builders** (engine = this document's author; Compose UI = `app/.../setup/look/**`; compositor chrome = `compositor/src/**`).
Sections 1-9 are decided and implemented in `installer/` + `catalog/looks/` + `runtime/session/androkern-look`; section 10 is the research on live apply
(what was verified here and what only a device can answer). Facts about the themes come from `docs/XFCE-THEMES.md`; option research from `docs/LOOK-OPTIONS.md` when it exists.

## 0. Idea in one paragraph

After the base install and the desktop add-on, setup offers an optional **Make it yours** step. The user mixes options **per area** (appearance, accent, GTK theme, icons, cursor,
fonts, panel layout, window chrome, wallpaper, terminal colours, apps) and sees each change on the **real desktop** (live apply into the running session; the compositor chrome
through one JNI call). **Done** commits, **Skip** commits the defaults (the *AndroKern* look). Nothing is installed except the packages of the options the user actually picks.
Existing installs are never changed silently: until `look.done`/`look.skipped` exists the guest keeps today's behaviour (no `look.conf`, nothing applied).

## 1. Areas

| Area id | Title | What it sets | Apply | Default option |
|---|---|---|---|---|
| `appearance` | Light / dark | `dark`, `light`, `auto` (auto = the app's own light/dark; the UI passes the resolved value) | **live** (GTK3/4/libadwaita through GSettings, X11 clients through XSETTINGS, panel `dark-mode`) | `dark` |
| accent (not an area, a value) | Accent colour | `look.accent=#RRGGBB` from `catalog/looks/accents.conf` or custom hex | GTK generated themes + libadwaita: **live approx, exact after app restart** (see 10) | `#3DDC97` |
| `gtk` | Widgets (GTK theme) | `androkern` (generated, accent-aware), `adwaita` (stock), `orchis`, `arc`, `greybird`, `nordic`, `nord`, `catppuccin`, `dracula`, `gruvbox`, `high-contrast` | live for GTK3/4 (theme name change), user-CSS parts after restart | `androkern` |
| `icons` | Icons | `adwaita`, `papirus`, `elementary`, `tango`, ... | live (GTK reloads icon theme), panel after restart of panel (done by the engine) | `adwaita` |
| `cursor` | Cursor | `adwaita`, `dmz-white`, `dmz-black`, ... + `look.cursor.size` | live for GTK Wayland/X11 clients, rest on next start of the app | `adwaita` |
| `font` | UI font | `inter`, `noto-sans`, `roboto`, `open-sans`, `dejavu-sans`, `cantarell` + `look.font.size` | live (GTK) | `inter` |
| `mono` | Monospace font | `jetbrains-mono`, `dejavu-sans-mono`, `fira-code`, `hack`, `cascadia-code` + `look.mono.size` | live for xfce4-terminal (xfconf), GTK apps live | `jetbrains-mono` |
| `panel` | Panel layout | `bottom-bar`, `top-bar-dock`, `taskbar-centered`, `classic-top` (+ touch size S/M/L = 48/56/64) | live (engine quits and restarts `xfce4-panel`, writes xfconf) | `bottom-bar` |
| `chrome` | Window title bars | presets of the compositor-drawn bar (`androkern`, `flat`, `mac`, `windows`, `classic`, `high-contrast`) + overrides | live through `nativeSetChromeTheme` (no guest) | `androkern` |
| `wallpaper` | Wallpaper | generated SVG gradients/patterns (no binaries) | live (xfdesktop xfconf) | `androkern` |
| `terminal` | Terminal colours | `androkern`, `nord`, `catppuccin-mocha`, `catppuccin-latte`, `dracula`, `gruvbox-dark`, `solarized-dark`, `solarized-light`, ... | live (xfce4-terminal xfconf), shells' own theme (p10k) untouched | `androkern` |
| `apps` | Apps | the existing `catalog/apps` (browser/editor); handled by `AddonRunner.setApps` | n/a | Firefox |
| `desktop` | Desktop environment | `xfce` now; `lxqt` planned (`docs/PHASE9-LXQT.md`). Reserved id; no options besides `xfce` ship yet | restart desktop | `xfce` |

`touch` (`S|M|L`) is a value, not an area: panel size 48/56/64, desktop icon size, minimum control sizes in GTK3 (section 6 of `docs/XFCE-THEMES.md`). Default `M`.

## 2. Catalog data (`catalog/looks/`)

```
catalog/looks/index.conf              area=<id> lines in display order
catalog/looks/accents.conf            accent=<id>|<name>|<#hex>|<libadwaita name>
catalog/looks/<area>/index.conf       title= note= live=live|restart-apps|restart-desktop default=<id> option=<id> (repeated, file order = popularity rank)
catalog/looks/<area>/<id>.conf        one option (key=value, repeated keys make lists, # comments; same grammar as catalog/apps)
catalog/looks/data/...                files the guest needs (adwaita.scss bundle, panel layouts); listed by file= in option confs or by data.file= in index.conf
```

Option keys (everything but `id`, `area`, `title` optional):

| Key | Meaning |
|---|---|
| `id`, `area`, `title`, `note` | identity; `id` is `[a-z0-9-]{1,40}`, `area` must match the folder |
| `rank` | popularity rank (1 = most popular); display order inside an area is the file order of `index.conf`, `rank` is shown as a badge only for 1-3 |
| `licence` | SPDX-ish string of the data (themes: shown in the open-source list), `source` = project URL |
| `swatch` | 2-4 `#RRGGBB` for the picker chip (comma separated): background, surface, text, accent |
| `package` | Debian package (repeated). Only these are installed when the option is selected |
| `disk.mb`, `download.mb` | numbers shown by the UI before download (installed size / download size; checked against packages.debian.org, 0 when built in) |
| `download` | `url|sha256|size|guest-dir` pinned tarball (`.tar.gz/.tar.xz`), unpacked in the guest to `guest-dir` (must be under `/usr/share/themes`, `/usr/share/icons` or `/usr/share/fonts/truetype`); https only, sha256 + size verified by the same `Downloader` as apps |
| `file` | `catalog-path|guest-path|mode` like add-on files; guest path under `/opt/androkern/share/looks/` |
| `builtin` | `1` = needs nothing beyond the add-on core packages (available offline) |
| `forces.appearance` | `dark` or `light`: the option only has that variant; selecting it moves `appearance` there, and the UI greys the other value while it is selected |
| `requires` | `<area>:<id>` (repeated): selecting this option also selects that one |
| `conflicts` | `<area>:<id>` (repeated): refused with a reason; the UI offers the replacement |
| `suggests` | `<area>:<id>` (repeated): shown as "pairs well with", never forced |
| `accent` | `free` (accent colour recolours the theme), `adw-only` (only libadwaita and the panel highlight follow), `fixed` (ignored) |
| `r.<key>` | the **apply recipe** for the guest script (section 5); never interpreted by the host except `r.palette.*` (chrome colours) |

The whole conf of every option is copied to `/opt/androkern/share/looks/<area>/<id>.conf` in the guest (data sync, section 4.3) so the guest script needs no network and no host.
The UI never parses these files; it uses the Kotlin API (section 4).

### 2.1 Safety rules (enforced by the parser, unit-tested)

Same policy as `catalog/apps`: https only; `download` must carry a 64-hex sha256 and a size; apt packages must match `^[a-z0-9][a-z0-9+.-]*$`; destinations are whitelisted;
recipe values may not contain control characters, `'`, backquote, `$`, or `\`; a bad option is rejected as a whole (never half-used); unknown keys are ignored (forward compatible);
an unknown `requires`/`conflicts` target is a catalog error. Palettes for Nord, Catppuccin, Dracula, Gruvbox are plain colour lists (MIT); we ship **our own generated Adwaita variants**
for them (no archived upstream theme is a dependency).

## 3. State (host, `state/state.properties`; additive, **no schema bump**)

| Key | Value | Notes |
|---|---|---|
| `look.<area>` | option id | committed choice per area; absent = the area default. Areas: `appearance gtk icons cursor font mono panel chrome wallpaper terminal desktop` |
| `look.accent` | `#RRGGBB` | absent = `#3DDC97` |
| `look.touch` | `S` `M` `L` | absent = `M` |
| `look.font.size`, `look.mono.size`, `look.cursor.size` | integer | absent = option default (11 / 11 / 32) |
| `look.chrome.<key>` | value | override of one `chrome.v1` key (section 7); absent = the chrome preset's value |
| `look.done` | `1` | the user pressed Done |
| `look.skipped` | `1` | the user pressed Skip (defaults committed) |
| `look.installed` | `area:id,area:id,...` sorted | option packages/downloads the engine installed (repair and removal; an option not listed is never reinstalled) |
| `look.pkgs.<area>.<id>` | package list | what was installed for that option (so removal knows what to release even if the catalog changes) |
| `look.data` | integer | data revision synced to the guest (rewritten when the app ships changed data files) |

Preview (uncommitted) selections live **only in memory** of the engine and in the guest's applied set (section 5.3). Pressing Done writes the state; killing the app mid-preview
leaves the committed state untouched and the guest re-applies `look.conf` at the next session start.

Existing installs have none of these keys: `LookEngine.status()` reports `NotConfigured`, the guest has no `look.conf`, and nothing is applied (the Settings tab can offer "Make it yours").

## 4. Kotlin API

Package `dev.androkern.installer.look` (host-tested, JVM-only). The UI agent depends on `LookEngine` and the data classes only; the app-side wrapper is
`app/src/main/kotlin/dev/androkern/app/setup/look/LookController.kt` (a thin class that builds the engine from `Layout`, `StateStore`, `Journal`, `Catalog`, runs it on a worker and exposes `StateFlow`s).

### 4.1 Catalog types (`catalog/Looks.kt`)

```kotlin
enum class LiveMode { LIVE, RESTART_APPS, RESTART_DESKTOP }
data class LookArea(val id: String, val title: String, val note: String, val live: LiveMode, val default: String, val options: List<LookOption>)
data class LookOption(val id: String, val area: String, val title: String, val note: String, val rank: Int, val licence: String, val source: String?,
    val swatch: List<String>, val packages: List<String>, val downloads: List<LookDownload>, val diskMb: Int, val downloadMb: Int, val builtin: Boolean,
    val forcesAppearance: String?, val requires: List<OptionRef>, val conflicts: List<OptionRef>, val suggests: List<OptionRef>, val accentMode: AccentMode,
    val recipe: Map<String, String>, val files: List<LookFile>)
data class Accent(val id: String, val name: String, val hex: String, val adwName: String)
// Catalog.looks: LookCatalog(areas, accents) ; Catalog.looks.area("gtk").option("orchis")
```

### 4.2 Engine (`look/LookEngine.kt`)

```kotlin
interface LookEngine {
    // --- read ---
    fun areas(): List<AreaView>                    // every area with options: install state, sizes, selected, forced/conflict reasons
    fun selection(): LookSelection                 // what is selected NOW (preview included) per area + accent + touch + sizes + chrome overrides
    fun status(): LookStatus                       // NotConfigured | Configuring(preview: Boolean) | Done | Skipped
    fun chromeThemeText(): String                  // chrome.v1 text for the CURRENT selection (section 7); pass it to nativeSetChromeTheme
    fun plan(area: String, option: String): Plan   // pure: what select() would install (packages, MB download, MB disk), what it forces/conflicts, live mode; no side effects

    // --- change (all blocking, call from a worker; progress and log through the listener; cancel() from any thread) ---
    fun select(area: String, option: String, listener: LookListener = LookListener.NONE): SelectResult
    fun setAppearance(value: String /* dark|light|auto */, systemIsDark: Boolean, listener...): SelectResult
    fun setAccent(hex: String): SelectResult       // validates #RRGGBB
    fun setTouch(size: String): SelectResult       // S|M|L
    fun setSize(kind: SizeKind /* FONT|MONO|CURSOR */, value: Int): SelectResult
    fun setChrome(key: String, value: String?): SelectResult   // override one chrome key (null = back to the preset); no guest, no install
    fun cancel()

    // --- lifecycle ---
    fun commit()            // Done: write state (look.*), look.conf in the guest, look.done=1
    fun revert()            // drop the preview: back to the committed selection (guest re-applied, chrome re-sent through the listener)
    fun resetToDefault()    // every area back to its default (preview; commit() persists)
    fun skip()              // commit the defaults, look.skipped=1 (installs nothing beyond the add-on core)
    fun repair()            // reinstall missing packages of INSTALLED options only; resync data; reapply
    fun removable(): List<OptionRef>               // installed options that are not selected (UI: "Free N MB")
    fun remove(options: List<OptionRef>)           // release their packages / delete their downloads (journaled); never touches selected options or home
    fun syncData(): Boolean                        // write the shipped data files into the guest when they differ (cheap; call at startup and before the first select)
}

data class SelectResult(val ok: Boolean, val applied: AppliedState, val needsRestartApps: List<String> /* area ids whose change needs apps restarted */, val message: String?, val chromeChanged: Boolean)
enum class AppliedState { APPLIED_LIVE, SAVED_RESTART_NEEDED, NO_SESSION /* saved, the desktop is not running: applied at next start */, FAILED }
interface LookListener { fun stage(name: String) {}; fun line(text: String) {}; fun progress(done: Long, total: Long) {}; fun chrome(text: String) {} /* push to the compositor now */ ; companion object { val NONE: LookListener } }
```

`select(area, option)` does, in order, all journaled (`look-select-<area>-<id>-<ms>`), and every step is **idempotent and resumable** (a kill is finished by calling it again):

1. `plan()`: resolve `requires`/`forces.appearance`/`conflicts`. A refusal returns `ok=false` with a plain-language message, nothing changed.
2. Preflight space check (`200 MB + option disk`, `InsufficientSpaceException` as for apps) **only when something must be installed**.
3. Install **only that option's** apt packages (`GuestScripts.aptInstall`, same snapshot and `dpkg --configure -a` handling as `AddonRunner`) and pinned downloads (`Downloader`, sha256 + size, then guest-side `tar -x`), unless already recorded in `look.installed`.
4. `syncData()` then the guest apply (section 5) for the changed areas, **as a preview** (no persistence). If the desktop is not running (no session env file), result `NO_SESSION`.
5. If the area has chrome impact (`appearance`, `gtk`, `accent`, `chrome`), `listener.chrome(chromeThemeText())` so the UI forwards it over JNI immediately.

Two guarantees the UI can rely on: **a failed install leaves the previous selection active** (the engine reverts the in-memory selection and the guest to the committed set), and
**an option that is not selected is never installed again by repair**.

### 4.3 Data sync and the add-on

`syncData()` writes every shipped data file (all option confs, `adwaita.scss`, panel layouts, wallpaper recipes; ~250 kB of text) under `/opt/androkern/share/looks/` atomically and only when content differs (like `AddonRunner.syncFiles`). They are **not** add-on files, so changing a palette never bumps the add-on version; `look.data` records the revision.
The add-on (`gui-xfce`, **version 14**) ships the script `androkern-look` and the session hooks, and gains the packages in section 9.

### 4.4 Removal and repair interplay

* `AddonRunner.repair()` is unchanged: it only knows core packages + chosen apps. Look packages are repaired by `LookEngine.repair()`; both are idempotent and independent.
* `AddonRunner.remove()` must also release look packages: the app calls `LookEngine.remove(all installed)` first (the controller does this). Home (`~/.config/gtk-*`, xfconf, wallpapers under `~/.local/share/androkern/looks`) is never deleted; `androkern-look strip` removes only our marked blocks.

## 5. Guest contract: `/opt/androkern/bin/androkern-look`

```
androkern-look session                   # session start: apply look.conf if it exists (full, idempotent, never fatal, always exit 0)
androkern-look apply [--live] [--preview] [--no-panel-restart] key=value ...
androkern-look commit                    # persist the applied set to look.conf
androkern-look revert                    # re-apply look.conf (drops a preview)
androkern-look status                    # key=value lines: applied.*, committed.*, session=live|none, capabilities.*
androkern-look strip                     # remove our blocks/generated files (uninstall); user files outside blocks untouched
androkern-look env                       # `export` lines for the session (XCURSOR_*, GSETTINGS_BACKEND) from look.conf
```

**Keys** (all optional; omitted = keep what is applied): `appearance=dark|light|auto`, `scheme=dark|light` (resolved; required when `appearance=auto`), `accent=#RRGGBB`, `gtk=<id>`, `icons=<id>`, `cursor=<id>`, `font=<id>`, `mono=<id>`, `panel=<id>`, `wallpaper=<id>`, `terminal=<id>`, `touch=S|M|L`, `font.size=<n>`, `mono.size=<n>`, `cursor.size=<n>`. Unknown keys are ignored with a log line. Values are validated by pattern (`[A-Za-z0-9#._-]`); nothing is ever `eval`ed.

**Semantics**

* Idempotent and incremental: per area the script stores a stamp (`<option id> <recipe hash> <inputs>`) in `~/.androkern/look/stamp.<area>`; an area whose stamp is unchanged is skipped (fast session start).
* `--live` (used by the app while the desktop runs) sources `$XDG_RUNTIME_DIR/androkern-session.env` (written by `androkern-session` inside the D-Bus session: `DBUS_SESSION_BUS_ADDRESS`, `DISPLAY`, `WAYLAND_DISPLAY`, `GSETTINGS_BACKEND`, `XDG_*`) so `xfconf-query`, `gsettings`, `xfce4-panel` talk to the running session. Without it (session start or no session) only files are written and `xfconf` values are queued in `~/.androkern/look/xfconf.pending` (applied by `session` after the bus exists).
* **Preview**: `--preview` applies but does not write `look.conf`; `commit` writes it, `revert` restores it. A session start always applies `look.conf` (so an interrupted preview heals itself).
* **Never overwrites user edits**: whole-file writes only for files in our own namespace (`~/.local/share/themes/AndroKern-*`, `~/.local/share/androkern/looks/*`); shared files (`~/.config/gtk-3.0/settings.ini`, `gtk-3.0/gtk.css`, `gtk-4.0/gtk.css`, `gtk-4.0/settings.ini`) are edited **only inside** marker blocks (`# androkern-begin` ... `# androkern-end`, `/* androkern-begin */` ... ); symlinked files are skipped; xfconf keys are written only when empty or equal to the value we wrote last (`~/.androkern/look/val.*`); a user-changed key is kept and reported by `status` as `user-override.<key>`.
* **Failure is never fatal**: a missing theme/icon/font package keeps the previous value for that area and logs `androkern-look: gtk theme 'Orchis' not installed, kept 'AndroKern'`; the script's exit code is 0 for per-area problems and 2 only for invalid arguments.
* **Recipes**: `r.*` keys of the option conf drive everything; the script contains no per-option branches. Recipe keys per area: section 5.1.

### 5.1 Recipe keys

| Area | Keys |
|---|---|
| `gtk` | `r.kind=generated` (compile `adwaita.scss` with `sassc` from `r.palette.dark` / `r.palette.light`) or `installed` (`r.theme`, `r.theme.dark`, `r.theme.light`); `r.palette.dark|light=name:#hex;...` (14 Adwaita colours: `base_color text_color bg_color fg_color selected_fg_color selected_bg_color borders_color headerbar_color menu_color popover_bg_color sidebar_bg_color warning_color error_color success_color`) also used for the libadwaita block and the chrome colours; `r.dark.only=1|r.light.only=1`; `r.accent=free|adw-only|fixed` |
| `icons` | `r.theme` (+ `r.theme.dark` optional), `r.fallback` (written into a tiny composite only when `r.composite=1`) |
| `cursor` | `r.theme`, `r.size` default |
| `font`, `mono` | `r.family` (the fontconfig family), `r.size` default, `r.package-check` (a file that must exist, e.g. `/usr/share/fonts/truetype/inter`) |
| `panel` | `r.layout=<file>` in `/opt/androkern/share/looks/panel/` (lines `property|type|value`, placeholders `{SIZE} {ICON} {DESK} {POS}`), `r.position=bottom|top`, `r.autohide=0` |
| `wallpaper` | `r.kind=gradient|solid|pattern`, `r.c1 r.c2 r.c3`, `r.angle`, `r.pattern=dots|waves|grid`; the SVG is generated into `~/.local/share/androkern/looks/wallpaper-<hash>.svg` |
| `terminal` | `r.fg r.bg r.cursor r.palette` (16 colours `;` separated), `r.selection` optional |

What the script writes for each key, and how live it is: section 10.

## 6. Session hooks (`androkern-session`, add-on v14)

1. exports `GSETTINGS_BACKEND=keyfile` (no dconf daemon; see 10.2) and `eval "$(androkern-look env)"` for `XCURSOR_THEME/SIZE` before anything starts;
2. inside `inner_cmd`, after the D-Bus session exists and **before** `xfdesktop`/`xfce4-panel`: writes `androkern-session.env`, runs `androkern-look session`, then starts `xfsettingsd` (only when `DISPLAY` is set, i.e. Xwayland is up), `xfdesktop`, `xfce4-panel`;
3. the old `gtk-icon-theme-name=Tango` one-time write is kept only when there is no `look.conf`; with a `look.conf` the script owns the managed block;
4. the `dock-reserve.done` sed stays; every panel layout writes `autohide-behavior=0` itself.

First start of a fresh install: the Look Studio step already committed (Done or Skip), so `look.conf` exists and the first session starts directly with the chosen look.

## 7. Compositor chrome contract (`chrome.v1`)

The engine produces **one UTF-8 string of `key=value` lines** (grammar and key list: `docs/XFCE-THEMES.md` section 4.3; unknown keys ignored, missing keys keep built-in defaults,
colours `#RRGGBB[AA]`). The app calls `nativeSetChromeTheme(handle, text)` at desktop start and on every `LookListener.chrome(text)`. Keys the engine emits, always all of them:

```
version=1  scheme=dark|light  clear= title.active= title.inactive= title.border= title.text= title.text.inactive= title.text.size= title.text.align=
title.height.touch= title.height.pointer= grab.touch= grab.pointer= button.size.touch= button.size.pointer=
button.side=left|right  button.order=close,maximize,minimize  button.style=square|flat|circle|outline|classic
button.glyph= button.close.bg= button.close.fg= button.hover= button.circle.close= button.circle.min= button.circle.max=
stripe=app|accent|none  stripe.accent=<accent>  radius=<dp>  border.width=<dp>  shadow=<dp>  shadow.color=  focus.ring=<accent>  snap.preview=<accent 20%>
```

Colours are **derived** from the selected GTK option's palette (`headerbar_color` -> `title.active`, `bg_color` -> `title.inactive`, `borders_color` -> `title.border`, `fg_color` -> `title.text/glyph`, accent -> `stripe.accent/focus.ring/snap.preview`), so a terminal's bar and a GTK header bar look like one family; the chrome preset supplies the geometry (`button.*`, `radius`, `shadow`, heights).
The user overrides (`look.chrome.<key>`) win over both. `scheme` follows the resolved appearance. `button.side` is also written to `gtk-decoration-layout` (`:minimize,maximize,close` or `close,minimize,maximize:`) so CSD and SSD windows agree.
Keys the compositor does not implement yet are harmless (ignored); the engine never removes keys based on compositor capabilities.

## 8. Defaults (the *AndroKern* look)

`appearance=dark`, accent `#3DDC97`, `gtk=androkern` (generated), `icons=adwaita`, `cursor=adwaita` (32), `font=inter` 11, `mono=jetbrains-mono` 11, `panel=bottom-bar`, `chrome=androkern`, `wallpaper=androkern`, `terminal=androkern`, `touch=M`, apps as chosen in the desktop card.
The defaults need the add-on core packages of section 9 only (`builtin`), so **Skip works offline**.

## 9. Add-on v14: what changes

New core packages (sizes from packages.debian.org, see `docs/LOOK-OPTIONS.md` for the sources of other numbers): `sassc` (generated GTK theme), `libglib2.0-bin` (the `gsettings` tool), `gsettings-desktop-schemas` (5.7 MB; schema for GTK/libadwaita live settings), `adwaita-icon-theme-legacy` (3.1 MB; full-colour icons Adwaita inherits), `fonts-inter` (21 MB), `fonts-jetbrains-mono` (7.5 MB), `xfce4-whiskermenu-plugin` (1 MB), `xfce4-settings` is already part of `xfce4`. `dconf-service` and `xdg-desktop-portal*` are **deliberately not added** (10.2, 10.3).
New shipped file: `androkern-look` (755). `androkern-session` gets the hooks of section 6. `disk.mb` 600 -> 650 (the 40 MB of fonts/schemas/legacy icons are counted in the Look Studio preflight instead).
Migration row `Add-on v14` in `docs/migrations/HISTORY.md` and a fixture; no schema bump (all new keys are additive).

## 10. Live apply: research and what is verified

Filled in after the experiments; see the sections below.

### 10.1 Mechanisms and who listens

| Client | Where it reads settings | Changes while running | Verified |
|---|---|---|---|
| X11 GTK/other (Xwayland) | XSETTINGS from `xfsettingsd` (xfconf `xsettings` channel) | **live** | xfsettingsd + xfconf under Xvfb: see 10.4 |
| GTK 3 on Wayland | `gdkscreen-wayland.c` reads `org.gnome.desktop.interface` GSettings (gtk-theme, icon-theme, cursor-theme/size, font-name, color-scheme) and monitors `changed`; `settings.ini` is the lower-priority fallback | **live** when the backend notifies (keyfile monitors the file) | source-level (xfsettingsd's translation table quotes it); **not runnable here (no Wayland compositor)** |
| GTK 4 on Wayland | portal if available, else GSettings (same keys) | **live** for theme/icons/cursor/font; user `gtk-4.0/gtk.css` only at start | source-level |
| libadwaita 1.7 | `AdwSettings`: portal `org.freedesktop.appearance` or, with no portal, GSettings `color-scheme` and `accent-color` | color scheme **live**, accent **live (named presets)**; named-colour block in `gtk-4.0/gtk.css` at start | see 10.4 |
| Qt | env at start | restart | not applicable (no Qt app in the catalog) |
| Firefox / Chrome | GTK at start (Firefox also reacts to theme-name changes) | restart recommended | not tested |
| xfce4-panel / xfdesktop / xfce4-terminal | GTK + xfconf | panel layout: engine restarts the panel; wallpaper and terminal colours live | xfconf paths exercised under Xvfb |

### 10.2 Settings daemon choice: GSettings `keyfile` backend, no dconf-service

(see experiments)

### 10.3 Portal

(see experiments)

### 10.4 Experiments

(see experiments)

### 10.5 Not verifiable here (needs the device)

(see experiments)
