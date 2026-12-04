#!/usr/bin/env bash
# Local debug-signed build + feed (for testing self-update). Real releases come from the GitHub Release workflow.
# Usage: scripts/make-release.sh [outdir]
set -euo pipefail
cd "$(dirname "$0")/.."
./gradlew --no-daemon :core:test :app:assembleDebug -q
scripts/write-feed.sh app/build/outputs/apk/debug/app-debug.apk "${1:-dist}"
