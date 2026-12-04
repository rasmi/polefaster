package org.openpole.polefaster.ui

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
    onInfo: () -> Unit,
    onSettings: () -> Unit,
) {
    val transform = remember { ViewTransform() }
    val tap: (Double, Double) -> Unit = { x, y -> if (s.manual?.stage == ManualStage.TAP_STAR) onTap(x, y) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val wide = maxWidth >= 600.dp && maxWidth > maxHeight * 1.05f
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    LiveView(s, transform, tap, onChartMove)
                    TopBar(s, onInfo, onSettings, Modifier.safeDrawingPadding())
                }
                Column(
                    Modifier.width(380.dp).fillMaxHeight().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.Center,
                ) { StepCard(s, steps, Modifier.fillMaxWidth()) }
            }
        } else {
            // The sky fills the space above the card, below the top bar.
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(top = 64.dp)) { LiveView(s, transform, tap, onChartMove) }
                Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.BottomCenter) {
                    StepCard(s, steps, Modifier.widthIn(max = 560.dp).fillMaxWidth())
                }
            }
            TopBar(s, onInfo, onSettings, Modifier.safeDrawingPadding())
        }
    }
}

@Composable
private fun TopBar(s: UiState, onInfo: () -> Unit, onSettings: () -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        StatusChip(s)
        Box(Modifier.weight(1f))
        RoundButton("How it works", onInfo) { InfoGlyph(p.dim) }
        Box(Modifier.width(10.dp))
        RoundButton("Settings", onSettings) { TuneGlyph(p.dim) }
    }
}
