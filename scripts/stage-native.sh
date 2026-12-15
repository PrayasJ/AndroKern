#!/usr/bin/env bash
# Stages every native library the app ships into build/native/arm64-v8a (the app's jniLibs source):
#   libproot*.so  from runtime/proot/build.sh (built here if missing)
#   libandrokern_compositor.so  from compositor/build.sh
#   libtermux.so  (PTY helper) compiled from third_party/termux
# PTY helper for the terminal (Termux, Apache-2.0)
NDK_BIN="$(ls -d "${ANDROID_HOME:-$HOME/Android/Sdk}"/ndk/*/toolchains/llvm/prebuilt/linux-x86_64/bin | tail -1)"
"$NDK_BIN/aarch64-linux-android33-clang" -std=c11 -Wall -Wextra -Werror -Os -fno-stack-protector -shared -fPIC \
  -Wl,--gc-sections -Wl,-z,max-page-size=16384 third_party/termux/terminal-emulator/src/main/jni/termux.c -o "$OUT/libtermux.so"
set -euo pipefail
cd "$(dirname "$0")/.."
OUT="build/native/arm64-v8a"
mkdir -p "$OUT"
if ! ls build/jniLibs/arm64-v8a/libproot.so >/dev/null 2>&1; then
  runtime/proot/build.sh
fi
cp build/jniLibs/arm64-v8a/libproot*.so "$OUT/"
compositor/build.sh
# PTY helper for the terminal (Termux, Apache-2.0)
NDK_BIN="$(ls -d "${ANDROID_HOME:-$HOME/Android/Sdk}"/ndk/*/toolchains/llvm/prebuilt/linux-x86_64/bin | tail -1)"
"$NDK_BIN/aarch64-linux-android33-clang" -std=c11 -Wall -Wextra -Werror -Os -fno-stack-protector -shared -fPIC \
  -Wl,--gc-sections -Wl,-z,max-page-size=16384 third_party/termux/terminal-emulator/src/main/jni/termux.c -o "$OUT/libtermux.so"
echo "staged:"; ls -l "$OUT"
