package fm1.conduit

import android.content.Context
import android.media.midi.*
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import java.io.ByteArrayOutputStream

/**
 * Gives a firmware maker's web editor the one thing a WebView lacks: Web MIDI. The page sees a fake
 * navigator.requestMIDIAccess with one input and one output, both backed by the unit's USB-MIDI port.
 * Only the allowlisted editor host may use it, and only that one device is ever exposed.
 */
class EditorBridge(
    private val ctx: Context, private val web: WebView, private val allowedHost: String, private val devName: String,
    private val onSave: (name: String, mime: String, bytes: ByteArray) -> Unit,
) {
    @Volatile var pageHost: String = allowedHost
    private var device: MidiDevice? = null
    private var inPort: MidiInputPort? = null
    private var outPort: MidiOutputPort? = null
    private val main = Handler(Looper.getMainLooper())

    /** Splits the raw byte stream into whole MIDI messages, as Web MIDI delivers them. */
    internal class Framer(val emit: (ByteArray) -> Unit) {
        private val buf = ByteArrayOutputStream(); private var inSysex = false; private var need = 0; private var running = 0
        private fun needFor(st: Int) = when (st and 0xF0) { 0xC0, 0xD0 -> 1; 0xF0 -> when (st) { 0xF1, 0xF3 -> 1; 0xF2 -> 2; else -> 0 }; else -> 2 }
        fun feed(b: Int) {
            if (b >= 0xF8) { emit(byteArrayOf(b.toByte())); return }
            if (inSysex) {
                if (b < 0x80) { buf.write(b); return }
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

    fun attach(info: MidiDeviceInfo, onFail: (String) -> Unit) {
        val mm = ctx.getSystemService(Context.MIDI_SERVICE) as MidiManager
        mm.openDevice(info, { dev ->
            if (dev == null) { onFail("The FM-1 could not be opened. Close other apps that use its MIDI port."); return@openDevice }
            val i = dev.openInputPort(0); val o = dev.openOutputPort(0)
            if (i == null || o == null) { runCatching { i?.close(); o?.close(); dev.close() }; onFail("The FM-1's MIDI port is busy in another app."); return@openDevice }
            device = dev; inPort = i; outPort = o
            val framer = Framer { msg ->
                val js = "window.__fm1rx&&window.__fm1rx('in0',[" + msg.joinToString(",") { (it.toInt() and 0xFF).toString() } + "])"
                web.post { web.evaluateJavascript(js, null) }
            }
            o.connect(object : MidiReceiver() {
                override fun onSend(msg: ByteArray, offset: Int, count: Int, ts: Long) { for (k in offset until offset + count) framer.feed(msg[k].toInt() and 0xFF) }
            })
            web.post { web.loadUrl(startUrl) }
        }, main)
    }
    lateinit var startUrl: String

    fun close() {
        runCatching { outPort?.close() }; runCatching { inPort?.close() }; runCatching { device?.close() }
        outPort = null; inPort = null; device = null
    }

    private fun trusted() = pageHost == allowedHost

    @JavascriptInterface fun ports(): String {
        if (!trusted() || device == null) return "[]"
        val n = devName.replace("\\", "").replace("\"", "")
        return """[{"id":"in0","name":"$n","type":"input"},{"id":"out0","name":"$n","type":"output"}]"""
    }

    @JavascriptInterface fun send(id: String, json: String) {
        if (!trusted() || id != "out0") return
        val a = json.trim('[', ']').split(',').filter { it.isNotBlank() }.map { it.trim().toInt() and 0xFF }
        val bytes = ByteArray(a.size) { a[it].toByte() }
        if (!fm1.core.MidiPolicy.allowedFromPage(bytes)) return   // never pass the firmware-update trigger or base erase/write frames from a web page
        val port = inPort ?: return
        var o = 0
        try { while (o < bytes.size) { val n = minOf(960, bytes.size - o); port.send(bytes, o, n); o += n } } catch (_: java.io.IOException) { }
    }

    /** A file the editor wants to save (an export or a backup). The system file picker decides where it goes. */
    @JavascriptInterface fun saveFile(name: String, mime: String, base64: String) {
        if (!trusted()) return
        val bytes = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull() ?: return
        if (bytes.size > 64 * 1024 * 1024) return
        onSave(name.take(120).replace(Regex("[/\\\\]"), "_"), mime, bytes)
    }

    companion object {
        /** Injected before the page's own scripts. */
        val SHIM = """
(function(){ if (window.__fm1shim) return; window.__fm1shim = true; const B = window.FM1Bridge;
  class Port extends EventTarget { constructor(id,name,type){ super(); this.id=id; this.name=name; this.manufacturer='M-VAVE'; this.type=type; this.version='1'; this.state='connected'; this.connection='closed'; this.onstatechange=null; }
    open(){ this.connection='open'; return Promise.resolve(this); } close(){ this.connection='closed'; return Promise.resolve(this); } }
  class In extends Port { constructor(id,name){ super(id,name,'input'); this._h=null; } get onmidimessage(){ return this._h; } set onmidimessage(f){ this._h=f; this.open(); } }
  class Out extends Port { constructor(id,name){ super(id,name,'output'); } send(data,ts){ B.send(this.id, '['+Array.from(data).join(',')+']'); } clear(){} }
  const inputs=new Map(), outputs=new Map();
  for (const p of JSON.parse(B.ports())) (p.type==='input'?inputs.set(p.id,new In(p.id,p.name)):outputs.set(p.id,new Out(p.id,p.name)));
  class Access extends EventTarget { constructor(){ super(); this.inputs=inputs; this.outputs=outputs; this.sysexEnabled=true; this.onstatechange=null; } }
  const access=new Access();
  navigator.requestMIDIAccess=function(o){ return Promise.resolve(access); };
  window.__fm1rx=function(id,arr){ const p=inputs.get(id); if(!p) return; const ev=new Event('midimessage'); ev.data=Uint8Array.from(arr); ev.receivedTime=performance.now(); p.dispatchEvent(ev); if(p._h) p._h(ev); };
  // Downloads: the editors save through <a download href=blob:...>. A WebView would drop those, so hand the bytes to the app.
  function save(name, href){ fetch(href).then(r=>r.blob()).then(b=>{ const fr=new FileReader(); fr.onload=()=>{ const s=fr.result; B.saveFile(name, b.type||'application/octet-stream', s.slice(s.indexOf(',')+1)); }; fr.readAsDataURL(b); }); }
  const isLocal=h=>/^(blob:|data:)/.test(h);
  const origClick=HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click=function(){ if(this.hasAttribute('download') && isLocal(this.href)){ save(this.getAttribute('download')||'file', this.href); return; } return origClick.apply(this,arguments); };
  document.addEventListener('click', function(e){ const a=e.target&&e.target.closest?e.target.closest('a[download]'):null; if(a && isLocal(a.href)){ e.preventDefault(); e.stopPropagation(); save(a.getAttribute('download')||'file', a.href); } }, true);
})();
"""
    }
}
