package fm1.core.backup

import fm1.core.*

/**
 * Read-only backup of a unit running SLOOP (protocol v6 or newer): the working project, the settings, projects A..D,
 * the two user preset banks, the FM6 / SYN / MIDI / theme objects the firmware lists, and the user sample slots.
 *
 * The unit is first asked only INFO (command 1), whose layout tells SLOOP from JIANT (they share the head, and
 * the command numbers 34..36 mean other things on JIANT, one of them a settings write). Nothing else is sent
 * until the unit is positively SLOOP. Each object is read twice; the two reads must be equal and match the
 * CRC-32 the unit listed, or the whole backup starts again from a fresh list. Only commands 1, 34 and 35 are
 * ever sent. Writes nothing.
 */
object SloopBackup {
    const val FAMILY = "sloop"
    private const val ATTEMPTS = 3
    private val NAMES = mapOf(0 to "working project", 1 to "settings", 2 to "project A", 3 to "project B", 4 to "project C", 5 to "project D",
        6 to "user presets 1", 7 to "user presets 2", 8 to "FM6 patches", 9 to "SYN drum kits", 10 to "MIDI part", 11 to "theme",
        32 to "sample USR1", 33 to "sample USR2", 34 to "sample USR3", 35 to "sample USR4")
    private fun isSample(id: Int) = id in 32..35

    suspend fun take(
        transport: Transport, now: () -> String = { java.time.Instant.now().toString() },
        onProgress: (Float, String) -> Unit = { _, _ -> },
        timeoutMs: Long = 3000,
    ): BackupResult {
        val link = transport.open(5000, ::looksFm1) ?: return BackupResult.Refused("No FM-1 found. Connect it over USB and turn it on.")
        try {
            val ed = SloopEditor(link, timeoutMs)
            val ident = ed.identify() ?: return BackupResult.Refused("The FM-1 did not answer SLOOP's editor request, so it is not running SLOOP. Nothing was read.")
            val info = when (ident) {
                is SloopIdentity.NotSloop -> return BackupResult.Refused("${ident.why} Nothing was read.")
                is SloopIdentity.Sloop -> ident.info
            }
            var lastProblem = "Backup failed."
            repeat(ATTEMPTS) {
                try {
                    val listed = ed.list()
                    if (listed.map { it.id }.toSet().size != listed.size) return BackupResult.Failed("The unit's object list repeats an id.")
                    val total = listed.size.coerceAtLeast(1)
                    val objects = ArrayList<BackupObject>(); val samples = ArrayList<BackupObject>()
                    for ((n, o) in listed.sortedBy { it.id }.withIndex()) {
                        val name = NAMES[o.id] ?: "object ${o.id}"
                        val b = backupObject(o.id, name, stableRead(ed, o))
                        if (isSample(o.id)) samples += b else objects += b
                        onProgress((n + 1) / total.toFloat(), "Reading $name")
                    }
                    val notes = ArrayList<String>()
                    if (samples.isEmpty()) notes += "No user samples were present on the unit."
                    val file = BackupFile(family = FAMILY, protocol = info.protocol, objectFormat = info.protocol, firmware = info.version,
                        identity = null, created = now(), objects = objects, samples = samples, notes = notes)
                    if (!file.verify()) return BackupResult.Failed("The backup failed its own checksum check. Nothing was saved.")
                    return BackupResult.Done(file, ed.retriesUsed)
                } catch (e: SloopEditor.SnapshotGone) { lastProblem = "The unit dropped its snapshot while the backup was read."
                } catch (e: Changed) { lastProblem = e.message ?: lastProblem }
            }
            return BackupResult.Failed("$lastProblem Stop playback and do not touch the unit, then try again.")
        } catch (e: EditorError) { return BackupResult.Failed(e.message ?: "Backup failed.")
        } catch (e: LinkLost) { return BackupResult.Failed("The USB connection dropped during the backup. Reconnect and try again.")
        } finally { runCatching { link.close() } }
    }

    private class Changed(m: String) : Exception(m)

    private fun backupObject(id: Int, name: String, raw: ByteArray) =
        BackupObject(id, name, raw.size, EditorCodec.crc32(raw), sha256Hex(raw), java.util.Base64.getEncoder().encodeToString(raw))

    /** Read twice; both reads must be equal and match the length and CRC-32 BK_LIST gave. Otherwise the caller lists again. */
    private suspend fun stableRead(ed: SloopEditor, o: SloopListed): ByteArray {
        val a = ed.readObject(o.id, o.len)
        val b = ed.readObject(o.id, o.len)
        if (!a.contentEquals(b)) throw Changed("Object ${o.id} changed while it was read.")
        if (EditorCodec.crc32(a) != o.crc) throw Changed("Object ${o.id} does not match the checksum the unit listed.")
        return a
    }
}
