package fm1.conduit

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Palette taken from the app icon: graphite, cream, pin grey and one amber LED. */
object Brand {
    val Amber = Color(0xFFF59E0B)
    val Ok = Color(0xFF3FB68B)
    val Cream = Color(0xFFECE7DA)
    val Graphite = Color(0xFF23262B)
    val Pin = Color(0xFFB9B3A3)
}

@OptIn(ExperimentalTextApi::class)
val SpaceGrotesk = FontFamily(
    Font(R.font.space_grotesk, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.space_grotesk, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.space_grotesk, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

private val Dark = darkColorScheme(
    background = Color(0xFF14161A), onBackground = Brand.Cream,
    surface = Color(0xFF1C1F24), onSurface = Brand.Cream, surfaceVariant = Color(0xFF272B31), onSurfaceVariant = Brand.Pin,
    surfaceContainerLowest = Color(0xFF111316), surfaceContainerLow = Color(0xFF1A1D21), surfaceContainer = Color(0xFF21252B),
    surfaceContainerHigh = Color(0xFF272B31), surfaceContainerHighest = Color(0xFF2F343B),
    primary = Color(0xFFF5A524), onPrimary = Color(0xFF1B1405), primaryContainer = Color(0xFF4A3410), onPrimaryContainer = Color(0xFFFFDFA6),
    secondary = Brand.Pin, onSecondary = Color(0xFF1B1B1B), secondaryContainer = Color(0xFF343841), onSecondaryContainer = Brand.Cream,
    tertiary = Color(0xFF7FD4B5), onTertiary = Color(0xFF06241A), tertiaryContainer = Color(0xFF16382C), onTertiaryContainer = Color(0xFFBFF0DC),
    error = Color(0xFFFF7A6B), onError = Color(0xFF3A0905), errorContainer = Color(0xFF4A1612), onErrorContainer = Color(0xFFFFD6D0),
    outline = Color(0xFF4A4F57), outlineVariant = Color(0xFF33373D),
)
private val Light = lightColorScheme(
    background = Color(0xFFF5F2EA), onBackground = Color(0xFF1D2025),
    surface = Color(0xFFFBF9F4), onSurface = Color(0xFF1D2025), surfaceVariant = Color(0xFFEAE5D8), onSurfaceVariant = Color(0xFF5B5E63),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF9F7F0), surfaceContainer = Color(0xFFF1EDE2),
    surfaceContainerHigh = Color(0xFFEBE6D9), surfaceContainerHighest = Color(0xFFE4DECF),
    primary = Brand.Graphite, onPrimary = Color(0xFFF5F2EA), primaryContainer = Color(0xFFFCE3B0), onPrimaryContainer = Color(0xFF3B2A00),
    secondary = Color(0xFF6B665A), onSecondary = Color.White, secondaryContainer = Color(0xFFE4DECF), onSecondaryContainer = Color(0xFF2B2A25),
    tertiary = Color(0xFF1F6F57), onTertiary = Color.White, tertiaryContainer = Color(0xFFC9EEDC), onTertiaryContainer = Color(0xFF0A3A2B),
    error = Color(0xFFB3261E), onError = Color.White, errorContainer = Color(0xFFF9DEDA), onErrorContainer = Color(0xFF410E0B),
    outline = Color(0xFF8A877F), outlineVariant = Color(0xFFD6D0C2),
)

private val Type = Typography(
    headlineMedium = TextStyle(fontFamily = SpaceGrotesk, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = (-0.4).sp),
    headlineSmall = TextStyle(fontFamily = SpaceGrotesk, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 28.sp, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontFamily = SpaceGrotesk, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 24.sp),
    titleMedium = TextStyle(fontFamily = SpaceGrotesk, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = SpaceGrotesk, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.3.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.8.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.5.sp, lineHeight = 18.sp),
)

private val Shape = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(30.dp),
)

@Composable
fun ConduitTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, shapes = Shape, content = content)
