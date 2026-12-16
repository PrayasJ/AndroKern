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
| Builds with the add-on repair feature | 1 | additionally `component.gui-xfce.packages` (sorted, comma separated) |
| GPU component | 1 | `component.gpu-mesa=<version>`, `rootfs/opt/androkern-gpu/<ver>` |

Schema 1 is still the only real schema; the matrix also runs a synthetic schema 2-4 migration chain (key rename, directory move,
defaults) from every fixture so the harness is proven for the first real migration.
