#!/usr/bin/env bash
# Builds a static libxkbcommon for Android (arm64) with the NDK, for Smithay's xkbcommon crate.
#   runtime/xkbcommon/build.sh      # output: build/xkbcommon/android-arm64/{lib,include}
# Needs: ANDROID_NDK_HOME, python3 (meson is installed into build/venv), bison, flex.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
VER="${XKBCOMMON_VERSION:-1.13.3}"
API=33
NDK="${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}"
BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
W="$ROOT/build/xkbcommon"
mkdir -p "$W"

if [ ! -x "$ROOT/build/venv/bin/meson" ]; then
  python3 -m venv "$ROOT/build/venv"
  "$ROOT/build/venv/bin/pip" install --quiet meson
fi
export PATH="$ROOT/build/venv/bin:$PATH"

TAR="$W/libxkbcommon-$VER.tar.gz"
[ -f "$TAR" ] || curl -fsSL -o "$TAR" "https://github.com/xkbcommon/libxkbcommon/archive/refs/tags/xkbcommon-$VER.tar.gz"
sha256sum "$TAR" | tee "$W/source.sha256"
[ -z "${XKBCOMMON_SHA256:-}" ] || echo "$XKBCOMMON_SHA256  $TAR" | sha256sum -c -
rm -rf "$W/src" && mkdir -p "$W/src" && tar xzf "$TAR" -C "$W/src" --strip-components=1

cat > "$W/android-arm64.cross" <<CROSS
[binaries]
c = '$BIN/aarch64-linux-android$API-clang'
cpp = '$BIN/aarch64-linux-android$API-clang++'
ar = '$BIN/llvm-ar'
strip = '$BIN/llvm-strip'
[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
CROSS

OUT="$W/android-arm64"
rm -rf "$W/build" "$OUT"
meson setup "$W/build" "$W/src" --cross-file "$W/android-arm64.cross" \
  --prefix="$OUT" --libdir=lib --buildtype=release --default-library=static -Db_staticpic=true \
  -Denable-x11=false -Denable-wayland=false -Denable-docs=false -Denable-tools=false \
  -Denable-xkbregistry=false -Denable-bash-completion=false
ninja -C "$W/build"
ninja -C "$W/build" install
ls -l "$OUT/lib"
