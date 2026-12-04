package fm1.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class InstalledRecord(
    val entryId: String?,       // catalog id, null for URL / file / GitHub installs
    val name: String,
    val version: String?,
    val product: String,
    val sha256: String,
    val at: Long,
    val source: String,         // "catalog", "url", "github", "file"
)

/** What Conduit has put on the unit, newest last. The last record is what is installed now. */
class InstallHistory(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    fun all(): List<InstalledRecord> = runCatching { json.decodeFromString<List<InstalledRecord>>(file.readText()) }.getOrDefault(emptyList())
    fun current(): InstalledRecord? = all().lastOrNull()
    /**
     * Call with the identity the unit reports. If it no longer matches the last install (the user changed firmware
     * with another tool), record that so stale history never produces update alerts. Returns true if it changed.
     */
    fun reconcile(reportedIdentity: String, now: Long = System.currentTimeMillis()): Boolean {
        val cur = current() ?: return false
        if (Identities.matches(reportedIdentity, cur.product)) return false
        add(InstalledRecord(null, "Changed outside Conduit", null, reportedIdentity, "", now, "external"))
        return true
    }

    fun add(r: InstalledRecord) { file.parentFile?.mkdirs(); file.writeText(json.encodeToString((all() + r).takeLast(100))) }
}

data class UpdateInfo(val record: InstalledRecord, val latest: CatalogEntry?, val removed: Boolean) {
    val text: String get() = when {
        removed -> "${record.name} is no longer on the firmware list. Consider returning to stock V15."
        else -> "${record.name} ${latest?.version ?: "update"} is available (you have ${record.version ?: "an older build"})."
    }
}

object UpdateCheck {
    /** Alerts for the firmware currently on the unit: a changed package for the same catalog entry, or one that was dropped. */
    fun available(history: List<InstalledRecord>, catalog: Catalog): List<UpdateInfo> {
        val cur = history.lastOrNull() ?: return emptyList()
        val id = cur.entryId ?: return emptyList()
        if (Preflight.isStockProduct(cur.product)) return emptyList()
        val entry = catalog.entries.firstOrNull { it.id == id }
        return when {
            entry == null -> listOf(UpdateInfo(cur, null, removed = true))
            entry.sha256 != null && entry.sha256 != cur.sha256 -> listOf(UpdateInfo(cur, entry, removed = false))
            else -> emptyList()
        }
    }
}
