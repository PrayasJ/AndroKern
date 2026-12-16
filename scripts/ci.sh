#!/usr/bin/env bash
# One entry point for CI and for local checks: what runs on GitHub is exactly this.
#   scripts/ci.sh [step ...]     steps: shell licenses kotlin rust native app manifests lint all   (default: all)
# Needs: JDK 17+, Android SDK (platform 36, build-tools 36.0.0, NDK 27.3.13750724), Rust + cargo-ndk.
# No step touches a device. On-device tests are run separately (scripts/device-tests.sh).
set -euo pipefail
cd "$(dirname "$0")/.."
[ -n "${ANDROID_HOME:-}" ] || . scripts/env.sh

step() { echo; echo "=== $*"; }

do_shell() {
  step "shell scripts: syntax"
  local f
  for f in scripts/*.sh runtime/*/build.sh compositor/build.sh; do bash -n "$f" && echo "ok $f"; done
  if command -v shellcheck >/dev/null; then step "shellcheck"; shellcheck -S warning scripts/*.sh runtime/*/build.sh compositor/build.sh; fi
}
do_licenses() {
  step "licenses: unknown / GPL-3.0-or-later incompatible check, generated notices up to date"
  scripts/licenses.sh check
}
do_kotlin() {
  step "installer unit tests (compiled against the Android API surface only)"
  ./gradlew --no-daemon :installer:testDebugUnitTest
}
do_rust() {
  step "rust: fmt, clippy, tests"
  compositor/prepare-deps.sh
  cargo fmt --all -- --check
  cargo clippy --workspace --all-targets -- -D warnings
  cargo test --workspace
}
do_native() {
  step "native libraries (proot, compositor) for arm64 Android"
  [ -f build/xkbcommon/android-arm64/lib/libxkbcommon.a ] || runtime/xkbcommon/build.sh
  scripts/stage-native.sh
}
do_app() {
  step "app: debug APKs (github and fdroid flavors) and the instrumented-test APK (compiled, not run)"
  ./gradlew --no-daemon :app:assembleDebug :app:assembleGithubDebugAndroidTest
  local apk=app/build/outputs/apk/github/debug/app-github-debug.apk
  # List once, then grep the text: `grep -q` closing the pipe early would SIGPIPE unzip and fail under pipefail.
  local listing; listing=$(unzip -l "$apk")
  grep -q 'lib/arm64-v8a/libproot.so' <<<"$listing" || { echo "libproot.so missing from the APK" >&2; exit 1; }
  grep -q 'lib/arm64-v8a/libandrokern_compositor.so' <<<"$listing" || { echo "compositor lib missing from the APK" >&2; exit 1; }
  do_manifests
}
do_manifests() {
  step "manifests: the fdroid flavor has no updater, the github flavor keeps its install permission"
  ./gradlew --no-daemon :app:processFdroidDebugManifest :app:processGithubDebugManifest
  # The fdroid flavor must not carry the updater: no install permission, no updater receiver.
  local m
  m=$(find app/build/intermediates -path '*fdroidDebug*' -name AndroidManifest.xml | head -1)
  [ -n "$m" ] || { echo "merged fdroid manifest not found" >&2; exit 1; }
  if grep -q 'REQUEST_INSTALL_PACKAGES\|UpdateStatusReceiver' "$m"; then echo "fdroid flavor contains updater parts: $m" >&2; exit 1; fi
  find app/build/intermediates -path '*githubDebug*' -name AndroidManifest.xml -print0 | xargs -0 grep -l 'REQUEST_INSTALL_PACKAGES' >/dev/null || { echo "github flavor lost its install permission" >&2; exit 1; }
}
do_lint() {
  step "android lint"
  ./gradlew --no-daemon :installer:lintDebug :app:lintDebug
}

steps=("$@"); [ ${#steps[@]} -gt 0 ] || steps=(all)
for s in "${steps[@]}"; do
  case "$s" in
    shell) do_shell ;; licenses) do_licenses ;; kotlin) do_kotlin ;; rust) do_rust ;; native) do_native ;; app) do_app ;; manifests) do_manifests ;; lint) do_lint ;;
    all) do_shell; do_licenses; do_rust; do_kotlin; do_native; do_app; do_lint ;;
    *) echo "unknown step $s" >&2; exit 2 ;;
  esac
done
echo; echo "CI OK"
