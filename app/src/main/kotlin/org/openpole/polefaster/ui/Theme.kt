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
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import org.openpole.polefaster.R
import androidx.compose.ui.unit.sp

/** Inter (SIL OFL, bundled and cut down to Latin): the one typeface for the whole app. */
val SkyFont = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map {
        Font(R.font.inter, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
    }
)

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
    /** The one colour for everything drawn over the sky: markers, arrows, labels, the card. */
    val sky: Color,
)

val NightPalette = Palette(
    // Night: one red-orange for text and markers, a darker shade for secondary text off the sky.
    ink = Color(0xFFFF6B57),
    dim = Color(0xFFC8503F),
    faint = Color(0xFF5A1610),
    accent = Color(0xFFFF6B57),
    good = Color(0xFF3E9E52),
    warn = Color(0xFFFF7A30),
    card = Color(0xF20E0302),
    // Lighter and warmer than the pure-red stars, so the UI never reads as a star.
    sky = Color(0xFFFF6B57),
)

val DarkPalette = Palette(
    ink = Color(0xFFEDEDED),
    dim = Color(0xFFAAAAAA),
    faint = Color(0xFF555555),
    accent = Color(0xFFFFC266),
    good = Color(0xFF66D17A),
    warn = Color(0xFFFF8A50),
    card = Color(0xF0141414),
    // Amber against white stars.
    sky = Color(0xFFFFC266),
)

val LocalPalette = staticCompositionLocalOf { NightPalette }

@Composable
fun PoleFasterTheme(night: Boolean, content: @Composable () -> Unit) {
    val p = if (night) NightPalette else DarkPalette
    val scheme = darkColorScheme(
        primary = p.accent, onPrimary = Color.Black,
        secondary = p.dim, onSecondary = Color.Black,
        // Selected segments and slider tracks: a shade of the same ink, not Material's default purple.
        secondaryContainer = p.faint, onSecondaryContainer = p.ink,
        background = Color.Black, onBackground = p.ink,
        surface = Color(0xFF0B0B0B), onSurface = p.ink,
        surfaceVariant = Color(0xFF151010), onSurfaceVariant = p.dim,
        surfaceContainer = Color(0xFF0E0808), surfaceContainerHigh = Color(0xFF140C0B), surfaceContainerLow = Color(0xFF0A0606),
        outline = p.faint, outlineVariant = p.faint,
        error = p.warn,
    )
    val base = Typography()
    fun TextStyle.f() = copy(fontFamily = SkyFont)
    val type = Typography(
        displayLarge = base.displayLarge.f(), displayMedium = base.displayMedium.f(),
        displaySmall = base.displaySmall.f().copy(fontWeight = FontWeight.SemiBold),
        headlineLarge = base.headlineLarge.f(), headlineMedium = base.headlineMedium.f(),
        headlineSmall = base.headlineSmall.f().copy(fontWeight = FontWeight.SemiBold),
        titleLarge = base.titleLarge.f().copy(fontWeight = FontWeight.SemiBold, fontSize = 24.sp),
        titleMedium = base.titleMedium.f().copy(fontSize = 19.sp),
        titleSmall = base.titleSmall.f(),
        bodyLarge = base.bodyLarge.f().copy(fontSize = 18.sp, lineHeight = 26.sp),
        bodyMedium = base.bodyMedium.f().copy(fontSize = 16.sp, lineHeight = 22.sp),
        bodySmall = base.bodySmall.f(),
        labelLarge = base.labelLarge.f().copy(fontSize = 16.sp),
        labelMedium = base.labelMedium.f(), labelSmall = base.labelSmall.f(),
    )
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme, typography = type, content = content)
    }
}

val Mono = TextStyle(fontFeatureSettings = "tnum")
