# Changelog

All notable changes per release. The release workflow publishes the section of the tagged version as the release notes and
as the changelog in the update manifest, so write it for users. Format: `## [X.Y.Z] - YYYY-MM-DD`, newest first.

An optional line `<!-- min-from: N -->` inside a version's section (N is a version code) sets the lowest installed version
that may update directly to that release; see docs/RELEASING.md.

## [Unreleased]

## [0.1.3] - 2026-12-17

SSH and sudo fixes for the Debian terminal.

- The Debian base now installs the OpenSSH client, so `ssh` is available in the terminal.
- The Linux account is added to the sudo group and to sudoers. An account that already existed is repaired the same way, leftover account lock files are cleared, and `sudo` accepts the password chosen at setup. An existing install is repaired on the next start. Your home folder is kept.

## [0.1.2] - 2026-12-16

Look Studio: restyle the desktop option by option, with downloads only when you pick a look.

- After the desktop is installed, Settings and a one-time offer after desktop setup open Look Studio. Mix light or dark, accent colour, widget theme, icons, cursor, fonts, panel layout, window title bars, wallpaper and terminal colours, and see each change on the real desktop.
- Everything except the AndroKern default is downloaded only when you pick it. The size is shown first, and download leftovers are removed afterwards. Options you only tried are removed on Done unless you keep them. Skip leaves today's desktop unchanged.
- Desktop add-on v14 adds the Look Studio guest script and the packages it needs (theme compiler, settings tools, default fonts, whisker menu). The desktop alone is now about 650 MB. An existing desktop is not restyled until you finish or skip Look Studio. Repair of an existing desktop offers this add-on update.
- Not tried on a device yet: applying a Look Studio option on the real desktop under our compositor. See `docs/LOOK-STUDIO-SPEC.md`.

## [0.1.1] - 2026-12-16

Desktop input fixes, a new default desktop mode, a choice of browser and code editor, and a redesigned setup, Home and Settings.

- The inner window manager is now the default desktop mode (working clipboard in both directions, touch-friendly windows, faster at high scales). Nested labwc is still there: put `nested` in `files/androkern-wm`.
- Desktop add-on: choose your own web browser (none, Firefox, Google Chrome or both) and code editor (none, Visual Studio Code, Zed or Cursor) when you set up the desktop, and add or remove them later in the Desktop card. The desktop alone is now about 600 MB and each app adds its own size. Existing desktops keep Firefox and nothing else is installed. Chrome, VS Code and Cursor come from the vendors' signed arm64 apt repositories (keys checked into the app), Zed from its checksum-pinned release. Removing an app leaves your profiles, settings and projects in your home folder.
- Keys typed over adb or from a hardware keyboard now reach the desktop without tapping it first, a mouse no longer shows a second cursor, and words typed with swipe typing or accepted from suggestions now arrive.
- Touch: palm touches are ignored, buttons no longer stay held after a missed lift, and the stylus barrel button gives a right click.
- Clipboard: X11 apps (XFCE and others) now share the clipboard with Android and Wayland apps in the default mode; primary selection works between apps; copying the same text twice is no longer dropped.
- Firefox: finger scrolling no longer jumps in whole notches and follows the finger 1:1.
- Rounded display corners are padded, the desktop menu is a thin handle on the right edge with a gestures help, window title bars are bigger and touch-friendlier, notifications are readable, and the dock reserves its own strip so maximized windows stop above it.
- A new Welcome step in setup (notifications, battery, storage), a redesigned account form and install progress with the time left, a one-time offer to run the Powerlevel10k setup in zsh, and clearer failure screens (not enough space, no network, safe mode, data from a newer version).
- Home, Sessions and Settings follow the new design: storage layers, session previews, a Settings list with pages, a portrait-tablet layout, and a fuller About page.
- Backup, move to another device, update and keep-running screens follow the new design, with progress in bytes, cancel, clearer errors and a last-backup note.
- The logo loader now has all four loops (draw, pulse, fill, chase) and the four states (progress, done, failed, paused), each used where the design calls for it, and everything stops under reduced motion.
- Not tried on a device yet: the new browser and editor installs, the redesigned screens and the new loaders. See the checklists in `docs/`.

## [0.1.0] - 2026-12-16

First public release.

- Debian 13 (arm64) on Android without root, through proot: install, terminal with tabs and a hardware keyboard, zsh or bash.
- Optional desktop add-on: XFCE in a GPU-accelerated Rust Wayland compositor (Turnip + Zink on Adreno, downloaded from the
  `gpu-mesa-26.2.8` release), with sound, shared folders, link hand-off and Firefox.
- Doctor checks, backups, safe mode and a bug report that redacts secrets.
- Update check and install from GitHub releases (Settings > Updates), verified by checksum and the app's own signing key.
- The Home health pill no longer shows a false warning after the desktop is stopped.
- Known limits: desktop touch gestures and the soft keyboard are still being worked on; the clipboard is not shared with the
  default desktop mode; the inner window manager is experimental (`files/androkern-wm`).
