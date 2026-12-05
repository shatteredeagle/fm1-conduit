package fm1.conduit

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import fm1.core.CatalogEntry
import fm1.core.looksLikeFm1
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A firmware maker's own web editor, running inside Conduit with the unit's MIDI port handed to it. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EditorScreen(vm: ConduitViewModel, entry: CatalogEntry) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val url = entry.editor ?: return
    val host = Uri.parse(url).host ?: return
    val origin = EditorBridge.originOf(Uri.parse(url))
    var status by remember { mutableStateOf("Opening ${entry.name} editor…") }
    var web by remember { mutableStateOf<WebView?>(null) }
    var bridge by remember { mutableStateOf<EditorBridge?>(null) }
    var chooser by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    var pendingSave by remember { mutableStateOf<Triple<String, String, ByteArray>?>(null) }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        chooser?.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray()); chooser = null
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val p = pendingSave; pendingSave = null
        if (uri == null || p == null) { bridge?.saveFinished(); status = "Save cancelled." }
        else scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(p.third) } }.isSuccess }
            status = if (ok) "Saved ${p.first}." else "Saving ${p.first} failed. Nothing was written."
            bridge?.saveFinished()
        }
    }

    BackHandler { if (web?.canGoBack() == true) web?.goBack() else vm.closeEditor() }
    DisposableEffect(Unit) { onDispose { bridge?.close(); web?.let { it.stopLoading(); it.destroy() } } }

    Surface(Modifier.fillMaxSize(), color = cs.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${entry.name} editor", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(status, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton({ web?.reload() }) { Icon(Icons.Filled.Refresh, "Reload") }
                IconButton({ vm.closeEditor() }) { Icon(Icons.Filled.Close, "Close editor") }
            }
            AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { c ->
                WebView(c).also { w ->
                    web = w
                    w.settings.javaScriptEnabled = true; w.settings.domStorageEnabled = true
                    w.settings.allowFileAccess = false; w.settings.allowContentAccess = false
                    w.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    w.settings.setSupportMultipleWindows(false)
                    val dev = vm.transport.devices.value.firstOrNull { it.second.looksLikeFm1() && !it.second.isLoader }
                    if (dev == null) { status = "No FM-1 found. Connect it and try again."; return@also }
                    val holder = arrayOfNulls<EditorBridge>(1)
                    fun stopSession(msg: String) { holder[0]?.close(); status = msg; android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show(); vm.closeEditor() }
                    val b = EditorBridge(c, w, origin, dev.second.name, entry.product,
                        onSave = { name, mime, bytes -> pendingSave = Triple(name, mime, bytes); save.launch(name) },
                        onStatus = { m -> w.post { status = m } },
                        onUpdateStarted = { stopSession("The FM-1 asked for update data, so something started a firmware update. The editor was closed. Check the unit before using it.") })
                    holder[0] = b; b.startUrl = url; bridge = b
                    val err = b.install()
                    if (err != null) { status = err; return@also }
                    w.webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? = b.intercept(r)
                        override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
                            stopSession("The editor's web view crashed (${if (d.didCrash()) "crash" else "out of memory"}). The editor was closed.")
                            return true
                        }
                        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                            if (r.url.host == host && r.url.scheme == "https") return false
                            if (r.url.scheme == "https" && r.hasGesture()) runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, r.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            return true
                        }
                        override fun onPageFinished(v: WebView, u: String) { status = "Using ${dev.second.name}. Press the editor's own Connect button." }
                    }
                    w.webChromeClient = object : WebChromeClient() {
                        override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                            chooser?.onReceiveValue(null); chooser = cb; pick.launch(arrayOf("*/*")); return true
                        }
                    }
                    b.attach(dev.first) { msg -> status = msg }
                }
            })
        }
    }
}
