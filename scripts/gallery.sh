#!/usr/bin/env bash
# Screen gallery runner (debug builds only; see docs/SCREEN-INVENTORY.md).
#
#   scripts/gallery.sh run     [--serial S] [--screens a,b.,c] [--configs quick|all|id,id] [--reduced] [--no-install] [--out DIR] [--timeout SEC]
#   scripts/gallery.sh view    <screen-id> [config-id]        open one screen on the device (config e.g. tabland-dark-1.3)
#   scripts/gallery.sh pull    [--out DIR]                    pull the last run again
#   scripts/gallery.sh summary [DIR]                          print the summary of a pulled run
#   scripts/gallery.sh inventory [DIR]                        update the checkboxes of docs/SCREEN-INVENTORY.md from a pulled run
#
# run: installs the github debug build over the existing one (data is kept: never uninstalls, never clears data, never runs connected
# tests), starts GalleryActivity in run-all mode, waits for cache/gallery/report.json, pulls PNGs and the report with run-as to
# ~/.cache/androkern-gallery/<timestamp> (not into the repo), screenshots the dialog screens with screencap, and prints a summary.
# --reduced sets the device's animator scale to 0 for the run (loaders must stop moving) and puts it back afterwards.
# The gallery runs in its own process over a sandbox under cache/gallery/sandbox: the app's real data is never opened.
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT=$PWD
PKG=dev.androkern
ACT=$PKG/dev.androkern.app.gallery.GalleryActivity
SERIAL=${ANDROID_SERIAL:-0a5de4d3}
SCREENS=""; CONFIGS=quick; REDUCED=0; INSTALL=1; OUT=""; TIMEOUT=3600

cmd=${1:-run}; shift || true
while [ $# -gt 0 ]; do
  case "$1" in
    --serial) SERIAL=$2; shift 2;; --screens) SCREENS=$2; shift 2;; --configs) CONFIGS=$2; shift 2;;
    --reduced) REDUCED=1; shift;; --no-install) INSTALL=0; shift;; --out) OUT=$2; shift 2;; --timeout) TIMEOUT=$2; shift 2;;
    *) POS+=("$1"); shift;;
  esac
done
POS=(${POS[@]+"${POS[@]}"})
adb_() { adb -s "$SERIAL" "$@"; }
runas() { adb_ exec-out run-as $PKG "$@"; }

install_app() {
  . scripts/env.sh
  ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk} ./gradlew --offline -q :app:installGithubDebug
}

pull() {
  local dir=$1; mkdir -p "$dir"
  runas tar cf - -C cache gallery --exclude=gallery/sandbox | tar xf - -C "$dir"
}

case "$cmd" in
  run)
    [ "$INSTALL" = 1 ] && install_app
    OUT=${OUT:-$HOME/.cache/androkern-gallery/$(date +%Y%m%d-%H%M%S)$([ $REDUCED = 1 ] && echo -reduced)}
    OLD_SCALE=$(adb_ shell settings get global animator_duration_scale | tr -d '\r')
    if [ "$REDUCED" = 1 ]; then
      adb_ shell settings put global animator_duration_scale 0
      trap 'adb_ shell settings put global animator_duration_scale "${OLD_SCALE/null/1.0}"' EXIT
    fi
    adb_ shell pkill -f $PKG:gallery 2>/dev/null || true
    args=(--ez runall true --es configs "$CONFIGS"); [ -n "$SCREENS" ] && args+=(--es screens "$SCREENS")
    adb_ shell am start -S -n $ACT "${args[@]}" >/dev/null
    echo "running on $SERIAL (configs=$CONFIGS screens=${SCREENS:-all}) ..."
    last=-1; stall=0; start=$(date +%s)
    while true; do
      sleep 5
      # (exec-out merges stderr into stdout and does not carry the exit status: list the directory and grep it)
      files=$(runas ls cache/gallery 2>/dev/null | tr -d '\r' || true)   # (grep -q on a pipe would fail the pipeline under pipefail)
      if grep -qx report.json <<<"$files"; then break; fi
      cur=$(runas cat cache/gallery/cursor 2>/dev/null | tr -d '\r' || echo -1)
      total=$(runas cat cache/gallery/run.json 2>/dev/null | python3 -c 'import sys,json;print(len(json.load(sys.stdin)))' 2>/dev/null || echo '?')
      printf '\r  %s / %s ' "$cur" "$total"
      if [ "$cur" = "$last" ]; then stall=$((stall+5)); else stall=0; last=$cur; fi
      # The gallery restarts itself after a crash or hang. If another app comes to the front (the tablet is shared) or the process is
      # killed, nothing moves: after a minute bring the gallery back and continue from the saved cursor.
      if [ $stall -ge 60 ]; then echo; echo "stalled at $cur; relaunching with resume"; adb_ shell am start -n $ACT --ez resume true >/dev/null; stall=0; fi
      [ $(( $(date +%s) - start )) -gt "$TIMEOUT" ] && { echo; echo "timeout"; break; }
    done
    echo
    rm -rf "$OUT"; pull "$OUT"
    # Dialog screens open their own window, which the in-process capture cannot see: take them with screencap, one config.
    python3 scripts/gallery_report.py dialogs "$OUT" | while read -r id; do
      # (adb would swallow the loop's stdin, hence </dev/null)
      adb_ shell am start -S -n $ACT --es screen "$id" --es config tabland-dark-1.0 </dev/null >/dev/null; sleep 4
      adb_ exec-out screencap -p </dev/null > "$OUT/gallery/${id}__dialog-tabland-dark-1.0.png" || true
    done
    echo "results in $OUT/gallery"
    python3 scripts/gallery_report.py summary "$OUT"
    ;;
  view)
    [ ${#POS[@]} -ge 1 ] || { echo "usage: gallery.sh view <screen-id> [config-id]"; exit 2; }
    adb_ shell am start -S -n $ACT --es screen "${POS[0]}" --es config "${POS[1]:-tabland-dark-1.0}"
    ;;
  pull) OUT=${OUT:-$HOME/.cache/androkern-gallery/pulled}; rm -rf "$OUT"; pull "$OUT"; echo "$OUT/gallery";;
  summary) python3 scripts/gallery_report.py summary "${POS[0]:?dir}";;
  inventory) python3 scripts/gallery_report.py inventory "${POS[0]:?dir}";;
  *) sed -n 2,14p "$0"; exit 2;;
esac
