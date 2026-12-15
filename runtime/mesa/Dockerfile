# AndroKern guest GPU stack: Mesa Turnip (Vulkan on Qualcomm KGSL, the only GPU node Android lets
# apps open) + Zink (OpenGL on Vulkan), cross-compiled from x86_64 for Debian trixie arm64.
# Debian's own Mesa only knows the desktop DRM interface, so this private build lives under
# /opt/androkern-gpu and never collides with the distro's mesa package.
# Structure adapted from tessera-linux scripts/gpu/build-mesa.sh and localdesktop's
# patches/build-mesa/Dockerfile (both GPL-3.0-or-later); see NOTICE.
# Base image pinned by digest (multi-arch index of debian:trixie, resolved 2026-12-15) so the toolchain is reproducible.
FROM --platform=linux/amd64 debian:trixie@sha256:3cda3ca472ce45507a5109c6a3907093e24d9ae67d55954c9a07a45665dafba2

ARG MESA_VERSION=26.2.8
ARG MESA_SHA256
ARG PREFIX=/opt/androkern-gpu

ENV DEBIAN_FRONTEND=noninteractive
RUN dpkg --add-architecture arm64 && apt-get update -qq && \
    apt-get install -y -qq --no-install-recommends \
    ca-certificates curl xz-utils patch \
    crossbuild-essential-arm64 meson ninja-build pkgconf pkgconf:arm64 bison flex \
    python3-mako python3-yaml python3-packaging python3-ply glslang-tools \
    libdrm-dev:arm64 libexpat1-dev:arm64 zlib1g-dev:arm64 libzstd-dev:arm64 libarchive-dev:arm64 \
    libx11-dev:arm64 libxext-dev:arm64 libxfixes-dev:arm64 libxrandr-dev:arm64 libxxf86vm-dev:arm64 \
    libxshmfence-dev:arm64 libx11-xcb-dev:arm64 libxcb1-dev:arm64 libxcb-glx0-dev:arm64 \
    libxcb-shm0-dev:arm64 libxcb-dri3-dev:arm64 libxcb-present-dev:arm64 libxcb-randr0-dev:arm64 \
    libxcb-sync-dev:arm64 libxcb-xfixes0-dev:arm64 libxcb-keysyms1-dev:arm64 libglvnd-dev:arm64 \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /mesa
RUN curl -fsSL -o mesa.tar.xz https://archive.mesa3d.org/mesa-${MESA_VERSION}.tar.xz && \
    sha256sum mesa.tar.xz | tee /mesa-source.sha256 && \
    [ -n "${MESA_SHA256}" ] && echo "${MESA_SHA256}  mesa.tar.xz" | sha256sum -c - && \
    tar xJ --strip-components=1 -f mesa.tar.xz && rm mesa.tar.xz

COPY patches/ /patches/
# A distinct version keeps libgallium's soname apart from the distro's. A patch that does not
# apply stops the build instead of shipping a driver without it.
RUN set -e; for p in /patches/*.patch; do [ -e "$p" ] || continue; echo "applying $p"; patch -p1 < "$p"; done; \
    echo "${MESA_VERSION}-androkern" > VERSION

# Mesa's meson.build also looks for a native nm, and the Wayland platform needs wayland-scanner
# (native) plus the arm64 client/EGL headers.
RUN apt-get update -qq && apt-get install -y -qq --no-install-recommends binutils \
      libwayland-dev libwayland-bin wayland-protocols \
      libwayland-dev:arm64 libwayland-egl-backend-dev:arm64 && rm -rf /var/lib/apt/lists/*
COPY arm64.cross /mesa/arm64.cross
# --wrap-mode=nodownload: meson must never fetch sources during the build (it used to pull libarchive and
# libxml2 from the network); every dependency comes from the verified Debian arm64 packages above.
RUN meson setup build --cross-file /mesa/arm64.cross --wrap-mode=nodownload \
      --prefix=${PREFIX} --libdir=lib --buildtype=release -Db_ndebug=true \
      -Dc_link_args=-Wl,-rpath,${PREFIX}/lib -Dcpp_link_args=-Wl,-rpath,${PREFIX}/lib \
      -Dplatforms=x11,wayland \
      -Dvulkan-drivers=freedreno -Dfreedreno-kmds=kgsl \
      -Dgallium-drivers=zink \
      -Dopengl=true -Dglx=dri -Degl=enabled -Dgles1=disabled -Dgles2=enabled -Dgbm=disabled \
      -Dglvnd=enabled -Dglvnd-vendor-name=androkern \
      -Dllvm=disabled -Dvalgrind=disabled -Dlibunwind=disabled -Dlmsensors=disabled \
      -Dvideo-codecs= -Dtools= -Dvulkan-layers= -Dgallium-rusticl=false -Dteflon=false && \
    ninja -C build && DESTDIR=/stage ninja -C build install

# Headers and pkg-config files are for building against it; apps only need the libraries.
# glvnd resolves the EGL vendor library by name through the default linker path, which does
# not include our prefix; point it at the absolute path.
RUN rm -rf /stage${PREFIX}/include /stage${PREFIX}/lib/pkgconfig && \
    sed -i "s|\"libEGL_androkern.so.0\"|\"${PREFIX}/lib/libEGL_androkern.so.0\"|" \
      /stage${PREFIX}/share/glvnd/egl_vendor.d/50_androkern.json && \
    find /stage -type f \( -name '*.so*' \) -exec aarch64-linux-gnu-strip --strip-unneeded {} + && \
    echo "mesa ${MESA_VERSION}-androkern" > /stage${PREFIX}/VERSION && \
    tar -C /stage -cJf /mesa-turnip.tar.xz ${PREFIX#/}
