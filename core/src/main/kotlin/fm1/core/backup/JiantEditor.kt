package fm1.core.backup

import fm1.core.SysexLink

/*
 * Read-only client for the editor protocol of JIANT FM (head F0 7D 46 4C), written from the protocol facts in
 * juanjiant-bit/JIANT web/EDITOR_PROTOCOL.md, checked against firmware/src/editor_backup.c, firmware/src/editor.c and
 * web/fm1backup.js at commit ba6263fe47f5e7ef0b41bc6c8e97b82782821533 (read 2026-12-04). That repo moves several times
 * a day: re-diff before relying on a new layout. No vendor code is copied (GPL, Conduit is clean-room).
 */

/** What the INFO tag run said. Tags are positional: [id, version, payload...] with a fixed payload length per id. */
class JiantInfo(
    val version: String, val nEngines: Int, val pCount: Int, val gCount: Int, val nstep: Int, val pE0: Int,
    val ntrk: Int, val chainRows: Int, val tags: Map<Int, ByteArray>,
    /** First tag id this parser does not know (parsing stopped there), or null. */
    val unknownTag: Int?,
) {
    /** Tag 0x42 capability bits: bit0 LIST/GET, bit1 PUT. Null if the tag is absent. */
    val backupCaps: Int? get() = tags[TAG_BACKUP]?.get(0)?.toInt()
    /** Tag 0x4A 01 01: "this is JIANT". */
    val isJiantMarker: Boolean get() = tags[TAG_JIANT]?.firstOrNull()?.toInt() == 1
    /** Tag 0x43 02 major minor: the protocol version, absent on older firmware. */
    val protocolTag: Pair<Int, Int>? get() = tags[TAG_PROTO]?.let { it[0].toInt() to it[1].toInt() }

    companion object {
        const val TAG_BACKUP = 0x42
        const val TAG_JIANT = 0x4A
        const val TAG_PROTO = 0x43
        /** id -> (tag version byte, payload length), the doc's tag run. */
        private val TAGS = mapOf(
            0x55 to (1 to 1), 0x4D to (1 to 2), 0x42 to (1 to 1), 0x46 to (1 to 2), 0x53 to (1 to 1), 0x50 to (1 to 1),
            0x4E to (1 to 1), 0x52 to (1 to 1), 0x4C to (1 to 1), 0x56 to (1 to 1), 0x4A to (1 to 1), 0x4F to (1 to 1),
            0x44 to (1 to 1), 0x48 to (2 to 2), 0x45 to (2 to 2), 0x43 to (2 to 2), 0x59 to (1 to 1),
        )

        /** Parse INFO's reply (the bytes after the command byte). Null when the shape is not JIANT-like at all. */
        fun parse(r: ByteArray): JiantInfo? {
            var i = 0
            fun str(): String? {
                val end = (i until r.size).firstOrNull { r[it].toInt() == 0 } ?: return null
                if (end - i > 40 || (i until end).any { r[it] < 0x20 }) return null
                return String(r, i, end - i, Charsets.US_ASCII).also { i = end + 1 }
            }
            val version = str() ?: return null
            if (i + 5 > r.size) return null
            val nEngines = r[i].toInt(); val pCount = r[i + 1].toInt(); val gCount = r[i + 2].toInt(); val nstep = r[i + 3].toInt(); val pE0 = r[i + 4].toInt()
            i += 5
            if (nEngines !in 1..40) return null
            repeat(nEngines) { str() ?: return null }
            if (i + 2 > r.size) return null
            val ntrk = r[i].toInt(); val chain = r[i + 1].toInt(); i += 2
            val tags = LinkedHashMap<Int, ByteArray>()
            var unknown: Int? = null
            while (i < r.size) {
                val id = r[i].toInt()
                val spec = TAGS[id]
                if (spec == null || i + 1 >= r.size || r[i + 1].toInt() != spec.first) { unknown = id; break }
                if (i + 2 + spec.second > r.size) return null
                tags[id] = r.copyOfRange(i + 2, i + 2 + spec.second)
                i += 2 + spec.second
            }
            return JiantInfo(version, nEngines, pCount, gCount, nstep, pE0, ntrk, chain, tags, unknown)
        }
    }
}

/** One BACKUP_LIST row. */
class JiantListed(val id: Int, val size: Int, val crc: Long)

/** The unit changed under us (stale snapshot, CRC mismatch): the backup has to start again from LIST. */
class JiantChanged(message: String) : Exception(message)

/**
 * Read-only client: INFO (1), BACKUP_LIST (65) and BACKUP_GET (66) are the only commands it can put on the wire.
 * Commands 34..38 write device preferences and 67 is BACKUP_PUT, so [frame] refuses anything else outright.
 * One request at a time (the unit drops a request that arrives while another is outstanding); a request that gets no
 * reply is asked again, which is safe because none of these three changes anything.
 */
class JiantEditor(private val link: SysexLink, private val timeoutMs: Long = 2500, private val tries: Int = 3) {
    var retriesUsed = 0; private set

    companion object {
        const val INFO = 1; const val LIST = 65; const val GET = 66
        val ALLOWED = setOf(INFO, LIST, GET)
        private val HEAD = byteArrayOf(0x7D, 0x46, 0x4C)
        const val MAX_OBJECT = 3840          // the vendor's own sanity bound per object
    }

    private fun frame(cmd: Int, args: ByteArray): ByteArray {
        require(cmd in ALLOWED) { "JIANT command $cmd is not read-only; Conduit never sends it" }
        return byteArrayOf(0xF0.toByte()) + HEAD + byteArrayOf(cmd.toByte()) + args + byteArrayOf(0xF7.toByte())
    }

    /** Reply bytes after the command byte, or null if nothing matching came in [maxTries] asks. */
    private suspend fun ask(cmd: Int, args: ByteArray = ByteArray(0), waitMs: Long = timeoutMs, maxTries: Int = tries,
                            match: (ByteArray) -> Boolean = { true }): ByteArray? {
        repeat(maxTries) { attempt ->
            if (attempt > 0) retriesUsed++
            link.send(frame(cmd, args))
            val end = System.currentTimeMillis() + waitMs
            while (System.currentTimeMillis() < end) {
                val raw = link.receive(minOf(250L, end - System.currentTimeMillis()).coerceAtLeast(1)) ?: continue
                // MIDI realtime bytes (F8..FF) may sit inside a SysEx (clock): drop them
                val m = raw.filter { (it.toInt() and 0xFF) < 0xF8 }.toByteArray()
                if (m.size >= 6 && m[0] == 0xF0.toByte() && m[m.size - 1] == 0xF7.toByte() &&
                    m[1] == HEAD[0] && m[2] == HEAD[1] && m[3] == HEAD[2] && m[4].toInt() == cmd) {
                    val r = m.copyOfRange(5, m.size - 1)
                    if (match(r)) return r      // a late reply to an earlier try names another piece: skipped
                }
            }
        }
        return null
    }

    /** INFO's raw reply (after the command byte), or null if the unit never answered. */
    suspend fun rawInfo(): ByteArray? = ask(INFO)

    /** BACKUP_LIST: stops the transport on the unit. rc 0 with the objects, else the rc and no objects. */
    class Listing(val rc: Int, val objects: List<JiantListed>)

    suspend fun list(): Listing {
        val r = ask(LIST, waitMs = timeoutMs * 3, maxTries = 2) ?: throw EditorError("The FM-1 did not answer the object list request.")
        if (r.size < 3 || r[0].toInt() != 1) throw EditorError("Unexpected reply to the object list request.")
        val rc = r[1].toInt()
        if (rc != 0) return Listing(rc, emptyList())
        val n = r[2].toInt()
        if (r.size != 3 + 11 * n) throw EditorError("The object list from the FM-1 is incomplete.")
        val out = ArrayList<JiantListed>()
        for (k in 0 until n) {
            val p = 3 + 11 * k
            if (r[p + 5].toInt() > 15 || r[p + 10].toInt() > 15) throw EditorError("The object list from the FM-1 has an invalid number.")
            out += JiantListed(r[p].toInt(), EditorCodec.readU35(r, p + 1).toInt(), EditorCodec.readU35(r, p + 6))
        }
        return Listing(0, out)
    }

    class Got(val rc: Int, val data: ByteArray)

    /** One BACKUP_GET piece (1..256 bytes). A refusal comes back as its rc with no data. */
    suspend fun get(id: Int, off: Int, count: Int): Got {
        require(count in 1..256)
        val r = ask(GET, byteArrayOf(id.toByte()) + EditorCodec.u35(off.toLong()) + EditorCodec.u14(count),
            match = { it.size >= 7 && it[0].toInt() == id && it.all { b -> b >= 0 } && EditorCodec.readU35(it, 2) == off.toLong() })
            ?: throw EditorError("The FM-1 did not answer a read request (object $id).")
        val rc = r[1].toInt()
        if (rc != 0) return Got(rc, ByteArray(0))
        if (r.size < 9 || EditorCodec.readU14(r, 7) != count) throw EditorError("A read of object $id came back for another range.")
        val data = strictUnpack(r, 9, count) ?: throw EditorError("A read of object $id was not valid 7-bit data.")
        return Got(0, data)
    }

    /** pack7 of exactly [count] bytes: no short group, no stray mask bits, no trailing bytes. */
    private fun strictUnpack(a: ByteArray, from: Int, count: Int): ByteArray? {
        val out = ByteArray(count); var i = from; var j = 0
        while (j < count) {
            val n = minOf(7, count - j)
            if (i >= a.size) return null
            val mask = a[i++].toInt()
            if (mask < 0 || (mask shr n) != 0) return null
            for (k in 0 until n) {
                if (i >= a.size || a[i] < 0) return null
                out[j++] = (a[i++].toInt() or (((mask shr k) and 1) shl 7)).toByte()
            }
        }
        return if (i == a.size) out else null
    }
}
