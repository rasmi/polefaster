package org.openpole.polefaster.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Colors for the overlays and status, in night (deep red) or plain dark form. */
@Immutable
data class Palette(
    val ink: Color,
    val dim: Color,
    val faint: Color,
    val accent: Color,
    val good: Color,
    val warn: Color,
    val card: Color,
    val pole: Color,
    val axis: Color,
    val chart: Color,
)

val NightPalette = Palette(
    ink = Color(0xFFE5392B),
    dim = Color(0xFFA0281E),
    faint = Color(0xFF5A1610),
    accent = Color(0xFFFF4A36),
    good = Color(0xFF3E9E52),
    warn = Color(0xFFFF7A30),
    card = Color(0xF20E0302),
    pole = Color(0xFFFF6B57),
    axis = Color(0xFFE5392B),
    chart = Color(0xFFB8342A),
)

val DarkPalette = Palette(
    ink = Color(0xFFEDEDED),
    dim = Color(0xFFAAAAAA),
    faint = Color(0xFF555555),
    accent = Color(0xFFFFB74D),
    good = Color(0xFF66D17A),
    warn = Color(0xFFFF8A50),
    card = Color(0xF0141414),
    pole = Color(0xFF7FD1FF),
    axis = Color(0xFFFFB74D),
    chart = Color(0xFF9FB8FF),
)

val LocalPalette = staticCompositionLocalOf { NightPalette }

@Composable
fun PoleFasterTheme(night: Boolean, content: @Composable () -> Unit) {
    val p = if (night) NightPalette else DarkPalette
    val scheme = darkColorScheme(
        primary = p.accent, onPrimary = Color.Black,
        secondary = p.dim, onSecondary = Color.Black,
        background = Color.Black, onBackground = p.ink,
        surface = Color(0xFF0B0B0B), onSurface = p.ink,
        surfaceVariant = Color(0xFF151010), onSurfaceVariant = p.dim,
        surfaceContainer = Color(0xFF0E0808), surfaceContainerHigh = Color(0xFF140C0B), surfaceContainerLow = Color(0xFF0A0606),
        outline = p.faint, outlineVariant = p.faint,
        error = p.warn,
    )
    val base = Typography()
    val type = Typography(
        displaySmall = base.displaySmall.copy(fontWeight = FontWeight.SemiBold),
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 24.sp),
        titleMedium = base.titleMedium.copy(fontSize = 19.sp),
        bodyLarge = base.bodyLarge.copy(fontSize = 18.sp, lineHeight = 26.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 16.sp, lineHeight = 22.sp),
        labelLarge = base.labelLarge.copy(fontSize = 16.sp),
    )
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme, typography = type, content = content)
    }
}

val Mono = TextStyle(fontFeatureSettings = "tnum")
