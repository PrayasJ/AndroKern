# Guest desktop session scripts

Installed into the guest at `/opt/androkern/bin/` by the `gui-xfce` add-on (see `catalog/addons/gui-xfce.conf`; the catalog reaches these files through the symlink `catalog/addons/gui-xfce-files`, so they ship in the APK with the rest of `catalog/`).

| Script | Purpose |
|---|---|
| `androkern-gpu-env` | Sourced. Chooses Turnip+Zink (when a Vulkan GPU enumerates through the private Mesa) or llvmpipe, honours `~/.config/androkern/gpu-off`. |
| `androkern-firefox-env` | Sourced. Firefox ESR (an optional app) default browser (written once), Wayland / XInput2 / proot sandbox environment. `docs/PHASE6-FIREFOX.md`. |
| `androkern-app` | `androkern-app <chrome|vscode|cursor|zed> [args]`, or run through a link named `google-chrome-stable`, `google-chrome`, `code`, `cursor`, `zed`. Starts the optional app with the proot and Wayland flags (`--no-sandbox`, `--ozone-platform=wayland`, software rendering unless `~/.config/androkern/apps-gpu`), see `docs/PHASE9-APPS.md`. |
| `androkern-apps-env` | Sourced after the Firefox env. For the apps that are installed: PATH links, menu entries that start them through `androkern-app`, default browser when Firefox is not installed. Does nothing when no optional app is installed. |
| `androkern-session` | Waits for the app's Wayland socket, then either starts labwc as a nested compositor with XFCE's panel and desktop (`ANDROKERN_WM=nested`) or starts the panel and desktop directly as clients of our own window manager (`ANDROKERN_WM=inner`, default); in inner mode it also starts Xwayland against the compositor's second socket and exports `DISPLAY=:0` once the compositor's X11 window manager is up (`docs/PHASE6-XWAYLAND.md`); stops cleanly on SIGTERM. |
| `androkern-look` | Look Studio guest side (`docs/LOOK-STUDIO-SPEC.md` section 5): `boot`/`session` apply the committed look at session start, `apply --live [--preview] key=value...` changes a running desktop (GTK theme, icons, cursor, fonts, colour scheme, accent, panel layout, wallpaper, terminal colours), `commit`/`revert`/`status`/`env`/`strip`. Idempotent, edits shared files only inside marker blocks, never fatal. Tested by `LookScriptTest`. |
| `androkern-audio` | `start`/`stop`/`status`/`env` for the guest sound server (PipeWire, WirePlumber, pipewire-pulse). The desktop session starts it; run `/opt/androkern/bin/androkern-audio start` in a terminal session. |
| `androkern-audio.conf` | Installed as `/opt/androkern/share/androkern-sink.conf`; copied to `~/.config/pipewire/pipewire.conf.d/` by `androkern-audio start`. A PipeWire sink that writes PCM to `/tmp/xdg/androkern-audio.pcm`, which the app plays, and the client access setting that lets PipeWire clients through under proot. |
| `androkern-wp-access.conf` | Installed as `/opt/androkern/share/androkern-wp-access.conf`; copied to `~/.config/wireplumber/wireplumber.conf.d/` by `androkern-audio start`. WirePlumber rule that gives the clients PipeWire mis-tags as Flatpak full permissions, so streams can link to the sink. |

Rationale and the device checks: `docs/PHASE3-SESSION.md`.
