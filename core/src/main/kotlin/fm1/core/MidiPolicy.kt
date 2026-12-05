package fm1.core

/**
 * What a web page may send to, and receive from, the unit. A firmware maker's editor page talks its own protocol, but the
 * same MIDI port also takes the firmware-update trigger and the base protocol's erase/write commands, which can leave the
 * unit dead if a page (or a compromised page) sends them. Conduit is the only thing that may do that, with its own checks.
 */
object MidiPolicy {
    /** Largest SysEx (F0 and F7 included) a page may send. GR!MM frames are at most 640 bytes. */
    const val MAX_SYSEX = 640

    /** Rate limit per editor session: sustained bytes per second. */
    const val RATE_BYTES_PER_SEC = 64 * 1024L
    /** Burst the bucket holds. 80 KiB of sample data is about 94 KB in 7-bit SysEx and a backup restore about 130 KB, so a
     *  256 KiB burst lets either go at full speed; the sustained 64 KiB/s only bites a page that streams without pause. */
    const val RATE_BURST_BYTES = 256 * 1024L

    /** SysEx heads (the bytes after F0) of the editors' own protocols. */
    val HEAD_GRMM = byteArrayOf(0x7D, 0x47, 0x52)
    val HEAD_SLOOP_JIANT = byteArrayOf(0x7D, 0x46, 0x4C)

    /** Which SysEx heads an editor for firmware [product] (identity string) may use. Unknown firmware: both editors' heads. */
    fun headsFor(product: String?): List<ByteArray> = when (product) {
        "FM-1_966" -> listOf(HEAD_GRMM)
        "FM-1_909", "FM-1_900" -> listOf(HEAD_SLOOP_JIANT)
        else -> listOf(HEAD_GRMM, HEAD_SLOOP_JIANT)
    }

    private val NEVER_HEADS = listOf(byteArrayOf(0x00), byteArrayOf(0x22, 0x24, 0x35), byteArrayOf(0x7E), byteArrayOf(0x7F))

    /**
     * Stateful per-session filter for the bytes a page passes to MIDIOutput.send(). Feed every call to [filter] in order; it
     * returns only the bytes that may go to the unit: whole, well-formed messages, each self-contained (explicit status byte),
     * so the unit's own parser is always back at idle after what we forward. Everything else is dropped, never forwarded in part:
     * realtime bytes (F8..FF), orphan data bytes and running status, system common messages, incomplete or interrupted
     * messages, SysEx not on the allow-list (incl. Universal 7E/7F, F0 00 base frames, the update trigger F0 22 24 35 with any
     * device id), SysEx over [MAX_SYSEX], and anything beyond the rate limit.
     */
    class OutgoingFilter(
        allowedHeads: List<ByteArray>,
        private val nanoClock: () -> Long = System::nanoTime,
        private val ratePerSec: Long = RATE_BYTES_PER_SEC,
        private val burst: Long = RATE_BURST_BYTES,
    ) {
        private val heads: List<ByteArray> = allowedHeads.filter { h -> NEVER_HEADS.none { n -> h.size >= n.size && h.copyOfRange(0, n.size).contentEquals(n) } }
        private val sx = ByteArray(MAX_SYSEX)
        private var sxLen = 0; private var inSysex = false; private var sxOverflow = false
        private var status = 0; private var need = 0; private var have = 0; private val d = IntArray(2)
        private var tokens = burst.toDouble(); private var last = nanoClock()

        var droppedMessages = 0; private set
        /** Short description of the last dropped thing (head and length only), for a status line. */
        var lastDrop: String? = null; private set

        private fun drop(why: String) { droppedMessages++; lastDrop = why }

        private fun take(n: Int): Boolean {
            val now = nanoClock()
            tokens = minOf(burst.toDouble(), tokens + (now - last) / 1e9 * ratePerSec); last = now
            if (tokens < n) return false
            tokens -= n; return true
        }

        private fun reset() { inSysex = false; sxLen = 0; sxOverflow = false; status = 0; need = 0; have = 0 }

        private fun headOk(): Boolean {
            // sx[0] is F0, then the head, then at least one payload byte and the F7 (already stored, sxLen counts it)
            for (h in heads) {
                if (sxLen < 1 + h.size + 2) continue
                var ok = true
                for (i in h.indices) if (sx[1 + i] != h[i]) { ok = false; break }
                if (ok) return true
            }
            return false
        }

        fun filter(bytes: ByteArray): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            for (raw in bytes) {
                val b = raw.toInt() and 0xFF
                if (b >= 0xF8) continue                                   // realtime: stripped everywhere, never forwarded
                if (b < 0x80) {
                    when {
                        inSysex -> { if (sxLen < MAX_SYSEX) sx[sxLen++] = raw else sxOverflow = true }
                        status != 0 -> {
                            d[have++] = b
                            if (have == need) {
                                if (take(1 + need)) { out.write(status); for (i in 0 until need) out.write(d[i]) } else drop("rate limit")
                                status = 0; need = 0; have = 0            // no running status: a following data byte is an orphan
                            }
                        }
                        else -> drop("orphan data byte")
                    }
                    continue
                }
                if (b == 0xF7) {
                    if (inSysex) {
                        if (sxOverflow || sxLen >= MAX_SYSEX) drop("sysex over $MAX_SYSEX bytes")
                        else {
                            sx[sxLen++] = raw
                            if (!headOk()) drop("sysex head " + (1 until minOf(sxLen, 4)).joinToString("") { "%02X".format(sx[it]) })
                            else if (!take(sxLen)) drop("rate limit")
                            else out.write(sx, 0, sxLen)
                        }
                    } else {
                        if (status != 0) drop("interrupted message")
                        drop("stray F7")
                    }
                    reset(); continue
                }
                // any other status byte ends whatever was in progress
                if (inSysex) drop("unterminated sysex") else if (status != 0) drop("interrupted message")
                reset()
                when {
                    b == 0xF0 -> { inSysex = true; sx[0] = raw; sxLen = 1 }
                    b >= 0xF1 -> drop("system common F" + (b and 0xF).toString(16).uppercase())
                    else -> { status = b; need = if ((b and 0xF0) == 0xC0 || (b and 0xF0) == 0xD0) 1 else 2; have = 0 }
                }
            }
            return out.toByteArray()
        }
    }

    /** What to do with a complete message from the unit on its way to a page. */
    enum class Incoming { PASS, DROP, UPDATE_REQUEST }

    /**
     * Base-protocol frames (F0 00 32 ...) never reach a page. A base read request (cmd 0x30, packed header F0 00 32 41) is what
     * the unit sends while it is in update mode asking the host for data: if one shows up during an editor session,
     * something started an update and the session must end.
     */
    fun classifyIncoming(msg: ByteArray): Incoming {
        if (msg.size >= 3 && msg[0] == 0xF0.toByte() && msg[1] == 0.toByte() && msg[2] == 0x32.toByte())
            return if (msg.size >= 4 && msg[3] == 0x41.toByte()) Incoming.UPDATE_REQUEST else Incoming.DROP
        return Incoming.PASS
    }
}
