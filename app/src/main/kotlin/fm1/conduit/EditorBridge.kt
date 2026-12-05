package fm1.conduit

import android.content.Context
import android.media.midi.*
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import fm1.core.MidiPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Gives a firmware maker's web editor the one thing a WebView lacks: Web MIDI. The page sees a fake
 * navigator.requestMIDIAccess with one input and one output, both backed by the unit's USB-MIDI port.
 *
 * Trust: the page talks to us through a WebMessageListener restricted to the one editor origin; every message is also
 * checked for "main frame" and exact origin. Nothing the page sends reaches the unit unfiltered (MidiPolicy.OutgoingFilter),
 * and the unit's base-protocol frames never reach the page.
 */
class EditorBridge(
    private val ctx: Context, private val web: WebView, private val origin: String, private val devName: String, product: String?,
    private val onSave: (name: String, mime: String, bytes: ByteArray) -> Unit,
    private val onStatus: (String) -> Unit,
    /** The unit asked the host for update data while the editor was open: something started an update. */
    private val onUpdateStarted: () -> Unit,
) {
    @Volatile private var device: MidiDevice? = null
    @Volatile private var inPort: MidiInputPort? = null
    @Volatile private var outPort: MidiOutputPort? = null
    @Volatile private var closed = false
    @Volatile private var saving = false
    @Volatile private var tripped = false
    private val main = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor()
    private val outgoing = MidiPolicy.OutgoingFilter(MidiPolicy.headsFor(product))
    private var lastDropNote = 0

    /** Splits the raw byte stream into whole MIDI messages, as Web MIDI delivers them. */
    internal class Framer(val emit: (ByteArray) -> Unit) {
        private val buf = ByteArrayOutputStream(); private var inSysex = false; private var need = 0; private var running = 0
        private fun needFor(st: Int) = when (st and 0xF0) { 0xC0, 0xD0 -> 1; 0xF0 -> when (st) { 0xF1, 0xF3 -> 1; 0xF2 -> 2; else -> 0 }; else -> 2 }
        fun feed(b: Int) {
            if (b >= 0xF8) { emit(byteArrayOf(b.toByte())); return }
            if (inSysex) {
                if (b < 0x80) { if (buf.size() < (1 shl 20)) buf.write(b); return }
                if (b == 0xF7) { buf.write(b); emit(buf.toByteArray()); buf.reset(); inSysex = false; return }
                inSysex = false; buf.reset()
            }
            if (b >= 0x80) {
                if (b == 0xF0) { inSysex = true; buf.reset(); buf.write(b); return }
                if (b == 0xF7) return
                running = if (b < 0xF0) b else 0; need = needFor(b); buf.reset(); buf.write(b)
                if (need == 0) { emit(buf.toByteArray()); buf.reset() }
                return
            }
            if (buf.size() == 0) { if (running == 0) return; buf.write(running); need = needFor(running) }
            buf.write(b)
            if (buf.size() == 1 + need) { emit(buf.toByteArray()); buf.reset() }
        }
    }

    /** Registers the page-to-app channel. Returns an error message when this phone's WebView cannot do it safely, else null. */
    fun install(): String? {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            return "This phone's web view is too old to run the editor safely. Update Android System WebView."
        WebViewCompat.addWebMessageListener(web, "FM1Bridge", setOf(origin)) { _, message, sourceOrigin, isMainFrame, _ ->
            if (isMainFrame && sourceOrigin.toString() == origin && !closed) handle(message)
        }
        return null
    }

    fun attach(info: MidiDeviceInfo, onFail: (String) -> Unit) {
        val mm = ctx.getSystemService(Context.MIDI_SERVICE) as MidiManager
        mm.openDevice(info, { dev ->
            if (closed) { runCatching { dev?.close() }; return@openDevice }   // closed before the port finished opening: give it straight back
            if (dev == null) { onFail("The FM-1 could not be opened. Close other apps that use its MIDI port."); return@openDevice }
            val i = dev.openInputPort(0); val o = dev.openOutputPort(0)
            if (i == null || o == null) { runCatching { i?.close(); o?.close(); dev.close() }; onFail("The FM-1's MIDI port is busy in another app."); return@openDevice }
            device = dev; inPort = i; outPort = o
            val framer = Framer { msg ->
                when (MidiPolicy.classifyIncoming(msg)) {
                    MidiPolicy.Incoming.DROP -> {}
                    MidiPolicy.Incoming.UPDATE_REQUEST -> if (!tripped) { tripped = true; main.post { if (!closed) onUpdateStarted() } }
                    MidiPolicy.Incoming.PASS -> {
                        val js = "window.__fm1rx&&window.__fm1rx('in0',[" + msg.joinToString(",") { (it.toInt() and 0xFF).toString() } + "])"
                        web.post { if (!closed) web.evaluateJavascript(js, null) }
                    }
                }
            }
            o.connect(object : MidiReceiver() {
                override fun onSend(msg: ByteArray, offset: Int, count: Int, ts: Long) { for (k in offset until offset + count) framer.feed(msg[k].toInt() and 0xFF) }
            })
            // The port list is a constant in the document-start script: nothing for the page to ask the app synchronously.
            val ports = JSONArray()
                .put(JSONObject().put("id", "in0").put("name", devName).put("type", "input"))
                .put(JSONObject().put("id", "out0").put("name", devName).put("type", "output"))
            WebViewCompat.addDocumentStartJavaScript(web, SHIM.replace("__FM1_PORTS__", ports.toString()), setOf(origin))
            web.loadUrl(startUrl)
        }, main)
    }
    lateinit var startUrl: String

    /** Releases the unit: All Notes Off / All Sound Off on every channel, then the ports. Safe to call twice. */
    fun close() {
        if (closed) return
        closed = true
        writer.shutdown()
        if (!runCatching { writer.awaitTermination(400, TimeUnit.MILLISECONDS) }.getOrDefault(false)) writer.shutdownNow()
        runCatching {
            inPort?.let { p ->
                val off = ByteArray(16 * 6)
                for (ch in 0 until 16) {
                    off[ch * 6] = (0xB0 or ch).toByte(); off[ch * 6 + 1] = 123; off[ch * 6 + 2] = 0
                    off[ch * 6 + 3] = (0xB0 or ch).toByte(); off[ch * 6 + 4] = 120; off[ch * 6 + 5] = 0
                }
                p.send(off, 0, off.size)
            }
        }
        runCatching { outPort?.close() }; runCatching { inPort?.close() }; runCatching { device?.close() }
        outPort = null; inPort = null; device = null
    }

    private fun handle(m: WebMessageCompat) {
        val data = m.data ?: return                                   // binary messages are not part of the protocol
        try {
            when {
                data.startsWith("{\"t\":\"send\"") -> { if (data.length <= MAX_SEND_JSON) onSend(JSONObject(data)) }
                data.startsWith("{\"t\":\"save\"") -> { if (data.length <= MAX_SAVE_JSON) onSaveMsg(JSONObject(data)) }
            }
        } catch (_: Exception) { /* malformed message from the page: ignore */ }
    }

    private fun onSend(o: JSONObject) {
        if (o.optString("id") != "out0") return
        val a = o.optJSONArray("d") ?: return
        val raw = ByteArray(a.length())
        for (i in raw.indices) { val v = a.optInt(i, -1); if (v !in 0..255) return; raw[i] = v.toByte() }
        val bytes = outgoing.filter(raw)
        if (outgoing.droppedMessages != lastDropNote) { lastDropNote = outgoing.droppedMessages; onStatus("Blocked ${outgoing.droppedMessages} message(s) from the editor (${outgoing.lastDrop}).") }
        if (bytes.isEmpty()) return
        val port = inPort ?: return
        try {
            writer.execute {
                try { var p = 0; while (p < bytes.size) { val n = minOf(960, bytes.size - p); port.send(bytes, p, n); p += n } } catch (_: java.io.IOException) { }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) { }
    }

    /** A file the editor wants to save (an export or a backup). The system file picker decides where it goes. One at a time. */
    private fun onSaveMsg(o: JSONObject) {
        val b64 = o.optString("b64")
        if (b64.length > MAX_B64) { onStatus("The editor tried to save a file over 16 MiB; refused."); return }   // checked before any decode
        if (saving) { onStatus("Another save is still waiting; the editor's second save was ignored."); return }
        saving = true
        val name = o.optString("name", "file").filter { it.code >= 0x20 && it.code != 0x7F && it !in '‪'..'‮' && it !in '⁦'..'⁩' }
            .take(120).replace(Regex("[/\\\\]"), "_").ifBlank { "file" }
        val mime = o.optString("mime", "application/octet-stream")
        Thread {
            val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
            if (bytes == null || bytes.size > MAX_SAVE) { saving = false; main.post { onStatus("The editor's file could not be read; nothing saved.") } }
            else main.post { if (closed) saving = false else onSave(name, mime, bytes) }
        }.start()
    }

    /** The app calls this when the picker was cancelled or the write finished, so the next save may start. */
    fun saveFinished() { saving = false }

    /** Blocks requests that would put third-party code or frames into the editor page. Returns a refusal, or null to let it load. */
    fun intercept(r: WebResourceRequest): WebResourceResponse? {
        if (r.isForMainFrame || originOf(r.url) == origin) return null
        val dest = r.requestHeaders.entries.firstOrNull { it.key.equals("Sec-Fetch-Dest", true) }?.value?.lowercase()
        val accept = r.requestHeaders.entries.firstOrNull { it.key.equals("Accept", true) }?.value ?: ""
        val path = r.url.path?.lowercase() ?: ""
        val risky = dest in RISKY_DEST || (dest == null && (path.endsWith(".js") || path.endsWith(".mjs") || accept.contains("text/html")))
        return if (risky) WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0))) else null
    }

    companion object {
        const val MAX_SAVE = 16 * 1024 * 1024
        const val MAX_B64 = MAX_SAVE / 3 * 4 + 8
        const val MAX_SEND_JSON = 4 * 1024 * 1024
        const val MAX_SAVE_JSON = MAX_B64 + 4096
        private val RISKY_DEST = setOf("script", "iframe", "frame", "embed", "object", "worker", "sharedworker", "serviceworker")

        /** "https://host" or "https://host:port", lowercase: the exact form the WebView reports as a message origin. */
        fun originOf(u: Uri): String {
            val port = if (u.port == -1 || (u.scheme == "https" && u.port == 443)) "" else ":${u.port}"
            return "${u.scheme?.lowercase()}://${u.host?.lowercase()}$port"
        }

        /** Injected before the page's own scripts. __FM1_PORTS__ is replaced by the port list at attach time. */
        val SHIM = """
(function(){ if (window.__fm1shim) return; window.__fm1shim = true; const B = window.FM1Bridge;
  class Port extends EventTarget { constructor(id,name,type){ super(); this.id=id; this.name=name; this.manufacturer='M-VAVE'; this.type=type; this.version='1'; this.state='connected'; this.connection='closed'; this.onstatechange=null; }
    open(){ this.connection='open'; return Promise.resolve(this); } close(){ this.connection='closed'; return Promise.resolve(this); } }
  class In extends Port { constructor(id,name){ super(id,name,'input'); this._h=null; } get onmidimessage(){ return this._h; } set onmidimessage(f){ this._h=f; this.open(); } }
  class Out extends Port { constructor(id,name){ super(id,name,'output'); } send(data,ts){ B.postMessage(JSON.stringify({t:'send',id:this.id,d:Array.from(data)})); } clear(){} }
  const inputs=new Map(), outputs=new Map();
  for (const p of __FM1_PORTS__) (p.type==='input'?inputs.set(p.id,new In(p.id,p.name)):outputs.set(p.id,new Out(p.id,p.name)));
  class Access extends EventTarget { constructor(){ super(); this.inputs=inputs; this.outputs=outputs; this.sysexEnabled=true; this.onstatechange=null; } }
  const access=new Access();
  navigator.requestMIDIAccess=function(o){ return Promise.resolve(access); };
  window.__fm1rx=function(id,arr){ const p=inputs.get(id); if(!p) return; const ev=new Event('midimessage'); ev.data=Uint8Array.from(arr); ev.receivedTime=performance.now(); p.dispatchEvent(ev); if(p._h) p._h(ev); };
  // Downloads: the editors save through <a download href=blob:...>. A WebView would drop those, so hand the bytes to the app.
  function save(name, href){ fetch(href).then(r=>r.blob()).then(b=>{ const fr=new FileReader(); fr.onload=()=>{ const s=fr.result; B.postMessage(JSON.stringify({t:'save',name:name,mime:b.type||'application/octet-stream',b64:s.slice(s.indexOf(',')+1)})); }; fr.readAsDataURL(b); }); }
  const isLocal=h=>/^(blob:|data:)/.test(h);
  const origClick=HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click=function(){ if(this.hasAttribute('download') && isLocal(this.href)){ save(this.getAttribute('download')||'file', this.href); return; } return origClick.apply(this,arguments); };
  document.addEventListener('click', function(e){ const a=e.target&&e.target.closest?e.target.closest('a[download]'):null; if(a && isLocal(a.href)){ e.preventDefault(); e.stopPropagation(); save(a.getAttribute('download')||'file', a.href); } }, true);
})();
"""
    }
}
