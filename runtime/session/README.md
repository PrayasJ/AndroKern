# Guest desktop session scripts

Installed into the guest at `/opt/androkern/bin/` by the `gui-xfce` add-on (see `catalog/addons/gui-xfce.conf`; the catalog reaches these files through the symlink `catalog/addons/gui-xfce-files`, so they ship in the APK with the rest of `catalog/`).

| Script | Purpose |
|---|---|
| `androkern-gpu-env` | Sourced. Chooses Turnip+Zink (when a Vulkan GPU enumerates through the private Mesa) or llvmpipe, honours `~/.config/androkern/gpu-off`. |
| `androkern-session` | Waits for the app's Wayland socket, then either starts labwc as a nested compositor with XFCE's panel and desktop (`ANDROKERN_WM=nested`, default) or starts the panel and desktop directly as clients of our own window manager (`ANDROKERN_WM=inner`); stops cleanly on SIGTERM. |
| `androkern-audio` | `start`/`stop`/`status`/`env` for the guest sound server (PipeWire, WirePlumber, pipewire-pulse). The desktop session starts it; run `/opt/androkern/bin/androkern-audio start` in a terminal session. |
| `androkern-audio.conf` | Installed as `/opt/androkern/share/androkern-sink.conf`; copied to `~/.config/pipewire/pipewire.conf.d/` by `androkern-audio start`. A PipeWire sink that writes PCM to `/tmp/xdg/androkern-audio.pcm`, which the app plays. |

Rationale and the device checks: `docs/PHASE3-SESSION.md`.
