package fm1.conduit

import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.os.Handler
import android.os.Looper
import fm1.core.learn.MidiSink
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Opens the FM-1's raw MIDI input port only while a lesson demo plays, and gives it back afterwards.
 * Never keep one open: the editor, the backup and the installer all need the unit's port to themselves.
 */
class LiveMidi(context: Context) {
    private val mm = context.getSystemService(Context.MIDI_SERVICE) as MidiManager
    @Volatile private var device: MidiDevice? = null
    @Volatile private var port: MidiInputPort? = null

    /** Sends to the open port; silently drops bytes when nothing is open (a stop after the unit was unplugged). */
    val sink = MidiSink { bytes ->
        val p = port
        if (p != null) try {
            var i = 0
            while (i < bytes.size) { val n = minOf(960, bytes.size - i); p.send(bytes, i, n); i += n }
        } catch (_: java.io.IOException) { }
    }

    /** Null when open, else a short reason the learner can read. */
    suspend fun open(info: MidiDeviceInfo): String? {
        close()
        var abandoned = false
        val dev = withTimeoutOrNull(5000) {
            suspendCancellableCoroutine<MidiDevice?> { c ->
                mm.openDevice(info, { d -> if (abandoned || !c.isActive) { runCatching { d?.close() } } else c.resume(d) }, Handler(Looper.getMainLooper()))
            }
        }
        if (dev == null) { abandoned = true; return "The FM-1 could not be opened. Close other apps that use its MIDI port." }
        val p = dev.openInputPort(0)
        if (p == null) { runCatching { dev.close() }; return "The FM-1's MIDI input is busy in another app." }
        device = dev; port = p
        return null
    }

    fun close() {
        val p = port; val d = device
        port = null; device = null
        runCatching { p?.close() }; runCatching { d?.close() }
    }
}
