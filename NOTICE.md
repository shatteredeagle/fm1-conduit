# Notices

FM-1 Conduit is Copyright (C) 2026 shatteredeagle and licensed under the GNU General Public License v3.0 (see `LICENSE`).

It is an independent project and is **not affiliated with or endorsed by M-VAVE**. "FM-1" and "M-VAVE" are used only to name the hardware this app works with.

## Clean-room
The code was written from public protocol descriptions (the community FM-1 wiki) and captures taken from a real unit.
It contains no source code from FM-1 Hub, Felucca's installers or other GPL projects.

## Data and content it uses at runtime (not bundled)
- **Firmware list:** The Firmware Hub, https://thefirmwarehub.com, licensed CC BY 4.0. The app shows this attribution (About tab, firmware list) and fetches the list at most once a day. Card texts and pictures belong to their makers.
- **Firmware packages** are downloaded from their makers' releases and checked against the SHA-256 in the list. Each keeps its own license.
- **m-bootloader** (c) 2026 Julius Vitkauskas, MIT, https://github.com/jvitkauskas/m-bootloader. Its FM-1 installer package is downloaded from the project's releases when you choose to install it and checked against the release's SHA-256; it is not bundled. Conduit's code was written from the project's public specification of the update protocol, not copied from it.
- **Stock firmware V15** is (C) M-VAVE and redistributed by M-VAVE's FM1 Open project under Apache-2.0; it is downloaded, not bundled.

## Libraries
AndroidX (Jetpack Compose, WorkManager, Lifecycle, Activity), Kotlin and kotlinx.coroutines / kotlinx.serialization: Apache-2.0.

## Fonts
Space Grotesk (c) 2020 The Space Grotesk Project Authors, SIL Open Font License 1.1 (`third_party/OFL-SpaceGrotesk.txt`), bundled for headings.

## Factory voices
`app/src/main/assets/v15_factory_voices.bin` is the 128 factory voices of M-VAVE's official V15 firmware (16 KiB, SHA-256 `ecad0b86...`), taken from the official package that M-VAVE redistributes in its open FM1 Open project. The restore procedure (flash region and commands) follows M-VAVE's FM1 Open workbench (GPL-3.0 with SDK linking exception); no code was copied.
