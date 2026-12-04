package fm1.conduit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fm1.core.Severity

/** The app icon's chip, drawn in code so its LED can show the unit's state. */
@Composable
fun ChipGlyph(size: Dp, led: Color, modifier: Modifier = Modifier, dark: Boolean = true) {
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 66f      // the icon's 66-unit safe area
        fun r(x: Float, y: Float, w: Float, h: Float, c: Color, rad: Float = 0f) =
            drawRoundRect(c, Offset((x - 21f) * u, (y - 21f) * u), Size(w * u, h * u), CornerRadius(rad * u))
        val pin = Color(0xFFB9B3A3); val body = Color(0xFFECE7DA); val ink = Color(0xFF2B2B2B)
        for (i in 0..3) { r(21f, 36f + i * 11f, 9f, 5f, pin, 1f); r(78f, 36f + i * 11f, 9f, 5f, pin, 1f) }
        r(30f, 30f, 48f, 48f, body, 5f)
        r(36f, 46f, 36f, 26f, Color(0xFFF8F5EC), 2f)
        for (x in listOf(45f, 54f, 63f)) r(x - 0.75f, 46f, 1.5f, 26f, ink)
        for (x in listOf(42f, 51f, 60f)) r(x, 46f, 6f, 15f, Color(0xFF1B1B1B), 1f)
        drawCircle(led.copy(alpha = 0.28f), 6.2f * u, Offset((36f - 21f) * u, (37f - 21f) * u))
        drawCircle(led, 2.6f * u, Offset((36f - 21f) * u, (37f - 21f) * u))
    }
}

@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Row(modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Badge(text: String, container: Color, content: Color, modifier: Modifier = Modifier) {
    Text(text, modifier.background(container, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
        style = MaterialTheme.typography.labelSmall, color = content, maxLines = 1)
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text.uppercase(), modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.medium).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A message with a coloured icon, used for preflight problems and advice. */
@Composable
fun NoteRow(text: String, severity: Severity, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val (bg, fg, icon) = when (severity) {
        Severity.BLOCK -> Triple(cs.errorContainer, cs.onErrorContainer, Icons.Filled.Warning)
        Severity.WARN -> Triple(cs.primaryContainer, cs.onPrimaryContainer, Icons.Filled.Warning)
        Severity.INFO -> Triple(cs.secondaryContainer, cs.onSecondaryContainer, Icons.Filled.Info)
    }
    Row(modifier.fillMaxWidth().background(bg, MaterialTheme.shapes.small).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = fg)
    }
}

private val KindColors = listOf(Color(0xFFF5A524), Color(0xFF3FB68B), Color(0xFFFF7A6B), Color(0xFF5BB5F0), Color(0xFFB794F6), Color(0xFFE5C07B))
fun kindColor(kind: String): Color = KindColors[(kind.lowercase().hashCode() and 0x7fffffff) % KindColors.size]

@Composable
fun KindLabel(kind: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).background(kindColor(kind), CircleShape))
        Text(kind, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SuccessIcon(size: Dp = 56.dp, tint: Color = Brand.Ok) = Icon(Icons.Filled.CheckCircle, null, tint = tint, modifier = Modifier.size(size))
