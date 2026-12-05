package fm1.core.backup

import fm1.core.*
import java.time.Duration
import java.time.Instant
import java.util.Base64

sealed interface RestoreResult {
    /** Everything written and read back equal. [summary] is a plain-words line for the user. */
    data class Done(val summary: String, val written: Int, val skipped: Int) : RestoreResult
    /** Nothing was written. */
    data class Refused(val message: String) : RestoreResult
    /** Writing started. [partial] says some objects were already replaced; the safety backup can bring the old state back. */
    data class Failed(val message: String, val partial: Boolean) : RestoreResult
}

/**
 * Writes a Conduit backup back to a unit. HARD RULES (see vault specs/backup-restore-protocol-spec.md): same firmware family only;
 * the caller must supply a safety backup of what is on the unit now (taken moments before) and nothing is written without it;
 * each object is read back and compared after it is written; any failure aborts the open write and stops.
 *
 * v1 scope: the settings (object 0), slots A to D (1..4) and the 64 user sounds (16..79), in that order. Sample slots are never
 * touched (they need destructive SMP_* commands). Writes are never retried.
 */
object GrimmRestore {
    /** The only objects this restore may ever PUT. */
    internal val ALLOWED_OBJECTS: Set<Int> = (setOf(0) + (1..4) + (16..79)).toSet()
    /** Safety backups older than this are not "moments before". */
    internal val SAFETY_MAX_AGE: Duration = Duration.ofMinutes(15)
    private const val PUT = 22
    private const val BEGIN = 0; private const val DATA = 1; private const val COMMIT = 2; private const val ABORT = 3
    private const val STOP_MESSAGE = "Stop the sequencer and let every note finish, then try again."

    suspend fun restore(
        transport: Transport, file: BackupFile, safety: BackupFile,
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): RestoreResult = restoreAt(transport, file, safety, onProgress)

    /** Same as [restore] with an injectable clock and reply timeouts (tests). */
    internal suspend fun restoreAt(
        transport: Transport, file: BackupFile, safety: BackupFile,
        onProgress: (Float, String) -> Unit = { _, _ -> },
        now: () -> Instant = { Instant.now() },
        timeoutMs: Long = 3000, commitTimeoutMs: Long = 10_000,
    ): RestoreResult {
        // 1. Everything that can be judged from the two files alone, before the unit is even opened.
        if (file.family != "grimm") return RestoreResult.Refused("This backup is not for a GR!MM unit (${file.family}). Nothing was written.")
        if (file.format != BackupFile.FORMAT || file.version != 1) return RestoreResult.Refused("This is not a backup file Conduit can read. Nothing was written.")
        if (!runCatching { file.verify() }.getOrDefault(false)) return RestoreResult.Refused("The backup file failed its checksum check, so it was not used. Nothing was written.")
        if (safety.family != "grimm" || safety.format != BackupFile.FORMAT || !runCatching { safety.verify() }.getOrDefault(false))
            return RestoreResult.Refused("The safety backup of the unit is not valid. Nothing was written.")
        val made = runCatching { Instant.parse(safety.created) }.getOrNull()
            ?: return RestoreResult.Refused("The safety backup has no readable date. Nothing was written.")
        val age = Duration.between(made, now())
        if (age > SAFETY_MAX_AGE || age < Duration.ofMinutes(-1))
            return RestoreResult.Refused("The safety backup of the unit is not fresh. Take a new one and try again. Nothing was written.")

        // The objects to write, decoded once and checked against the file's own manifest.
        val byId = HashMap<Int, BackupObject>()
        for (o in file.objects) if (o.id in ALLOWED_OBJECTS && byId.put(o.id, o) != null)
            return RestoreResult.Refused("The backup file lists object ${o.id} twice. Nothing was written.")
        if (byId.isEmpty()) return RestoreResult.Refused("The backup file holds nothing Conduit can restore. Nothing was written.")
        val plan = ArrayList<Pair<BackupObject, ByteArray>>()
        for (id in ALLOWED_OBJECTS.sorted()) {
            val o = byId[id] ?: continue
            val raw = runCatching { Base64.getDecoder().decode(o.data) }.getOrNull()
            if (raw == null || raw.size != o.len || EditorCodec.crc32(raw) != o.crc32)
                return RestoreResult.Refused("Object ${o.name} does not match the backup's own checksum. Nothing was written.")
            plan += o to raw
        }

        // 2. The unit: positively GR!MM, same layout as the file.
        val link = transport.open(5000, ::looksFm1) ?: return RestoreResult.Refused("No FM-1 found. Connect it over USB and turn it on.")
        var committed = 0
        var commitSent = false
        try {
            val ident = identify(link, 1500).identity
            if (ident == null) return RestoreResult.Refused("The FM-1 did not answer the identity request.")
            if (ident.text != GrimmBackup.IDENTITY) return RestoreResult.Refused("This backup is for GR!MM, but the unit reports ${ident.text}. Nothing was written.")
            val ed = GrimmEditor(link, timeoutMs)
            val info = ed.info() ?: return RestoreResult.Refused("The FM-1 did not answer GR!MM's editor request. Nothing was written.")
            if (info.format != 1 || info.soundSize != 64 || info.userSounds != 64 || info.slotSize != 2532 || info.settingsSize !in 168..170)
                return RestoreResult.Refused("This GR!MM (${info.version}) uses a data layout Conduit does not know. Nothing was written.")
            if (file.objectFormat != info.format)
                return RestoreResult.Refused("This backup uses data format ${file.objectFormat} but the unit uses ${info.format}. Nothing was written.")
            if (safety.objectFormat != info.format)
                return RestoreResult.Refused("The safety backup uses another data format than the unit. Nothing was written.")
            for ((o, raw) in plan) {
                val ok = when (o.id) {
                    0 -> raw.size in 168..info.settingsSize     // older, shorter settings are upgraded by the unit; longer ones are refused
                    in 1..4 -> raw.size == info.slotSize
                    else -> raw.size == info.soundSize
                }
                if (!ok) return RestoreResult.Refused("Object ${o.name} is ${raw.size} bytes but this unit expects a different size. Nothing was written.")
            }

            // 3. Write, one object at a time, each read back before the next.
            val put = Put(link, timeoutMs, commitTimeoutMs)
            val skipped = file.samples.size
            for ((n, pair) in plan.withIndex()) {
                val (o, raw) = pair
                onProgress(n / plan.size.toFloat(), "Writing ${o.name}")
                // manifest check again, right at the write
                val crc = EditorCodec.crc32(raw)
                if (raw.size != o.len || crc != o.crc32) return RestoreResult.Failed("Object ${o.name} no longer matches its checksum. Stopped.", committed > 0)
                var rc = put.op(BEGIN, o.id, byteArrayOf(info.format.toByte()) + EditorCodec.u35(raw.size.toLong()) + EditorCodec.u35(crc))
                if (rc != 0) return stopped(put, o, rc, committed, "starting")
                var off = 0
                while (off < raw.size) {
                    val piece = raw.copyOfRange(off, minOf(off + 256, raw.size))
                    rc = put.op(DATA, o.id, EditorCodec.u35(off.toLong()) + EditorCodec.pack7(piece))
                    if (rc != 0) return stopped(put, o, rc, committed, "sending")
                    off += piece.size
                }
                commitSent = true
                rc = put.op(COMMIT, o.id, ByteArray(0), commit = true)
                if (rc != 0) return stopped(put, o, rc, committed, "saving")
                committed++
                val back = ed.readObject(o.id, if (o.id == 0) info.settingsSize else raw.size)
                if (!matches(o.id, raw, back, info.settingsSize))
                    return RestoreResult.Failed("${o.name} was written but reads back different. Restore stopped; $committed object(s) were replaced. Use the safety backup to put the unit back.", true)
            }
            onProgress(1f, "Done")
            return RestoreResult.Done("Restored the settings, slots A to D and the 64 user sounds ($committed objects, each read back and checked). " +
                "Sample slots were not touched${if (skipped > 0) " ($skipped in the backup were left out)" else ""}.", committed, skipped)
        } catch (e: EditorError) {
            return RestoreResult.Failed((e.message ?: "The unit did not answer.") + " Restore stopped; $committed object(s) were replaced.", committed > 0 || commitSent)
        } catch (e: LinkLost) {
            return RestoreResult.Failed("The USB connection dropped during the restore. $committed object(s) were replaced. Reconnect and use the safety backup if the unit misbehaves.", committed > 0 || commitSent)
        } finally { runCatching { link.close() } }
    }

    /** A step was refused or went wrong: abort the open write (best effort) and report. */
    private suspend fun stopped(p: Put, o: BackupObject, rc: Int, committed: Int, what: String): RestoreResult {
        p.abort(o.id)
        if (rc == 3) {
            return if (committed == 0) RestoreResult.Refused(STOP_MESSAGE)
            else RestoreResult.Failed("$STOP_MESSAGE $committed object(s) were already replaced; the safety backup can bring the old state back.", true)
        }
        val why = when (rc) { 1 -> "refused the request"; 2 -> "refused the contents"; 4 -> "failed to save to flash"; 5 -> "lost the write in progress"; else -> "answered code $rc" }
        return RestoreResult.Failed("The unit $why while $what ${o.name}. Restore stopped; $committed object(s) were replaced.", committed > 0)
    }

    /**
     * Byte-for-byte, except the settings: a shorter (older) settings object is upgraded by the unit, which rewrites its version
     * byte (167) and fills what the file did not have, so only the bytes the file holds are compared, minus byte 167.
     * A settings object of the unit's own size is compared strictly.
     */
    internal fun matches(id: Int, wrote: ByteArray, back: ByteArray, unitSettingsSize: Int): Boolean {
        if (id != 0 || wrote.size == unitSettingsSize) return wrote.contentEquals(back)
        if (back.size != unitSettingsSize || back.size < wrote.size) return false
        return wrote.indices.all { it == 167 || wrote[it] == back[it] }
    }

    /** Write-side client: one request, one reply, never retried. Only PUT (22) on allowed objects can leave through here. */
    private class Put(val link: SysexLink, val timeoutMs: Long, val commitTimeoutMs: Long) {
        private val head = byteArrayOf(0x7D, 0x47, 0x52)

        suspend fun op(op: Int, obj: Int, args: ByteArray, commit: Boolean = false): Int {
            require(obj in ALLOWED_OBJECTS) { "object $obj is not restorable" }
            link.send(byteArrayOf(0xF0.toByte()) + head + byteArrayOf(PUT.toByte(), op.toByte(), obj.toByte()) + args + byteArrayOf(0xF7.toByte()))
            val end = System.currentTimeMillis() + (if (commit) commitTimeoutMs else timeoutMs)
            while (System.currentTimeMillis() < end) {
                val m = link.receive(minOf(250L, end - System.currentTimeMillis()).coerceAtLeast(1)) ?: continue
                if (m.size == 9 && m[0] == 0xF0.toByte() && m[1] == head[0] && m[2] == head[1] && m[3] == head[2] && m[4].toInt() == PUT
                    && m[5].toInt() == op && m[6].toInt() == obj) return m[7].toInt()
            }
            throw EditorError("The FM-1 did not answer a write request (object $obj).")
        }

        suspend fun abort(obj: Int) { runCatching { op(ABORT, obj, ByteArray(0)) } }
    }
}
