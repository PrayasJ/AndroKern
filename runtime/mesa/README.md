# Private Mesa (Turnip + Zink)

The GPU stack the desktop uses on Adreno: Turnip (Vulkan) and Zink (OpenGL on Vulkan), built against the guest's glibc and
installed into `/opt/androkern-gpu` inside the Debian rootfs. The app ships it as an optional managed component
(`catalog/components/gpu-mesa.conf`); without it the desktop renders in software (llvmpipe).

## Build

    runtime/mesa/build.sh            # Docker, arm64; writes build/gpu/mesa-turnip-<version>.tar.gz

The package is a `.tar.gz` (Android's tar cannot read `.xz`) containing exactly `opt/androkern-gpu/` with a `VERSION` file
(`mesa <version>-androkern`), `lib/` and `share/vulkan/icd.d/`. The installer checks all three before switching to it.

## Publish a new version

1. Build, then `sha256sum` and `stat -c %s` the tarball.
2. Create the release (this is public, so do it deliberately):
   `gh release create gpu-mesa-<version> build/gpu/mesa-turnip-<version>.tar.gz --title "GPU: Mesa <version>"`
3. Update `version`, `url`, `sha256` and `size` in `catalog/components/gpu-mesa.conf`. Installed copies then show
   "Update available" in the Desktop card; the update unpacks next to the old tree, swaps with one rename and keeps the old
   one until the new one passes its check.

## Test a local build without publishing

In a debug build, put a URL in `<data root>/state/gpu-url.override` (a `file:`, `http:` or `https:` URL, for example
`http://<host>:8000/mesa-turnip-26.2.8.tar.gz` served by `python3 -m http.server`). The Desktop card then says "Developer
override" and the pinned checksum is skipped; the VERSION check still applies. Release builds ignore the file.
