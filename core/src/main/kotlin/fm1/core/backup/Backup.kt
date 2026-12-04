package fm1.core.backup

import fm1.core.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Base64

/** One saved blob of the unit's data. [data] is base64. */
@Serializable
data class BackupObject(val id: Int, val name: String, val len: Int, val crc32: Long, val sha256: String, val data: String, val restorable: Boolean = true)

/** A Conduit backup of one unit running one firmware. Plain JSON so it can be inspected and shared. */
@Serializable
data class BackupFile(
    val format: String = FORMAT, val version: Int = 1,
    val family: String, val protocol: Int, val objectFormat: Int, val firmware: String, val identity: String?,
    val created: String, val objects: List<BackupObject>, val samples: List<BackupObject> = emptyList(),
    val notes: List<String> = emptyList(),
) {
    fun toJson(): String = Json { prettyPrint = false }.encodeToString(this)
    fun verify(): Boolean = (objects + samples).all {
        val raw = Base64.getDecoder().decode(it.data)
        raw.size == it.len && EditorCodec.crc32(raw) == it.crc32 && sha256Hex(raw) == it.sha256
    }
    companion object {
        const val FORMAT = "conduit-backup"
        fun fromJson(s: String): BackupFile = Json { ignoreUnknownKeys = true }.decodeFromString(s)
    }
}

sealed interface BackupResult {
    data class Done(val file: BackupFile, val retries: Int) : BackupResult
    data class Refused(val message: String) : BackupResult
    data class Failed(val message: String) : BackupResult
}

private fun obj(id: Int, name: String, raw: ByteArray, restorable: Boolean = true) =
    BackupObject(id, name, raw.size, EditorCodec.crc32(raw), sha256Hex(raw), Base64.getEncoder().encodeToString(raw), restorable)

/**
 * Read-only backup of a unit running GR!MM: the settings, slots A to D, the 64 user sounds and the sample slots.
 * Every object is read twice and must be identical (the unit reports no checksum on reads). Writes nothing.
 */
object GrimmBackup {
    const val IDENTITY = "FM-1_966"
    private const val SETTINGS = 0
    private val SLOTS = 1..4
    private const val SOUND0 = 16
    private const val SAMPLE0 = 5

    suspend fun take(
        transport: Transport, now: () -> String = { java.time.Instant.now().toString() },
        onProgress: (Float, String) -> Unit = { _, _ -> },
        timeoutMs: Long = 3000,
    ): BackupResult {
        val link = transport.open(5000, ::looksFm1) ?: return BackupResult.Refused("No FM-1 found. Connect it over USB and turn it on.")
        try {
            val ident = identify(link, 1500).identity
            if (ident == null) return BackupResult.Refused("The FM-1 did not answer the identity request.")
            if (ident.text != IDENTITY) return BackupResult.Refused("This backup is for GR!MM, but the unit reports ${ident.text}.")
            val ed = GrimmEditor(link, timeoutMs)
            val info = ed.info() ?: return BackupResult.Refused("The FM-1 did not answer GR!MM's editor request.")
            if (info.format != 1 || info.soundSize != 64 || info.userSounds != 64 || info.slotSize != 2532 || info.settingsSize !in 168..170)
                return BackupResult.Refused("This GR!MM (${info.version}) uses a data layout Conduit does not know. Nothing was read.")

            val plan = ArrayList<Triple<Int, String, Int>>()
            plan += Triple(SETTINGS, "settings", info.settingsSize)
            for (s in SLOTS) plan += Triple(s, "slot ${"ABCD"[s - 1]}", info.slotSize)
            for (k in 0 until 64) plan += Triple(SOUND0 + k, "sound ${k + 1}", 64)
            val sampleStates = if (info.sampleSlots > 0) ed.sampleStates() else emptyList()
            val total = plan.size + sampleStates.count { it == 1 }
            var done = 0
            val objects = ArrayList<BackupObject>()
            for ((id, name, size) in plan) {
                objects += obj(id, name, stableRead(ed, id, size))
                onProgress(++done / total.toFloat(), "Reading $name")
            }
            val notes = ArrayList<String>()
            val samples = ArrayList<BackupObject>()
            for ((k, state) in sampleStates.withIndex()) {
                if (state == 2) return BackupResult.Failed("Sample slot ${k + 1} is still being checked. Wait a moment and try again.")
                if (state != 1) continue
                val header = stableRead(ed, SAMPLE0 + k, 512)
                val dataLen = (header[16].toInt() and 0xFF) or ((header[17].toInt() and 0xFF) shl 8) or ((header[18].toInt() and 0xFF) shl 16) or ((header[19].toInt() and 0xFF) shl 24)
                if (dataLen < 0 || dataLen > 1_000_000) return BackupResult.Failed("Sample slot ${k + 1} reports an impossible length.")
                val data = if (dataLen == 0) ByteArray(0) else stableRead(ed, SAMPLE0 + k, dataLen, from = 512)
                samples += obj(SAMPLE0 + k, "sample ${k + 1}", header + data)
                onProgress(++done / total.toFloat(), "Reading sample ${k + 1}")
            }
            val file = BackupFile(family = "grimm", protocol = info.protocol, objectFormat = info.format, firmware = info.version,
                identity = ident.text, created = now(), objects = objects, samples = samples, notes = notes)
            if (!file.verify()) return BackupResult.Failed("The backup failed its own checksum check. Nothing was saved.")
            return BackupResult.Done(file, ed.retriesUsed)
        } catch (e: EditorError) { return BackupResult.Failed(e.message ?: "Backup failed.")
        } catch (e: LinkLost) { return BackupResult.Failed("The USB connection dropped during the backup. Reconnect and try again.")
        } finally { runCatching { link.close() } }
    }

    /** Read twice; if the two reads differ, read once more and require two equal ones (something moved meanwhile). */
    private suspend fun stableRead(ed: GrimmEditor, id: Int, size: Int, from: Int = 0): ByteArray {
        var a = ed.readObject(id, size, from)
        repeat(3) {
            val b = ed.readObject(id, size, from)
            if (a.contentEquals(b)) return a
            a = b
        }
        throw EditorError("Object $id kept changing while it was read. Stop playback and try again.")
    }
}
