package fm1.core

/** Command bytes and message shapes of the FM-1 update protocol (USB-MIDI SysEx). */
object Cmd {
    const val IDENTITY = 0x11
    const val READ = 0x30
}

object Sysex {
    /** Upgrade: tells the running firmware to begin pulling the package. */
    val UPGRADE = byteArrayOf(0xF0.toByte(), 0x22, 0x24, 0x35, 0x7F, 0xF7.toByte())
    const val ADDR_STAGED_OK: Long = 0xE0000000L   // "success?" after step 1 (staging the update loader)
    const val ADDR_DONE_OK: Long = 0xF0000000L     // "success?" after step 2 (writing the app)
    val SUCCESS: ByteArray = "success\u0000".toByteArray(Charsets.ISO_8859_1)

    fun isUpgrade(msg: ByteArray) = msg.contentEquals(UPGRADE)
}

/** A read request from the device: body = flashType(1) address(4 LE) length(3 LE). Answers echo this header. */
class ReadRequest(val header: ByteArray) {
    init { require(header.size == 8) }
    val flashType: Int get() = header[0].toInt() and 0xFF
    val address: Long get() = le(1, 4)
    val length: Int get() = le(5, 3).toInt()
    val isStagedOk get() = address == Sysex.ADDR_STAGED_OK
    val isDoneOk get() = address == Sysex.ADDR_DONE_OK

    private fun le(off: Int, n: Int): Long {
        var v = 0L
        for (i in 0 until n) v = v or ((header[off + i].toLong() and 0xFF) shl (8 * i))
        return v
    }

    /** Answer frame: echoed header followed by data. Declared body length is data + 8, as the device requires. */
    fun answer(data: ByteArray): Frame = Frame(Cmd.READ, header + data)

    companion object {
        fun from(f: Frame): ReadRequest? = if (f.cmd == Cmd.READ && f.body.size == 8) ReadRequest(f.body.copyOf()) else null
        fun build(flashType: Int, address: Long, length: Int): ReadRequest {
            val h = ByteArray(8)
            h[0] = flashType.toByte()
            for (i in 0 until 4) h[1 + i] = (address ushr (8 * i)).toByte()
            for (i in 0 until 3) h[5 + i] = (length ushr (8 * i)).toByte()
            return ReadRequest(h)
        }
    }
}

/** Identity reply body: 27 bytes, NUL padded text like "FM-1_015". */
data class Identity(val text: String) {
    val model: String get() = text.substringBefore('_')
    val isStock: Boolean get() = Regex("""FM-1_01[0-6]""").matches(text)
    val isLoader: Boolean get() = text.startsWith("ota-")

    companion object {
        fun parse(body: ByteArray): Identity {
            val end = body.indexOfFirst { it == 0.toByte() }.let { if (it < 0) body.size else it }
            return Identity(String(body, 0, end, Charsets.ISO_8859_1))
        }
        fun request(): ByteArray = Frame(Cmd.IDENTITY, ByteArray(0)).encode()
    }
}

object Identities {
    /** A unit may answer the full identity or (for some firmwares, to satisfy M-UPGRADE) the name plus first three digits. */
    fun matches(reported: String, product: String): Boolean =
        reported == product || (reported.length >= product.substringBefore('_').length + 4 && product.startsWith(reported) && reported.contains('_'))
}
