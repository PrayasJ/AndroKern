#!/usr/bin/env bash
# Stages every native library the app ships into build/native/arm64-v8a (the app's jniLibs source):
#   libproot*.so  from runtime/proot/build.sh (built here if missing)
#   libandrokern_compositor.so  from compositor/build.sh
set -euo pipefail
cd "$(dirname "$0")/.."
OUT="build/native/arm64-v8a"
mkdir -p "$OUT"
if ! ls build/jniLibs/arm64-v8a/libproot.so >/dev/null 2>&1; then
  runtime/proot/build.sh
fi
cp build/jniLibs/arm64-v8a/libproot*.so "$OUT/"
compositor/build.sh
echo "staged:"; ls -l "$OUT"
