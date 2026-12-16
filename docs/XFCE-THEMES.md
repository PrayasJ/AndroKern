# XFCE looks for AndroKern: research and proposal

Status: **research and proposal only** (nothing in `app/`, `compositor/`, `catalog/`, `installer/` or `runtime/` was changed; nothing was run on a device).
Written 2026-12-16. Visual companion: [`docs/xfce-themes-preview.html`](xfce-themes-preview.html), a page of **real renders** of the actual themes (GTK 3.24, libadwaita 1.7.6 and XFCE 4.20 apps from a Debian 13 userland under Xvfb; see section 13). Regenerate its data with `python3 docs/themes/build-manifest.py`. Only the title-bar sketch on that page and the two `chrome` composites are partly synthetic and are labelled as such.

Scope: the Debian 13 (trixie, arm64) XFCE 4.20 desktop that runs in `inner` mode: `xfce4-panel` and `xfdesktop` are layer-shell clients of our own Rust/Smithay
compositor, which draws the window title bars, snap and resize handles itself. Everything below marks what was **verified** (checked against packages.debian.org,
sources.debian.org, GitHub, or our own source in this session) and what is **unverified** (reasoned or remembered; needs the spikes in section 12).

## 0. Summary

* **Ten looks** are designed (section 6): AndroKern Dark, AndroKern Light, Material, Dock (macOS-like), Taskbar (Windows-like), High contrast, Classic Xfce, Nord Night,
  Mocha (Catppuccin), Tablet XL. Plus a **touch size** modifier S/M/L = panel 48/56/64 px that applies to any look.
* **Two kinds of look.** *Overlay looks* (AndroKern Dark/Light, High contrast, Nord, Mocha, Tablet XL) are our own palette: for **GTK 3 a generated theme** (`~/.local/share/themes/AndroKern-<look>/gtk-3.0/gtk.css`, built at release time by compiling GTK 3.24's own Adwaita SCSS with the look's colours in `_colors.scss`: ~171 kB CSS, ~21 kB gzipped, **no Debian theme package**) and for **libadwaita a `~/.config/gtk-4.0/gtk.css` named-colour block**; both verified by real renders (section 13). **A named-colour-only overlay on GTK 3 does NOT work**: GTK 3.24's Adwaita compiles most colours into its rules, so `@define-color` in `gtk-3.0/gtk.css` left the theme untouched in our first render. *Skin looks* (Material, Dock, Taskbar, Classic) use a packaged Debian theme (Orchis, Arc, Greybird) and add only our touch-size CSS and the libadwaita colour block.
* **Recommended default: `AndroKern Dark`** (Inter + JetBrains Mono, Adwaita icons): +31.1 MB installed, 7.1 MB download over the base add-on. **Minimal-download default: `AndroKern Dark (lite)`**: the same overlay with the
  fonts already in the add-on (Noto Sans, DejaVu Sans Mono) and Adwaita icons/cursor (already installed): **0 MB**. `Classic Xfce` is the smallest *real theme* (5.6 MB installed).
* **Everything GTK 3 / Wayland rides on settings files and GSettings, not on xfconf**, because the session starts only `xfdesktop` and `xfce4-panel` (no `xfsettingsd`). Verified in
  `runtime/session/androkern-session`: GTK gets its icon theme from a `settings.ini` the script writes once. xfce4-settings 4.20.1 does contain a GSettings export (section 7.1), so starting `xfsettingsd` is an option, but is unverified under proot.
* **Three blockers/gaps found by reading our code** (section 4): (1) the compositor draws **no text** (title bars have only an app-colour stripe and glyph squares), (2) all chrome colours and metrics are **constants**,
  and the button order is hard-wired close-rightmost, (3) the panel **task list is empty** in inner mode (no `wlr-foreign-toplevel-management`), which hurts the taskbar/dock looks.
* **GTK 4/libadwaita**: a compositor cannot restyle client-drawn content, but libadwaita 1.7.6 (what trixie ships) *does* honour: the colour scheme (portal, GSettings only if the portal is disabled, **or the environment variable
  `ADW_DEBUG_COLOR_SCHEME`**), the accent (`ADW_DEBUG_ACCENT_COLOR`), and **named-colour overrides in `~/.config/gtk-4.0/gtk.css`**. All three need no portal or dconf daemon. Verified from the 1.7.6 source (section 5).


## 1. What the session does today (facts from our repo)

| Fact | Source | Consequence for looks |
|---|---|---|
| Session starts only `xfdesktop` and `xfce4-panel` under `dbus-run-session` (inner mode); no `xfsettingsd`, no `xfwm4` | `runtime/session/androkern-session` (`inner_cmd`) | xfconf `xsettings` values are not exported to GTK clients by themselves. Plan for `settings.ini` + GSettings (7.1). |
| GTK icon theme is written once to `~/.config/gtk-3.0/settings.ini` (`gtk-icon-theme-name=Tango`), "GTK has no settings daemon here" | same, `gtk3=` block | Precedent for a once-written, never-overwritten file; looks need a managed-block upgrade of it. |
| Per-user markers in `~/.androkern/` (`dock-reserve.done`) and `~/.config/androkern/*` (`no-xwayland`, `firefox-defaults-v1`, `gpu-off`) | session, `androkern-firefox-env` | Same pattern for look state (section 8). |
| `androkern-firefox-env` already rewrites a **managed block** between `// androkern-begin/end` in Firefox `user.js` each session and leaves user files without markers alone | `runtime/session/androkern-firefox-env` | Reuse the idea for CSS and INI blocks. |
| Bottom dock autohide is turned off once by `sed` on `xfce4-panel.xml` | session | The default panel XML is Debian's (top panel + autohiding bottom dock). We can rewrite it the same way, but only once. |
| Panel task list stays empty: Smithay 0.7 has only `ext-foreign-toplevel-list`, no wlr-foreign-toplevel-management | `docs/PHASE5-PROGRESS.md` line 23 | No running-app buttons; our switcher replaces it. Dock/Taskbar looks are launcher bars until that protocol exists. |
| Add-on `gui-xfce` installs `xfce4`, `xfce4-terminal`, `tango-icon-theme`, `fonts-dejavu-core`, `fonts-noto-core`, `librsvg2-common`, `libgtk-layer-shell0` (`disk.mb=600`) | `catalog/addons/gui-xfce.conf` | These are the "already installed" baseline: Tango, DejaVu, Noto, SVG icons. `libgtk-3-0t64` depends on `adwaita-icon-theme` and `libgtk-3-common` on `dconf-gsettings-backend` (verified on packages.debian.org), so Adwaita icons/cursors and the dconf backend are present too. |
| Terminal font for Powerlevel10k is MesloLGS NF, pinned with checksums | `catalog/fonts.conf` | Terminal font stays Meslo when the user chose p10k; looks only set the terminal *colours* then. |
| App palette tokens | `app/.../ui/Theme.kt`, `design/README.md` | ground `#0E1116`, surface `#151A21`, shell green `#3DDC97`, amber `#FFB454`; light accent `#0B7A52`; Inter + JetBrains Mono. |
| Compositor `CLEAR` colour (behind everything) `[0.055,0.063,0.086]` = `#0E1016` | `compositor/src/render.rs:69` | Almost the AndroKern ground; one constant away from exact. |


## 2. Candidate verification (Debian 13 / trixie)

Sizes: **download = .deb size, installed = "Installed-Size"** from `packages.debian.org/trixie/<pkg>` (fetched 2026-12-16). For `all`-architecture packages (themes, icons, fonts) the figure is exact for arm64; arch-dependent packages show
the amd64 row first on that site, arm64 is within a few percent. Licences are the `License:` lines of the Debian `copyright` file (`sources.debian.org`). "GTK3 quality", "panel look" and "touch" are **desk assessments** from the theme
source and file lists, not on-device tests (verified: *what files the package contains*; unverified: *how it looks in our panel*).

### 2.1 GTK themes

| Package | Version | Download / installed | Licence | gtk-3.0 / gtk-4.0 | Variants | Assessment (GTK3 quality, panel look, touch) |
|---|---|---|---|---|---|---|
| `orchis-gtk-theme` | 2024-11-03+ds-1 | 220 kB / 12.9 MB | GPL-3+ ; GPL-2+ ; LGPL-2.1 ; CC-BY-SA-4.0 | both; also plank, xfwm4, gnome-shell dirs | Orchis, -Light, -Dark, each also `-Compact` and hdpi/xhdpi xfwm4 | Very polished modern GTK3, Material-like rounded; has no Xfce-panel-specific rules that we know of (unverified), so the panel gets generic GTK button styling plus our CSS. Normal (not Compact) paddings are touch-OK. **Top pick for Material/Dock.** |
| `arc-theme` | 20221218-1 | 363 kB / 8.4 MB | GPL-3+ ; GPL-2+ | both (Arc, Arc-Dark, Arc-Darker, Arc-Lighter) | 4 | Flat, familiar, stable GTK3; slightly small paddings (touch CSS needed). Upstream archived, `jnsh/arc-theme` is the maintained fork (GPL-3.0, pushed 2025-10-18), Debian has the 2022 release. |
| `greybird-gtk-theme` | 3.23.3-1 | 568 kB / 5.4 MB | GPL-2+ or CC-BY-SA-3.0+ | gtk-3.0 both; **gtk-4.0 only in light `Greybird`**, not `Greybird-dark` | Greybird, -dark, -bright, -accessibility, -compact | The Xfce reference theme; ships `.xfce4-panel.background` rules (verified in its `_xfce.scss`). Small paddings, needs touch CSS. |
| `numix-gtk-theme` | 2.6.7-7 | 132 kB / 2.3 MB | GPL-3+ | gtk-3.0 / gtk-3.20 only, **no gtk-4.0** | 1 (dark-ish) | Flat dark, decent GTK3; no GTK4. Not used. |
| `yaru-theme-gtk` | 24.04.3-1 | 877 kB / 28.5 MB | GPL-3.0+ ; LGPL ; CC-BY-SA-4.0 | both, 20+ colour variants | many | Excellent quality, big (28 MB) mostly in unused variants. Candidate for an "Ubuntu" look; skipped (size, not in the ten). |
| `breeze-gtk-theme` | 6.3.4-1 | 179 kB / 1.5 MB | LGPL-2.1+ | both | Breeze, Breeze-Dark | Light KDE feel, small. Good partner for Qt apps. Not in the ten. |
| `gnome-themes-extra` (+`-data`) | 3.28-4 | 506+557 kB / 0.5+1.0 MB | LGPL-2.1+ | `Adwaita`, `Adwaita-dark` GTK 2/3 only | 2 | Dependency of Arc/Orchis (shared bundle with `gtk2-engines-murrine`, `gtk2-engines-pixbuf`: ~1.9 MB). GTK 3.24 also has Adwaita built in. |
| `bluebird-gtk-theme`, `blackbird-gtk-theme`, `darkmint-gtk-theme`, `darkblood-gtk-theme` | 1.3-4 / 0.4+2017 / 2.0.0-3 / 0-4 | 64-179 kB | not parsed | gtk-3.0 only | 1 | Old (2017) themes. Classic Xfce looks (Bluebird/Blackbird are Xfce shimmer themes). Not used. |
| `mate-themes` | 3.22.26-1 | 5.7 MB / 80.8 MB | n/a | | | Too large; skipped. |

**Not in Debian 13 (verified):** `materia-gtk-theme` (last in bookworm 20210322-1; the upstream `nana-4/materia-theme`, GPL-2.0, was still pushed 2026-04-08), `adapta-gtk-theme` (last in bullseye; upstream **archived** 2020-03-27),
`nordic`/`nordic-theme`, `dracula-gtk-theme`, `catppuccin-gtk-theme`, `gruvbox-gtk-theme`, `sweet-gtk-theme`, `whitesur`, `fluent`, `qogir`, `flat-remix`, `kora`, `tela`, `mint-themes` (all return nothing on
`packages.debian.org/search?searchon=names&suite=trixie`). `mint-y-icons` (68 MB deb / 119 MB), `paper-icon-theme` (193 MB), `elementary-xfce-icon-theme` (68 MB), `obsidian-icon-theme` (375 MB) do exist but are huge.

### 2.2 Icon themes

| Package | Version | Download / installed | Licence | Assessment |
|---|---|---|---|---|
| `adwaita-icon-theme` | 48.1-1 | 0.5 / 13.4 MB (**already installed**, `libgtk-3-0t64` depends on it) | CC-BY-SA-3.0 or LGPL-3 ; CC-BY-SA-4.0 | Symbolic UI icons + cursors (**cursors verified**: `/usr/share/icons/Adwaita/cursors/left_ptr`). Few full-colour app/folder icons: pair with legacy. |
| `adwaita-icon-theme-legacy` | 46.2-2 | 2.1 / 3.1 MB | as above | Installs `/usr/share/icons/AdwaitaLegacy` (verified): the old full-colour set as a fallback. Whether `Adwaita/index.theme` inherits it is **unverified**; our composite icon theme (7.2) does not depend on it. |
| `tango-icon-theme` | 0.9.0-1 | 1.3 / 11.6 MB (**already installed**, `xfce4` Recommends it) | CC0-1.0 ; LGPL-2.1 | Scalable SVG, old but complete; what the session sets today. Classic look. |
| `elementary-icon-theme` | 8.1.0-1 | 2.8 / 34.6 MB | GPL-3.0-or-later ; CC0 ; GPL-2.0 ; Expat | Modern, macOS-adjacent, complete. Best size/quality for the Dock look. |
| `papirus-icon-theme` | 20250501-1 | 22.1 / **187.4 MB** | GPL-3 | Best-looking, but installed size is too high for a phone (all sizes + colour folders). Offer as an opt-in "extra" only. Upstream (`PapirusDevelopmentTeam`, GPL-3.0) was pushed 2026-12-13. |
| `numix-icon-theme` + `-circle` | 0~20250131-1 / 25.01.31-1 | 1.9 + 1.7 / 49.4 + 24.0 MB (circle depends on the base) | GPL-3+ | Popular, 73 MB combined. Skipped. |
| `kf6-breeze-icon-theme` (via `breeze-icon-theme`) | 6.13.0-3 | 3.8 / 59.7 MB | LGPL-3.0-or-later etc. | Good for a KDE-ish look; 60 MB. Skipped. (`breeze-icon-theme` itself is a 14 kB transitional package.) |
| `faenza-icon-theme` | 1.3.1-4 | 16.9 / 89.5 MB | GPL-3+ | Retro-style; big. Skipped. |
| `yaru-theme-icon` | 24.04.3-1 | 32.6 / 108.9 MB | GPL-3.0+ ; CC-BY-SA-4.0 | Skipped (size). |
| `oxygen-icon-theme`, `gnome-icon-theme`, `moka-icon-theme` | | 31 / 38 MB, 9.6 / 15 MB, 52 / 87 MB | | Retro options, not used. |

### 2.3 Cursor themes

| Package | Version | Download / installed | Licence | Note |
|---|---|---|---|---|
| **Adwaita** (inside `adwaita-icon-theme`) | 48.1-1 | 0 (present) | see above | Default choice for every look: 0 MB. |
| `dmz-cursor-theme` | 0.4.5.2 | 187 kB / 3.6 MB | not parsed | `DMZ-White`, `DMZ-Black` verified present; Adwaita is enough, so DMZ is optional. |
| `breeze-cursor-theme` | 6.3.5-1 | 1.2 / 30.5 MB | GPL-2+ etc. | 30 MB, skipped. |
| `bibata-cursor-theme` | 2.0.6-1 | 10.6 / **177.8 MB** | GPL-3.0 | Prettiest, far too big. |
| `xcursor-themes` | 1.0.5-1 | 0.3 / 3.7 MB | | Retro `whiteglass`/`redglass`. |

Note: in inner mode the compositor draws a built-in arrow when a client names a cursor *shape* instead of giving an image (`compositor/src/cursor.rs`; cursor-shape protocol is not implemented per `docs/PHASE5-PROGRESS.md`),
and a finger has no cursor at all, so cursor themes matter only with a mouse and GTK clients that send an image.

### 2.4 Fonts

| Package | Version | Download / installed | Licence | Use |
|---|---|---|---|---|
| `fonts-inter` | 4.1+ds-1 | 4.5 / 21.3 MB | OFL-1.1 (+ build files Apache-2.0, GPL-2+) | UI font of the app and design (`design/README.md`). |
| `fonts-jetbrains-mono` | 2.304+ds-5 | 0.7 / 7.5 MB | Debian copyright: Apache-2 ; GPL-3+ (upstream OFL-1.1) | Monospace of the app and design. |
| `fonts-noto-core` | 20201225-2 | 11.9 / 42.6 MB (**already in add-on**) | OFL-1.1 | Default UI font of the minimal look (Noto Sans). |
| `fonts-dejavu-core` | 2.37-8 | 0.8 / 2.3 MB (**already in add-on**) | Bitstream Vera/DejaVu | Classic look; mono fallback. |
| `fonts-roboto` (+`-unhinted`) | 2:0~20170802-4 | 2.3 / 6.2 MB (the real data is in `fonts-roboto-unhinted`) | Apache-2.0 | Material look. |
| `fonts-open-sans` | 1.11-2 | 0.56 / 2.8 MB | Apache-2.0 | Taskbar look (Segoe-adjacent). |
| `fonts-cantarell` | 0.303.1-4 | 0.1 / 0.2 MB | OFL-1.1 | GNOME UI font, tiny; an alternative. |
| `fonts-firacode`, `fonts-hack`, `fonts-cascadia-code`, `fonts-mononoki`, `fonts-terminus` | | 1.5 / 2.9, 1.6 / 2.5, 1.2 / 14.5, 0.4 / 0.6, 0.08 / 0.45 MB | OFL / MIT-Vera / OFL | Alternative terminal fonts. |
| `fonts-ibm-plex`, `fonts-lato`, `fonts-ubuntu`, `fonts-noto-color-emoji` | | 25.4 / 41.8, 2.7 / 11.6, 1.4 / 4.3, 9.9 / 11.0 MB | OFL / OFL / UFL / Apache+OFL | Not used (size); emoji is a separate user choice. |

### 2.5 Helpers

| Package | Version | Download / installed | Why |
|---|---|---|---|
| `xfce4-whiskermenu-plugin` | 2.9.2-1 | 215 kB / 1.0 MB | Start menu; window name `whiskermenu-window` (verified in source) so CSS can target it. Probably **not** installed by `xfce4` (it belongs to `xfce4-goodies`, which `xfce4` only suggests: verified the Suggests line, not the full dependency closure): add it to the add-on for looks that use it; otherwise use the core `applicationsmenu` plugin. |
| `xfce4-panel-profiles` | 1.0.15-1 | 91 kB / 0.5 MB (python3 + gir) | Can import/export panel layouts (`.tar.bz2`); we do not need it if we ship XML (section 8). |
| `xfce4-docklike-plugin` | 0.4.3-1 | 93 kB (arm64) | Windows-style grouped taskbar. Needs window list from the compositor (libxfce4windowing); useless until foreign-toplevel exists. **Unverified** whether it can work with ext-foreign-toplevel-list. |
| `plank` | 0.11.89-6 | 143 kB | Dock based on libwnck/X11: **does not fit** a pure Wayland compositor. Avoid. |
| `qt5-gtk-platformtheme` / `qt6-gtk-platformtheme` | 5.15.15+dfsg-6+deb13u1 / 6.8.2+dfsg-9+deb13u2 | 125 / 109 kB (481 / 397 kB installed) | `QT_QPA_PLATFORMTHEME=gtk3`: Qt apps follow the GTK theme. |
| `qt5ct` / `qt6ct` | 1.8-2 / 0.10-2 | 0.2 / 0.17 MB | Qt settings tool (BSD-2). Pair with Kvantum. |
| `qt6-style-kvantum`, `qt5-style-kvantum` | 1.1.4-3 | 4 kB (**transitional** packages); engine is `qt-style-kvantum`; `qt-style-kvantum-themes` is 304 kB / 4.9 MB | Qt widget theming engine. GPL-3.0+. |
| `adwaita-qt` / `adwaita-qt6` | 1.4.2-3 | 92 / 94 kB | Qt look-alike of Adwaita; matches overlay looks only in shape, not in colour. |
| `xfce4-notifyd` | 0.9.7-2 | 224 kB (already via `xfce4`? unverified) | Notifications follow the GTK theme (Greybird ships `xfce-notify-4.0` CSS; Orchis/Arc do not). |

### 2.6 Pinned downloads from GitHub (not in Debian)

Fetched via the GitHub API on 2026-12-16. "Pinned" means we would download a tag/release tarball and verify a SHA-256 we computed, the same way `catalog/fonts.conf` pins MesloLGS NF. We **do not recommend shipping any of them in v1**:
the overlay mechanism gives the palettes without a dependency, and Debian already covers Material/Windows/classic looks. They are listed because the brief asked.

| Project | Licence | State | Artifact and size | GTK 3 / 4, variants | Verdict |
|---|---|---|---|---|---|
| `EliverLara/Nordic` | GPL-3.0 | Active repo (pushed 2026-07-23, 2.7k stars); **last release v2.2.0 is from 2022-06-24** | Prebuilt `Nordic.tar.xz` 579,568 B, sha256 `d162d694e13bec518636b193fbe84ccea44da9a81a89015c6713f6b258ee36d5`, 6.7 MB unpacked (computed here by downloading it). `Nordic-darker.tar.xz` 838,664 B, sha256 `49115292bfa15aaa9aea661c7468b48918708a6940e4b8058ac46f3dbb81c626`. URL `https://github.com/EliverLara/Nordic/releases/download/v2.2.0/Nordic.tar.xz` | gtk-2.0, gtk-3.0, gtk-4.0, xfwm4, metacity; dark only (+ variants) | Best optional "skin" upgrade for Nord Night. Prebuilt: no `sassc`. Its `index.theme` suggests `Zafiro-icons` (not in Debian). |
| `dracula/gtk` | GPL-3.0 | Active (pushed 2026-08-24); last release v4.0.0 2023-02-24 | `Dracula.tar.xz` 430,940 B, sha256 `199bd4051b243fddadc625038686c7e8a91d4e8098868aadb4ca4c0c80911b6f`, **27.8 MB unpacked** (4 variants) | gtk-2/3/3.20/4, xfwm4; dark | Palette is trivial to reproduce as an overlay (7 colours); skip the 28 MB. |
| `catppuccin/gtk` | GPL-3.0 | **Archived** (last push 2024-06-02) | n/a | | Do not depend on. Use the palette (MIT) only. |
| `Fausto-Korpsvart/Catppuccin-GTK-Theme`, `Gruvbox-GTK-Theme`, `Tokyonight-GTK-Theme` | GPL-3.0 | **All archived** (2026-06 / 2025-10 / 2025-10) | build from git (`install.sh`, needs `sassc`) | gtk-3/4 | Do not depend on. |
| `vinceliuice/Colloid-gtk-theme` | GPL-3.0 | Active (pushed 2026-08-22); tags are dates (`2026-08-08`), **no release assets** | `install.sh` generates the theme (needs `sassc` and git/tarball of 18.8 MB repo) | gtk-3/4, many tweaks (`--tweaks`), dark/light | Good-looking Material-ish alternative; build step on-device = more fragile. Not recommended in v1. |
| `vinceliuice/Orchis-theme` | GPL-3.0 | Active, 4.2k stars (pushed 2026-09-14); Debian already packages 2024-11-03 | | | Use the Debian package. |
| `vinceliuice/WhiteSur-gtk-theme` | **MIT** | Active, 9.5k stars (pushed 2026-09-11); tag `2026-09-10`, no assets | 141 MB repo (git size), `install.sh` + `sassc`; output tens of MB (unmeasured) | gtk-3/4 (libadwaita tweaks), light/dark, nord variants, **xfce panel tweaks** | The only truly macOS-like one. Needs on-device build; **unverified size and panel result**. Offer later as "Dock Pro" download. Icons `WhiteSur-icon-theme` (GPL-3.0, 44 MB repo) and cursors (`vinceliuice/WhiteSur-cursors` GPL-3.0, `ful1e5/apple_cursor` GPL-3.0). |
| `vinceliuice/Fluent-gtk-theme` | GPL-3.0 | Active (pushed 2026-08-17); tag `2025-04-17`; 74 MB repo | `install.sh` + `sassc` | gtk-3/4, light/dark | The Windows-like skin for a later "Taskbar Pro". Same caveats. |
| `vinceliuice/Graphite-gtk-theme`, `Qogir-theme`, `Mojave-gtk-theme`, `Layan`, `EliverLara/Sweet`, `lassekongo83/zuki-themes` | GPL-3.0 | Active | build/prebuilt mixed | | Other options; not evaluated further. |
| `nana-4/materia-theme` | GPL-2.0 | Active (2026-04-08) | `install.sh` / meson | gtk-3/4 | GPL-2.0-only data is fine as a *separate downloaded theme*, but removed from Debian 13; Orchis fills the role. |
| `ful1e5/Bibata_Cursor` | GPL-3.0 | Active | 134 MB repo | | Debian has it, 178 MB installed: no. |
| `phisch/phinger-cursors` | **CC-BY-SA-4.0** | Active | 5.5 MB repo | | CC-BY-SA data is distributable but share-alike; optional only. |
| `catppuccin/xfce4-terminal`, `dracula/xfce4-terminal` | MIT | 2025-04 / 2022-03 | 305 kB / 1.2 MB repos | | We generate terminal colour schemes ourselves (section 6, per-look `terminalrc`). |
| `dracula/firefox` | MIT | 2025-02-06 | | | Firefox theme; we instead pick built-in light/dark (section 6, Firefox). |

### 2.7 Licence rules for a GPL-3.0-or-later project

* Themes, icons and fonts are **data**, installed from the Debian archive or downloaded by the device; AndroKern's code is not linked with them and the APK does not contain them. GPL-2.0-only, CC-BY-SA, OFL or Apache data therefore does not change
  the project's licence.
* **Shipped by us in the APK/catalog** (palette overlays, panel XML, wallpaper SVGs, terminal schemes) must be GPL-3.0-or-later (ours) or compatible. Palettes of Nord (MIT), Catppuccin (MIT), Dracula (MIT) are public-domain-like colour lists; keep their licence notices in `licenses/` and the in-app open-source list (`OpenSourceLicenses.kt`).
* **Pinned GitHub tarballs** (Nordic, WhiteSur, ...) are downloaded by the user's device from upstream; we distribute only a URL and a checksum, so no redistribution. If we ever *mirror* them in our release assets, keep each theme's `LICENSE` file, and for CC-BY-SA add attribution and ship unmodified.
* Avoid: anything without a licence (`rtl88-Themes` reports none), and GPL-2.0-only code being *linked*; none is.


## 3. Touch size modifier (S / M / L) and shared CSS

Every look takes a **touch size**. Panel thickness is an xfconf value; widget sizes are CSS: for *overlay looks* appended to the generated theme's `gtk-3.0/gtk.css` (we own that file), for *skin looks* (Orchis, Arc, Greybird) a managed block in the user's `~/.config/gtk-3.0/gtk.css` (verified to apply by the renders: widget sizes in the Orchis/Arc renders follow it).

| Size | Panel `size` | Panel `icon-size` | Desktop icon size | Min target (buttons, menu rows) | Scrollbar slider | Switch / check | UI font |
|---|---|---|---|---|---|---|---|
| S | 48 | 32 | 48 | 36 px | 12 px | 48x26 / 20 | 10-11 pt |
| **M (default)** | **56** | **40** | **64** | **44 px** | **16 px** | **56x30 / 24** | **11 pt** |
| L (Tablet XL) | 64 | 48 | 80 | 52 px | 24 px | 64x34 / 28 | 13 pt |

Logical px in the compositor are scaled by `ANDROKERN_SCALE` / the app scale (`responsive.rs`), so these are "dp-like"; at scale 2.0 an M panel is 112 physical px. Our own chrome is 52 dp title bar / 24 dp grab border / 44 dp buttons for touch
(`chrome_for` in `compositor/src/responsive.rs`); 44-48 px is the usual touch target, so M matches.

GTK 3 touch CSS, size M (all selectors are standard GTK 3.24 CSS nodes; `treeview` row height is **unverified**, GTK 3 sizes tree rows from the cell renderer, not CSS):

```css
/* androkern-touch-begin size=M */
button, entry, spinbutton, combobox button { min-height: 40px; min-width: 40px; padding: 6px 14px; }
button.flat, button.image-button { min-width: 40px; }
menuitem, modelbutton { min-height: 44px; padding: 6px 16px; }
row { min-height: 44px; }
notebook > header > tabs > tab { min-height: 40px; padding: 4px 16px; }
headerbar, .titlebar { min-height: 52px; }
headerbar button { min-height: 40px; min-width: 40px; }
check, radio { min-width: 24px; min-height: 24px; }
switch { min-width: 56px; min-height: 30px; }
scale slider { min-width: 28px; min-height: 28px; }
scale trough { min-height: 8px; }
scrollbar slider { min-width: 16px; min-height: 16px; border-radius: 8px; }
scrollbar.vertical slider { min-width: 16px; }
scrollbar.horizontal slider { min-height: 16px; }
/* panel plugin buttons: bigger hit area, rounded hover */
.xfce4-panel.background button { min-height: 40px; min-width: 40px; padding: 0 8px; border-radius: 10px; margin: 4px 2px; }
#whiskermenu-window { /* start menu */ }
/* androkern-touch-end */
```

Sizes S and L change the numbers per the table (padding stays 6px/14px, L uses 12px/18px). Together with `gtk-overlay-scrolling=0` in `settings.ini` (a real GtkSettings key; xfsettingsd exports it, verified in `gtk-settings.c`)
scrollbars stay visible and wide instead of thin overlay indicators that are hard to hit with a finger.


## 4. Part A: compositor-drawn window chrome (theme format and effort)

### 4.1 What the code does today

Read in this session (`compositor/src/chrome.rs`, `wm.rs`, `responsive.rs`, `render.rs`, `inner.rs`, `jni_api.rs`):

| Aspect | Today | Where | Parameterised? |
|---|---|---|---|
| Title bar fill (active / inactive) | `TITLE_ACTIVE [0.16,0.18,0.24]` = `#292E3D`, `TITLE_INACTIVE [0.11,0.12,0.16]` = `#1C1F29` | `chrome.rs` consts | **No** (constants) |
| Outline (1 logical px, floating only: bottom and the two sides below the bar) | `BORDER [0.28,0.31,0.40]` = `#474F66` | `window_chrome()` | No |
| Glyph colour, close button background | `GLYPH #E0E6F2`, `CLOSE_BG [0.78,0.22,0.24]` = `#C7383D` | consts | No |
| Window background behind everything | `CLEAR [0.055,0.063,0.086]` = `#0E1016` | `render.rs:69` | No |
| Task switcher scrim / card / active card | `SCRIM #000 72 %`, `CARD_BG`, `CARD_ACTIVE #4D8CF2` | consts | No |
| **Per-app accent stripe** (left of the bar), hue from FNV hash of the app id | `accent_for()` | `chrome.rs` | Algorithmic; could be switched off or tinted |
| Title **text** | **none**: "There is no text rendering in the compositor yet" (module docs) | | n/a (see 4.4) |
| Title bar height, grab border, button size | touch 52 / 24 / 44 dp, pointer 30 / 6 / 28 dp, maximized bar = 90 % | `chrome_for()` in `responsive.rs` | Partly: computed from input mode and scale (`Layout.chrome`) |
| Button order and side | close rightmost, then maximize (floating) or minimize-as-maximize (tiled/maximized), then minimize, then snap | `Wm::button_rects`, `snap_button` (`wm.rs`), and duplicated in `inner.rs` ~1364 and `render.rs` ~324 for the switcher | **Hard-wired** (hit testing and drawing both) |
| Glyphs | built from small solid squares (an X as a staircase, boxes for maximize); no antialiasing | `close_glyph` etc. | Style fixed |
| Resize handle | 3x3 triangle of dots, bottom-right | `resize_handle` | Fixed |
| Corner radius, shadow, opacity, blur | **none**: everything is `SolidColorRenderElement` rectangles over Smithay's `GlesRenderer` | `render.rs` `quads()` | Not possible with solid quads |
| Snap preview overlay, focus ring | **do not exist** (snap is a button cycling left half / right half / back) | `wm.rs` `cycle_snap` | n/a |
| Environment push | `nativeSetEnvironment(h, rotation, insets, imePx, mouse, hwKeyboard, windowMode, posture, hinge...)`: only ints/bools, `Cmd::SetEnv` on the compositor thread | `jni_api.rs` ~225 | A natural template for a theme push |
| Dependencies | `jni`, `log`, `libc`, `smithay` only: **no serde/JSON** | `compositor/Cargo.toml` | A `key=value` text format needs no new crate |

xdg-decoration (`wm.rs` `Deco`, `wants_chrome`, `inner.rs` `inner_negotiate_decoration`): server-side requested or accepted -> we draw the bar; client-side chosen -> never; client that never binds the protocol -> bar **unless**
the surface has a window geometry smaller than the buffer (the sign of client-side shadows) or it already started an interactive move/resize (`csd_hint`). The comment says GTK 3 and GTK 4 never bind the protocol.

### 4.2 What happens to GTK 3/4 and libadwaita windows

* They draw their own **header bar (CSD)**, set a window geometry (for their shadow margins) and ask for interactive moves: `wants_chrome` returns false, so **no double title bar** in the normal case. The window gets the grab border from `edges_at` (narrower inside band when no title bar).
* Edge cases: (a) a CSD client that maps without window geometry and before any drag shows our bar first and then drops it (`csd_hint` flips) = **a flash and a content jump**; (b) a GTK app with the header bar disabled
  (`GTK_CSD=0`, or Firefox with "Title bar" enabled in Customize, or `xfce4-terminal` which uses SSD-like plain GTK window) *wants* our bar; fine; (c) maximized libadwaita windows drop their shadow geometry, then look like "Unbound without geometry" until re-negotiated: **unverified** whether the bar can reappear.
* A CSD window's buttons are drawn by the client and follow **`gtk-decoration-layout`**, which xfsettingsd exposes as xfconf `/Gtk/DecorationLayout` (and `gtk-decorations.c` exists in xfce4-settings 4.20.1: verified file list). So per look we set the same layout string for both: macOS-like `close,minimize,maximize:` vs Windows-like `:minimize,maximize,close`, in `gtk-3.0/settings.ini` and `gtk-4.0/settings.ini` (`gtk-decoration-layout=`; a real GTK key, libadwaita headerbars honour it).
* **Recommendation: a per-app-id policy** in the compositor (`auto` default / `always` / `never`), set from a small table in the same theme blob or a separate setting, e.g. `never` for `org.gnome.*`, `org.gtk.*`, `firefox` when its title bar is off, `always` for `xterm`/`Alacritty`-like clients and Xwayland windows that never decorate.
  Also: make Xwayland (X11) windows `always`: they have no CSD unless they are GTK3-on-X11 (then they behave as above).
* **Consistency idea (cheap):** give CSD windows nothing and give SSD windows a title bar whose colour equals the look's `headerbar_bg_color`, so a terminal (SSD bar) and a libadwaita app (CSD bar) look like one family. That alone is most of the visible win and costs only the colour constants.

### 4.3 Proposed theme format (`chrome.v1`, flat `key=value`, no new dependency)

Pushed over JNI like `nativeSetEnvironment`, as **one UTF-8 string** (new entry point `nativeSetChromeTheme(h, text)`, `Cmd::SetTheme(ChromeTheme)`), at desktop start and again when the user changes the look (hot reload sets `dirty = true`). Unknown keys are ignored, missing keys keep the built-in default, so older/newer app+compositor pairs interoperate. Colours are `#RRGGBB` or `#RRGGBBAA`.

```ini
version=1
scheme=dark                      # dark|light: hint for built-in glyph contrast
clear=#0E1116                    # behind all windows (today render.rs CLEAR)
title.active=#1C232C             # today chrome.rs TITLE_ACTIVE
title.inactive=#151A21           # today TITLE_INACTIVE
title.border=#2A3340             # today BORDER; 1 logical px outline when floating
title.text=#E6EDF3               # needs text rendering (4.4); ignored until then
title.text.size=13               # dp
title.text.align=left            # left|center
title.text.inactive=#98A4B3
title.height.touch=52            # dp, today responsive.rs chrome_for
title.height.pointer=30
title.height.maximized.pct=90
grab.touch=24                    # resize border dp (keep >= 24 for touch)
grab.pointer=6
button.size.touch=44
button.size.pointer=28
button.side=right                # left|right (mac-like = left)
button.order=close,maximize,minimize,snap   # outermost first; tokens may be omitted
button.style=square              # square|flat|circle|outline
button.glyph=#E6EDF3
button.close.bg=#C7383D
button.close.fg=#FFFFFF
button.hover=#FFFFFF1A           # needs pointer hover state
button.circle.close=#FF5F57      # circle style only
button.circle.min=#FEBC2E
button.circle.max=#28C840
stripe=app                       # app|accent|none: left stripe colour source (today: app)
stripe.accent=#3DDC97
radius=0                         # dp; >0 needs the rounded-corner path (4.5)
border.width=1
shadow=0                         # dp blur; 0 = none; needs the shadow path
shadow.color=#00000066
focus.ring=#3DDC97               # keyboard/touch focus outline; needs a feature
snap.preview=#3DDC9733           # overlay while dragging near an edge; needs a feature
switcher.scrim=#000000B8
switcher.card=#1C232C
switcher.card.active=#3DDC97
csd.policy=auto                  # auto|always|never; default for apps without a rule
csd.rule.org.gnome.*=never
```

### 4.4 Per-field cost (effort in working days, one engineer who knows the code)

| Field group | Cheap? | Change | Days |
|---|---|---|---|
| Colours: `clear`, `title.active/inactive/border`, `button.glyph`, `close.*`, switcher colours | **Cheap** | Turn `chrome.rs` consts and `render.rs CLEAR` into a `ChromeTheme` struct held in `State`; `window_chrome()` and the switcher take it; parse text; keep consts as defaults; unit tests (the existing `chrome.rs` tests become theme-parametrised); JNI + Kotlin plumbing + hot reload | **1.5** |
| Metrics: title height, grab, button size | Cheap | Feed into `chrome_for()` as dp inputs (already dp-based and scale-aware) | 0.5 |
| `button.side` and `button.order` | Medium | Hit-testing (`Wm::button_rects`, `snap_button`), drawing, the two duplicates in `inner.rs`/`render.rs`, tests for every `Hit` path and the double-tap-to-maximize zone | 1.0 |
| `stripe=none/accent`, `csd.policy` + app-id rules | Cheap | Branch in `window_chrome`; policy hooks into `wants_chrome` | 0.5 + 0.5 |
| `button.style=flat/outline/circle` without antialiasing | Cheap-ish | New glyph builders from quads; circles as staircases look rough | 1.0 |
| **Title text** (`title.text*`) | **Expensive, and a prerequisite for any "real" title bar** | Rasterise glyphs on the CPU with a pure-Rust crate (`fontdue`/`ab_glyph`, both arm64-clean) into an atlas -> Smithay `MemoryRenderBuffer`/texture element; embed a subset of Inter (~300 kB); title string from `xdg_toplevel.set_title` (not stored today: only `app_id` is read); ellipsis, centre alignment, RTL not handled | **4-6** |
| `radius` (rounded corners) | Expensive | Solid quads cannot be rounded. Need either a custom pixel shader (`GlesRenderer::compile_custom_pixel_shader` + `PixelShaderElement`) for the title bar, and a clip shader for the client surface's bottom corners (custom texture shader) or four small "corner mask" elements; interacts with `CropRenderElement`/`RescaleRenderElement` used for windows and with damage tracking | 3-4 (risk: medium) |
| `shadow` | Medium | One `PixelShaderElement` per window (SDF falloff), drawn below the frame; enlarges the damage region by `blur` | 1.5-2 |
| `button.style=circle` with real circles | Medium | Same pixel shader (SDF) as the rounded rect | 0.5 on top of the shader |
| `snap.preview`, `focus.ring` | New features | Preview rectangle while dragging near an edge (needs the drag path in `inner.rs`/`wm.rs`), ring around the focused frame | 1.0 + 0.5 |
| Blur / translucency behind panels | **Not recommended** | Needs offscreen render + multi-pass blur of the layers below; cost grows with area every frame; layer-shell clients (our panel) draw their own translucency (alpha) but cannot blur | 4-6 plus a permanent GPU cost |
| Theme transport, Kotlin `ChromeTheme` table per look, persistence, unit tests | | `nativeSetChromeTheme`, `Cmd::SetTheme`, parser with line numbers in errors, Kotlin `LookCatalog` | 1.0 |

**Totals.** Phase 1 (colours + metrics + side/order + stripe/policy + transport + tests): **about 4-5 days**. Phase 2 (title text): **4-6 days**. Phase 3 (rounded corners, shadows, real circles, preview/ring): **6-8 days**. All three: roughly **15-19 days**.

### 4.5 Rendering-cost notes

The compositor renders with Smithay's `GlesRenderer` on the Android GPU (EGL/GLES inside the app process), independent of the guest's Zink/llvmpipe; client buffers come in as `wl_shm` and are uploaded with `glTexSubImage2D` for damaged rectangles only
(`render.rs` module docs). Chrome is a handful of solid-colour elements per window, so it is essentially free today. Rounded corners and shadows add fragment-shader work only for the covered pixels: a soft shadow is one extra quad per window of frame size + blur radius, alpha-blended.
On a 2880x1840 panel at 120 Hz, three shadowed floating windows are a modest fill-rate increase, but they **enlarge damage rectangles** (the output damage tracker re-renders the shadow area when a window moves), so the cost shows up during window drags, not in steady state. Measure with the existing `nativeStats` before enabling by default; ship `shadow=0, radius=0` as the safe profile for low-end GPUs and the *Classic*, *High contrast* looks.
Opacity of whole windows is cheap (element alpha); **blur is not** and is out of scope.

### 4.6 Per-look chrome theme


* **AndroKern Dark**: bar `#1C232C` / inactive `#151A21`, border `#2A3340`, glyph `#E6EDF3`, close `#C7383D`, buttons **right**, style **square**, title **left**, radius 0 dp, app stripe.
* **AndroKern Light**: bar `#FFFFFF` / inactive `#EEF2F5`, border `#D5DDE5`, glyph `#14202B`, close `#B3261E`, buttons **right**, style **square**, title **left**, radius 0 dp, app stripe.
* **Material**: bar `#FFFFFF` / inactive `#F1F3F4`, border `#DADCE0`, glyph `#5F6368`, close `#D93025`, buttons **right**, style **flat**, title **left**, radius 0 dp, no stripe.
* **Dock (macOS-like)**: bar `#ECECEE` / inactive `#F5F5F7`, border `#D2D2D7`, glyph `#6E6E73`, close `#FF5F57`, buttons **left**, style **circle**, title **center**, radius 10 dp, no stripe.
* **Taskbar (Windows-like)**: bar `#FFFFFF` / inactive `#F3F3F3`, border `#D1D1D1`, glyph `#1A1A1A`, close `#C42B1C`, buttons **right**, style **flat**, title **left**, radius 0 dp, no stripe.
* **High contrast**: bar `#000000` / inactive `#1A1A1A`, border `#FFFFFF`, glyph `#FFFFFF`, close `#FF5252`, buttons **right**, style **square**, title **left**, radius 0 dp, no stripe.
* **Classic Xfce**: bar `#CFCDCA` / inactive `#E2E0DD`, border `#9A9895`, glyph `#3C3C3C`, close `#CC0000`, buttons **right**, style **classic**, title **left**, radius 0 dp, no stripe.
* **Nord Night**: bar `#3B4252` / inactive `#2E3440`, border `#4C566A`, glyph `#D8DEE9`, close `#BF616A`, buttons **right**, style **square**, title **left**, radius 0 dp, app stripe.
* **Mocha (Catppuccin)**: bar `#313244` / inactive `#181825`, border `#45475A`, glyph `#CDD6F4`, close `#F38BA8`, buttons **right**, style **square**, title **left**, radius 0 dp, app stripe.
* **Tablet XL**: bar `#1C232C` / inactive `#151A21`, border `#2A3340`, glyph `#E6EDF3`, close `#C7383D`, buttons **right**, style **square**, title **left**, radius 0 dp, app stripe.

Phase 1 can deliver the **colours and the side/order** for all ten looks; "circle", "centered title" and "radius" in Dock/Mocha need phases 2-3 and are shown in the mock-up only.

## 5. Part B: GTK 4 / libadwaita apps

### 5.1 What a compositor cannot do

GTK 4 and libadwaita apps draw **everything themselves** into a `wl_surface`: header bar, buttons, colours, rounded window corners and shadows (client-side decoration). The compositor receives pixels. It cannot restyle widgets, change their
colours after the fact, or replace their header bar. It *can*: choose whether to add its own bar (`xdg-decoration`, section 4.2), place and clip windows, and draw things *around* them (shadow, border). Anything inside the surface has to come from the **client's own configuration**, which we control through files and environment variables in the guest session.

### 5.2 What does work (verified from libadwaita 1.7.6 source and docs)

trixie ships `libadwaita-1-0` **1.7.6-1~deb13u1** (516 kB / 2.8 MB) and `libgtk-4-1` 4.18.6+ds-2 (verified on packages.debian.org). All facts below come from `sources.debian.org/data/main/liba/libadwaita-1/1.7.6-1~deb13u1/src/`:

| Mechanism | How it works in 1.7.6 | Needs | Use |
|---|---|---|---|
| **Colour scheme** (dark/light) | `AdwSettings` reads (in this order) the debug environment variable **`ADW_DEBUG_COLOR_SCHEME`** = `default` / `prefer-dark` / `prefer-light` (`init_debug` runs first and marks the feature found), else the **XDG Settings portal** `org.freedesktop.appearance color-scheme`, else GSettings `org.gnome.desktop.interface color-scheme` **only if `ADW_DISABLE_PORTAL=1`** (the GSettings impl guards on `adw_get_disable_portal()`), else nothing (apps stay light). | Env var: nothing. Portal: `xdg-desktop-portal` (399 kB / 2.2 MB) + a backend, e.g. `xdg-desktop-portal-gtk` (125 kB / 0.7 MB) or `-xapp` (59 kB / 0.3 MB, Xfce backend). GSettings: `gsettings-desktop-schemas` (683 kB / 5.7 MB; `dconf-gsettings-backend` is already installed). | **Set `ADW_DEBUG_COLOR_SCHEME` from `androkern-session`.** Zero packages, zero daemons. |
| **Accent colour** (libadwaita >= 1.6, source has `AdwAccentColor`) | Same order: `ADW_DEBUG_ACCENT_COLOR` = `blue teal green yellow orange red pink purple slate`; portal `accent-color` `(ddd)` mapped to the nearest of those nine; GSettings `accent-color` enum only with `ADW_DISABLE_PORTAL=1`. | | The env var selects the *stock* accent only. For **our exact colour** use the named-colour override below. |
| **Named-colour overrides** | libadwaita's stylesheet is built from `@define-color` names (`accent_bg_color`, `window_bg_color`, `headerbar_bg_color`, `sidebar_bg_color`, `card_bg_color`, ...; `_defaults.scss`) and exposes `--accent-bg-color` style CSS variables derived from them (`_colors.scss`). Its stylesheet is added at `GTK_STYLE_PROVIDER_PRIORITY_THEME` (grep of `adw-style-manager.c`); the user file **`~/.config/gtk-4.0/gtk.css` is loaded at USER priority, which is higher**, so `@define-color accent_bg_color #3DDC97;` there recolours every libadwaita app. GTK 4.18 docs list it as the user override file. | one text file | **Core of Part B.** Generated per look (5.3). |
| `GTK_THEME` environment variable | GTK docs: "makes GTK use the named theme instead of `gtk-theme-name`"; `GTK_THEME=Adwaita:dark` picks a variant. For **libadwaita** it does not control dark: libadwaita sets `gtk-application-prefer-dark-theme` itself from its colour scheme and logs a warning if anyone else does (`warn_prefer_dark_theme`, verified). It loads its stylesheet *after* the GTK theme at the same THEME priority, so a GTK theme's rules lose to libadwaita's for the same selectors. | | **Do not rely on `GTK_THEME`** for libadwaita. It is fine for plain GTK 4 apps (which use the theme named). Do not set it globally for GTK 3 either (it would override per-look `gtk-theme-name`). |
| **High contrast** | portal `contrast` or GSettings `org.gnome.desktop.a11y.interface high-contrast`, or `ADW_DEBUG_HIGH_CONTRAST=1`; GTK3-style detection of theme name `HighContrast`(`Inverse`) in the legacy impl. | | The High-contrast look sets `ADW_DEBUG_HIGH_CONTRAST=1` plus its overlay. |
| Fonts | libadwaita also reads `document-font-name` / `monospace-font-name` (portal/GSettings). GTK 4 reads `gtk-font-name` from `~/.config/gtk-4.0/settings.ini` | | Write `gtk-font-name` in `gtk-4.0/settings.ini`. |
| Plain GTK 4 apps (no libadwaita) | Honour `gtk-theme-name` and `gtk-icon-theme-name` from `settings.ini`; a theme with a `gtk-4.0` directory works (Orchis, Arc, Yaru, Breeze, Greybird light, Nordic, Dracula: verified from file lists). | `settings.ini` | Works as for GTK 3. |
| GTK 4 themes for libadwaita via symlink | Orchis' own README: "This fix is just a link from selected Orchis gtk-4.0 theme in `$HOME/.theme` to `$HOME/.config/gtk-4.0/gtk.css`" (also `assets/` and `gtk-dark.css`). | | Our overlay looks do not need it; skin looks can *either* link their theme's `gtk-4.0/gtk.css` (**the packaged themes ship it under `/usr/share/themes/<name>/gtk-4.0/`**) or use our colour block. We prefer our block: smaller, deterministic, no symlink to a path that apt can remove. |
| `AdwStyleManager` in-app preference | An app may force its scheme (`FORCE_DARK`); then env/portal is ignored for that app. A few apps do (GNOME Console style). | | Nothing to do. |

**Environment block** that `androkern-session` would export (before launching the panel, so every child inherits it; values per look):

```sh
export ADW_DISABLE_PORTAL=1                 # no portal in the guest: avoids a blocking D-Bus Read (G_MAXINT timeout in read_setting)
export ADW_DEBUG_COLOR_SCHEME=prefer-dark   # prefer-light for light looks
export ADW_DEBUG_ACCENT_COLOR=green         # stock accent nearest to the look's accent (nearest-RGB over libadwaita's 9)
export ADW_DEBUG_HIGH_CONTRAST=1            # only in the High contrast look
```

Caveats: the `ADW_DEBUG_*` names are documented as debugging aids in the source (`init_debug`), not as API: they exist in 1.7.6 but a later libadwaita could rename them. Fallback layer: when `org.gnome.desktop.interface` has the key (needs `gsettings-desktop-schemas`), also write
`color-scheme` and `accent-color` through `gsettings` (works because `ADW_DISABLE_PORTAL=1` enables the GSettings impl). **Unverified on the device:** that apps start without the portal (no D-Bus activation attempt in the proot session), that `gsettings` writes persist (dconf under proot).

### 5.3 Generated `~/.config/gtk-4.0/gtk.css` per look

Colour names are libadwaita's (`_defaults.scss`, verified list: `accent_*`, `destructive_*`, `success_*`, `warning_*`, `error_*`, `window_*`, `view_*`, `headerbar_*`, `sidebar_*`, `card_*`, `dialog_*`, `popover_*`). Derived from each look's palette (`win`->window, `view`, `hdr`->headerbar, `side`->sidebar, `card`, `acc`->accent). The block is wrapped in markers; our touch CSS block
(headerbar min-height etc., optional) is a second marked block. Contrast of `accent_fg_color` against `accent_bg_color` was chosen by hand to keep >= 4.5:1; **not machine-checked** (an installer unit test should compute WCAG ratios for every look: proposal).

Idempotent apply for these files (also used for `gtk-3.0/gtk.css`):

1. File absent: create it with only our blocks.
2. File present with our `androkern-look-begin` marker: replace **only the text between the markers** (write temp, `mv`); never touch the rest.
3. File present without our markers: **prepend** our block (so the user's own rules later in the file still win), and keep a one-time copy as `gtk.css.androkern-backup`.
4. Never delete the file; "Reset look" removes only the marked block.
5. If the user has a symlink there (Orchis/WhiteSur `--libadwaita` install), do **nothing** and report "gtk-4.0/gtk.css is managed by you" in the log/UI.


## 6. The ten looks

Overview (installed MB = sum of listed packages standalone, over the base add-on; shared dependencies counted once; see section 10 for marginal costs):

| # | Look | Kind | GTK theme | Icons | Panel | Chrome buttons | Palette | +MB installed / download | Touch |
|---|---|---|---|---|---|---|---|---|---|

| 1 | **AndroKern Dark** | overlay | Adwaita overlay | Adwaita | bottom bar 56 px | right | ██ `#151A21` ██ `#3DDC97` ██ `#E6EDF3` | +31.1 / 7.1 | ★★★★★ |
| 2 | **AndroKern Light** | overlay | Adwaita overlay | Adwaita | bottom bar 56 px | right | ██ `#F4F6F8` ██ `#0B7A52` ██ `#14202B` | +31.1 / 7.1 | ★★★★★ |
| 3 | **Material** | skin | Orchis-Light | Adwaita | bottom bar 56 px | right | ██ `#FAFAFA` ██ `#1A73E8` ██ `#202124` | +23.6 / 5.6 | ★★★★☆ |
| 4 | **Dock (macOS-like)** | skin | Orchis-Light | elementary | top 32 + dock 64 | left | ██ `#F5F5F7` ██ `#0A84FF` ██ `#1D1D1F` | +69.1 / 8.5 | ★★★☆☆ |
| 5 | **Taskbar (Windows-like)** | skin | Arc | Adwaita | bottom taskbar 48 px | right | ██ `#F3F3F3` ██ `#0067C0` ██ `#1A1A1A` | +15.9 / 4.1 | ★★★★☆ |
| 6 | **High contrast** | overlay | Adwaita overlay | Adwaita | bottom bar 64 px | right | ██ `#000000` ██ `#FFD600` ██ `#FFFFFF` | +28.1 / 5.1 | ★★★★★ |
| 7 | **Classic Xfce** | skin | Greybird | Tango | top 40 px | right | ██ `#EDECEB` ██ `#3498DB` ██ `#3C3C3C` | +5.6 / 0.6 | ★★☆☆☆ |
| 8 | **Nord Night** | overlay | Adwaita overlay | Adwaita | bottom bar 56 px | right | ██ `#2E3440` ██ `#88C0D0` ██ `#D8DEE9` | +31.1 / 7.1 | ★★★★★ |
| 9 | **Mocha (Catppuccin)** | overlay | Adwaita overlay | Adwaita | bottom pill 56 px, 70% | right | ██ `#1E1E2E` ██ `#CBA6F7` ██ `#CDD6F4` | +31.1 / 7.1 | ★★★★★ |
| 10 | **Tablet XL** | overlay | Adwaita overlay | Adwaita | bottom bar 64 px | right | ██ `#151A21` ██ `#3DDC97` ██ `#E6EDF3` | +31.1 / 7.1 | ★★★★★ |

Colour chips (██) render as swatches on GitHub next to the backticked hex; the HTML preview shows all palettes at once. Touch stars: 5 = big targets out of the box. Palette values for *skin* looks (Material, Dock, Taskbar, Classic) are **approximate, taken from the design languages they imitate**, not from the theme files; the libadwaita block therefore recolours libadwaita apps to this approximation (it will differ slightly from the Orchis/Arc GTK 3 colours until values are extracted from the theme at build time).

### 6.1 AndroKern Dark

*Our palette, dark: the default.* The reference look; all other overlay looks differ only in the palette block, panel layout and fonts.

**Palette** (UI)

| window | view | header | sidebar | card | text | muted | border | accent | on-accent | ok | warn | error | panel |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| ██ `#151A21` | ██ `#0E1116` | ██ `#1C232C` | ██ `#12161C` | ██ `#1C232C` | ██ `#E6EDF3` | ██ `#98A4B3` | ██ `#2A3340` | ██ `#3DDC97` | ██ `#06241A` | ██ `#3DDC97` | ██ `#FFB454` | ██ `#FF8A80` | ██ `#151A21` |

**Terminal scheme** (bg ██ `#151A21`, fg ██ `#E6EDF3`, cursor ██ `#3DDC97`): `#1C232C` `#FF8A80` `#3DDC97` `#FFB454` `#6CB6FF` `#D2A8FF` `#56D4DD` `#E6EDF3` `#2A3340` `#FFADA6` `#6FEBB4` `#FFCB85` `#9ECBFF` `#E2C5FF` `#8CE8EF` `#FFFFFF`

**Ingredients**

| Package | Version | Download kB | Installed kB | Licence (Debian copyright) |
|---|---|---|---|---|
| `fonts-inter` | 4.1+ds-1 | 4508.3 | 21291 | OFL-1.1 (+ Apache-2.0/GPL-2+ build files per Debian copyright) |
| `fonts-jetbrains-mono` | 2.304+ds-5 | 704.0 | 7461 | Debian copyright: Apache-2 ; GPL-3+ (upstream: OFL-1.1) |
| `adwaita-icon-theme-legacy` | 46.2-2 | 2053.6 | 3129 | CC-BY-SA-3.0 / LGPL-3 (as adwaita-icon-theme; not re-checked) |
| **Total** | | **7.1 MB** | **31.1 MB** | |

Already installed by the base add-on / dependencies, not counted: `adwaita-icon-theme` (Adwaita icons and cursors), `tango-icon-theme`, `fonts-dejavu-core`, `fonts-noto-core`, `librsvg2-common`, `dconf-gsettings-backend`.

**`look.conf`** (what the apply script reads; section 8):

```ini
id=androkern-dark
version=1
scheme=dark
gtk.theme=AndroKern-androkern-dark
gtk.prefer_dark=0               # the dark variant is compiled into the theme
gtk.theme.generated=yes (sassc, SCSS variables above)
icon.theme=Adwaita            # composite theme Inherits=AdwaitaLegacy,hicolor (own index.theme, verified)
cursor.theme=Adwaita
cursor.size=32
font.ui=Inter 11
font.mono=JetBrains Mono 11
xft.dpi=96
decoration.layout=:minimize,maximize,close
panel.layout=bar
panel.size=56
panel.icon_size=40
panel.length=100
panel.opacity=100
panel.position=bottom
desktop.icon_size=64
desktop.wallpaper=wallpapers/androkern-dark.svg
desktop.wallpaper.style=5          # zoomed
term.scheme=ak-dark
firefox.theme=dark
adw.scheme=prefer-dark
adw.accent=teal              # stock accent nearest to #3DDC97
chrome=chrome/androkern-dark.v1
```

**Panel layout** (`xfce4-panel`, plugin order left to right): `whiskermenu | launcher(terminal) launcher(files) launcher(firefox) | separator(expand) | systray | pulseaudio | power-manager-plugin | clock(time + date)`

Panel properties (verified property names from `panel-application.c`/`panel-window.c` in xfce4-panel 4.20.4: `size, icon-size, length, length-adjust, nrows, mode, position, autohide-behavior, enter-opacity, leave-opacity, background-style, background-rgba, dark-mode, enable-struts, position-locked`):

```sh
# panel-1 (bottom bar)
xfconf-query -c xfce4-panel -p /panels/panel-1/size -n -t uint -s 56
xfconf-query -c xfce4-panel -p /panels/panel-1/icon-size -n -t uint -s 40
xfconf-query -c xfce4-panel -p /panels/panel-1/length -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/length-adjust -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/mode -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/nrows -n -t uint -s 1
xfconf-query -c xfce4-panel -p /panels/panel-1/enter-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/leave-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/autohide-behavior -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/background-style -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/dark-mode -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/position-locked -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/position -n -t string -s "p=10;x=0;y=0"   # p=6 top, p=10 bottom (section 13.4 item 4)
```

**GTK 3 theme** `AndroKern-androkern-dark` = GTK 3.24 Adwaita SCSS compiled with these `_colors.scss` values (plus the touch block of section 3 at size M and the panel rules below appended to the compiled CSS):

```scss
// _colors.scss of the generated theme AndroKern-androkern-dark: only these variables are replaced (GTK 3.24.49-3 gtk/theme/Adwaita/_colors.scss, variant dark);
// every other colour in the theme is derived from them by the SCSS functions (shade, mix, lighten, ...)
$variant: 'dark';
$base_color: #0E1116;
$text_color: #E6EDF3;
$bg_color: #151A21;
$fg_color: #E6EDF3;
$selected_bg_color: #3DDC97;
$selected_fg_color: #06241A;
$headerbar_color: #1C232C;
$menu_color: #1C232C;
$popover_bg_color: #1C232C;
$sidebar_bg_color: #12161C;
$borders_color: #2A3340;
$warning_color: #FFB454;
$error_color: #FF8A80;
$success_color: #3DDC97;
```

**Panel CSS** (selector `.xfce4-panel.background` and its `button` children verified in Greybird `_xfce.scss`; `#whiskermenu-window` verified in whiskermenu `window.cpp`; the rest is unverified):

```css
.xfce4-panel.background { background-color: #151A21; color: #E6EDF3; border-radius: 0; border-top: 1px solid #2A3340; }
.xfce4-panel.background button { color: #E6EDF3; border-radius: 10px; background: transparent; box-shadow: none; }
.xfce4-panel.background button:hover { background-color: rgba(61,220,151,0.16); }
.xfce4-panel.background button:checked, .xfce4-panel.background button:active { background-color: rgba(61,220,151,0.24); box-shadow: inset 0 -3px #3DDC97; }
#whiskermenu-window { background-color: #1C232C; color: #E6EDF3; }
```

(Skin looks: omit the colour rules and keep only the sizing rules, the theme styles the panel itself.)

**GTK 4 / libadwaita** `~/.config/gtk-4.0/gtk.css` managed block (generated from the palette):

```css
/* androkern-look-begin id=androkern-dark v=1 (managed block: rewritten on look change; edit outside the markers) */
@define-color accent_bg_color #3DDC97;
@define-color accent_fg_color #06241A;
@define-color accent_color #3DDC97;
@define-color window_bg_color #151A21;
@define-color window_fg_color #E6EDF3;
@define-color view_bg_color #0E1116;
@define-color view_fg_color #E6EDF3;
@define-color headerbar_bg_color #1C232C;
@define-color headerbar_fg_color #E6EDF3;
@define-color headerbar_border_color #2A3340;
@define-color headerbar_backdrop_color #151A21;
@define-color headerbar_shade_color rgba(0,0,0,.36);
@define-color sidebar_bg_color #12161C;
@define-color sidebar_fg_color #E6EDF3;
@define-color sidebar_backdrop_color #151A21;
@define-color sidebar_border_color #2A3340;
@define-color sidebar_shade_color rgba(0,0,0,.36);
@define-color card_bg_color #1C232C;
@define-color card_fg_color #E6EDF3;
@define-color card_shade_color rgba(0,0,0,.36);
@define-color dialog_bg_color #151A21;
@define-color dialog_fg_color #E6EDF3;
@define-color popover_bg_color #1C232C;
@define-color popover_fg_color #E6EDF3;
@define-color success_bg_color #3DDC97;
@define-color success_fg_color #06241A;
@define-color warning_bg_color #FFB454;
@define-color warning_fg_color #000000;
@define-color error_bg_color #FF8A80;
@define-color error_fg_color #000000;
@define-color destructive_bg_color #FF8A80;
@define-color destructive_fg_color #000000;
/* androkern-look-end */
```

Session environment for this look: `ADW_DEBUG_COLOR_SCHEME=prefer-dark`, `ADW_DEBUG_ACCENT_COLOR=teal`.

**Browser:** Firefox follows the GTK theme for its chrome; managed `user.js` block (the existing `androkern-begin/end` markers): built-in dark theme (`firefox-compact-dark@mozilla.org`) + `ui.systemUsesDarkTheme=1`. Accent: from the GTK `selected_bg_color`; exact tab-strip colour would need `userChrome.css` (unverified, optional). Chrome/Electron: `--force-dark-mode` is a per-app flag (not done here).

**Wallpaper:** generated SVG `hex` (#0E1116 -> #13241F, style hex), < 3 kB, rendered by xfdesktop through `librsvg2-common` (already installed).

**Trade-offs:** Zero themes to download: everything is an overlay on the GTK 3 built-in Adwaita (+ ~32 MB of fonts and fallback icons). Exact brand colours. Adwaita widget shapes are tall and rounded, good for touch; the look is less distinctive than a full theme.

### 6.2 AndroKern Light

*Our palette, light.* Identical ingredients to AndroKern Dark: switching between them is free and instant (no download).

**Palette** (UI)

| window | view | header | sidebar | card | text | muted | border | accent | on-accent | ok | warn | error | panel |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| ██ `#F4F6F8` | ██ `#FFFFFF` | ██ `#FFFFFF` | ██ `#E9EDF1` | ██ `#FFFFFF` | ██ `#14202B` | ██ `#52606F` | ██ `#D5DDE5` | ██ `#0B7A52` | ██ `#FFFFFF` | ██ `#0B7A52` | ██ `#9A5B00` | ██ `#B3261E` | ██ `#FFFFFF` |

**Terminal scheme** (bg ██ `#FFFFFF`, fg ██ `#14202B`, cursor ██ `#0B7A52`): `#14202B` `#B3261E` `#0B7A52` `#9A5B00` `#1D5FA8` `#7B3FA0` `#0E7C86` `#D5DDE5` `#52606F` `#D32F2F` `#128A5C` `#B87000` `#2F78C4` `#9254BA` `#1696A2` `#FFFFFF`

**Ingredients**

| Package | Version | Download kB | Installed kB | Licence (Debian copyright) |
|---|---|---|---|---|
| `fonts-inter` | 4.1+ds-1 | 4508.3 | 21291 | OFL-1.1 (+ Apache-2.0/GPL-2+ build files per Debian copyright) |
| `fonts-jetbrains-mono` | 2.304+ds-5 | 704.0 | 7461 | Debian copyright: Apache-2 ; GPL-3+ (upstream: OFL-1.1) |
| `adwaita-icon-theme-legacy` | 46.2-2 | 2053.6 | 3129 | CC-BY-SA-3.0 / LGPL-3 (as adwaita-icon-theme; not re-checked) |
| **Total** | | **7.1 MB** | **31.1 MB** | |

Already installed by the base add-on / dependencies, not counted: `adwaita-icon-theme` (Adwaita icons and cursors), `tango-icon-theme`, `fonts-dejavu-core`, `fonts-noto-core`, `librsvg2-common`, `dconf-gsettings-backend`.

**`look.conf`** (what the apply script reads; section 8):

```ini
id=androkern-light
version=1
scheme=light
gtk.theme=AndroKern-androkern-light
gtk.prefer_dark=0               # the dark variant is compiled into the theme
gtk.theme.generated=yes (sassc, SCSS variables above)
icon.theme=Adwaita            # composite theme Inherits=AdwaitaLegacy,hicolor (own index.theme, verified)
cursor.theme=Adwaita
cursor.size=32
font.ui=Inter 11
font.mono=JetBrains Mono 11
xft.dpi=96
decoration.layout=:minimize,maximize,close
panel.layout=bar
panel.size=56
panel.icon_size=40
panel.length=100
panel.opacity=100
panel.position=bottom
desktop.icon_size=64
desktop.wallpaper=wallpapers/androkern-light.svg
desktop.wallpaper.style=5          # zoomed
term.scheme=ak-light
firefox.theme=light
adw.scheme=prefer-light
adw.accent=green              # stock accent nearest to #0B7A52
chrome=chrome/androkern-light.v1
```

**Panel layout** (`xfce4-panel`, plugin order left to right): `whiskermenu | launcher(terminal) launcher(files) launcher(firefox) | separator(expand) | systray | pulseaudio | power-manager-plugin | clock(time + date)`

Panel properties (verified property names from `panel-application.c`/`panel-window.c` in xfce4-panel 4.20.4: `size, icon-size, length, length-adjust, nrows, mode, position, autohide-behavior, enter-opacity, leave-opacity, background-style, background-rgba, dark-mode, enable-struts, position-locked`):

```sh
# panel-1 (bottom bar)
xfconf-query -c xfce4-panel -p /panels/panel-1/size -n -t uint -s 56
xfconf-query -c xfce4-panel -p /panels/panel-1/icon-size -n -t uint -s 40
xfconf-query -c xfce4-panel -p /panels/panel-1/length -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/length-adjust -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/mode -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/nrows -n -t uint -s 1
xfconf-query -c xfce4-panel -p /panels/panel-1/enter-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/leave-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/autohide-behavior -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/background-style -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/dark-mode -n -t bool -s false
xfconf-query -c xfce4-panel -p /panels/panel-1/position-locked -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/position -n -t string -s "p=10;x=0;y=0"   # p=6 top, p=10 bottom (section 13.4 item 4)
```

**GTK 3 theme** `AndroKern-androkern-light` = GTK 3.24 Adwaita SCSS compiled with these `_colors.scss` values (plus the touch block of section 3 at size M and the panel rules below appended to the compiled CSS):

```scss
// _colors.scss of the generated theme AndroKern-androkern-light: only these variables are replaced (GTK 3.24.49-3 gtk/theme/Adwaita/_colors.scss, variant light);
// every other colour in the theme is derived from them by the SCSS functions (shade, mix, lighten, ...)
$variant: 'light';
$base_color: #FFFFFF;
$text_color: #14202B;
$bg_color: #F4F6F8;
$fg_color: #14202B;
$selected_bg_color: #0B7A52;
$selected_fg_color: #FFFFFF;
$headerbar_color: #FFFFFF;
$menu_color: #FFFFFF;
$popover_bg_color: #FFFFFF;
$sidebar_bg_color: #E9EDF1;
$borders_color: #D5DDE5;
$warning_color: #9A5B00;
$error_color: #B3261E;
$success_color: #0B7A52;
```

**Panel CSS** (selector `.xfce4-panel.background` and its `button` children verified in Greybird `_xfce.scss`; `#whiskermenu-window` verified in whiskermenu `window.cpp`; the rest is unverified):

```css
.xfce4-panel.background { background-color: #FFFFFF; color: #14202B; border-radius: 0; border-top: 1px solid #D5DDE5; }
.xfce4-panel.background button { color: #14202B; border-radius: 10px; background: transparent; box-shadow: none; }
.xfce4-panel.background button:hover { background-color: rgba(11,122,82,0.16); }
.xfce4-panel.background button:checked, .xfce4-panel.background button:active { background-color: rgba(11,122,82,0.24); box-shadow: inset 0 -3px #0B7A52; }
#whiskermenu-window { background-color: #FFFFFF; color: #14202B; }
```

(Skin looks: omit the colour rules and keep only the sizing rules, the theme styles the panel itself.)

**GTK 4 / libadwaita** `~/.config/gtk-4.0/gtk.css` managed block (generated from the palette):

```css
/* androkern-look-begin id=androkern-light v=1 (managed block: rewritten on look change; edit outside the markers) */
@define-color accent_bg_color #0B7A52;
@define-color accent_fg_color #FFFFFF;
@define-color accent_color #0B7A52;
@define-color window_bg_color #F4F6F8;
@define-color window_fg_color #14202B;
@define-color view_bg_color #FFFFFF;
@define-color view_fg_color #14202B;
@define-color headerbar_bg_color #FFFFFF;
@define-color headerbar_fg_color #14202B;
@define-color headerbar_border_color #D5DDE5;
@define-color headerbar_backdrop_color #F4F6F8;
@define-color headerbar_shade_color rgba(0,0,6,.12);
@define-color sidebar_bg_color #E9EDF1;
@define-color sidebar_fg_color #14202B;
@define-color sidebar_backdrop_color #F4F6F8;
@define-color sidebar_border_color #D5DDE5;
@define-color sidebar_shade_color rgba(0,0,6,.12);
@define-color card_bg_color #FFFFFF;
@define-color card_fg_color #14202B;
@define-color card_shade_color rgba(0,0,6,.12);
@define-color dialog_bg_color #F4F6F8;
@define-color dialog_fg_color #14202B;
@define-color popover_bg_color #FFFFFF;
@define-color popover_fg_color #14202B;
@define-color success_bg_color #0B7A52;
@define-color success_fg_color #FFFFFF;
@define-color warning_bg_color #9A5B00;
@define-color warning_fg_color #FFFFFF;
@define-color error_bg_color #B3261E;
@define-color error_fg_color #FFFFFF;
@define-color destructive_bg_color #B3261E;
@define-color destructive_fg_color #FFFFFF;
/* androkern-look-end */
```

Session environment for this look: `ADW_DEBUG_COLOR_SCHEME=prefer-light`, `ADW_DEBUG_ACCENT_COLOR=green`.

**Browser:** Firefox follows the GTK theme for its chrome; managed `user.js` block (the existing `androkern-begin/end` markers): built-in light theme (`firefox-compact-light@mozilla.org`) + `ui.systemUsesDarkTheme=0`. Accent: from the GTK `selected_bg_color`; exact tab-strip colour would need `userChrome.css` (unverified, optional). Chrome/Electron: `--force-dark-mode` is a per-app flag (not done here).

**Wallpaper:** generated SVG `hex` (#F4F6F8 -> #E3F4EC, style hex), < 3 kB, rendered by xfdesktop through `librsvg2-common` (already installed).

**Trade-offs:** Pair of AndroKern Dark (same packages, +0 MB). Light accent #0B7A52 is the contrast-safe variant from the app, a bit dull next to the dark neon green.

### 6.3 Material

*Orchis (Material Design), light or dark.* Dark variant: `Orchis-Dark` (same package), palette `#202124 / #303134 / #8AB4F8` (approximate).

**Palette** (UI)

| window | view | header | sidebar | card | text | muted | border | accent | on-accent | ok | warn | error | panel |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| ██ `#FAFAFA` | ██ `#FFFFFF` | ██ `#FFFFFF` | ██ `#F1F3F4` | ██ `#FFFFFF` | ██ `#202124` | ██ `#5F6368` | ██ `#DADCE0` | ██ `#1A73E8` | ██ `#FFFFFF` | ██ `#188038` | ██ `#E37400` | ██ `#D93025` | ██ `#FFFFFF` |

**Terminal scheme** (bg ██ `#FFFFFF`, fg ██ `#202124`, cursor ██ `#1A73E8`): `#202124` `#D93025` `#188038` `#E37400` `#1A73E8` `#9334E6` `#12B5CB` `#DADCE0` `#5F6368` `#EA4335` `#34A853` `#FBBC04` `#4285F4` `#A142F4` `#24C1E0` `#FFFFFF`

**Ingredients**

| Package | Version | Download kB | Installed kB | Licence (Debian copyright) |
|---|---|---|---|---|
| `orchis-gtk-theme` | 2024-11-03+ds-1 | 220.0 | 12895 | GPL-3+ ; GPL-2+ ; LGPL-2.1 ; CC-BY-SA-4.0 |
| `gnome-themes-extra` | 3.28-4 | 506.4 | 534 | LGPL-2.1+ |
| `gnome-themes-extra-data` | 3.28-4 | 557.4 | 996 | LGPL-2.1+ |
| `gtk2-engines-murrine` | 0.98.2-4 | 95.9 | 322 | n/a |
| `gtk2-engines-pixbuf` | 2.24.33-7 | 23.7 | 83 | n/a |
| `fonts-roboto` | 2:0~20170802-4 | 2.9 | 13 | Apache-2.0 |
| `fonts-roboto-unhinted` | 2:0~20170802-4 | 2321.2 | 6234 | Apache-2.0 |
| `adwaita-icon-theme-legacy` | 46.2-2 | 2053.6 | 3129 | CC-BY-SA-3.0 / LGPL-3 (as adwaita-icon-theme; not re-checked) |
| **Total** | | **5.6 MB** | **23.6 MB** | |

Already installed by the base add-on / dependencies, not counted: `adwaita-icon-theme` (Adwaita icons and cursors), `tango-icon-theme`, `fonts-dejavu-core`, `fonts-noto-core`, `librsvg2-common`, `dconf-gsettings-backend`. Orchis/Arc also pull `gnome-themes-extra(-data)`, `gtk2-engines-murrine`, `gtk2-engines-pixbuf` (counted).

**`look.conf`** (what the apply script reads; section 8):

```ini
id=material
version=1
scheme=light
gtk.theme=Orchis-Light
gtk.prefer_dark=0               # the dark variant is compiled into the theme
gtk.theme.generated=no (packaged theme; touch block in ~/.config/gtk-3.0/gtk.css)
icon.theme=Adwaita            # composite theme Inherits=AdwaitaLegacy,hicolor (own index.theme, verified)
cursor.theme=Adwaita
cursor.size=32
font.ui=Roboto 11
font.mono=JetBrains Mono 11
xft.dpi=96
decoration.layout=:minimize,maximize,close
panel.layout=bar
panel.size=56
panel.icon_size=40
panel.length=100
panel.opacity=100
panel.position=bottom
desktop.icon_size=64
desktop.wallpaper=wallpapers/material.svg
desktop.wallpaper.style=5          # zoomed
term.scheme=mat
firefox.theme=light
adw.scheme=prefer-light
adw.accent=blue              # stock accent nearest to #1A73E8
chrome=chrome/material.v1
```

**Panel layout** (`xfce4-panel`, plugin order left to right): `whiskermenu | launcher(terminal) launcher(files) launcher(firefox) | separator(expand) | systray | pulseaudio | power-manager-plugin | clock(time + date)`

Panel properties (verified property names from `panel-application.c`/`panel-window.c` in xfce4-panel 4.20.4: `size, icon-size, length, length-adjust, nrows, mode, position, autohide-behavior, enter-opacity, leave-opacity, background-style, background-rgba, dark-mode, enable-struts, position-locked`):

```sh
# panel-1 (bottom bar)
xfconf-query -c xfce4-panel -p /panels/panel-1/size -n -t uint -s 56
xfconf-query -c xfce4-panel -p /panels/panel-1/icon-size -n -t uint -s 40
xfconf-query -c xfce4-panel -p /panels/panel-1/length -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/length-adjust -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/mode -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/nrows -n -t uint -s 1
xfconf-query -c xfce4-panel -p /panels/panel-1/enter-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/leave-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/autohide-behavior -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/background-style -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/dark-mode -n -t bool -s false
xfconf-query -c xfce4-panel -p /panels/panel-1/position-locked -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/position -n -t string -s "p=10;x=0;y=0"   # p=6 top, p=10 bottom (section 13.4 item 4)
```

**Panel CSS** (selector `.xfce4-panel.background` and its `button` children verified in Greybird `_xfce.scss`; `#whiskermenu-window` verified in whiskermenu `window.cpp`; the rest is unverified):

```css
.xfce4-panel.background { background-color: #FFFFFF; color: #202124; border-radius: 0; border-top: 1px solid #DADCE0; }
.xfce4-panel.background button { color: #202124; border-radius: 10px; background: transparent; box-shadow: none; }
.xfce4-panel.background button:hover { background-color: rgba(26,115,232,0.16); }
.xfce4-panel.background button:checked, .xfce4-panel.background button:active { background-color: rgba(26,115,232,0.24); box-shadow: inset 0 -3px #1A73E8; }
#whiskermenu-window { background-color: #FFFFFF; color: #202124; }
```

(Skin looks: omit the colour rules and keep only the sizing rules, the theme styles the panel itself.)

**GTK 4 / libadwaita** `~/.config/gtk-4.0/gtk.css` managed block (generated from the palette):

```css
/* androkern-look-begin id=material v=1 (managed block: rewritten on look change; edit outside the markers) */
@define-color accent_bg_color #1A73E8;
@define-color accent_fg_color #FFFFFF;
@define-color accent_color #1A73E8;
@define-color window_bg_color #FAFAFA;
@define-color window_fg_color #202124;
@define-color view_bg_color #FFFFFF;
@define-color view_fg_color #202124;
@define-color headerbar_bg_color #FFFFFF;
@define-color headerbar_fg_color #202124;
@define-color headerbar_border_color #DADCE0;
@define-color headerbar_backdrop_color #FAFAFA;
@define-color headerbar_shade_color rgba(0,0,6,.12);
@define-color sidebar_bg_color #F1F3F4;
@define-color sidebar_fg_color #202124;
@define-color sidebar_backdrop_color #FAFAFA;
@define-color sidebar_border_color #DADCE0;
@define-color sidebar_shade_color rgba(0,0,6,.12);
@define-color card_bg_color #FFFFFF;
@define-color card_fg_color #202124;
@define-color card_shade_color rgba(0,0,6,.12);
@define-color dialog_bg_color #FAFAFA;
@define-color dialog_fg_color #202124;
@define-color popover_bg_color #FFFFFF;
@define-color popover_fg_color #202124;
@define-color success_bg_color #188038;
@define-color success_fg_color #FFFFFF;
@define-color warning_bg_color #E37400;
@define-color warning_fg_color #FFFFFF;
@define-color error_bg_color #D93025;
@define-color error_fg_color #FFFFFF;
@define-color destructive_bg_color #D93025;
@define-color destructive_fg_color #FFFFFF;
/* androkern-look-end */
```

Session environment for this look: `ADW_DEBUG_COLOR_SCHEME=prefer-light`, `ADW_DEBUG_ACCENT_COLOR=blue`.

**Browser:** Firefox follows the GTK theme for its chrome; managed `user.js` block (the existing `androkern-begin/end` markers): built-in light theme (`firefox-compact-light@mozilla.org`) + `ui.systemUsesDarkTheme=0`. Accent: from the GTK `selected_bg_color`; exact tab-strip colour would need `userChrome.css` (unverified, optional). Chrome/Electron: `--force-dark-mode` is a per-app flag (not done here).

**Wallpaper:** generated SVG `wave` (#E8F0FE -> #D2E3FC, style wave), < 3 kB, rendered by xfdesktop through `librsvg2-common` (already installed).

**Trade-offs:** A real full theme from the Debian archive (Orchis 2024-11-03), GTK 3 and GTK 4 assets included. Use the plain variants, not -Compact (compact shrinks padding: bad for touch). Palette above is approximate: read exact values from the theme at build time.

### 6.4 Dock (macOS-like)

*Top bar + bottom dock, buttons on the left.* Needs phases 2-3 of section 4 to look right (left traffic lights, centred titles, rounded corners). With phase 1 only the bar colours and left button side are possible.

**Palette** (UI)

| window | view | header | sidebar | card | text | muted | border | accent | on-accent | ok | warn | error | panel |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| ██ `#F5F5F7` | ██ `#FFFFFF` | ██ `#ECECEE` | ██ `#E8E8EB` | ██ `#FFFFFF` | ██ `#1D1D1F` | ██ `#6E6E73` | ██ `#D2D2D7` | ██ `#0A84FF` | ██ `#FFFFFF` | ██ `#34C759` | ██ `#FF9F0A` | ██ `#FF3B30` | ██ `#F5F5F7` |

**Terminal scheme** (bg ██ `#FFFFFF`, fg ██ `#1D1D1F`, cursor ██ `#0A84FF`): `#1D1D1F` `#C23B22` `#2E8B57` `#B8860B` `#0A60C2` `#8E44AD` `#1B8A9A` `#D2D2D7` `#6E6E73` `#FF3B30` `#34C759` `#FF9F0A` `#0A84FF` `#AF52DE` `#32ADE6` `#FFFFFF`

**Ingredients**

| Package | Version | Download kB | Installed kB | Licence (Debian copyright) |
|---|---|---|---|---|
| `orchis-gtk-theme` | 2024-11-03+ds-1 | 220.0 | 12895 | GPL-3+ ; GPL-2+ ; LGPL-2.1 ; CC-BY-SA-4.0 |
| `gnome-themes-extra` | 3.28-4 | 506.4 | 534 | LGPL-2.1+ |
| `gnome-themes-extra-data` | 3.28-4 | 557.4 | 996 | LGPL-2.1+ |
| `gtk2-engines-murrine` | 0.98.2-4 | 95.9 | 322 | n/a |
| `gtk2-engines-pixbuf` | 2.24.33-7 | 23.7 | 83 | n/a |
| `elementary-icon-theme` | 8.1.0-1 | 2781.8 | 34627 | GPL-3.0-or-later ; CC0-1.0 ; GPL-2.0 ; Expat |
| `fonts-inter` | 4.1+ds-1 | 4508.3 | 21291 | OFL-1.1 (+ Apache-2.0/GPL-2+ build files per Debian copyright) |
| **Total** | | **8.5 MB** | **69.1 MB** | |

Already installed by the base add-on / dependencies, not counted: `adwaita-icon-theme` (Adwaita icons and cursors), `tango-icon-theme`, `fonts-dejavu-core`, `fonts-noto-core`, `librsvg2-common`, `dconf-gsettings-backend`. Orchis/Arc also pull `gnome-themes-extra(-data)`, `gtk2-engines-murrine`, `gtk2-engines-pixbuf` (counted).

**`look.conf`** (what the apply script reads; section 8):

```ini
id=dock
version=1
scheme=light
gtk.theme=Orchis-Light
gtk.prefer_dark=0               # the dark variant is compiled into the theme
gtk.theme.generated=no (packaged theme; touch block in ~/.config/gtk-3.0/gtk.css)
icon.theme=AndroKern-Elementary            # composite theme Inherits=elementary,Adwaita,hicolor (generated)
cursor.theme=Adwaita
cursor.size=32
font.ui=Inter 11
font.mono=JetBrains Mono 11
xft.dpi=96
decoration.layout=close,minimize,maximize:
panel.layout=dock
panel.size=64
panel.icon_size=48
panel.length=58
panel.opacity=92
panel.position=both
desktop.icon_size=64
desktop.wallpaper=wallpapers/dock.svg
desktop.wallpaper.style=5          # zoomed
term.scheme=mac
firefox.theme=light
adw.scheme=prefer-light
adw.accent=blue              # stock accent nearest to #0A84FF
chrome=chrome/dock.v1
```

**Panel layout** (`xfce4-panel`, plugin order left to right): `panel-1 (top, 32 px): whiskermenu("label only") | separator(expand) | clock(centred, date+time) | separator(expand) | systray | pulseaudio | power ;  panel-2 (bottom, 64 px, 58 % centred): launcher x5 | separator(thin) | showdesktop`

Panel properties (verified property names from `panel-application.c`/`panel-window.c` in xfce4-panel 4.20.4: `size, icon-size, length, length-adjust, nrows, mode, position, autohide-behavior, enter-opacity, leave-opacity, background-style, background-rgba, dark-mode, enable-struts, position-locked`):

```sh
# panel-1 (see layout)
# panel-1 = top bar 32 px; panel-2 = bottom dock 64 px, 58% long, centred
xfconf-query -c xfce4-panel -p /panels/panel-1/size -n -t uint -s 32
xfconf-query -c xfce4-panel -p /panels/panel-1/icon-size -n -t uint -s 20
xfconf-query -c xfce4-panel -p /panels/panel-1/length -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/length-adjust -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/mode -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/nrows -n -t uint -s 1
xfconf-query -c xfce4-panel -p /panels/panel-1/enter-opacity -n -t uint -s 92
xfconf-query -c xfce4-panel -p /panels/panel-1/leave-opacity -n -t uint -s 92
xfconf-query -c xfce4-panel -p /panels/panel-1/autohide-behavior -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/background-style -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/dark-mode -n -t bool -s false
xfconf-query -c xfce4-panel -p /panels/panel-1/position-locked -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/position -n -t string -s "p=6;x=0;y=0"   # p=6 top, p=10 bottom (section 13.4 item 4)
xfconf-query -c xfce4-panel -p /panels/panel-2/size -n -t uint -s 64
xfconf-query -c xfce4-panel -p /panels/panel-2/length -n -t uint -s 58
xfconf-query -c xfce4-panel -p /panels/panel-2/position -n -t string -s "p=10;x=0;y=0"
```

**Panel CSS** (selector `.xfce4-panel.background` and its `button` children verified in Greybird `_xfce.scss`; `#whiskermenu-window` verified in whiskermenu `window.cpp`; the rest is unverified):

```css
.xfce4-panel.background { background-color: rgba(245,245,247,0.92); color: #1D1D1F; border-radius: 14px 14px 0 0; border-top: 1px solid #D2D2D7; }
.xfce4-panel.background button { color: #1D1D1F; border-radius: 10px; background: transparent; box-shadow: none; }
.xfce4-panel.background button:hover { background-color: rgba(10,132,255,0.16); }
.xfce4-panel.background button:checked, .xfce4-panel.background button:active { background-color: rgba(10,132,255,0.24); box-shadow: inset 0 -3px #0A84FF; }
#whiskermenu-window { background-color: #FFFFFF; color: #1D1D1F; }
```

(Skin looks: omit the colour rules and keep only the sizing rules, the theme styles the panel itself.)

**GTK 4 / libadwaita** `~/.config/gtk-4.0/gtk.css` managed block (generated from the palette):

```css
/* androkern-look-begin id=dock v=1 (managed block: rewritten on look change; edit outside the markers) */
@define-color accent_bg_color #0A84FF;
@define-color accent_fg_color #FFFFFF;
@define-color accent_color #0A84FF;
@define-color window_bg_color #F5F5F7;
@define-color window_fg_color #1D1D1F;
@define-color view_bg_color #FFFFFF;
@define-color view_fg_color #1D1D1F;
@define-color headerbar_bg_color #ECECEE;
@define-color headerbar_fg_color #1D1D1F;
@define-color headerbar_border_color #D2D2D7;
@define-color headerbar_backdrop_color #F5F5F7;
@define-color headerbar_shade_color rgba(0,0,6,.12);
@define-color sidebar_bg_color #E8E8EB;
@define-color sidebar_fg_color #1D1D1F;
@define-color sidebar_backdrop_color #F5F5F7;
@define-color sidebar_border_color #D2D2D7;
@define-color sidebar_shade_color rgba(0,0,6,.12);
@define-color card_bg_color #FFFFFF;
@define-color card_fg_color #1D1D1F;
@define-color card_shade_color rgba(0,0,6,.12);
@define-color dialog_bg_color #F5F5F7;
@define-color dialog_fg_color #1D1D1F;
@define-color popover_bg_color #FFFFFF;
@define-color popover_fg_color #1D1D1F;
@define-color success_bg_color #34C759;
@define-color success_fg_color #FFFFFF;
@define-color warning_bg_color #FF9F0A;
@define-color warning_fg_color #FFFFFF;
@define-color error_bg_color #FF3B30;
@define-color error_fg_color #FFFFFF;
@define-color destructive_bg_color #FF3B30;
@define-color destructive_fg_color #FFFFFF;
/* androkern-look-end */
```

Session environment for this look: `ADW_DEBUG_COLOR_SCHEME=prefer-light`, `ADW_DEBUG_ACCENT_COLOR=blue`.

**Browser:** Firefox follows the GTK theme for its chrome; managed `user.js` block (the existing `androkern-begin/end` markers): built-in light theme (`firefox-compact-light@mozilla.org`) + `ui.systemUsesDarkTheme=0`. Accent: from the GTK `selected_bg_color`; exact tab-strip colour would need `userChrome.css` (unverified, optional). Chrome/Electron: `--force-dark-mode` is a per-app flag (not done here).

**Wallpaper:** generated SVG `grad` (#3A4A9E -> #B36CC4, style grad), < 3 kB, rendered by xfdesktop through `librsvg2-common` (already installed).

**Trade-offs:** Closest feel with Debian-only packages (Orchis + elementary icons). True WhiteSur needs a pinned git build (sassc) and is bigger. Left-side traffic-light buttons and centred titles need compositor work (side + text rendering). The dock is an ordinary xfce4-panel at 58% length: it sits flush on the bottom edge (no floating gap) and has no magnification or running indicators (tasklist empty).

### 6.5 Taskbar (Windows-like)

*Bottom taskbar, start button, tray + 2-line clock.* Dark variant: `Arc-Dark`. Real taskbar behaviour (running-app buttons) is blocked on `wlr-foreign-toplevel-management`.

**Palette** (UI)

| window | view | header | sidebar | card | text | muted | border | accent | on-accent | ok | warn | error | panel |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| ██ `#F3F3F3` | ██ `#FFFFFF` | ██ `#FFFFFF` | ██ `#EDEDED` | ██ `#FFFFFF` | ██ `#1A1A1A` | ██ `#605E5C` | ██ `#D1D1D1` | ██ `#0067C0` | ██ `#FFFFFF` | ██ `#0F7B0F` | ██ `#9D5D00` | ██ `#C42B1C` | ██ `#F3F3F3` |

**Terminal scheme** (bg ██ `#0C0C0C`, fg ██ `#CCCCCC`, cursor ██ `#FFFFFF`): `#0C0C0C` `#C50F1F` `#13A10E` `#C19C00` `#0037DA` `#881798` `#3A96DD` `#CCCCCC` `#767676` `#E74856` `#16C60C` `#F9F1A5` `#3B78FF` `#B4009E` `#61D6D6` `#F2F2F2`

**Ingredients**

| Package | Version | Download kB | Installed kB | Licence (Debian copyright) |
|---|---|---|---|---|
| `arc-theme` | 20221218-1 | 363.2 | 8369 | GPL-3+ ; GPL-2+ |
| `gnome-themes-extra` | 3.28-4 | 506.4 | 534 | LGPL-2.1+ |
| `gnome-themes-extra-data` | 3.28-4 | 557.4 | 996 | LGPL-2.1+ |
| `gtk2-engines-murrine` | 0.98.2-4 | 95.9 | 322 | n/a |
| `gtk2-engines-pixbuf` | 2.24.33-7 | 23.7 | 83 | n/a |
| `adwaita-icon-theme-legacy` | 46.2-2 | 2053.6 | 3129 | CC-BY-SA-3.0 / LGPL-3 (as adwaita-icon-theme; not re-checked) |
| `fonts-open-sans` | 1.11-2 | 560.7 | 2822 | Apache-2.0 |
| **Total** | | **4.1 MB** | **15.9 MB** | |

Already installed by the base add-on / dependencies, not counted: `adwaita-icon-theme` (Adwaita icons and cursors), `tango-icon-theme`, `fonts-dejavu-core`, `fonts-noto-core`, `librsvg2-common`, `dconf-gsettings-backend`. Orchis/Arc also pull `gnome-themes-extra(-data)`, `gtk2-engines-murrine`, `gtk2-engines-pixbuf` (counted).

**`look.conf`** (what the apply script reads; section 8):

```ini
id=taskbar
version=1
scheme=light
gtk.theme=Arc
gtk.prefer_dark=0               # the dark variant is compiled into the theme
gtk.theme.generated=no (packaged theme; touch block in ~/.config/gtk-3.0/gtk.css)
icon.theme=Adwaita            # composite theme Inherits=AdwaitaLegacy,hicolor (own index.theme, verified)
cursor.theme=Adwaita
cursor.size=32
font.ui=Open Sans 11
font.mono=JetBrains Mono 11
xft.dpi=96
decoration.layout=:minimize,maximize,close
panel.layout=taskbar
panel.size=48
panel.icon_size=32
panel.length=100
panel.opacity=100
panel.position=bottom
desktop.icon_size=64
desktop.wallpaper=wallpapers/taskbar.svg
desktop.wallpaper.style=5          # zoomed
term.scheme=win
firefox.theme=light
adw.scheme=prefer-light
adw.accent=teal              # stock accent nearest to #0067C0
chrome=chrome/taskbar.v1
```

**Panel layout** (`xfce4-panel`, plugin order left to right): `separator(expand) | whiskermenu(icon only, centred) | launcher x4 | separator(expand) | systray | pulseaudio | clock(two lines: time over date)`

Panel properties (verified property names from `panel-application.c`/`panel-window.c` in xfce4-panel 4.20.4: `size, icon-size, length, length-adjust, nrows, mode, position, autohide-behavior, enter-opacity, leave-opacity, background-style, background-rgba, dark-mode, enable-struts, position-locked`):

```sh
# panel-1 (bottom bar)
xfconf-query -c xfce4-panel -p /panels/panel-1/size -n -t uint -s 48
xfconf-query -c xfce4-panel -p /panels/panel-1/icon-size -n -t uint -s 32
xfconf-query -c xfce4-panel -p /panels/panel-1/length -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/length-adjust -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/mode -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/nrows -n -t uint -s 1
xfconf-query -c xfce4-panel -p /panels/panel-1/enter-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/leave-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/autohide-behavior -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/background-style -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/dark-mode -n -t bool -s false
xfconf-query -c xfce4-panel -p /panels/panel-1/position-locked -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/position -n -t string -s "p=10;x=0;y=0"   # p=6 top, p=10 bottom (section 13.4 item 4)
```

**Panel CSS** (selector `.xfce4-panel.background` and its `button` children verified in Greybird `_xfce.scss`; `#whiskermenu-window` verified in whiskermenu `window.cpp`; the rest is unverified):

```css
.xfce4-panel.background { background-color: #F3F3F3; color: #1A1A1A; border-radius: 0; border-top: 1px solid #D1D1D1; }
.xfce4-panel.background button { color: #1A1A1A; border-radius: 10px; background: transparent; box-shadow: none; }
.xfce4-panel.background button:hover { background-color: rgba(0,103,192,0.16); }
.xfce4-panel.background button:checked, .xfce4-panel.background button:active { background-color: rgba(0,103,192,0.24); box-shadow: inset 0 -3px #0067C0; }
#whiskermenu-window { background-color: #FFFFFF; color: #1A1A1A; }
```

(Skin looks: omit the colour rules and keep only the sizing rules, the theme styles the panel itself.)

**GTK 4 / libadwaita** `~/.config/gtk-4.0/gtk.css` managed block (generated from the palette):

```css
/* androkern-look-begin id=taskbar v=1 (managed block: rewritten on look change; edit outside the markers) */
@define-color accent_bg_color #0067C0;
@define-color accent_fg_color #FFFFFF;
@define-color accent_color #0067C0;
@define-color window_bg_color #F3F3F3;
@define-color window_fg_color #1A1A1A;
@define-color view_bg_color #FFFFFF;
@define-color view_fg_color #1A1A1A;
@define-color headerbar_bg_color #FFFFFF;
@define-color headerbar_fg_color #1A1A1A;
@define-color headerbar_border_color #D1D1D1;
@define-color headerbar_backdrop_color #F3F3F3;
@define-color headerbar_shade_color rgba(0,0,6,.12);
@define-color sidebar_bg_color #EDEDED;
@define-color sidebar_fg_color #1A1A1A;
@define-color sidebar_backdrop_color #F3F3F3;
@define-color sidebar_border_color #D1D1D1;
@define-color sidebar_shade_color rgba(0,0,6,.12);
@define-color card_bg_color #FFFFFF;
@define-color card_fg_color #1A1A1A;
@define-color card_shade_color rgba(0,0,6,.12);
@define-color dialog_bg_color #F3F3F3;
@define-color dialog_fg_color #1A1A1A;
@define-color popover_bg_color #FFFFFF;
@define-color popover_fg_color #1A1A1A;
@define-color success_bg_color #0F7B0F;
@define-color success_fg_color #FFFFFF;
@define-color warning_bg_color #9D5D00;
@define-color warning_fg_color #FFFFFF;
@define-color error_bg_color #C42B1C;
@define-color error_fg_color #FFFFFF;
@define-color destructive_bg_color #C42B1C;
@define-color destructive_fg_color #FFFFFF;
/* androkern-look-end */
```

Session environment for this look: `ADW_DEBUG_COLOR_SCHEME=prefer-light`, `ADW_DEBUG_ACCENT_COLOR=teal`.

**Browser:** Firefox follows the GTK theme for its chrome; managed `user.js` block (the existing `androkern-begin/end` markers): built-in light theme (`firefox-compact-light@mozilla.org`) + `ui.systemUsesDarkTheme=0`. Accent: from the GTK `selected_bg_color`; exact tab-strip colour would need `userChrome.css` (unverified, optional). Chrome/Electron: `--force-dark-mode` is a per-app flag (not done here).

**Wallpaper:** generated SVG `wave` (#0B3D91 -> #5AA9E6, style wave), < 3 kB, rendered by xfdesktop through `librsvg2-common` (already installed).

**Trade-offs:** Familiar layout for Windows users. BLOCKER for the taskbar idea: the panel task list is empty in inner mode (no wlr-foreign-toplevel-management, docs/PHASE5-PROGRESS.md), so it is a launcher bar until the compositor exports toplevels (Smithay 0.7 only has ext-foreign-toplevel-list). Arc is unmaintained upstream (jnsh fork is alive; Debian ships 20221218) but is stable GTK 3.

### 6.6 High contrast

*Accessibility: black, white, yellow.* Also available inverse (black on white): palette swap in the same overlay. No wallpaper image, 2 px outlines, focus ring accent.

**Palette** (UI)

| window | view | header | sidebar | card | text | muted | border | accent | on-accent | ok | warn | error | panel |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| ██ `#000000` | ██ `#000000` | ██ `#000000` | ██ `#000000` | ██ `#0A0A0A` | ██ `#FFFFFF` | ██ `#E0E0E0` | ██ `#FFFFFF` | ██ `#FFD600` | ██ `#000000` | ██ `#00FF66` | ██ `#FFD600` | ██ `#FF5252` | ██ `#000000` |

**Terminal scheme** (bg ██ `#000000`, fg ██ `#FFFFFF`, cursor ██ `#FFD600`): `#000000` `#FF5252` `#00FF66` `#FFD600` `#40C4FF` `#FF80FF` `#18FFFF` `#FFFFFF` `#808080` `#FF8A8A` `#69FF9E` `#FFEA00` `#80D8FF` `#FFA6FF` `#84FFFF` `#FFFFFF`

**Ingredients**

| Package | Version | Download kB | Installed kB | Licence (Debian copyright) |
|---|---|---|---|---|
| `fonts-inter` | 4.1+ds-1 | 4508.3 | 21291 | OFL-1.1 (+ Apache-2.0/GPL-2+ build files per Debian copyright) |
| `fonts-jetbrains-mono` | 2.304+ds-5 | 704.0 | 7461 | Debian copyright: Apache-2 ; GPL-3+ (upstream: OFL-1.1) |
| **Total** | | **5.1 MB** | **28.1 MB** | |

Already installed by the base add-on / dependencies, not counted: `adwaita-icon-theme` (Adwaita icons and cursors), `tango-icon-theme`, `fonts-dejavu-core`, `fonts-noto-core`, `librsvg2-common`, `dconf-gsettings-backend`.

**`look.conf`** (what the apply script reads; section 8):

```ini
id=contrast
version=1
scheme=dark
gtk.theme=AndroKern-contrast
gtk.prefer_dark=0               # the dark variant is compiled into the theme
gtk.theme.generated=yes (sassc, SCSS variables above)
icon.theme=Adwaita            # composite theme Inherits=AdwaitaLegacy,hicolor (own index.theme, verified)
cursor.theme=Adwaita
cursor.size=48
font.ui=Inter 13
font.mono=JetBrains Mono 13
xft.dpi=96
decoration.layout=:minimize,maximize,close
panel.layout=bar
panel.size=64
panel.icon_size=48
panel.length=100
panel.opacity=100
panel.position=bottom
desktop.icon_size=80
desktop.wallpaper=solid:#000000
desktop.wallpaper.style=5          # zoomed
term.scheme=hc
firefox.theme=dark
adw.scheme=prefer-dark
adw.accent=yellow              # stock accent nearest to #FFD600
chrome=chrome/contrast.v1
```

**Panel layout** (`xfce4-panel`, plugin order left to right): `whiskermenu | launcher(terminal) launcher(files) launcher(firefox) | separator(expand) | systray | pulseaudio | power-manager-plugin | clock(time + date)`

Panel properties (verified property names from `panel-application.c`/`panel-window.c` in xfce4-panel 4.20.4: `size, icon-size, length, length-adjust, nrows, mode, position, autohide-behavior, enter-opacity, leave-opacity, background-style, background-rgba, dark-mode, enable-struts, position-locked`):

```sh
# panel-1 (bottom bar)
xfconf-query -c xfce4-panel -p /panels/panel-1/size -n -t uint -s 64
xfconf-query -c xfce4-panel -p /panels/panel-1/icon-size -n -t uint -s 48
xfconf-query -c xfce4-panel -p /panels/panel-1/length -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/length-adjust -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/mode -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/nrows -n -t uint -s 1
xfconf-query -c xfce4-panel -p /panels/panel-1/enter-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/leave-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/autohide-behavior -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/background-style -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/dark-mode -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/position-locked -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/position -n -t string -s "p=10;x=0;y=0"   # p=6 top, p=10 bottom (section 13.4 item 4)
```

**GTK 3 theme** `AndroKern-contrast` = GTK 3.24 Adwaita SCSS compiled with these `_colors.scss` values (plus the touch block of section 3 at size M and the panel rules below appended to the compiled CSS):

```scss
// _colors.scss of the generated theme AndroKern-contrast: only these variables are replaced (GTK 3.24.49-3 gtk/theme/Adwaita/_colors.scss, variant dark);
// every other colour in the theme is derived from them by the SCSS functions (shade, mix, lighten, ...)
$variant: 'dark';
$base_color: #000000;
$text_color: #FFFFFF;
$bg_color: #000000;
$fg_color: #FFFFFF;
$selected_bg_color: #FFD600;
$selected_fg_color: #000000;
$headerbar_color: #000000;
$menu_color: #0A0A0A;
$popover_bg_color: #0A0A0A;
$sidebar_bg_color: #000000;
$borders_color: #FFFFFF;
$warning_color: #FFD600;
$error_color: #FF5252;
$success_color: #00FF66;
```

**Panel CSS** (selector `.xfce4-panel.background` and its `button` children verified in Greybird `_xfce.scss`; `#whiskermenu-window` verified in whiskermenu `window.cpp`; the rest is unverified):

```css
.xfce4-panel.background { background-color: #000000; color: #FFFFFF; border-radius: 0; border-top: 2px solid #FFFFFF; }
.xfce4-panel.background button { color: #FFFFFF; border-radius: 10px; background: transparent; box-shadow: none; }
.xfce4-panel.background button:hover { background-color: rgba(255,214,0,0.16); }
.xfce4-panel.background button:checked, .xfce4-panel.background button:active { background-color: rgba(255,214,0,0.24); box-shadow: inset 0 -3px #FFD600; }
#whiskermenu-window { background-color: #0A0A0A; color: #FFFFFF; }
```

(Skin looks: omit the colour rules and keep only the sizing rules, the theme styles the panel itself.)

**GTK 4 / libadwaita** `~/.config/gtk-4.0/gtk.css` managed block (generated from the palette):

```css
/* androkern-look-begin id=contrast v=1 (managed block: rewritten on look change; edit outside the markers) */
@define-color accent_bg_color #FFD600;
@define-color accent_fg_color #000000;
@define-color accent_color #FFD600;
@define-color window_bg_color #000000;
@define-color window_fg_color #FFFFFF;
@define-color view_bg_color #000000;
@define-color view_fg_color #FFFFFF;
@define-color headerbar_bg_color #000000;
@define-color headerbar_fg_color #FFFFFF;
@define-color headerbar_border_color #FFFFFF;
@define-color headerbar_backdrop_color #000000;
@define-color headerbar_shade_color rgba(0,0,0,.36);
@define-color sidebar_bg_color #000000;
@define-color sidebar_fg_color #FFFFFF;
@define-color sidebar_backdrop_color #000000;
@define-color sidebar_border_color #FFFFFF;
@define-color sidebar_shade_color rgba(0,0,0,.36);
@define-color card_bg_color #0A0A0A;
@define-color card_fg_color #FFFFFF;
@define-color card_shade_color rgba(0,0,0,.36);
@define-color dialog_bg_color #000000;
@define-color dialog_fg_color #FFFFFF;
@define-color popover_bg_color #0A0A0A;
@define-color popover_fg_color #FFFFFF;
@define-color success_bg_color #00FF66;
@define-color success_fg_color #000000;
@define-color warning_bg_color #FFD600;
@define-color warning_fg_color #000000;
@define-color error_bg_color #FF5252;
@define-color error_fg_color #000000;
@define-color destructive_bg_color #FF5252;
@define-color destructive_fg_color #000000;
/* androkern-look-end */
```

Session environment for this look: `ADW_DEBUG_COLOR_SCHEME=prefer-dark`, `ADW_DEBUG_ACCENT_COLOR=yellow`, `ADW_DEBUG_HIGH_CONTRAST=1`.

**Browser:** Firefox follows the GTK theme for its chrome; managed `user.js` block (the existing `androkern-begin/end` markers): built-in dark theme (`firefox-compact-dark@mozilla.org`) + `ui.systemUsesDarkTheme=1`. Accent: from the GTK `selected_bg_color`; exact tab-strip colour would need `userChrome.css` (unverified, optional). Chrome/Electron: `--force-dark-mode` is a per-app flag (not done here).

**Wallpaper:** generated SVG `flat` (#000000 -> #000000, style flat), < 3 kB, rendered by xfdesktop through `librsvg2-common` (already installed).

**Trade-offs:** Maximum legibility: 2 px white outlines, yellow focus ring, text labels on the panel, no transparency, no wallpaper image, larger text. libadwaita honours a high-contrast preference (portal/GSettings, or theme name HighContrast); see section B. Ships as an overlay, so it costs almost nothing.

### 6.7 Classic Xfce

*Greybird + Tango, top panel: the retro look.* The only look whose panel is on top and whose window bar can stay the default compositor grey: zero chrome work needed.

**Palette** (UI)

| window | view | header | sidebar | card | text | muted | border | accent | on-accent | ok | warn | error | panel |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| ██ `#EDECEB` | ██ `#FFFFFF` | ██ `#DAD8D5` | ██ `#E6E5E3` | ██ `#FFFFFF` | ██ `#3C3C3C` | ██ `#6E6E6E` | ██ `#B5B3B0` | ██ `#3498DB` | ██ `#FFFFFF` | ██ `#4E9A06` | ██ `#C4A000` | ██ `#CC0000` | ██ `#3A3A3A` |

**Terminal scheme** (bg ██ `#FFFFFF`, fg ██ `#3C3C3C`, cursor ██ `#3498DB`): `#3C3C3C` `#CC0000` `#4E9A06` `#C4A000` `#3465A4` `#75507B` `#06989A` `#D3D7CF` `#555753` `#EF2929` `#8AE234` `#FCE94F` `#729FCF` `#AD7FA8` `#34E2E2` `#EEEEEC`

**Ingredients**

| Package | Version | Download kB | Installed kB | Licence (Debian copyright) |
|---|---|---|---|---|
| `greybird-gtk-theme` | 3.23.3-1 | 567.8 | 5415 | GPL-2+ or CC-BY-SA-3.0+ |
| `gtk2-engines-murrine` | 0.98.2-4 | 95.9 | 322 | n/a |
| **Total** | | **0.6 MB** | **5.6 MB** | |

Already installed by the base add-on / dependencies, not counted: `adwaita-icon-theme` (Adwaita icons and cursors), `tango-icon-theme`, `fonts-dejavu-core`, `fonts-noto-core`, `librsvg2-common`, `dconf-gsettings-backend`.

**`look.conf`** (what the apply script reads; section 8):

```ini
id=classic
version=1
scheme=light
gtk.theme=Greybird
gtk.prefer_dark=0               # the dark variant is compiled into the theme
gtk.theme.generated=no (packaged theme; touch block in ~/.config/gtk-3.0/gtk.css)
icon.theme=Tango            # composite theme Inherits=gnome (not installed),hicolor
cursor.theme=Adwaita
cursor.size=32
font.ui=DejaVu Sans 11
font.mono=DejaVu Sans Mono 11
xft.dpi=96
decoration.layout=:minimize,maximize,close
panel.layout=classic
panel.size=40
panel.icon_size=24
panel.length=100
panel.opacity=100
panel.position=top
desktop.icon_size=64
desktop.wallpaper=wallpapers/classic.svg
desktop.wallpaper.style=5          # zoomed
term.scheme=classic
firefox.theme=light
adw.scheme=prefer-light
adw.accent=blue              # stock accent nearest to #3498DB
chrome=chrome/classic.v1
```

**Panel layout** (`xfce4-panel`, plugin order left to right): `applicationsmenu("Applications" + label) | launcher x3 | separator | tasklist | separator(expand) | pager | systray | pulseaudio | clock (top panel, 40 px)`

Panel properties (verified property names from `panel-application.c`/`panel-window.c` in xfce4-panel 4.20.4: `size, icon-size, length, length-adjust, nrows, mode, position, autohide-behavior, enter-opacity, leave-opacity, background-style, background-rgba, dark-mode, enable-struts, position-locked`):

```sh
# panel-1 (see layout)
xfconf-query -c xfce4-panel -p /panels/panel-1/size -n -t uint -s 40
xfconf-query -c xfce4-panel -p /panels/panel-1/icon-size -n -t uint -s 24
xfconf-query -c xfce4-panel -p /panels/panel-1/length -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/length-adjust -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/mode -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/nrows -n -t uint -s 1
xfconf-query -c xfce4-panel -p /panels/panel-1/enter-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/leave-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/autohide-behavior -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/background-style -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/dark-mode -n -t bool -s false
xfconf-query -c xfce4-panel -p /panels/panel-1/position-locked -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/position -n -t string -s "p=6;x=0;y=0"   # p=6 top, p=10 bottom (section 13.4 item 4)
```

**Panel CSS** (selector `.xfce4-panel.background` and its `button` children verified in Greybird `_xfce.scss`; `#whiskermenu-window` verified in whiskermenu `window.cpp`; the rest is unverified):

```css
.xfce4-panel.background { background-color: #3A3A3A; color: #E8E8E8; border-radius: 0; border-top: 1px solid #B5B3B0; }
.xfce4-panel.background button { color: #E8E8E8; border-radius: 10px; background: transparent; box-shadow: none; }
.xfce4-panel.background button:hover { background-color: rgba(52,152,219,0.16); }
.xfce4-panel.background button:checked, .xfce4-panel.background button:active { background-color: rgba(52,152,219,0.24); box-shadow: inset 0 -3px #3498DB; }
#whiskermenu-window { background-color: #FFFFFF; color: #3C3C3C; }
```

(Skin looks: omit the colour rules and keep only the sizing rules, the theme styles the panel itself.)

**GTK 4 / libadwaita** `~/.config/gtk-4.0/gtk.css` managed block (generated from the palette):

```css
/* androkern-look-begin id=classic v=1 (managed block: rewritten on look change; edit outside the markers) */
@define-color accent_bg_color #3498DB;
@define-color accent_fg_color #FFFFFF;
@define-color accent_color #3498DB;
@define-color window_bg_color #EDECEB;
@define-color window_fg_color #3C3C3C;
@define-color view_bg_color #FFFFFF;
@define-color view_fg_color #3C3C3C;
@define-color headerbar_bg_color #DAD8D5;
@define-color headerbar_fg_color #3C3C3C;
@define-color headerbar_border_color #B5B3B0;
@define-color headerbar_backdrop_color #EDECEB;
@define-color headerbar_shade_color rgba(0,0,6,.12);
@define-color sidebar_bg_color #E6E5E3;
@define-color sidebar_fg_color #3C3C3C;
@define-color sidebar_backdrop_color #EDECEB;
@define-color sidebar_border_color #B5B3B0;
@define-color sidebar_shade_color rgba(0,0,6,.12);
@define-color card_bg_color #FFFFFF;
@define-color card_fg_color #3C3C3C;
@define-color card_shade_color rgba(0,0,6,.12);
@define-color dialog_bg_color #EDECEB;
@define-color dialog_fg_color #3C3C3C;
@define-color popover_bg_color #FFFFFF;
@define-color popover_fg_color #3C3C3C;
@define-color success_bg_color #4E9A06;
@define-color success_fg_color #FFFFFF;
@define-color warning_bg_color #C4A000;
@define-color warning_fg_color #FFFFFF;
@define-color error_bg_color #CC0000;
@define-color error_fg_color #FFFFFF;
@define-color destructive_bg_color #CC0000;
@define-color destructive_fg_color #FFFFFF;
/* androkern-look-end */
```

Session environment for this look: `ADW_DEBUG_COLOR_SCHEME=prefer-light`, `ADW_DEBUG_ACCENT_COLOR=blue`.

**Browser:** Firefox follows the GTK theme for its chrome; managed `user.js` block (the existing `androkern-begin/end` markers): built-in light theme (`firefox-compact-light@mozilla.org`) + `ui.systemUsesDarkTheme=0`. Accent: from the GTK `selected_bg_color`; exact tab-strip colour would need `userChrome.css` (unverified, optional). Chrome/Electron: `--force-dark-mode` is a per-app flag (not done here).

**Wallpaper:** generated SVG `grad` (#4A6FA5 -> #2C3E5C, style grad), < 3 kB, rendered by xfdesktop through `librsvg2-common` (already installed).

**Trade-offs:** Smallest real theme in the set (5.7 MB incl. engine) and the standard Xfce experience. Greybird has GTK 4 assets only for the light variant (no gtk-4.0 dir in Greybird-dark) and is the least touch-friendly (small paddings): needs the touch CSS overlay. Colours here are approximate.

### 6.8 Nord Night

*Developer look, Nord palette.* Optional skin: pinned `Nordic.tar.xz` (sha256 above, 6.7 MB) extracted to `~/.local/share/themes/Nordic`, set `gtk-theme-name=Nordic`; keeps overlay for libadwaita.

**Palette** (UI)

| window | view | header | sidebar | card | text | muted | border | accent | on-accent | ok | warn | error | panel |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| ██ `#2E3440` | ██ `#2B303B` | ██ `#3B4252` | ██ `#272C36` | ██ `#3B4252` | ██ `#D8DEE9` | ██ `#9AA5B8` | ██ `#4C566A` | ██ `#88C0D0` | ██ `#2E3440` | ██ `#A3BE8C` | ██ `#EBCB8B` | ██ `#BF616A` | ██ `#3B4252` |

**Terminal scheme** (bg ██ `#2E3440`, fg ██ `#D8DEE9`, cursor ██ `#D8DEE9`): `#3B4252` `#BF616A` `#A3BE8C` `#EBCB8B` `#81A1C1` `#B48EAD` `#88C0D0` `#E5E9F0` `#4C566A` `#BF616A` `#A3BE8C` `#EBCB8B` `#81A1C1` `#B48EAD` `#8FBCBB` `#ECEFF4`

**Ingredients**

| Package | Version | Download kB | Installed kB | Licence (Debian copyright) |
|---|---|---|---|---|
| `fonts-inter` | 4.1+ds-1 | 4508.3 | 21291 | OFL-1.1 (+ Apache-2.0/GPL-2+ build files per Debian copyright) |
| `fonts-jetbrains-mono` | 2.304+ds-5 | 704.0 | 7461 | Debian copyright: Apache-2 ; GPL-3+ (upstream: OFL-1.1) |
| `adwaita-icon-theme-legacy` | 46.2-2 | 2053.6 | 3129 | CC-BY-SA-3.0 / LGPL-3 (as adwaita-icon-theme; not re-checked) |
| **Total** | | **7.1 MB** | **31.1 MB** | |

Already installed by the base add-on / dependencies, not counted: `adwaita-icon-theme` (Adwaita icons and cursors), `tango-icon-theme`, `fonts-dejavu-core`, `fonts-noto-core`, `librsvg2-common`, `dconf-gsettings-backend`.

**`look.conf`** (what the apply script reads; section 8):

```ini
id=nord
version=1
scheme=dark
gtk.theme=AndroKern-nord
gtk.prefer_dark=0               # the dark variant is compiled into the theme
gtk.theme.generated=yes (sassc, SCSS variables above)
icon.theme=Adwaita            # composite theme Inherits=AdwaitaLegacy,hicolor (own index.theme, verified)
cursor.theme=Adwaita
cursor.size=32
font.ui=Inter 11
font.mono=JetBrains Mono 11
xft.dpi=96
decoration.layout=:minimize,maximize,close
panel.layout=bar
panel.size=56
panel.icon_size=40
panel.length=100
panel.opacity=100
panel.position=bottom
desktop.icon_size=64
desktop.wallpaper=wallpapers/nord.svg
desktop.wallpaper.style=5          # zoomed
term.scheme=nord
firefox.theme=dark
adw.scheme=prefer-dark
adw.accent=slate              # stock accent nearest to #88C0D0
chrome=chrome/nord.v1
```

**Panel layout** (`xfce4-panel`, plugin order left to right): `whiskermenu | launcher(terminal) launcher(files) launcher(firefox) | separator(expand) | systray | pulseaudio | power-manager-plugin | clock(time + date)`

Panel properties (verified property names from `panel-application.c`/`panel-window.c` in xfce4-panel 4.20.4: `size, icon-size, length, length-adjust, nrows, mode, position, autohide-behavior, enter-opacity, leave-opacity, background-style, background-rgba, dark-mode, enable-struts, position-locked`):

```sh
# panel-1 (bottom bar)
xfconf-query -c xfce4-panel -p /panels/panel-1/size -n -t uint -s 56
xfconf-query -c xfce4-panel -p /panels/panel-1/icon-size -n -t uint -s 40
xfconf-query -c xfce4-panel -p /panels/panel-1/length -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/length-adjust -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/mode -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/nrows -n -t uint -s 1
xfconf-query -c xfce4-panel -p /panels/panel-1/enter-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/leave-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/autohide-behavior -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/background-style -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/dark-mode -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/position-locked -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/position -n -t string -s "p=10;x=0;y=0"   # p=6 top, p=10 bottom (section 13.4 item 4)
```

**GTK 3 theme** `AndroKern-nord` = GTK 3.24 Adwaita SCSS compiled with these `_colors.scss` values (plus the touch block of section 3 at size M and the panel rules below appended to the compiled CSS):

```scss
// _colors.scss of the generated theme AndroKern-nord: only these variables are replaced (GTK 3.24.49-3 gtk/theme/Adwaita/_colors.scss, variant dark);
// every other colour in the theme is derived from them by the SCSS functions (shade, mix, lighten, ...)
$variant: 'dark';
$base_color: #2B303B;
$text_color: #D8DEE9;
$bg_color: #2E3440;
$fg_color: #D8DEE9;
$selected_bg_color: #88C0D0;
$selected_fg_color: #2E3440;
$headerbar_color: #3B4252;
$menu_color: #3B4252;
$popover_bg_color: #3B4252;
$sidebar_bg_color: #272C36;
$borders_color: #4C566A;
$warning_color: #EBCB8B;
$error_color: #BF616A;
$success_color: #A3BE8C;
```

**Panel CSS** (selector `.xfce4-panel.background` and its `button` children verified in Greybird `_xfce.scss`; `#whiskermenu-window` verified in whiskermenu `window.cpp`; the rest is unverified):

```css
.xfce4-panel.background { background-color: #3B4252; color: #ECEFF4; border-radius: 0; border-top: 1px solid #4C566A; }
.xfce4-panel.background button { color: #ECEFF4; border-radius: 10px; background: transparent; box-shadow: none; }
.xfce4-panel.background button:hover { background-color: rgba(136,192,208,0.16); }
.xfce4-panel.background button:checked, .xfce4-panel.background button:active { background-color: rgba(136,192,208,0.24); box-shadow: inset 0 -3px #88C0D0; }
#whiskermenu-window { background-color: #3B4252; color: #D8DEE9; }
```

(Skin looks: omit the colour rules and keep only the sizing rules, the theme styles the panel itself.)

**GTK 4 / libadwaita** `~/.config/gtk-4.0/gtk.css` managed block (generated from the palette):

```css
/* androkern-look-begin id=nord v=1 (managed block: rewritten on look change; edit outside the markers) */
@define-color accent_bg_color #88C0D0;
@define-color accent_fg_color #2E3440;
@define-color accent_color #88C0D0;
@define-color window_bg_color #2E3440;
@define-color window_fg_color #D8DEE9;
@define-color view_bg_color #2B303B;
@define-color view_fg_color #D8DEE9;
@define-color headerbar_bg_color #3B4252;
@define-color headerbar_fg_color #D8DEE9;
@define-color headerbar_border_color #4C566A;
@define-color headerbar_backdrop_color #2E3440;
@define-color headerbar_shade_color rgba(0,0,0,.36);
@define-color sidebar_bg_color #272C36;
@define-color sidebar_fg_color #D8DEE9;
@define-color sidebar_backdrop_color #2E3440;
@define-color sidebar_border_color #4C566A;
@define-color sidebar_shade_color rgba(0,0,0,.36);
@define-color card_bg_color #3B4252;
@define-color card_fg_color #D8DEE9;
@define-color card_shade_color rgba(0,0,0,.36);
@define-color dialog_bg_color #2E3440;
@define-color dialog_fg_color #D8DEE9;
@define-color popover_bg_color #3B4252;
@define-color popover_fg_color #D8DEE9;
@define-color success_bg_color #A3BE8C;
@define-color success_fg_color #2E3440;
@define-color warning_bg_color #EBCB8B;
@define-color warning_fg_color #000000;
@define-color error_bg_color #BF616A;
@define-color error_fg_color #000000;
@define-color destructive_bg_color #BF616A;
@define-color destructive_fg_color #000000;
/* androkern-look-end */
```

Session environment for this look: `ADW_DEBUG_COLOR_SCHEME=prefer-dark`, `ADW_DEBUG_ACCENT_COLOR=slate`.

**Browser:** Firefox follows the GTK theme for its chrome; managed `user.js` block (the existing `androkern-begin/end` markers): built-in dark theme (`firefox-compact-dark@mozilla.org`) + `ui.systemUsesDarkTheme=1`. Accent: from the GTK `selected_bg_color`; exact tab-strip colour would need `userChrome.css` (unverified, optional). Chrome/Electron: `--force-dark-mode` is a per-app flag (not done here).

**Wallpaper:** generated SVG `wave` (#2E3440 -> #3B4252, style wave), < 3 kB, rendered by xfdesktop through `librsvg2-common` (already installed).

**Trade-offs:** Palette is the official Nord one (MIT). Done as an overlay so we depend on no unmaintained theme. Nordic (EliverLara, GPL-3.0, v2.2.0 prebuilt tarball, 6.7 MB unpacked) is an optional higher-fidelity skin but its last release is from 2022.

### 6.9 Mocha (Catppuccin)

*Developer look, Catppuccin Mocha palette.* Dracula would be a third palette of this engine: `#282A36 / #44475A / #F8F8F2 / #BD93F9`.

**Palette** (UI)

| window | view | header | sidebar | card | text | muted | border | accent | on-accent | ok | warn | error | panel |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| ██ `#1E1E2E` | ██ `#181825` | ██ `#181825` | ██ `#181825` | ██ `#313244` | ██ `#CDD6F4` | ██ `#A6ADC8` | ██ `#45475A` | ██ `#CBA6F7` | ██ `#11111B` | ██ `#A6E3A1` | ██ `#F9E2AF` | ██ `#F38BA8` | ██ `#181825` |

**Terminal scheme** (bg ██ `#1E1E2E`, fg ██ `#CDD6F4`, cursor ██ `#F5E0DC`): `#45475A` `#F38BA8` `#A6E3A1` `#F9E2AF` `#89B4FA` `#F5C2E7` `#94E2D5` `#BAC2DE` `#585B70` `#F38BA8` `#A6E3A1` `#F9E2AF` `#89B4FA` `#F5C2E7` `#94E2D5` `#A6ADC8`

**Ingredients**

| Package | Version | Download kB | Installed kB | Licence (Debian copyright) |
|---|---|---|---|---|
| `fonts-inter` | 4.1+ds-1 | 4508.3 | 21291 | OFL-1.1 (+ Apache-2.0/GPL-2+ build files per Debian copyright) |
| `fonts-jetbrains-mono` | 2.304+ds-5 | 704.0 | 7461 | Debian copyright: Apache-2 ; GPL-3+ (upstream: OFL-1.1) |
| `adwaita-icon-theme-legacy` | 46.2-2 | 2053.6 | 3129 | CC-BY-SA-3.0 / LGPL-3 (as adwaita-icon-theme; not re-checked) |
| **Total** | | **7.1 MB** | **31.1 MB** | |

Already installed by the base add-on / dependencies, not counted: `adwaita-icon-theme` (Adwaita icons and cursors), `tango-icon-theme`, `fonts-dejavu-core`, `fonts-noto-core`, `librsvg2-common`, `dconf-gsettings-backend`.

**`look.conf`** (what the apply script reads; section 8):

```ini
id=mocha
version=1
scheme=dark
gtk.theme=AndroKern-mocha
gtk.prefer_dark=0               # the dark variant is compiled into the theme
gtk.theme.generated=yes (sassc, SCSS variables above)
icon.theme=Adwaita            # composite theme Inherits=AdwaitaLegacy,hicolor (own index.theme, verified)
cursor.theme=Adwaita
cursor.size=32
font.ui=Inter 11
font.mono=JetBrains Mono 11
xft.dpi=96
decoration.layout=:minimize,maximize,close
panel.layout=pill
panel.size=56
panel.icon_size=40
panel.length=70
panel.opacity=100
panel.position=bottom
desktop.icon_size=64
desktop.wallpaper=wallpapers/mocha.svg
desktop.wallpaper.style=5          # zoomed
term.scheme=mocha
firefox.theme=dark
adw.scheme=prefer-dark
adw.accent=pink              # stock accent nearest to #CBA6F7
chrome=chrome/mocha.v1
```

**Panel layout** (`xfce4-panel`, plugin order left to right): `whiskermenu | launcher x3 | separator(expand) | systray | pulseaudio | clock   (panel length 70 %, centred, rounded top corners via CSS)`

Panel properties (verified property names from `panel-application.c`/`panel-window.c` in xfce4-panel 4.20.4: `size, icon-size, length, length-adjust, nrows, mode, position, autohide-behavior, enter-opacity, leave-opacity, background-style, background-rgba, dark-mode, enable-struts, position-locked`):

```sh
# panel-1 (see layout)
xfconf-query -c xfce4-panel -p /panels/panel-1/size -n -t uint -s 56
xfconf-query -c xfce4-panel -p /panels/panel-1/icon-size -n -t uint -s 40
xfconf-query -c xfce4-panel -p /panels/panel-1/length -n -t uint -s 70
xfconf-query -c xfce4-panel -p /panels/panel-1/length-adjust -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/mode -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/nrows -n -t uint -s 1
xfconf-query -c xfce4-panel -p /panels/panel-1/enter-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/leave-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/autohide-behavior -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/background-style -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/dark-mode -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/position-locked -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/position -n -t string -s "p=10;x=0;y=0"   # p=6 top, p=10 bottom (section 13.4 item 4)
```

**GTK 3 theme** `AndroKern-mocha` = GTK 3.24 Adwaita SCSS compiled with these `_colors.scss` values (plus the touch block of section 3 at size M and the panel rules below appended to the compiled CSS):

```scss
// _colors.scss of the generated theme AndroKern-mocha: only these variables are replaced (GTK 3.24.49-3 gtk/theme/Adwaita/_colors.scss, variant dark);
// every other colour in the theme is derived from them by the SCSS functions (shade, mix, lighten, ...)
$variant: 'dark';
$base_color: #181825;
$text_color: #CDD6F4;
$bg_color: #1E1E2E;
$fg_color: #CDD6F4;
$selected_bg_color: #CBA6F7;
$selected_fg_color: #11111B;
$headerbar_color: #181825;
$menu_color: #313244;
$popover_bg_color: #313244;
$sidebar_bg_color: #181825;
$borders_color: #45475A;
$warning_color: #F9E2AF;
$error_color: #F38BA8;
$success_color: #A6E3A1;
```

**Panel CSS** (selector `.xfce4-panel.background` and its `button` children verified in Greybird `_xfce.scss`; `#whiskermenu-window` verified in whiskermenu `window.cpp`; the rest is unverified):

```css
.xfce4-panel.background { background-color: #181825; color: #CDD6F4; border-radius: 14px 14px 0 0; border-top: 1px solid #45475A; }
.xfce4-panel.background button { color: #CDD6F4; border-radius: 10px; background: transparent; box-shadow: none; }
.xfce4-panel.background button:hover { background-color: rgba(203,166,247,0.16); }
.xfce4-panel.background button:checked, .xfce4-panel.background button:active { background-color: rgba(203,166,247,0.24); box-shadow: inset 0 -3px #CBA6F7; }
#whiskermenu-window { background-color: #313244; color: #CDD6F4; }
```

(Skin looks: omit the colour rules and keep only the sizing rules, the theme styles the panel itself.)

**GTK 4 / libadwaita** `~/.config/gtk-4.0/gtk.css` managed block (generated from the palette):

```css
/* androkern-look-begin id=mocha v=1 (managed block: rewritten on look change; edit outside the markers) */
@define-color accent_bg_color #CBA6F7;
@define-color accent_fg_color #11111B;
@define-color accent_color #CBA6F7;
@define-color window_bg_color #1E1E2E;
@define-color window_fg_color #CDD6F4;
@define-color view_bg_color #181825;
@define-color view_fg_color #CDD6F4;
@define-color headerbar_bg_color #181825;
@define-color headerbar_fg_color #CDD6F4;
@define-color headerbar_border_color #45475A;
@define-color headerbar_backdrop_color #1E1E2E;
@define-color headerbar_shade_color rgba(0,0,0,.36);
@define-color sidebar_bg_color #181825;
@define-color sidebar_fg_color #CDD6F4;
@define-color sidebar_backdrop_color #1E1E2E;
@define-color sidebar_border_color #45475A;
@define-color sidebar_shade_color rgba(0,0,0,.36);
@define-color card_bg_color #313244;
@define-color card_fg_color #CDD6F4;
@define-color card_shade_color rgba(0,0,0,.36);
@define-color dialog_bg_color #1E1E2E;
@define-color dialog_fg_color #CDD6F4;
@define-color popover_bg_color #313244;
@define-color popover_fg_color #CDD6F4;
@define-color success_bg_color #A6E3A1;
@define-color success_fg_color #11111B;
@define-color warning_bg_color #F9E2AF;
@define-color warning_fg_color #000000;
@define-color error_bg_color #F38BA8;
@define-color error_fg_color #000000;
@define-color destructive_bg_color #F38BA8;
@define-color destructive_fg_color #000000;
/* androkern-look-end */
```

Session environment for this look: `ADW_DEBUG_COLOR_SCHEME=prefer-dark`, `ADW_DEBUG_ACCENT_COLOR=pink`.

**Browser:** Firefox follows the GTK theme for its chrome; managed `user.js` block (the existing `androkern-begin/end` markers): built-in dark theme (`firefox-compact-dark@mozilla.org`) + `ui.systemUsesDarkTheme=1`. Accent: from the GTK `selected_bg_color`; exact tab-strip colour would need `userChrome.css` (unverified, optional). Chrome/Electron: `--force-dark-mode` is a per-app flag (not done here).

**Wallpaper:** generated SVG `wave` (#1E1E2E -> #313244, style wave), < 3 kB, rendered by xfdesktop through `librsvg2-common` (already installed).

**Trade-offs:** Palette values are Catppuccin Mocha (MIT). We avoid the GTK ports as dependencies: catppuccin/gtk is archived (2024-06) and Fausto-Korpsvart/Catppuccin-GTK-Theme is archived too (2026-06). Dracula would be a 3rd palette of the same engine (dracula/gtk is GPL-3.0 and maintained, but palette-only is cheaper).

### 6.10 Tablet XL

*Large-touch preset: 64 px panel, big paddings.* Not a palette: a preset that applies touch size **L** to AndroKern Dark. Any other look can be combined with L (`look.size=L`).

**Palette** (UI)

| window | view | header | sidebar | card | text | muted | border | accent | on-accent | ok | warn | error | panel |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| ██ `#151A21` | ██ `#0E1116` | ██ `#1C232C` | ██ `#12161C` | ██ `#1C232C` | ██ `#E6EDF3` | ██ `#98A4B3` | ██ `#2A3340` | ██ `#3DDC97` | ██ `#06241A` | ██ `#3DDC97` | ██ `#FFB454` | ██ `#FF8A80` | ██ `#151A21` |

**Terminal scheme** (bg ██ `#151A21`, fg ██ `#E6EDF3`, cursor ██ `#3DDC97`): `#1C232C` `#FF8A80` `#3DDC97` `#FFB454` `#6CB6FF` `#D2A8FF` `#56D4DD` `#E6EDF3` `#2A3340` `#FFADA6` `#6FEBB4` `#FFCB85` `#9ECBFF` `#E2C5FF` `#8CE8EF` `#FFFFFF`

**Ingredients**

| Package | Version | Download kB | Installed kB | Licence (Debian copyright) |
|---|---|---|---|---|
| `fonts-inter` | 4.1+ds-1 | 4508.3 | 21291 | OFL-1.1 (+ Apache-2.0/GPL-2+ build files per Debian copyright) |
| `fonts-jetbrains-mono` | 2.304+ds-5 | 704.0 | 7461 | Debian copyright: Apache-2 ; GPL-3+ (upstream: OFL-1.1) |
| `adwaita-icon-theme-legacy` | 46.2-2 | 2053.6 | 3129 | CC-BY-SA-3.0 / LGPL-3 (as adwaita-icon-theme; not re-checked) |
| **Total** | | **7.1 MB** | **31.1 MB** | |

Already installed by the base add-on / dependencies, not counted: `adwaita-icon-theme` (Adwaita icons and cursors), `tango-icon-theme`, `fonts-dejavu-core`, `fonts-noto-core`, `librsvg2-common`, `dconf-gsettings-backend`.

**`look.conf`** (what the apply script reads; section 8):

```ini
id=tablet-xl
version=1
scheme=dark
gtk.theme=AndroKern-tablet-xl
gtk.prefer_dark=0               # the dark variant is compiled into the theme
gtk.theme.generated=yes (sassc, SCSS variables above)
icon.theme=Adwaita            # composite theme Inherits=AdwaitaLegacy,hicolor (own index.theme, verified)
cursor.theme=Adwaita
cursor.size=48
font.ui=Inter 13
font.mono=JetBrains Mono 13
xft.dpi=120
decoration.layout=:minimize,maximize,close
panel.layout=bar
panel.size=64
panel.icon_size=48
panel.length=100
panel.opacity=100
panel.position=bottom
desktop.icon_size=80
desktop.wallpaper=wallpapers/tablet-xl.svg
desktop.wallpaper.style=5          # zoomed
term.scheme=ak-dark
firefox.theme=dark
adw.scheme=prefer-dark
adw.accent=teal              # stock accent nearest to #3DDC97
chrome=chrome/tablet-xl.v1
```

**Panel layout** (`xfce4-panel`, plugin order left to right): `whiskermenu | launcher(terminal) launcher(files) launcher(firefox) | separator(expand) | systray | pulseaudio | power-manager-plugin | clock(time + date)`

Panel properties (verified property names from `panel-application.c`/`panel-window.c` in xfce4-panel 4.20.4: `size, icon-size, length, length-adjust, nrows, mode, position, autohide-behavior, enter-opacity, leave-opacity, background-style, background-rgba, dark-mode, enable-struts, position-locked`):

```sh
# panel-1 (bottom bar)
xfconf-query -c xfce4-panel -p /panels/panel-1/size -n -t uint -s 64
xfconf-query -c xfce4-panel -p /panels/panel-1/icon-size -n -t uint -s 48
xfconf-query -c xfce4-panel -p /panels/panel-1/length -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/length-adjust -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/mode -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/nrows -n -t uint -s 1
xfconf-query -c xfce4-panel -p /panels/panel-1/enter-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/leave-opacity -n -t uint -s 100
xfconf-query -c xfce4-panel -p /panels/panel-1/autohide-behavior -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/background-style -n -t uint -s 0
xfconf-query -c xfce4-panel -p /panels/panel-1/dark-mode -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/position-locked -n -t bool -s true
xfconf-query -c xfce4-panel -p /panels/panel-1/position -n -t string -s "p=10;x=0;y=0"   # p=6 top, p=10 bottom (section 13.4 item 4)
```

**GTK 3 theme** `AndroKern-tablet-xl` = GTK 3.24 Adwaita SCSS compiled with these `_colors.scss` values (plus the touch block of section 3 at size L and the panel rules below appended to the compiled CSS):

```scss
// _colors.scss of the generated theme AndroKern-tablet-xl: only these variables are replaced (GTK 3.24.49-3 gtk/theme/Adwaita/_colors.scss, variant dark);
// every other colour in the theme is derived from them by the SCSS functions (shade, mix, lighten, ...)
$variant: 'dark';
$base_color: #0E1116;
$text_color: #E6EDF3;
$bg_color: #151A21;
$fg_color: #E6EDF3;
$selected_bg_color: #3DDC97;
$selected_fg_color: #06241A;
$headerbar_color: #1C232C;
$menu_color: #1C232C;
$popover_bg_color: #1C232C;
$sidebar_bg_color: #12161C;
$borders_color: #2A3340;
$warning_color: #FFB454;
$error_color: #FF8A80;
$success_color: #3DDC97;
```

**Panel CSS** (selector `.xfce4-panel.background` and its `button` children verified in Greybird `_xfce.scss`; `#whiskermenu-window` verified in whiskermenu `window.cpp`; the rest is unverified):

```css
.xfce4-panel.background { background-color: #151A21; color: #E6EDF3; border-radius: 0; border-top: 1px solid #2A3340; }
.xfce4-panel.background button { color: #E6EDF3; border-radius: 10px; background: transparent; box-shadow: none; }
.xfce4-panel.background button:hover { background-color: rgba(61,220,151,0.16); }
.xfce4-panel.background button:checked, .xfce4-panel.background button:active { background-color: rgba(61,220,151,0.24); box-shadow: inset 0 -3px #3DDC97; }
#whiskermenu-window { background-color: #1C232C; color: #E6EDF3; }
```

(Skin looks: omit the colour rules and keep only the sizing rules, the theme styles the panel itself.)

**GTK 4 / libadwaita** `~/.config/gtk-4.0/gtk.css` managed block (generated from the palette):

```css
/* androkern-look-begin id=tablet-xl v=1 (managed block: rewritten on look change; edit outside the markers) */
@define-color accent_bg_color #3DDC97;
@define-color accent_fg_color #06241A;
@define-color accent_color #3DDC97;
@define-color window_bg_color #151A21;
@define-color window_fg_color #E6EDF3;
@define-color view_bg_color #0E1116;
@define-color view_fg_color #E6EDF3;
@define-color headerbar_bg_color #1C232C;
@define-color headerbar_fg_color #E6EDF3;
@define-color headerbar_border_color #2A3340;
@define-color headerbar_backdrop_color #151A21;
@define-color headerbar_shade_color rgba(0,0,0,.36);
@define-color sidebar_bg_color #12161C;
@define-color sidebar_fg_color #E6EDF3;
@define-color sidebar_backdrop_color #151A21;
@define-color sidebar_border_color #2A3340;
@define-color sidebar_shade_color rgba(0,0,0,.36);
@define-color card_bg_color #1C232C;
@define-color card_fg_color #E6EDF3;
@define-color card_shade_color rgba(0,0,0,.36);
@define-color dialog_bg_color #151A21;
@define-color dialog_fg_color #E6EDF3;
@define-color popover_bg_color #1C232C;
@define-color popover_fg_color #E6EDF3;
@define-color success_bg_color #3DDC97;
@define-color success_fg_color #06241A;
@define-color warning_bg_color #FFB454;
@define-color warning_fg_color #000000;
@define-color error_bg_color #FF8A80;
@define-color error_fg_color #000000;
@define-color destructive_bg_color #FF8A80;
@define-color destructive_fg_color #000000;
/* androkern-look-end */
```

Session environment for this look: `ADW_DEBUG_COLOR_SCHEME=prefer-dark`, `ADW_DEBUG_ACCENT_COLOR=teal`.

**Browser:** Firefox follows the GTK theme for its chrome; managed `user.js` block (the existing `androkern-begin/end` markers): built-in dark theme (`firefox-compact-dark@mozilla.org`) + `ui.systemUsesDarkTheme=1`. Accent: from the GTK `selected_bg_color`; exact tab-strip colour would need `userChrome.css` (unverified, optional). Chrome/Electron: `--force-dark-mode` is a per-app flag (not done here).

**Wallpaper:** generated SVG `hex` (#0E1116 -> #13241F, style hex), < 3 kB, rendered by xfdesktop through `librsvg2-common` (already installed).

**Trade-offs:** Same ingredients as AndroKern Dark with the L touch size: panel 64 px, 48 px panel icons, 24 px scrollbars, 52 px list rows and menu items, text 13 pt. Costs screen space: on a phone in landscape the bar eats ~20% of the height.

### 6.11 The xfconf and file commands (generic form, shown for AndroKern Dark)

What `androkern-look apply` runs; values come from `look.conf`. `xfconf-query` can only talk to `xfconfd` once the private D-Bus session exists, so the step runs **inside** `inner_cmd`, before `xfdesktop &` and `xfce4-panel &` (xfconfd is D-Bus activatable).

```sh
# xsettings (also read by xfsettingsd if we start it; property names verified from the xfce4-settings appearance dialog and xfsettingsd sources)
xfconf-query -c xsettings -p /Net/ThemeName         -n -t string -s "AndroKern-androkern-dark"
xfconf-query -c xsettings -p /Net/IconThemeName     -n -t string -s "Adwaita"
xfconf-query -c xsettings -p /Gtk/CursorThemeName   -n -t string -s "Adwaita"
xfconf-query -c xsettings -p /Gtk/CursorThemeSize   -n -t int    -s 32
xfconf-query -c xsettings -p /Gtk/FontName          -n -t string -s "Inter 11"
xfconf-query -c xsettings -p /Gtk/MonospaceFontName -n -t string -s "JetBrains Mono 11"
xfconf-query -c xsettings -p /Gtk/DecorationLayout  -n -t string -s ":minimize,maximize,close"
xfconf-query -c xsettings -p /Xft/DPI               -n -t int    -s 96
xfconf-query -c xsettings -p /Xft/Antialias -n -t int -s 1 ; xfconf-query -c xsettings -p /Xft/HintStyle -n -t string -s hintslight

# xfdesktop: wallpaper for every monitor/workspace key that exists (monitor names are unknown on Wayland: iterate)
for p in $(xfconf-query -c xfce4-desktop -l | grep '/last-image$'); do
  xfconf-query -c xfce4-desktop -p "$p" -s "$HOME/.local/share/androkern/looks/androkern-dark/wallpaper.svg"
  xfconf-query -c xfce4-desktop -p "${p%last-image}image-style" -s 5
done
xfconf-query -c xfce4-desktop -p /desktop-icons/icon-size -n -t uint -s 64
xfconf-query -c xfce4-desktop -p /desktop-icons/style     -n -t int  -s 2     # 0 none, 1 minimised windows, 2 files/launchers

# clock plugin properties (verified in clock.c: mode, digital-layout, digital-time-format, digital-date-format, digital-time-font, digital-date-font)
# <id> is the plugin id from /panels/panel-1/plugin-ids; digital-layout 0 date, 1 time, 2 date+time, 3 time+date (unverified numbering)
xfconf-query -c xfce4-panel -p /plugins/plugin-<id>/mode -n -t uint -s 2
xfconf-query -c xfce4-panel -p /plugins/plugin-<id>/digital-time-format -n -t string -s "%H:%M"
```

Desktop-icon and wallpaper property names (`/backdrop/screen0/monitor*/workspace*/last-image|image-style|color-style|rgba1`, `/desktop-icons/icon-size|style`) are xfdesktop 4.20 conventions **from memory: unverified** (xfdesktop was not read this session); the loop above is written so a wrong monitor name does not matter, but `xfconf-query -c xfce4-desktop -lv` on a device must confirm them.


## 7. Where the settings actually go (mechanism)

### 7.1 Four layers, because no settings daemon runs today

| Layer | File / API | Read by | Written by us | Notes |
|---|---|---|---|---|
| 1. GTK 3/4 settings | `~/.config/gtk-3.0/settings.ini`, `~/.config/gtk-4.0/settings.ini`: `gtk-theme-name`, `gtk-icon-theme-name`, `gtk-cursor-theme-name`, `gtk-cursor-theme-size`, `gtk-font-name`, `gtk-application-prefer-dark-theme` (GTK 3 only), `gtk-decoration-layout`, `gtk-overlay-scrolling=0`, `gtk-xft-dpi` | all GTK clients at startup | managed block between `# androkern-begin` / `# androkern-end` comments inside `[Settings]` | The session already writes this file once for the icon theme (`gtk-icon-theme-name=Tango`): **the new managed block replaces that one-time write**, keeping the user's own keys. |
| 2. GSettings / dconf | `org.gnome.desktop.interface`: `gtk-theme`, `icon-theme`, `cursor-theme`, `cursor-size`, `font-name`, `monospace-font-name`, `color-scheme`, `accent-color`, `text-scaling-factor` | GTK 3 on **Wayland** reads these (gdk's wayland screen keeps a table of GSettings keys, quoted in xfsettingsd's `gtk-settings.c`: "from gtk-3-24/gdk/wayland/gdkscreen-wayland.c"); libadwaita (with `ADW_DISABLE_PORTAL=1`) | `gsettings set` when the schema exists | Needs `gsettings-desktop-schemas` (5.7 MB) for the schema; `dconf-gsettings-backend` is installed. **Unverified** which wins on Wayland GTK 3 when `settings.ini` and GSettings disagree (GTK 3 treats the display's settings as higher priority than `settings.ini`): the apply script therefore writes **both** with the same values, and a spike (12) checks. |
| 3. xfconf `xsettings` channel | `/Net/ThemeName`, `/Net/IconThemeName`, `/Gtk/FontName`, `/Gtk/CursorThemeName`, `/Gtk/CursorThemeSize`, `/Gtk/MonospaceFontName`, `/Gtk/DecorationLayout`, `/Xft/DPI`, ... | `xfsettingsd`, which exports them as **XSETTINGS** (X11 clients under Xwayland) and, in 4.20, syncs xfconf <-> GSettings (`gtk-settings.c` helper with a `GSettingsData` translation table: verified in xfce4-settings 4.20.1 sources) | `xfconf-query` | Useful *only if we also start `xfsettingsd`* (add `xfsettingsd &` to `inner_cmd`; 3.1 MB `xfce4-settings` is already installed). **Unverified** under proot and whether it works with a rootless Xwayland without a window manager. The Appearance/Settings Manager dialogs of XFCE also write here, so enabling it makes the stock Appearance dialog work: a user-facing plus. |
| 4. Panel / desktop | `xfce4-panel.xml`, `xfce4-desktop.xml` (xfconf perchannel XML) | `xfce4-panel`, `xfdesktop` | xfconf-query inside the dbus session, or XML written *before* the daemons start | Section 8. |

Environment (every session): `XCURSOR_THEME`, `XCURSOR_SIZE` (the session already exports `XCURSOR_SIZE`, default 32), `ADW_*` (section 5), `QT_QPA_PLATFORMTHEME=gtk3` (if the Qt GTK platform theme is installed), `GTK_USE_PORTAL=0` (avoid portal use by GTK file dialogs, unverified need), `GDK_DEBUG`-style variables are not needed.

### 7.2 A composite icon theme instead of per-look icon packages

A two-line `index.theme` in the user's home is enough to chain themes (no package needed, 1 kB):

```ini
# ~/.local/share/icons/AndroKern-Adwaita/index.theme
[Icon Theme]
Name=AndroKern-Adwaita
Comment=Written by AndroKern: Adwaita with full-colour fallbacks
Inherits=Adwaita,AdwaitaLegacy,hicolor
Directories=
```

This makes the look independent of whether `Adwaita/index.theme` itself inherits `AdwaitaLegacy` (unverified; `adwaita-icon-theme-legacy` installs `/usr/share/icons/AdwaitaLegacy/index.theme`, verified). `AndroKern-Elementary` chains `elementary,Adwaita,AdwaitaLegacy,hicolor`. Icon caches: `gtk-update-icon-cache` is not needed for a theme without icons of its own.

## 8. Storage and apply (idempotent, never overwriting user edits)

### 8.1 State

| Where | Key | Meaning |
|---|---|---|
| App `StateStore` (the one `ThemeController` uses, `app/.../ui/ThemeSetting.kt`) | `desktop.look` = look id (`androkern-dark` default), `desktop.look.size` = `S|M|L`, `desktop.look.follow_app_theme` = bool (pick the dark/light twin when the app's Appearance setting changes) | what the user chose |
| Session environment (`Desktop.kt` already builds `ANDROKERN_SCALE`, `ANDROKERN_WM` into a map) | `ANDROKERN_LOOK=<id>`, `ANDROKERN_LOOK_SIZE=<S|M|L>` | passed to `androkern-session` |
| Guest file | `~/.config/androkern/look` (one line `id size`) | per-user override like `no-xwayland` / `gpu-off`; wins over the env if present; lets a terminal-only user script it |
| Guest state dir `~/.androkern/look/` | `applied` (`<id> <size> <version>` of the last successful apply), `hash.<relative-path>` (SHA-256 of every file/block we last wrote), `backup/` (first-time copies) | the markers; the same idea as `~/.androkern/dock-reserve.done` |
| Compositor | `nativeSetChromeTheme(h, text)` at start and on change | `chrome/<id>.v1` shipped inside the app (assets), no guest involvement: **the guest cannot restyle our chrome and the chrome never depends on the guest installing anything** |
| Catalog | `catalog/looks/<id>.conf` with the add-on grammar (`id`, `name`, `requires=gui-xfce`, `package=...`, `disk.mb`, `version`, `file=<catalog path>|<guest path>|<mode>`); each look is a separate component installed by the existing installer | what it costs to switch (MB shown in the picker); an overlay look has no `package=` lines, only `file=` lines (look.conf, css fragments, wallpaper) |

### 8.2 Apply script outline (`/opt/androkern/bin/androkern-look`)

Called from `androkern-session` **inside the inner shell**, after the dbus session starts and before `xfdesktop &`/`xfce4-panel &` (so panel and desktop read the new XML/xfconf at startup and no panel restart is needed):

```sh
#!/bin/bash
# androkern-look apply   (outline; not implemented)
set -eu
L="${ANDROKERN_LOOK:-androkern-dark}"; S="${ANDROKERN_LOOK_SIZE:-M}"
[ -r "$HOME/.config/androkern/look" ] && read -r L S < "$HOME/.config/androkern/look"
D=/opt/androkern/share/looks/$L ; ST=$HOME/.androkern/look ; mkdir -p "$ST/backup"
[ -r "$D/look.conf" ] || { log "unknown look $L"; exit 0; }        # never fatal: the desktop starts regardless
want="$L $S $(cat "$D/version")"
[ "$(cat "$ST/applied" 2>/dev/null)" = "$want" ] && exit 0         # already applied: do nothing (idempotent, fast start)

sha() { sha256sum "$1" 2>/dev/null | cut -d' ' -f1; }
# 1. managed block writer: replace between markers, or prepend once; refuses when the user symlinked the file
put_block() {  # file  begin-marker  end-marker  content-file  comment-prefix
  f=$1; [ -L "$f" ] && { log "$f is a symlink (user-managed): skipped"; return; }
  mkdir -p "$(dirname "$f")"; [ -e "$f" ] || : > "$f"
  [ -e "$ST/backup/$(echo "$f" | tr / _)" ] || cp -p "$f" "$ST/backup/$(echo "$f" | tr / _)"
  if grep -q "$2" "$f"; then awk -v b="$2" -v e="$3" -v c="$4" 'BEGIN{while((getline l < c)>0)blk=blk l "\n"} $0~b{printf "%s",blk;skip=1} !skip{print} $0~e{skip=0}' "$f" > "$f.tmp" && mv "$f.tmp" "$f"
  else { cat "$4"; cat "$f"; } > "$f.tmp" && mv "$f.tmp" "$f"; fi        # prepend: the user's later rules win
}
# 2. whole-file writer for files we own the first time (panel XML, terminalrc): only if absent, or unchanged since our last write
put_file() {   # src dst
  dst=$2; h=$(sha "$dst"); old=$(cat "$ST/hash.$(echo "$dst" | tr / _)" 2>/dev/null || true)
  if [ ! -e "$dst" ] || [ "$h" = "$old" ]; then mkdir -p "$(dirname "$dst")"; cp "$1" "$dst.tmp" && mv "$dst.tmp" "$dst"; sha "$dst" > "$ST/hash.$(echo "$dst" | tr / _)"
  else log "$dst was edited by the user: kept (new version saved as $dst.androkern-new)"; cp "$1" "$dst.androkern-new"; fi
}
. "$D/look.conf"   # key=value file doubles as shell
if [ -d "$D/theme" ]; then   # overlay looks: the generated GTK 3 theme (we own the whole directory)
  put_file "$D/theme/gtk.css" "$HOME/.local/share/themes/$gtk_theme/gtk-3.0/gtk.css"; put_file "$D/theme/index.theme" "$HOME/.local/share/themes/$gtk_theme/index.theme"
fi
put_block ~/.config/gtk-3.0/gtk.css '/\* androkern-touch-begin' '/\* androkern-touch-end' "$D/gtk3-touch.css"   # skin looks (and a size override)
put_block ~/.config/gtk-4.0/gtk.css '/\* androkern-look-begin' '/\* androkern-look-end' "$D/gtk4.css"
put_block ~/.config/gtk-3.0/settings.ini '# androkern-begin' '# androkern-end' "$D/gtk3-settings.fragment"   # skip keys the user already set outside the block
put_block ~/.config/gtk-4.0/settings.ini '# androkern-begin' '# androkern-end' "$D/gtk4-settings.fragment"
mkdir -p ~/.local/share/icons/"$icon_theme" && cp "$D/icons.index.theme" ~/.local/share/icons/"$icon_theme"/index.theme
put_file "$D/terminalrc" ~/.config/xfce4/terminal/terminalrc        # skipped if user changed it
put_file "$D/xfce4-panel.xml" ~/.config/xfce4/xfconf/xfce-perchannel-xml/xfce4-panel.xml   # layout; written once per look change *only* if unchanged
# 3. scalar xfconf values (cheap to overwrite, but only keys we own; user-changed values are detected by comparing with the value we wrote last)
while IFS='|' read -r ch prop type val; do
  cur=$(xfconf-query -c "$ch" -p "$prop" 2>/dev/null || true); last=$(cat "$ST/val.$ch$prop" 2>/dev/null || true)
  if [ -z "$cur" ] || [ "$cur" = "$last" ]; then xfconf-query -c "$ch" -p "$prop" -n -t "$type" -s "$val" && printf %s "$val" > "$ST/val.$ch$prop"; fi
done < "$D/xfconf.list"
# 4. gsettings mirror (only if the schema is present)
gsettings list-schemas 2>/dev/null | grep -qx org.gnome.desktop.interface && { gsettings set org.gnome.desktop.interface color-scheme "$adw_scheme"; gsettings set org.gnome.desktop.interface gtk-theme "$gtk_theme"; }
printf %s "$want" > "$ST/applied"
```

Rules that make it safe:

* **Idempotent**: the `applied` marker (`look size version`) short-circuits a normal start; a version bump in the add-on (like `version=13` in `gui-xfce.conf`) or a look change re-runs it.
* **User edits win**: managed blocks are replaced only between markers; whole files are replaced only when their SHA-256 still equals what we last wrote (or they do not exist); scalar xfconf keys only when the current value is empty or equals what we wrote. Otherwise a `.androkern-new` copy is left next to the file and logged (the same spirit as "Written once... never overwritten" in `androkern-session`).
* **Reset**: Settings > Look > "Reset to look" deletes the hashes/value markers (`~/.androkern/look/`) so the next start re-applies everything; "Remove AndroKern's changes" strips the marked blocks and restores `backup/`.
* **Safe failure**: the script never exits non-zero (`set -eu` inside, `|| true` at the call site), logs to `~/.cache/androkern-inner.log`, and a missing look falls back to `androkern-dark`.
* **Panel XML**: replacing `xfce4-panel.xml` *before* the panel starts avoids `xfce4-panel -r` (a restart inside a bare `bash -c ... wait` would orphan the new process). When the user changes look *while the desktop is open* the app stops and restarts the desktop session (the picker says so); live switching is not planned.
* The existing `dock-reserve.done` sed (`autohide-behavior` 1 -> 0) is subsumed: every look writes `autohide-behavior=0` itself; keep the marker for old installs.

## 9. UI proposal: the Look picker

Where: **Settings > Appearance** (next to the existing Dark/Light/Follow-system `AppearanceCard`, `app/.../home/AppearanceCard.kt`) as a new card **"Desktop look"**, and **Setup** (after the desktop add-on is chosen, before the first install) as one optional step with two preselected tiles. Every number below comes from section 10.

```
Settings > Appearance                                             (tablet: 3-4 columns, phone: 2)
+--------------------------------------------------------------------------------------------+
| Desktop look                                   Touch size  ( S ) [ M ] ( L )   [x] Match app theme |
| +------------------+ +------------------+ +------------------+ +------------------+        |
| | ██████████ | | ██████████ | | ██████████ | | ██████████ |        |
| | swatch strip: bg  | | surf text accent | |  (5 chips each:  | |  window, panel,  |        |
| | surface text acc  | |   panel          | |  see HTML)       | |  text, accent)   |        |
| | AndroKern Dark    | | AndroKern Light  | | Material         | | Dock (macOS)     |        |
| | In use  - 0 MB    | | 0 MB             | | +27 MB           | | +73 MB           |        |
| +------------------+ +------------------+ +------------------+ +------------------+        |
|  ... Taskbar - High contrast - Classic - Nord Night - Mocha - Tablet XL                   |
|                                                                                            |
|  [ Preview ]   Applying restarts the desktop (about 5 s).   [ Apply look ]                |
+--------------------------------------------------------------------------------------------+
```

* **Card** = name, swatch strip (5 chips: window bg, panel, text, accent, terminal bg), one-line tag, size chip: `In use`, `Installed`, or `+N MB` (marginal install size from the component's `disk.mb`; for overlay looks `+0 MB`; dark/light twins share ingredients so the second is `+0 MB`).
* **Tap** opens a **preview sheet** (the same mock as `xfce-themes-preview.html`, drawn in Compose from the look's palette and chrome table: no screenshots in the APK, so a look costs ~2 kB of data in the app), the full ingredient list with sizes, "Needs: Wi-Fi recommended", and **Apply**. Applying a look that needs packages queues the existing add-on installer (resumable, checksum-verified downloads) and shows the same progress card as the GPU add-on; only then restarts the desktop.
* **Touch size** segmented control (S/M/L) and **Match app theme** (when on, `AppearanceCard`'s Dark/Light picks the dark or light twin of the chosen family: AndroKern Dark/Light, Material light/dark, Arc/Arc-Dark, Orchis; families without a twin ignore it).
* **Accessibility**: the *High contrast* card is first in the list when Android's own "high text contrast" / "colour contrast" setting is on (read in the app, suggest it with a banner; never auto-apply).
* **Setup flow**: after "Desktop (about 850 MB)" is ticked, a compact row: "Look: **AndroKern Dark** (recommended, +31 MB) / **Lite** (+0 MB) / choose later". Skipping keeps Lite so the first run is never blocked on a download; it can be changed in Settings.
* **Fits our design language**: cards use `AkCard`, 12-18 dp corner radii and `Ak.colors` tokens (`design/README.md`); a new design board pair (`PhoneSettingsLook`, `TabletSettingsLook`, light and dark) would be generated like `tools/p9.py` does for the Appearance boards.


## 10. Disk cost and defaults

Installed size (kB from packages.debian.org, summed; shared packages counted once). "Standalone" = installing only that look over the base add-on; "marginal over AndroKern Dark" = what you add if the recommended default is already there (the fonts, legacy icons are shared).


| Look | Standalone installed MB | Standalone download MB | Marginal installed MB over AndroKern Dark | Marginal download MB | Shared with |
|---|---|---|---|---|---|
| AndroKern Dark | 31.1 | 7.1 | 0.0 | 0.0 | `adwaita-icon-theme-legacy`, `fonts-inter`, `fonts-jetbrains-mono` |
| AndroKern Light | 31.1 | 7.1 | 0.0 | 0.0 | `adwaita-icon-theme-legacy`, `fonts-inter`, `fonts-jetbrains-mono` |
| Material | 23.6 | 5.6 | 20.6 | 3.6 | `adwaita-icon-theme-legacy` |
| Dock (macOS-like) | 69.1 | 8.5 | 48.3 | 4.1 | `fonts-inter` |
| Taskbar (Windows-like) | 15.9 | 4.1 | 12.8 | 2.1 | `adwaita-icon-theme-legacy` |
| High contrast | 28.1 | 5.1 | 0.0 | 0.0 | `fonts-inter`, `fonts-jetbrains-mono` |
| Classic Xfce | 5.6 | 0.6 | 5.6 | 0.6 | - |
| Nord Night | 31.1 | 7.1 | 0.0 | 0.0 | `adwaita-icon-theme-legacy`, `fonts-inter`, `fonts-jetbrains-mono` |
| Mocha (Catppuccin) | 31.1 | 7.1 | 0.0 | 0.0 | `adwaita-icon-theme-legacy`, `fonts-inter`, `fonts-jetbrains-mono` |
| Tablet XL | 31.1 | 7.1 | 0.0 | 0.0 | `adwaita-icon-theme-legacy`, `fonts-inter`, `fonts-jetbrains-mono` |

Installing **all ten** looks: 101.7 MB installed, 14.9 MB download (the union of the ingredient lists).

Notes: the overlay data (CSS fragments, `look.conf`, wallpapers, terminal schemes) is < 50 kB per look, plus for overlay looks the generated GTK 3 theme (171 kB of CSS, 21 kB gzipped, in the app assets, not downloaded). The base add-on's own sizes (`disk.mb=600` for the XFCE desktop add-on, ~850 MB with its dependencies per the README) are unchanged. Flatpak-style duplicate libs do not apply: nothing here pulls a new toolkit. Not counted: `xfce4-whiskermenu-plugin` (1.0 MB) for looks that use it (Dock/Mocha/AndroKern bar layouts can use the core `applicationsmenu` plugin instead) and the optional Qt platform-theme packages (0.4-0.5 MB).

**Recommended default: AndroKern Dark** (`androkern-dark`, 31 MB install, 7 MB download: Inter + JetBrains Mono + legacy icon fallback): it is the app's own palette, its libadwaita and GTK 3 apps match, costs no themes, and Light/Nord/Mocha/High-contrast/Tablet-XL are free switches afterwards.
**Minimal-download default: AndroKern Dark (lite)**: same overlay, UI font Noto Sans and monospace DejaVu Sans Mono (both already in the add-on), Adwaita icons/cursors (already installed): **0 MB**, applied even offline. Lite is the setup-flow fallback and what an upgrade from today's Tango desktop gets *only if the user opts in*: **never change an existing user's look silently** (upgrade rule: existing installs keep "Classic Tango" = current behaviour until the user picks a look).

## 11. Compatibility matrix and combos

Legend: `✓` expected to work as designed, `◐` partial (approximate colours or shapes), `✗` does not apply. **Design-level expectations; none tested on a device.** "GTK4" = GTK 4 and libadwaita apps (e.g. GNOME apps) via `gtk-4.0/gtk.css` + `ADW_*`; "Qt" = Qt 5/6 apps with `QT_QPA_PLATFORMTHEME=gtk3` (`qt5-gtk-platformtheme`/`qt6-gtk-platformtheme`: they take theme name, fonts, icons, colours from GTK); qt6ct+Kvantum would be a second route (needs a Kvantum theme per look: unverified which themes `qt-style-kvantum-themes` ships). None of the catalog apps (`catalog/apps/`: Firefox, Chrome, VS Code, Zed, Cursor) is a Qt app, so Qt is a low priority.

| Look | GTK 3 app | GTK 4 / libadwaita | Qt (gtk3 platform theme) | Firefox | xfce4-terminal | Panel / desktop |
|---|---|---|---|---|---|---|

| AndroKern Dark | ✓ exact (generated theme, rendered) | ✓ exact (gtk.css + ADW env) | ◐ colours follow, widget shapes are Fusion | ✓ dark system theme | ✓ scheme file | ✓ |
| AndroKern Light | ✓ exact | ✓ exact | ◐ | ✓ light | ✓ | ✓ |
| Material | ✓ Orchis | ◐ libadwaita recoloured to ~Material (our block), shapes stay Adwaita | ◐ | ✓ follows GTK | ✓ | ✓ needs the panel CSS sizing |
| Dock (macOS-like) | ✓ Orchis-Light | ◐ recoloured; header bar buttons left via `gtk-decoration-layout` | ◐ | ✓ | ✓ | ◐ dock is a normal panel (no magnify, no running dots) |
| Taskbar (Windows-like) | ✓ Arc | ◐ recoloured | ◐ | ✓ | ✓ | ◐ no task buttons (empty tasklist) |
| High contrast | ✓ overlay (or built-in HighContrast: unverified name) | ✓ with `ADW_DEBUG_HIGH_CONTRAST=1` + block | ◐ | ◐ needs a Firefox accessibility pref (`ui.useAccessibilityTheme`, unverified) | ✓ | ✓ |
| Classic Xfce | ✓ Greybird | ◐ Greybird-dark has no gtk-4.0; our block carries colours | ◐ | ✓ | ✓ | ✓ |
| Nord Night | ✓ exact | ✓ exact | ◐ | ✓ dark | ✓ (official Nord ANSI) | ✓ |
| Mocha (Catppuccin) | ✓ exact | ✓ exact (mauve accent via block; stock `ADW_DEBUG_ACCENT_COLOR=purple`) | ◐ | ✓ dark | ✓ | ✓ pill panel needs `border-radius` CSS to work on a layer-shell window: unverified |
| Tablet XL | ✓ + L touch CSS | ✓ | ◐ | ✓ | ✓ (font 13) | ✓ 64 px panel |

### Combos that work together

* **Generated Adwaita theme + Adwaita icons (inherit AdwaitaLegacy) + Adwaita cursors + Inter/JetBrains Mono** (AndroKern Dark/Light, Nord, Mocha, Tablet XL): one mechanism, one palette per look; everything is data and was rendered for real.
* **Orchis (plain, non-compact) + elementary or Adwaita icons + Roboto/Inter**: all in Debian, GTK 3 and GTK 4 assets, light and dark variants; add our libadwaita block for consistent libadwaita colours.
* **Arc + Adwaita icons + Open Sans**: stable flat Windows-adjacent look; sizing CSS is mandatory.
* **Greybird + Tango + DejaVu**: nothing to download beyond Greybird (5.7 MB); the classic Xfce look that was the default on Debian for years.
* **Overlay colours + `gtk-decoration-layout` + compositor button side**: set both ends to the same side, otherwise an SSD terminal and a CSD GTK app have buttons in different corners.
* **Panel `dark-mode` = look scheme, `ADW_DEBUG_COLOR_SCHEME` = look scheme, `gtk-application-prefer-dark-theme` = look scheme** (all three from one `scheme` key).
* **Touch size M with any look; L with Tablet XL or phones in portrait with a big font scale**.

### Combos to avoid

* `Orchis-Compact` (or any `-compact`) on touch: shrinks paddings; and `Greybird-compact`.
* A dark GTK theme with a light libadwaita scheme (or the reverse): half the apps dark. Always derive both from `scheme`.
* A **named-colour overlay (`@define-color theme_bg_color ...`) on the built-in GTK 3 Adwaita**: renders show it does nothing. Use the generated `AndroKern-<look>` theme. Also avoid `Adwaita-dark` (the standalone 3.28 theme from `gnome-themes-extra-data`): an older Adwaita generation than the 3.24.49 SCSS we compile.
* Icon themes over ~100 MB installed (Papirus 187 MB, Numix + circle 73 MB, Faenza 89 MB, Mint-Y 119 MB, Paper 193 MB, Obsidian 375 MB), `bibata-cursor-theme` (178 MB): too big for phones.
* `xfwm4-theme-*`, `*-xfwm4`, `metacity-1` dirs: window-decoration themes do nothing in inner mode (we draw the bar).
* `plank`, `xfce4-appmenu-plugin`, `xfce4-docklike-plugin` until the compositor exports toplevels and an X11/Wayland global menu exists (libwnck/X11 dependent).
* A translucent panel (`opacity < 90 %`) over a busy wallpaper: no compositor blur exists, text becomes unreadable. Keep panel opacity >= 90 or solid.
* `GTK_THEME` set globally (overrides per-look settings, ignored by libadwaita colours).
* Archived upstreams as hard dependencies: `catppuccin/gtk`, Fausto-Korpsvart's three themes, `adapta-project/adapta-gtk-theme`. Materia is gone from Debian 13.
* Large text with `Xft/DPI` > 120 plus the app scale: GTK 3 sees integer scale only on Wayland, fractional scale from the app is applied by the compositor; combine carefully (unverified).
* Systray under Wayland: only StatusNotifier icons are possible (XEmbed trays need X11); **unverified** that xfce4-panel 4.20's `systray` plugin shows any under our compositor, since there is no `xfce4-statusnotifier-plugin` package in trixie (searched) and the core systray is expected to cover it.


## 12. Effort, verified vs unverified, spikes

### 12.1 Effort (working days, rough)

| Work item | Days |
|---|---|
| Compositor chrome theme: phase 1 (colours, metrics, side/order, stripe, app-id policy, JNI + parser + tests) | 4-5 |
| Compositor: title text (glyph atlas, titles from `set_title`) | 4-6 |
| Compositor: rounded corners, shadows, circle buttons, snap preview, focus ring | 6-8 |
| Guest: `androkern-look` apply script, `look.conf` per look, GTK3/GTK4 CSS generator (Kotlin or Python in `tools/`), `settings.ini` managed block, composite icon theme, terminal scheme, Firefox block, session wiring, shellcheck + installer tests (`AddonRunnerTest`-style golden files) | 4 |
| Catalog: `catalog/looks/*.conf` for the skin looks (packages + sizes), version bump of `gui-xfce`, add `xfce4-whiskermenu-plugin` if used | 1 |
| App: `StateStore` keys, env plumbing in `Desktop.kt`, Look picker card + setup row + preview sheet, design boards, strings | 4-5 |
| WCAG contrast test over all looks, palette unit tests, golden CSS tests | 1 |
| Spikes on a device (below) | 2 |
| **Total (without the compositor text/effects phases 2-3)** | **about 16-18** |
| **Total (everything)** | **about 30-37** |

A first shippable slice with the largest visible effect and the smallest risk: *overlay looks + `settings.ini`/`gtk.css`/`ADW_*` + panel sizing + terminal scheme* (guest only, ~4 days) plus compositor *colours only* (1.5 days) = **about a week for AndroKern Dark/Light with matching bars**.

### 12.2 Verified in this session (with source)

* Debian 13 package existence, **versions, download and installed sizes** for every package in the tables of section 2 (packages.debian.org, 2026-12-16); `all`-arch figures are exact for arm64, arch-dependent ones are amd64 rows.
* Packages **absent** from trixie: `materia-gtk-theme` (last bookworm), `adapta-gtk-theme` (last bullseye), `nordic`, `dracula`, `catppuccin`, `gruvbox`, `sweet`, `whitesur`, `fluent`, `qogir`, `flat-remix`, `kora`, `tela`, `mint-themes`, `breeze-cursor-theme` is present (6.3.5-1), `bibata-cursor-theme` present.
* Debian `copyright` licences for the packages listed (License: lines); GitHub licence, archived flag, last push, stars and sizes for all repositories in 2.6 (GitHub API, same day).
* Pinned artifacts: Nordic `Nordic.tar.xz` / `Nordic-darker.tar.xz` and Dracula `Dracula.tar.xz` downloaded and hashed (sha256 in 2.6), unpacked sizes measured; contents listed (gtk-3.0, gtk-4.0, xfwm4...).
* Theme **file lists** from Debian: Orchis, Arc, Yaru, Breeze, Greybird (`gtk-4.0` only in light Greybird), Numix (no gtk-4.0), Bluebird/Blackbird/DarkMint (gtk-3.0 only); `gnome-themes-extra-data` has `Adwaita`/`Adwaita-dark` GTK 2/3 only.
* Adwaita cursors live in `adwaita-icon-theme` (`/usr/share/icons/Adwaita/cursors/left_ptr`); `adwaita-icon-theme-legacy` installs `AdwaitaLegacy`; `libgtk-3-0t64` depends on `adwaita-icon-theme`; `libgtk-3-common` on `dconf-gsettings-backend`; `xfce4` Recommends `tango-icon-theme`.
* libadwaita **1.7.6-1~deb13u1** source: `ADW_DEBUG_COLOR_SCHEME`, `ADW_DEBUG_ACCENT_COLOR`, `ADW_DEBUG_HIGH_CONTRAST` handled first in `init_debug`; portal -> GSettings (only with `ADW_DISABLE_PORTAL=1`) -> legacy order; `gtk-application-prefer-dark-theme` unsupported (warning); stylesheet priority `GTK_STYLE_PROVIDER_PRIORITY_THEME`; named colours `_defaults.scss`/`_colors.scss`; GTK docs on `GTK_THEME`.
* Orchis README: libadwaita fix = link `gtk-4.0/gtk.css` into `~/.config/gtk-4.0/`.
* xfce4-panel 4.20.4 property names (`panel-application.c`/`panel-window.c`), clock plugin properties (`clock.c`), whisker menu window name, Greybird's `.xfce4-panel.background` CSS, xfce4-settings 4.20.1 `gtk-settings.c` (xfconf <-> GSettings table incl. `gtk-overlay-scrolling`) and file list (`gtk-decorations.c`).
* Our code: chrome constants and no text rendering (`chrome.rs`), `chrome_for` metrics, button geometry (`wm.rs`), `wants_chrome`/`Deco`, `CLEAR`, `nativeSetEnvironment`, no serde dependency, session facts (no xfsettingsd, one-time `settings.ini`, dock sed), foreign-toplevel gap (`PHASE5-PROGRESS.md`).

### 12.3 Unverified (reasoned or remembered; needs the spikes)

* How any of these looks **render in our panel** (all GTK-theme-vs-panel statements), and on-device touch comfort.
* Whether GTK 3 on Wayland prefers GSettings over `settings.ini` (priority), whether dconf works under proot, whether `xfsettingsd` can run in our session and export XSETTINGS to Xwayland clients.
* (Resolved in section 13: `Adwaita/index.theme` has `Inherits=AdwaitaLegacy,hicolor`.)
* That `ADW_DEBUG_*` survive in newer libadwaita; that apps do not block when no portal exists (D-Bus activation fails fast in `g_dbus_proxy_new_for_bus_sync`); `gsettings-desktop-schemas` having the `accent-color` key (GNOME 47+; trixie ships 48.0).
* xfdesktop wallpaper/icon property names (`/backdrop/screen0/monitor*/workspace*/...`, `/desktop-icons/*`) and the Wayland monitor name; panel `position` string encoding (`p=8` top, `p=10` bottom is the Debian default as remembered); clock `digital-layout` numbering.
* `systray` showing StatusNotifier items under our compositor; `border-radius` on a layer-shell panel window; `#whiskermenu-window` theming result; GTK 3 treeview row heights from CSS.
* Built-in `HighContrast` GTK 3 theme name; Firefox prefs `ui.systemUsesDarkTheme`, `ui.useAccessibilityTheme`, built-in theme IDs (names are widely documented; not checked against 153 ESR); userChrome accent.
* Palettes of the skin looks (Material, Dock, Taskbar, Classic) are approximate; Nord, Catppuccin Mocha, Dracula values are the published ones (from memory of the official palettes; double-check against the upstream palette repos when generating).
* WhiteSur/Fluent/Colloid build results and sizes on arm64 (no `sassc` run was done).
* Compositor effort estimates (never prototyped), and render cost of shadows/rounded corners on Adreno.

### 12.4 Spikes to run on a device before building (2 days)

1. **Settings path:** in a running guest session, write `settings.ini` with a theme and see which GTK 3 clients pick it; repeat with `gsettings set org.gnome.desktop.interface gtk-theme` and with both disagreeing. `gsettings list-schemas | grep desktop.interface`, `ls /usr/share/icons/Adwaita/index.theme && grep Inherits`.
2. **libadwaita env:** run `gnome-text-editor` or `gtk4-demo`/`adw-1-demo` with and without `ADW_DISABLE_PORTAL=1 ADW_DEBUG_COLOR_SCHEME=prefer-dark ADW_DEBUG_ACCENT_COLOR=green`, and with the generated `gtk-4.0/gtk.css`.
3. **xfsettingsd:** start it in `inner_cmd`; check `xfconf-query -c xsettings -lv`, X11 clients, and that the XFCE Appearance dialog now works.
4. **Panel:** start the panel with each layout; check `xfconf-query -c xfce4-panel -lv`, the systray with a StatusNotifier app, the `position` string, `border-radius`, whisker menu CSS.
5. **Compositor chrome:** prototype phase 1 colours on one branch; confirm no regressions in `chrome.rs` tests and the double-tap-maximize zone.
6. **Touch:** M vs L panel and scrollbar sizes on a phone and a tablet, finger test of the checklist in `docs/TOUCH-TEST-CHECKLIST.md`.
7. **Menu environment (from the renders, 13.4 item 6):** with `XDG_CURRENT_DESKTOP=XFCE` and *no* `XDG_MENU_PREFIX`, does the Whisker menu / applications menu list categories and do launcher icons resolve? If not, export `XDG_MENU_PREFIX=xfce-` in `androkern-session` (Debian ships only `xfce-applications.menu`).
8. **Generated GTK 3 theme on Wayland:** install `~/.local/share/themes/AndroKern-androkern-dark/gtk-3.0/gtk.css` from a render host and check that a GTK 3 app on the device picks it by `gtk-theme-name` (settings.ini) and by GSettings.

### 12.5 Open questions

* Do we want a user-visible **Appearance** page for xfce-style settings (Settings Manager)? Starting `xfsettingsd` makes it work and also lets users tweak fonts; at the price of one more process (~10 MB RSS, unmeasured).
* Should *Classic Tango* (today's behaviour) stay selectable? Yes: it is the non-regression look for existing installs (identical to "Classic Xfce" with Tango + Adwaita-light GTK).
* Pinned GitHub "Pro" looks (WhiteSur, Fluent, Nordic): worth a later catalog entry with `sassc` + checksum, but only after the Debian-only ones prove the pipeline.

## 13. Real renders: method, versions, findings

Added after the first version of this document, on request: *use actual themes, not sketches of them*. Everything below was rendered on 2026-12-16 (manifest built 2026-12-16 21:04:57). **63 images, 1.60 MB in total** are in `docs/themes/screens/` (file names `<look>-<scene>.png`, per-look `<look>.json` with captions, theme versions and notes) and are shown by [`docs/xfce-themes-preview.html`](xfce-themes-preview.html) (look selector, scene tabs, side-by-side compare, palettes, ingredient tables). The page reads `docs/themes/screens/manifest.js`, generated by `python3 docs/themes/build-manifest.py` from the images and json files (works over `file://`; no network).

### 13.1 Method

1. **Userland**: `docker export` of `debian:trixie-slim` (Debian **13.8**, amd64) extracted without root into `~/.cache/androkern-themes/rootfs`, then `apt-get install --no-install-recommends` inside **bubblewrap** (user namespace, uid 0 mapped to the invoking user; `dpkg-statoverride` to root:root for the two files dpkg could not chown: `utempter` and `dbus-daemon-launch-helper`). The same Debian archive the device uses (arm64 there, x86_64 here; themes, icons and fonts are `all`-architecture packages, so the art is identical).
2. **Display**: host `Xvfb` 1440x900x24, **no window manager and no compositing manager** (so no title bars, no client shadows, no transparency). Apps run in the rootfs with a cleared environment, `GDK_BACKEND=x11`, `GSK_RENDERER=cairo`, `XDG_MENU_PREFIX=xfce-`, a private `HOME`, and a private D-Bus session started *after* `HOME`/`XDG_*` are set (xfconfd inherits the bus daemon's environment).
3. **Per look**: `~/.config/gtk-3.0/settings.ini` and `gtk-4.0/settings.ini` (theme, icons, cursor, font, `gtk-decoration-layout`, `gtk-overlay-scrolling=0`, Xft), the generated GTK 3 theme or the packaged one, the touch-size CSS, the generated `xfce4-panel.xml` (+ `xfce4-desktop.xml`, wallpaper PNG), `terminalrc` with the look's colours, and for the libadwaita scenes the generated `gtk-4.0/gtk.css` + `ADW_DISABLE_PORTAL=1 ADW_DEBUG_COLOR_SCHEME=... ADW_DEBUG_ACCENT_COLOR=...` (stock scene: neither).
4. **Scenes**: `gtk3-widget-factory` (widgets), `thunar` (files), `xfce4-terminal` with a colour demo (terminal), `xfdesktop` + `xfce4-panel` + Thunar + terminal (panel-desktop), the same with the Whisker menu open (panel-menu), `adwaita-1-demo` stock and with override (libadwaita, libadwaita-override). Windows placed with `xdotool`; screenshots grabbed from the X root with GDK on the host; Pillow quantises to <= 160 colours (each image is 15-50 kB).
5. **Compositor chrome (composite, only for AndroKern Dark)**: a throw-away host crate includes `compositor/src/responsive.rs`, `wm.rs` and `chrome.rs` read-only through `#[path]` modules and prints the quads that `window_chrome()` produces for two floating windows on a 2880x1840 @ 320 dpi tablet (52 dp bar, 44 dp buttons, 24 dp grab border). The quads are painted over the real panel-desktop render: `androkern-dark-chrome-today.png` with the colours hard-coded today, `androkern-dark-chrome.png` with the proposed AndroKern Dark chrome theme. Nothing in `compositor/` was modified; the title text is absent because the compositor draws none.

### 13.2 Exact versions used (from `dpkg-query` in the rootfs)

| Component | Version |
|---|---|
| Debian | 13.8 (trixie), glibc 2.41-12+deb13u5 |
| GTK 3 / GTK 4 | `libgtk-3-0t64` 3.24.49-3 / `libgtk-4-1` 4.18.6+ds-2 |
| libadwaita (+ demo) | `libadwaita-1-0`, `libadwaita-1-examples` 1.7.6-1~deb13u1 |
| XFCE | `xfce4-panel` 4.20.4-1, `xfdesktop4` 4.20.1-1, `thunar` 4.20.2-1+deb13u1, `xfce4-terminal` 1.1.4-1, `xfce4-whiskermenu-plugin` 2.9.2-1, `xfconf` 4.20.0-1, `xfce4-settings` 4.20.1-1 |
| Themes | `orchis-gtk-theme` 2024-11-03+ds-1, `arc-theme` 20221218-1, `greybird-gtk-theme` 3.23.3-1; generated `AndroKern-*` from Debian `gtk+3.0` 3.24.49-3 `gtk/theme/Adwaita/*.scss` |
| Icons / cursors | `adwaita-icon-theme` 48.1-1, `adwaita-icon-theme-legacy` 46.2-2, `elementary-icon-theme` 8.1.0-1, `tango-icon-theme` 0.9.0-1 |
| Fonts | `fonts-inter` 4.1+ds-1, `fonts-jetbrains-mono` 2.304+ds-5, `fonts-roboto` 2:0~20170802-4, `fonts-open-sans` 1.11-2, `fonts-dejavu-core` 2.37-8, `fonts-noto-core` 20201225-2 |
| Build / tools | `sassc` 3.6.1+20201027-2+b1 (libsass 3.6.5+20231221-3+b1), `xdotool` 3.20160805.1-5.1, `librsvg2-common` 2.60.0+dfsg-1+deb13u1 |
| Skins from GitHub (agent renders) | Nordic **v2.2.0** `Nordic.tar.xz` (GPL-3.0, sha256 `d162d694e13bec518636b193fbe84ccea44da9a81a89015c6713f6b258ee36d5`); `catppuccin/gtk` **v1.0.3** `catppuccin-mocha-mauve-standard+default.zip` (GPL-3.0, upstream **archived** 2024-06; sha256 `cbacdac6161f98c315fb86740e21426ef6dda64f0ad69157cf28f3a1dda446fe`) |

### 13.3 Which looks have real renders

Status from the manifest at build time (re-run `build-manifest.py`; the page is authoritative):

| # | Look | Images | Scenes with real renders | Theme actually rendered |
|---|---|---|---|---|
| 1 | AndroKern Dark | 9 | widgets, files, terminal, panel-desktop, panel-menu, libadwaita, libadwaita-override, chrome, chrome-today | AndroKern-androkern-dark: GTK 3.24.49-3 (Debian trixie gtk+3.0 source) Adwaita SCSS, dark variant, recoloured with the AndroKern Dark palette (Theme.k... |
| 2 | AndroKern Light | 6 | widgets, files, terminal, panel-desktop, libadwaita, libadwaita-override | AndroKern-androkern-light: GTK 3.24.49-3 Adwaita SCSS (light variant) recoloured with the AndroKern Light palette (Theme.kt AkLight) and compiled with... |
| 3 | Material | 6 | widgets, files, terminal, panel-desktop, libadwaita, libadwaita-override | Orchis-Light (orchis-gtk-theme 2024-11-03+ds-1) |
| 4 | Dock (macOS-like) | 6 | widgets, files, terminal, panel-desktop, libadwaita, libadwaita-override | Orchis-Light (orchis-gtk-theme 2024-11-03+ds-1) |
| 5 | Taskbar (Windows-like) | 6 | widgets, files, terminal, panel-desktop, libadwaita, libadwaita-override | Arc (arc-theme 20221218-1) |
| 6 | High contrast: black, white, yellow | 6 | widgets, files, terminal, panel-desktop, libadwaita, libadwaita-override | GTK 3.24.49-3 Adwaita theme sources (gtk3 3.24.49-3) compiled with sassc using the 6.6 palette as AndroKern-high-contrast, plus user gtk.css touch siz... |
| 7 | Classic Xfce: Greybird + Tango, top panel | 6 | widgets, files, terminal, panel-desktop, libadwaita, libadwaita-override | greybird-gtk-theme 3.23.3-1 (Greybird) + touch size M sizing CSS in user gtk.css |
| 8 | Nord Night | 6 | widgets, files, terminal, panel-desktop, libadwaita, libadwaita-override | Nordic v2.2.0 prebuilt Nordic.tar.xz, sha256 d162d694e13bec518636b193fbe84ccea44da9a81a89015c6713f6b258ee36d5 (verified), GPL-3.0; GTK 3.24.49-3 (Debi... |
| 9 | Mocha (Catppuccin) | 6 | widgets, files, terminal, panel-desktop, libadwaita, libadwaita-override | catppuccin/gtk v1.0.3 release catppuccin-mocha-mauve-standard+default.zip (zip 278,308 bytes, sha256 cbacdac6161f98c315fb86740e21426ef6dda64f0ad69157c... |
| 10 | Tablet XL: AndroKern Dark colours, touch size L | 6 | widgets, files, terminal, panel-desktop, libadwaita, libadwaita-override | GTK 3.24.49-3 Adwaita sources recompiled with the AndroKern Dark palette as AndroKern-tablet-xl + touch size L CSS (docs 3: 52 px targets, 24 px scrol... |

Renders per look (see the page for every image and caption): `widgets`, `files`, `terminal`, `panel-desktop`, `libadwaita` (**stock**, no override), `libadwaita-override` (**with** the generated `gtk-4.0/gtk.css`; two renderers used opposite names, the manifest builder normalises by caption); extras for AndroKern Dark: `panel-menu`, `chrome`, `chrome-today`.

### 13.4 What the renders showed (findings that changed this document)

1. **A named-colour overlay does not recolour GTK 3's Adwaita.** First attempt: `@define-color theme_bg_color / theme_selected_bg_color ...` in `~/.config/gtk-3.0/gtk.css` over the built-in Adwaita (+ `gtk-application-prefer-dark-theme`): the widget factory stayed stock Adwaita-dark blue. GTK 3.24's Adwaita SCSS bakes the colours into rules. **Fix, rendered and working**: copy `gtk/theme/Adwaita/*.scss` of the Debian `gtk+3.0` 3.24.49-3 source, replace the 14 palette variables in `_colors.scss` (`base_color, text_color, bg_color, fg_color, selected_bg_color, selected_fg_color, headerbar_color, menu_color, popover_bg_color, sidebar_bg_color, borders_color, warning/error/success_color`), compile `gtk-contained[-dark].scss` with `sassc -M -t compact` (171 kB CSS, 21 kB gzipped), point `url("assets/...")` at `resource:///org/gtk/libgtk/theme/Adwaita/assets/...` (no asset files needed), append the touch CSS. The tool is a ~30-line script; it belongs in `tools/` (release time, **not on the device**). Licence of the generated CSS: LGPL-2.1+ (derived from GTK's Adwaita); ship the notice.
2. **libadwaita recolouring works exactly as predicted from the source**: the `gtk-4.0/gtk.css` named-colour block (user priority) recolours the whole demo (window, header bar, sidebar, cards, radio/accent) in all looks, and `ADW_DEBUG_COLOR_SCHEME` + `ADW_DISABLE_PORTAL=1` choose dark/light without a portal. Stock side by side shows the default light Adwaita, i.e. what apps look like if we do nothing.
3. **`Adwaita/index.theme` has `Inherits=AdwaitaLegacy,hicolor`** (adwaita-icon-theme 48.1-1): `adwaita-icon-theme-legacy` is a real runtime dependency of the Adwaita look (full-colour app/folder icons), and a composite icon theme is only needed for the Dock look (elementary has no `Inherits`). `Tango` inherits `gnome`, which is not installed.
4. **The panel XML is honoured** (size, icon-size, length, `position` strings, launchers by desktop-file name, systray, clock, `dark-mode`). Position strings seen: top `p=6;x=0;y=0` (Debian `default.xml`), bottom dock `p=10`; the Material/Dock/Taskbar renderer reports `p=8` as bottom (and an earlier version of this document wrongly said `p=8` = top).
5. **xfconfd inherits the D-Bus daemon's environment**: if `dbus-run-session` starts before `HOME`/`XDG_CONFIG_HOME` are set, the panel silently uses the *default* config. On the device `androkern-session` runs `dbus-run-session` after the exports, so this is fine; but any apply step that runs *inside* the session must use the same `HOME`.
6. **Menu prefix**: with a leaked `XDG_MENU_PREFIX=plasma-` garcon looked for `plasma-applications.menu` and launchers/menus lost their icons and categories. Debian ships `/etc/xdg/menus/xfce-applications.menu` only; **`androkern-session` exports `XDG_CURRENT_DESKTOP=XFCE` but no `XDG_MENU_PREFIX`**: unverified whether garcon falls back to `xfce-applications.menu`; **add to the spike list** (export `XDG_MENU_PREFIX=xfce-` in the session if the Whisker menu is empty).
7. **`gtk-overlay-scrolling=0`, `gtk-decoration-layout`, the touch CSS and the panel CSS all take effect** (wider scrollbars, 40+ px controls, bar sizes) in the X11 renders. On the Wayland device the GSettings-vs-`settings.ini` priority is still unverified (section 7.1).
8. **Desktop icon labels**: `XfdesktopIconView.view { color: ...; text-shadow: ... }` is required on dark wallpapers for overlay looks (Greybird has the same selector in its `_xfce.scss`); without it labels were dark-on-dark. Added to the panel CSS of overlay looks.
9. **Launcher icons need the right menu environment** (see 6) and a fresh `hicolor` icon cache (rebuilt with `gtk-update-icon-cache`; the cache was not the cause).
10. **Whisker menu themes cleanly** from the generated theme (rendered in `androkern-dark-panel-menu`).

### 13.5 What could not be rendered for real, and why

* **Our compositor's window chrome** (title bars with title text, left-side buttons, rounded corners, shadows): the compositor is a Rust/Smithay Android library with no desktop test harness; only the pure geometry (`chrome.rs`, `wm.rs`, `responsive.rs`) could be run on the host, so title bars appear only in the two **composite** images for AndroKern Dark. The page's title-bar sketch for other looks is a **CSS mock**, labelled.
* **Wayland, HiDPI/fractional scale, touch, GPU**: renders are X11, scale 1, 96 dpi, software cairo. On device GTK 3 gets its settings through GSettings/dconf on Wayland, apps run at the app scale, windows have client shadows and rounded corners, panels can be translucent only with a compositor that blends (ours does, but blur is absent), and cursor shapes differ.
* **Panel translucency/pill/rounded rules**: no compositing manager under Xvfb: opacity < 100 and `border-radius` on the panel (Dock, Mocha) are not shown; Agent C notes the Mocha pill-panel CSS was not applied in its render.
* **Pinned skins that need a build** (WhiteSur, Fluent, Colloid, Orchis from git): not rendered (no `sassc` run on them); Dock/Taskbar use the Debian Orchis/Arc instead.
* **Dark variants of skin looks** (Orchis-Dark, Arc-Dark, Greybird-dark) and the *Lite* default (system fonts): not rendered.
* **Firefox, Chrome, Qt apps, GTK 2**: not rendered; the compat matrix (section 11) remains design-level for them.
* **Systray content, battery, volume plugins**: absent in the render (no StatusNotifier clients, no pulse/upower).
* The look *High contrast* / *Classic* / *Tablet XL*: see the table in 13.3 (rendered by a separate renderer; their json notes are quoted below).
* Mocha and Nord use the **upstream** GTK themes as stand-ins (archived catppuccin/gtk v1.0.3, Nordic v2.2.0) in the images produced by another renderer; the shipped version is proposed as our own generated Adwaita variant with the MIT palettes. Nordic's Thunar *Places* selected row is dark-on-dark in the render (theme quirk).

### 13.6 Limitations recorded by each renderer (from `<look>.json` notes)


**AndroKern Dark**
* The GTK 3 theme is generated from GTK 3.24.49-3 gtk/theme/Adwaita/*.scss with our palette substituted into _colors.scss (base, bg, fg, selected, headerbar, menu, popover, sidebar, borders, warning/error/success) and compiled with sassc. A named-colour-only overlay (@define-color in ~/.config/gtk-3.0/gtk.css) was tried first and does NOT recolour the GTK 3 Adwaita theme: its widget rules use compiled colours.
* Rendered without a window manager: no compositor title bars (on device our compositor draws 52 dp title bars above GTK windows) and no client shadows or rounded corners (no compositing manager under Xvfb).
* Libadwaita (GTK 4) is recoloured by the generated ~/.config/gtk-4.0/gtk.css named-colour block and the ADW_* variables; the stock render beside it shows the default light Adwaita (no portal, no colour scheme).
* HiDPI: on device apps run at the app scale; here scale 1, 96 dpi, 1440x900 virtual screen. Fonts are the Debian trixie packages Inter 4.1 and JetBrains Mono 2.304.
* Panel and desktop: xfce4-panel 4.20.4 and xfdesktop 4.20.1 under Xvfb with the generated panel XML (whiskermenu, 3 launchers, expanding separator, systray, clock); launchers only (no window list, as on device, no foreign-toplevel).
* Wallpaper is a generated PNG (hex glow on #0E1116); the shipped one would be an SVG.
* Panel opacity < 100 needs a compositing manager and is not shown; the AndroKern panel is opaque anyway.
* The terminal demo output and the 16-colour table use the proposed AndroKern terminal palette (docs/XFCE-THEMES.md 6.1); text uses JetBrains Mono 11.

**AndroKern Light**
* The GTK 3 theme is our own recolouring of the Adwaita 3.24 SCSS, generated here as a stand-in for the 'overlay' (named-colour) route; on device the overlay is the managed gtk.css block over the built-in Adwaita, which recolours named colours only and may differ in details (e.g. gradients and some borders).
* No window manager ran under Xvfb: title bars are GTK client-side headerbars; on device the compositor draws chrome (chrome.v1).
* Wallpaper is a generated PNG gradient/wave in light colours; on device it is an SVG (wallpapers/androkern-light.svg).
* Icons are Adwaita, not the composite AndroKern-Adwaita theme.
* Rendered at 96 dpi, scale 1, no touch size modifier; device uses HiDPI scale and size M/L touch CSS.
* Thunar path bar shows the render sandbox path (/work/home/<look>) and the home entry is named after the sandbox; sample files are placeholders.
* Panel launchers use Adwaita fallback icons for terminal/text editor; on device the launcher set is terminal, files, Firefox.

**Material**
* Rendered without a window manager: no title bars. On device the compositor draws title bars (52 dp), so windows have a title bar above what is shown.
* HiDPI: on device the apps run at the app scale (ANDROKERN_SCALE); here scale 1 at 96 dpi on a 1440x900 virtual screen.
* Orchis/Arc colours are those of the packaged theme; the palette in docs/XFCE-THEMES.md 6.x is approximate. Only our panel CSS and the libadwaita override use the exact palette.
* Touch size M CSS block (docs/XFCE-THEMES.md section 3) and gtk-overlay-scrolling=0 are applied through ~/.config/gtk-3.0/gtk.css.
* No Firefox launcher, no real tasklist (no window manager, no foreign-toplevel): launcher bar only. Extra launchers use Mousepad / Settings Manager.
* Wallpaper is a generated gradient PNG (the shipped one is an SVG).
* Panel opacity < 100 needs a compositing manager; not available under Xvfb, so panels render opaque.
* Icons shown are plain Adwaita (AdwaitaLegacy fallback in the rootfs); the composite AndroKern-Adwaita theme is not built here.
* Renders: GTK 3.24.49-3, libadwaita 1.7.6-1~deb13u1, xfce4-panel 4.20.4-1, thunar 4.20.2-1, xfce4-terminal 1.1.4-1, xfce4-whiskermenu-plugin 2.9.2-1 (Debian 13 trixie amd64 rootfs).
* Scenes libadwaita and libadwaita-override are the GTK 4 libadwaita 1.7.6 demo without / with the generated ~/.config/gtk-4.0/gtk.css colour block (ADW_DISABLE_PORTAL=1, ADW_DEBUG_COLOR_SCHEME=prefer-light); they are GTK 4, not GTK 3.

**Dock (macOS-like)**
* Rendered without a window manager: no title bars. On device the compositor draws title bars (52 dp), so windows have a title bar above what is shown.
* HiDPI: on device the apps run at the app scale (ANDROKERN_SCALE); here scale 1 at 96 dpi on a 1440x900 virtual screen.
* Orchis/Arc colours are those of the packaged theme; the palette in docs/XFCE-THEMES.md 6.x is approximate. Only our panel CSS and the libadwaita override use the exact palette.
* Touch size M CSS block (docs/XFCE-THEMES.md section 3) and gtk-overlay-scrolling=0 are applied through ~/.config/gtk-3.0/gtk.css.
* No Firefox launcher, no real tasklist (no window manager, no foreign-toplevel): launcher bar only. Extra launchers use Mousepad / Settings Manager.
* Wallpaper is a generated gradient PNG (the shipped one is an SVG).
* Panel opacity < 100 needs a compositing manager; not available under Xvfb, so panels render opaque.
* Left traffic-light buttons and centred titles need compositor chrome (phases 2-3): not shown.
* The dock is an ordinary xfce4-panel at 58 % length flush on the bottom edge, no magnification, no running indicators.
* Renders: GTK 3.24.49-3, libadwaita 1.7.6-1~deb13u1, xfce4-panel 4.20.4-1, thunar 4.20.2-1, xfce4-terminal 1.1.4-1, xfce4-whiskermenu-plugin 2.9.2-1 (Debian 13 trixie amd64 rootfs).
* Scenes libadwaita and libadwaita-override are the GTK 4 libadwaita 1.7.6 demo without / with the generated ~/.config/gtk-4.0/gtk.css colour block (ADW_DISABLE_PORTAL=1, ADW_DEBUG_COLOR_SCHEME=prefer-light); they are GTK 4, not GTK 3.
* Finding: in xfce4-panel 4.20.4 the TOP position string is p=6;x=0;y=0 (Debian default.xml); p=8 puts the panel at the bottom. docs/XFCE-THEMES.md 6.4 says p=8 for top and should be corrected.

**Taskbar (Windows-like)**
* Rendered without a window manager: no title bars. On device the compositor draws title bars (52 dp), so windows have a title bar above what is shown.
* HiDPI: on device the apps run at the app scale (ANDROKERN_SCALE); here scale 1 at 96 dpi on a 1440x900 virtual screen.
* Orchis/Arc colours are those of the packaged theme; the palette in docs/XFCE-THEMES.md 6.x is approximate. Only our panel CSS and the libadwaita override use the exact palette.
* Touch size M CSS block (docs/XFCE-THEMES.md section 3) and gtk-overlay-scrolling=0 are applied through ~/.config/gtk-3.0/gtk.css.
* No Firefox launcher, no real tasklist (no window manager, no foreign-toplevel): launcher bar only. Extra launchers use Mousepad / Settings Manager.
* Wallpaper is a generated gradient PNG (the shipped one is an SVG).
* Panel opacity < 100 needs a compositing manager; not available under Xvfb, so panels render opaque.
* Arc accent is its own #5294E2, not the look palette #0067C0 (palette applies to panel CSS and libadwaita override only).
* Terminal uses the dark Windows-terminal scheme of the look.
* Renders: GTK 3.24.49-3, libadwaita 1.7.6-1~deb13u1, xfce4-panel 4.20.4-1, thunar 4.20.2-1, xfce4-terminal 1.1.4-1, xfce4-whiskermenu-plugin 2.9.2-1 (Debian 13 trixie amd64 rootfs).
* Scenes libadwaita and libadwaita-override are the GTK 4 libadwaita 1.7.6 demo without / with the generated ~/.config/gtk-4.0/gtk.css colour block (ADW_DISABLE_PORTAL=1, ADW_DEBUG_COLOR_SCHEME=prefer-light); they are GTK 4, not GTK 3.

**High contrast: black, white, yellow**
* No window manager under Xvfb: no title bars/borders, windows are placed by hand; on device the compositor draws chrome (docs 4.x).
* No xfsettingsd, no portal: GTK settings come from settings.ini only; panel launcher icons for org.xfce.* apps show as generic gear placeholders and desktop icons are not drawn in this rootfs (xfdesktop under Xvfb), they render on a real Xfce session.
* Rendered at 1x scale (device is HiDPI), software cairo rendering, Inter/JetBrains Mono from Debian trixie packages.
* The 6.6 gtk-3.0 @define-color overlay alone does NOT recolour Adwaita 3.24 (its colours are compiled in at build time); verified: with only the overlay the widgets stay stock dark grey/blue. The render therefore uses the Adwaita SCSS recompiled with the palette (what the installer would have to ship or generate), and the @define-color block is not what produces the result.
* Docs 6.6 says gtk.overlay = named colours only; this render adds no extra 2px outlines beyond what borders=#FFFFFF gives.
* icon.theme composite AndroKern-Adwaita is unnecessary on trixie: Adwaita/index.theme already has Inherits=AdwaitaLegacy,hicolor (verified). An index.theme with empty Directories= broke symbolic icon lookup in GTK 3.24 (red image-missing squares).

**Classic Xfce: Greybird + Tango, top panel**
* No window manager under Xvfb: no title bars/borders, windows are placed by hand; on device the compositor draws chrome (docs 4.x).
* No xfsettingsd, no portal: GTK settings come from settings.ini only; panel launcher icons for org.xfce.* apps show as generic gear placeholders and desktop icons are not drawn in this rootfs (xfdesktop under Xvfb), they render on a real Xfce session.
* Rendered at 1x scale (device is HiDPI), software cairo rendering, Inter/JetBrains Mono from Debian trixie packages.
* Greybird styles the panel itself (panel CSS colour rules omitted as in the doc for touch-only overlays; the 40 px panel-button sizing rule was dropped so the 40 px panel does not grow).
* gtk2-engines-murrine is not needed for GTK 3.
* Panel on top, 40 px, 24 px icons; applications menu is the core plugin (menu data not available under Xvfb so it is not opened).

**Nord Night**
* Rendered with the Nordic skin (pinned prebuilt v2.2.0), the 'optional skin' route of docs 6.8; the default overlay-on-Adwaita route is not rendered here.
* No window manager ran under Xvfb: title bars are GTK client-side headerbars; on device the compositor draws chrome (chrome.v1), so frame colours differ.
* Wallpaper is a generated PNG gradient/wave in the Nord colours; on device it is an SVG (wallpapers/nord.svg).
* Icons are Adwaita, not the composite AndroKern-Adwaita theme; Nordic's own suggested icon theme (Zafiro) is not used.
* Rendered at 96 dpi, scale 1, no touch size modifier; device uses HiDPI scale and size M/L touch CSS.
* GTK 4 / libadwaita apps ignore the Nordic gtk-4.0 folder in this render; they are coloured by the generated gtk-4.0/gtk.css only (see libadwaita vs libadwaita-override).
* Thunar path bar shows the render sandbox path (/work/home/<look>) and the home entry is named after the sandbox; sample files are placeholders.
* Panel launchers use Adwaita fallback icons for terminal/text editor; on device the launcher set is terminal, files, Firefox.
* Nordic quirk visible in Thunar: the selected 'Places' row (home) is dark-on-dark in this theme version.

**Mocha (Catppuccin)**
* Rendered with the archived catppuccin/gtk v1.0.3 prebuilt skin (Mocha, Mauve accent) because the docs 6.9 overlay route has no real theme to show; the project is archived, so a shipped Mocha look should be our own overlay on Adwaita (palette is MIT).
* No window manager ran under Xvfb: title bars are GTK client-side headerbars; on device the compositor draws chrome (chrome.v1).
* Wallpaper is a generated PNG gradient/wave in Mocha colours; on device it is an SVG (wallpapers/mocha.svg).
* Icons are Adwaita, not the composite AndroKern-Adwaita theme.
* Panel length 70 % as in docs 6.9; the rounded-top-corner panel CSS from the docs is not applied (skin styles the panel itself).
* Rendered at 96 dpi, scale 1, no touch size modifier; device uses HiDPI scale and size M/L touch CSS.
* Thunar path bar shows the render sandbox path (/work/home/<look>) and the home entry is named after the sandbox; sample files are placeholders.
* Panel launchers use Adwaita fallback icons for terminal/text editor; on device the launcher set is terminal, files, Firefox.

**Tablet XL: AndroKern Dark colours, touch size L**
* No window manager under Xvfb: no title bars/borders, windows are placed by hand; on device the compositor draws chrome (docs 4.x).
* No xfsettingsd, no portal: GTK settings come from settings.ini only; panel launcher icons for org.xfce.* apps show as generic gear placeholders and desktop icons are not drawn in this rootfs (xfdesktop under Xvfb), they render on a real Xfce session.
* Rendered at 1x scale (device is HiDPI), software cairo rendering, Inter/JetBrains Mono from Debian trixie packages.
* Same recompile note as High contrast: the @define-color overlay alone does not recolour Adwaita 3.24.
* Panel 64 px, 48 px icons, 13 pt UI font, 120 dpi; screen 1700x1000 so the larger sizes fit (device is bigger in physical px at scale 2).

### 13.7 Reproducing

The pipeline lives outside the repository in `~/.cache/androkern-themes` (rootfs, `bw.sh`/`bwu.sh` wrappers, per-look homes, raw captures, the chrome host crate), about 1 GB. A cleaned-up version (SCSS theme generator, panel/terminal config generators, scene scripts, chrome composite) is a good candidate for `tools/looks/` when the looks are implemented; it must not be shipped in the APK.
