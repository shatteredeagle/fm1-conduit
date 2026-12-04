# Releasing

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`; add a `## <version>` section to `CHANGELOG.md`.
2. Commit, then tag and push: `git tag v<version> && git push origin v<version>`.
3. The **Release** workflow tests, builds a signed APK, writes `latest.json` (the self-update feed) and publishes a GitHub Release with both.

## One-time setup: signing key
The release key lives outside the repo in `~/.config/fm1-conduit/` (`release.keystore`, `signing.env`, mode 0600).
**Back this folder up.** Every update must be signed with the same key; if it is lost, installed copies can never update.
Upload it to the repository's secrets once, yourself: `bash scripts/set-release-secrets.sh`.

## Self-update feed
Point Conduit (About > App update feed) at `https://github.com/<owner>/fm1-conduit/releases/latest/download/latest.json`.
This works only while the repository is **public**: a phone cannot download assets of a private repository. For a private
repository, host `dist/` (the folder `scripts/write-feed.sh` writes) somewhere reachable instead.

## First switch to a release-signed build
A phone running a debug-signed build cannot update to a release-signed one (Android refuses a different signature):
uninstall Conduit once and install the release APK. Library and history are lost; settings are re-entered.

## Local test of the update flow
`scripts/make-release.sh <dir>` builds a debug-signed APK and feed; serve the folder and enter its URL in About.
