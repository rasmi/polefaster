package org.openpole.polefaster.ui

import androidx.compose.runtime.setValue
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
    // The sky fills the whole screen; the buttons and the card float over it. The view's
    // insets are fixed, so a taller card never moves the sky.
    val density = LocalDensity.current
    val safeTop = WindowInsets.safeDrawing.getTop(density)
    val safeBottom = WindowInsets.safeDrawing.getBottom(density)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        LiveView(
            s, transform, tap, onChartMove,
            insetTop = safeTop + with(density) { 64.dp.toPx() },
            insetBottom = safeBottom + with(density) { 120.dp.toPx() },
        )
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding().padding(12.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            StepCard(s, steps, Modifier.widthIn(max = 560.dp).fillMaxWidth().edged())
        }
        TopBar(s, bar, Modifier.safeDrawingPadding().edged())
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
