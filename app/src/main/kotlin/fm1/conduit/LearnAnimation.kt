package fm1.conduit

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fm1.core.learn.Scene
import kotlinx.serialization.json.*
import kotlin.math.*

// ---- tolerant readers for Scene.data: unknown keys are ignored, missing or wrong-typed ones fall back ----
private fun JsonObject.num(k: String, d: Double): Double = (this[k] as? JsonPrimitive)?.doubleOrNull ?: d
private fun JsonObject.str(k: String, d: String): String = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: d
private fun JsonObject.bool(k: String, d: Boolean): Boolean = (this[k] as? JsonPrimitive)?.booleanOrNull ?: d
private fun JsonObject.nums(k: String): List<Double> = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull } ?: emptyList()

private fun reducedMotion(ctx: android.content.Context): Boolean =
    runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)

/** What the diagram draws with, taken from the theme once. */
private class Ink(val line: Color, val dim: Color, val accent: Color, val accent2: Color, val bg: Color, val text: Color, val key: Color, val keyDark: Color)

/**
 * The lesson's animated diagram: plays [scenes] on a timeline with Play/Pause/Restart and a scrub slider,
 * the current scene's caption under it. With reduced motion on, nothing moves by itself: Previous/Next step through the scenes
 * and the slider still scrubs.
 */
@Composable
fun DiagramPlayer(scenes: List<Scene>, modifier: Modifier = Modifier) {
    if (scenes.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val reduced = remember { reducedMotion(ctx) }
    val total = remember(scenes) { max(1.0, scenes.maxOf { it.until }).toFloat() }
    var t by remember(scenes) { mutableFloatStateOf(0f) }
    var playing by remember(scenes) { mutableStateOf(false) }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val n = withFrameNanos { it }
            t = min(total, t + (n - last) / 1e9f); last = n
            if (t >= total) { playing = false; break }
        }
    }
    val tNow = t.toDouble()
    val idx = scenes.indexOfLast { it.at <= tNow && tNow < it.until }.takeIf { it >= 0 } ?: scenes.indexOfLast { it.at <= tNow }.coerceAtLeast(0)
    val scene = scenes[idx]
    val local = if (scene.until > scene.at) ((tNow - scene.at) / (scene.until - scene.at)).coerceIn(0.0, 1.0) else 0.0
    val ink = Ink(cs.outline, cs.onSurfaceVariant, cs.primary, cs.tertiary, cs.surfaceContainerLowest, cs.onSurface, Color(0xFFECE7DA), Color(0xFF1B1B1B))
    val measurer = rememberTextMeasurer()

    Column(modifier.fillMaxWidth().background(cs.surfaceContainer, MaterialTheme.shapes.medium).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().height(if (scene.kind == "text") 120.dp else 170.dp).background(ink.bg, MaterialTheme.shapes.small)
            .semantics { contentDescription = "Diagram, scene ${idx + 1} of ${scenes.size}: ${scene.caption}" }) {
            if (scene.kind == "text") {
                Text(scene.caption, Modifier.align(Alignment.Center).padding(16.dp), style = MaterialTheme.typography.titleLarge, color = cs.onSurface)
            } else {
                Canvas(Modifier.fillMaxSize().padding(8.dp)) { drawScene(scene, local, ink, measurer) }
            }
        }
        if (scene.kind != "text" && scene.caption.isNotBlank()) Text(scene.caption, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (reduced) {
                IconButton({ t = scenes[(idx - 1).coerceAtLeast(0)].at.toFloat() }, enabled = idx > 0) { Icon(Icons.Filled.KeyboardArrowLeft, "Previous scene") }
                IconButton({ t = scenes[(idx + 1).coerceAtMost(scenes.lastIndex)].at.toFloat() }, enabled = idx < scenes.lastIndex) { Icon(Icons.Filled.KeyboardArrowRight, "Next scene") }
            } else {
                FilledTonalButton({ if (!playing && t >= total) t = 0f; playing = !playing }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                    if (!playing) Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                    if (!playing) Spacer(Modifier.width(4.dp))
                    Text(if (playing) "Pause" else "Play")
                }
                IconButton({ t = 0f; playing = false }) { Icon(Icons.Filled.Refresh, "Restart") }
            }
            Slider(t, { t = it; playing = false }, Modifier.weight(1f), valueRange = 0f..total)
            Text("${idx + 1}/${scenes.size}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        }
    }
}

private fun DrawScope.drawScene(s: Scene, lt: Double, ink: Ink, m: TextMeasurer) {
    when (s.kind) {
        "keyboard" -> drawKeyboard(s.data, ink, m)
        "wave" -> drawWave(s.data, lt, ink)
        "adsr" -> drawAdsr(s.data, lt, ink, m)
        "lfo" -> drawLfo(s.data, lt, ink, m)
        "beats" -> drawBeats(s.data, lt, ink, m)
        "filter" -> drawFilter(s.data, lt, ink, m)
        else -> label(m, s.kind, Offset(0f, 0f), ink.dim)   // unknown kind: say so rather than draw nothing
    }
}

private fun DrawScope.label(m: TextMeasurer, text: String, at: Offset, color: Color, sizeSp: Float = 11f, center: Boolean = false) {
    val r = m.measure(text, TextStyle(color = color, fontSize = sizeSp.sp))
    drawText(r, topLeft = if (center) Offset(at.x - r.size.width / 2f, at.y) else at)
}

// ---- keyboard ----
private val BLACK = setOf(1, 3, 6, 8, 10)
private val LETTERS = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

private fun DrawScope.drawKeyboard(d: JsonObject, ink: Ink, m: TextMeasurer) {
    var from = d.num("from", 48.0).toInt().coerceIn(0, 126); var to = d.num("to", 72.0).toInt().coerceIn(from, 127)
    if (from % 12 in BLACK) from--; if (to % 12 in BLACK) to++
    if (to - from > 48) to = from + 48
    val hi = d.nums("highlight").map { it.toInt() }.toSet()
    val labels = d.str("labels", "none")
    val whites = (from..to).filter { it % 12 !in BLACK }
    val wW = size.width / whites.size
    val top = size.height * 0.22f; val kh = size.height - top
    fun xOf(n: Int): Float = whites.count { it < n } * wW   // left edge of a white key / the boundary a black key straddles
    fun nameOf(n: Int) = if (labels == "midi") "$n" else LETTERS[n % 12] + (if (labels == "letters" && n % 12 == 0) "${n / 12 - 1}" else "")
    for (n in whites) {
        val x = xOf(n)
        drawRoundRect(if (n in hi) ink.accent else ink.key, Offset(x + 1f, top), Size(wW - 2f, kh), CornerRadius(4f))
        if (labels != "none") label(m, nameOf(n), Offset(x + wW / 2, top + kh - 20.dp.toPx()), ink.keyDark, if (wW < 22.dp.toPx()) 8f else 11f, true)
    }
    for (n in (from..to).filter { it % 12 in BLACK }) {
        val x = xOf(n) - wW * 0.3f
        drawRoundRect(if (n in hi) ink.accent else ink.keyDark, Offset(x, top), Size(wW * 0.6f, kh * 0.62f), CornerRadius(3f))
        if (labels != "none" && n in hi) label(m, nameOf(n), Offset(x + wW * 0.3f, top + kh * 0.62f - 16.dp.toPx()), ink.keyDark, 8f, true)
    }
    val br = d.nums("bracket")
    if (br.size >= 2) {
        val a = br[0].toInt().coerceIn(from, to); val b = br[1].toInt().coerceIn(from, to)
        val xa = xOf(a) + 1f; val xb = (if (b % 12 in BLACK) xOf(b) else xOf(b) + (if (b == to) wW else 0f)) - 1f
        val y = top - 8.dp.toPx()
        drawLine(ink.accent2, Offset(xa, y), Offset(xb, y), 3f)
        drawLine(ink.accent2, Offset(xa, y), Offset(xa, y + 7.dp.toPx()), 3f); drawLine(ink.accent2, Offset(xb, y), Offset(xb, y + 7.dp.toPx()), 3f)
        label(m, "octave", Offset((xa + xb) / 2, y - 16.dp.toPx()), ink.accent2, 11f, true)
    }
}

// ---- wave ----
private fun waveAt(shape: String, ph: Double): Double {   // ph in cycles
    val p = ph - floor(ph)
    return when (shape) {
        "triangle" -> if (p < 0.25) 4 * p else if (p < 0.75) 2 - 4 * p else 4 * p - 4
        "saw" -> 2 * p - 1
        "square" -> if (p < 0.5) 1.0 else -1.0
        else -> sin(2 * PI * p)
    }
}

private fun DrawScope.drawWave(d: JsonObject, lt: Double, ink: Ink) {
    val shape = d.str("shape", "sine"); val cycles = d.num("cycles", 3.0).coerceIn(0.5, 12.0); val harm = d.bool("harmonics", false)
    val mid = size.height / 2; val amp = size.height * 0.4f
    drawLine(ink.line, Offset(0f, mid), Offset(size.width, mid), 1f)
    if (harm) for (k in 2..5) {
        val path = Path()
        for (i in 0..300) { val x = size.width * i / 300f; val y = mid - amp * (sin(2 * PI * k * cycles * i / 300.0) / k).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
        drawPath(path, ink.accent2.copy(alpha = 0.55f), style = Stroke(1.5f))
    }
    val path = Path()
    for (i in 0..600) { val x = size.width * i / 600f; val y = mid - amp * waveAt(shape, cycles * i / 600.0).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
    drawPath(path, ink.accent, style = Stroke(3.5f))
    val px = (size.width * lt).toFloat()
    drawLine(ink.dim.copy(alpha = 0.6f), Offset(px, 0f), Offset(px, size.height), 1.5f)
    drawCircle(ink.text, 5.dp.toPx(), Offset(px, mid - amp * waveAt(shape, cycles * lt).toFloat()))
}

// ---- adsr ----
private fun DrawScope.drawAdsr(d: JsonObject, lt: Double, ink: Ink, m: TextMeasurer) {
    val a = d.num("a", 0.1).coerceAtLeast(0.01); val dd = d.num("d", 0.2).coerceAtLeast(0.01); val s = d.num("s", 0.6).coerceIn(0.0, 1.0)
    val r = d.num("r", 0.4).coerceAtLeast(0.01); val gate = max(d.num("gate", 0.8), a + dd + 0.1)
    val total = gate + r
    val padB = 20.dp.toPx(); val h = size.height - padB - 6.dp.toPx(); val top = 6.dp.toPx()
    fun x(t: Double) = (size.width * t / total).toFloat()
    fun y(v: Double) = (top + h * (1 - v)).toFloat()
    fun env(t: Double) = when {
        t < a -> t / a
        t < a + dd -> 1 - (1 - s) * (t - a) / dd
        t < gate -> s
        else -> (s * (1 - (t - gate) / r)).coerceAtLeast(0.0)
    }
    val bounds = listOf(0.0, a, a + dd, gate, total); val names = listOf("A", "D", "S", "R")
    for (i in 0..3) {
        drawRect(if (i % 2 == 0) ink.accent.copy(alpha = 0.07f) else Color.Transparent, Offset(x(bounds[i]), top), Size(x(bounds[i + 1]) - x(bounds[i]), h))
        label(m, names[i], Offset((x(bounds[i]) + x(bounds[i + 1])) / 2, size.height - padB + 3.dp.toPx()), ink.dim, 12f, true)
    }
    drawLine(ink.dim.copy(alpha = 0.5f), Offset(x(gate), top), Offset(x(gate), top + h), 1.5f)
    val path = Path(); path.moveTo(x(0.0), y(0.0))
    for (i in 1..200) { val t = total * i / 200.0; path.lineTo(x(t), y(env(t))) }
    drawPath(path, ink.accent, style = Stroke(3.5f))
    val mt = total * lt
    drawCircle(ink.text, 6.dp.toPx(), Offset(x(mt), y(env(mt))))
    label(m, if (mt < gate) "key down" else "key up", Offset(size.width - 58.dp.toPx(), top), ink.dim, 10f)
}

// ---- lfo ----
private fun DrawScope.drawLfo(d: JsonObject, lt: Double, ink: Ink, m: TextMeasurer) {
    val rate = d.num("rate", 2.0).coerceIn(0.25, 4.0); val depth = d.num("depth", 0.5).coerceIn(0.0, 1.0); val target = d.str("target", "filter")
    val cycles = rate * 2.0   // the window shows two seconds
    val barW = 26.dp.toPx(); val w = size.width - barW - 14.dp.toPx(); val mid = size.height / 2; val amp = size.height * 0.4f * depth.toFloat().coerceAtLeast(0.08f)
    drawLine(ink.line, Offset(0f, mid), Offset(w, mid), 1f)
    val path = Path()
    for (i in 0..400) { val x = w * i / 400f; val y = mid - amp * sin(2 * PI * cycles * i / 400.0).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
    drawPath(path, ink.accent, style = Stroke(3.5f))
    val v = sin(2 * PI * cycles * lt)
    drawCircle(ink.text, 5.dp.toPx(), Offset((w * lt).toFloat(), mid - amp * v.toFloat()))
    // the parameter being pushed up and down
    val bx = size.width - barW; val bh = size.height - 24.dp.toPx()
    drawRoundRect(ink.line, Offset(bx, 0f), Size(barW, bh), CornerRadius(6f), style = Stroke(1.5f))
    val level = (0.5 + 0.5 * depth * v).toFloat()
    drawRoundRect(ink.accent2, Offset(bx + 3f, bh * (1 - level)), Size(barW - 6f, bh * level), CornerRadius(4f))
    label(m, target, Offset(bx + barW / 2, size.height - 18.dp.toPx()), ink.dim, 11f, true)
}

// ---- beats ----
private fun DrawScope.drawBeats(d: JsonObject, lt: Double, ink: Ink, m: TextMeasurer) {
    val sig = d.nums("signature"); val perBar = sig.getOrNull(0)?.toInt()?.coerceIn(1, 16) ?: 4
    val measures = d.num("measures", 2.0).toInt().coerceIn(1, 4); val sub = d.num("subdivision", 4.0).toInt().coerceIn(1, 8)
    val filled = d.nums("filled").map { it.toInt() }.toSet()
    val perRow = perBar * sub; val gap = 3.dp.toPx(); val numH = 14.dp.toPx()
    val rowH = (size.height - numH - gap * (measures - 1)) / measures
    val cw = size.width / perRow
    val playing = (lt * perRow * measures).toInt().coerceIn(0, perRow * measures - 1)
    for (mi in 0 until measures) {
        val y = numH + mi * (rowH + gap)
        for (c in 0 until perRow) {
            val i = mi * perRow + c; val x = c * cw
            val onBeat = c % sub == 0
            val isOn = i in filled
            val tint = if (isOn) ink.accent else if (onBeat) ink.line else ink.line.copy(alpha = 0.45f)
            drawRoundRect(tint, Offset(x + 1.5f, y), Size(cw - 3f, rowH), CornerRadius(5f), style = if (isOn) androidx.compose.ui.graphics.drawscope.Fill else Stroke(if (onBeat) 2f else 1f))
            if (i == playing) drawRoundRect(ink.text.copy(alpha = 0.9f), Offset(x + 1.5f, y), Size(cw - 3f, rowH), CornerRadius(5f), style = Stroke(3.5f))
            if (mi == 0 && onBeat) label(m, "${c / sub + 1}", Offset(x + 3f, 0f), ink.dim, 11f)
        }
    }
}

// ---- filter ----
private fun DrawScope.drawFilter(d: JsonObject, lt: Double, ink: Ink, m: TextMeasurer) {
    val type = d.str("type", "lowpass"); val cutoff = d.num("cutoff", 0.5).coerceIn(0.05, 0.95); val res = d.num("resonance", 0.2).coerceIn(0.0, 1.0)
    val q = 0.6 + res * 7.0
    fun db(x: Double): Double {   // x is position on a log frequency axis, 0..1
        val rr = 10.0.pow(3 * (x - cutoff))
        val mag = when (type) {
            "highpass" -> rr * rr / sqrt((1 - rr * rr).pow(2) + (rr / q).pow(2))
            "bandpass" -> (rr / q) / sqrt((1 - rr * rr).pow(2) + (rr / q).pow(2))
            else -> 1 / sqrt((1 - rr * rr).pow(2) + (rr / q).pow(2))
        }
        return 20 * log10(max(mag, 1e-6))
    }
    val lo = -40.0; val hi = 20.0; val padB = 18.dp.toPx(); val h = size.height - padB
    fun y(v: Double) = (h * (1 - (v.coerceIn(lo, hi) - lo) / (hi - lo))).toFloat()
    drawLine(ink.line, Offset(0f, y(0.0)), Offset(size.width, y(0.0)), 1f)
    val cx = (size.width * cutoff).toFloat()
    drawLine(ink.accent2.copy(alpha = 0.7f), Offset(cx, 0f), Offset(cx, h), 1.5f)
    val path = Path()
    for (i in 0..300) { val x = i / 300.0; val px = (size.width * x).toFloat(); if (i == 0) path.moveTo(px, y(db(x))) else path.lineTo(px, y(db(x))) }
    drawPath(path, ink.accent, style = Stroke(3.5f))
    drawCircle(ink.text, 5.dp.toPx(), Offset((size.width * lt).toFloat(), y(db(lt))))
    label(m, "cutoff", Offset(cx, h + 3.dp.toPx()), ink.accent2, 11f, true)
    label(m, "low", Offset(2f, h + 3.dp.toPx()), ink.dim, 11f); label(m, "high", Offset(size.width - 26.dp.toPx(), h + 3.dp.toPx()), ink.dim, 11f)
}
