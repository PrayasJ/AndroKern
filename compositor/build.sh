#!/usr/bin/env bash
# Builds libandrokern_compositor for arm64 Android and stages it for the app: build/native/arm64-v8a/
# Needs the static libxkbcommon from runtime/xkbcommon/build.sh (XKBCOMMON_LIB_DIR overrides where it is).
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$(pwd)"
OUT="build/native/arm64-v8a"
XKB="${XKBCOMMON_LIB_DIR:-$ROOT/build/xkbcommon/android-arm64/lib}"
[ -f "$XKB/libxkbcommon.a" ] || { echo "missing $XKB/libxkbcommon.a: run runtime/xkbcommon/build.sh" >&2; exit 1; }
compositor/prepare-deps.sh
mkdir -p "$OUT"
RUSTFLAGS="${RUSTFLAGS:-} -L native=$XKB" cargo ndk -t arm64-v8a -P 33 build --release -p androkern_compositor
cp "${CARGO_TARGET_DIR:-target}/aarch64-linux-android/release/libandrokern_compositor.so" "$OUT/"
ls -l "$OUT"
