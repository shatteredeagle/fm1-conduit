# Protocol notes (clean-room)

Policy: this codebase is our own. Do NOT read or copy source from FM-1 Hub, Felucca installer, or other GPL code.
Spec inputs: community wiki prose (facts only), our own captures from the real unit.

Unconfirmed assumptions to verify with a real capture: len24 endianness, checksum scope, 0x11/0x30 body layouts.
Known facts: SysEx F0..F7, pack7 LSB-first, device pulls package via cmd 0x30 reads (<=512 B), upgrade cmd F0 22 24 35 7F F7,
unit re-enumerates in update mode (new port name `ota-FM-1...`), waits: 2 s after upgrade cmd, 8 s receive timeout.

## Hardware capture 2026-12-04 (FM-1 on V15, Galaxy S26 Ultra over USB-OTG)
Android sees MIDI device "FM-1" (1 in, 1 out). Our identity request (cmd 0x11, empty body, chk FF) got a reply.
Raw reply (41 B, exact from logcat): F0 00 32 45 58 01 00 00 23 4D 5A 44 79 05 26 4C 1A 00..00 20 06 F7
Decoded: cmd 0x11, body = "FM-1_015" + 19x00 (27 bytes)
- Header 00 59 + cmd confirmed. len24 = 0x00001B little-endian = body length 27 (my big-endian guess was wrong).
- Checksum CONFIRMED: ~sum(body) & 0xFF (the decoder accepts the real reply; my earlier hand-read of the tail bytes was a transcription error).
- Single callback delivered the whole SysEx at once (no splitting seen at ~42 bytes).

## Dry run on real hardware, 2026-12-04 (FM-1 on stock V15, package 386DX 2.0, 609,386-byte logical image)
Host sent `F0 22 24 35 7F F7` after identity read, waited 2 s, then served the device's 0x30 read requests.
- The unit pulled the whole logical image (mostly 512-byte reads, plus a few larger early/late reads), every answer accepted
  (no ignored frames, no stalls); read framing (header echoed + data, body length = data + 8) is CONFIRMED.
- It then asked "success?" at 0xE0000000 (length 8). We deliberately did not answer: unit kept running, identity still FM-1_015.
- Step 2 (loader reads, 0xF0000000 success, re-enumeration, identity after install) is still unverified on hardware.

## Findings from the first real installs (2026-12-04)
1. **Dry run is not a no-op.** After the unit asked "success?" at 0xE0000000 and we never answered (and closed the port),
   it still staged the loader and rebooted into update mode ("ota-FM-1_900", USB 1209:0002 "386DX 386DX FM-1" for the 386DX
   package's loader). Nothing in the app flash was written, but the unit was parked in update mode until finished.
   The UI no longer offers a test run.
2. **Step 2 needs its own upgrade message.** The loader answers identity (`ota-...`) but sits idle until the host sends
   `F0 22 24 35 7F F7` to it; then (after the 2 s wait) it starts sending read requests. Without it: no requests, "stalled".
3. **A stock V15 package can be served to a custom firmware's loader.** The 386DX loader wrote stock V15 and the unit rebooted
   into FM-1_015 (verified by identity). ~700 KB, about 20 s on the wire.
4. USB ids can't tell a loader from a running custom firmware (both 1209:0002). The identity reply decides:
   `ota-` prefix = loader.
5. After a reboot Android may still list the vanished loader; opening it throws "device does not exist". Treat as retry.
6. Not yet verified on hardware: the final identity verification phase (the run that finished V15 hit bug 5 at that point).

## Custom firmware round trips, 2026-12-04 (all verified on the real unit, V15 -> X -> V15)
| Firmware | Reported identity | Install | Return to V15 |
| --- | --- | --- | --- |
| SLOOP 2.8.5 (FM-1_900) | FM-1_900 | ok, ~20 s write | ok |
| AMB-1 1.3.3 (FM-1_7010303) | FM-1_701 (shortened, name + first 3 digits) | ok | ok |
| OberVave 3.7 (FM-1_9537) | FM-1_9537 | ok | ok |
Findings:
- Custom firmwares rename themselves to the OS (SLOOP: "Hügelton Instruments Felucca", USB 1209:0001). Recognition is by known
  USB ids/names plus "any device that newly appears during an install", then the identity reply decides.
- Some firmwares answer a shortened identity; verification accepts name + prefix (see `Identities.matches`).
- A same-version reinstall of stock V15 is refused by the unit in step 1 (it stops asking before "success?"): harmless.
- Catalog `chip`: `old` = knows only the first units' flash chip (0x856014; does not write flash on 0xB36014 units);
  `new` = knows both; `any` = either. Source: The Firmware Hub knowledge base.
- Rescue: holding OCT- while switching on makes the unit wait for an update over USB (Hub knowledge base).
- Foreground service (specialUse) keeps the process alive during a write (verified: isForeground=true).
