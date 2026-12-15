# Spike S1: exec and proot from app storage (Brave Ark, Android 16)

Date: 2026-12-15. Device: Brave Ark (SM8635, Adreno 735), Android 16 (SDK 36), kernel 6.1.176-android14.
Code: `spikes/s1-exec/` (Java test activity, two flavors), `runtime/proot/build.sh` (proot v5.1.107.96, static arm64, NDK r27d, API 33, no patches).
Rootfs: official Debian 13.8 arm64 slim (`debuerreotype` OCI blob, 29 MB; its published `.sha256` covers a different file so it could not be cross-checked).
Both APKs were debuggable, `extractNativeLibs=true` / `useLegacyPackaging=true`, proot shipped as `libproot.so` (+ loaders) in jniLibs.

## Results

| Test | targetSdk 28 (`untrusted_app_27`) | targetSdk 36 (`untrusted_app`) |
|---|---|---|
| T1 `libproot.so --version` from `nativeLibraryDir` | pass (118 ms) | pass (105 ms) |
| T2 exec a copy of proot from `filesDir` | pass | **fail: error=13 Permission denied** (data-dir exec blocked) |
| T3 extract Debian with `proot --link2symlink -0 /system/bin/tar -xzf` | pass (15.3 s, 103 MB) | pass (12.9 s) |
| T4 bash as fake root in the rootfs (`uname`, `id`, `ls /`, `dpkg --print-architecture`) | pass | pass |
| T5 `apt-get update` + `apt-get install htop` over the network, dpkg triggers | pass (8.3 s) | pass (9.5 s) |
| T6 eight background jobs (fork/wait) | pass | pass |

## Findings

1. **proot works at targetSdk 36 on Android 16.** Direct exec of a binary from app data is blocked (T2), but proot itself runs from `nativeLibraryDir` and runs guest programs through its own loader, so the whole Debian rootfs works. The targetSdk 28 workaround used by Tessera is **not required on this device**.
2. **The native library directory changes on every update.** Observed `~~KRCGfH...` -> `~~XwzuH2...` between two t28 installs, and `~~FsC8h9...` -> `~~DhRjfj...` on a version-code bump for t36. A byte-identical reinstall kept the same path. Nothing may hardcode it; resolve `applicationInfo.nativeLibraryDir` at every launch.
3. **Update safety holds.** After `adb install -r` with a new version code (new library path), the existing rootfs in `filesDir` was reused (no re-extract) and bash, apt, dpkg and fork all worked from the new path.
4. **`--link2symlink` is needed** (SELinux blocks hard links), and the extraction ran fine through proot with the system toybox tar. `-0` (fake root) worked. apt needed `APT::Sandbox::User "root"` (set in the test).
5. **Network works in the foreground** (apt downloaded 10.2 MB). Background network behavior is untested (Tessera reports Android cuts network for background apps unless a foreground service runs).
6. **GPU nodes (for S2):** the app uid can open `/dev/kgsl-3d0` read-write; `/dev/dri` is not readable; `/dev/dma_heap` is readable but not writable; `/dev/ion` is absent; `/vendor/lib64/hw/vulkan.adreno.so` and `libEGL_adreno.so` exist.
7. `uid` inside the guest reports 0 (proot fake root) with Android supplementary groups (3003 inet, 9997, app-specific).

## Not tested

Phantom-process-killer behavior and background execution; release (non-debuggable) builds; OnePlus 13 (Android 15/16 OxygenOS); long-running or heavy workloads; Android 14/15 differences; Play Store policy acceptance of this execution model; hard-link-heavy installs (e.g. large package sets); ptrace overhead on real workloads.

## Decision impact

- Plan risk "exec from app storage fails" is retired for the Brave Ark. Keep targetSdk current (36) from the start; the targetSdk 28 trick and its Play Store exclusion are not needed. Whether Google Play policy allows this model is still unverified.
- Phase 2 can proceed with proot from `nativeLibraryDir` and the loader-based design; add the library-path resolution rule to the runtime launcher.
