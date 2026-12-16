package dev.androkern.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.R

/** The design system's palette (design/tools/lib.py DARK and LIGHT), plus the few roles Material has no slot for. */
class AkColors(
    val bg: Color, val deep: Color, val surf: Color, val surf2: Color, val line: Color,
    val text: Color, val muted: Color, val acc: Color, val accInk: Color, val accTint: Color,
    val amber: Color, val blue: Color, val red: Color, val redTint: Color, val dark: Boolean,
    /** Terminal surface and its darker strip (design tokens `term` and `termdeep`). */
    val term: Color = Color(0xFF151A21), val termDeep: Color = Color(0xFF12161C),
)

val AkDark = AkColors(
    bg = Color(0xFF0E1116), deep = Color(0xFF0A0D11), surf = Color(0xFF151A21), surf2 = Color(0xFF1C232C), line = Color(0xFF2A3340),
    text = Color(0xFFE6EDF3), muted = Color(0xFF98A4B3), acc = Color(0xFF3DDC97), accInk = Color(0xFF06241A), accTint = Color(0xFF13241F),
    amber = Color(0xFFFFB454), blue = Color(0xFF6CB6FF), red = Color(0xFFFF8A80), redTint = Color(0xFF2A1717), dark = true,
)
val AkLight = AkColors(
    bg = Color(0xFFF4F6F8), deep = Color(0xFFE9EDF1), surf = Color(0xFFFFFFFF), surf2 = Color(0xFFEEF2F5), line = Color(0xFFD5DDE5),
    text = Color(0xFF14202B), muted = Color(0xFF52606F), acc = Color(0xFF0B7A52), accInk = Color(0xFFFFFFFF), accTint = Color(0xFFE3F4EC),
    amber = Color(0xFF9A5B00), blue = Color(0xFF1D5FA8), red = Color(0xFFB3261E), redTint = Color(0xFFFCE8E6), dark = false,
    term = Color(0xFFFFFFFF), termDeep = Color(0xFFF0F3F6),
)

val LocalAk = staticCompositionLocalOf { AkDark }
object Ak { val colors: AkColors @Composable get() = LocalAk.current }

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun inter(w: Int) = Font(R.font.inter, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun mono(w: Int) = Font(R.font.jetbrains_mono, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
val InterFamily = FontFamily(inter(400), inter(500), inter(600), inter(700))
val MonoFamily = FontFamily(mono(400), mono(500), mono(700))

private fun t(size: Int, weight: Int, line: Int, spacing: Float = 0f) =
    TextStyle(fontFamily = InterFamily, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.sp)

private val AkType = Typography(
    headlineLarge = t(32, 700, 38, -0.5f), headlineMedium = t(28, 700, 34, -0.4f), headlineSmall = t(22, 700, 28),
    titleLarge = t(20, 700, 26), titleMedium = t(17, 600, 24), titleSmall = t(15, 600, 20),
    bodyLarge = t(16, 400, 24), bodyMedium = t(15, 400, 22), bodySmall = t(13, 400, 18),
    labelLarge = t(16, 700, 20), labelMedium = t(13, 600, 16), labelSmall = t(12, 600, 16),
)

private val AkShapes = Shapes(extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(8.dp), small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(18.dp), large = androidx.compose.foundation.shape.RoundedCornerShape(24.dp))

@Composable
fun AndroKernTheme(dark: Boolean = true, controller: ThemeController? = null, content: @Composable () -> Unit) {
    val c = if (dark) AkDark else AkLight
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.acc, onPrimary = c.accInk, primaryContainer = c.accTint, onPrimaryContainer = c.acc,
        secondary = c.blue, tertiary = c.amber, background = c.bg, onBackground = c.text,
        surface = c.surf, onSurface = c.text, surfaceVariant = c.surf2, onSurfaceVariant = c.muted,
        outline = c.line, outlineVariant = c.line, error = c.red, errorContainer = c.redTint, onError = c.bg,
        surfaceContainer = c.surf, surfaceContainerHigh = c.surf2, surfaceContainerLow = c.surf,
    )
    CompositionLocalProvider(LocalAk provides c, LocalThemeController provides (controller ?: LocalThemeController.current)) {
        // Phones (compact width) get the whole UI a little smaller: sizes were tuned on a tablet and the design boards, and on a
        // 360 dp wide screen they read as too large. One uniform factor keeps text, spacing and shapes in proportion.
        val base = androidx.compose.ui.platform.LocalDensity.current
        val widthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
        val factor = compactScale(widthDp)
        val density = if (factor == 1f) base else androidx.compose.ui.unit.Density(base.density * factor, base.fontScale)
        CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides density) {
            MaterialTheme(colorScheme = scheme, typography = AkType, shapes = AkShapes, content = content)
        }
    }
}

/** UI size factor for a window width in dp: 0.88 on phones (under 420 dp), 1 on tablets, easing in between 420 and 600 dp. */
fun compactScale(widthDp: Int): Float = when {
    widthDp < 420 -> 0.88f
    widthDp >= 600 -> 1f
    else -> 0.88f + 0.12f * (widthDp - 420) / 180f
}
