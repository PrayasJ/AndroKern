# Phase 0 summary and go/no-go

Date: 2026-12-15. Device: Brave Ark tablet (Snapdragon 8s Gen 3, Adreno 735, Android 16). OnePlus 13 not yet used (by decision: tablet first).

## Spike results

| Spike | Question | Result |
|---|---|---|
| S0 | Baselines of Local Desktop / Tessera | **Skipped** by decision; nothing third-party installed. Performance targets stay provisional. |
| S1 | Can proot run Debian from app storage on Android 16? | **Pass.** proot ships as `lib*.so` and runs from `nativeLibraryDir`; the targetSdk 28 exec trick is not needed. Details: `spikes/S1-exec-proot.md` |
| S2 | Do Turnip + Zink give GPU Vulkan/OpenGL in the guest without root? | **Pass.** Vulkan 1.4 on Turnip Adreno 735; Zink OpenGL 4.6 / GLES 3.2; Wayland needs Local Desktop's Mesa patch. `S2-gpu-turnip-zink.md` |
| S3 | Does Smithay 0.7 run on Android and render a guest client? | **Pass.** One-line `libEGL.so` patch and a static libxkbcommon needed. `S3-smithay-android.md` |
| S4 | Is CPU-copy present fast enough? What does proot cost? | **Pass.** 60 FPS full-screen at 60 Hz; 100 to 120 FPS at 120 Hz. proot: no CPU overhead, 13x to 22x on syscall-heavy file work. `S4-frame-path-and-proot-overhead.md` |

## What works end to end (measured on the Brave Ark)

Debian 13 arm64 rootfs, unprivileged, with network and apt, then a GPU-rendered Wayland client (Zink on Turnip) displayed by our own Smithay compositor in the app, paced at the panel rate. Update behavior was tested at the proot level (rootfs survives `adb install -r` with a changed native library path).

## Open risks carried into Phase 1+

1. **proot file performance** (apt, git, builds are slow). Needs its own investigation in Phase 2 (workload benchmarks, alternatives, binds).
2. **Adreno 830 / OnePlus 13**: Turnip support and Mesa version unverified; the GPU quirk table (UBWC, black windows) is not explored.
3. **Real toolkits** (GTK, Qt, Firefox, XFCE) untested; only simple Weston clients ran.
4. **Input and IME** not started (touch, keyboard, xkb data bundling, text-input).
5. **Pacing and power**: the loop is a stopgap (fixed commit wait, no idle sleep, no Choreographer); battery and thermals unmeasured.
6. **Refresh rate**: panel goes above 60 Hz only while touched on this device; 144 Hz is blocked by the user's 120 Hz peak setting.
7. **Build hygiene**: Mesa source hash not cross-checked; the Mesa build fetches meson subprojects (libarchive, libxml2) over the network and ships unwanted libs; xkbcommon source hash not cross-checked; Smithay carries a local patch.
8. **Update safety** is designed but only the proot-layer behavior has been exercised; Phase 1 builds the storage layers, migrations and safe mode.
9. Window sizing/insets/rotation and fullscreen configure were naive in the spike.

## Decision

**Go for Phase 1.** None of the four spikes found a blocker. The architecture holds: proot guest, Turnip + Zink with CPU-copy present, own Smithay compositor, single Android surface. Smithay stays; no hand-built compositor fallback needed so far.

Conditions to re-check: OnePlus 13 GPU support before Phase 3 exit; proot file performance before the Phase 2 exit (a bad result would change the execution layer); real-app rendering in the first Phase 3 milestone.

## Suggested Phase 1 order

1. Gradle app skeleton (Kotlin) replacing the spike apps; package id decision; signing key only with the user's approval and backup.
2. Storage layout and `installer/` library (atomic writes, journal, schema-versioned state, migrations, downgrade guard) with unit tests.
3. `doctor` scaffold, safe mode, runtime-path resolution at every launch.
4. Move the proot, Mesa and compositor builds into reproducible scripts with pinned, verified hashes.
