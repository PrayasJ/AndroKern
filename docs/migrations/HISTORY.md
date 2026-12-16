# Data layout and state history (source of the upgrade-matrix fixtures)

The upgrade matrix (`installer/src/test/.../safety/Fixtures.kt`) generates a data directory for each row below. Add a row (and a
fixture) whenever the layout, a state key or the add-on definition changes; `UpgradeMatrixTest.fixtureSetCoversEveryEraAndAddonVersion`
fails when the catalog's add-on version moves past the newest fixture.

| Era (app) | State schema | What is on disk |
|---|---|---|
| Phase 1 | 1 | `runtime/ rootfs/ home/ state/ tmp/ state/backups/`; keys `created`, `boot.attempts`; no `downloads/` yet |
| Phase 1, developer builds | 0 | state file without a migrated schema; unknown keys such as `ui.theme` |
| Phase 2, base install | 1 | `downloads/`, `rootfs/.androkern-extracted`, `install.<stage>=done`, `install.base=done`, `account.user/shell`, `component.debian`, seeded `home/<user>` (older builds also left `install.shell=set`, see Bugs) |
| Phase 2, killed install | 1 | unpacked rootfs without finished stages, open `install-base-*` journal entry |
| Add-on v1 | 1 | 35 packages, no shipped scripts (`addon.gui-xfce=done`, `component.gui-xfce=1`) |
| Add-on v2-v5 | 1 | + labwc, xkb-data, gtk-layer-shell (v2); + librsvg2, tango icons, wlr-randr (v5); scripts `androkern-session`, `androkern-gpu-env` |
| Add-on v6-v7 | 1 | + `firefox-esr`, `androkern-firefox-env` |
| Add-on v8 | 1 | + `socat`, `androkern-open` (link hand-off) |
| Add-on v9 | 1 | + `androkern-audio`, `androkern-sink.conf` (audio); 43 packages |
| Add-on v10 | 1 | `androkern-sink.conf` now also fixes PipeWire client access, + `androkern-wp-access.conf` (WirePlumber rule); same 43 packages |
| Add-on v11 | 1 | `androkern-session` only: Xwayland starts with `-ac -nolisten local` (the inner window manager could not connect as its window manager) and the session waits up to 30 s for it; same files and packages |
| Add-on v12 | 1 | `androkern-session` only: once per user, turns off the bottom dock's autohide in `xfce4-panel.xml` (marker `~/.androkern/dock-reserve.done`) so it reserves its strip instead of covering maximized windows; same files and packages |
| Add-on v13 | 1 | Browsers and code editors became a choice (`catalog/apps/`): `firefox-esr` left the add-on's own package list, `disk.mb` 850 to 600; new files `androkern-app` and `androkern-apps-env`; `androkern-session` sources the apps env and `androkern-firefox-env` exports `BROWSER` only when Firefox is installed. New state keys `addon.gui-xfce.apps` (chosen ids; **absent = `firefox`**, the legacy default, so no migration and no schema bump; empty = none) and `component.app.<id>` (version of a tarball app). `component.gui-xfce.packages` now records core plus chosen apps. Vendor repository entries and keys of chosen apps live in the rootfs (`etc/apt/sources.list.d/androkern-*.sources`, `opt/androkern/share/keys/`), tarball apps under `opt/androkern-apps/<id>` |
| Builds with the add-on repair feature | 1 | additionally `component.gui-xfce.packages` (sorted, comma separated) |
| Add-on v13 with an app choice | 1 | as v13, `addon.gui-xfce.apps=chrome,vscode`, recorded packages without `firefox-esr`: repair and sync must keep exactly this choice (fixture `addon-v13+apps-chrome-vscode`) |
| Add-on v14 (Look Studio) | 1 | New script `androkern-look` (+ `androkern-session` hooks: `GSETTINGS_BACKEND=keyfile`, `androkern-look boot` before the panel, `xfsettingsd` when Xwayland is up, the one-time `gtk-icon-theme-name=Tango` write only when there is no `look.conf`); new core packages `sassc`, `libglib2.0-bin`, `gsettings-desktop-schemas`, `adwaita-icon-theme-legacy`, `fonts-inter`, `fonts-jetbrains-mono`, `xfce4-whiskermenu-plugin`; `disk.mb` 600 to 650. New **additive** state keys, no schema bump: `look.<area>` (`appearance gtk icons cursor font mono panel chrome wallpaper terminal desktop`), `look.accent`, `look.touch`, `look.font.size`/`look.mono.size`/`look.cursor.size`, `look.chrome.<key>`, `look.done`, `look.skipped`, `look.installed` (`area:id` list), `look.pkgs.<area>.<id>`, `look.files.<area>.<id>`, `look.preview`, `look.wanted`, `look.data`. **Absent = never configured**: an existing install keeps today's desktop (nothing is applied; the guest has no `look.conf`). Option data lives in the rootfs under `opt/androkern/share/looks/` (written by the app, not an add-on file), per-user results under `~/.config/androkern/look.conf`, `~/.androkern/look/`, `~/.local/share/themes/AndroKern-*`, `~/.local/share/androkern/looks/`. Repair and sync of the add-on never touch any of it (fixtures `addon-v14+look-done`, `addon-v14+look-skipped`) |
| GPU component | 1 | `component.gpu-mesa=<version>`, `rootfs/opt/androkern-gpu/<ver>` |
| Base repair for ssh and sudo | 1 | additive key `component.debian.packages` (sorted, comma separated). Absent means the next start installs the current base package list, including `openssh-client`, and writes `/etc/sudoers.d/androkern` for the account. Home is not touched. No schema bump. |

Schema 1 is still the only real schema; the matrix also runs a synthetic schema 2-4 migration chain (key rename, directory move,
defaults) from every fixture so the harness is proven for the first real migration.
