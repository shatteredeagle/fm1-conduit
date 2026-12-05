package fm1.core

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/** Builds a synthetic .fwsc whose markers spell [product]. */
fun makePackage(product: String, size: Int = 5000, seed: Int = 7): FirmwarePackage {
    val raw = java.util.Random(seed.toLong()).let { r -> ByteArray(size).also { r.nextBytes(it) } }
    for (i in 0 until 20) {
        val m = if (i < product.length) (product[i].code + i + 1) and 0xFF else 0x7D
        raw[i * 0x30 + 0x2F] = m.toByte()
    }
    return FirmwarePackage.parse(raw)
}

/**
 * Simulated FM-1 following the documented update flow, strict about what it accepts:
 * answers must be valid frames echoing the request header with exactly the requested data.
 */
class MockFm1(private val scope: CoroutineScope, private var image: FirmwarePackage, initialIdentity: String = "FM-1_015") : Transport {
    class Enum(val desc: DeviceDesc, val isLoader: Boolean = false) {
        val toDevice = Channel<ByteArray>(Channel.UNLIMITED)
        val toHost = Channel<ByteArray>(Channel.UNLIMITED)
        @Volatile var dead = false
    }

    @Volatile var current: Enum? = null
    @Volatile var identity = initialIdentity
    var upgradeCount = 0
    var loaderUpgradeCount = 0
    var committedCount = 0
    var step1Reads = 0
    var step2Reads = 0
    var rejectedAnswers = 0
    /** Loader goes silent after this many step-2 reads (null = never). */
    var stallStep2After: Int? = null
    /** USB cable pulled after this many step-2 reads; the unit stays in update mode and re-enumerates. */
    var cutCableStep2After: Int? = null
    var unitSilent = false
    var newIdentity: String = image.product
    /** What the unit looks like to the OS after installing (custom firmwares often rename themselves). */
    var postInstallDesc: DeviceDesc? = null
    var bystander: DeviceDesc? = null
    var bystanderOpened = 0
    /** Loader's USB description, to test a loader we cannot recognise by name or ids. */
    var loaderDesc = DeviceDesc("ota-FM-1_015", 0x4D4A, 0x4155)
    /** An unrelated device that appears (listed first) once the unit is in its loader. */
    var lateBystander: DeviceDesc? = null
    private var lateActive = false
    var bystanderSends = 0
    var bystanderGotUpgrade = false
    /** The unit stops answering the instant it asks the final "success?", so the host's reply cannot be sent. */
    var dieBeforeFinalAnswer = false
    /** The staged package is an installer: after staging the unit restarts once and runs its old identity (no step-2 loader). */
    var installerPackage = false
    /** When set, the loader answers m-bootloader's 0x12 query with this version; [mbootQueries] counts every 0x12 it received. */
    var mbootVersion: String? = null
    var mbootQueries = 0
    private fun mbootBody(v: String) = ("MBOOT".toByteArray() + byteArrayOf(1, 1, 0, 0x0F, 0x98.toByte(), 0, 0, 0x10, 0, 0x14, 0x60, 0x85.toByte(), 0) +
        ByteArray(8) + byteArrayOf(0, 0) + v.toByteArray() + byteArrayOf(0))
    private var nextId = 1
    var normalDesc = DeviceDesc("FM-1", 0x4C4A, 0xC755)

    /** Switch which package the simulated unit expects (for tests that install more than one). */
    fun useImage(p: FirmwarePackage) { image = p; newIdentity = p.product }

    fun start(inLoader: Boolean = false) {
        scope.launch { if (inLoader) loaderMode(rebootDelay = 0) else normalMode() }
    }

    private fun enumerate(d: DeviceDesc, loader: Boolean = false): Enum { current?.dead = true; return Enum(d.copy(id = ++nextId), loader).also { current = it } }

    private suspend fun recv(e: Enum, timeoutMs: Long): ByteArray? {
        var waited = 0L
        while (waited <= timeoutMs) {
            e.toDevice.tryReceive().getOrNull()?.let { return it }
            if (e.dead) return null
            delay(5); waited += 5
        }
        return null
    }

    private suspend fun normalMode() {
        val e = enumerate(normalDesc)
        while (true) {
            val msg = recv(e, 600_000) ?: return
            if (unitSilent) continue
            if (Sysex.isUpgrade(msg)) { upgradeCount++; if (step1(e)) { if (installerPackage) { e.dead = true; delay(3000); scope.launch { normalMode() } } else loaderMode(rebootDelay = 1500); return } else continue }
            val f = runCatching { Frame.decode(msg) }.getOrNull() ?: continue
            if (f.cmd == Cmd.IDENTITY) e.toHost.send(Frame(Cmd.IDENTITY, identity.toByteArray().copyOf(27)).encode())
        }
    }

    /** Reads the whole package, then asks "success?". True if the host confirmed (update committed). */
    private suspend fun step1(e: Enum): Boolean {
        if (!readAll(e, 0x00, countStep = { step1Reads++ })) return false
        val ok = askSuccess(e, Sysex.ADDR_STAGED_OK)
        if (ok) committedCount++
        return ok
    }

    private suspend fun loaderMode(rebootDelay: Long) {
        if (rebootDelay > 0) delay(rebootDelay) // reboot into the loader
        var e = enumerate(loaderDesc, loader = true)
        lateActive = lateBystander != null
        // A real loader answers identity but only starts asking for data after the host's upgrade message.
        while (true) {
            val msg = recv(e, 600_000) ?: return
            if (Sysex.isUpgrade(msg)) { loaderUpgradeCount++; break }
            val f = runCatching { Frame.decode(msg) }.getOrNull() ?: continue
            if (f.cmd == Cmd.IDENTITY) e.toHost.send(Frame(Cmd.IDENTITY, "ota-${image.product}".toByteArray().copyOf(27)).encode())
            if (f.cmd == Cmd.MBOOT) { mbootQueries++; mbootVersion?.let { e.toHost.send(Frame(Cmd.MBOOT, mbootBody(it)).encode()) } }
        }
        var reads = 0
        val img = image.logical
        var addr = 0
        while (addr < img.size) {
            stallStep2After?.let { if (reads >= it) { delay(1_000_000); return } }
            cutCableStep2After?.let { if (reads >= it) { cutCableStep2After = null; e.dead = true; delay(2000); e = enumerate(loaderDesc, loader = true); reads = 0; addr = 0; waitUpgrade(e); return@let } }
            val len = minOf(512, img.size - addr)
            if (!exchange(e, 0x00, addr, len)) { return }
            step2Reads++; reads++; addr += len
        }
        if (dieBeforeFinalAnswer) {
            e.toHost.send(Frame(Cmd.READ, ReadRequest.build(0, Sysex.ADDR_DONE_OK, 8).header).encode())
            e.dead = true          // gone before the host can answer
        } else askSuccess(e, Sysex.ADDR_DONE_OK)
        delay(500)
        identity = newIdentity
        e.dead = true
        delay(2000)
        postInstallDesc?.let { normalDesc = it }
        scope.launch { normalMode() }
    }

    private suspend fun waitUpgrade(e: Enum) {
        while (true) {
            val msg = recv(e, 600_000) ?: return
            if (Sysex.isUpgrade(msg)) { loaderUpgradeCount++; return }
            val f = runCatching { Frame.decode(msg) }.getOrNull() ?: continue
            if (f.cmd == Cmd.IDENTITY) e.toHost.send(Frame(Cmd.IDENTITY, "ota-${image.product}".toByteArray().copyOf(27)).encode())
        }
    }

    private suspend fun readAll(e: Enum, ft: Int, countStep: () -> Unit): Boolean {
        var addr = 0
        while (addr < image.logical.size) {
            val len = minOf(512, image.logical.size - addr)
            if (!exchange(e, ft, addr, len)) return false
            countStep(); addr += len
        }
        return true
    }

    private suspend fun exchange(e: Enum, ft: Int, addr: Int, len: Int): Boolean {
        val req = ReadRequest.build(ft, addr.toLong(), len)
        e.toHost.send(Frame(Cmd.READ, req.header).encode())
        val f = nextAnswer(e, e.isLoader) ?: run { return false }
        val expected = req.header + image.logical.copyOfRange(addr, addr + len)
        if (f.cmd != Cmd.READ || !f.body.contentEquals(expected)) { rejectedAnswers++; return false }
        return true
    }

    /** Next host message that is not an identity request (those are answered, as a real loader does). */
    private suspend fun nextAnswer(e: Enum, asLoader: Boolean): Frame? {
        while (true) {
            val msg = recv(e, 8000) ?: return null
            val f = runCatching { Frame.decode(msg) }.getOrNull() ?: run { rejectedAnswers++; return null }
            if (f.cmd == Cmd.IDENTITY) { e.toHost.send(Frame(Cmd.IDENTITY, (if (asLoader) "ota-${image.product}" else identity).toByteArray().copyOf(27)).encode()); continue }
            return f
        }
    }

    private suspend fun askSuccess(e: Enum, address: Long): Boolean {
        val req = ReadRequest.build(0, address, 8)
        e.toHost.send(Frame(Cmd.READ, req.header).encode())
        val f = nextAnswer(e, e.isLoader) ?: return false
        return f.cmd == Cmd.READ && f.body.copyOfRange(8, f.body.size).contentEquals(Sysex.SUCCESS)
    }

    // --- Transport (host side) ---
    private fun link(e: Enum) = object : SysexLink {
        override val desc: DeviceDesc get() = e.desc
        override suspend fun send(message: ByteArray) { if (e.dead) throw LinkLost(); e.toDevice.send(message) }
        override suspend fun receive(timeoutMs: Long): ByteArray? {
            var waited = 0L
            while (waited <= timeoutMs) {
                e.toHost.tryReceive().getOrNull()?.let { return it }
                if (e.dead) throw LinkLost()
                delay(5); waited += 5
            }
            return null
        }
        override fun close() {}
    }

    private fun silentLink(d: DeviceDesc) = object : SysexLink {
        override val desc: DeviceDesc get() = d
        override suspend fun send(message: ByteArray) { bystanderSends++; if (Sysex.isUpgrade(message)) bystanderGotUpgrade = true }
        override suspend fun receive(timeoutMs: Long): ByteArray? { delay(timeoutMs); return null }
        override fun close() {}
    }

    override suspend fun list(): List<DeviceDesc> = listOfNotNull(if (lateActive) lateBystander else null, current?.takeIf { !it.dead }?.desc, bystander)

    override suspend fun present(match: (DeviceDesc) -> Boolean): DeviceDesc? =
        current?.takeIf { !it.dead && match(it.desc) }?.desc

    override suspend fun open(timeoutMs: Long, match: (DeviceDesc) -> Boolean): SysexLink? {
        var waited = 0L
        while (waited <= timeoutMs) {
            lateBystander?.takeIf { lateActive && match(it) }?.let { return silentLink(it) }
            current?.takeIf { !it.dead && match(it.desc) }?.let { return link(it) }
            bystander?.takeIf { match(it) }?.let { bystanderOpened++ }
            delay(20); waited += 20
        }
        return null
    }
}
