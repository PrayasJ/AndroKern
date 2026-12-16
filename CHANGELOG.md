# Changelog

All notable changes per release. The release workflow publishes the section of the tagged version as the release notes and
as the changelog in the update manifest, so write it for users. Format: `## [X.Y.Z] - YYYY-MM-DD`, newest first.

An optional line `<!-- min-from: N -->` inside a version's section (N is a version code) sets the lowest installed version
that may update directly to that release; see docs/RELEASING.md.

## [Unreleased]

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
