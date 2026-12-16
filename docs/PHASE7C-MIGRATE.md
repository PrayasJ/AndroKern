# Phase 7c: Move to another device (host-side status)

Local device-to-device transfer. Built and tested on the host only; nothing here has run on a device or between two devices yet (see "Device checks needed").

## Where the code is

| Part | Location |
|---|---|
| Engine (pure, tested) | `installer/src/main/kotlin/dev/androkern/installer/migrate/` |
| Shared staging-then-swap | `installer/.../StagedSwap.kt`, used by `HomeBackup.restore` and by the receiver |
| Wordlist (256 words) | `installer/src/main/resources/dev/androkern/installer/migrate/words.txt` |
| NSD discovery, QR, controller, service, screens | `app/src/main/kotlin/dev/androkern/app/migrate/` |
| Entry points | `MigrateCard` in Settings (`SettingsTab.kt`, one line) and in the Backups tab (`HomeShell.kt`) |
| Tests | `installer/src/test/.../migrate/` (unit and two-instance integration), `app/src/test/.../migrate/` |

## Protocol

Frames are `type u8` plus fields (`Wire.kt`); over TCP each frame has a `u32` length prefix. The transport is an abstraction (`Channel`): an in-memory `Loopback` for tests and `TlsTransport` (TLS 1.3/1.2 over TCP) for real use.

1. Sender listens; receiver connects. Sender sends `Challenge(protocol version, nonce)`.
2. Receiver sends `Auth(mode, nonce, proof, device info)`. `proof = HMAC(secret, "AK-pair-R", serverNonce, clientNonce, serverCertFingerprint)`. `secret` is the QR nonce (QR mode) or the 6-digit code (code mode).
3. Sender checks the proof in constant time against the pairing session (expiry about 2 minutes, 3 wrong attempts lock the session for good, a code works once). It answers `AuthOk(proof back, device info)` or `Reject(code)`. The receiver verifies the sender's proof, so authentication is mutual.
4. Both sides run `Compat.decide` (protocol version equal; receiver schema >= sender schema; rootfs only on the same CPU architecture; Debian version differences only produce a note).
5. Session key `= HKDF(secret, nonces, "AK-session-key|fingerprint")`. Both screens show verification words derived from it (3 words with a pinned certificate, 4 for a typed code). Each user confirms; nothing proceeds until both `Confirmed` messages are exchanged.
6. The sender's user picks the selection; the sender builds a deterministic plan and sends `Plan(sizes, listing digest, selection, chunk size)`.
7. Receiver checks free space (`stream + payload + 5% + 64 MB`, minus a partial it already has) and refuses before anything starts if short. Its user then explicitly accepts. `Accept(resumeFrom)`.
8. Sender streams `Chunk(offset, data, tag)` with `tag = HMAC(sessionKey, offset, data)`, window of 8 unacknowledged chunks, `Ack` per chunk. Pause/resume from either side, cancel (`Abort`) from either side. Then `End(total, SHA-256, tag)`.
9. Receiver verifies size, tag and the SHA-256 of the whole staged stream, extracts into a staging tree with every path checked, then swaps all targets at once (`StagedSwap.swapAll`), keeping `home.before-restore`, `rootfs.before-restore`. A failure at any step rolls the swaps back. `Done` goes to the sender.

### Archive format ("AKM1")
Magic, then entries `type, path, mode, mtime` plus file size and data or symlink target. No uid/gid (the extracting app owns everything it writes: "re-owned by the new app's id"), no hard links (read as copies), no sockets/fifos/devices (skipped). The stream length is known from the plan, so resume can seek by offset. Extraction rejects absolute paths, `..`, unknown top-level roots, writing through a symlink, duplicate entries, and truncated streams. Symlinks are created as text and never followed.

### Selection
Home (per-folder excludes), dotfiles only, installed system (same arch) or package list only (read from dpkg files), desktop add-on settings, app settings. Sensitive items (SSH, GPG, browser profiles, saved passwords/tokens) are listed separately, are off by default and are excluded from the home even when the home is selected. Choosing only dotfiles or sensitive items merges into a copy of the current home instead of replacing it.
Imported settings and the package list land in `state/migration-import/`; `MigrateController.applyImportedSettings` applies the theme, desktop scale and audio settings. Reinstalling from the package list is left to the user (a terminal command) for now.

### Resume
- Dropped connection, both apps alive: the receiver reconnects with `Resume(sessionId, proof, offset, plan digest)`; the sender re-reads the stream from the start only to hash the skipped part, and sends from the offset. A changed file listing rejects the resume (`PLAN_CHANGED`) rather than mixing two states.
- Either app killed: the partial stream stays in `migrate-incoming/` on the receiver. A new pairing with the same plan continues from the last whole chunk (one chunk is re-sent as a safety margin). The sender keeps no on-disk state.

## Security analysis

Threat: someone else on the Wi-Fi, or on the same network segment as a router that relays traffic.

- Passive listener: TLS with a per-session self-signed EC P-256 certificate (`SessionCert`: a small DER writer plus platform `KeyPairGenerator`/`Signature`, no BouncyCastle). Keys live in memory, one session.
- Active attacker, QR path: the QR code carries the certificate fingerprint and a 128-bit nonce. The client pins the fingerprint (TLS trust manager) and the proofs are keyed with the nonce and bound to the fingerprint. Without seeing the QR code an attacker cannot join or relay.
- Active attacker, typed-code path: **PAKE decision.** No small audited JVM SPAKE2 implementation with a GPL-compatible licence was available as a dependency, and writing our own is not acceptable. So SPAKE2 is NOT implemented. Instead the typed path uses unpinned TLS (the fingerprint is learned during the handshake) plus the proofs bound to that fingerprint, so a relay that terminates TLS on both legs makes the proofs fail (tested: `aManInTheMiddleWithAnotherCertificate...`) unless the attacker already knows the code. The remaining weakness is the 6-digit space: an attacker who relays and records the receiver's proof can brute-force the code offline and then continue as a man in the middle. Mitigations in place: single-use code, 2-minute expiry, lockout after 3 wrong tries on the real sender, 4 verification words (32 bits) that both users must compare and that differ on the two legs of a relay (a relay would need to grind certificates to match 32 bits within the window), and the explicit confirm gate on both devices. Recommended follow-up: add SPAKE2 (P-256) from a reviewed implementation and drop the offline-brute-force caveat; camera scanning makes the QR path the default, which has no such caveat.
- Integrity: per-chunk HMAC with the session key, overall SHA-256, and TLS. A modified chunk is rejected, the receiver removes its staging and nothing changes on the device (tested).
- Sender is strictly read-only: the sender classes have no write path to the data (only `File.listFiles`, `FileInputStream`, `readSymbolicLink`); tests compare a hash of both trees (names, mtimes, contents) before and after, including on cancel and failure.
- Account password: never sent as such. The shadow hash lives in the rootfs and travels only when the user picks "installed system".
- Nothing goes through the internet or any server; no telemetry. mDNS announces only the device name and port.
- Residual risks: a user who confirms words without looking; a malicious but authorized sender can still send unwanted files into the chosen roots (it cannot escape them: the extractor is tested against traversal and symlink tricks); denial of service by connecting repeatedly (each wrong attempt counts and locks the session).

## What is done (host-side)

- Engine, wire format, pairing, TLS transport class, QR payload, verification words, compatibility rules, selection/plan/estimate/inventory, archive writer and extractor, resume, pause, cancel, receiver staging and atomic multi-target swap with rollback, shared with `HomeBackup`.
- Integration tests with two in-process instances: full migration, package list, dotfiles merge, QR pairing, pinned-certificate mismatch, relay (different certificates), wrong code, lockout, expired code, code reuse, version mismatch, architecture mismatch, both-confirm gate, deny words, out of space, tampered chunk, wrong overall checksum, cancel on either side, pause, swap failure rollback, resume after drops at random points (both directions), resume after app restart with new pairing, and the full protocol over real localhost TLS.
- App: NSD wrapper with a pure model (fake-tested), QR generation (zxing core 3.5.3, Apache-2.0, round-trip decode tested), `QrScanner` interface with `NoScanner`, controller, foreground service (Wi-Fi lock, wake lock, `dataSync` type), screens for every step, cards in Settings and Backups.

## Not done / decided

- QR **scanning** (CameraX plus ML Kit or zxing decoding) is out of scope: manual entry (address from the discovery list or typed, plus the 6-digit code) is the working path; `QrScanner` is the plug-in point. Camera permission is not declared.
- Wi-Fi Direct and hotspot fallback: documented only. A hotspot works with the typed `address:port`; Wi-Fi Direct needs `NEARBY_WIFI_DEVICES` and a separate connection layer.
- SPAKE2: see the security analysis.
- Design boards for tablet layouts: the flow is single-column and capped at 560 dp; a two-column tablet layout is not done.
- Guidance screen for calls, battery saver and Wi-Fi sleep policy: only the short notes in the flow.
- Applying the package list on the receiver is manual.

## Device checks needed (Brave Ark and OnePlus 13)

1. TLS handshake between two real devices, including Android's conscrypt accepting the hand-built certificate (host JVM does).
2. NSD announce/discover on the same Wi-Fi; behavior on a router with client isolation; typed `address:port` on a hotspot.
3. Foreground service start from the Activity on Android 14+, notification permission, `dataSync` type; transfer surviving screen off for 10+ minutes; Wi-Fi lock effect on speed and battery.
4. Real home and rootfs sizes: throughput, extraction time, free-space estimate versus reality, `usableSpace` on app storage.
5. Symlinks, executable bits and `rename` of large directories on the app's storage; rootfs files that are read-only or have odd names; proot-specific special files.
6. Kill either app mid-transfer and resume with a new pairing; airplane-mode toggle mid-transfer.
7. Both-confirm UX on the real screens with 3 and 4 words, phone and tablet, light and dark; the dialog hosting the flow when rotating.
8. Android's guest-process state: the guest must be closed (no open terminals) during swap; the UI only asks, it does not enforce yet.

## Risks

- Unverified on device (all of the above). The 6-digit typed path has the offline-guessing caveat described above.
- The receiver needs about twice the payload in free space (stream file plus extracted tree).
- A file changed while the sender reads it is cut or zero-padded to its planned size (stream stays valid, content of that file may be inconsistent); users are asked to close terminals first.
- `FOREGROUND_SERVICE_DATA_SYNC` services have a time limit on Android 15 (about 6 hours); the wake lock has a 4-hour safety timeout.
- New dependency: `com.google.zxing:core:3.5.3` (Apache-2.0). The licence audit should list it.
