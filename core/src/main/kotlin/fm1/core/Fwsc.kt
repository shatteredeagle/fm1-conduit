package fm1.core

import java.security.MessageDigest

/**
 * A `.fwsc` firmware package. The device reads the "logical image": the file with one marker byte removed after each
 * of the first [MARK_SLOTS] blocks of 0x2F bytes. The markers also spell the package identity (e.g. "FM-1_015").
 */
class FirmwarePackage private constructor(val raw: ByteArray, val logical: ByteArray, val product: String) {
    val model: String get() = product.substringBefore('_')
    val sha256: String get() = sha256Hex(raw)

    companion object {
        const val BLOCK = 0x30
        const val MARK_SLOTS = 20
        private const val NO_CHAR = 0x7D

        fun parse(raw: ByteArray, markSlots: Int = MARK_SLOTS): FirmwarePackage {
            require(raw.size > markSlots * BLOCK) { "package too small (${raw.size} bytes)" }
            val ident = StringBuilder()
            val markerAt = BooleanArray(raw.size)
            for (i in 0 until markSlots) {
                val pos = i * BLOCK + (BLOCK - 1)
                markerAt[pos] = true
                val m = raw[pos].toInt() and 0xFF
                if (m != NO_CHAR) ident.append(((m - i - 1) and 0xFF).toChar())
            }
            val product = ident.toString()
            require(product.isNotEmpty() && product.all { it.code in 32..126 }) { "no valid identity in package" }
            val logical = ByteArray(raw.size - markSlots)
            var o = 0
            for (i in raw.indices) if (!markerAt[i]) logical[o++] = raw[i]
            return FirmwarePackage(raw, logical, product)
        }
    }
}

fun sha256Hex(data: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
