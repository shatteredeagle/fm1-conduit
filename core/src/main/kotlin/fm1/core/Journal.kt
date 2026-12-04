package fm1.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** What the app was doing when it last wrote the journal; survives an app restart so Resume can be offered. */
@Serializable
data class JournalEntry(
    val sha256: String,
    val title: String,
    val product: String,
    val startedAt: Long,
    val phase: String,
    val note: String = "",
    val log: List<String> = emptyList(),
)

class InstallJournal(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    private val json = Json { ignoreUnknownKeys = true }

    fun pending(): JournalEntry? = runCatching { json.decodeFromString<JournalEntry>(file.readText()) }.getOrNull()

    fun begin(pkg: FirmwarePackage, title: String) = write(JournalEntry(pkg.sha256, title, pkg.product, now(), Phase.CHECKING.name))

    fun update(phase: Phase, log: List<String>, note: String = "") {
        val cur = pending() ?: return
        write(cur.copy(phase = phase.name, note = note, log = log.takeLast(300)))
    }

    /** Called when the unit is known to be in a good, settled state. */
    fun clear() { file.delete() }

    /** Plain-text report for sharing with a bug report or a helper. */
    fun report(entry: JournalEntry?, extra: List<String> = emptyList()): String = buildString {
        appendLine("FM-1 Conduit install report")
        if (entry != null) {
            appendLine("package: ${entry.title} (${entry.product})")
            appendLine("sha256: ${entry.sha256}")
            appendLine("phase: ${entry.phase}")
            if (entry.note.isNotEmpty()) appendLine("note: ${entry.note}")
        }
        extra.forEach { appendLine(it) }
        appendLine("--- log ---")
        entry?.log?.forEach { appendLine(it) }
    }

    private fun write(e: JournalEntry) { file.parentFile?.mkdirs(); file.writeText(json.encodeToString(e)) }
}
