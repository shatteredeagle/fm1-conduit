# Changelog

## Unreleased

## 0.5.8
- More maker video lessons on firmware pages: JIANT FM (the maker's 37-minute full tutorial and an 11-minute introduction), GR!MM (the maker's 1 hour 14 minute V2.0 tutorial, with chapters) and Mutable Dreams (the maker's 1.0, 1.1 and 1.2 videos) and Skiff (the maker's 21-part "Learn Skiff" series, 1.5 to 3.5 minutes each, plus a 1.2 tour). Each was checked against the maker's own channel and allows embedding. Community videos you picked are there too, each marked with its channel: SLOOP, GR!MM, Melodee, X0X and KARMA, plus two getting-started videos in Settings. The newest firmware version may have changed since a video was made.

## 0.5.7
- Video lessons from firmware makers, played inside the app. A firmware's page in Browse now shows a "Video lessons" block when we have one: the first is GHOULBOX's 15 short lessons (about 3 to 4.5 minutes each), with Previous and Next. It uses YouTube's own player, so nothing is downloaded or stored and it needs a connection. The list is hand-picked (assets/firmware_videos.json); the 14 catalog firmwares that already link a video open it in the same player. Tested on a real phone.
- Learn moved out of the bottom bar into Settings, under Music school. The lessons are unchanged.

## 0.5.6
- No changes. A version bump to test the in-app update from 0.5.5 (Settings, Check for updates).

## 0.5.5
- Updating from inside the app: the screen and the message now explain Google Play Protect's "Harmful app blocked" step. Install anyway is hidden under More details (the big Got it button cancels), and Android then asks for your fingerprint or PIN. Found by running the updater on a real phone: the update only stalled at that step.

## 0.5.4
- Switching between custom firmwares: if you installed m-bootloader with Conduit, the review screen now says how to skip the stock V15 step (PLAY at power-on, MIDI mode, then install again: one write). Tested on a real FM-1: Mutable Dreams 2.4 to Felucca 1.8.4 in one write from MIDI mode, and m-bootloader stayed.

## 0.5.3
- Conduit recognises a unit in m-bootloader's MIDI mode (the one that opens by itself when the firmware cannot start). Home shows "m-bootloader 3.1" instead of "an install was interrupted", the advice says what to do, and installing any firmware from there keeps m-bootloader. Only a device named exactly "FM-1 Update" is ever asked the extra question. Tested on a real FM-1 with m-bootloader 3.1.

## 0.5.2
- **m-bootloader** (Settings, Bootloader): install Julius Vitkauskas's open-source bootloader from the app. Conduit lists the published releases, offers the latest stable one first (pre-releases are behind a checkbox), downloads it and checks its SHA-256 before anything is sent. It needs the unit on stock V15, and it writes the boot area, which nothing else in Conduit does. Tested on a real FM-1: installed 3.1 from stock V15, and the bootloader's recovery menu opened with PLAY at power-on.
- The install result says how to check it: PLAY at power-on opens the recovery menu; REC gives a blank-screen download mode.
- The recovery steps now mention m-bootloader's REC (download mode) and PLAY (recovery menu) keys.

## 0.5.1
- **Learn lessons are shorter.** All 17 lessons were cut to the essentials, about a third to a half of the earlier length. Definitions, the "On the FM-1" notes and the check questions stay.
- Lessons no longer explain naming in other languages or other countries.
- Points still being checked sit in a collapsed "Still being checked" row at the bottom of each lesson.

## 0.5.0
- **Restore a GR!MM backup** (Library, Backups, Restore): replaces the unit's settings, slots A to D and 64 sounds from a Conduit backup. Conduit first saves a safety copy of what is on the unit, writes each object, reads it back and compares, and offers to restore the safety copy if anything fails. Samples are never touched. Verified on a real unit: after a restore, a fresh backup was identical to the one restored.
- **Learn tab**: 17 short lessons (music basics and how a synth works) with animated diagrams and demos played on the FM-1 over MIDI. Each lesson that has a matching feature on the FM-1 ends with an "On the FM-1" note, checked against the official manual.
- Search treats "!" as "i", so "grimm" finds GR!MM.
- Search now finds beta firmware (such as OFFWORLD) even while "Hide beta firmware" is on. The shelves still hide it.
- The leaving-a-custom-firmware warning no longer names the wrong firmware when several share one identity (SLOOP, Hortator, FMDj).
- Home re-checks the unit after a backup or restore instead of saying "waiting for it to answer".

## 0.4.2
- **Back up this unit** now covers GR!MM, JIANT and SLOOP (read-only; each object is read twice and checked against the unit's own checksum). The editors take a backup first for all three.
- Warning before leaving a custom firmware: says what will be lost or look scrambled, offers **Back up first** when Conduit can read that firmware, and points to Restore factory voices.
- Editors from sites Conduit has not vetted (everything except GR!MM, SLOOP and JIANT FM) ask for your confirmation once per site before they can touch the unit.
- **Editor security hardening.** An editor page can now only send ordinary playing messages and its own firmware's editor protocol to the unit (a strict filter that cannot be bypassed by splitting messages); the firmware-update trigger and the base erase/write/update messages are blocked in both directions, and if the unit ever asks for update data while an editor is open the editor is closed. Only the editor's own page can use the MIDI bridge (not other frames or third-party scripts). Closing, rotating or crashing no longer leaves the MIDI port held or notes stuck, and file saving is size-limited.

## 0.4.1
- The app update feed is built in: no field to fill in. Settings has **Check for updates** and **Open GitHub** buttons, and the daily alert now also tells you when a new Conduit version is out.

## 0.4.0
- **Firmware editors inside Conduit.** Home shows "Open the <firmware> editor" for the firmware on the unit (116 firmwares in the list have one). The maker's own web editor opens full-screen with the unit's USB-MIDI port handed to it, only that page may use it, and exports and imports work through the system file picker. Tested with GR!MM, SLOOP and JIANT. For GR!MM, Conduit makes a read-only backup first. Installs, backups and restores are blocked while an editor is open.
- **Restore factory voices** (stock V15 only): rewrites the unit's four voice banks with M-VAVE's factory voices. Fixes scrambled preset names after leaving a custom firmware, which the unit's own Reset Patches does not. Offered on Home when the unit runs stock V15, and after Return to stock. The data is checked against M-VAVE's published SHA-256 before anything is written, and nothing is written unless the unit reports stock V15.
- **Back up this unit** (GR!MM): reads the unit's settings, slots A to D, 64 sounds and sample slots over USB and saves them as a checkable file under Library, Backups, with Export. Read-only: nothing on the unit changes. Every item is read twice and must match. SLOOP and JIANT backups and any restore are planned, not built.
- Firmware search ignores punctuation and case ("grimm" finds GR!MM).
- Test builds (`debug`) now install next to the real app.

## 0.3.0
- Graphite theme to match the icon (no more beige). Redesigned layout: three tabs (Home, Browse, Library) with Settings behind the gear. Home shows the unit's state with one main action, quick switch between firmware you've used, and recent activity. Browse has Popular and New shelves, slim list rows, and a sort/filter sheet. Firmware pages have a coloured header and a fixed install bar. Installs are now full-screen (Review, Install, Done) instead of dialogs.

## 0.2.0
- **Switching between custom firmwares is now automatic and safe.** A direct custom-to-custom install can leave the unit unresponsive, so Conduit installs stock V15 first, waits until the unit answers as stock, then installs your choice. Both packages are downloaded and verified before anything is written. If the second write fails it retries twice, then stops on working stock firmware with Retry / Stay on stock. An interrupted switch resumes from the hop it was on.
- Firmware list can be sorted: most popular, newest, recently updated, A to Z (remembered).
- New look: colours from the app icon, Space Grotesk headings, device status card with a live LED, status pill on every tab, redesigned firmware cards and detail page, install dialog with Check / Stage / Write / Verify steps.

## 0.1.3
- New app icon, "Keys & Pins" (a chip with piano keys): adaptive icon with a monochrome layer for Android's themed icons, a matching notification icon, and a 512 px store image in `assets/icon/`.

## 0.1.2
- First public release. Removed a personal home-network hostname that was a built-in default and replaced a real-looking test address with a neutral one. No functional changes.

## 0.1.1
- **Update alerts:** daily check (respects the catalog's once-a-day rule) tells you when a newer build of the firmware you installed is listed, or when it was dropped from the list. History is checked against the unit's reported identity, so installs made with other tools never cause false alerts.
- **Self-update:** Conduit can update itself from a small JSON feed (`scripts/make-release.sh` writes it). Downloads are size-capped and SHA-256 verified; Android's installer asks for confirmation. Verified on a real phone.
- **More sources:** add a package from an https link (optionally with its SHA-256) or from a GitHub release; GitHub's published digest is used when present. Anything not on the verified list is flagged before install.
- Firmware pages: Hide-beta filter, "Installed" / "Update available" badges, links to cheat sheet, browser demo and video; search ranks name matches first.
- Result notification when an install finishes or needs attention while the app is in the background.
- Hardening from an independent code review: installs run in an app-wide scope and Back is blocked during a write, so leaving the screen can never cancel a committed write; the device probe pauses during installs; a lost final reply no longer fails a finished install; unrelated MIDI gear that appears mid-install is never given firmware; URL policy only trusts real private IPv4 literals; redirects are re-checked and https never downgrades; downloads are size-capped and use unique temp files; stale progress can't overwrite a newer screen.
- Power advice: the FM-1 warning now says it can be on its own power and connected to the phone at the same time. The phone's charge is checked: warning below 20%, stop below 10% when not charging.
- Fixed: About showed a hardcoded version; plain-http feeds on the home network were blocked by Android's default network policy.

## 0.1.0 (unreleased)
First working version, tested on an FM-1 running stock V15 with a Galaxy S26 Ultra.
- Reads the FM-1's identity over USB-MIDI; finds and resumes units parked in update mode.
- Firmware catalog from The Firmware Hub with search, filters, details and links to each maker.
- Hash-verified downloads, local library, `.fwsc` import.
- Full two-step install with preflight checks, progress, resume, and one-tap return to stock V15.
- Verified on hardware: installing stock V15 onto a unit parked in another firmware's update loader.
- Recovery: automatic reconnect and re-serve (up to 3 tries) if the link drops or the loader stalls; install journal that survives an app restart; state-specific advice for every failure; ROM download mode detection; device picker for units that appear under another name; phone battery/charging check; foreground service while writing; shareable install report.
- Recognises units that rename themselves after install (custom firmwares), without probing unrelated MIDI gear.
- Verified on hardware: SLOOP, AMB-1 and OberVave each installed and returned to stock V15.
- Known gaps: no editor-data backup, flash-chip detection on stock units, foreground service for background installs.
