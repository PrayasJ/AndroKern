#!/usr/bin/env bash
# Makes deps/smithay: Smithay 0.7.0 from the cargo registry plus the patches in patches/.
set -euo pipefail
cd "$(dirname "$0")"
cargo fetch >/dev/null 2>&1 || true
SRC="$(ls -d "$HOME"/.cargo/registry/src/*/smithay-0.7.0 | head -1)"
rm -rf deps/smithay && mkdir -p deps
cp -r "$SRC" deps/smithay
chmod -R u+w deps/smithay
for p in patches/*.patch; do patch -p1 -d deps/smithay < "$p"; done
