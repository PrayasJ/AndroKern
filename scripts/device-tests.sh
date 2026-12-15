#!/usr/bin/env bash
# Runs the instrumented tests on a connected device (adb). Never run by CI; run it when the device is free.
# The tests use scratch directories and launch no UI, but they do install the debug and test APKs.
set -euo pipefail
cd "$(dirname "$0")/.."
[ -n "${ANDROID_HOME:-}" ] || . scripts/env.sh
./gradlew --no-daemon :app:connectedDebugAndroidTest
