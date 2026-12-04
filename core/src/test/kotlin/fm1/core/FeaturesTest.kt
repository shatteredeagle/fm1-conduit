package fm1.core

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.*

class FeaturesTest {
    private val sample = FeaturesTest::class.java.getResource("/catalog-sample.json")!!.readText()

    private fun rec(id: String?, sha: String, product: String = "FM-1_910") = InstalledRecord(id, "X", "1.0", product, sha, 1L, "catalog")

    @Test fun historyPersistsAndCurrentIsLast() {
        val f = File.createTempFile("hist", ".json").also { it.delete() }
        val h = InstallHistory(f)
        assertNull(h.current())
        h.add(rec("a", "1")); h.add(rec("b", "2"))
        assertEquals("b", InstallHistory(f).current()?.entryId)
        f.writeText("garbage"); assertTrue(InstallHistory(f).all().isEmpty())
    }

    @Test fun updateCheckRules() {
        val cat = CatalogParser.parse(sample)
        val e = cat.fm1.first()
        // same package: no alert
        assertTrue(UpdateCheck.available(listOf(rec(e.id, e.sha256!!)), cat).isEmpty())
        // different package for the same entry: alert
        val u = UpdateCheck.available(listOf(rec(e.id, "0".repeat(64))), cat)
        assertEquals(1, u.size); assertFalse(u[0].removed); assertTrue(u[0].text.contains("available"))
        // entry dropped from the list: warn
        val gone = UpdateCheck.available(listOf(rec("no-such-fw", "x")), cat)
        assertTrue(gone.single().removed)
        // stock, non-catalog installs, empty history: nothing
        assertTrue(UpdateCheck.available(listOf(rec(e.id, "x", "FM-1_015")), cat).isEmpty())
        assertTrue(UpdateCheck.available(listOf(rec(null, "x")), cat).isEmpty())
        assertTrue(UpdateCheck.available(emptyList(), cat).isEmpty())
        // only the most recent install counts
        assertTrue(UpdateCheck.available(listOf(rec(e.id, "0".repeat(64)), rec(e.id, e.sha256!!)), cat).isEmpty())
    }

    @Test fun staleHistoryIsReconciledWithTheUnit() {
        val cat = CatalogParser.parse(sample); val e = cat.fm1.first()
        val f = File.createTempFile("hist", ".json").also { it.delete() }
        val h = InstallHistory(f)
        val old = InstalledRecord(e.id, e.name, "0.1", e.product ?: "FM-1_910", "0".repeat(64), 1L, "catalog")
        h.add(old)
        assertEquals(1, UpdateCheck.available(h.all(), cat).size)            // alert while it matches
        assertFalse(h.reconcile(old.product))                                // unit still reports it: unchanged
        assertTrue(h.reconcile("FM-1_015"))                                  // unit now reports stock: history is stale
        assertTrue(UpdateCheck.available(h.all(), cat).isEmpty())            // no more false alert
        assertEquals("external", h.current()?.source)
        assertFalse(h.reconcile("FM-1_015"))                                 // idempotent
        assertFalse(InstallHistory(File.createTempFile("hist2", ".json").also { it.delete() }).reconcile("FM-1_015")) // empty history
    }

    @Test fun githubParsing() {
        assertEquals("a/b", GithubRelease.repoOf("a/b")); assertEquals("a/b", GithubRelease.repoOf("https://github.com/a/b.git"))
        assertEquals("a/b", GithubRelease.repoOf("https://github.com/a/b/releases/tag/v1")); assertNull(GithubRelease.repoOf("nonsense"))
        val sha = "ab".repeat(32)
        val json = """{"tag_name":"v1.2","assets":[
          {"name":"x-1.2.fwsc","browser_download_url":"https://github.com/a/b/releases/download/v1.2/x-1.2.fwsc","size":123,"digest":"sha256:$sha"},
          {"name":"x.zip","browser_download_url":"https://github.com/a/b/x.zip"},
          {"name":"y.fwsc","browser_download_url":"https://github.com/a/b/y.fwsc","digest":"sha256:short"}]}"""
        val a = GithubRelease.parse(json)
        assertEquals(listOf("x-1.2.fwsc", "y.fwsc"), a.map { it.name })
        assertEquals(sha, a[0].sha256); assertNull(a[1].sha256); assertEquals("v1.2", a[0].tag)
    }

    @Test fun urlPolicy() {
        UrlPolicy.extraPrivateSuffixes = setOf(".lan.example.test")
        try {
            assertTrue(UrlPolicy.allowed("https://example.com/a.fwsc"))
            assertTrue(UrlPolicy.allowed("http://192.168.1.10:3030/x")); assertTrue(UrlPolicy.allowed("http://host.lan.example.test/x"))
            assertTrue(UrlPolicy.allowed("http://172.16.0.5/x")); assertTrue(UrlPolicy.allowed("http://10.0.0.1/x")); assertTrue(UrlPolicy.allowed("http://127.0.0.1:8/x"))
            assertFalse(UrlPolicy.allowed("http://example.com/a.fwsc")); assertFalse(UrlPolicy.allowed("ftp://x/y")); assertFalse(UrlPolicy.allowed("file:///etc/passwd"))
            assertFalse(UrlPolicy.allowed("http://8.8.8.8/x")); assertFalse(UrlPolicy.allowed("not a url")); assertFalse(UrlPolicy.allowed("http://172.32.0.1/x"))
            // hostnames that merely start with a private-looking prefix are NOT private addresses
            assertFalse(UrlPolicy.allowed("http://10.attacker.com/x")); assertFalse(UrlPolicy.allowed("http://192.168.evil.org/x"))
            assertFalse(UrlPolicy.allowed("http://127.0.0.1.evil.net/x")); assertFalse(UrlPolicy.allowed("http://192.168.1.999/x"))
            // a suffix that is not configured is not trusted
            UrlPolicy.extraPrivateSuffixes = emptySet(); assertFalse(UrlPolicy.allowed("http://host.lan.example.test/x"))
        } finally { UrlPolicy.extraPrivateSuffixes = emptySet() }
    }

    @Test fun redirectsMayNotDowngradeOrLeave() {
        assertTrue(UrlPolicy.redirectAllowed("https://a.test/x", "https://b.test/y"))
        assertFalse(UrlPolicy.redirectAllowed("https://a.test/x", "http://192.168.1.5/y"))   // https -> http downgrade
        assertFalse(UrlPolicy.redirectAllowed("https://a.test/x", "http://evil.test/y"))
        assertFalse(UrlPolicy.redirectAllowed("https://a.test/x", "file:///etc/passwd"))
        assertTrue(UrlPolicy.redirectAllowed("http://192.168.1.5/x", "http://192.168.1.6/y"))
    }

    @Test fun downloadsAreSizeCappedAndHashIsCaseInsensitive() {
        val big = ByteArray(5000) { it.toByte() }
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/p") { ex -> ex.sendResponseHeaders(200, big.size.toLong()); ex.responseBody.use { it.write(big) } }
        s.start()
        try {
            val dir = kotlin.io.path.createTempDirectory("cap").toFile()
            val url = "http://127.0.0.1:${s.address.port}/p"
            assertFailsWith<VerifyException> { downloadVerified(url, "0".repeat(64), null, File(dir, "a"), maxBytes = 1000) }   // cap
            assertTrue(dir.listFiles()!!.isEmpty())                                                                            // nothing left behind
            val sha = sha256Hex(big).uppercase()
            assertTrue(downloadVerified(url, sha, big.size.toLong(), File(dir, "ok"), maxBytes = 10_000).exists())             // uppercase hash accepted
        } finally { s.stop(0) }
    }

    @Test fun selfUpdateFeed() {
        val feed = SelfUpdate.parse("""{"version":"0.2.0","versionCode":2,"url":"conduit-0.2.0.apk","sha256":"${"c".repeat(64)}","notes":"x","extra":1}""")
        assertTrue(SelfUpdate.isNewer(1, feed)); assertFalse(SelfUpdate.isNewer(2, feed))
        assertEquals("http://192.168.1.10:3030/r/conduit-0.2.0.apk", SelfUpdate.apkUrl("http://192.168.1.10:3030/r/latest.json", feed))
        assertEquals("https://x.test/a.apk", SelfUpdate.apkUrl("https://h/r/latest.json", feed.copy(url = "https://x.test/a.apk")))
    }

    @Test fun unverifiedDownloadStoresUnderComputedHash() {
        val pkg = makePackage("FM-1_910", 3000)
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/p") { ex -> ex.sendResponseHeaders(200, pkg.raw.size.toLong()); ex.responseBody.use { it.write(pkg.raw) } }
        s.start()
        try {
            val store = PackageStore(kotlin.io.path.createTempDirectory("store").toFile())
            val (f, p) = store.downloadUnverified("http://127.0.0.1:${s.address.port}/p")
            assertEquals(pkg.sha256, p.sha256); assertTrue(f.name.startsWith(pkg.sha256))
            // a download that is not a package is rejected
            val s2 = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            s2.createContext("/p") { ex -> ex.sendResponseHeaders(200, 10); ex.responseBody.use { it.write(ByteArray(10)) } }
            s2.start()
            try { assertFails { store.downloadUnverified("http://127.0.0.1:${s2.address.port}/p") } } finally { s2.stop(0) }
        } finally { s.stop(0) }
    }
}
