#!/usr/bin/env bash
# Release helper used by .github/workflows/release.yml (also runnable locally; it only reads files and writes to a directory).
#   scripts/release-manifest.sh check-version vX.Y.Z[-beta.N]       tag matches versionName in app/build.gradle.kts
#   scripts/release-manifest.sh build <tag> <apk> <outdir>           copies the APK, writes .sha256 and androkern-update.json
#   scripts/release-manifest.sh notes <tag>                          CHANGELOG.md section of that version
# Manifest schema: docs/RELEASING.md. Needs: python3, sha256sum, and apksigner (Android build-tools) for `build`.
set -euo pipefail
cd "$(dirname "$0")/.."
GRADLE=app/build.gradle.kts

gradle_value() { sed -n "s/^ *$1 = \"\{0,1\}\([^\"]*\)\"\{0,1\} *$/\1/p" "$GRADLE" | head -1; }

cmd=${1:?usage: release-manifest.sh check-version|build|notes ...}; shift
case "$cmd" in
  check-version)
    tag=${1:?tag}; name=$(gradle_value versionName)
    [ "v$name" = "$tag" ] || { echo "tag $tag does not match versionName $name in $GRADLE" >&2; exit 1; }
    echo "ok: $tag" ;;
  notes)
    tag=${1:?tag}; v=${tag#v}
    awk -v v="$v" '$0 ~ "^## \\[?"v"\\]?( |$)" {on=1; next} /^## / {on=0} on' CHANGELOG.md ;;
  build)
    tag=${1:?tag}; apk=${2:?apk}; out=${3:?outdir}
    v=${tag#v}; code=$(gradle_value versionCode); appid=$(gradle_value applicationId)
    [ -f "$apk" ] || { echo "no APK at $apk" >&2; exit 1; }
    mkdir -p "$out"
    name="androkern-$v.apk"
    cp "$apk" "$out/$name"
    (cd "$out" && sha256sum "$name" > "$name.sha256")
    sha=$(sha256sum "$out/$name" | cut -d' ' -f1)
    size=$(stat -c %s "$out/$name")
    apksigner="${ANDROID_HOME:?}/build-tools/36.0.0/apksigner"
    [ -x "$apksigner" ] || apksigner=$(ls "${ANDROID_HOME:?}"/build-tools/*/apksigner | sort -V | tail -1)
    sigout=$("$apksigner" verify --print-certs "$out/$name" 2>&1 || true)
    cert=$(printf '%s\n' "$sigout" | tr -d '\r' | sed -n 's/^\(Signer #1\|V[0-9]* Signer\):* certificate SHA-256 digest: *//p' | head -1)
    [ ${#cert} -eq 64 ] || { echo "could not read the signing certificate digest (apksigner: $apksigner)" >&2; printf '%s\n' "$sigout" >&2; exit 1; }
    channel=stable; [[ "$tag" == *-beta.* ]] && channel=beta
    notes=$("$0" notes "$tag")
    [ -n "$notes" ] || { echo "CHANGELOG.md has no section for $v" >&2; exit 1; }
    minfrom=$(printf '%s\n' "$notes" | sed -n 's/^<!-- min-from: *\([0-9][0-9]*\) *-->$/\1/p' | head -1); minfrom=${minfrom:-1}
    changelog=$(printf '%s\n' "$notes" | grep -v '^<!-- min-from:')
    V="$v" CODE="$code" APPID="$appid" CH="$channel" NAME="$name" SHA="$sha" SIZE="$size" CERT="$cert" MINFROM="$minfrom" CHANGELOG="$changelog" \
    python3 - "$out/androkern-update.json" <<'PY'
import json, os, sys
e = os.environ
m = {"schema": 1, "applicationId": e["APPID"], "versionName": e["V"], "versionCode": int(e["CODE"]),
     "minFromVersionCode": int(e["MINFROM"]), "channel": e["CH"], "changelog": e["CHANGELOG"].strip(),
     "apk": {"name": e["NAME"], "sha256": e["SHA"], "size": int(e["SIZE"])}, "certSha256": e["CERT"]}
json.dump(m, open(sys.argv[1], "w"), indent=2, ensure_ascii=False)
PY
    ;;
  *) echo "unknown command $cmd" >&2; exit 2 ;;
esac
