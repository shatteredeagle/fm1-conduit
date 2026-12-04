package fm1.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class SwitcherTest {
    private val fast = Timing(identityMs = 500, afterUpgradeMs = 100, receiveMs = 3000, keepOpenMs = 200, deviceAppearMs = 20_000, returnMs = 20_000, retryDelayMs = 50)
    private val stock = makePackage("FM-1_015", seed = 9)

    @Test fun customToCustomGoesThroughStock() = runTest {
        val target = makePackage("FM-1_910")
        val dev = MockFm1(backgroundScope, stock, "FM-1_900").also { it.start() }
        val hops = ArrayList<Pair<Int, String>>()
        val r = Switcher(dev, stock, target, timing = fast, onHop = { h, p -> hops += h to p.product; dev.useImage(p) }).run()
        assertEquals(SwitchResult.Done("FM-1_910", true), r)
        assertEquals(listOf(1 to "FM-1_015", 2 to "FM-1_910"), hops)
        assertEquals(2, dev.committedCount); assertEquals(0, dev.rejectedAnswers)
    }

    @Test fun stockHopFailureStopsBeforeTarget() = runTest {
        val target = makePackage("FM-1_910")
        val dev = MockFm1(backgroundScope, stock, "FM-1_900").also { it.unitSilent = true; it.start() }
        val hops = ArrayList<Int>()
        val r = Switcher(dev, stock, target, timing = fast, onHop = { h, _ -> hops += h }).run()
        assertIs<SwitchResult.StockFailed>(r)
        assertEquals(listOf(1), hops)
    }

    @Test fun targetRefusedLeavesUnitOnStock() = runTest {
        val bad = makePackage("ZZ-9_001")     // wrong model: refused before any write, so no pointless retries
        val dev = MockFm1(backgroundScope, stock, "FM-1_900").also { it.start() }
        val hops = ArrayList<Int>()
        val r = Switcher(dev, stock, bad, timing = fast, onHop = { h, p -> hops += h; dev.useImage(p) }).run()
        assertIs<SwitchResult.StoppedOnStock>(r)
        assertEquals(1, r.attempts); assertEquals(listOf(1, 2), hops)
        assertEquals("FM-1_015", dev.identity)
    }
}
