package fm1.core

/**
 * Restores the four factory voice banks (128 DX7-style voices, 16 KiB) of the stock V15 firmware.
 *
 * Why this exists: a custom firmware keeps its own saved data in the same flash area, and the stock firmware then
 * shows it as scrambled voice names. The stock "Reset Patches" does not rewrite those banks, so the banks are
 * erased and written directly, the way M-VAVE's own open workbench does it (protocol facts from FM1 Open, GPLv3).
 * The data is M-VAVE's, taken from the official V15 package and checked against a pinned SHA-256 before use.
 */
object FactoryVoices {
    const val SIZE = 16384
    const val SHA256 = "ecad0b8620f9d784d46c8da1e3c5de02c40214649ed8dec218026431046aad25"
    private const val BANK = 4096
    private const val CHUNK = 512
    private const val REGION = 5          // the voice-bank area of the unit's flash
    const val CMD_ERASE = 0x21
    const val CMD_WRITE = 0x22
    const val STOCK_IDENTITY = "FM-1_015"

    fun isGenuine(data: ByteArray) = data.size == SIZE && sha256Hex(data) == SHA256

    /** Body of the erase command for the bank starting at [bank] (a multiple of 4096). */
    fun eraseBody(bank: Int) = byteArrayOf(REGION.toByte(), 0, (bank ushr 8).toByte(), 0, 0)

    /** Body of the write command for 512 bytes at [offset]. */
    fun writeBody(offset: Int, data: ByteArray): ByteArray =
        byteArrayOf(REGION.toByte(), offset.toByte(), (offset ushr 8).toByte(), 0, 0, 0, 2, 0) + data.copyOfRange(offset, offset + CHUNK)

    sealed interface Result {
        data object Done : Result
        /** Nothing was written. */
        data class Refused(val message: String) : Result
        /** Writing started and did not finish: run it again. */
        data class Failed(val message: String) : Result
    }

    /** [onProgress] gets 0.0 to 1.0. Only runs on a unit that identifies itself as stock V15. */
    suspend fun restore(
        transport: Transport, data: ByteArray, ackMs: Long = 10_000, identityMs: Long = 1500,
        onProgress: (Float) -> Unit = {},
    ): Result {
        if (!isGenuine(data)) return Result.Refused("The factory voice data failed its checksum. Not writing anything.")
        val link = transport.open(5000, ::looksFm1) ?: return Result.Refused("No FM-1 found. Connect it over USB and turn it on.")
        var started = false
        try {
            val id = identify(link, identityMs).identity
            if (id == null) return Result.Refused("The FM-1 did not answer the identity request.")
            if (id.text != STOCK_IDENTITY) return Result.Refused(
                "Restoring factory voices needs the stock V15 firmware, but the unit reports ${id.text}. Return to stock V15 first.")

            suspend fun ack(cmd: Int, body: ByteArray): Boolean {
                link.send(Frame(cmd, body).encode())
                val end = System.currentTimeMillis() + ackMs
                while (System.currentTimeMillis() < end) {
                    val msg = link.receive(minOf(250, end - System.currentTimeMillis()).coerceAtLeast(1)) ?: continue
                    val f = runCatching { Frame.decode(msg) }.getOrNull() ?: continue
                    if (f.cmd == 0) return f.body.size == 1 && f.body[0] == 0.toByte()
                }
                return false
            }

            val steps = (SIZE / BANK) * (1 + BANK / CHUNK)
            var done = 0
            for (bank in 0 until SIZE step BANK) {
                started = true
                if (!ack(CMD_ERASE, eraseBody(bank))) return Result.Failed("The FM-1 did not confirm erasing a voice bank. Reconnect it and run the restore again.")
                onProgress(++done / steps.toFloat())
                for (offset in bank until bank + BANK step CHUNK) {
                    if (!ack(CMD_WRITE, writeBody(offset, data))) return Result.Failed("The FM-1 did not confirm a write. Reconnect it and run the restore again.")
                    onProgress(++done / steps.toFloat())
                }
            }
            val after = identify(link, identityMs).identity
            if (after?.text != STOCK_IDENTITY) return Result.Failed("The voices were written, but the unit no longer reports stock V15. Check it.")
            return Result.Done
        } catch (e: LinkLost) {
            return if (started) Result.Failed("The USB connection dropped during the restore. Reconnect and run it again.") else Result.Refused("The FM-1 disconnected.")
        } finally { runCatching { link.close() } }
    }
}
