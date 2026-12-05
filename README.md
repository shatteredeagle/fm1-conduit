<p align="center">
  <img src="docs/banner.png" alt="FM-1 Conduit: firmware manager, safe switching, backups, editors and a built-in synth school for the M-VAVE FM-1" width="100%">
</p>

<p align="center">
  <a href="https://github.com/shatteredeagle/fm1-conduit/releases/latest"><img alt="latest release" src="https://img.shields.io/github/v/release/shatteredeagle/fm1-conduit?color=f5a524&label=release"></a>
  <a href="https://github.com/shatteredeagle/fm1-conduit/actions/workflows/ci.yml"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/shatteredeagle/fm1-conduit/ci.yml?label=CI"></a>
  <a href="LICENSE"><img alt="license GPL-3.0" src="https://img.shields.io/badge/license-GPL--3.0-blue"></a>
  <img alt="Android 10 and up" src="https://img.shields.io/badge/Android-10%2B-3fb68b">
  <img alt="Kotlin and Jetpack Compose" src="https://img.shields.io/badge/Kotlin-Compose-7f52ff">
</p>

**FM-1 Conduit** is an independent Android app for the **M-VAVE FM-1** synthesizer. Plug the FM-1 into your phone with a USB cable and you can
install and switch firmware safely, back up and restore your own sounds, open each firmware maker's editor, and learn music and synthesis with lessons the
FM-1 plays for you. It is not made by or affiliated with M-VAVE.

> **Heads up:** flashing firmware can leave a unit unresponsive if power or USB is cut mid-write. Keep the FM-1 charged or on its own power, and read
> [Staying safe](#staying-safe).

## Screenshots

<table>
  <tr>
    <td align="center" width="33%"><img src="docs/screenshots/home.png" alt="Home: the connected unit, quick switch and editors"><br><sub><b>Home</b><br>The connected unit, quick switch, editors</sub></td>
    <td align="center" width="33%"><img src="docs/screenshots/browse.png" alt="Browse: popular and new firmware shelves"><br><sub><b>Browse</b><br>Hundreds of community firmwares</sub></td>
    <td align="center" width="33%"><img src="docs/screenshots/firmware.png" alt="A firmware page with an Install button"><br><sub><b>Firmware page</b><br>Details, links, one-tap install</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/editor.png" alt="The SLOOP editor running inside Conduit and connected to the unit"><br><sub><b>Editors inside the app</b><br>The maker's own editor, live on your unit</sub></td>
    <td align="center"><img src="docs/screenshots/learn.png" alt="The Learn tab: lessons on music and how a synth works"><br><sub><b>Learn</b><br>Short lessons, 10 minutes or less</sub></td>
    <td align="center"><img src="docs/screenshots/lesson.png" alt="An animated diagram of an ADSR envelope"><br><sub><b>Animated lessons</b><br>Diagrams you can play and scrub</sub></td>
  </tr>
</table>

## What it does

**Firmware**
- Browse and search a catalog of 390+ community firmwares ([The Firmware Hub](https://thefirmwarehub.com), CC BY 4.0), sorted by popularity, newest or recently updated.
- Every download is checked against its published **SHA-256** before anything is written. You can also import a `.fwsc` file, or add one from a link or a GitHub release.
- **Switching between two custom firmwares goes through stock V15 automatically**, with both packages downloaded and verified first. A direct custom-to-custom install can leave a unit unresponsive; this does not. If the second write fails, the unit stays on working stock firmware, with a retry.
- One-tap **return to stock V15** (accepts only the known V15 checksum), and **Restore factory voices** if stock presets look scrambled after leaving a custom firmware.
- An interrupted install is detected (the unit waits in update mode) and **resumed** from where it was.

**Your data**
- **Back up** your sounds, songs, settings and samples from **GR!MM, JIANT and SLOOP**. Backups are read-only, and every object is read twice and checked against the unit's own checksum.
- **Restore a GR!MM backup**: Conduit first saves a safety copy of what is on the unit, writes each object, reads it back and compares, and offers to put the safety copy back if anything fails. Samples are never touched.
- A warning before you leave a custom firmware says what will be lost or look scrambled, and offers *Back up first* where Conduit can read that firmware.

**Editors**
- Open the firmware maker's own web editor (GR!MM, SLOOP, JIANT FM and about a hundred more) **inside Conduit**, with the unit's USB-MIDI port handed to it. Imports and exports use the system file picker.
- Built-in editors for GR!MM, SLOOP and JIANT are vetted; any other site asks you to confirm once. See [Security](#security).

**Learn**
- A Learn tab with 17 short lessons: *music basics* (note, scale, chord, beat and measure, rhythm, melody, sequences) and *how a synth works* (waveforms, envelope, filter, LFO, FM, effects, MIDI). Each has animated diagrams, a demo the FM-1 plays over MIDI, a check question and its sources. Facts were checked against primary sources.

**Keeping up to date**
- Daily alerts when a newer build of the firmware you installed is listed, and when a new Conduit release is out. **Settings, Check for updates** installs the latest signed release.

## Install

1. On your phone, open the [latest release](https://github.com/shatteredeagle/fm1-conduit/releases/latest) and download `conduit-<version>.apk`.
2. Open it. Android asks once to allow installs from your browser or file manager; Google Play Protect may ask to scan the app, choose *Install anyway*.
3. After that, updates come from inside the app: **Settings, Check for updates**.

**You need:** an Android 10 or newer phone with USB host support, a USB data cable (not a charge-only one, with an OTG adapter if your phone needs one), and an FM-1 switched on.
Conduit needs no root and no special permissions: it uses Android's own MIDI service.

## Staying safe

- Keep the FM-1 charged or on its own USB power. It can be on a charger and connected to the phone at once. Don't unplug anything during a write (about a minute).
- If a unit won't start: hold **OCT−** while switching it on. It then waits for an update over USB, and Conduit can install V15 or any firmware.
- Conduit warns if the phone's battery is low, warns about flash-chip mismatches, and refuses installs that don't fit (wrong model, FM1 Open over a custom firmware).
- Full flash backups need the chip's ROM download mode (it shows up as a USB disk); that is a computer-side job, for example with M-Flasher.

## Security

The editors are web pages written by firmware makers, so Conduit treats them as untrusted:
- A page can send only ordinary playing messages and its own firmware's editor protocol to the unit. The firmware-update trigger and the base erase/write/update messages are blocked in both directions, and if the unit ever asks for update data while an editor is open, the editor is closed.
- Only the editor's own page, in its main frame, can use the MIDI bridge. Other frames, third-party scripts and other sites cannot.
- Editors for GR!MM, SLOOP and JIANT FM are built in; any other editor site asks for your confirmation once.
- Backup files are plain JSON with a checksum per object, and a restore refuses a file whose checksums do not match.

The editor feature went through a dedicated security review before release 0.4.2. Please report anything else through a GitHub issue, or privately through a GitHub security advisory.

## How it works

Conduit talks to the FM-1 over USB-MIDI SysEx using `android.media.midi`. The update protocol, the editors' read protocols and the lesson player are written from public protocol descriptions and our own captures; see [`docs/PROTOCOL-NOTES.md`](docs/PROTOCOL-NOTES.md).

```
core/   pure Kotlin: SysEx framing, .fwsc parsing, update session state machine, preflight and safety rules,
        catalog, package store, backups and restore, MIDI policy for editors, the Learn lesson model and demo player
app/    Android UI (Jetpack Compose), the MIDI transport, services, the in-app editor bridge
docs/   PROTOCOL-NOTES.md, LEARN-FORMAT.md, RELEASING.md
```

The `core` module is covered by 150+ unit tests, including a strict simulated FM-1 that checks every frame, and simulated GR!MM, SLOOP and JIANT units for backups and restore.

## Build

```
./gradlew :core:test :app:assembleDebug        # JDK 21, Android SDK 36
```

Optional tests against real data: `FM1_TEST_FWSC=/path/FM-1_015.fwsc FM1_TEST_CATALOG=/path/catalog.json ./gradlew :core:test`.
Debug builds install next to the real app (`fm1.conduit.debug`). Releases are built and signed by GitHub Actions when a `v*` tag is pushed; see [`docs/RELEASING.md`](docs/RELEASING.md).

## Not included

- **SMK-37 and other M-VAVE devices:** there are no installable packages for them in the firmware list, and no unit to test on.
- **Restore for JIANT and SLOOP** (backups exist, restore is planned) and **GR!MM sample restore** (samples are read but never written back).
- **Bluetooth flashing:** not possible with current firmware; the FM-1's Bluetooth is BLE-MIDI only and the second update step runs in a tiny loader without Bluetooth.
- **iOS:** not built.

## Credits and licences

- **Conduit:** GPL-3.0. Clean-room: no source from FM-1 Hub, Felucca's installer or other GPL projects. See [`NOTICE.md`](NOTICE.md).
- **Firmware list:** [The Firmware Hub](https://thefirmwarehub.com), CC BY 4.0. Descriptions and pictures belong to their makers.
- **Stock firmware V15 and its factory voices:** © M-VAVE, redistributed under Apache-2.0 by their open [FM1 Open](https://github.com/m-vave/fm1_open) project.
- **Editors and firmware:** each belongs to its maker (GR!MM, SLOOP, JIANT FM, Felucca and many more); Conduit only opens their pages and installs their published packages.
- **Font:** Space Grotesk, © The Space Grotesk Project Authors, SIL OFL 1.1.

M-VAVE and FM-1 are trademarks of their respective owners.
