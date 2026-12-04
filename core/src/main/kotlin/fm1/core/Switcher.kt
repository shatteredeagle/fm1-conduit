package fm1.core

import kotlinx.coroutines.delay

sealed interface SwitchResult {
    /** The target firmware is running (verified when [verified]). */
    data class Done(val identity: String?, val verified: Boolean) : SwitchResult
    /** Hop 1 (stock) did not complete. [result] says why; resumable means the unit waits in update mode for stock. */
    data class StockFailed(val result: UpdateResult) : SwitchResult
    /** Stock V15 is installed and verified, but the target could not be installed (after the automatic retries). */
    data class StoppedOnStock(val result: UpdateResult, val attempts: Int) : SwitchResult
}

/**
 * Custom -> stock -> custom. Moving between two custom firmwares directly can leave a unit unresponsive,
 * so the first hop installs stock V15 and waits until the unit answers as stock before the second hop starts.
 * [onEvent] gets the hop number (1 = stock, 2 = target) with every session event.
 */
class Switcher(
    private val transport: Transport,
    private val stock: FirmwarePackage,
    private val target: FirmwarePackage,
    private val targetChip: String = "any",
    private val timing: Timing = Timing(),
    private val targetRetries: Int = 2,
    private val onHop: (Int, FirmwarePackage) -> Unit = { _, _ -> },
    private val onEvent: (Int, UpdateEvent) -> Unit = { _, _ -> },
) {
    suspend fun run(): SwitchResult {
        onHop(1, stock)
        val first = UpdateSession(transport, stock, "any", timing = timing) { onEvent(1, it) }.run()
        if (first !is UpdateResult.Success || !first.verified) return SwitchResult.StockFailed(first)
        var last: UpdateResult = first
        for (attempt in 1..(targetRetries + 1)) {
            onHop(2, target)
            val r = UpdateSession(transport, target, targetChip, timing = timing) { onEvent(2, it) }.run()
            if (r is UpdateResult.Success) return SwitchResult.Done(r.identity, r.verified)
            last = r
            if (r is UpdateResult.Refused) break          // a refusal is not transient: retrying cannot help
            if (attempt <= targetRetries) delay(timing.retryDelayMs)
        }
        return SwitchResult.StoppedOnStock(last, attempts = if (last is UpdateResult.Refused) 1 else targetRetries + 1)
    }
}
