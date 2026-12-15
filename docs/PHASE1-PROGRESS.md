# Phase 1 progress: foundations and update safety

Date: 2026-12-15. Status: **core done and verified; some Phase 1 items remain** (listed below).

## Delivered

- Gradle project (AGP 9.5.3, Kotlin 2.5.0, Compose BOM 2025.12.00, Gradle 9.9.4). App id `dev.androkern` (placeholder decision, see below), minSdk 33, targetSdk 36, arm64 only.
- `installer/` (plain Kotlin/JVM module, no Android dependency, so it is unit-testable on the host):
  - `AtomicFile`: temp file + fsync + atomic rename + directory fsync, temp cleanup.
  - `Journal`: fsynced append-only log of multi-step operations; finds interrupted operations; ignores a line cut off by a crash; compaction.
  - `StateStore`/`AppState`: schema-versioned key/value state, unknown keys preserved, a corrupt file is an error, never a silent reset.
  - `MigrationRunner`: forward-only, idempotent migrations, state backup before migrating (last 10 kept), schema saved after each step, **downgrade refused** (older build never touches newer data), failed migrations are journaled and resumable.
  - `Layout`: layers `runtime/<ver>/` (atomic `current` symlink), `rootfs/`, `home/` (outside the rootfs), `state/`, `tmp/`; the runtime directory is resolved at every launch.
  - `BootGuard`: counts unhealthy starts; 3 in a row enable safe mode; leaving safe mode is an explicit action.
  - `Doctor` + core checks (layers, writable, free space, state schema, runtime, interrupted operations, safe mode); a crashing check becomes FAIL, not a crash.
- `app/`: Compose shell that runs the startup sequence (layout, boot guard, migrations, doctor) and shows the report, a safe-mode screen and a "too new data" screen.

## Verification

- **39 unit tests pass** on the host, including: the writer process killed with SIGKILL six times in a row while rewriting a state file (never a torn file), migrations from older state, downgrade refusal, failed-then-resumed migration, journal truncation, safe-mode entry and exit, doctor on healthy and broken installs.
- **On the Brave Ark (Android 16):** fresh install creates the layers and state (schema 1) and `doctor` reports healthy; reinstalling the APK (`adb install -r`) keeps `home/`, `rootfs/` and the state; state written by a "newer build" (schema 99) is refused with a clear message and the file is left untouched; a corrupt state file is refused and left untouched.

## Bugs found by testing (both fixed)

1. A journal line cut off mid-write could still parse as a valid step with a truncated name. Only newline-terminated lines count now.
2. The `current` symlink was listed as an installed runtime version.
3. (Device only) `ProcessHandle` is a Java 9 API that does not exist on Android; the app crashed at start although all host tests passed. **Rule: `installer/` may only use APIs available on Android 13; always smoke test on the device.** A CI step that runs the module's checks against an Android API surface (lint or an instrumented test) should be added.

## Not done in Phase 1 yet

- **Signing key and release signing**: not created; needs your approval and a backup plan. Debug-signed APKs only.
- **Package id** `dev.androkern` is a placeholder until you confirm; it cannot change once a signed release exists.
- Logging with local-only reports; crash-loop detection is covered but a real health signal (after the guest starts) comes with the sessions in Phase 2.
- CI (build, lint, tests, cargo-ndk, Docker builds), `runtime/<ver>` population, move of the spike builds into the production build with pinned/verified hashes, the Android API compatibility check above.
- Instrumented (on-device) tests; today the device checks were manual.
