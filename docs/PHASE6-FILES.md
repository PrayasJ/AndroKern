# Phase 6: Android file access

Status: implemented and unit tested on the host. Nothing here has been run on a device yet (see "Device checks").

## What the user gets

| Feature | Where | Default |
|---|---|---|
| Shared folder: `~/shared` in Linux is `Android/data/dev.androkern/files/shared` on Android | proot bind | on, no permission needed |
| All files access: `~/Android` in Linux is `/storage/emulated/0` | proot bind, `MANAGE_EXTERNAL_STORAGE` | off, opt-in with an explanation dialog |
| Import files or a folder into `~/Import`, export a file or folder out | Settings > Files, system picker (SAF) | buttons |
| Linux home and the shared folder in Android's Files app and in other apps' pickers | `DocumentsProvider` | on (roots appear once Linux is installed) |
| Links opened in Linux go to Android's browser | `androkern-open` shim + unix socket | off |

## Decisions

### 1. Binding shared storage into the guest

What Android 13 to 17 allows an app without root (targetSdk 36):

- Without any permission the app sees only its own directories: `Android/data/<pkg>/` (external files dir) and its private `files/`. The app uid is the same for the guest processes under proot, so a proot bind of the external files dir works like any directory.
- `READ_MEDIA_*` gives media only (images, video, audio) through MediaStore, not a directory tree a Linux program can walk.
- `MANAGE_EXTERNAL_STORAGE` ("All files access", the user grants it in a system settings page) gives plain file access to `/storage/emulated/0`, except other apps' `Android/data` and `Android/obb` (blocked from Android 11, and the restriction got stricter in 13+). The path is a FUSE view (Android 11+ `fuse`/sdcardfs replacement).
- SAF (document picker) gives per-grant access through content URIs, never paths; it cannot be bound, only copied (that is the import/export below).

So: the safe default is the app-specific shared folder (`~/shared`), and the whole of shared storage is an explicit opt-in (`~/Android`). Both are bound **inside the user's home** (`/home/<user>/shared`, `/home/<user>/Android`) rather than at top-level paths, so the guest has one tree, and `proot -b` mount points are real empty directories in `home/<user>/` that `SharedStorage.prepare` creates. Sources that do not exist (card removed, permission revoked) are left out so the shell still starts. The binds are added in `FilesAccess.prootConfig`, used by terminal sessions and the desktop session; the installer's own proot runs (apt, useradd) have no extra binds.

Why `~/shared` and not Documents/AndroKern: a folder in `Documents/` would need the all-files permission or MediaStore (which does not cover arbitrary files), whereas `Android/data/<pkg>/files` needs nothing. The cost is that Android's Files app cannot browse `Android/data` on Android 11+ (and 13+ blocks it for good), so the documents provider exposes the shared folder as a root ("Shared with Linux"). That gives the browsing back without any permission.

**Tradeoffs of binding Android storage (shown in the explanation dialog and docs):**

| Limit | Effect in Linux |
|---|---|
| FUSE/sdcardfs: slower than the app's own storage | big builds, `git status` on large trees and many small files are slow; keep projects in `~` |
| Case-insensitive, case-preserving | `A.txt` and `a.txt` are the same file; tools that rely on the distinction (some git repos, `node_modules`) break; the transfer planner renames case-only duplicates instead of overwriting |
| No exec bit (mounted `noexec`, modes are fixed) | `chmod` is a no-op or fails; scripts must be run as `bash script.sh`; no binaries |
| No symbolic links, no hard links, no Unix ownership | `ln -s` fails with `EPERM`; `cp -a`, `rsync -a`, `tar` preserving modes print errors (use `cp -r`, `rsync -rt --no-perms`); proot's `--link2symlink` cannot help on FUSE |
| Reserved characters and name limits of the Android side | names with `:` or very long names can be refused or renamed by providers |
| Visible to every Linux program | any program you run (or install) can read and delete those files when All files access is on |
| Not part of the home backup | the binds are proot-virtual; the host `tar` of `home/` only sees empty mount-point directories |

### 2. Import and export (SAF)

`ACTION_OPEN_DOCUMENT` (multiple), `ACTION_OPEN_DOCUMENT_TREE`, `ACTION_CREATE_DOCUMENT` through the Activity Result contracts (no storage permission). Pure planning in `installer/.../files/TransferPlan.kt` (`TransferPlanner`):

- Every name and path segment is sanitised (`SafePath`): last segment only, control characters and NUL dropped, `.`/`..`/empty refused, 255-byte cap keeping the extension. Entries with unsafe paths are skipped and counted (not named).
- Name collisions never overwrite: the top-level name gets ` (1)`, ` (2)` ... (compared case-insensitively), nested names that collide differing only by case are renamed, children follow a renamed parent.
- Symlinks are never copied or followed, in either direction. This matters for export: a link in the home pointing at `/` or at the app's private storage must not be read by the app. `FileScanner` reports links without following; `FileSource` refuses them again at read time.
- Space: total size plus 64 MB reserve against `usableSpace` for import (SAF providers do not report free space, so export only checks the entry limit, 200,000 entries, depth 64).
- Copy engine (`TransferEngine`): writes through `AtomicFile.copyFrom` (temp file in the same directory, fsync, rename, directory fsync, never replaces), stops when a provider sends more than it announced, per-file failures are counted, cancel discards the partial file. Export to SAF cannot be atomic; a failed file is deleted with `DocumentsContract.deleteDocument`.
- Progress with bytes and file counts; the journal records "import"/"export" begin/commit/abort. No file names, paths or URIs go to logs, journal, messages or the doctor.

Opening Android files in Linux: import copies them into `~/Import`; for files that should stay in sync use the shared folder, which is also writable from Android's Files app through the "Shared with Linux" root. There is no direct "open with AndroKern" intent filter yet (see risks).

### 3. DocumentsProvider

`dev.androkern.app.files.GuestDocumentsProvider`, authority `dev.androkern.documents`.

- Roots: `home` (the Linux user's home) and `shared` (the shared folder). Document ids are `<root>:<relative path>`.
- Exported, protected by `android.permission.MANAGE_DOCUMENTS`. Only the system document UI holds that permission, so other apps cannot query or open anything by themselves; they receive a grant for exactly the document or folder the user picks (`grantUriPermissions`). This is the standard permission-safe provider pattern (AOSP `ExternalStorageProvider`).
- Path rules in one pure place (`DocPaths`, with `SafePath.resolveInside`): ids are parsed strictly (unknown root, `..`, absolute, backslash, NUL, depth > 64 are refused); each step that exists is canonicalised and must stay inside the root, so a symlink to `/`, to `rootfs/` or to private app storage is invisible (hidden from listings, `FileNotFoundException` on direct access). Delete and rename act on the directory entry, never on a link's target.
- The home hides top-level `.ssh`, `.gnupg`, `.password-store`, `.aws`, `.kube`, `.docker`, `.netrc`, `.pki`, `.mozilla`, `.androkern`. The rule applies to parse, listing, create and rename. A user who picks the whole home as a tree for some app still hands that app everything else in it; the picker shows the app's name.
- Created names are sanitised and made unique; documents are created, never overwritten without the app opening them in write mode.
- Nothing outside `home/<user>` and the shared folder is reachable: not `rootfs/`, `state/`, other users' homes, the compositor sockets.
- Files created by other apps through the provider are owned by the app uid, same as guest-created files, so ownership matches.

### 4. URL hand-off

Firefox is the guest's default browser; this is only for people who want links to open in Android's browser. Off by default. A setting, not a heuristic.

- Guest side: `runtime/session/androkern-open` (installed by the gui-xfce add-on to `/opt/androkern/bin/`, add-on version 6, package `socat`). When the setting is on, the app creates the symlink `rootfs/usr/local/bin/xdg-open -> /opt/androkern/bin/androkern-open` (it comes before `/usr/bin` in PATH), and with it off the link is removed (never touching a real file the user put there; stays off if the shim is missing, so a removed add-on cannot leave a dangling `xdg-open`). The shim hands only a single plain `http(s)` URL to Android and passes everything else (files, `mailto:`, several arguments) and every failure (app not listening, setting off, refusal) to the real `/usr/bin/xdg-open`, so the setting can never make links stop working. `BROWSER=/opt/androkern/bin/androkern-open` also works for programs that read it.
- Transport: unix socket `/tmp/xdg/androkern-open.sock` (`rootfs/tmp/xdg/` on the host, the same 0700 directory as the Wayland socket). Protocol: one line `OPEN <url>`, reply `OK` or `ERR <reason>`. Client tools in order: `socat`, `nc -U`, `python3`.
- App side (`UrlHandoffServer`, a `LocalSocket` in the filesystem namespace): peer uid must be the app's, request length capped, URL validated by `UrlHandoff.validateUrl` (http/https only; no user info, which blocks `https://bank.com@evil.com`; no whitespace or control characters; ASCII host (punycode) only; max 2048; scheme and `://` required), rate limit one per 2 s. The URL is passed to `ACTION_VIEW` + `CATEGORY_BROWSABLE` unchanged and never logged.
- Android forbids starting activities from the background. With the app in the foreground (the desktop view open) the browser opens directly; otherwise a notification titled "Open link from Linux" shows only the host name and opens the link when tapped. If notifications are off the guest gets `ERR` and the shim falls back to the desktop browser.
- Any guest program can talk to the socket (proot is not a sandbox), so the limits above are the real protection; an http(s) link opening in a sandboxed Android browser is the worst case.

## Security summary

| Risk | Mitigation |
|---|---|
| Path traversal via names from document providers | `SafePath`, skip and count; sink re-checks with `resolveInside` |
| Symlink exfiltration on export or provider access | links never followed or copied; canonical containment check at every step |
| Overwriting user files | plan renames, sink refuses existing targets (`AtomicFile.copyFrom(replace=false)`) |
| Zip-bomb style or lying providers | entry limit, depth limit, per-file size cap from announced size, free-space check |
| Other apps reading Linux files | provider needs `MANAGE_DOCUMENTS`; per-pick grants only; secret directories hidden |
| Guest forging link opens | uid check, scheme allowlist, validation, rate limit, background = notification |
| Data in logs | no names, paths, URIs or URLs are logged; counts only |
| Broad access to phone storage | All files access is opt-in, explained, revocable; doctor shows the state |

## Doctor

`shared-folder` (OK when `~/shared` exists and is writable) and `all-files-access` (OK when granted or off; WARN when the user turned it on but Android revoked it).

## Done

- `installer/.../files/`: `SafePath`, `TransferPlan` (planner), `TransferEngine` (+ file sink, source, scanner), `SharedStorage`, `DocPaths`, `UrlHandoff`, `FilesChecks`; `AtomicFile.copyFrom`.
- `app/.../files/`: `FilesAccess`/`FilesSettings`, `SafTransfer` (SAF tree, document, sinks, controller), `GuestDocumentsProvider`, `UrlHandoffServer`.
- `home/FilesCard.kt` in Settings after Desktop; manifest (provider, `MANAGE_EXTERNAL_STORAGE`).
- Guest: `androkern-open`, add-on file entry and `socat`.
- Tests: `installer/src/test/.../files/FilesTest.kt` (names, traversal, symlinks, planner cases, engine, cancel, lying sources, provider id mapping, URL validation, rootfs toggle, binds, doctor).

## Device checks needed (Brave Ark and OnePlus 13)

1. `~/shared`: create a file in Linux, see it in Files > Shared with Linux; create one from Files, see it in Linux. Android 13, 14, 15, 16 if available.
2. Grant All files access, restart a terminal: `ls ~/Android` shows DCIM, Download; `touch ~/Android/Download/x` works; `ln -s` and `chmod +x` fail as documented; check speed with `time ls -R ~/Android/DCIM | wc -l`. Revoke it: the doctor warns and the shell still starts.
3. Whether proot (`--link2symlink`, `-b` of a FUSE path) handles `/storage/emulated/0` (path canonicalisation of `/storage/emulated/0` vs `/sdcard`, `/storage/self/primary`).
4. Import a folder with 1000 small files and a 1 GB file from Downloads and from a cloud provider (Drive: size may be unknown, provider may stream); cancel mid-way; low-space refusal; check no `.tmp-` files remain.
5. Export a folder and a single file to Downloads and to a cloud provider; confirm symlinks are skipped with the message.
6. Files app: browse Linux home, open a text file with an Android app, edit and save (write mode), rename, delete, create a folder; open a picker in another app (e.g. a mail attachment) and attach a Linux file; check `.ssh` is not listed.
7. URL hand-off: enable, restart a session, `xdg-open https://example.org` with the desktop in the foreground (browser opens), with the app in the background (notification), with notifications off (falls back to Firefox), `xdg-open file.txt` and `xdg-open mailto:x@y` still use the guest; disable and confirm the link is gone.
8. Repair/update of the desktop add-on (version 6 files, `socat`) and the home backup/restore are unaffected by the mount-point directories.

## Risks and open items

- `MANAGE_EXTERNAL_STORAGE` is restricted by Google Play policy; fine for GitHub/F-Droid builds, but a Play flavor would need to drop it (the `fdroid`/`github` flavors in Phase 7b are the place).
- No Android "open with AndroKern"/share target yet (ACTION_SEND/VIEW into `~/Import`); the picker and the provider cover the flows for now.
- SAF export cannot be atomic and providers may rename on conflict; large exports to cloud providers can be slow and the user must keep the app open (no foreground service for transfers yet, they run on a worker thread of the process).
- The provider adds a process start path: the provider can be created without the activity (the document UI binds to it), so the root list depends only on state files; it never starts proot.
- The link listener starts from `MainActivity`; if the process is revived only by a service (no activity), the listener is not up until the activity opens (the shim then falls back to Firefox).
- Shared edits to review at merge: `catalog/addons/gui-xfce.conf` (version bumped 5 to 6, `socat` and one file line added: other branches editing the same lines must renumber), `AndroidManifest.xml` (provider, permission), `MainActivity` (one thread to sync the setting), `Startup` (doctor checks), `Desktop.kt` and `TerminalSessions.kt` (proot config now comes from `FilesAccess`).
