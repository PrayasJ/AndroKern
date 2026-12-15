# Spike S2: Turnip (KGSL) + Zink in the proot guest (Brave Ark, Adreno 735, Android 16)

Date: 2026-12-15. Device: Brave Ark (SM8635, Adreno 735), Android 16, kernel 6.1.176-android14.
Code: `runtime/mesa/` (Dockerfile, build.sh, arm64.cross, patches/), `spikes/s2-gpu/` (test app + `guest-scripts/`).

## Build

- Mesa **26.2.8** (source sha256 `58878dbad3a4bf7ec29639f5db8e2905631a52169729282a2f2614adf3cecbcf`, recorded on first download; not yet checked against Mesa's release notes), cross-compiled from an x86_64 Debian trixie container with the `aarch64-linux-gnu` toolchain for Debian trixie arm64 (glibc), prefix `/opt/androkern-gpu`. About 5 minutes on 12 cores; package 6.7 MB (`.tar.xz`).
- Options: `-Dvulkan-drivers=freedreno -Dfreedreno-kmds=kgsl -Dgallium-drivers=zink -Dplatforms=x11,wayland -Dglx=dri -Degl=enabled -Dgles2=enabled -Dglvnd=enabled -Dglvnd-vendor-name=androkern -Dllvm=disabled`.
- One patch: Local Desktop's `0001-egl-wayland-zink-kopper-without-render-node.patch` (applies to 26.2.8 with a 4-line offset on two hunks). The first test round (X11 GLX and Vulkan) ran on an unpatched build.
- Android's tar cannot read `.xz`; the package is recompressed as `.tar.gz` for the device.

## Results

| Test | Result |
|---|---|
| Open `/dev/kgsl-3d0` from an app uid (S1) | OK (read/write) |
| Turnip loads in the guest, `vulkaninfo --summary` | **`Turnip Adreno (TM) 735`**, Vulkan 1.4.354, conformance 1.4.0.0, driver Mesa 26.2.8-androkern, unpatched build |
| Zink OpenGL via GLX on X11 (Xvfb), `LIBGL_KOPPER_DRI2=1 MESA_VK_WSI_DEBUG=sw` | accelerated; OpenGL 4.6 core/compat, GLES 3.2; 8.5 GB shared video memory; **glxgears 286 FPS** (virtual X server, software present, no vsync, so not a display figure) |
| Zink via EGL surfaceless / X11-EGL, unpatched | fails: `failed to create dri2 screen` (no DRM render node) |
| Zink via EGL **Wayland** against headless Weston 14 (pixman renderer, wl_shm only), patched build | **works**: `zink Vulkan 1.4 (Turnip Adreno (TM) 735)`, OpenGL 4.6, ES 3.2; es2gears_wayland about 33 FPS (likely Weston headless pacing; not a GPU measurement) |

## Findings

1. **GPU-accelerated Vulkan and OpenGL work in the proot guest on the Brave Ark with no root**, using unmodified Turnip for Vulkan and Zink for OpenGL.
2. Without a DRM render node, Zink only works through the Vulkan-WSI "kopper" path with software presentation (`LIBGL_KOPPER_DRI2=1`, `MESA_VK_WSI_DEBUG=sw`, `MESA_LOADER_DRIVER_OVERRIDE=zink`). On X11 that works unpatched; **on Wayland and EGL it needs Local Desktop's patch**. This is a CPU-copy present path (GPU renders, frame copied through shared memory), so it is not zero-copy.
3. The Vulkan driver links Mesa's X11 WSI, so the guest needs the xcb runtime libraries (`libxcb-keysyms1`, `libxcb-dri3-0`, `libxcb-present0`, `libxcb-randr0`, `libxcb-sync1`, `libxcb-xfixes0`, `libxcb-shm0`, `libx11-xcb1`, `libxshmfence1`, `libdrm2`, ...) even for headless use, or the loader reports "no drivers" / ERROR_INCOMPATIBLE_DRIVER. These belong in the GUI add-on package list.
4. glvnd needs the EGL vendor JSON to name the library by **absolute path**; the build now rewrites it (`/opt/androkern-gpu/lib/libEGL_androkern.so.0`). Use `__EGL_VENDOR_LIBRARY_FILENAMES` (EGL) and `__GLX_VENDOR_LIBRARY_NAME=androkern` (GLX) to select the private Mesa.
5. The package carries Mesa's rpath, so `LD_LIBRARY_PATH` is not needed; setting it risks shadowing distro libraries with the bundled libarchive/libxml2.
6. proot stays alive while any guest child runs, so test scripts must kill background servers (Xvfb, Weston) or the host-side process never returns.
7. A debug note: the Mesa build downloads subprojects (libarchive 3.7.2, libxml2) through meson wraps, which is why those libraries and tools appear in the package. Pin or disable this and trim the package before release.

## Not tested

OnePlus 13 / Adreno 830 (needs a newer Turnip generation; Mesa version matters); a real compositor (ours); real display presentation and frame pacing; the CPU-copy cost (S4); Firefox, WebGL and Chromium-based apps (Tessera reports UBWC black blocks, `TU_DEBUG=noubwc`); thermal and memory behavior; Zink OpenGL on surfaceless without the patch; Mesa 26.3.x; a `vkprobe`-style capability gate (here `vulkaninfo` served as the probe).

## Decision impact

- Plan risk "Turnip lacks support for the tablet GPU" is retired for the Adreno 735; the Adreno 830 remains open until the OnePlus 13 is tested.
- Architecture A (Turnip + Zink + software WSI) is confirmed workable on the Brave Ark; carry the Wayland/kopper patch and keep `runtime/mesa/` as the build recipe.
- The GUI add-on's guest package list starts from the xcb libraries above plus `libwayland-client0`, `libwayland-egl1`, `libegl1`, `libgl1`, `libvulkan1`.
