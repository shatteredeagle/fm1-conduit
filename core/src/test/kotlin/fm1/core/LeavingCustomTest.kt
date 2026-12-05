package fm1.core

import kotlin.test.*

class LeavingCustomTest {
    private fun entry(product: String, name: String) = CatalogEntry(
        id = name, name = name, author = "", kind = "firmware", what = "", version = null, date = null, license = null,
        pkgPath = null, product = product, size = null, sha256 = null, chip = "any", beta = false, linkOnly = false,
        externalInstall = false, installPage = null, repo = null, editor = null, play = null, site = null, release = null, devices = emptyList())

    @Test fun stockDoesNotWarn() = assertNull(LeavingCustom.problem(Identity("FM-1_015"), emptyList()))
    @Test fun noDeviceLoaderAndFm1OpenDoNotWarn() {
        assertNull(LeavingCustom.problem(null, emptyList()))
        assertNull(LeavingCustom.problem(Identity("ota-unknown"), emptyList()))
        assertNull(LeavingCustom.problem(Identity("FM-1_8000014"), emptyList()))
    }
    @Test fun customWarnsWithCatalogName() {
        val p = LeavingCustom.problem(Identity("FM-1_910"), listOf(entry("FM-1_910", "JIANT")))!!
        assertEquals(Severity.WARN, p.severity); assertEquals("leaving-custom", p.code)
        assertTrue("JIANT" in p.message && "Restore factory voices" in p.message && "Backup tab" in p.message)
        assertFalse("Back up first" in p.message)
    }
    @Test fun unknownCustomFallsBackToIdentity() =
        assertTrue("FM-1_777" in LeavingCustom.problem(Identity("FM-1_777"), emptyList())!!.message)
    @Test fun grimmPointsAtBackUpFirst() {
        val p = LeavingCustom.problem(Identity("FM-1_966"), listOf(entry("FM-1_966", "GR!MM")))!!
        assertTrue("Back up first" in p.message); assertFalse("Backup tab" in p.message)
        assertTrue(LeavingCustom.hasConduitBackup(Identity("FM-1_966")))
        assertTrue(LeavingCustom.hasConduitBackup(Identity("FM-1_909")))
        assertFalse(LeavingCustom.hasConduitBackup(Identity("FM-1_910")))
    }

    @Test fun aSharedIdentityIsNeverNamedAfterTheWrongFirmware() {
        val shared = listOf(entry("FM-1_900", "Hortator").copy(id = "hortator"), entry("FM-1_900", "SLOOP").copy(id = "sloop"))
        val generic = LeavingCustom.problem(Identity("FM-1_900"), shared)!!.message
        assertTrue("a custom firmware (FM-1_900)" in generic && "Hortator" !in generic)
        assertTrue("SLOOP" in LeavingCustom.problem(Identity("FM-1_900"), shared, installedEntryId = "sloop")!!.message)
    }
}
