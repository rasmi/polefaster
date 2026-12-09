package org.openpole.polefaster.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import org.openpole.polefaster.core.align.Phase
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.openpole.polefaster.ManualStage
import org.openpole.polefaster.UiState

/**
 * One full-screen live view with a single card. On wide windows (an open
 * foldable, a tablet, landscape) the card moves to a side panel.
 */
@Composable
fun AlignScreen(
    s: UiState,
    steps: StepActions,
    onTap: (Double, Double) -> Unit,
    onChartMove: (Double, Double, Double) -> Unit,
    bar: BarActions,
) {
    val transform = remember { ViewTransform() }
    // A new start (or a new source) goes back to the automatic view.
    val fresh = s.snapshot?.phase.let { it == null || it == Phase.SEARCHING }
    LaunchedEffect(fresh) { if (fresh) transform.reset() }
    val tap: (Double, Double) -> Unit = { x, y -> if (s.manual?.stage == ManualStage.TAP_STAR) onTap(x, y) }
    // The sky fills the whole screen; the buttons and the card float over it. The view frames
    // the band between them, and follows the card's top as the card grows or shrinks.
    val density = LocalDensity.current
    var screen by remember { mutableStateOf(Rect.Zero) }
    var barBottom by remember { mutableFloatStateOf(Float.NaN) }
    var cardTop by remember { mutableFloatStateOf(Float.NaN) }
    val top = if (barBottom.isNaN()) WindowInsets.safeDrawing.getTop(density) + with(density) { 64.dp.toPx() } else barBottom - screen.top
    val bottom = if (cardTop.isNaN()) WindowInsets.safeDrawing.getBottom(density) + with(density) { 120.dp.toPx() } else screen.bottom - cardTop
    val insetBottom by animateFloatAsState(bottom, spring(stiffness = Spring.StiffnessLow), label = "insetBottom")
    Box(Modifier.fillMaxSize().background(Color.Black).onGloballyPositioned { screen = it.boundsInWindow() }) {
        LiveView(s, transform, tap, onChartMove, insetTop = top, insetBottom = insetBottom)
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding().padding(12.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            StepCard(s, steps, Modifier.widthIn(max = 560.dp).fillMaxWidth().edged().onGloballyPositioned { cardTop = it.boundsInWindow().top })
        }
        TopBar(s, bar, Modifier.safeDrawingPadding().edged().onGloballyPositioned { barBottom = it.boundsInWindow().bottom })
    }
}

/** What the buttons along the top do. */
class BarActions(val info: () -> Unit, val settings: () -> Unit, val night: () -> Unit, val sound: () -> Unit)

@Composable
private fun TopBar(s: UiState, a: BarActions, modifier: Modifier) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        // No status chip: the card already says when the camera isn't streaming.
        Box(Modifier.weight(1f))
        RoundToggle("Sound", s.settings.sound, a.sound) { SoundGlyph(p.sky, s.settings.sound) }
        Box(Modifier.width(10.dp))
        RoundToggle("Night mode", s.settings.redNight, a.night) { MoonGlyph(p.sky, s.settings.redNight) }
        Box(Modifier.width(10.dp))
        RoundButton("How it works", a.info) { InfoGlyph(p.sky) }
        Box(Modifier.width(10.dp))
        RoundButton("Settings", a.settings) { TuneGlyph(p.sky) }
    }
}
