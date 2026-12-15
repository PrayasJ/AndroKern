#!/usr/bin/env bash
# Makes compositor/deps/smithay: Smithay 0.7.0 from the cargo registry plus the patches in patches/.
# The workspace Cargo.toml points [patch.crates-io] at that directory, so run this once after a fresh checkout
# (compositor/build.sh does it automatically). Safe to re-run; skips the work when the patch set is unchanged.
set -euo pipefail
cd "$(dirname "$0")"
STAMP="deps/.stamp"
WANT="$(cat patches/*.patch | sha256sum | cut -d' ' -f1)-0.7.0"
if [ -f "$STAMP" ] && [ "$(cat "$STAMP")" = "$WANT" ] && [ -d deps/smithay ]; then exit 0; fi
# Fetch only the crate we need into the registry; the lock file is not touched.
if ! ls -d "$HOME"/.cargo/registry/src/*/smithay-0.7.0 >/dev/null 2>&1; then
  tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
  (cd "$tmp" && cargo init --lib -q --name fetchsmithay && cargo add smithay@=0.7.0 -q --no-default-features && cargo fetch -q)
fi
SRC="$(ls -d "$HOME"/.cargo/registry/src/*/smithay-0.7.0 | head -1)"
rm -rf deps/smithay && mkdir -p deps
cp -r "$SRC" deps/smithay
chmod -R u+w deps/smithay
for p in patches/*.patch; do patch -s -p1 -d deps/smithay < "$p"; done
echo "$WANT" > "$STAMP"
