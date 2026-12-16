# Security and licensing review (Phase 7)

Scope: the app as of add-on version 9 (Phase 6 complete), reviewed from source on the host (no device). Items marked
"device" still need a check on hardware. Findings are in the table below; the threat model comes first.

## Threat model

**What AndroKern is.** An Android app that unpacks a Debian rootfs into its private storage and runs it with `proot`, with
a Rust Wayland compositor drawing the guest desktop. It needs no root.

**proot is not a sandbox.** It translates paths with ptrace; it does not separate privileges. Everything in the guest runs
as the app's own Android uid. "Root" in the guest (`-0`) is fake and only changes what `id` prints. So:

- Any program in the guest (including anything the user installs with `apt` or runs from the web) can read and write
  everything the app can: `files/rootfs`, `files/home` (all users), `files/state` (state file, logs, journal), `files/tmp`,
  downloads and the app's external files folder. It can read `/proc/<pid>` of the app's other processes, signal them, and use
  the app's network (the INTERNET permission is the app's, not per program).
- It cannot reach other apps' private data, the Android keystore, or anything Android protects from the app's uid, and it has
  none of the app's Android-only permissions beyond what the app granted: notifications (through the app), and, if the user
  turned on "All files access", the phone's shared storage under `~/Android`.
- The guest is therefore as trusted as the user's willingness to run its software. The app protects the user from
  *outsiders* (other apps, the network, hostile files), not from the guest. Nothing in the app depends on the guest being
  honest: the app treats data coming out of the guest (a link to open, clipboard text, file names) as untrusted input
  (checked below), because the guest can be compromised by a web page or a package.

**Assets.** The user's Linux home (documents, ssh and gpg keys, browser profile), the guest password (sudo), the clipboard,
Android shared storage (only if enabled), the integrity of the app and its update path.

**Attackers considered.** (1) Another app on the phone: exported components, intents, files, sockets. (2) A hostile or
corrupted file the user picks: a backup archive, a document provider's file names. (3) The network: a tampered download,
a redirect. (4) The guest side: a program that connects to the compositor, writes odd requests to the link hand-off
socket, or tries to leave a bind mount. (5) Someone reading a bug report the user shares. Out of scope: a rooted or
physically unlocked device, a malicious Android system, side channels.

**Where user data lives.** Only in the app's private storage `files/` (home in `files/home/<user>`, the rootfs in
`files/rootfs`, state in `files/state`, logs in `files/state/logs`), plus, if enabled, the app's own folder under
`Android/data/dev.androkern/files/shared` and files the user exports or backs up to places the user picks. Android cloud
backup and device-to-device transfer are disabled for the app (`allowBackup=false` and `dataExtractionRules`), so nothing
is uploaded by the system. Uninstalling the app deletes everything in private storage.

**What the app sends over the network.** Only downloads, each of which is a plain HTTPS GET of a pinned file; no telemetry,
analytics, crash reporting, advertising id, or account:

| When | From | What | Integrity |
|---|---|---|---|
| Install | `raw.githubusercontent.com` (debuerreotype Docker artifacts) | Debian rootfs tarball | URL pinned to a commit, SHA-256 and size in `catalog/distros/debian.conf`, verified before use |
| Install, zsh | `github.com` | Oh My Zsh, plugins, Powerlevel10k (git) | pinned 40-hex commit, checked after fetch (`rev-parse HEAD`) |
| Install, p10k fonts | `raw.githubusercontent.com` | MesloLGS NF | commit-pinned URL, SHA-256 per file |
| Desktop add-on | Debian mirrors via the guest's `apt` | packages | apt's signed repository metadata |
| GPU component | `github.com` releases | Mesa package | SHA-256 and size in `catalog/components/gpu-mesa.conf`; the debug-only URL override is ignored in release builds |
| Later (Phase 7b, not built) | GitHub Releases API | update check | see PLAN.md |

The guest itself has the app's network: whatever the user runs there (browser, apt) talks to the internet like any app.
The compositor and the link hand-off are local only. The "Share report" button builds a text on the device and opens
Android's share sheet; nothing is sent unless the user picks a target.

## Surface review

| Area | Result |
|---|---|
| Manifest | Exported: `MainActivity` (launcher; reads only the `open desktop` boolean extra) and `GuestDocumentsProvider` (guarded by `MANAGE_DOCUMENTS`, held only by the system document UI). `SessionService` and `DesktopService` are not exported. No receivers. Locked by `ManifestSecurityTest`. |
| Permissions | `INTERNET` (downloads, guest), `FOREGROUND_SERVICE` + `_SPECIAL_USE` (sessions survive), `POST_NOTIFICATIONS` (service notice, link hand-off), `MANAGE_EXTERNAL_STORAGE` (opt-in, off by default, user grants in Android settings). All needed; the last one is the broadest (F9). Test fails if a permission is added. |
| Debug `--es root` | `MainActivity` only honours it when `FLAG_DEBUGGABLE` is set; release builds have `isDebuggable=false` and the extra is ignored (`DebugRoot`, tested). Only one safe path segment under `files/`. The GPU URL override has the same gate. |
| Cleartext, trust | `usesCleartextTraffic=false` and a network security config with system CAs only; the downloader additionally refuses non-HTTPS URLs and non-HTTPS redirects. |
| FileProvider | None used. Files go out through SAF documents the user picks, or the documents provider. |
| Debuggable | Debug build type only. |
| proot command lines | Arguments are an `argv` list (never a shell string on the Android side). Usernames match `^[a-z_][a-z0-9_-]{0,30}$` and reserved names are refused, so `-b host:guest` cannot be broken by `:`. Environment passed to the session must be `ANDROKERN_*` with a character allow-list. Scripts run via `su -l -c <one argument>`; interpolated values are validated or shell-quoted (`GuestScripts`). Package, plugin and theme names are regex checked, and the catalog parser re-validates every field. |
| Password | Entered in a password field, copied to `chpasswd` on stdin (never argv, never logged), the char array zeroed after use. A `String` copy is made for the stdin write (F8). Never stored; the guest keeps only the hash. |
| Logs and reports | `LogStore` redacts on write; the report redacts again and now also masks URLs, `/home/<name>` and shared-storage paths, e-mail addresses, secret-looking `key=value`, and the account name in the state dump. Clipboard text, URLs and file names are never logged (the link hand-off logs nothing; the notification shows the host only). |
| Backup and restore | See F1 and F2: the archive is scanned by our own reader before extraction; the previous home is kept. |
| Downloads | See the network table. Resumable download goes to `*.part`, SHA-256 (and size) verified, then atomic move; a mismatch deletes the file. |
| Unix sockets | Link hand-off socket: in the private socket dir (mode 0700, app-uid only), checks `SO_PEERCRED` uid equals the app's, one request line capped in length, `http`/`https` only, rate limited, off by default. Wayland sockets: in the same private directory, now mode 0600 as well. The compositor does not authenticate Wayland clients (any process of the app's uid is the guest anyway). |
| Compositor protocols | Exposed: core, xdg-shell, layer-shell, xdg-decoration, seat, data-device, primary-selection, wlr-data-control, viewporter, fractional-scale, presentation-time, text-input. Not exposed: screencopy, export-dmabuf, virtual keyboard/pointer, input-method. So a guest client cannot take screenshots of other windows, but any client can read and set the clipboard through data-control (F11); the Android clipboard is pushed into the guest only while the desktop window has focus and capped at 1 MiB. |
| Unsafe Rust and JNI | `unsafe` is limited to libc calls (`poll`, `eventfd`, `pipe2`), EGL/ANativeWindow/Choreographer FFI and two `JClass::from_raw` on a live global ref, each with a SAFETY note or a narrow scope. Every `extern "system"` JNI entry runs inside `guard()` (`catch_unwind`), so a panic is logged and never unwinds into the JVM (tested); handles go through a table and a stale or zero handle is a no-op; null surfaces and strings are checked; clipboard and IME sizes are capped. |
| Guest data into the app | File names from providers go through `SafePath`/`DocPaths` (no `..`, no absolute paths, symlinks leaving a root are refused, secret top-level directories hidden); URLs through `UrlHandoff`. |

## Findings

Severity is the impact if exploited, given the model above. Status: fixed (with tests), accepted (inherent or by design,
documented), open (should be done, not done here).

| ID | Severity | Finding | Status |
|---|---|---|---|
| F1 | High | Backup restore relied on a `tar -t` listing check; an archive with a symlink entry followed by a file below it, a hard link to an outside path, device nodes or a gzip bomb was not stopped before `tar -x` ran with the app's rights. | Fixed: `TarScan` reads the archive itself (ustar, GNU long names, pax), rejects absolute and `..` paths, writes through archive-made symlinks, outside hard links, device and fifo entries, entry-count and unpacked-size bombs (limit from free space); runs before extraction. Tests: `TarScanTest`, `HomeBackupTest`. |
| F2 | Medium | Restore did not verify a checksum, so a tampered file could be restored although the user had the SHA-256 shown at backup time. | Fixed in the engine: `restore(expectedSha256=...)` verifies before anything is extracted or swapped (tested). Open: a UI field in the restore flow to enter the checksum (BackupCard is shared with other work). |
| F3 | Medium | The shared report and the log could contain URLs, home-directory user names, shared-storage paths and the account name. | Fixed: `Redactor` masks them, account state values are hidden in the report (tested in `LogTest`). |
| F4 | Low | Cleartext traffic and user-installed CAs were allowed by default for the Java stack. | Fixed: `usesCleartextTraffic=false`, network security config (system CAs only). |
| F5 | Low | `dataExtractionRules` missing: Android 12+ device-to-device transfer rules were not stated. | Fixed: both cloud backup and device transfer excluded. |
| F6 | Info | Debug `--es root` extra: confirmed impossible in release builds (`FLAG_DEBUGGABLE` gate, `isDebuggable=false`); logic extracted to `DebugRoot` and tested. | Closed |
| F7 | Low | The downloader checked only the first URL's scheme. | Fixed: the final URL after redirects must be HTTPS. (The SHA-256 pin makes a hostile redirect harmless for content anyway.) |
| F8 | Low | The password is copied into an immutable `String` for the stdin write and lives until GC. | Open: write the bytes directly from the `CharArray` (needs an API change in `CommandRunner`). |
| F9 | Medium | `MANAGE_EXTERNAL_STORAGE` gives the guest the whole shared storage when the user enables it. | Accepted: opt-in, off by default, explained in the UI, revocable, doctor shows the state. Open: leave it out of a Play flavor (Phase 7b flavors). |
| F10 | High (inherent) | proot is not a sandbox: guest programs run as the app's uid and can read all app data and use the network. | Accepted: documented above and to be stated in first-run help. The AVF/VM route would be the mitigation and is out of scope. |
| F11 | Medium | Any Wayland client can read and set the clipboard (wlr-data-control, primary selection with a catch-all filter), so a hostile guest program can read what the user copies. Android's clipboard is pushed in only while the desktop has focus. | Accepted for v1 (guest is trusted, see F10). Open: restrict data-control to a client allow-list (clipboard managers) and show a "clipboard shared with Linux" indicator. |
| F12 | Low | Wayland sockets relied only on the private directory for access control. | Fixed: mode 0600 on both sockets. |
| F13 | Medium | Release signing, update path and release APK reproducibility do not exist yet (APK is debug-signed). | Open: Phase 7 release engineering and 7b. `isMinifyEnabled=false`: fine for an open-source app, revisit with R8 for size. |
| F14 | Low | No certificate pinning for GitHub hosts. | Accepted: content is pinned by SHA-256; pinning would break on a CDN change. |
| F15 | Low | Restore trusts that Android's `tar` (toybox) extracts the scanned entries as we read them. A parser difference (for example exotic pax records) could in theory differ. | Mitigated: extraction goes into a staging directory under `files/`, and our reader rejects anything it does not fully understand. Open: replace the extractor with our own to remove the dependency. |
| F16 | Info | `su -l` and proot behaviour with the app's guest password: sudo inside the guest uses the same password; weak passwords are allowed (hint only). | Accepted: documented in the UI. |
| L1 | Low | `runtime/mesa/patches/0001-*.patch` is adapted from Local Desktop (GPL-3.0-or-later project) and modifies Mesa (MIT); the patched Mesa binary is distributed as MIT with that patch under GPL-3.0-or-later terms. | Open: confirm with the Local Desktop authors (or rewrite the one-file patch) before publishing the Mesa release; the release is deferred until the repository is public anyway. |
| L2 | Low | 140 of 169 own source files have no per-file SPDX header (the policy below covers them). | Accepted; new files carry a header; `REUSE.toml` covers the rest. |

## Licensing

**Project license.** GPL-3.0-or-later. Policy: every new source file starts with `SPDX-License-Identifier: GPL-3.0-or-later`;
files adapted from other projects keep the original copyright line and license next to ours; vendored code
(`third_party/`) keeps its own license text; `REUSE.toml` states the license of everything else, so no file is unlicensed.

**Inventory.** `THIRD_PARTY_NOTICES.md` (repo root) is generated by `scripts/licenses.sh generate` from `cargo metadata`
(all 100+ Rust crates of the compositor), the resolved Gradle runtime classpath (POMs in the Gradle cache) and a curated
table (proot, talloc, Mesa, libxkbcommon, Smithay, Termux libraries, fonts, zsh components, Debian guest). The same data goes
into `app/src/main/assets/open_source_licenses.txt`, shown in Settings > About > Open source licenses. `scripts/licenses.sh
check` (step `licenses` of `scripts/ci.sh`) fails on an unknown license, on a license that is not compatible with
GPL-3.0-or-later (for example GPL-2.0-only, AGPL, SSPL, EPL-1.0, proprietary), on a stale generated file, and on a source
header with an unapproved SPDX id.

**Result.** No incompatible or unknown license among the Rust crates (MIT, Apache-2.0, Unlicense, Zlib, BSD, ISC,
Unicode-3.0, many dual-licensed), the Kotlin/AndroidX/Compose libraries (all Apache-2.0), Termux libraries (Apache-2.0,
compatible with GPL-3.0), the fonts (OFL-1.1; fonts, not linked code) or the shipped native code (proot is GPL-2.0-or-later
and talloc LGPL-3.0-or-later, both combinable into a GPL-3 work). The `GPL-2.0-only` case was checked for specifically and does
not occur. Source offer for proot, talloc and Mesa build scripts: in `THIRD_PARTY_NOTICES.md` and in the app.

**Attribution check.** Tessera, Local Desktop and tawc material is attributed in `runtime/*/NOTICE`, the file headers of
`runtime/proot/build.sh`, `runtime/mesa/Dockerfile`, the Mesa patch and `compositor/src/android/egl.rs`, and the README.
Gaps found: no notice file listed them at the repo root (now in `THIRD_PARTY_NOTICES.md`), and the Mesa patch license question L1.
`pacing.rs` and the buffer path credit ideas, not code; if code was copied from Local Desktop's `frame_clock.rs` or
`hardware_buffer.rs` it needs the same header treatment (not diffed line by line in this review: open item for a human).
Guest components cloned at install (Oh My Zsh etc.) are downloaded by the user's device, not redistributed in the APK.

## Optional apps (Phase 9)

The desktop add-on can install Firefox (Debian), Google Chrome, Visual Studio Code and Cursor (vendor apt repositories) and Zed (release
tarball); details in `docs/PHASE9-APPS.md`. Trust chain: Debian's archive signature for Firefox; for the three vendor repositories apt verifies the
repository signature against the vendor key that is **checked into the app** (`catalog/apps/keys/`, fingerprint pinned and verified when the catalog is read), and
no vendor hook may add a second source or key (debconf answers and `/etc/default/google-chrome` are set before the install); for Zed the URL, size and
SHA-256 are pinned. Nothing depends on TLS alone. Residual risks: a vendor key rotation needs an app update (apt fails closed with NO_PUBKEY);
a vendor package runs its maintainer scripts as the guest's fake root (inside the app's sandbox, as every package); Chromium-based apps run with
`--no-sandbox` because proot has no user namespaces, so web content in Chrome (and extensions in VS Code/Cursor) is not isolated from the guest user, the
same stance as Firefox's content sandbox switch-off. Licensing: Chrome, VS Code and Cursor are proprietary and are downloaded on request, never shipped;
they are not in `THIRD_PARTY_NOTICES.md` (the generator rejects proprietary licenses): owner decision, see `PHASE9-APPS.md`.

## Tests added

`TarScanTest` (symlink-then-write, hard links, device nodes, bombs, truncated, long names), `HomeBackupTest` (expected
checksum, symlink escape through real `tar` output), `LogTest` (report redaction), `DebugRootTest`, `ManifestSecurityTest`,
`LicenseDataTest`, `scripts/licenses_test.py` (license policy). Rust: the JNI `guard` tests already existed.
