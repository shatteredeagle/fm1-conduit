package fm1.core.backup

import fm1.core.SysexLink

class EditorError(message: String) : Exception(message)

class GrimmInfo(
    val protocol: Int, val format: Int, val version: String, val userSounds: Int, val soundSize: Int, val factorySounds: Int,
    val slotSize: Int, val settingsSize: Int, val sampleSlots: Int, val samplesUsed: Int,
)

/**
 * Read-only client for GR!MM's editor protocol (head F0 7D 47 52): INFO, GET and sample INFO.
 * Nothing here writes to the unit. Every request gets one reply with the same head and command; a request that
 * gets none (the first one after opening a port can be lost) is simply asked again, as a GET changes nothing.
 */
class GrimmEditor(private val link: SysexLink, private val timeoutMs: Long = 3000, private val tries: Int = 3) {
    var retriesUsed = 0; private set

    private val head = byteArrayOf(0x7D, 0x47, 0x52)

    private fun frame(cmd: Int, args: ByteArray): ByteArray = byteArrayOf(0xF0.toByte()) + head + byteArrayOf(cmd.toByte()) + args + byteArrayOf(0xF7.toByte())

    /** Reply bytes after the command byte (F0/head/cmd/F7 removed), or null if no reply came. */
    private suspend fun ask(cmd: Int, args: ByteArray = ByteArray(0)): ByteArray? {
        repeat(tries) { attempt ->
            if (attempt > 0) retriesUsed++
            link.send(frame(cmd, args))
            val end = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < end) {
                val m = link.receive(minOf(250L, end - System.currentTimeMillis()).coerceAtLeast(1)) ?: continue
                if (m.size >= 6 && m[0] == 0xF0.toByte() && m[1] == head[0] && m[2] == head[1] && m[3] == head[2] && m[4].toInt() == cmd)
                    return m.copyOfRange(5, m.size - 1)
            }
        }
        return null
    }

    suspend fun info(): GrimmInfo? {
        val r = ask(20) ?: return null
        if (r.size < 6) return null
        var i = 2
        val end = r.indexOfFirst(from = i) { it.toInt() == 0 }
        if (end < 0 || r.size < end + 1 + 1 + 1 + 1 + 5 + 5 + 1 + 1) return null
        val version = String(r, i, end - i, Charsets.US_ASCII)
        i = end + 1
        val userSounds = r[i++].toInt(); val soundSize = r[i++].toInt(); val factory = r[i++].toInt()
        val slotSize = EditorCodec.readU35(r, i).toInt(); i += 5
        val settingsSize = EditorCodec.readU35(r, i).toInt(); i += 5
        val sampleSlots = r[i++].toInt(); val used = r[i].toInt()
        return GrimmInfo(r[0].toInt(), r[1].toInt(), version, userSounds, soundSize, factory, slotSize, settingsSize, sampleSlots, used)
    }

    private inline fun ByteArray.indexOfFirst(from: Int, pred: (Byte) -> Boolean): Int { for (k in from until size) if (pred(this[k])) return k; return -1 }

    /** One GET: the bytes, or null with [rc] set when the unit refuses (rc 1 = no such object / not available). */
    class Got(val rc: Int, val data: ByteArray)

    suspend fun get(obj: Int, off: Int, count: Int): Got {
        require(count in 1..256)
        val r = ask(21, byteArrayOf(obj.toByte()) + EditorCodec.u35(off.toLong()) + EditorCodec.u14(count))
            ?: throw EditorError("The FM-1 did not answer a read request (object $obj).")
        if (r.size < 9 || r[0].toInt() != obj) throw EditorError("Unexpected reply to a read of object $obj.")
        val rc = r[1].toInt()
        if (rc != 0) return Got(rc, ByteArray(0))
        if (EditorCodec.readU35(r, 2).toInt() != off || EditorCodec.readU14(r, 7) != count) throw EditorError("A read of object $obj came back for another range.")
        val data = EditorCodec.unpack7(r, 9, r.size) ?: throw EditorError("A read of object $obj was not valid 7-bit data.")
        if (data.size != count) throw EditorError("A read of object $obj came back ${data.size} bytes, wanted $count.")
        return Got(0, data)
    }

    /** All [size] bytes of an object, 256 at a time. */
    suspend fun readObject(obj: Int, size: Int, from: Int = 0): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var off = from
        while (off < from + size) {
            val n = minOf(256, from + size - off)
            val g = get(obj, off, n)
            if (g.rc != 0) throw EditorError("The FM-1 refused to read object $obj (code ${g.rc}).")
            out.write(g.data); off += n
        }
        return out.toByteArray()
    }

    /** State of each sample slot: 0 empty, 1 ready, 2 being checked. Empty list if this firmware has no samples. */
    suspend fun sampleStates(): List<Int> {
        val r = ask(15) ?: return emptyList()
        if (r.isEmpty()) return emptyList()
        val n = r[0].toInt(); var i = 1; val out = ArrayList<Int>()
        repeat(n) {
            if (i >= r.size) return out
            out += r[i++].toInt()
            while (i < r.size && r[i].toInt() != 0) i++      // name, 0-terminated
            i += 1 + 6                                       // the 0, samples (3), capacity (3)
        }
        return out
    }
}
