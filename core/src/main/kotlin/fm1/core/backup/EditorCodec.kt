package fm1.core.backup

/** The 7-bit packings of the custom firmwares' editor protocols (GR!MM, SLOOP, JIANT share them). */
object EditorCodec {
    /** Groups of up to 7 bytes, each group preceded by one byte holding their top bits (bit j = bit 7 of byte j). */
    fun pack7(data: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < data.size) {
            val n = minOf(7, data.size - i)
            var top = 0
            for (j in 0 until n) if (data[i + j].toInt() and 0x80 != 0) top = top or (1 shl j)
            out.write(top)
            for (j in 0 until n) out.write(data[i + j].toInt() and 0x7F)
            i += n
        }
        return out.toByteArray()
    }

    /** Inverse of [pack7]; null if a byte is not 7-bit. */
    fun unpack7(src: ByteArray, from: Int = 0, to: Int = src.size): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        var i = from
        while (i < to) {
            val top = src[i].toInt()
            if (top < 0) return null
            val n = minOf(7, to - i - 1)
            for (j in 0 until n) {
                val b = src[i + 1 + j].toInt()
                if (b < 0) return null
                out.write(b or (((top shr j) and 1) shl 7))
            }
            i += 1 + n
        }
        return out.toByteArray()
    }

    /** Five 7-bit groups, least significant first (offsets, lengths, CRCs). */
    fun u35(v: Long): ByteArray = ByteArray(5) { ((v shr (7 * it)) and 0x7F).toByte() }
    fun readU35(b: ByteArray, at: Int): Long { var v = 0L; for (k in 0 until 5) v = v or ((b[at + k].toLong() and 0x7F) shl (7 * k)); return v }
    fun u14(v: Int): ByteArray = byteArrayOf((v and 0x7F).toByte(), ((v shr 7) and 0x7F).toByte())
    fun readU14(b: ByteArray, at: Int): Int = (b[at].toInt() and 0x7F) or ((b[at + 1].toInt() and 0x7F) shl 7)

    fun crc32(data: ByteArray): Long = java.util.zip.CRC32().also { it.update(data) }.value
}
