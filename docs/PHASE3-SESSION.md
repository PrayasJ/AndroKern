# Phase 3: guest desktop session and GPU environment

Scope of this part: what runs *inside* the guest to give the app's compositor something to show, how the add-on installs it, and how the app starts it. The compositor itself and the Android surface are separate work.

## Decision: labwc nested in our compositor, XFCE panel and desktop inside it

Options considered for "an XFCE desktop visible through our compositor":

| Option | Verdict |
|---|---|
| **labwc (wlroots, Wayland backend) as a nested compositor, with `xfdesktop` + `xfce4-panel` as Wayland clients, Xwayland for X11 apps** | **Chosen.** Our compositor only has to serve what it already serves (xdg-shell, wl_shm, seat): labwc connects as one full-screen client, so panels need *its* layer-shell, not ours. labwc is in Debian 13, small, and its own window management gives us a tiling/floating story before our inner WM exists (Phase 5). Spike S2 already proved a nested wl_shm-only compositor (Weston headless/pixman) works with Zink clients. |
| Xwayland rootless + `xfce4-session` + `xfwm4` | Needs our compositor to host Xwayland itself (Phase 3 compositor protocols, not done) and gives X11-only window management. Kept as the fallback if labwc proves a poor host. |
| XFCE fully Wayland-native | XFCE 4.20's Wayland support is partial (panel and desktop via gtk-layer-shell, no native window manager or session). Not usable alone. |

Why the settings: `WLR_BACKENDS=wayland` (we are the host), `WLR_RENDERER=pixman` (our host exposes `wl_shm` only; the GLES renderer would need dmabuf), `WLR_NO_HARDWARE_CURSORS=1`. GPU apps still use Zink/Turnip, presenting into labwc over `wl_shm` (the same CPU-copy path as S2/S3, now twice: client to labwc, labwc to us; measure in S4 terms, see risks).

## What ships

`runtime/session/` is the source of truth and is reached by the catalog through the symlink `catalog/addons/gui-xfce-files` (so it ships in the APK with `catalog/`; no app build change).

- `androkern-gpu-env` (sourced): Vulkan probe gate. If `/opt/androkern-gpu/share/vulkan/icd.d/freedreno_icd.aarch64.json` exists and `vulkaninfo --summary` (with `VK_DRIVER_FILES` pointing at it) reports an integrated or discrete GPU, export the S2 environment (`VK_DRIVER_FILES`, `__EGL_VENDOR_LIBRARY_FILENAMES`, `__GLX_VENDOR_LIBRARY_NAME=androkern`, `MESA_LOADER_DRIVER_OVERRIDE=zink`, `LIBGL_KOPPER_DRI2=1`, `MESA_VK_WSI_DEBUG=sw`, no `LD_LIBRARY_PATH`); otherwise llvmpipe. `~/.config/androkern/gpu-off` forces llvmpipe. `ANDROKERN_TU_NOUBWC=1` adds `TU_DEBUG=noubwc`. Result in `$ANDROKERN_GPU` (`turnip-zink`, `llvmpipe`, `llvmpipe-optout`).
- `androkern-session`: sets `XDG_RUNTIME_DIR=/tmp/xdg` and `WAYLAND_DISPLAY=wayland-0`, waits up to 30 s for the socket (exit 3 if it never appears), sources the GPU env, writes a default `~/.config/labwc/autostart` (xfdesktop, xfce4-panel) only if none exists, runs `labwc` under `dbus-run-session`, and on SIGTERM/INT/HUP sends SIGTERM to it, waits 5 s, then SIGKILL. Verified on the host with a fake `labwc` and socket: clean stop exits 0.
- Add-on (`catalog/addons/gui-xfce.conf`): new packages `labwc`, `libgtk-layer-shell0`; `version=2`; two `file=` entries installing the scripts to `/opt/androkern/bin/` (644 for the env file, 755 for the session).
- `AddonRunner`: writes the files from the host into the rootfs after apt succeeds (atomic rename), records `component.gui-xfce=<version>`, removes exactly those files (and now-empty directories, never `/opt` itself or other content such as `/opt/androkern-gpu`) on removal, and `syncFiles()` rewrites them when the app ships a newer add-on version than the recorded one (call it at startup so an app update reaches the scripts). Package removal is unchanged (manual-before snapshot + autoremove).
- `DesktopSession.command(cfg, user, extraEnv)`: a `Proot.asUser` command running `exec /opt/androkern/bin/androkern-session`; `DesktopSession.socketDir(layout)` is `rootfs/tmp/xdg`, which the app's compositor must use for its Wayland socket (it is the guest's `/tmp/xdg`, so no bind is needed); `prepareSocketDir` creates it with mode 700. `/dev` is already bound whole, which exposes `/dev/kgsl-3d0`; Android has no `/dev/dri`. Only `ANDROKERN_*` variables with safe values can be passed.

## Not covered here (needs other work)

- The private Mesa (`/opt/androkern-gpu`, built by `runtime/mesa`) is **not installed by this add-on**: it is a separate artifact that still needs hosting/packaging. Without it the gate chooses llvmpipe, which works but is slow.
- Wiring in the app (calling `DesktopSession.command`, `syncFiles()` at startup, stopping with SIGTERM then killing the process group): fork G / main thread.
- Pipewire audio to Android (Phase 6), clipboard, input/IME (Phase 4).

## To verify on device (main thread, Brave Ark, `run-as dev.androkern`, after an add-on install)

1. Files landed: `ls -l files/<root>/rootfs/opt/androkern/bin/` shows `androkern-session` (executable) and `androkern-gpu-env`; `grep component.gui-xfce files/<root>/state/state.*` shows `2`.
2. Packages: in the guest, `apt-cache policy labwc libgtk-layer-shell0` resolves on trixie (a wrong name would fail the whole add-on install); `labwc --version`, `which xfdesktop xfce4-panel dbus-run-session`. **Check that `xfdesktop` and `xfce4-panel` in Debian 13 are built with gtk-layer-shell** (otherwise they cannot be panels under labwc and the fallback in the table above applies).
3. GPU gate without Mesa: in the guest as the user, `. /opt/androkern/bin/androkern-gpu-env; echo $ANDROKERN_GPU` prints `llvmpipe`. With the S2 Mesa unpacked at `/opt/androkern-gpu`: prints `turnip-zink` and `vulkaninfo --summary` names Turnip Adreno.
4. Session against the S3 spike compositor (or the new one): create the socket in `rootfs/tmp/xdg/wayland-0`, then run the command from `DesktopSession.command` (or in the guest `su -l <user> -c /opt/androkern/bin/androkern-session`). Expect a full-screen labwc window with a panel and desktop; `pkill -TERM -f androkern-session` must end labwc within about 5 s and print `ended (status 0)`.
5. nested pixman performance and whether `WLR_RENDERER=pixman` at the tablet's resolution is acceptable (frame rate with `weston-simple-shm` inside the session); if not, try `WLR_RENDERER=gles2` (needs EGL through Zink on our wl_shm host: unproven).
6. Removal: remove the add-on; `rootfs/opt/androkern` is gone, `rootfs/opt/androkern-gpu` (if present) and the home are untouched.

## Managed components and desktop settings

- **Add-on repair.** The add-on records the package list it was installed with (`component.gui-xfce.packages`). A newer
  catalog that lists more packages shows "Update available" in the Desktop card; "Update desktop" installs only the missing
  packages (same stages, same journal, free-space check), refreshes the scripts, and records the new list. An install made
  before the list existed is checked once with the same idempotent apt run.
- **GPU acceleration.** `catalog/components/gpu-mesa.conf` pins the Mesa tarball (release `gpu-mesa-<version>` of this
  repository, sha256 and size). `GpuComponentRunner` downloads it resumably, unpacks it with Android's tar under proot into
  `/opt/.gpu-mesa.staging`, verifies `VERSION`, the Vulkan ICD and `lib/`, then renames the old tree to `/opt/androkern-gpu.prev`
  and the new one into place (rolling back on a failed check). State key `component.gpu-mesa=<version>`. Removing it deletes
  only that directory. If the release asset does not exist (HTTP 404) the card says so and offers "Try again"; the desktop keeps
  working in software. Publishing: see `runtime/mesa/README.md`.
- **Desktop scale.** State key `desktop.scale` (`auto`, `1`, `2`, `3`; absent = auto), set in Settings > Desktop, read when the
  desktop session starts (`Desktop.guestFactory`). Auto = density / 160 in quarter steps (2.5 on the Brave Ark).
