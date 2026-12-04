#!/usr/bin/env bash
# One-time: upload the release signing key to this repository's GitHub Actions secrets.
# Run it yourself (it sends your private key, encrypted, to GitHub):   bash scripts/set-release-secrets.sh
# Reads ~/.config/fm1-conduit/release.keystore and signing.env (created outside the repo, mode 0600).
# BACK UP THAT FOLDER: if the key is lost, installed copies of Conduit can no longer be updated.
set -euo pipefail
REPO="${1:-shatteredeagle/fm1-conduit}"; DIR="$HOME/.config/fm1-conduit"
[ -f "$DIR/release.keystore" ] && [ -f "$DIR/signing.env" ] || { echo "missing $DIR/release.keystore or signing.env"; exit 1; }
. "$DIR/signing.env"
base64 -w0 "$DIR/release.keystore" | gh secret set CONDUIT_KEYSTORE_B64 --repo "$REPO"
printf %s "$CONDUIT_KEYSTORE_PASSWORD" | gh secret set CONDUIT_KEYSTORE_PASSWORD --repo "$REPO"
printf %s "$CONDUIT_KEY_ALIAS" | gh secret set CONDUIT_KEY_ALIAS --repo "$REPO"
printf %s "$CONDUIT_KEY_PASSWORD" | gh secret set CONDUIT_KEY_PASSWORD --repo "$REPO"
gh secret list --repo "$REPO"
