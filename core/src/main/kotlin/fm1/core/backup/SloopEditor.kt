package fm1.core.backup

import fm1.core.SysexLink

/** What SLOOP's INFO reply says about the unit. */
class SloopInfo(val version: String, val protocol: Int, val pCount: Int, val gCount: Int, val tracks: Int)

/** One entry of BK_LIST: an object's id, length and CRC-32. */
class SloopListed(val id: Int, val len: Int, val crc: Long)

/** The outcome of reading INFO: either a unit positively identified as SLOOP, or the reason it is not one. */
sealed interface SloopIdentity {
    data class Sloop(val info: SloopInfo) : SloopIdentity
    data class NotSloop(val why: String) : SloopIdentity
}

/**
 * Read-only client for SLOOP's editor protocol (head F0 7D 46 4C): INFO (1), BK_LIST (34) and BK_GET (35) only.
 * There is deliberately no method that sends any other command: no BK_PUT (36), no sample writes (11..14).
 * Every request gets one reply with the same head and command; one that gets none (the first after opening a
 * port can be lost) is asked again, as all three reads change nothing on the unit.
 */
class SloopEditor(private val link: SysexLink, private val timeoutMs: Long = 3000, private val tries: Int = 3) {
    var retriesUsed = 0; private set

    private val head = byteArrayOf(0x7D, 0x46, 0x4C)

    private fun frame(cmd: Int, args: ByteArray): ByteArray =
        byteArrayOf(0xF0.toByte()) + head + byteArrayOf(cmd.toByte()) + args + byteArrayOf(0xF7.toByte())

    /** Reply bytes after the command byte (F0/head/cmd/F7 removed), or null if no reply came. Only the three read commands may pass. */
    private suspend fun ask(cmd: Int, args: ByteArray = ByteArray(0), wait: Long = timeoutMs): ByteArray? {
        require(cmd == CMD_INFO || cmd == CMD_BK_LIST || cmd == CMD_BK_GET) { "command $cmd is not a read" }
        repeat(tries) { attempt ->
            if (attempt > 0) retriesUsed++
            link.send(frame(cmd, args))
            val end = System.currentTimeMillis() + wait
            while (System.currentTimeMillis() < end) {
                val m = link.receive(minOf(250L, end - System.currentTimeMillis()).coerceAtLeast(1)) ?: continue
                if (m.size >= 6 && m[0] == 0xF0.toByte() && m[1] == head[0] && m[2] == head[1] && m[3] == head[2] && m[4].toInt() == cmd &&
                    m[m.size - 1] == 0xF7.toByte())
                    return m.copyOfRange(5, m.size - 1)
            }
        }
        return null
    }

    /** INFO, and a positive classification. Nothing but INFO has been sent when this returns. Null if no reply came. */
    suspend fun identify(): SloopIdentity? {
        val r = ask(CMD_INFO) ?: return null
        return classify(r)
    }

    companion object {
        const val CMD_INFO = 1
        const val CMD_BK_LIST = 34
        const val CMD_BK_GET = 35
        const val MIN_PROTOCOL = 6      // v6 (SLOOP 2.3) introduced backup
        const val MAX_PROTOCOL = 15

        /**
         * SLOOP's INFO: version string, NENGINES, P_COUNT, G_COUNT, NSTEP, P_E0, NENGINES name strings, NTRK, protocol byte.
         * It ends right after the protocol byte. JIANT shares the head and the command number but sends CHAIN_ROWS (16)
         * and a run of tags after NTRK, so anything with extra bytes, a JIANT name or a protocol byte outside 6..15 is refused.
         */
        fun classify(r: ByteArray): SloopIdentity {
            fun no(why: String) = SloopIdentity.NotSloop(why)
            if (r.any { it < 0 }) return no("The reply was not 7-bit data.")
            val nul = r.indexOf(0)
            if (nul < 1) return no("The reply has no version string.")
            val version = String(r, 0, nul, Charsets.US_ASCII)
            val up = version.uppercase()
            if (up.startsWith("JIANT")) return no("This unit runs JIANT, not SLOOP.")
            if (!(up.startsWith("FELUCCA") || up.startsWith("SLOOP"))) return no("This unit reports \"$version\", not SLOOP.")
            var i = nul + 1
            if (r.size < i + 5) return no("The reply is too short.")
            val nEng = r[i++].toInt(); val pCount = r[i++].toInt(); val gCount = r[i++].toInt(); i++ /* NSTEP */; i++ /* P_E0 */
            if (nEng !in 1..32) return no("The reply lists an impossible number of engines.")
            repeat(nEng) {
                val e = (i until r.size).firstOrNull { r[it].toInt() == 0 } ?: return no("The engine list is cut short.")
                i = e + 1
            }
            val rest = r.size - i
            if (rest < 2) return no("This firmware is older than SLOOP's backup protocol (no protocol version).")
            if (rest > 2) return no("This unit's INFO has extra data after the track count, which is not SLOOP's layout (JIANT or another firmware).")
            val tracks = r[i].toInt(); val proto = r[i + 1].toInt()
            if (proto < MIN_PROTOCOL) return no("This SLOOP (protocol $proto) is older than 2.3 and has no backup.")
            if (proto > MAX_PROTOCOL) return no("This SLOOP uses protocol $proto, newer than Conduit knows.")
            return SloopIdentity.Sloop(SloopInfo(version, proto, pCount, gCount, tracks))
        }
    }

    /** BK_LIST: the objects the unit holds. Also makes the unit snapshot its working project and settings for GET. */
    suspend fun list(): List<SloopListed> {
        val r = ask(CMD_BK_LIST, wait = timeoutMs * 3) ?: throw EditorError("The FM-1 did not answer the backup list request.")
        if (r.size < 2) throw EditorError("The backup list reply was cut short.")
        if (r[0].toInt() != 0) throw EditorError(if (r[0].toInt() == 4) "This SLOOP reports no flash storage, so there is nothing to back up." else "The FM-1 refused the backup list (code ${r[0]}).")
        val n = r[1].toInt()
        if (n < 0 || r.size != 2 + 11 * n) throw EditorError("The backup list reply has an unexpected size.")
        return (0 until n).map { k ->
            val at = 2 + 11 * k
            SloopListed(r[at].toInt(), EditorCodec.readU35(r, at + 1).toInt(), EditorCodec.readU35(r, at + 6))
        }
    }

    /** Thrown when the unit says its snapshot is gone (rc 5): list again. */
    class SnapshotGone : Exception()

    /** One BK_GET piece (1..256 bytes). */
    suspend fun get(id: Int, off: Int, count: Int): ByteArray {
        require(count in 1..256)
        val r = ask(CMD_BK_GET, byteArrayOf(id.toByte()) + EditorCodec.u35(off.toLong()) + EditorCodec.u14(count))
            ?: throw EditorError("The FM-1 did not answer a read request (object $id).")
        if (r.size < 9 || r[0].toInt() != id) throw EditorError("Unexpected reply to a read of object $id.")
        val rc = r[1].toInt()
        if (rc == 5) throw SnapshotGone()
        if (rc != 0) throw EditorError("The FM-1 refused to read object $id (code $rc).")
        if (EditorCodec.readU35(r, 2).toInt() != off || EditorCodec.readU14(r, 7) != count) throw EditorError("A read of object $id came back for another range.")
        val data = EditorCodec.unpack7(r, 9, r.size) ?: throw EditorError("A read of object $id was not valid 7-bit data.")
        if (data.size != count) throw EditorError("A read of object $id came back ${data.size} bytes, wanted $count.")
        return data
    }

    /** All [size] bytes of an object, 256 at a time. */
    suspend fun readObject(id: Int, size: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var off = 0
        while (off < size) {
            val n = minOf(256, size - off)
            out.write(get(id, off, n)); off += n
        }
        return out.toByteArray()
    }
}
