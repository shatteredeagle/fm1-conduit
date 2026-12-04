package fm1.core

/**
 * FM-1 SysEx frame: F0 <pack7(00 59 cmd len24 body chk)> F7.
 *
 * ASSUMPTIONS to confirm against a real capture (see docs/PROTOCOL-NOTES.md):
 *  - len24 is the body length, LITTLE-endian (confirmed on hardware 2026-12-04)
 *  - chk = (~sum(body)) & 0xFF
 */
data class Frame(val cmd: Int, val body: ByteArray) {
    fun encode(): ByteArray {
        val raw = ByteArray(3 + 3 + body.size + 1)
        raw[0] = 0x00; raw[1] = 0x59; raw[2] = cmd.toByte()
        raw[3] = body.size.toByte(); raw[4] = (body.size ushr 8).toByte(); raw[5] = (body.size ushr 16).toByte()
        body.copyInto(raw, 6)
        raw[raw.size - 1] = checksum(body)
        val packed = SevenBit.pack(raw)
        return byteArrayOf(0xF0.toByte()) + packed + byteArrayOf(0xF7.toByte())
    }

    override fun equals(other: Any?) = other is Frame && cmd == other.cmd && body.contentEquals(other.body)
    override fun hashCode() = 31 * cmd + body.contentHashCode()

    companion object {
        fun checksum(body: ByteArray): Byte = (body.sumOf { it.toInt() and 0xFF }.inv() and 0xFF).toByte()

        fun decode(sysex: ByteArray): Frame {
            require(sysex.size >= 2 && sysex.first() == 0xF0.toByte() && sysex.last() == 0xF7.toByte()) { "not a SysEx message" }
            val raw = SevenBit.unpack(sysex.copyOfRange(1, sysex.size - 1))
            require(raw.size >= 7) { "frame too short" }
            require(raw[0] == 0.toByte() && raw[1] == 0x59.toByte()) { "bad manufacturer id" }
            val len = (raw[3].toInt() and 0xFF) or ((raw[4].toInt() and 0xFF) shl 8) or ((raw[5].toInt() and 0xFF) shl 16)
            require(raw.size >= 6 + len + 1) { "declared length exceeds frame" }
            val body = raw.copyOfRange(6, 6 + len)
            require(raw[6 + len] == checksum(body)) { "bad checksum" }
            return Frame(raw[2].toInt() and 0xFF, body)
        }
    }
}
