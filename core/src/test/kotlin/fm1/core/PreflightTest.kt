package fm1.core

import kotlin.test.*

class PreflightTest {
    private fun codes(cur: Identity?, product: String, chip: String = "any", jedec: Int? = null) =
        Preflight.check(cur, makePackage(product), chip, jedec).map { it.code to it.severity }

    @Test fun noDeviceBlocks() = assertEquals(listOf("no-device" to Severity.BLOCK), codes(null, "FM-1_910"))

    @Test fun stockToCustomOk() {
        val c = codes(Identity("FM-1_015"), "FM-1_910")
        assertFalse(c.any { it.second == Severity.BLOCK })
    }

    @Test fun customToCustomBlocked() = assertTrue(("custom-over-custom" to Severity.BLOCK) in codes(Identity("FM-1_900"), "FM-1_910"))

    @Test fun customToStockAllowed() = assertFalse(codes(Identity("FM-1_900"), "FM-1_015").any { it.second == Severity.BLOCK })

    @Test fun fm1OpenBlocked() = assertTrue(("fm1-open" to Severity.BLOCK) in codes(Identity("FM-1_8000014"), "FM-1_015"))

    @Test fun wrongModelBlocked() = assertTrue(("wrong-model" to Severity.BLOCK) in codes(Identity("FM-1_015"), "SMK-37 Pro_016"))

    @Test fun sameVersionWarns() = assertTrue(("same-version" to Severity.WARN) in codes(Identity("FM-1_910"), "FM-1_910").let { it })

    @Test fun chipRules() {
        assertTrue(("chip" to Severity.BLOCK) in codes(Identity("FM-1_015"), "FM-1_910", "old", 0xB36014))
        assertTrue(("chip-unknown" to Severity.WARN) in codes(Identity("FM-1_015"), "FM-1_910", "old", null))
        assertFalse(codes(Identity("FM-1_015"), "FM-1_910", "any", null).any { it.first.startsWith("chip") })
    }

    @Test fun updateModeWarnsForNonStockOnly() {
        val loader = Identity("ota-FM-1_900")
        assertTrue(("loader-pairing" to Severity.WARN) in codes(loader, "FM-1_910"))
        assertFalse(codes(loader, "FM-1_015").any { it.first == "loader-pairing" })
        assertFalse(codes(loader, "FM-1_910").any { it.second == Severity.BLOCK })
    }
}

class PhonePowerTest {
    @Test fun thresholds() {
        assertTrue(PhonePower.check(50, false).isEmpty()); assertTrue(PhonePower.check(20, false).isEmpty()); assertTrue(PhonePower.check(100, true).isEmpty())
        assertEquals(Severity.WARN, PhonePower.check(19, false).single().severity)         // below ~20%: warn
        assertEquals(Severity.WARN, PhonePower.check(15, true).single().severity)          // warn even when charging
        assertEquals(Severity.BLOCK, PhonePower.check(9, false).single().severity)         // nearly flat and not charging: stop
        assertEquals(Severity.WARN, PhonePower.check(9, true).single().severity)           // flat-ish but charging: warn only
        assertTrue(PhonePower.check(15, true).single().message.contains("charging"))
    }
    @Test fun fm1PowerWarningMentionsOwnPowerAndPhoneAtOnce() {
        val msg = Preflight.check(Identity("FM-1_015"), makePackage("FM-1_910")).first { it.code == "power" }.message
        assertTrue(msg.contains("own USB power") && msg.contains("at the same time"))
    }
}

class FullCatalogTest {
    @Test fun realCatalogParsesAndLooksSane() {
        val path = System.getenv("FM1_TEST_CATALOG").orEmpty()
        if (path.isEmpty()) return
        val c = CatalogParser.parse(java.io.File(path).readText())
        assertTrue(c.fm1.size > 100)
        assertTrue(c.fm1.all { Regex("[0-9a-f]{64}").matches(it.sha256!!) && it.pkgPath!!.endsWith(".fwsc") && it.packageUrl!!.startsWith("https://") })
        assertEquals("FM-1_015", c.stock?.product)
        assertEquals("db1642b2b6fa5c2cccb11ffd13878068bb28601678d3644049f99dc40e7edb8a", c.stock?.sha256)
        assertEquals(c.fm1.size, c.fm1.map { it.id }.toSet().size)
    }
}
