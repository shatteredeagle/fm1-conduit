package fm1.core

/** Packs 8-bit bytes into 7-bit values (bitstream, least-significant bit first), as used inside SysEx. */
object SevenBit {
    fun pack(data: ByteArray): ByteArray {
        val out = ArrayList<Byte>((data.size * 8 + 6) / 7)
        var acc = 0
        var bits = 0
        for (b in data) {
            acc = acc or ((b.toInt() and 0xFF) shl bits)
            bits += 8
            while (bits >= 7) {
                out.add((acc and 0x7F).toByte())
                acc = acc ushr 7
                bits -= 7
            }
        }
        if (bits > 0) out.add((acc and 0x7F).toByte())
        return out.toByteArray()
    }

    /** Inverse of [pack]; trailing padding bits (< 8) are dropped. */
    fun unpack(data: ByteArray): ByteArray {
        val out = ArrayList<Byte>(data.size * 7 / 8)
        var acc = 0
        var bits = 0
        for (b in data) {
            require(b.toInt() and 0x80 == 0) { "not a 7-bit value" }
            acc = acc or ((b.toInt() and 0x7F) shl bits)
            bits += 7
            if (bits >= 8) {
                out.add((acc and 0xFF).toByte())
                acc = acc ushr 8
                bits -= 8
            }
        }
        return out.toByteArray()
    }
}
