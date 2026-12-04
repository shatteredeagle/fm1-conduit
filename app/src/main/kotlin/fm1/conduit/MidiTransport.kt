package fm1.conduit

import android.content.Context
import android.hardware.usb.UsbDevice
import android.media.midi.*
import android.os.Handler
import android.os.Looper
import fm1.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.selects.select
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/** [Transport] over android.media.midi (USB-MIDI host). The unit re-enumerates during an update; we re-scan. */
class MidiTransport(context: Context, private val aliases: () -> Set<String> = { emptySet() }) : Transport {
    private val mm = context.getSystemService(Context.MIDI_SERVICE) as MidiManager
    private val main = Handler(Looper.getMainLooper())
    val devices = MutableStateFlow<List<Pair<MidiDeviceInfo, DeviceDesc>>>(emptyList())
    private val links = ConcurrentHashMap<Int, MidiLink>()

    init {
        refresh()
        mm.registerDeviceCallback(object : MidiManager.DeviceCallback() {
            override fun onDeviceAdded(info: MidiDeviceInfo) = refresh()
            override fun onDeviceRemoved(info: MidiDeviceInfo) { links.remove(info.id)?.markLost(); refresh() }
        }, main)
    }

    @Suppress("DEPRECATION")
    private fun describe(info: MidiDeviceInfo): DeviceDesc {
        val p = info.properties
        val name = p.getString(MidiDeviceInfo.PROPERTY_NAME) ?: p.getString(MidiDeviceInfo.PROPERTY_PRODUCT) ?: "?"
        val usb = runCatching { p.getParcelable<UsbDevice>(MidiDeviceInfo.PROPERTY_USB_DEVICE) }.getOrNull()
        // Some units enumerate under another name; the user can tell us a device is an FM-1.
        val shown = if (name in aliases()) "FM-1 ($name)" else name
        return DeviceDesc(shown, usb?.vendorId, usb?.productId, info.id)
    }

    @Suppress("DEPRECATION")
    fun refresh() { devices.value = mm.devices.filter { it.inputPortCount > 0 && it.outputPortCount > 0 }.map { it to describe(it) } }

    override suspend fun list(): List<DeviceDesc> = devices.value.map { it.second }

    override suspend fun present(match: (DeviceDesc) -> Boolean): DeviceDesc? = devices.value.firstOrNull { match(it.second) }?.second

    override suspend fun open(timeoutMs: Long, match: (DeviceDesc) -> Boolean): SysexLink? = withTimeoutOrNull(timeoutMs) {
        var link: SysexLink? = null
        while (link == null) {
            val cand = devices.value.firstOrNull { match(it.second) }
            if (cand != null) link = openInfo(cand.first)
            if (link == null) delay(250)
        }
        link
    }

    /** Null if the device cannot be opened (already gone after a re-enumeration, busy, ...): the caller retries. */
    private suspend fun openInfo(info: MidiDeviceInfo): SysexLink? = try {
        // If we were cancelled while the system was opening it, close the late device instead of leaking it.
        val dev: MidiDevice? = suspendCancellableCoroutine { c -> mm.openDevice(info, { d -> c.resume(d) { _ -> d?.close() } }, main) }
        if (dev == null) null else {
            val inPort = dev.openInputPort(0)
            val outPort = dev.openOutputPort(0)
            if (inPort == null || outPort == null) { runCatching { inPort?.close(); outPort?.close(); dev.close() }; null }
            else MidiLink(dev, inPort, outPort, describe(info)).also { links[info.id] = it }
        }
    } catch (e: CancellationException) { throw e
    } catch (e: Exception) { refresh(); null }

    /** Descriptions of everything attached, for the UI/log. */
    fun describeAll(): List<DeviceDesc> = devices.value.map { it.second }
}

class MidiLink(private val device: MidiDevice, private val inPort: MidiInputPort, private val outPort: MidiOutputPort, override val desc: DeviceDesc? = null) : SysexLink {
    private val rx = Channel<ByteArray>(Channel.UNLIMITED)
    private val lostSig = CompletableDeferred<Unit>()
    @Volatile private var lost = false
    private val buf = ByteArrayOutputStream()
    private var inSysex = false

    init {
        outPort.connect(object : MidiReceiver() {
            override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
                for (i in offset until offset + count) {
                    val b = msg[i].toInt() and 0xFF
                    when {
                        b == 0xF0 -> { buf.reset(); buf.write(b); inSysex = true }
                        inSysex && b == 0xF7 -> { buf.write(b); rx.trySend(buf.toByteArray()); inSysex = false }
                        b >= 0xF8 -> {}                       // real-time bytes may interleave; drop them
                        inSysex && b < 0x80 -> buf.write(b)
                        else -> inSysex = false               // any other status byte aborts the SysEx
                    }
                }
            }
        })
    }

    fun markLost() { lost = true; lostSig.complete(Unit) }

    override suspend fun send(message: ByteArray) {
        if (lost) throw LinkLost()
        val chunk = minOf(inPort.maxMessageSize, 960).coerceAtLeast(16)
        try {
            withContext(Dispatchers.IO) {
                var o = 0
                while (o < message.size) { val n = minOf(chunk, message.size - o); inPort.send(message, o, n); o += n }
            }
        } catch (e: java.io.IOException) { markLost(); throw LinkLost("USB write failed: ${e.message}") }
    }

    override suspend fun receive(timeoutMs: Long): ByteArray? {
        rx.tryReceive().getOrNull()?.let { return it }
        if (lost) throw LinkLost()
        val got = withTimeoutOrNull(timeoutMs) { select<ByteArray?> { rx.onReceive { it }; lostSig.onAwait { null } } }
        if (got != null) return got
        if (lost) throw LinkLost()
        return null
    }

    override fun close() { runCatching { outPort.close(); inPort.close(); device.close() } }
}
