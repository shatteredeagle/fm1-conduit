package fm1.core

/**
 * What a web page may send to the unit. A firmware maker's editor page talks its own protocol, but the same MIDI port also
 * takes the firmware-update trigger and the base protocol's erase/write commands, which can leave the unit dead if a page
 * (or a compromised page) sends them. Conduit is the only thing that may do that, with its own checks.
 */
object MidiPolicy {
    const val MAX_SYSEX = 4096

    private val UPDATE_TRIGGER = byteArrayOf(0x22, 0x24, 0x35)          // F0 22 24 35 ...: the "start the update" message
    private val BASE_PROTOCOL = byteArrayOf(0x00)                        // F0 00 ...: extended manufacturer ids, incl. the base frames (F0 00 32 ...)

    private fun startsAt(b: ByteArray, at: Int, prefix: ByteArray): Boolean {
        if (at + prefix.size >= b.size) return false
        for (i in prefix.indices) if (b[at + 1 + i] != prefix[i]) return false
        return true
    }

    /** True if every message in [bytes] is acceptable from a page. Scans every F0, so concatenated messages cannot hide one. */
    fun allowedFromPage(bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size > MAX_SYSEX && bytes[0] == 0xF0.toByte()) return false
        if (bytes.size > 65_536) return false
        var i = 0
        while (i < bytes.size) {
            if (bytes[i] == 0xF0.toByte()) {
                if (startsAt(bytes, i, UPDATE_TRIGGER) || startsAt(bytes, i, BASE_PROTOCOL)) return false
                // an unterminated or oversized SysEx is refused too
                var end = -1
                for (k in i + 1 until bytes.size) { if (bytes[k] == 0xF7.toByte()) { end = k; break }; if (bytes[k] < 0) break }
                if (end < 0 || end - i + 1 > MAX_SYSEX) return false
                i = end
            }
            i++
        }
        return true
    }
}
