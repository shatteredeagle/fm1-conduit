# FM-1 Conduit

<img src="assets/icon/conduit-icon-512.png" alt="FM-1 Conduit icon" width="96" align="right">

[![license](https://img.shields.io/badge/license-GPL--3.0-blue)](LICENSE)

Independent Android firmware manager for the M-VAVE FM-1 synthesizer. Not affiliated with M-VAVE.
Kotlin / Jetpack Compose; talks to the FM-1 over USB-MIDI SysEx using `android.media.midi` (no root, no special permissions).

**License:** GPL-3.0-or-later (see `LICENSE`). **Clean-room:** this code was written from public protocol descriptions (the community
FM-1 wiki) and our own captures. It contains no source from FM-1 Hub, Felucca's installer or other GPL projects.

## Features
- Device: reads the connected unit's identity; detects update mode (an interrupted install) and resumes it.
- Firmware: browse the community catalog (The Firmware Hub, CC BY 4.0; refreshed at most once a day), search and filter.
- Hash-verified download (SHA-256 against the catalog), local library, import your own `.fwsc` files.
- Install with preflight safety checks: wrong model, custom-over-custom, FM1 Open, flash-chip warnings, power reminder.
- One-tap return to stock V15 (accepts only the known V15 checksum).
- Update alerts for the firmware you installed; self-update from a feed (`scripts/make-release.sh`); add packages from a link or a GitHub release.
- In-app recovery guidance (from the community wiki's Recovery page).

## Layout
- `core/` pure Kotlin: SysEx framing, `.fwsc` parsing, update session state machine, preflight, catalog, package store. 25+ tests, including a strict mock FM-1.
- `app/` Android UI and the MIDI transport.
- `docs/PROTOCOL-NOTES.md` protocol facts and hardware findings.

## Build
`./gradlew :core:test :app:assembleDebug` (JDK 21, Android SDK 36). Optional real-data tests:
`FM1_TEST_FWSC=/path/FM-1_015.fwsc FM1_TEST_CATALOG=/path/catalog.json ./gradlew :core:test`.

## Safety
Flashing can leave a unit unresponsive if power or USB is cut mid-write. Keep the FM-1 powered. See the About tab for recovery steps.

## Releasing and self-update
`scripts/make-release.sh [outdir]` builds the APK and writes `latest.json` (`version`, `versionCode`, `url`, `sha256`, `size`, `notes`).
Host the folder (https, or plain http on your home network) and paste the address of `latest.json` into About > App update feed.
Updates must be signed with the same key as the installed app. Android may ask to allow installs from Conduit, and Play Protect may ask to scan the update.

## Not included (and why)
- **SMK-37 / other M-VAVE devices:** the firmware list has no installable packages for them, and there is no unit to test on.
- **Full flash backup:** needs the chip's ROM download mode (USB mass storage), a separate protocol. Use a computer tool such as M-Flasher.
- **Editor-data backup:** each firmware has its own undocumented protocol.
- **Fast install** (about 12 s instead of 20 s): small gain, nonzero risk.
- **Wireless (Bluetooth) flashing:** not possible with current firmware: the FM-1's Bluetooth is BLE-MIDI only, and the second update step runs in a tiny loader that has no Bluetooth.
