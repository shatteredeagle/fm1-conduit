package fm1.core

sealed interface Probe {
    data object NotFound : Probe
    /** The unit is waiting in update mode. [identity] is what the loader answered, if anything. */
    data class InUpdateMode(val identity: String? = null, val mboot: MbootInfo? = null) : Probe
    data object Silent : Probe
    data class Running(val identity: Identity) : Probe
}

/** USB ids of the stock firmware, M-VAVE's loader and the open "Felucca family" firmwares/loaders. */
private val KNOWN_IDS = setOf(0x4C4A to 0xC755, 0x4D4A to 0x4155, 0x1209 to 0x0001, 0x1209 to 0x0002)

/** A device we are willing to send the (harmless) identity request to. Other MIDI gear is never probed. */
fun DeviceDesc.looksLikeFm1(): Boolean = looksFm1(this)

internal fun looksFm1(d: DeviceDesc) =
    d.name.contains("FM-1", ignoreCase = true) || d.name.contains("Felucca", ignoreCase = true) || d.isLoader ||
        (d.vendorId != null && d.productId != null && (d.vendorId to d.productId) in KNOWN_IDS)

internal class Identified(val identity: Identity?, val pending: ArrayDeque<ByteArray>)

/**
 * Ask the unit who it is on an open link. Messages that are not the identity reply (typically a loader's read
 * requests) are kept in [Identified.pending] so the caller can still answer them: nothing is thrown away.
 */
internal suspend fun identify(link: SysexLink, identityMs: Long): Identified {
    val pending = ArrayDeque<ByteArray>()
    repeat(3) {
        link.send(Identity.request())
        var guard = 0
        while (guard++ < 64) {
            val msg = link.receive(identityMs) ?: break
            val f = runCatching { Frame.decode(msg) }.getOrNull()
            if (f != null && f.cmd == Cmd.IDENTITY) return Identified(Identity.parse(f.body), pending)
            pending.addLast(msg)
        }
    }
    return Identified(null, pending)
}

/** Ask m-bootloader who it is. Null when nothing answers like it; never throws for a quiet device. */
internal suspend fun queryMboot(link: SysexLink, ms: Long): MbootInfo? {
    try {
        link.send(MbootInfo.request())
        var guard = 0
        while (guard++ < 8) {
            val msg = link.receive(ms) ?: return null
            val f = runCatching { Frame.decode(msg) }.getOrNull() ?: continue
            if (f.cmd == Cmd.MBOOT) return MbootInfo.parse(f.body)
        }
    } catch (e: LinkLost) { throw e
    } catch (e: Exception) { }
    return null
}

internal fun isReadRequest(msg: ByteArray): Boolean =
    runCatching { Frame.decode(msg) }.getOrNull()?.let { ReadRequest.from(it) != null } ?: false

/**
 * Read-only look at what is attached. The identity reply decides what the unit is: a loader answers "ota-...",
 * a running firmware answers its own name (even when its USB ids look like a loader's). With no reply, a pending
 * read request or the name / USB-id heuristics in [DeviceDesc.isLoader] decide.
 */
suspend fun probeDevice(transport: Transport, waitMs: Long = 1500, identityMs: Long = 1500): Probe {
    val link = transport.open(waitMs, ::looksFm1) ?: return Probe.NotFound
    val desc = transport.present(::looksFm1)
    try {
        val r = identify(link, identityMs)
        r.identity?.let {
            if (!it.isLoader) return Probe.Running(it)
            // Only a device that carries m-bootloader's own USB name is asked its extra question.
            val mb = if (desc?.looksLikeMbootloader() == true) queryMboot(link, identityMs) else null
            return Probe.InUpdateMode(it.text, mb)
        }
        return if (r.pending.any(::isReadRequest) || desc?.isLoader == true) Probe.InUpdateMode() else Probe.Silent
    } catch (e: LinkLost) { return Probe.NotFound
    } finally { runCatching { link.close() } }
}
