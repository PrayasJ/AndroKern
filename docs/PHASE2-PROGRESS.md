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

## Not done yet

- **Terminal engine decision and implementation.** Termux `terminal-emulator`/`terminal-view` are Apache-2.0 (the rest of termux-app is GPLv3-only), compatible with a GPL-3.0 project, and are the leading candidate; a Rust PTY layer is the alternative. Not decided.
- PTY handling, session manager and foreground service, first-run UI, extra-keys row, IME-inset resize, GUI add-on installer stage, backup/restore, doctor/tune, phantom-process guidance.
- **proot file-syscall overhead investigation** (S4 measured 13-22x on syscall-heavy work).
- Anything on a device: instrumented tests, a real install, real apt/zsh/git inside proot.

## Known risks

- `useradd`, `chpasswd`, `su -l` and `git fetch` of pinned commits under proot are assumed to work; they are exercised only with stubs so far.
- The Debian URL is a third-party raw GitHub path; it is pinned by commit and hash, so a change breaks the install loudly rather than silently.
