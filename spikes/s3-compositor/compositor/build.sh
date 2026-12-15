#!/usr/bin/env bash
# Builds libcompositor.so for arm64 Android and stages it in build/jniLibs. Needs runtime/xkbcommon/build.sh first.
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$(cd ../../.. && pwd)"
RUSTFLAGS="-L native=$ROOT/build/xkbcommon/android-arm64/lib" cargo ndk -t arm64-v8a -P 33 build --release
cp target/aarch64-linux-android/release/libcompositor.so "$ROOT/build/jniLibs/arm64-v8a/"
