#!/usr/bin/env bash
# Builds the guest GPU stack (Mesa Turnip/KGSL + Zink) for Debian trixie arm64 and writes
# build/gpu/mesa-turnip-<version>.tar.xz. Cross-compiles inside an x86_64 Docker container.
#   runtime/mesa/build.sh                       # default MESA_VERSION
#   MESA_VERSION=26.3.2 runtime/mesa/build.sh   # another version
# The source tarball hash must be pinned in SOURCES.sha256 (or given as MESA_SHA256); the build refuses otherwise.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
MESA_VERSION="${MESA_VERSION:-26.2.8}"
SHA="${MESA_SHA256:-$(awk -v v="$MESA_VERSION" '$1==v {print $2}' "$HERE/SOURCES.sha256")}"
[ -n "$SHA" ] || { echo "No pinned sha256 for Mesa $MESA_VERSION: verify it against the release notes and add it to runtime/mesa/SOURCES.sha256" >&2; exit 1; }
OUT="$ROOT/build/gpu"
mkdir -p "$OUT"
TAG="androkern-mesa:$MESA_VERSION"
docker build --platform linux/amd64 -t "$TAG" \
  --build-arg "MESA_VERSION=$MESA_VERSION" --build-arg "MESA_SHA256=$SHA" "$HERE"
CID=$(docker create "$TAG" /bin/true)
trap 'docker rm "$CID" >/dev/null' EXIT
docker cp "$CID:/mesa-turnip.tar.xz" "$OUT/mesa-turnip-$MESA_VERSION.tar.xz"
docker cp "$CID:/mesa-source.sha256" "$OUT/mesa-$MESA_VERSION.source.sha256"
ls -l "$OUT"
cat "$OUT/mesa-$MESA_VERSION.source.sha256"
