# Phase 7b: auto-update via GitHub Releases (host-side implementation)

Status: implemented and unit tested on the host. Not tested on a device. No release, tag, key or network call exists.

## Design

Pure, tested core in `installer/.../update/` (no Android dependency, fake HTTP and clock in tests); thin Android glue in
`app/src/github/`.

| piece | file | role |
| --- | --- | --- |
| JSON | `Json.kt` | strict, bounded parser (org.json is a stub in host tests) |
| manifest | `Manifest.kt` | `androkern-update.json` model, strict validation, fingerprint normalization |
| GitHub API | `GitHubReleases.kt` | parse `releases/latest` and the list, channel filter, asset pick, trusted-URL rule, `UpdateHttp` boundary, ETag cache, 403/429 rate-limit handling |
| policy | `Policy.kt` | version rules (downgrade, min-from), check scheduler (interval, off/notify/auto, rate-limit block, failure backoff, metered rule) |
| signer | `ApkVerifier.kt` | APK signer set must equal the installed app's signer set, manifest pin must match, package and version must match |
| state | `UpdateState.kt` | pure state machine: idle, checking, up to date, available, downloading, verifying, ready, installing, failed(reason); nothing downloads or installs while busy |
| engine | `UpdateEngine.kt` | check, resumable verified download (reuses `Downloader`: sha256, size, Range), low-storage check, re-verify before install, cleanup |
| storage | `UpdatePrefs.kt` | settings and bookkeeping in `state/update.properties` (own file: no race with the main state writer); ETag cache files in `state/update-cache/` |

App side (github flavor only): `PackageInstallerUpdater` (session, `USER_ACTION_NOT_REQUIRED`, mutable `PendingIntent`,
`canRequestPackageInstalls` and the "install unknown apps" settings intent, APK/installed signer extraction through
`PackageManager.GET_SIGNING_CERTIFICATES`), `UpdateStatusReceiver` (not exported), `UpdateController` (Compose state, one worker at a
time), `home/UpdatesCard.kt` (Settings, after Files; shows installed version, source, last checked, changelog, channel, mode,
metered switch, check now, and the disclosure that the only request is the GitHub release query).

Trust model: the manifest supplies hash, size and version policy; the signer that counts is the installed app's. A hostile or
broken release cannot switch the key (rejected: wrong cert), cannot downgrade (rejected at check and at verification), and a
corrupt manifest is ignored. Download URLs must be https on github.com or githubusercontent.com. Android re-checks the signature on install.

Busy rule: the journal is the source of truth. Install, backup and migrations journal their work, so any incomplete journal
operation disables download and install (also a crashed one, until resumed: deliberately conservative).

## Build flavors

`github` (updater, `REQUEST_INSTALL_PACKAGES`, receiver, `UpdatesCard`) and `fdroid` (empty `UpdatesCard` stub, no permission, no
receiver). Same applicationId. The pure core sits in the shared `installer` library, so the fdroid APK contains those classes unreferenced
(no minify); they do no I/O unless called. `scripts/ci.sh app` fails if the fdroid manifest has the permission or receiver.
Gradle aliases keep the old names working: `installDebug` (installs github debug), `testDebugUnitTest`, `lintDebug`,
`assembleDebugAndroidTest`; `assembleDebug` builds both flavors. Output paths are now `app/build/outputs/apk/<flavor>/debug/app-<flavor>-debug.apk`.

## Release engineering (prepared)

`.github/workflows/release.yml` (tag push or manual, fails early without secrets), `scripts/release-manifest.sh`, `CHANGELOG.md`,
`docs/RELEASING.md` (version scheme, tags, key backup checklist). Placeholders: signing key, final package id, repository.

## Tests (host)

`installer/src/test/.../update/`: manifest corruption (14 variants), JSON limits, GitHub parsing (latest, list, drafts,
pre-releases, untrusted URLs), ETag 304 reuse, rate limit (reset header, Retry-After, secondary limit, bounded wait, no request while
blocked, resumes after reset), version policy (downgrade, min-from, wrong app), scheduler (interval, off, manual, clock set back,
backoff, offline, metered), signer comparison (wrong cert, extra signer, manifest pin mismatch), state machine (busy), and the engine end to
end with a fake `HttpURLConnection` into the real `Downloader`: happy path, bad hash (file deleted), wrong cert (deleted), APK version
mismatch, downgrade, intermediate-release requirement, interrupted download resumed with `Range` and no re-fetched bytes, corrupt
manifest, offline, low storage, busy gating, missing unknown-apps grant, file tampered after verification, metered auto-download.

## Device checks needed (Brave Ark, OnePlus 13)

1. Debug build with `-Pandrokern.updateRepo=` pointing at a private test repo; release build signed with a throwaway test key, update from build N to N+1: check, download, verify, install, data intact, migrations run, doctor OK.
2. Unknown-apps flow: first install attempt opens Android's grant screen, returns, install proceeds.
3. Whether `USER_ACTION_NOT_REQUIRED` suppresses the confirm screen (needs the app to be the installer of record; likely a one-tap confirm on first update, maybe none after). The receiver launches the confirm intent for STATUS_PENDING_USER_ACTION; confirm it works when the app was just in front, and what happens if the screen is off.
4. A release with wrong hash and one signed by another key: rejected with a readable message; nothing installed.
5. Interrupt the download (airplane mode mid-way), resume; low-storage refusal; offline; rate limit message (hard to trigger: use a repeated manual check behind a limit-simulating proxy).
6. Process is killed by the update itself: after restart the card is idle, no stale `.apk` (cleanup runs at controller creation).
7. fdroid APK installs and shows no Updates card; `aapt dump permissions` has no REQUEST_INSTALL_PACKAGES.

## Risks and open items

- Automatic checks run when the app starts the Settings tab (card composition) only; there is no WorkManager/background schedule yet, so "notify" is visible only in Settings. A home-screen banner or a notification is the next step.
- Update-safety integration is partial: the busy gate exists, but "prompt for backup before a migrating update" and "stop sessions gracefully before applying" are not wired (UI hooks needed in the shared home code; owned by the update-safety work).
- After the update, migration, doctor and rollback rely on the existing startup path; not exercised with a real update.
- The signing lineage (key rotation) is not supported: signer sets must be equal. Revisit before any rotation.
- `PendingIntent` is mutable (required for the confirm intent); the receiver is not exported and the intent is explicit.
- The installer library carries unused updater classes in the fdroid flavor.
- Manifest is not separately signed (PLAN lists it as optional); trust rests on the pinned signer and the APK signature.
- The GitHub unauthenticated limit is per IP; shared networks may be limited. Conditional requests (ETag) with a 304 do not count against it.
- Placeholders: applicationId, signing key, repository. The workflow cannot succeed until secrets exist.
