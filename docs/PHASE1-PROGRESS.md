# Phase 1 progress: foundations and update safety

Date: 2026-12-15. Status: **all Phase 1 items done except the signing key and package id (deferred by decision) and a pending on-device run of the new tests and the rebuilt Mesa package.**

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

- **39 unit tests pass** on the host (the first version of this document said 39 when there were 32; the log tests added 7), including: the writer process killed with SIGKILL six times in a row while rewriting a state file (never a torn file), migrations from older state, downgrade refusal, failed-then-resumed migration, journal truncation, safe-mode entry and exit, doctor on healthy and broken installs.
- **On the Brave Ark (Android 16):** fresh install creates the layers and state (schema 1) and `doctor` reports healthy; reinstalling the APK (`adb install -r`) keeps `home/`, `rootfs/` and the state; state written by a "newer build" (schema 99) is refused with a clear message and the file is left untouched; a corrupt state file is refused and left untouched.

## Bugs found by testing (both fixed)

1. A journal line cut off mid-write could still parse as a valid step with a truncated name. Only newline-terminated lines count now.
2. The `current` symlink was listed as an installed runtime version.
3. (Device only) `ProcessHandle` is a Java 9 API that does not exist on Android; the app crashed at start although all host tests passed. **Rule: `installer/` may only use APIs available on Android 13; always smoke test on the device.** A CI step that runs the module's checks against an Android API surface (lint or an instrumented test) should be added.

## Added after the first Phase 1 commit

- **Android API surface enforced at compile time.** `installer` is now an Android library module (minSdk 33) compiled with Kotlin `-no-jdk`, so only android.jar's API resolves. Verified: reintroducing `ProcessHandle` fails the build (`Unresolved reference`).
- **Local-only logging and reports.** `LogStore` (size-rotated files in `state/logs`, secrets and e-mail addresses redacted before they are written), `BugReport` (environment, doctor report, state, log tail; redacted), and a "Share report" button that opens the share sheet. Nothing is sent automatically. 7 unit tests.
- **Rust workspace.** Root `Cargo.toml` workspace (spikes excluded) with the production `compositor/` crate (`androkern_compositor`): skeleton that loads in the app and reports its version; fmt, clippy (`-D warnings`) and tests pass. The Smithay compositor from the spikes moves in during Phase 3.
- **Native staging.** `scripts/stage-native.sh` builds/stages `libproot*.so` and `libandrokern_compositor.so` into `build/native/arm64-v8a`, which is the app's jniLibs source. `doctor` now runs proot (`--version`) and loads the compositor library; both verified OK on the Brave Ark before the tablet was handed back.
- **Build hygiene.** Mesa source hash pinned in `runtime/mesa/SOURCES.sha256` and cross-checked against the official release notes (the build refuses unpinned versions); Docker base image pinned by digest; `--wrap-mode=nodownload` plus Debian's `libarchive-dev:arm64` replace the network subprojects. The package lost `libarchive`, `libxml2`, `bsdtar`, `bsdcat`, `bsdcpio` and `xmllint`, none of which Turnip or Zink need (no new guest packages required); every Mesa file is unchanged. libxkbcommon: the pinned upstream tag commit is verified from the commit id embedded in the downloaded archive (a wrong pin is rejected). proot and talloc were already verified by SHA-256.
- **CI.** `scripts/ci.sh` is the single entry point (shell syntax/shellcheck, rust fmt+clippy+tests, installer unit tests, native build, APK + instrumented-test APK build, Android lint) and passes locally. `.github/workflows/release.yml` runs it on version tags only (then builds and publishes the signed APK), with third-party actions pinned to commit SHAs; `.github/workflows/mesa.yml` builds the Mesa package on demand. The workflow has **not run on GitHub yet** (nothing pushed since it was added).
- **On-device tests written** (`app/src/androidTest`, run with `scripts/device-tests.sh`): fresh start, user data across restarts, newer-schema refusal, corrupt-state refusal, safe mode, interrupted-operation reporting, shipped native libraries, report redaction, and a real SIGKILL of a separate process mid-write. They compile (APK builds) but **have not been run**; they need the tablet.

## Still open

- **Signing key and package id**: deferred by decision. Debug-signed APKs only; `dev.androkern` is a placeholder.
- **Pending on the tablet (needs it to be free):** run `scripts/device-tests.sh`; verify the rebuilt Mesa package with the S2 test (vulkaninfo and `weston-simple-egl`) before it is used anywhere (the previous package is kept as `build/gpu/mesa-turnip-26.2.8.prev.tar.gz`).
- **CI on GitHub** has not been exercised; expect small fixes on its first run (SDK package names, runner paths).
- Base-image apt package versions in the Mesa build are not pinned (only the image digest is); a snapshot mirror would make the toolchain fully reproducible.
