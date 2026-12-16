#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Regenerates (generate) or verifies (check, the default) THIRD_PARTY_NOTICES.md and the in-app license asset.
# check fails on an unknown or GPL-3.0-or-later incompatible license, on stale generated files, and on an unknown SPDX header.
#   scripts/licenses.sh [generate|check]
set -euo pipefail
cd "$(dirname "$0")/.."
[ -n "${ANDROID_HOME:-}" ] || . scripts/env.sh
python3 -I scripts/licenses_test.py
exec python3 -I scripts/licenses.py "${1:-check}"
