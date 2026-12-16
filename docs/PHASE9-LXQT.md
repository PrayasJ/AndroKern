# Phase 9 research: LXQt as a second desktop choice

Research only. Nothing was built or run on a device; no code, catalog or installer file was changed (another agent is editing `catalog/addons`, `AddonCard/AddonController` and the installer add-on runner). Written 2026-12-16 against Debian 13 (trixie) arm64, point release 13.8. This replaces the earlier KDE-first document (only a short appendix survives, section 13).

Evidence labels: **[V]** verified from a primary source (Debian package index, upstream source at the tag Debian ships, upstream changelogs, this repo), **[E]** my estimate, not measured (each is a spike measurement in section 11).

## 0. Answer in six lines

1. **LXQt 2.1.x is in trixie** (`lxqt-core`/`lxqt` 33.2 metapackages, `lxqt-panel` 2.1.4, `pcmanfm-qt` 2.1.0, Qt 6.8.2). Every component we need is a Qt6 widgets app built against `liblayershellqtinterface6`. **[V]**
2. **`lxqt-panel`, `pcmanfm-qt --desktop`, `lxqt-runner` and `lxqt-notificationd` are wlr-layer-shell clients**, exactly the kind of client `xfce4-panel`/`xfdesktop` are for our inner window manager. No new layer-shell work is needed; the session can start them one by one from `androkern-session` and skip `lxqt-session`. **[V]**
3. **The one real compositor gap is the taskbar**: `lxqt-panel`'s Wayland taskbar needs `zwlr_foreign_toplevel_manager_v1`, which our compositor does not implement (Smithay 0.7 only has `ext-foreign-toplevel-list`). Same gap XFCE's tasklist has today; without it the taskbar is empty and our own switcher is the task list. Implementing it is the main optional work item (4-6 days). **[V]**
4. **`lxqt-wayland-session` is NOT in trixie** (only in sid, 0.4.0). We don't need it: its job (pick a compositor, write its config, start `lxqt-session` from the compositor's autostart) is what `androkern-session` already does. **[V]**
5. **Disk is not smaller than XFCE; RAM and complexity probably are.** A lean inner-mode LXQt set is ~250 MB installed / ~70 MB download beyond the shared base (Xwayland, PipeWire, Mesa libs), because it brings the whole Qt6 stack; XFCE's own part is ~230-325 MB. Both desktops together are ~+110-140 MB for the second one (the GTK libraries and fonts are shared). **[E from index]**
6. **Recommended route: inner mode, MVP without taskbar** (8-10 engineer-days, our switcher as the task list), then foreign-toplevel for the taskbar (+4-6). A nested-labwc LXQt spike (taskbar works out of the box) is the zero-compositor-work baseline that proves the packages and session script first. Difficulty: **low-medium**, roughly a third of nested Plasma's cost.

## 1. Debian 13 (trixie) arm64 package set

Source: `https://deb.debian.org/debian/dists/trixie/main/binary-{arm64,all}/Packages.xz` (read 2026-12-16; `packages.debian.org` blocks automated fetches, so the index was parsed directly). Sizes are the index's *Installed-Size* and *Size* (download). **[V]**

| Package | Version | Installed | Download | Role / note |
|---|---|---|---|---|
| `lxqt-core` | 33.2 | 10 KB | 4 KB | Metapackage. Depends: `lxqt-themes`/`lxqt-theme`, `lxqt-system-theme`, `lxqt-config`, `lxqt-notificationd`, `lxqt-globalkeys`, `lxqt-panel`, `lxqt-policykit`, `lxqt-qtplugin`, `lxqt-runner`, `lxqt-session`, `pcmanfm-qt`, `qterminal`, `qtxdg-tools`. Recommends: featherpad, lximage-qt, lxqt-about, branding, lxqt-powermanagement, lxqt-sudo, pavucontrol-qt, qlipper, qps, lxqt-archiver. |
| `lxqt` | 33.2 | 10 KB | 4 KB | Larger metapackage. **Hard-depends on `xfwm4 \| x-window-manager`, `sddm-theme...\|x-display-manager`, `lxqt-admin`, `lxqt-openssh-askpass`**. Do not use. |
| `task-lxqt-desktop` | 3.81 | 9 KB | 1 KB | tasksel task: `sddm`, `lxqt`, `task-desktop`; Recommends LibreOffice, orca, printing. Do not use. |
| `lxqt-panel` | 2.1.4-1 | 3.6 MB | 727 KB | Needs `liblayershellqtinterface6`, `libqt6waylandclient6`, `libkf6windowsystem6`, `libpulse0`, `libqt6xdg4`, `lxqt-menu-data`, `lxqt-policykit`; still links `libx11`/`libxcb*` (X11 backend and tray). |
| `pcmanfm-qt` | 2.1.0-2 | 845 KB | 230 KB | File manager **and desktop/wallpaper** (`--desktop`); `liblayershellqtinterface6`, `libfm-qt6-15`; Recommends gvfs, ffmpegthumbnailer, icon themes. |
| `lxqt-session` | 2.1.1-1 | 626 KB | 134 KB | Not needed (section 2.3). Depends `x11-xkb-utils`. |
| `lxqt-config` | 2.1.1-1 | 1.7 MB | 335 KB | Settings; appearance works on Wayland, monitor/input pages show "unsupported". |
| `qterminal` | 2.1.0-1 | 656 KB | 161 KB | `libqtermwidget6-2`; drop-down mode uses layer-shell. |
| `lxqt-runner` | 2.1.2-1 | 484 KB | 201 KB | Layer-shell launcher (scope `launcher`). |
| `lxqt-notificationd` | 2.1.1-1 | 301 KB | 68 KB | Layer-shell notification popups. |
| `lxqt-policykit` | 2.1.0-1 | 96 KB | 24 KB | polkit agent. |
| `lxqt-powermanagement` | 2.1.0-2 | 439 KB | 82 KB | Needs UPower/logind; useless without a system bus. Skip. |
| `lximage-qt` / `screengrab` | 2.1.1 / 2.9.0 | 580 KB / 1.1 MB | 130 / 212 KB | Optional apps. `screengrab` is X11-oriented; skip. |
| `lxqt-qtplugin` | 2.1.0-1+b1 | 218 KB | 44 KB | Qt platform theme (`QT_QPA_PLATFORMTHEME=lxqt`). |
| `lxqt-themes` | 2.1.0-1 | **26 MB** | 25 MB | Themes + icons/wallpapers: Clearlooks, ambiance, dark, light, frost, kvantum, Leech, Valendas, silver, Arch-Colors, KDE-Plasma, system. |
| `lxqt-system-theme` | 2.1.0-1 | 1.1 MB | 0.9 MB | Depends `x11-utils`. |
| `lxqt-globalkeys` | 2.1.0-2 | 756 KB | 168 KB | Depends of `lxqt-core`, X11-only effect; harmless. |
| `lxqt-wayland-session` | **not in trixie** | - | - | sid: 0.4.0-1, arch:all, 528 KB, `Depends: labwc \| wayfire \| sway \| kwin-wayland`; not in `trixie-backports`. |
| `qt6-wayland` | 6.8.2-4 | 1.8 MB | 166 KB | `libqt6waylandclient6` (254 KB dl) is already pulled in by `lxqt-panel`; `qt6-wayland` adds the compositor-side bits plus plugins. Ensure the Wayland QPA plugin is present. |
| `layer-shell-qt` / `liblayershellqtinterface6` | 6.3.4-1 | 86 KB / 158 KB | 8 / 29 KB | LXQt's layer-shell integration (the KDE-maintained Qt wrapper of `wlr-layer-shell`). |
| `qt6-style-kvantum` | 1.1.4-3 | 11 KB (meta) | 4 KB | Kvantum is packaged (the engine pulls from a sibling lib package). `qt6ct` 0.10: 897 KB. |
| `labwc` | 0.8.3-1 | 745 KB | 243 KB | Only for the nested route; `lxqt-wayland-session` supports labwc >= 0.7.2. |

### Closure sizes (Depends only, no Recommends; arithmetic over the index, +-10 %) **[E]**

"Shared base" = what the XFCE add-on already installs that LXQt also needs: `xwayland`, PipeWire/WirePlumber, Mesa/Vulkan/EGL libs, `xkb-data`, `fonts-dejavu-core`, `fonts-noto-core`, `socat`, `libgtk-layer-shell0`: **253 pkgs, ~485 MB installed, ~110 MB download**.

| Set | Packages | Installed | Download |
|---|---|---|---|
| Whole current `gui-xfce` add-on (catalog declares `disk.mb=600`, `ram.mb=700`) | ~360 | ~720 MB | ~160 MB |
| XFCE-only part (`xfce4`, `xfce4-terminal`, `labwc`, icons) beyond shared base | ~87-160 | ~230-325 MB | ~47-65 MB |
| **LXQt lean inner**: `lxqt-panel pcmanfm-qt lxqt-runner lxqt-notificationd qterminal lxqt-qtplugin lxqt-themes qt6-wayland lxqt-policykit lxqt-config lxqt-globalkeys` beyond shared base | ~132 | **~250 MB** | **~70 MB** |
| Same, beyond the *XFCE add-on* (both desktops installed) | ~107 | **~140 MB** | ~50 MB |
| LXQt curated (+ `lximage-qt`, `pavucontrol-qt`, `qlipper`, `lxqt-about`, `lxqt-powermanagement`, `lxqt-system-theme`) beyond shared base | ~198 | ~420 MB | ~113 MB |
| `lxqt-core` Depends-only beyond XFCE add-on | 86 | 113 MB | 42 MB |
| `lxqt` metapackage beyond XFCE add-on (brings `xfwm4`, `sddm`...) | 191 | 355 MB | 107 MB |
| `task-lxqt-desktop` beyond XFCE add-on | 237 | 414 MB | 134 MB |
| LXQt lean, **standalone** (shared base + LXQt, no XFCE) | ~385 | ~735 MB | ~180 MB |

Takeaways: (a) a standalone LXQt is about the same disk as standalone XFCE (~715 MB / 157 MB by the same method), not smaller, because Qt6 libs (QtCore/Gui/Widgets/SVG/DBus, ICU, KF6 WindowSystem/Solid) and `lxqt-themes` (26 MB) cost about as much as GTK3+Xfce libs; (b) the second desktop is cheap on disk (~110-140 MB) because the GTK stack, fonts, X libs and audio are shared; (c) install with `--no-install-recommends` (the installer already uses an explicit `package=` list), otherwise `pcmanfm-qt` drags gvfs/ffmpeg thumbnailers and icon themes (papirus is 187 MB); (d) never install the `lxqt` metapackage (`xfwm4`, `sddm`).

## 2. Wayland support in LXQt 2.1 (what runs as what)

### 2.1 Component by component (changelogs at the Debian-shipped tags) **[V]**

| Component | Wayland mechanism | Source |
|---|---|---|
| `lxqt-panel` 2.1.4 | **layer-shell** panel: `LayerShellQt::Window`, layer `Top`, scope `dock`, anchors, exclusive edge/zone, keyboard interactivity `None`/`OnDemand`; used when `QNativeInterface::QWaylandApplication` is present (`panel/lxqtpanel.cpp`). Added in 2.0.0 ("Wayland support for positioning the panel by using layer shell"); 2.1.0 refactored WM interaction and added 2 Wayland taskbar backends. | `lxqt-panel` CHANGELOG, `panel/lxqtpanel.cpp` |
| `pcmanfm-qt` 2.1.0 (desktop) | "Used layer-shell-qt for Desktop under Wayland"; multi-screen desktops and translucency under Wayland; root instance disabled; no window activation. | `pcmanfm-qt` CHANGELOG |
| `lxqt-runner` 2.1.2 | "Ported to Qt6 and added full Wayland support by using layer shell", scope `launcher`. | CHANGELOG |
| `lxqt-notificationd` 2.1.1 | "Added full Wayland support by using layer shell". | CHANGELOG |
| `qterminal` 2.1.0 | Normal `xdg_toplevel`; drop-down mode via layer-shell. | CHANGELOG |
| `lxqt-session` 2.1.1 | Has Wayland handling (skips `X-LXQt-X11-Only` autostart entries, leave dialog as an overlay layer surface) but **starts or asks for a window manager**: `startWm()` reads `window_manager` from `session.conf` and, if empty or not found, **shows a WM-selection dialog** (`lxqt-session/src/lxqtmodman.cpp`). It expects to be launched *from* the compositor (the `lxqt-wayland-session` model). | source 2.1.1 |
| `lxqt-config` 2.1.1 | Appearance works; monitor and input pages show an "unsupported" message under Wayland. | CHANGELOG |
| `lxqt-globalkeys`, `lxqt-powermanagement` | Show "unsupported" / hint about XF86 keys under Wayland. | CHANGELOG |

All of these link the Qt6 Wayland client (`libqt6waylandclient6`); the layer-shell wrapper is `liblayershellqtinterface6`, which speaks plain **`zwlr_layer_shell_v1`** (it bundles `wlr-layer-shell-unstable-v1.xml`) and `xdg-activation-v1`. **[V]**

### 2.2 Does it match what our inner window manager serves?

From `compositor/src/state.rs` and `docs/PHASE5-PROGRESS.md`: in inner mode we offer `wl_compositor`, `xdg_wm_base`, `wl_shm`, `wl_output` + `xdg_output`, `wl_seat` (pointer, keyboard, touch), `wl_data_device_manager`, primary selection, `zwlr_data_control`, `wp_viewporter`, `wp_fractional_scale_manager_v1`, `wp_presentation`, our own `zwp_text_input_manager_v3`, **`zwlr_layer_shell_v1`** and **`zxdg_decoration_manager_v1` (always server-side)**, plus Xwayland. Not served: `zwlr_foreign_toplevel_manager_v1`, `ext_foreign_toplevel_list_v1`, `xdg_activation_v1`, `wp_cursor_shape`, idle/session-lock/output-management. **[V]**

| LXQt need | Our compositor | Verdict |
|---|---|---|
| layer-shell for panel, desktop, runner, notifications | yes (the same as `xfce4-panel`, `xfdesktop`) | **works as is** (to verify that LayerShellQt's scope/margins/exclusive-edge requests are all honoured: panel uses `setExclusiveEdge` + `setExclusiveZone` and, for auto-hide, *negative margins*; `inner.rs` clamps some of that, check in the spike) |
| xdg-shell popups for menus, tray menus, tooltips | yes (`popup.rs`, layer-shell parents handled) | works (same as XFCE) |
| xdg-decoration | yes, server-side; qtwayland has `qwaylandxdgdecorationv1.cpp` in its xdg-shell integration | **better than XFCE**: Qt6 apps (qterminal, pcmanfm-qt windows) negotiate decoration, so no double title bar like GTK3's `xfce4-terminal` (Phase 5 notes). **[V]** for qtwayland support, **[E]** for the visual result |
| `wp_fractional_scale` + `wp_viewporter` | yes | **Qt 6.8 uses them natively** (`qwaylandfractionalscale.cpp`, `qwaylandviewport.cpp` in 6.8.2), so fractional 2.5 renders crisp without `QT_SCALE_FACTOR`; GTK3 (XFCE) has no fractional-scale support (our GLES downscale blurs it, Phase 5 note). **[V]** |
| `zwp_text_input_v3` | yes (`textinput.rs`) | Qt picks v2 over v3 *only if v2 is announced* (`checkTextInputProtocol`); we only announce v3, so Qt uses v3 (`qwaylandtextinputv3.cpp`). **[V]** Phase 4/6 Gboard work applies directly. |
| wl_shm-only rendering | yes | Qt widgets always use **`QWaylandShmBackingStore`** (`createPlatformBackingStore` in `qwaylandintegration.cpp`); OpenGL is used only for explicit GL widgets/Quick. Every LXQt component is QWidgets, so **no EGL, no dmabuf, no Zink is needed for the desktop shell itself**. **[V]** |
| `zwlr_foreign_toplevel_manager_v1` (taskbar) | **no** | section 3 |
| `xdg_activation_v1` | no | `layer-shell-qt` binds it optionally for activating windows; without it clicks on tray/taskbar cannot raise windows (not needed with our switcher); launchers still work. Cheap to add later (Smithay has `xdg_activation`). |
| Clipboard | data device + primary + data-control present | `qlipper` (clipboard manager) uses data-control in Wayland? untested; skip it by default. |

### 2.3 The session: skip `lxqt-session`

`lxqt-wayland-session` (sid only) ships a start script plus per-compositor configs; for "other compositors" it says any compositor with `wlr-layer-shell-unstable-v1` and, for the taskbar, `wlr-foreign-toplevel-management-unstable-v1` should work, with `lxqt-session && <exit compositor>` in the compositor's autostart (upstream README). **[V]** Our situation is the inverse of a normal session (the compositor is a thread in the Android app and the guest starts after it), and `lxqt-session` would need a window-manager entry or it shows a modal dialog. So the clean route, as you suggested, is:

```sh
# in androkern-session, LXQt branch, inner mode (design sketch, not shipped):
export XDG_CURRENT_DESKTOP="LXQt:wlroots"   # panel backend: "wlroots" scores 50 in lxqt-panel's backend picker
export XDG_SESSION_TYPE=wayland XDG_SESSION_DESKTOP=LXQt
export QT_QPA_PLATFORM='wayland;xcb'         # xcb only when Xwayland is up; else plain wayland
export QT_QPA_PLATFORMTHEME=lxqt             # lxqt-qtplugin: icon theme, style, palette from ~/.config/lxqt/lxqt.conf
export GTK_CSD=0 GTK_OVERLAY_SCROLLING=0     # what lxqt-session's own session.conf sets
inner_cmd='pcmanfm-qt --desktop & lxqt-panel & lxqt-notificationd & lxqt-policykit-agent & wait'
# lxqt-runner is started on demand by its shortcut in a normal session; here a panel/Android action launches it
```

Notes **[V]** unless marked: `lxqt-panel`'s `loadBackend()` (`panel/lxqtpanelapplication.cpp`) reads `XDG_CURRENT_DESKTOP` (colon list) and `XDG_SESSION_TYPE`; on Wayland it scores installed backend plugins against each desktop name and falls back to `wlroots` when the list contains `wlroots`; the wlroots backend scores `wlroots` 50, `wayfire`/`sway` 30, and is the only generic option (the other Wayland backend is KWin-specific, via `plasma-window-management`). Therefore `XDG_CURRENT_DESKTOP` needs `wlroots` in it, which **differs from today's `XFCE`**; cheap to set per desktop. The same file lists session behaviours we lose by skipping `lxqt-session`: autostart of `X-LXQt-*` entries (we can still honour XDG autostart via `qtxdg-tools`'s `qtxdg-desktop-file-start`/our own loop), and the `[Environment]` and `[Mouse]/[Keyboard]` sections of `session.conf` (cursor theme/size, GTK env). `lxqt-session` cannot set keyboard layout or scaling under Wayland (source comments `FIXME: how to set keyboard layout in Wayland?`). **[V]**

D-Bus: the components need only the session bus; `dbus-run-session` (already used) is enough. No systemd/logind: `lxqt-powermanagement`, `lxqt-admin` and parts of `lxqt-config` are useless but not needed. Tray: `lxqt-panel`'s tray plugin implements the StatusNotifierWatcher/Host itself (SNI over D-Bus works without X11); the XEmbed half is X11-only. **[V for the Wayland limits, E for the tray behaviour on our bus]**

## 3. Panel plugins and the taskbar

`panel/backends/` in 2.1.4: `xcb/` (X11), `wayland/wlroots/` (`zwlr_foreign_toplevel_manager_v1`, `wlr-foreign-toplevel-management-unstable-v1.xml` vendored), `wayland/kwin_wayland/` (`org_kde_plasma_window_management`, `org_kde_plasma_virtual_desktop`) and a dummy backend. The panel picks one as in 2.3. **[V]**

| Plugin | On our inner compositor | Notes |
|---|---|---|
| Main menu / fancy menu | works | `lxqt-menu-data`; popup positioning under Wayland fixed in 2.1.0 |
| Taskbar | **empty without foreign-toplevel** | wlroots backend: lists windows, activate (via `zwlr_foreign_toplevel_handle_v1.activate(seat)`), minimize, maximize, close, fullscreen, per-output; `raiseWindow` and workspaces are unsupported on generic wlroots ("Desktop 1" only) |
| Desktop switcher | dummy widget (2.0.1: "create dummy widget on unsupported platforms") | invisible/useless; remove from default panel config |
| Show-desktop | wlroots backend implements `showDesktop` via the manager; without it, no-op |
| Quick launch | works (desktop entries) |
| Clock / world clock | works (2.1.0 fixed a Qt 6.8.0 crash on Wayland; Debian ships Qt 6.8.2) |
| Volume | works via `libpulse` against `pipewire-pulse` (`PULSE_SERVER` is already exported by the session script); popup and tooltip fixed for Wayland |
| Status notifier (tray) | works for SNI apps; XEmbed icons never appear |
| Keyboard indicator, screensaver, sensors, CPU/net monitors | most work; keyboard-indicator and screensaver are X11-centric; drop from defaults |
| Panel itself | layer-shell; auto-hide animates with negative margins (changelog 2.1.1); keep auto-hide off in our default config |

**What XFCE's tasklist does today in our setup**: nothing; `docs/PHASE5-PROGRESS.md`: "Not done: wlr-foreign-toplevel-management ... the panel's task list stays empty; our switcher replaces it." So LXQt has the same limitation, not a new one. The difference is that LXQt's taskbar is *designed* around this protocol and gets full features from it (XFCE's `xfce4-panel` tasklist under Wayland relies on the same wlr protocol and is less complete).

**Cost of `zwlr_foreign_toplevel_manager_v1`** (for later): the protocol lives in the `wayland-protocols-wlr` crate (server bindings) and must be hand-dispatched (Smithay 0.7 has no helper; it does have `ext-foreign-toplevel-list`, which LXQt 2.1.4 does not use). Needed: global + per-window handle with `title`, `app_id`, `state` (maximized/minimized/activated/fullscreen), `output_enter/leave`, `done`, `closed`; requests `activate`, `set_maximized`, `set_minimized`, `close`, `set_fullscreen`, `set_rectangle`. Our `wm.rs` already owns z-order, focus, minimize and maximize, so this is a mapping layer in `inner.rs`: **4-6 engineer-days** including unit tests on the pure `wm` model and a protocol test client (we already have test clients for layer-shell). It would also fix XFCE's empty tasklist (the same `xfce4-panel` build supports the protocol), which makes it a shared investment. **[E]**

## 4. Rendering path and Qt behaviour

- **Software raster is the native path for Qt widgets**: `QWaylandShmBackingStore` allocates `wl_shm` pools (memfd), double-buffered with damage; no GL context. **[V]** This is the same cheap class as the GTK shm path today; it avoids the dmabuf/EGL question entirely for the shell. Heavy Qt Quick (not part of LXQt) is out of scope; `featherpad`/`qterminal`/`pcmanfm-qt` are widgets.
- **GPU for apps** (Firefox, Chrome, games) is unchanged: Turnip+Zink in the guest, shm present into our compositor.
- **Fractional scale**: Qt 6.8 requests `wp_fractional_scale_v1` + `wp_viewport`, renders at the exact scale (e.g. 2.5) and tells us via viewport the logical size; no extra work if our compositor keeps sending `preferred_scale` before configure (already in the design). Fonts and icons are crisp (SVG icon themes, `lxqt-themes` icons are SVG/PNG mixed; Breeze/Papirus SVG are better; see theming).
- **Cost**: LXQt is ~6-8 small Qt processes; first paint of Qt apps under proot costs ~1-2 s each because of plugin loading and many small file reads **[E]**. No per-frame heavy work; scrolling in `pcmanfm-qt` is raster painting at 5.3 MP physical pixels (damage-only).

## 5. Touch friendliness

- **Panel size/icons**: `~/.config/lxqt/panel.conf` has `panelSize`, `iconSize`, `lineCount`, `position`, `lockPanel`, plus per-plugin options (taskbar button width/icon-only, quicklaunch icon size). Defaults are mouse-sized (24 px panel at 96 dpi). With our logical scale (2.5 on the tablet, Qt renders in logical px) a panel size of ~40-48 and icon size ~32 gives ~8-10 mm touch targets. Seed once (never overwrite), like the dock-reserve marker. **[E on exact keys; the keys exist in `lxqt-panel` settings; confirm names in the spike]**
- **Qt touch**: our Android gesture layer delivers taps/drags as *pointer* events (Phase 4/5 notes), so Qt sees a mouse, not `wl_touch`; no "touch scrolling in lists" problem in widgets (drag-to-scroll is not enabled by default in Qt widgets either way), but two-finger scroll arrives as wheel (supported). Long-press for right-click is handled by our gesture layer. `pcmanfm-qt` icon view and menus are usable by tap; tiny scroll bars and 6 px window borders remain (our inner WM draws its own 24 dp touch grips). **[E]**
- **Virtual keyboard**: ours (Gboard through `text-input-v3`); Qt 6.8 + our global works natively for focus-based show/hide, preedit, surrounding text (`qwaylandtextinputv3.cpp`); one improvement over GTK (GTK needs `GTK_IM_MODULE=wayland` with matching v3 handling) is that Qt reports cursor rectangles, enabling the IME pan logic noted as missing in Phase 5. **[V for the client side]**

## 6. Theming and the "Look" system

`docs/XFCE-THEMES.md` **does not exist** in this checkout (searched `docs/` and the whole tree; only unrelated "theme" mentions in the `DESIGN-GAPS-*` docs about the app's own light/dark tokens), so the notes below are generic and must be reconciled with that doc when it lands. Do not edit it.

LXQt theming has three independent layers:

1. **LXQt theme** (`lxqt-themes`: Clearlooks (default), ambiance, dark, light, frost, kvantum, Leech, Valendas, silver, Arch-Colors, KDE-Plasma, `system`): a stylesheet for the panel, runner and notifications (QSS files under `/usr/share/lxqt/themes/<name>/`), selected by `[General] theme=` in `~/.config/lxqt/lxqt.conf` and applied live by `LXQt::Settings` file watching (only `lxqt-session` watches the theme directory and issues `themeChanged`; panel components also react to `lxqt.conf` changes individually). **[V for names, E for live-reload per component]**
2. **Qt style + palette + icon theme + fonts** through the platform theme plugin: `lxqt-qtplugin` (`QT_QPA_PLATFORMTHEME=lxqt`) reads `[General] icon_theme`, `[Qt] style` (default **Fusion**), `font`, `palette_override`. Alternatives: `qt6ct` (0.10) and **Kvantum** (`qt6-style-kvantum`, themes `kvantum` in `lxqt-themes` plus Kvantum's own). One platform theme can be active at a time. **[V]**
3. **GTK apps** (Firefox, GTK3 apps) need their own `settings.ini` (as `androkern-session` writes for Tango today) or `qt6-gtk-platformtheme` for the reverse direction. Our existing GTK icon-theme seeding stays valid.

Fit with a "Look" system: a Look would be a record of {LXQt theme name, icon theme, Qt style/Kvantum theme, cursor theme+size, font, GTK `settings.ini`, wallpaper}. LXQt's files are plain INI (`lxqt.conf`, `panel.conf`, `session.conf`, `pcmanfm-qt/lxqt/settings.conf`) which an installer-owned script can template idempotently, much easier than XFCE's xfconf XML channels. Defaults recommended for the product: theme `dark`/`light` following the app's mode (both ship in `lxqt-themes`), icon theme **breeze** (SVG; `breeze-icon-theme` 5.116 is a meta of ~14 KB, the real icons come with `kf6-breeze-icon-theme` ~58 MB, Papirus is 187 MB), cursor `whiteglass` (default in `session.conf`) or `breeze-cursor-theme` (30 MB; `dmz-cursor-theme` 3.5 MB is lighter), cursor size scaled (`XCURSOR_SIZE` already exported). Consider shipping **fewer icons than XFCE** (Tango is already installed: LXQt can use `tango-icon-theme` through `icon_theme=Tango`; it is SVG, small, and already part of the add-on).

## 7. Route comparison: inner vs nested labwc

| | **Inner (components as layer-shell clients)** | **Nested labwc** (`lxqt-wayland-session`'s model) |
|---|---|---|
| What runs | `androkern-session` starts `pcmanfm-qt --desktop`, `lxqt-panel`, `lxqt-notificationd`, `lxqt-policykit-agent` directly under `dbus-run-session` | `labwc` as one client of ours + the same components inside labwc (`~/.config/labwc/autostart`) |
| Compositor work | none for MVP; `zwlr_foreign_toplevel_manager_v1` for the taskbar (4-6 d); optional `xdg_activation_v1` (1 d) | none |
| Taskbar | empty until foreign-toplevel exists (our switcher is the task list) | **works** (labwc implements `wlr-foreign-toplevel-management`; wlroots backend recognised via `XDG_CURRENT_DESKTOP=LXQt:wlroots`) |
| Touch window chrome (move/resize/snap/switcher) | ours (24 dp grips, touch title bar) | labwc's (mouse-sized borders) |
| Rendering cost | single compositor, our GLES: 60 FPS at scale 2/2.5/3 measured for the XFCE equivalent | extra CPU composite in labwc/pixman: 47/31/23 FPS at scale 2/2.5/3 measured on the tablet (`docs/PHASE5-PROGRESS.md`) |
| Clipboard | works in inner (Phase 6 notes) | labwc nested path did not (`docs/SECURITY.md` F11, `clipboard.rs`) |
| Qt apps' decorations | server-side by us, one bar | labwc decorates (SSD), one bar |
| Fractional scale / IME | native Qt 6.8 → ours (`wp_fractional_scale`, text-input-v3) | scale via labwc output scale, IME limited to key events (labwc is the only client of ours) |
| Session script work | new `ANDROKERN_DE=lxqt` branch + seeding | tiny: reuse the labwc branch + new autostart |
| Risk | panel layer-shell details (exclusive zone, margins, popups); empty taskbar | performance and clipboard limits already known |

**Verdict:** target **inner**; use nested labwc only as the first spike step to validate packages, theming and Qt Wayland behaviour with a working taskbar, and as a fallback mode (`ANDROKERN_WM=nested` already exists).

## 8. What AndroKern needs (no changes made here)

Based on `runtime/session/androkern-session`, `catalog/addons/gui-xfce.conf`, `docs/PHASE3-SESSION.md`, `PHASE5/6` docs. The catalog/add-on/installer files are being edited by another agent: align with that work, don't duplicate it.

### 8.1 Catalog and installer
- A **second add-on file** `catalog/addons/gui-lxqt.conf` (`id=gui-lxqt`, `requires=debian`, curated `package=` list from section 1, `disk.mb`, `ram.mb`, `version=`, `file=` entries for the shared scripts) *or* a `desktop=xfce|lxqt` selector in the one add-on that adds packages. The first keeps removal/repair per desktop independent; the second keeps one Desktop card. Recommended: **separate add-ons sharing a neutral script directory**, because XFCE users must not pay for LXQt and each add-on's `component.<id>.packages` repair record already works per add-on.
- Today `Catalog.kt` has one hard-coded `guiXfce`; state keys are `addon.gui-xfce`, `component.gui-xfce`, `component.gui-xfce.packages`; `catalog/components/gpu-mesa.conf` has `requires=gui-xfce`. Needs: a list of desktop add-ons, `requires` accepting "any desktop" (GPU component works for both), `syncFiles()` for each. The shared script files (`androkern-session`, `androkern-gpu-env`, `androkern-app`, audio files) are currently installed *by* `gui-xfce`; with two add-ons they must be installed by whichever is present (both list them with identical content; the writer is idempotent) or moved into a base component. **[E: 4-6 days incl. tests; shared with the browser/editor choice work]**
- **Migration**: none for existing installs (XFCE keeps its id); `desktop.environment` state key absent = XFCE.
- **Removal** must not `autoremove` shared packages (Xwayland, PipeWire, Mesa libs) while the other add-on is installed; the remover already snapshots manual packages, but the shared set must come from both add-ons' lists.
- **Repair/update**: "Update desktop" iterates over installed desktops.

### 8.2 Session script (`ANDROKERN_DE`)
Branch right where `wm_cmd` is chosen. LXQt in inner mode needs: the `XDG_CURRENT_DESKTOP=LXQt:wlroots`, `QT_QPA_PLATFORMTHEME=lxqt`, Qt platform list as above, the autostart set (`pcmanfm-qt --desktop`, `lxqt-panel`, `lxqt-notificationd`, `lxqt-policykit-agent`; no `lxqt-session`, no `lxqt-globalkeys`, no `lxqt-powermanagement`), config seeding once (`lxqt.conf`, `panel.conf` with taskbar+quicklaunch+tray+volume+clock+mainmenu and a bottom panel size for touch, `pcmanfm-qt` `settings.conf` with `desktop` wallpaper/icons), stop path (children get SIGTERM as today). Reuse Xwayland startup, GPU env, audio, Firefox env, apps env unchanged. A new marker `~/.androkern/lxqt-seed.done` like `dock-reserve.done`.

### 8.3 Compositor
1. **MVP: nothing.** Layer-shell, xdg-decoration, fractional scale, viewporter, text-input-v3, popups and Xwayland already exist and are exercised by XFCE.
2. `zwlr_foreign_toplevel_manager_v1` (taskbar): 4-6 days, pure addition (global gated like layer-shell in inner mode only).
3. `xdg_activation_v1`: ~1 day (Smithay helper exists); useful for `pcmanfm-qt` opening apps and for taskbar clicks.
4. Verify exclusive-zone and negative-margin handling in `inner.rs` against LayerShellQt's requests (the panel auto-hide path uses negative margins; keep auto-hide off); verify `lxqt-runner` (layer `Top`/`Overlay`, keyboard interactivity `Exclusive`/`OnDemand`) takes keyboard focus, and `lxqt-notificationd` anchors top-right with margins.

### 8.4 App
- Settings > Desktop: a **Desktop environment** row listing installed desktops (+ "Install LXQt" with the disk/RAM note), per-desktop Look presets later.
- Doctor: checks for `lxqt-panel`, `pcmanfm-qt`, `qt6-wayland` present; stale `~/.config/lxqt` after upgrade.
- Start-up progress: the Phase 5 "waiting for panel" signal is generic.

### 8.5 Estimates (disk/RAM/startup, all **[E]**)

| | XFCE add-on (declared) | LXQt lean inner |
|---|---|---|
| Disk (install) | 600 MB declared (~720 MB by index) | ~250 MB over the shared base (~735 MB standalone); ~140 MB if added to XFCE |
| Download | ~160 MB | ~70 MB over the shared base |
| RAM idle (shell only) | 700 MB declared | **~250-400 MB**: `lxqt-panel` 40-70, `pcmanfm-qt --desktop` 40-70 (icons, thumbnails off), `lxqt-notificationd` 25, `lxqt-policykit` 20, Xwayland 40, PipeWire stack ~60 + Qt shared libs counted once |
| Start (proot) | ~15 s Xwayland-dominated (measured); XFCE panel + desktop on top | Qt libraries loaded by 3-4 processes concurrently; **12-25 s** to panel (Xwayland in parallel); first run adds `pcmanfm-qt`/`menu` cache building 3-8 s |

## 9. Difficulty and effort

Engineer-days: one engineer, including tests, docs and device debugging; excluding review latency.

| Route / scope | Difficulty | Days |
|---|---|---|
| **Inner, MVP (no taskbar; our switcher)**: add-on file, session branch, seeding, shared-script move, catalog/state generalisation, Settings row, doctor/repair, tests, device pass | Low-medium | **8-10** (spike 2 + packaging 2 + generalisation 3-4 (shared) + hardening 1-2) |
| + `zwlr_foreign_toplevel_manager_v1` (taskbar; also fixes XFCE tasklist) | Medium | **+4-6** |
| + `xdg_activation_v1`, touch panel presets, Look integration | Low | +2-3 |
| **Nested labwc, no compositor work** | Low | **6-8** (same catalog/UI work; labwc branch exists) |
| Total recommended (inner + taskbar + extras) | | **~15-19** |

Ratio: about one third to one half of the nested-Plasma estimate (15-20 days for a slower, riskier result), with an XFCE-grade 60 FPS path.

## 10. Risks

1. **Empty taskbar** until foreign-toplevel (same as XFCE today); mitigation: our switcher, or implement the protocol early.
2. **Layer-shell edge cases** in LayerShellQt (exclusive edge, negative margins for auto-hide, `OnDemand` focus, scopes) may behave differently from GTK-layer-shell; the panel might overlap windows or fail to take focus for its menus.
3. **`XDG_CURRENT_DESKTOP` clash**: GTK/Firefox/portal logic differs for `LXQt:wlroots` vs `XFCE`; `xdg-desktop-portal-lxqt` is optional and not needed; make sure Firefox's default-browser env (`androkern-firefox-env`) is unchanged.
4. **No `lxqt-session`**: lose autostart of `X-LXQt-*` entries, session environment from `session.conf`, leave dialog; replace with a small loop in the script and Android's own "Stop desktop".
5. **Config drift**: LXQt rewrites `panel.conf` on every change; seeding must be once-only (marker) so updates don't clobber user edits (same rule as `dock-reserve.done`).
6. **Qt6 stack disk** makes the lean desktop no smaller than XFCE; sell it on RAM and Wayland-nativeness (fractional scale, SSD, text-input), not disk.
7. **Maintenance**: two desktops double the test matrix (repair, update, removal, backup); LXQt 2.1.x in trixie is stable and frozen; sid is at `lxqt-panel` 2.5.x with more Wayland fixes, not backported.
8. **X11-only bits** (`lxqt-config-monitor`, input, global keys, screensaver, lock) are visibly missing; hide them from menus (`OnlyShowIn` overrides) to avoid dead entries.

## 11. Staged plan

**Stage 0 (0.5 day, host only).** In a throwaway arm64 Debian 13 container: `apt-get install --no-install-recommends` the lean set; record the exact package list, installed size and `apt-get -s` order; confirm there is no `xfwm4`/`sddm`/`gvfs` drag-in; check each binary starts under `QT_QPA_PLATFORM=offscreen`; confirm `lxqt-panel --help`, backend plugin directory (`/usr/lib/*/lxqt-panel/backend`), existence of the `wlroots` backend `.so`.

**Stage 1 (spike, 2-3 days, on the tablet; done later by the user).** Use a *separate rootfs or snapshot* so XFCE is untouched. By hand from the app's terminal:
- (a) **nested labwc** + `lxqt-panel` + `pcmanfm-qt --desktop` (autostart file), `XDG_CURRENT_DESKTOP=LXQt:wlroots`: validates packages, theming, taskbar.
- (b) **inner**: same components under `dbus-run-session`, `QT_QPA_PLATFORM=wayland`, with the existing compositor, no code changes.

Measure, per mode at scale 2 and 2.5: time to first panel (cold/warm); idle RSS/PSS of each LXQt process and the total; protocol errors in our log ("killed for a protocol error"); panel exclusive zone respected by maximised windows; menu popups and tray menu placement; runner and notification placement and keyboard focus; wallpaper and desktop icons; touch: tap on panel buttons, long-press context menus, drag-to-scroll in `pcmanfm-qt`; Gboard typing in `qterminal`, `featherpad` and the runner's entry (text-input-v3: preedit, delete-surrounding); fractional-scale sharpness (Qt 6.8 with viewport vs GTK); FPS of `es2gears`/Firefox scrolling vs XFCE inner (should match); battery over 10 idle minutes; what shows with an empty taskbar (hide task list? fall back to the dummy backend?); `qlipper` interplay with our clipboard bridge.

**Exit criteria**: cold start < 40 s, idle RAM < 450 MB, no protocol-error loops, panel/popup geometry correct at 2.5, typing works in Qt fields.

**Stage 2 (6-8 days).** Add-on file and catalog/state generalisation (coordinate with the browser/editor agent), session branch + seeding, Settings selector, doctor/repair for a second add-on, tests (`CatalogTest`, `AddonRunnerTest` second-add-on fixtures, shellcheck of the script).

**Stage 3 (4-6 days).** `zwlr_foreign_toplevel_manager_v1` + tests; `xdg_activation_v1`.

**Stage 4 (2-3 days).** Touch presets, Look/theme seeding once the Look design exists, hardening: rotation, split-screen, 20 start/stop cycles, uninstall of one desktop while the other stays.

## 12. Comparison: LXQt vs XFCE vs (rejected) KDE Plasma

XFCE and LXQt rows are mostly from the index and the repo docs; KDE from the earlier research (appendix).

| | **XFCE (today)** | **LXQt** | **KDE Plasma 6.3 (rejected)** |
|---|---|---|---|
| Debian 13 version | XFCE 4.20 | LXQt 2.1.x (panel 2.1.4), Qt 6.8.2 | Plasma 6.3.6 |
| Disk beyond shared base | ~230-325 MB | ~250 MB lean (~420 MB curated) | ~0.9 GB (up to 2.9 GB with recommends) |
| Idle RAM [E] | 400-600 MB | 250-400 MB | 0.9-1.2 GB |
| Shell as compositor clients | `xfce4-panel`, `xfdesktop` (layer-shell, gtk-layer-shell) | `lxqt-panel`, `pcmanfm-qt`, runner, notifications (layer-shell, LayerShellQt) | panels yes; popups/notifications need `org_kde_plasma_shell`; no inner mode |
| Taskbar protocol | wlr-foreign-toplevel (missing) | wlr-foreign-toplevel (missing) | `plasma_window_management` (missing; KWin-specific) |
| Compositor work (MVP) | done | none; +4-6 d for taskbar | nested KWin (QPainter) or X11 route, scale rule |
| Fractional scale | GTK3: none (blurry, integer then downscale) | **Qt 6.8 native** | Qt native, via nested KWin only integer-friendly |
| Decorations in inner mode | GTK3 double title bar | **Qt negotiates SSD, one bar** | n/a (KWin decorates) |
| IME path | GTK, our text-input-v3 | Qt, our text-input-v3 | nested KWin: key events only |
| Rendering cost | 60 FPS inner | 60 FPS inner (widgets, shm) | CPU-composited KWin: ~20-45 FPS animated (est.) |
| Session | hand-rolled, works | hand-rolled, no `lxqt-session` | `startplasma-wayland` possible but KWin-bound |
| Effort | done | **8-10 d MVP, ~15-19 d complete** | 15-20 d nested, 25-40+ d inner |
| Verdict | default | **recommended second desktop** | rejected |

## 13. Appendix: why not KDE (verified blockers)

Research on KDE Plasma 6.3.6 in trixie (Plasma 6.7.4 is in sid) found:

1. **Size**: ~0.9 GB installed / 240 MB download on top of XFCE with a trimmed package set, ~2.9 GB / 810 MB if Recommends come along (WebEngine, huge Noto font sets). `plasma-workspace` also hard-depends on `kwin-wayland` and `gdb`.
2. **Inner mode is not realistic**: panels/desktop use wlr-layer-shell, but popups/tooltips/notifications use KDE-only `org_kde_plasma_shell`, the task list uses `org_kde_plasma_window_management`, and the session assumes KWin (D-Bus, global shortcuts, lock). No project found that runs full plasmashell on a non-KWin compositor.
3. **Nested `kwin_wayland` works with wl_shm only but only through its CPU (QPainter) compositor**: KWin enables OpenGL on a Wayland host only if the host has `linux-dmabuf` and a DRM render node (`wayland_backend.cpp`); do not set `KWIN_COMPOSE=Q` on Wayland (a failed attempt quits KWin). Expect a CPU-bound desktop on a 5.3 MP screen, comparable or worse than nested labwc (47/31/23 FPS at scale 2/2.5/3).
4. **Nested KWin ignores fractional scale** (`set_buffer_scale(ceil)`, no viewporter) and gets only key-event IME (it never binds `text-input-v3`).
5. **`kwin_x11` + rootful Xwayland** is cheap on CPU but KDE ends the Plasma X11 session in early 2027 (Plasma 6.8 is Wayland-only; KDE blog 2025-11-26) and Plasma 6 has no XRender/QPainter X11 compositor.
6. **Precedent needs patches**: Anland (`lfdevs/anland-termux`) runs Plasma 6.3.6 under proot only with patched KWin, Xwayland and Mesa and a different display path; its tracker lists panel-menu crashes, cursor glitches and Firefox instability.
7. **No on-screen keyboard story**: trixie lacks `plasma-keyboard`; Qt5 `maliit-keyboard` only. Plasma Mobile (6.3.6) exists but is phone-only and not a fit.
8. Estimated **15-20 days** for a slow nested desktop (inner: 25-40+), against ~8-10 days for LXQt MVP at full speed.

## 14. Sources

- Debian trixie indices: `https://deb.debian.org/debian/dists/trixie/main/binary-arm64/Packages.xz`, `.../binary-all/Packages.xz`, `.../trixie-backports/...`, `.../sid/...` (fetched 2026-12-16; `Release`: Debian 13.8). `packages.debian.org` was not reachable by automated fetch.
- `lxqt-panel` 2.1.4: `CHANGELOG`, `panel/lxqtpanel.cpp` (LayerShellQt use), `panel/lxqtpanelapplication.cpp` (`loadBackend`), `panel/backends/wayland/{wlroots,kwin_wayland}/` (`https://github.com/lxqt/lxqt-panel`).
- `pcmanfm-qt` 2.1.0, `lxqt-runner` 2.1.2, `lxqt-notificationd` 2.1.1, `qterminal` 2.1.0, `lxqt-config` 2.1.1, `lxqt-globalkeys` 2.1.0, `lxqt-powermanagement` 2.1.0, `lxqt-session` 2.1.1 CHANGELOGs; `lxqt-session/src/lxqtmodman.cpp`, `config/{session,lxqt}.conf`, `config/waylandwindowmanagers.conf`; `lxqt-themes` 2.1.0 `themes/`; `lxqt-qtplugin` README.
- `lxqt-wayland-session` README (`https://github.com/lxqt/lxqt-wayland-session`).
- qtwayland v6.8.2: `src/client/{qwaylandintegration,qwaylandshmbackingstore,qwaylanddisplay,qwaylandfractionalscale,qwaylandviewport,qwaylandtextinputv3}.cpp`, `src/plugins/shellintegration/xdg-shell/qwaylandxdgdecorationv1.cpp` (`https://github.com/qt/qtwayland`).
- `layer-shell-qt` Plasma/6.3 `src/CMakeLists.txt` (bundles `wlr-layer-shell-unstable-v1.xml`) (`https://invent.kde.org/plasma/layer-shell-qt`).
- Repo: `README.md`, `BASELINE.md`, `docs/HANDOFF.md`, `docs/PHASE3-SESSION.md`, `docs/PHASE5-PROGRESS.md`, `docs/PHASE6-XWAYLAND.md`, `runtime/session/androkern-session`, `catalog/addons/gui-xfce.conf`, `compositor/src/state.rs`, `compositor/src/textinput.rs`.
- KDE appendix sources (retained findings): KWin `Plasma/6.3` `src/backends/wayland/*`, `src/compositor_wayland.cpp`, plasma-workspace `Plasma/6.3` `shell/*`, libplasma `plasmashellwaylandintegration.cpp`; KDE blog 2025-11-26; `github.com/lfdevs/anland-termux`.

## 15. Open questions for the spike

1. With `XDG_CURRENT_DESKTOP=LXQt:wlroots` but no `zwlr_foreign_toplevel_manager_v1`, does the wlroots backend load and leave an empty taskbar, or fail and fall back to the dummy backend (and does the panel then still start)?
2. Does `lxqt-panel` placed by LayerShellQt (anchor left+bottom+right, exclusive edge/zone, scope `dock`) get the right exclusive zone from `inner.rs` at fractional scale 2.5?
3. Does `pcmanfm-qt --desktop` paint wallpaper and icons on the background layer, and do its context menus and rubber-band selection work with touch-as-pointer?
4. Do `lxqt-runner` and `lxqt-notificationd` (layer `Top/Overlay`) get keyboard focus/placement right, and does a runner shown by `Alt+F2` equivalent exist (an app menu action)?
5. Is text input in Qt fields clean with Gboard (preedit, `delete_surrounding_text`) through our `text-input-v3`?
6. Idle RAM and cold-start numbers versus the estimates in 8.5.
7. Do SNI tray icons from Firefox/Chrome/Discord-style apps show in the tray over our session bus?
