package fm1.core.backup

import fm1.core.*
import java.util.Base64

/**
 * Read-only backup of a unit running JIANT FM (protocol: see [JiantEditor] for the pinned upstream commit).
 * Sequence: INFO only, classify (refuse anything that is not positively JIANT with the read capability), then
 * BACKUP_LIST and BACKUP_GET. Each object's CRC-32 is checked against the LIST; a unit that changed meanwhile restarts
 * the whole backup from LIST (bounded). Writes nothing: BACKUP_PUT and the preference commands are never sent.
 * Side effect on the unit: LIST stops the transport and holds autosave while the traffic lasts.
 */
object JiantBackup {
    private const val ATTEMPTS = 3
    private const val STOP_MESSAGE = "Playback is running on the FM-1. Press STOP on the unit, then run the backup again."

    private val SONG_LETTER = "ABCD"

    private fun known(id: Int) = id in 0..10 || id in 40..71

    private fun nameOf(id: Int): String = when (id) {
        0 -> "music playing now"
        1 -> "settings"
        in 2..5 -> "current song section ${SONG_LETTER[id - 2]}"
        6 -> "user presets 1-16"
        7 -> "user presets 17-32"
        8 -> "FM6 bank (retired, always empty)"
        9 -> "FM6 patches of user presets"
        10 -> "song index"
        in 40..71 -> "song ${(id - 40) / 4 + 1} section ${SONG_LETTER[(id - 40) % 4]}"
        else -> "unknown object $id"
    }

    private fun obj(id: Int, raw: ByteArray, restorable: Boolean) =
        BackupObject(id, nameOf(id), raw.size, EditorCodec.crc32(raw), sha256Hex(raw), Base64.getEncoder().encodeToString(raw), restorable)

    suspend fun take(
        transport: Transport, now: () -> String = { java.time.Instant.now().toString() },
        onProgress: (Float, String) -> Unit = { _, _ -> },
        timeoutMs: Long = 2500,
    ): BackupResult {
        val link = transport.open(5000, ::looksFm1) ?: return BackupResult.Refused("No FM-1 found. Connect it over USB and turn it on.")
        try {
            val ed = JiantEditor(link, timeoutMs)
            // 1. the only thing sent before the unit is classified: the read-only INFO
            val raw = ed.rawInfo() ?: return BackupResult.Refused("The FM-1 did not answer JIANT's editor request. Nothing else was sent.")
            val info = JiantInfo.parse(raw)
                ?: return BackupResult.Refused("The FM-1 answered, but not like JIANT FM (it may run SLOOP or another firmware). Nothing was read.")
            classify(info)?.let { return BackupResult.Refused(it) }

            var restarts = 0
            var lastWhy = ""
            repeat(ATTEMPTS) {
                try {
                    val (objects, notes) = capture(ed, info, onProgress)
                    val tag = info.protocolTag
                    val file = BackupFile(
                        family = "jiant", protocol = tag?.let { it.first * 100 + it.second } ?: 0, objectFormat = 1,
                        firmware = info.version, identity = null, created = now(), objects = objects, notes = notes + listOf(
                            if (tag != null) "JIANT protocol tag ${tag.first}.${tag.second}" else "JIANT reported no protocol tag (older firmware)",
                        ))
                    if (!file.verify()) return BackupResult.Failed("The backup failed its own checksum check. Nothing was saved.")
                    return BackupResult.Done(file, ed.retriesUsed + restarts)
                } catch (c: JiantChanged) { restarts++; lastWhy = c.message ?: "" }
            }
            return BackupResult.Failed("The FM-1 kept changing while it was read ($lastWhy). Stop playback, leave the unit alone and try again.")
        } catch (e: EditorError) { return BackupResult.Failed(e.message ?: "Backup failed.")
        } catch (e: LinkLost) { return BackupResult.Failed("The USB connection dropped during the backup. Reconnect and try again.")
        } finally { runCatching { link.close() } }
    }

    /** Null if the unit is positively JIANT with backup read; else the reason it is refused. */
    private fun classify(info: JiantInfo): String? {
        val caps = info.backupCaps
        val markerSeen = info.isJiantMarker
        // An unknown tag before both the capability and the marker were seen leaves the unit unclassified.
        if (info.unknownTag != null && (caps == null || !markerSeen))
            return "The FM-1 reports firmware Conduit cannot classify (\"${info.version}\"). Nothing was read."
        if (!markerSeen) {
            val what = when {
                info.version.startsWith("FELUCCA", ignoreCase = true) -> "Felucca"
                else -> "\"${info.version}\""
            }
            return "This backup is for JIANT FM, but the unit reports $what. Nothing was read."
        }
        if (caps == null || caps and 1 == 0)
            return "This JIANT (${info.version}) does not offer a backup read. Update JIANT and try again. Nothing was read."
        return null
    }

    /** One pass: LIST, every object, settle LIST. Throws [JiantChanged] when the unit moved under it. */
    private suspend fun capture(ed: JiantEditor, info: JiantInfo, onProgress: (Float, String) -> Unit): Pair<List<BackupObject>, List<String>> {
        val first = list(ed)
        val total = first.sumOf { it.size }.coerceAtLeast(1)
        var done = 0
        val objects = ArrayList<BackupObject>()
        for (o in first) {
            val bytes = ByteArray(o.size)
            var off = 0
            while (off < o.size) {
                val n = minOf(256, o.size - off)
                val g = ed.get(o.id, off, n)
                when (g.rc) {
                    0 -> {}
                    3 -> throw EditorError(STOP_MESSAGE)
                    5 -> throw JiantChanged("the object list went stale at object ${o.id}")
                    else -> throw EditorError("The FM-1 refused to read ${nameOf(o.id)} (code ${g.rc}).")
                }
                g.data.copyInto(bytes, off); off += n
                done += n
                onProgress(done / total.toFloat(), "Reading ${nameOf(o.id)}")
            }
            if (EditorCodec.crc32(bytes) != o.crc) throw JiantChanged("${nameOf(o.id)} no longer matches the list")
            objects += obj(o.id, bytes, restorable = o.id != 8 && known(o.id))
        }
        // settle check: a second list must describe the same objects (the live music snapshot, id 0, may differ)
        val again = list(ed)
        fun key(l: List<JiantListed>) = l.filter { it.id != 0 }.map { Triple(it.id, it.size, it.crc) }
        if (key(first) != key(again)) throw JiantChanged("the object list changed during the backup")

        val notes = ArrayList<String>()
        val songs = if (first.any { it.id in 64..71 }) 8 else 6
        notes += "$songs songs on this firmware (${objects.size} objects)"
        notes += "Object 1 (settings) carries this unit's panel calibration; do not restore it onto another unit."
        if (first.any { it.id == 8 }) notes += "Object 8 (retired FM6 bank) is stored but not restorable: JIANT lists it empty since 1.0.3 and ignores it."
        val unknown = first.filter { !known(it.id) }.map { it.id }
        if (unknown.isNotEmpty()) notes += "Unknown object ids stored but locked: $unknown"
        if (info.unknownTag != null) notes += "INFO carried a tag Conduit does not know (0x${info.unknownTag.toString(16)}); parsing stopped there."
        notes += "Not included: FM6 voice bank (no read command), wavetables; whether MENU settings and favourites live in object 1 is unverified."
        notes += "Taking this backup stopped playback on the unit and held autosave while it ran."
        return objects to notes
    }

    private suspend fun list(ed: JiantEditor): List<JiantListed> {
        val l = ed.list()
        when (l.rc) {
            0 -> {}
            3 -> throw EditorError(STOP_MESSAGE)
            else -> throw EditorError("The FM-1 refused the object list (code ${l.rc}).")
        }
        val objs = l.objects.filter { it.id !in 32..34 }   // Felucca's retired sample slots; JIANT has none
        if (objs.map { it.id }.toSet().size != objs.size || objs.size < 2 || objs[0].id != 0 || objs[1].id != 1)
            throw EditorError("The FM-1's object list is not one Conduit understands. Nothing was saved.")
        for (o in objs) if (o.size > JiantEditor.MAX_OBJECT || (o.size == 0 && o.crc != 0L))
            throw EditorError("The FM-1 listed an impossible object (${o.id}). Nothing was saved.")
        return objs
    }
}
