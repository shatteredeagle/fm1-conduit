package fm1.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateSessionTest {
    private val fast = Timing(identityMs = 500, afterUpgradeMs = 100, receiveMs = 3000, keepOpenMs = 200, deviceAppearMs = 20_000, returnMs = 20_000)

    @Test fun packageIdentityAndLogicalImage() {
        val p = makePackage("FM-1_910", 4000)
        assertEquals("FM-1_910", p.product); assertEquals("FM-1", p.model)
        assertEquals(4000 - 20, p.logical.size)
    }

    @Test fun happyPath() = runTest {
        val pkg = makePackage("FM-1_910")
        val dev = MockFm1(backgroundScope, pkg, "FM-1_015").also { it.start() }
        val events = ArrayList<UpdateEvent>()
        val r = UpdateSession(dev, pkg, timing = fast) { events += it }.run()
        assertEquals(UpdateResult.Success("FM-1_910", true), r)
        assertEquals(1, dev.committedCount); assertEquals(0, dev.rejectedAnswers); assertEquals(1, dev.loaderUpgradeCount)
        assertTrue(dev.step1Reads > 0 && dev.step2Reads > 0)
        assertEquals(pkg.logical.size.toLong(), events.filterIsInstance<UpdateEvent.Progress>().last().done)
        assertTrue(events.filterIsInstance<UpdateEvent.PhaseChanged>().map { it.phase }.containsAll(listOf(Phase.STAGING, Phase.WRITING, Phase.VERIFYING, Phase.DONE)))
    }

    @Test fun unitThatRenamesItselfAfterInstallIsStillFound() = runTest {
        val pkg = makePackage("FM-1_910")
        for (renamed in listOf(DeviceDesc("Hügelton Instruments Felucca", 0x1209, 0x0001),   // known family
                               DeviceDesc("Mystery Synth", 0xABCD, 0x0001))) {                 // unknown: found because it is new
            val dev = MockFm1(backgroundScope, pkg, "FM-1_015").also { it.postInstallDesc = renamed; it.start() }
            assertEquals(UpdateResult.Success("FM-1_910", true), UpdateSession(dev, pkg, timing = fast).run(), renamed.name)
        }
    }

    @Test fun bystanderMidiGearIsNeverProbedBeforeTheUnitDisappears() = runTest {
        val pkg = makePackage("FM-1_910")
        val dev = MockFm1(backgroundScope, pkg, "FM-1_015").also {
            it.bystander = DeviceDesc("USB Keyboard", 0x0763, 0x0001, id = 999); it.start() }
        val r = UpdateSession(dev, pkg, timing = fast).run()
        assertEquals(UpdateResult.Success("FM-1_910", true), r)
        assertEquals(0, dev.bystanderOpened)
    }

    @Test fun lostFinalSuccessReplyStillCompletes() = runTest {
        val pkg = makePackage("FM-1_910")
        val dev = MockFm1(backgroundScope, pkg, "FM-1_015").also { it.dieBeforeFinalAnswer = true; it.start() }
        assertEquals(UpdateResult.Success("FM-1_910", true), UpdateSession(dev, pkg, timing = fast).run())
    }

    @Test fun newKeyboardListedBeforeAnUnrecognisableLoaderNeverGetsTheFirmware() = runTest {
        val pkg = makePackage("FM-1_910")
        val dev = MockFm1(backgroundScope, pkg, "FM-1_015").also {
            it.loaderDesc = DeviceDesc("Mystery Updater", 0xABCD, 0x0009)                 // not recognisable by name or ids
            it.lateBystander = DeviceDesc("USB Keyboard", 0x0763, 0x0001, id = 999)       // appears first in the device list
            it.start()
        }
        val r = UpdateSession(dev, pkg, timing = fast).run()
        assertEquals(UpdateResult.Success("FM-1_910", true), r)
        assertFalse(dev.bystanderGotUpgrade)                                              // never sent the upgrade/firmware
        assertTrue(dev.bystanderSends <= 4)                                               // only identity probes, then rejected
    }

    @Test fun wrongModelIsRefusedBeforeAnyWrite() = runTest {
        val pkg = makePackage("SMK-37 Pro_016")
        val dev = MockFm1(backgroundScope, pkg, "FM-1_015").also { it.start() }
        val r = UpdateSession(dev, pkg, timing = fast).run()
        assertIs<UpdateResult.Refused>(r)
        assertTrue(r.problems.any { it.code == "wrong-model" })
        assertEquals(0, dev.upgradeCount)
    }

    @Test fun customOverCustomRefusedButStockAllowed() = runTest {
        val custom = makePackage("FM-1_910")
        val dev = MockFm1(backgroundScope, custom, "FM-1_900").also { it.start() }
        val r = UpdateSession(dev, custom, timing = fast).run()
        assertIs<UpdateResult.Refused>(r); assertEquals(0, dev.upgradeCount)
        assertTrue(r.problems.any { it.code == "custom-over-custom" })

        val stock = makePackage("FM-1_015", seed = 9)
        val dev2 = MockFm1(backgroundScope, stock, "FM-1_900").also { it.start() }
        assertEquals(UpdateResult.Success("FM-1_015", true), UpdateSession(dev2, stock, timing = fast).run())
    }

    @Test fun dryRunCommitsNothing() = runTest {
        val pkg = makePackage("FM-1_910")
        val dev = MockFm1(backgroundScope, pkg, "FM-1_015").also { it.start() }
        val r = UpdateSession(dev, pkg, dryRun = true, timing = fast).run()
        assertIs<UpdateResult.DryRunOk>(r)
        assertEquals("FM-1_015", r.identity)
        assertEquals(0, dev.committedCount); assertEquals(0, dev.step2Reads)
        assertEquals("FM-1_015", dev.identity)
    }

    @Test fun stallDuringWriteIsResumable() = runTest {
        val pkg = makePackage("FM-1_910")
        val dev = MockFm1(backgroundScope, pkg, "FM-1_015").also { it.stallStep2After = 3; it.start() }
        val r = UpdateSession(dev, pkg, timing = fast, maxRetries = 1).run()
        assertIs<UpdateResult.Failed>(r)
        assertEquals(Phase.WRITING, r.phase); assertTrue(r.resumable)
    }

    @Test fun resumeFromUpdateMode() = runTest {
        val pkg = makePackage("FM-1_910")
        val dev = MockFm1(backgroundScope, pkg, "FM-1_015").also { it.start(inLoader = true) }
        runCurrent() // let the unit enumerate before the app looks
        val r = UpdateSession(dev, pkg, timing = fast).run()
        assertEquals(UpdateResult.Success("FM-1_910", true), r)
        assertEquals(0, dev.upgradeCount)
    }

    @Test fun cablePulledMidWriteRecoversAutomatically() = runTest {
        val pkg = makePackage("FM-1_910")
        val dev = MockFm1(backgroundScope, pkg, "FM-1_015").also { it.cutCableStep2After = 4; it.start() }
        val events = ArrayList<UpdateEvent>()
        val r = UpdateSession(dev, pkg, timing = fast) { events += it }.run()
        assertEquals(UpdateResult.Success("FM-1_910", true), r)
        assertTrue(events.filterIsInstance<UpdateEvent.Log>().any { it.line.contains("Retrying") })
        assertEquals(2, dev.loaderUpgradeCount) // once per attempt
    }

    @Test fun repeatedStallsGiveUpAfterRetriesAndStayResumable() = runTest {
        val pkg = makePackage("FM-1_910")
        val dev = MockFm1(backgroundScope, pkg, "FM-1_015").also { it.stallStep2After = 3; it.start() }
        val r = UpdateSession(dev, pkg, timing = fast, maxRetries = 2).run()
        assertIs<UpdateResult.Failed>(r); assertTrue(r.resumable)
        assertEquals(Phase.WRITING, r.phase)
    }

    @Test fun manualResumeAfterGivingUp() = runTest {
        val pkg = makePackage("FM-1_910")
        val dev = MockFm1(backgroundScope, pkg, "FM-1_015").also { it.cutCableStep2After = 4; it.start() }
        val first = UpdateSession(dev, pkg, timing = fast, maxRetries = 0).run()
        assertIs<UpdateResult.Failed>(first); assertTrue(first.resumable)
        kotlinx.coroutines.delay(3000) // user replugs
        assertEquals(UpdateResult.Success("FM-1_910", true), UpdateSession(dev, pkg, timing = fast).run())
    }

    @Test fun silentUnitRefused() = runTest {
        val pkg = makePackage("FM-1_910")
        val dev = MockFm1(backgroundScope, pkg).also { it.unitSilent = true; it.start() }
        val r = UpdateSession(dev, pkg, timing = fast).run()
        assertIs<UpdateResult.Refused>(r); assertTrue(r.problems.any { it.code == "no-answer" })
    }

    @Test fun noDevice() = runTest {
        val pkg = makePackage("FM-1_910")
        val dev = MockFm1(backgroundScope, pkg) // never started: nothing attached
        val r = UpdateSession(dev, pkg, timing = fast.copy(deviceAppearMs = 100)).run()
        assertIs<UpdateResult.Refused>(r)
    }

    @Test fun readAnswerDeclaredLengthMatchesDevicesRule() {
        // Device drops an answer unless body length + 7 == unpacked length. Check for odd data sizes.
        for (n in listOf(0, 1, 481, 512)) {
            val ans = ReadRequest.build(0, 0, n).answer(ByteArray(n) { it.toByte() })
            val enc = ans.encode()
            val raw = SevenBit.unpack(enc.copyOfRange(1, enc.size - 1))
            val bodyLen = (raw[3].toInt() and 0xFF) or ((raw[4].toInt() and 0xFF) shl 8)
            assertEquals(n + 8, bodyLen)
            assertTrue(raw.size >= bodyLen + 7)
            assertEquals(ans, Frame.decode(enc))
        }
    }

    @Test fun identityMatching() {
        assertTrue(Identities.matches("FM-1_910", "FM-1_910"))
        assertTrue(Identities.matches("FM-1_601", "FM-1_6010000"))   // short answer to satisfy M-UPGRADE
        assertFalse(Identities.matches("FM-1_700", "FM-1_6010000"))
        assertFalse(Identities.matches("FM-1", "FM-1_910"))
        assertFalse(Identities.matches("FM-1_9", "FM-1_910"))
    }

    @Test fun realStockPackageIfAvailable() {
        val path = System.getenv("FM1_TEST_FWSC").orEmpty()
        if (path.isEmpty()) return
        val raw = java.io.File(path).readBytes()
        val p = FirmwarePackage.parse(raw)
        assertEquals("FM-1_015", p.product)
        assertEquals("db1642b2b6fa5c2cccb11ffd13878068bb28601678d3644049f99dc40e7edb8a", p.sha256)
        assertEquals(raw.size - 20, p.logical.size)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ProbeTest {
    @Test fun customFirmwareWithLoaderLikeUsbIdsIsNotMistakenForLoader() = runTest {
        val pkg = makePackage("FM-1_910")
        val dev = MockFm1(backgroundScope, pkg, "FM-1_386020000").also { it.normalDesc = DeviceDesc("386DX 386DX FM-1", 0x1209, 0x0002); it.start() }
        assertEquals(Probe.Running(Identity("FM-1_386020000")), probeDevice(dev))
    }

    @Test fun probeStates() = runTest {
        val pkg = makePackage("FM-1_910")
        val none = MockFm1(backgroundScope, pkg)
        assertEquals(Probe.NotFound, probeDevice(none, waitMs = 100))
        val running = MockFm1(backgroundScope, pkg, "FM-1_015").also { it.start() }
        assertEquals(Probe.Running(Identity("FM-1_015")), probeDevice(running))
        val loader = MockFm1(backgroundScope, pkg).also { it.start(inLoader = true); runCurrent() }
        assertIs<Probe.InUpdateMode>(probeDevice(loader))
        val silent = MockFm1(backgroundScope, pkg).also { it.unitSilent = true; it.start() }
        assertEquals(Probe.Silent, probeDevice(silent))
    }
}
