package fm1.conduit

import android.annotation.SuppressLint
import android.app.Activity
import android.media.midi.*
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.WindowManager
import android.webkit.*
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayOutputStream

/**
 * Research spike (debug builds only): can a vendor's web editor run inside the app, with Web MIDI provided by a
 * bridge to the unit's USB-MIDI port? Loads one allowlisted https page, gives it a fake navigator.requestMIDIAccess
 * and passes bytes both ways. Logs to logcat tag EDSPIKE.
 */
class EditorSpikeActivity : Activity() {
    private fun log(s: String) = Log.i("EDSPIKE", s)
    private lateinit var web: WebView
    private var inPort: MidiInputPort? = null
    private var outPort: MidiOutputPort? = null
    private var device: MidiDevice? = null
    private var allowedHost = ""
    @Volatile private var pageHost = ""
    private var devName = "FM-1"
    private var sent = 0; private var received = 0

    /** Splits the raw byte stream into whole MIDI messages, as Web MIDI delivers them. */
    private class Framer(val emit: (ByteArray) -> Unit) {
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

    inner class Bridge {
        private fun trusted(): Boolean = pageHost == allowedHost
        @JavascriptInterface fun ports(): String {
            if (!trusted()) return "[]"
            return """[{"id":"in0","name":"$devName","type":"input"},{"id":"out0","name":"$devName","type":"output"}]"""
        }
        @JavascriptInterface fun send(id: String, json: String) {
            if (!trusted() || id != "out0") return
            val a = json.trim('[', ']').split(',').filter { it.isNotBlank() }.map { it.trim().toInt() and 0xFF }
            val bytes = ByteArray(a.size) { a[it].toByte() }
            sent++
            if (bytes.size < 40 || sent % 20 == 0) log("TX #$sent ${bytes.size}B " + bytes.take(12).joinToString(" ") { "%02X".format(it) })
            var o = 0
            while (o < bytes.size) { val n = minOf(960, bytes.size - o); inPort?.send(bytes, o, n); o += n }
        }
        @JavascriptInterface fun log(msg: String) { this@EditorSpikeActivity.log("JS " + msg.take(300)) }
    }

    private val shim = """
(function(){ if (window.__fm1shim) return; window.__fm1shim = true; const B = window.FM1Bridge;
  class Port extends EventTarget { constructor(id,name,type){ super(); this.id=id; this.name=name; this.manufacturer='M-VAVE'; this.type=type; this.version='1'; this.state='connected'; this.connection='closed'; this.onstatechange=null; }
    open(){ this.connection='open'; return Promise.resolve(this); } close(){ this.connection='closed'; return Promise.resolve(this); } }
  class In extends Port { constructor(id,name){ super(id,name,'input'); this._h=null; } get onmidimessage(){ return this._h; } set onmidimessage(f){ this._h=f; this.open(); } }
  class Out extends Port { constructor(id,name){ super(id,name,'output'); } send(data,ts){ B.send(this.id, '['+Array.from(data).join(',')+']'); } clear(){} }
  const inputs=new Map(), outputs=new Map();
  for (const p of JSON.parse(B.ports())) (p.type==='input'?inputs.set(p.id,new In(p.id,p.name)):outputs.set(p.id,new Out(p.id,p.name)));
  class Access extends EventTarget { constructor(){ super(); this.inputs=inputs; this.outputs=outputs; this.sysexEnabled=true; this.onstatechange=null; } }
  const access=new Access();
  navigator.requestMIDIAccess=function(o){ B.log('requestMIDIAccess '+JSON.stringify(o||{})); return Promise.resolve(access); };
  window.__fm1rx=function(id,arr){ const p=inputs.get(id); if(!p) return; const ev=new Event('midimessage'); ev.data=Uint8Array.from(arr); ev.receivedTime=performance.now(); p.dispatchEvent(ev); if(p._h) p._h(ev); };
  window.addEventListener('error',e=>B.log('page error: '+e.message));
})();
"""

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val url = intent.getStringExtra("url") ?: "https://grimmbient.github.io/grimm/editor.html"
        val auto = intent.getBooleanExtra("auto", true)
        allowedHost = Uri.parse(url).host ?: ""
        web = WebView(this).also { setContentView(it) }
        web.settings.javaScriptEnabled = true; web.settings.domStorageEnabled = true; web.settings.allowFileAccess = false
        web.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        web.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean { log("console[${m.messageLevel()}] ${m.message().take(240)}"); return true }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.url.host != allowedHost
            override fun onPageStarted(v: WebView, u: String, f: android.graphics.Bitmap?) { pageHost = Uri.parse(u).host ?: "" }
            override fun onPageFinished(v: WebView, u: String) { log("loaded $u") }
        }
        web.addJavascriptInterface(Bridge(), "FM1Bridge")
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) { log("DOCUMENT_START_SCRIPT unsupported"); finish(); return }
        WebViewCompat.addDocumentStartJavaScript(web, shim, setOf("https://$allowedHost"))

        val mm = getSystemService(MIDI_SERVICE) as MidiManager
        @Suppress("DEPRECATION")
        val info = mm.devices.firstOrNull { (it.properties.getString(MidiDeviceInfo.PROPERTY_NAME) ?: "").let { n -> n.contains("FM-1", true) || n.contains("Felucca", true) } && it.inputPortCount > 0 }
        if (info == null) { log("NO FM-1 MIDI DEVICE"); finish(); return }
        devName = info.properties.getString(MidiDeviceInfo.PROPERTY_NAME) ?: "FM-1"
        mm.openDevice(info, { dev ->
            if (dev == null) { log("open failed"); finish(); return@openDevice }
            device = dev; inPort = dev.openInputPort(0); outPort = dev.openOutputPort(0)
            val framer = Framer { msg ->
                received++
                if (msg.size < 40 || received % 20 == 0) log("RX #$received ${msg.size}B " + msg.take(12).joinToString(" ") { "%02X".format(it) })
                val js = "window.__fm1rx&&window.__fm1rx('in0',[" + msg.joinToString(",") { (it.toInt() and 0xFF).toString() } + "])"
                web.post { web.evaluateJavascript(js, null) }
            }
            outPort?.connect(object : MidiReceiver() {
                override fun onSend(msg: ByteArray, offset: Int, count: Int, ts: Long) { for (i in offset until offset + count) framer.feed(msg[i].toInt() and 0xFF) }
            })
            log("device ready: $devName; loading $url")
            pageHost = allowedHost   // navigation is limited to this host, so the first load is trusted from its first script
            web.loadUrl(url)
            if (auto) Handler(Looper.getMainLooper()).postDelayed({
                web.evaluateJavascript("(function(){const b=[...document.querySelectorAll('button')].find(x=>/^CONNECT FM-1/i.test(x.textContent.trim())); if(b){b.click();return 'clicked '+b.textContent.trim().slice(0,40)} return 'no connect button'})()") { log("auto-connect: $it") }
            }, 5000)
            if (auto) Handler(Looper.getMainLooper()).postDelayed({
                web.evaluateJavascript("document.body.innerText.replace(/\\s+/g,' ').slice(0,900)") { log("page text: $it") }
            }, 14000)
        }, Handler(Looper.getMainLooper()))
    }

    override fun onDestroy() { super.onDestroy(); runCatching { inPort?.close(); outPort?.close(); device?.close() }; web.destroy() }
}
