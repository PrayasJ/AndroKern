# Phase 2 progress: runtime, installer and terminal session

Status: **headless slice done and unit-tested (79 installer tests). Nothing here has run on a device yet**
(the tablet is in use; device verification is queued).

## Done (host-tested)

| Area | Code | Notes |
|---|---|---|
| Catalog | `catalog/`, `installer/.../catalog/Catalog.kt` | Data-driven: `distros/debian.conf`, `addons/gui-xfce.conf`, `shells/{zsh,bash}.conf`, `fonts.conf`. Strict validation: https only, lowercase 64-hex sha256, 40-hex git commits (no branches), relative destinations, valid package/plugin/id names. A test parses the real shipped files. |
| Downloader | `net/Downloader.kt` | HTTP Range resume, `.part` file, sha256 + size verified before an atomic rename, Range-ignoring servers restart cleanly, retry with backoff on 5xx/429/IO, no retry on 4xx, https enforced, cancel keeps the partial file. Tested against a local HTTP server (12 tests). |
| Proot launcher | `guest/Proot.kt` | Pure argv/env builders: `asRoot`, `asUser`, `loginShell`, `extract`. Native lib dir is passed in on every call (never stored). `env -i` scrubbed environment; home bound from outside the rootfs. |
| Account + shell | `guest/Accounts.kt`, `GuestScripts.kt` | Username/password validation; password only on stdin to `chpasswd`; zsh setup (Oh My Zsh, plugins incl. fzf and z, Powerlevel10k) with every component pinned to a commit and verified after fetch; `.zshrc` never overwritten unless asked, then backed up first. Generated scripts pass `bash -n` and run against stubbed tools in tests. |
| Installer | `InstallRunner.kt` | Journaled stages (preflight, download, extract, configure, packages, account, shell, finalize), each recorded in state and skipped on resume. Free-space check, cancel, atomic rootfs swap, password wiped from memory, `home/` untouched. |

## Pinned sources (all verified on 2026-12-15)

- Debian rootfs: official debuerreotype artifact at commit `657d5664…` (`trixie` slim arm64, 30,198,034 bytes, sha256 `48fb0092…`, equal to the layer digest in Debian's own OCI layout and to the file used in the spikes). Hosting our own copy on GitHub Releases is still planned so we do not depend on a raw.githubusercontent URL.
- Oh My Zsh `4f609c7c`, zsh-autosuggestions `v0.7.1`, zsh-syntax-highlighting `0.8.0`, zsh-completions `0.35.0`, powerlevel10k `v1.20.0` (all commit-pinned in `catalog/shells/zsh.conf`).
- MesloLGS NF (Apache-2.0) from romkatv/powerlevel10k-media at a pinned commit, per-file sha256.

## Terminal and sessions (done, verified on the Brave Ark)

- **Engine:** Termux's Apache-2.0 `terminal-emulator` and `terminal-view` (v0.118.3) are vendored in `third_party/termux/` (see its README for provenance and the one local change, `setReportsTextEditor`). `libtermux.so` (the PTY helper) is built by `scripts/stage-native.sh`. The 145 upstream emulator tests run in CI.
- **App glue** (`app/.../terminal/`): `TerminalSessions` (login command via proot), `Clients` (clipboard, pinch-to-zoom, sticky modifiers), `ExtraKeys` (ESC/TAB/CTRL/ALT/arrows/symbols, long-press locks modifiers, keyboard toggle), `TerminalScreen` (Compose host, PTY resizes with the keyboard inset), `SessionRegistry` + `SessionService` (tabs live in the process, a foreground service with a "Close all" notification action keeps them alive in the background and stops itself with the last tab), `TabBar`.
- **Hardware keyboard:** while one is attached the view reports "not a text editor", so Gboard's floating keyboard pill is not offered; the keyboard key in the extra-keys row brings the soft keyboard back.
- **Close** is a hang-up (SIGHUP), then SIGKILL after a grace period.
- **Device tests** (15 pass): PTY output/exit/resize/input, a real proot login shell as the installed user, tabs + service lifecycle, plus the Phase 1 suite and the opt-in full install.
- **First-run setup UI** (`app/.../setup/`): username, password + repeat (validated with the installer's rules), zsh/bash choice, then a stage-by-stage progress screen with cancel and retry; shown whenever no account exists. Verified on the tablet by driving the real UI: a zsh install (Debian download, unpack, packages, account, Oh My Zsh + plugins + Powerlevel10k + Meslo fonts) completed in about a minute and the terminal opened a real zsh session that started the p10k wizard.
- **Desktop add-on step** (`AddonRunner`, `AddonController`, `AddonCard`): one apt transaction for the catalog package list after a space check; state recorded only on success. Removal snapshots the manually-installed packages before install, then on removal marks the add-on's packages auto and runs `apt-get autoremove --purge`, never purging by name (a first version did, and apt correctly refused because core libraries such as `libzstd1` depend on some of them). Verified on the tablet through the UI: fresh bash base 261 MB, with the desktop 763 MB (so the add-on is about 500 MB; the catalog estimate is now 600), after removal exactly 261 MB again, a marker file in `home/` untouched. The desktop view itself needs the compositor (Phase 3).
- **Backup engine** (`HomeBackup`): `tar.gz` of `home/` streamed to a document; restore copies the archive aside, rejects absolute and `..` paths, verifies gzip integrity, extracts into a staging directory and swaps it in, keeping the previous home as `home.before-restore`. 5 host tests (round trip incl. symlinks and empty dirs, corrupt archive, not-an-archive, path traversal, previous-home cleanup) and 2 device tests against the real toybox `tar`. UI (`BackupCard`): system file picker for backup and restore, the SHA-256 is shown after a backup (checked equal to `sha256sum` of the saved file on the tablet), restore is blocked while terminals are open and asks for confirmation, and the kept previous home can be deleted. The restore picker path is covered by the engine tests but was not driven through the UI.
- **Open issue:** the terminal view is not composited until the IME has been shown once (text is in the emulator and `onDraw` runs, but the screen stays black). `TerminalScreen` does one short show/hide of the IME as a workaround. Root cause not found.

## Added since

- "Keep Linux running" card in Settings: live notification and battery status with links to the system screens, and the phantom-process-limit explanation with a copyable adb command.
- New accounts' homes are filled from `/etc/skel` on the host (the home is a bind mount, so `useradd` inside the guest cannot do it); an existing home is never touched.

## Not done yet

- doctor `tune` command.
- Verify the phantom-process fix command and the Developer-options toggle wording on the tablet (the Settings card shows them; only notification and battery status were checked on device).
- Setup failure and retry path and the restore picker path have not been driven through the UI on device.
- **proot file-syscall overhead investigation** (S4 measured 13-22x on syscall-heavy work).
- Not yet run on the OnePlus 13 (deliberately: tablet first).

## Known risks

- `useradd`, `chpasswd`, `su -l` and `git fetch` of pinned commits under proot are assumed to work; they are exercised only with stubs so far.
- The Debian URL is a third-party raw GitHub path; it is pinned by commit and hash, so a change breaks the install loudly rather than silently.
