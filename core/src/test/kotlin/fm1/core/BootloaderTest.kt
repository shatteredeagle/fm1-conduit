package fm1.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class BootloaderTest {
    private val sha = "a".repeat(64)
    private fun rel(tag: String, pre: Boolean = false, draft: Boolean = false, asset: String = Bootloader.ASSET, digest: String? = "sha256:$sha",
                    url: String = "https://github.com/${Bootloader.REPO}/releases/download/$tag/$asset") =
        """{"tag_name":"$tag","prerelease":$pre,"draft":$draft,"published_at":"2026-12-05T00:00:00Z","assets":[{"name":"$asset","browser_download_url":"$url","size":1234${if (digest != null) ""","digest":"$digest"""" else ""}}]}"""

    @Test fun listsNewestFirstAndPicksTheLatestStable() {
        val list = Bootloader.parse("[" + listOf(rel("v3.2-rc1", pre = true), rel("v3.1"), rel("v2.4")).joinToString(",") + "]")
        assertEquals(listOf("v3.2-rc1", "v3.1", "v2.4"), list.map { it.tag })
        assertEquals("v3.1", Bootloader.latestStable(list)?.tag)
        assertEquals("3.1", list[1].version)
        assertEquals(sha, list[1].sha256)
    }

    @Test fun leavesOutDraftsMissingAssetsMissingDigestsAndForeignUrls() {
        val text = "[" + listOf(rel("v9", draft = true), rel("v8", asset = "other.fwsc"), rel("v7", digest = null),
            rel("v6", url = "https://evil.example/fm1-uboot.fwsc"), rel("v5", digest = "sha256:short"), rel("v4")).joinToString(",") + "]"
        assertEquals(listOf("v4"), Bootloader.parse(text).map { it.tag })
    }

    @Test fun notAListGivesNothing() { assertTrue(Bootloader.parse("{}").isEmpty()); assertNull(Bootloader.latestStable(emptyList())) }

    @Test fun preflightNeedsAStockUnit() {
        val pkg = makePackage("FM-1_099")
        assertFalse(Preflight.blocked(Preflight.checkBootloader(Identity("FM-1_015"), pkg)))
        assertTrue(Preflight.checkBootloader(Identity("FM-1_900"), pkg).any { it.code == "needs-stock" })
        assertTrue(Preflight.checkBootloader(Identity("ota-FM-1_015"), pkg).any { it.code == "in-update-mode" })
        assertTrue(Preflight.checkBootloader(null, pkg).any { it.code == "no-device" })
        assertTrue(Preflight.checkBootloader(Identity("SMK-37_016"), pkg).any { it.code == "wrong-model" })
        assertTrue(Preflight.checkBootloader(Identity("FM-1_015"), pkg).any { it.code == "boot-area" })
    }

    @Test fun installerPackageStagesThenWaitsForTheUnitToComeBack() = runTest {
        val pkg = makePackage("FM-1_099")
        val dev = MockFm1(backgroundScope, pkg, "FM-1_015").also { it.installerPackage = true; it.start() }
        val fast = Timing(identityMs = 500, afterUpgradeMs = 100, receiveMs = 3000, keepOpenMs = 200, deviceAppearMs = 20_000, returnMs = 20_000)
        val r = UpdateSession(dev, pkg, timing = fast, installerOnly = true).run()
        assertEquals(UpdateResult.Success("FM-1_015", true), r)
        assertEquals(1, dev.committedCount); assertEquals(0, dev.loaderUpgradeCount)
    }

    @Test fun installerPackageIsRefusedOnCustomFirmwareBeforeAnythingIsSent() = runTest {
        val pkg = makePackage("FM-1_099")
        val dev = MockFm1(backgroundScope, pkg, "FM-1_900").also { it.installerPackage = true; it.start() }
        val r = UpdateSession(dev, pkg, timing = Timing(identityMs = 500, afterUpgradeMs = 100), installerOnly = true).run()
        assertTrue(r is UpdateResult.Refused && r.problems.any { it.code == "needs-stock" })
        assertEquals(0, dev.upgradeCount)
    }

    private fun mbootBody(kind: Int, v: String, proto: Int = 1) = "MBOOT".toByteArray() + byteArrayOf(proto.toByte(), kind.toByte(), 0) + ByteArray(2 + 4 + 4 + 8 + 2) + v.toByteArray() + byteArrayOf(0)

    @Test fun parsesTheQueryAnswerAndRefusesJunk() {
        assertEquals(MbootInfo(false, "3.1"), MbootInfo.parse(mbootBody(1, "3.1")))
        assertEquals(MbootInfo(true, "2.4-395e6cc"), MbootInfo.parse(mbootBody(2, "2.4-395e6cc")))
        assertNull(MbootInfo.parse(mbootBody(1, "3.1", proto = 2)))
        assertNull(MbootInfo.parse(mbootBody(3, "3.1")))
        assertNull(MbootInfo.parse(mbootBody(1, "")))
        assertNull(MbootInfo.parse("NOPE".toByteArray()))
    }

    @Test fun onlyADeviceNamedLikeMbootloaderIsEverAsked() {
        assertTrue(DeviceDesc("FM-1 Update", 0x1209, 0x0002).looksLikeMbootloader())
        assertFalse(DeviceDesc("ota-FM-1_015", 0x4D4A, 0x4155).looksLikeMbootloader())
        assertFalse(DeviceDesc("386DX 386DX FM-1", 0x1209, 0x0002).looksLikeMbootloader())
        assertFalse(DeviceDesc("FM-1", 0x4C4A, 0xC755).looksLikeMbootloader())
        assertFalse(DeviceDesc("FM-1 Update", 0x4D4A, 0x4155).looksLikeMbootloader())
    }

    @Test fun probeRecognisesMbootloaderMidiMode() = runTest {
        val dev = MockFm1(backgroundScope, makePackage("FM-1_015"), "FM-1_015").also {
            it.loaderDesc = DeviceDesc("FM-1 Update", 0x1209, 0x0002); it.mbootVersion = "3.1"; it.start(inLoader = true) }
        val p = probeDevice(dev, identityMs = 500)
        assertEquals(Probe.InUpdateMode("ota-FM-1_015", MbootInfo(false, "3.1")), p)
        assertEquals(1, dev.mbootQueries)
    }

    @Test fun otherLoadersAndRunningFirmwareAreNeverSentTheQuery() = runTest {
        val loader = MockFm1(backgroundScope, makePackage("FM-1_015"), "FM-1_015").also { it.mbootVersion = "3.1"; it.start(inLoader = true) }  // ota-FM-1_015, 4D4A:4155
        assertEquals(Probe.InUpdateMode("ota-FM-1_015", null), probeDevice(loader, identityMs = 500))
        assertEquals(0, loader.mbootQueries)
        val running = MockFm1(backgroundScope, makePackage("FM-1_015"), "FM-1_015").also { it.mbootVersion = "3.1"; it.start() }
        assertTrue(probeDevice(running, identityMs = 500) is Probe.Running)
        assertEquals(0, running.mbootQueries)
    }

    @Test fun nameMatchWithoutAnAnswerStaysAGenericLoader() = runTest {
        val dev = MockFm1(backgroundScope, makePackage("FM-1_015"), "FM-1_015").also {
            it.loaderDesc = DeviceDesc("FM-1 Update", 0x1209, 0x0002); it.start(inLoader = true) }            // never answers 0x12
        assertEquals(Probe.InUpdateMode("ota-FM-1_015", null), probeDevice(dev, identityMs = 300))
    }

    @Test fun adviceAndChecksKnowAboutMbootloader() {
        val mb = MbootInfo(false, "3.1")
        val adv = Recovery.forProbe(Probe.InUpdateMode("ota-FM-1_900", mb), false, false)
        assertTrue(adv.first().contains("m-bootloader 3.1") && adv.any { it.contains("PLAY") })
        val pkg = makePackage("FM-1_910")
        val pf = Preflight.check(Identity("ota-FM-1_900"), pkg, mboot = mb)
        assertFalse(Preflight.blocked(pf)); assertTrue(pf.any { it.code == "mboot-mode" }); assertTrue(pf.none { it.code == "loader-pairing" })
        assertTrue(Preflight.checkBootloader(Identity("ota-FM-1_900"), makePackage("FM-1_099"), mb).any { it.code == "mboot-running" })
    }
}
