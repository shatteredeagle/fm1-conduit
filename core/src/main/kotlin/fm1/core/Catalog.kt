package fm1.core

import kotlinx.serialization.json.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

const val HUB_URL = "https://thefirmwarehub.com"

data class CatalogEntry(
    val id: String, val name: String, val author: String, val kind: String, val what: String,
    val version: String?, val date: String?, val license: String?,
    val pkgPath: String?, val product: String?, val size: Long?, val sha256: String?,
    val chip: String, val beta: Boolean, val linkOnly: Boolean, val externalInstall: Boolean,
    val installPage: String?, val repo: String?, val editor: String?, val play: String?, val site: String?, val release: String?,
    val devices: List<String>,
    val cheat: String? = null, val video: String? = null,
    val stars: Int? = null, val added: String? = null,
) {
    val packageUrl: String? get() = pkgPath?.let { "$HUB_URL/$it" }
    val installable: Boolean get() = pkgPath != null && sha256 != null && !linkOnly && !externalInstall
    val isStock: Boolean get() = product != null && Preflight.isStockProduct(product)
}

data class Catalog(val updated: String, val attribution: String, val entries: List<CatalogEntry>, val stock: CatalogEntry?) {
    /** Firmwares installable on the FM-1 by this app. */
    val fm1: List<CatalogEntry> get() = entries.filter { "m-vave-fm-1" in it.devices && it.installable }
        .sortedWith(compareBy({ it.name.lowercase() }))
}

/** Browse hides beta firmware when asked, except while the user is searching: a name search must always find it. */
fun List<CatalogEntry>.forBrowse(hideBeta: Boolean, searching: Boolean): List<CatalogEntry> =
    if (searching || !hideBeta) this else filter { !it.beta }

object CatalogParser {
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
    private fun JsonObject.lng(k: String) = (this[k] as? JsonPrimitive)?.longOrNull

    private fun entry(o: JsonObject): CatalogEntry? {
        val id = o.str("id") ?: return null
        return CatalogEntry(
            id = id, name = o.str("name") ?: id, author = o.str("author") ?: "", kind = o.str("kind") ?: "",
            what = o.str("what") ?: "", version = o.str("version"), date = o.str("date"), license = o.str("lic"),
            pkgPath = o.str("pkg"), product = o.str("product"), size = o.lng("size"), sha256 = o.str("sha256"),
            chip = o.str("chip") ?: "any", beta = o.bool("beta"), linkOnly = o.bool("linkOnly"),
            externalInstall = (o["externalInstall"] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.contentOrNull?.isNotEmpty() } ?: false,
            installPage = o.str("install"), repo = o.str("repo"), editor = o.str("editor"), play = o.str("play"),
            site = o.str("site"), release = o.str("release"),
            devices = (o["devices"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
            cheat = o.str("cheat"), video = o.str("video"),
            stars = o.lng("stars")?.toInt(), added = o.str("added"),
        )
    }

    fun parse(text: String): Catalog {
        val root = Json.parseToJsonElement(text).jsonObject
        val lic = root["license"] as? JsonObject
        val stockObj = root["stock"] as? JsonObject
        val stock = stockObj?.let {
            CatalogEntry("stock-v15", "M-VAVE stock firmware V15", "M-VAVE", "stock", "Factory firmware. The safe way back from any custom firmware.",
                "15", null, "Apache-2.0", it.str("pkg"), it.str("product"), it.lng("size"), it.str("sha256"), "any", false, false, false,
                null, null, null, null, it.str("source"), null, listOf("m-vave-fm-1"))
        }
        val list = (root["firmwares"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::entry) } ?: emptyList()
        return Catalog(root.str("updated") ?: "", lic?.str("attribution") ?: "Firmware list: The Firmware Hub – $HUB_URL", list, stock)
    }
}

/** Fetches the catalog at most once per [minAgeMs] (the catalog's terms: read at most once a day). */
class CatalogRepository(
    private val cacheFile: File,
    private val fetch: (String) -> String = { Http.getText(it) },
    private val now: () -> Long = System::currentTimeMillis,
    private val minAgeMs: Long = 24L * 3600 * 1000,
) {
    fun cached(): Catalog? = runCatching { CatalogParser.parse(cacheFile.readText()) }.getOrNull()
    fun cacheAgeMs(): Long? = if (cacheFile.exists()) now() - cacheFile.lastModified() else null
    fun mayRefresh(): Boolean = cacheAgeMs()?.let { it >= minAgeMs } ?: true

    /** Returns the cache while it is fresh enough; otherwise fetches. Offline with a cache falls back to it. */
    fun load(): Catalog {
        if (!mayRefresh()) cached()?.let { return it }
        return try {
            val text = fetch("$HUB_URL/catalog.json")
            val parsed = CatalogParser.parse(text)
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(text); cacheFile.setLastModified(now())
            parsed
        } catch (e: Exception) { cached() ?: throw e }
    }
}

object Http {
    fun getText(url: String, maxBytes: Long = MAX_TEXT_BYTES): String {
        val c = openChecked(url)
        try {
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
            val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(16 * 1024); var n = 0L
            c.inputStream.use { ins -> while (true) { val r = ins.read(buf); if (r < 0) break; n += r; check(n <= maxBytes) { "Response too large" }; out.write(buf, 0, r) } }
            return out.toString(Charsets.UTF_8)
        } finally { c.disconnect() }
    }
}

class VerifyException(msg: String) : Exception(msg)

/** Downloaded and imported packages, keyed by SHA-256 so a file's identity is its content. */
class PackageStore(private val dir: File) {
    init { dir.mkdirs() }
    fun fileFor(sha256: String) = File(dir, "$sha256.fwsc")
    fun has(sha256: String) = fileFor(sha256).exists()
    fun all(): List<File> = dir.listFiles { f -> f.name.endsWith(".fwsc") }?.sortedBy { it.name } ?: emptyList()
    fun delete(sha256: String) = fileFor(sha256).delete()

    /** Download [url]; the file is stored only if its SHA-256 (and size, when known) match. */
    fun download(url: String, sha256: String, size: Long?, progress: (Long, Long?) -> Unit = { _, _ -> }): File {
        val dest = fileFor(sha256)
        if (dest.exists() && sha256Hex(dest.readBytes()) == sha256) return dest
        return downloadVerified(url, sha256, size, dest, progress)
    }

    /** Download without a known hash (user-supplied URL): stored under the hash we computed. Caller must warn the user. */
    fun downloadUnverified(url: String, progress: (Long, Long?) -> Unit = { _, _ -> }): Pair<File, FirmwarePackage> {
        require(UrlPolicy.allowed(url)) { "Only https links (or private-network http) are allowed" }
        val tmp = File.createTempFile("unv", ".part", dir)
        try {
            fetchTo(url, tmp, MAX_FIRMWARE_BYTES, progress)
            return import(tmp.readBytes())
        } finally { tmp.delete() }
    }

    /** Import a user-provided file. It must parse as a package; stored under its own hash. */
    fun import(bytes: ByteArray): Pair<File, FirmwarePackage> {
        val pkg = FirmwarePackage.parse(bytes)
        val f = fileFor(pkg.sha256)
        // Write atomically, and repair a truncated file left by a crash (a stored file must match its own name).
        if (!f.exists() || sha256Hex(f.readBytes()) != pkg.sha256) {
            val tmp = File.createTempFile("imp", ".part", dir)
            try { tmp.writeBytes(bytes); if (!tmp.renameTo(f)) { f.writeBytes(bytes) } } finally { tmp.delete() }
        }
        return f to pkg
    }
}

/** https anywhere; plain http only for the local network (so a feed on the home server works). */
object UrlPolicy {
    /** Extra private-network host suffixes (e.g. a home domain). Set by the app. */
    @Volatile var extraPrivateSuffixes: Set<String> = emptySet()

    private fun privateIpv4(host: String): Boolean {
        val m = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(host) ?: return false
        val o = m.groupValues.drop(1).map { it.toInt() }
        if (o.any { it > 255 }) return false
        return o[0] == 10 || o[0] == 127 || (o[0] == 192 && o[1] == 168) || (o[0] == 172 && o[1] in 16..31)
    }

    fun allowed(url: String): Boolean {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        val host = u.host?.lowercase() ?: return false
        return when (u.scheme?.lowercase()) {
            "https" -> true
            "http" -> host == "localhost" || privateIpv4(host) || host.endsWith(".lan") || host.endsWith(".local") ||
                extraPrivateSuffixes.any { host.endsWith(it.lowercase()) }
            else -> false
        }
    }

    /** A redirect may not leave https for http, and every hop must itself be allowed. */
    fun redirectAllowed(from: String, to: String): Boolean =
        allowed(to) && !(from.startsWith("https:", ignoreCase = true) && to.startsWith("http:", ignoreCase = true))
}

const val MAX_FIRMWARE_BYTES = 4L * 1024 * 1024
const val MAX_TEXT_BYTES = 16L * 1024 * 1024
const val MAX_APK_BYTES = 200L * 1024 * 1024

/** Open [url], following up to 5 redirects by hand so each hop is checked against [UrlPolicy]. */
internal fun openChecked(url: String): HttpURLConnection {
    var cur = url
    repeat(6) {
        require(UrlPolicy.allowed(cur)) { "Blocked link: $cur" }
        val c = URL(cur).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000; c.setRequestProperty("User-Agent", "FM-1-Conduit"); c.instanceFollowRedirects = false
        val code = c.responseCode
        if (code in 300..399) {
            val loc = c.getHeaderField("Location"); c.disconnect()
            val next = runCatching { java.net.URI(cur).resolve(loc ?: "").toString() }.getOrNull() ?: throw VerifyException("Bad redirect")
            if (!UrlPolicy.redirectAllowed(cur, next)) throw VerifyException("Blocked redirect to $next")
            cur = next
        } else return c
    }
    throw VerifyException("Too many redirects")
}

/** Download to [dest] (unique temp name, size cap enforced while reading). [progress] may throw to abort. */
internal fun fetchTo(url: String, dest: File, maxBytes: Long, progress: (Long, Long?) -> Unit): Pair<Long, String> {
    val c = openChecked(url)
    try {
        if (c.responseCode != 200) throw VerifyException("Download failed: HTTP ${c.responseCode}")
        val total = c.contentLengthLong.takeIf { it > 0 }
        if (total != null && total > maxBytes) throw VerifyException("The file is larger than the allowed $maxBytes bytes")
        val md = java.security.MessageDigest.getInstance("SHA-256")
        var n = 0L
        c.inputStream.use { ins -> dest.outputStream().use { out ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val r = ins.read(buf); if (r < 0) break
                n += r; if (n > maxBytes) throw VerifyException("The file is larger than the allowed $maxBytes bytes")
                out.write(buf, 0, r); md.update(buf, 0, r); progress(n, total)
            }
        } }
        return n to md.digest().joinToString("") { "%02x".format(it) }
    } finally { c.disconnect() }
}

/** Download [url] to [dest] only if size and SHA-256 match; never leaves a partial or wrong file behind. */
fun downloadVerified(url: String, sha256: String, size: Long?, dest: File, progress: (Long, Long?) -> Unit = { _, _ -> }, maxBytes: Long = MAX_FIRMWARE_BYTES): File {
    require(UrlPolicy.allowed(url)) { "Only https links (or private-network http) are allowed" }
    dest.parentFile?.mkdirs()
    val want = sha256.lowercase()
    val tmp = File.createTempFile("download", ".part", dest.parentFile)
    try {
        val (n, got) = fetchTo(url, tmp, maxBytes, progress)
        if (size != null && n != size) throw VerifyException("Size mismatch: expected $size bytes, got $n")
        if (got != want) throw VerifyException("Checksum mismatch: the download does not match what was published (expected $want, got $got)")
        if (!tmp.renameTo(dest)) throw VerifyException("Could not store the file")
        return dest
    } finally { tmp.delete() }
}

/** How the firmware list can be ordered. Ties always fall back to the name so the list never jumps around. */
enum class SortOrder(val label: String) {
    POPULAR("Most popular"), NEWEST("Newest"), UPDATED("Recently updated"), NAME("A to Z");

    fun apply(list: List<CatalogEntry>): List<CatalogEntry> {
        val byName = compareBy<CatalogEntry> { it.name.lowercase() }
        return when (this) {
            POPULAR -> list.sortedWith(compareByDescending<CatalogEntry> { it.stars ?: 0 }.then(byName))
            NEWEST -> list.sortedWith(compareByDescending<CatalogEntry, String?>(nullsFirst()) { it.added }.then(byName))
            UPDATED -> list.sortedWith(compareByDescending<CatalogEntry, String?>(nullsFirst()) { it.date }.then(byName))
            NAME -> list.sortedWith(byName)
        }
    }
    companion object { fun parse(s: String?) = entries.firstOrNull { it.name == s } ?: POPULAR }
}
