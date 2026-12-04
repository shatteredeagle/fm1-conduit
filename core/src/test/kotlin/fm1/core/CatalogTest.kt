package fm1.core

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.*

class CatalogTest {
    private val sample = CatalogTest::class.java.getResource("/catalog-sample.json")!!.readText()

    @Test fun parsesSample() {
        val c = CatalogParser.parse(sample)
        assertTrue(c.attribution.contains("The Firmware Hub"))
        assertEquals("FM-1_015", c.stock?.product)
        assertTrue(c.entries.isNotEmpty())
        assertTrue(c.fm1.all { it.installable && it.packageUrl!!.startsWith("$HUB_URL/fw/") })
        assertTrue(c.entries.filter { it.linkOnly || it.externalInstall }.none { it in c.fm1 })
    }

    @Test fun refreshesAtMostOncePerDay() {
        val f = File.createTempFile("cat", ".json").also { it.delete() }
        var fetches = 0; var t = 1_000_000_000L
        val repo = CatalogRepository(f, fetch = { fetches++; sample }, now = { t })
        repo.load(); repo.load()
        assertEquals(1, fetches)                       // second call served from cache
        t += 23 * 3600 * 1000L; repo.load(); assertEquals(1, fetches)
        t += 2 * 3600 * 1000L; repo.load(); assertEquals(2, fetches)
    }

    @Test fun offlineFallsBackToCache() {
        val f = File.createTempFile("cat", ".json").also { it.delete() }
        var t = 0L; var online = true
        val repo = CatalogRepository(f, fetch = { if (online) sample else error("offline") }, now = { t })
        repo.load(); online = false; t += 48 * 3600 * 1000L
        assertTrue(repo.load().entries.isNotEmpty())
        val empty = CatalogRepository(File.createTempFile("cat2", ".json").also { it.delete() }, fetch = { error("offline") })
        assertFails { empty.load() }
    }

    private fun serve(body: ByteArray, block: (String) -> Unit) {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/p.fwsc") { ex -> ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) } }
        s.start()
        try { block("http://127.0.0.1:${s.address.port}/p.fwsc") } finally { s.stop(0) }
    }

    @Test fun downloadVerifiesHash() {
        val pkg = makePackage("FM-1_910", 3000)
        val dir = kotlin.io.path.createTempDirectory("store").toFile()
        val store = PackageStore(dir)
        serve(pkg.raw) { url ->
            val f = store.download(url, pkg.sha256, pkg.raw.size.toLong())
            assertTrue(f.exists()); assertTrue(store.has(pkg.sha256))
            assertEquals(pkg.sha256, FirmwarePackage.parse(f.readBytes()).sha256)
            // wrong expected hash: rejected, nothing stored, no partial file left
            val bad = "0".repeat(64)
            assertFailsWith<VerifyException> { store.download(url, bad, null) }
            assertFalse(store.has(bad)); assertTrue(dir.listFiles()!!.none { it.name.endsWith(".part") })
            assertFailsWith<VerifyException> { PackageStore(kotlin.io.path.createTempDirectory("s2").toFile()).download(url, pkg.sha256, 1L) }
        }
    }

    @Test fun importRejectsGarbage() {
        val store = PackageStore(kotlin.io.path.createTempDirectory("store").toFile())
        assertFails { store.import(ByteArray(100)) }
        val (f, p) = store.import(makePackage("FM-1_910").raw)
        assertTrue(f.exists()); assertEquals("FM-1_910", p.product)
    }
}
