# Spike S4: frame path (CPU-copy present) and proot overhead

Date: 2026-12-15. Device: Brave Ark (Adreno 735, Android 16). Client: `weston-simple-egl` in the proot guest (Zink on Turnip, software-WSI present through `wl_shm`); compositor: the S3 Smithay compositor (default Smithay shm-to-GLES upload, no AHardwareBuffer path). Window size set by the compositor's configure.

## Findings

1. **The "30 FPS client" was a bug in my compositor loop**, not Mesa, proot or the GPU. Dispatching clients once per iteration before a blocking swap made every client commit land one frame late. Fix: after sending frame callbacks, poll the Wayland fds and wait for a commit (bounded), then render. 30 to 45 FPS immediately.
2. **A fixed 10 ms commit wait still cost frames at full screen** (client needs about 10 ms per 2880x1840 frame). With a 14 ms wait the full-screen client holds 59 to 60 FPS at 60 Hz. A fixed wait is a stopgap; the real design is Choreographer-driven pacing with a per-client deadline.
3. **Compositor cost is small**: render + shm upload 1.2 to 1.8 ms per frame, including a full 21 MB 2880x1840 frame.

| Window | Panel 60 Hz (wait 10 ms) | Panel 60 Hz (wait 14 ms) | Panel 120 Hz, touch active |
|---|---|---|---|
| 640x400 | 60 | n/t | n/t |
| 1280x720 | 60 | n/t | about 115 (client), 120 (compositor) |
| 1920x1080 | 59.4 to 60 | n/t | **119 to 120** |
| 2880x1840 (full) | 45 to 51 | **59 to 60** | **about 100** (compositor p50 9.8 ms, p95 11.6 ms) |

(n/t = not tested.) Compositor frame times at 120 Hz at 1920x1080: p50 8.35 ms, p95 8.9 ms, p99 up to 10.4 ms. At 60 Hz: p50 16.7, p95 about 17.7 ms, p99 about 18 ms.

4. **Refresh rate behavior (important):** the app requested 120 Hz with `Surface.setFrameRate` and `preferredDisplayModeId` (modes 144/120/90/60 exist). The system user setting `peak_refresh_rate` is 120 here, so **144 Hz is refused**, and a vendor `PRIORITY_STREAMING_TOUCH_OVERRIDE` vote caps rendering at 60 Hz **when no touch input is happening**. With touch input the panel switches to 120 Hz; when touch stops it falls back to 60 Hz. No system setting was changed.
5. **proot overhead** (same files, same checksums): CPU-bound `sha256sum` of 200 MB: 0.18 s native vs 0.17 s in proot, **no overhead**. Syscall-heavy: `find /usr -type f` (5,529 files) 0.04 s native vs 0.53 s proot; `find` + `stat` 0.06 s vs 1.34 s (about 13x to 22x). Native used Android's toybox and the guest GNU tools, so ratios are approximate; the direction is certain. Implication: file-heavy work (apt, builds, git, big directory trees) is much slower than native; compute and GPU work are not affected. The Wayland client's own syscalls are few per frame, so rendering is not limited by proot at these rates.

## Caveats

- `weston-simple-egl` is a trivial scene; real toolkits (GTK, Qt, Firefox) do more per-frame work and damage less area. Not tested.
- Frame time statistics measure `eglSwapBuffers` cadence, not true photon latency; no `dumpsys gfxinfo`/Perfetto capture or input latency yet.
- The compositor still renders every vsync with no idle sleep; battery and thermals unmeasured; a 20 s test shows no throttling, nothing longer was run.
- Only the Brave Ark. OnePlus 13 (120 Hz LTPO, Android 15) will behave differently.

## Decisions

- **CPU-copy present is good enough for Phase 3**: it reaches the panel rate at 1920x1080 and about 100 FPS at full 2880x1840 on 120 Hz, so zero-copy stays a Phase 8 research item.
- Pacing must be driven by vsync with a per-client commit deadline (Choreographer), not a fixed wait; idle must sleep.
- The product must request the high refresh rate itself and accept that Android drops to 60 Hz without touch input on this device; document it, and consider that a video or animation without touch will run at 60 Hz.
- Optimize file-heavy workloads later (fewer syscalls, e.g. `--link2symlink` alternatives, native-path binds, or a faster execution layer such as PRoot alternatives); measure again with apt and git workloads.
