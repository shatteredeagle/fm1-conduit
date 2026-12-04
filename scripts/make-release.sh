#!/usr/bin/env bash
# Build the APK and write the self-update feed.  Usage: scripts/make-release.sh [outdir]
# Serve <outdir> over https (or http on the home network) and put the URL of latest.json in Conduit's About tab.
set -euo pipefail
cd "$(dirname "$0")/.."
OUT="${1:-dist}"
VER=$(grep -oP 'versionName = "\K[^"]+' app/build.gradle.kts)
CODE=$(grep -oP 'versionCode = \K[0-9]+' app/build.gradle.kts)
./gradlew --no-daemon :core:test :app:assembleDebug -q
mkdir -p "$OUT"
APK="$OUT/conduit-$VER.apk"
cp app/build/outputs/apk/debug/app-debug.apk "$APK"
SHA=$(sha256sum "$APK" | cut -d' ' -f1)
SIZE=$(stat -c %s "$APK")
NOTES="${NOTES:-$(awk '/^## /{n++} n==1 && !/^## /' CHANGELOG.md | head -c 600 | tr '\n' ' ' | sed 's/"/\\"/g')}"
cat > "$OUT/latest.json" <<JSON
{"version":"$VER","versionCode":$CODE,"url":"conduit-$VER.apk","sha256":"$SHA","size":$SIZE,"notes":"$NOTES"}
JSON
echo "wrote $APK and $OUT/latest.json (version $VER, code $CODE)"
