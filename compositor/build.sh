#!/usr/bin/env bash
# Builds libandrokern_compositor for arm64 Android and stages it for the app: build/native/arm64-v8a/
set -euo pipefail
cd "$(dirname "$0")/.."
OUT="build/native/arm64-v8a"
mkdir -p "$OUT"
cargo ndk -t arm64-v8a -P 33 build --release -p androkern_compositor
cp target/aarch64-linux-android/release/libandrokern_compositor.so "$OUT/"
ls -l "$OUT"
