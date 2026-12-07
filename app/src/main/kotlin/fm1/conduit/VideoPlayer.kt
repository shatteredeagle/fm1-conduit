package fm1.conduit

import android.annotation.SuppressLint
import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import fm1.core.FirmwareVideos
import fm1.core.Severity
import fm1.core.VideoLesson

/** What is open in the player: a title, the lessons around it and which one plays now. */
data class VideoPlay(val title: String, val lessons: List<VideoLesson>, val index: Int)

/** Page the iframe sits in. YouTube refuses an embed that sends no referrer (error 153), so the page has a real https origin. */
private const val PLAYER_ORIGIN = "https://shatteredeagle.github.io/fm1-conduit/"

private fun playerPage(embed: String) =
    "<!doctype html><html><head><meta name=viewport content='width=device-width,initial-scale=1'>" +
    "<style>html,body{margin:0;background:#000}iframe{position:fixed;top:0;left:0;width:100%;height:100%;border:0}</style></head><body>" +
    "<iframe src='$embed' referrerpolicy='strict-origin-when-cross-origin' allow='autoplay; encrypted-media; picture-in-picture; fullscreen'></iframe></body></html>"

/** Full-screen player. Shows YouTube's own embedded player; nothing is downloaded or stored. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun VideoPlayerScreen(play: VideoPlay, onClose: () -> Unit, onIndex: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val uri = LocalUriHandler.current
    val lesson = play.lessons[play.index]
    val embed = FirmwareVideos.embedUrl(lesson.id)
    var fullscreen by remember { mutableStateOf<View?>(null) }
    var fullscreenCb by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    fun leaveFullscreen() {
        val v = fullscreen ?: return
        (v.parent as? ViewGroup)?.removeView(v); fullscreenCb?.onCustomViewHidden(); fullscreen = null; fullscreenCb = null
    }
    BackHandler { if (fullscreen != null) leaveFullscreen() else onClose() }
    DisposableEffect(Unit) { onDispose { leaveFullscreen() } }

    Column(Modifier.fillMaxSize().background(cs.background).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ onClose() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close the video") }
            Column(Modifier.weight(1f)) {
                Text(play.title, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Text(lesson.title, style = MaterialTheme.typography.titleMedium)
            }
        }
        if (embed == null) NoteRow("This video link is not valid.", Severity.WARN, Modifier.padding(horizontal = 16.dp))
        else key(lesson.id) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                factory = { c ->
                    WebView(c).apply {
                        if (c.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) WebView.setWebContentsDebuggingEnabled(true)
                        setBackgroundColor(0)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mediaPlaybackRequiresUserGesture = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        webViewClient = object : WebViewClient() {
                            // The page may only ever show the YouTube embed it was given: no navigation anywhere else.
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.toString().let { !it.startsWith("https://www.youtube-nocookie.com/") && !it.startsWith("https://www.youtube.com/embed/") }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                                val decor = (ctx as? Activity)?.window?.decorView as? FrameLayout ?: run { callback.onCustomViewHidden(); return }
                                fullscreen = view; fullscreenCb = callback
                                decor.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                            }
                            override fun onHideCustomView() { leaveFullscreen() }
                        }
                        loadDataWithBaseURL(PLAYER_ORIGIN, playerPage(embed), "text/html", "utf-8", null)
                    }
                },
                onRelease = { it.stopLoading(); it.loadUrl("about:blank"); it.destroy() },
            )
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            lesson.length?.let { Text("$it · plays from YouTube, so it needs a connection and shows YouTube's own controls.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ onIndex(play.index - 1) }, enabled = play.index > 0, modifier = Modifier.weight(1f)) { Text("Previous") }
                Button({ onIndex(play.index + 1) }, enabled = play.index < play.lessons.lastIndex, modifier = Modifier.weight(1f)) { Text("Next") }
            }
            TextButton({ runCatching { uri.openUri("https://www.youtube.com/watch?v=${lesson.id}") } }) { Text("Open in YouTube") }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** The "Video lessons" block on a firmware's page. */
@Composable
fun VideoShelf(title: String, maker: String, lessons: List<VideoLesson>, onPlay: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var all by rememberSaveable { mutableStateOf(false) }
    val shown = if (all) lessons else lessons.take(4)
    Surface(color = cs.surfaceContainer, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(if (maker.isBlank()) "Plays here from YouTube." else "By $maker. Plays here from YouTube.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            shown.forEachIndexed { i, l ->
                TextButton({ onPlay(i) }, Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(l.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                        l.by?.let { Text("by $it", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant) }
                    }
                    l.length?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant) }
                }
            }
            if (lessons.size > 4) TextButton({ all = !all }) { Text(if (all) "Show fewer" else "Show all ${lessons.size}") }
        }
    }
}
