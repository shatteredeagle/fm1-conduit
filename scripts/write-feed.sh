#!/usr/bin/env bash
# Copy an APK into <outdir> as conduit-<version>.apk and write the self-update feed latest.json next to it.
# Usage: scripts/write-feed.sh <apk> [outdir]     (version comes from app/build.gradle.kts)
set -euo pipefail
cd "$(dirname "$0")/.."
APK_IN="${1:?usage: write-feed.sh <apk> [outdir]}"; OUT="${2:-dist}"
VER=$(grep -oP 'versionName = "\K[^"]+' app/build.gradle.kts)
CODE=$(grep -oP 'versionCode = \K[0-9]+' app/build.gradle.kts)
mkdir -p "$OUT"
APK="$OUT/conduit-$VER.apk"; cp "$APK_IN" "$APK"
SHA=$(sha256sum "$APK" | cut -d' ' -f1); SIZE=$(stat -c %s "$APK")
# release notes = this version's section of CHANGELOG.md
NOTES_FILE="$OUT/release-notes.md"
awk -v v="$VER" '/^## /{p=($2==v)} p' CHANGELOG.md > "$NOTES_FILE"
[ -s "$NOTES_FILE" ] || echo "FM-1 Conduit $VER" > "$NOTES_FILE"
NOTES=$(sed '1d' "$NOTES_FILE" | tr '\n' ' ' | head -c 500 | sed 's/\\/\\\\/g; s/"/\\"/g')
cat > "$OUT/latest.json" <<JSON
{"version":"$VER","versionCode":$CODE,"url":"conduit-$VER.apk","sha256":"$SHA","size":$SIZE,"notes":"$NOTES"}
JSON
echo "wrote $APK, $OUT/latest.json, $NOTES_FILE (version $VER, code $CODE)"
