package org.openpole.polefaster.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.openpole.polefaster.ManualStage
import org.openpole.polefaster.SourceKind
import org.openpole.polefaster.UiState
import org.openpole.polefaster.core.align.Guidance
import org.openpole.polefaster.core.align.Phase
import org.openpole.polefaster.usb.SourceState
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the step card can ask the screen to do. */
class StepActions(
    val useSimulator: () -> Unit,
    val useCamera: () -> Unit,
    val startManual: () -> Unit,
    val stopManual: () -> Unit,
    val undoTaps: () -> Unit,
    val chartMatched: () -> Unit,
    val remeasureAxis: () -> Unit,
    val keepAdjusting: () -> Unit,
    val restart: () -> Unit,
    val openSettings: () -> Unit,
    val simRotate: (Double) -> Unit,
    val simBolts: (Double, Double) -> Unit,
)

/** The single card that always says the one thing to do next. */
@Composable
fun StepCard(state: UiState, a: StepActions, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Surface(modifier, color = p.card, shape = RoundedCornerShape(24.dp), tonalElevation = 0.dp) {
        Column(Modifier.padding(horizontal = 22.dp, vertical = 18.dp)) {
            val key = cardKey(state)
            AnimatedContent(key, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "step") { _ ->
                Column { CardBody(state, a) }
            }
            if (state.kind == SourceKind.SIMULATOR && state.source is SourceState.Streaming) SimControls(state, a)
        }
    }
}

private fun cardKey(s: UiState): String = when {
    s.source !is SourceState.Streaming -> "source-${s.source::class.simpleName}"
    s.manual != null -> "manual-${s.manual.stage}"
    else -> "phase-${s.snapshot?.phase}"
}

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.titleLarge, color = LocalPalette.current.ink)

@Composable
private fun Body(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge, color = LocalPalette.current.dim, modifier = Modifier.padding(top = 6.dp))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Actions(content: @Composable () -> Unit) =
    FlowRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun Primary(text: String, onClick: () -> Unit) =
    Button(onClick, colors = ButtonDefaults.buttonColors(containerColor = LocalPalette.current.accent, contentColor = androidx.compose.ui.graphics.Color.Black)) { Text(text) }

@Composable
private fun Secondary(text: String, onClick: () -> Unit) =
    OutlinedButton(onClick, colors = ButtonDefaults.outlinedButtonColors(contentColor = LocalPalette.current.ink)) { Text(text) }

@Composable
private fun CardBody(s: UiState, a: StepActions) {
    val src = s.source
    if (src !is SourceState.Streaming) {
        when (src) {
            SourceState.NoCamera -> {
                Title("Plug in your PoleMaster")
                Actions { Secondary("Try a simulated sky", a.useSimulator) }
            }
            SourceState.NeedsPermission -> Title("Allow USB access")
            SourceState.LoadingFirmware, SourceState.Restarting, SourceState.Starting -> {
                Title("Connecting…")
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 14.dp), color = LocalPalette.current.accent, trackColor = LocalPalette.current.faint)
            }
            is SourceState.Failed -> {
                if (s.kind == SourceKind.REPLAY) {
                    Title("Replay finished")
                } else {
                    Title("Can't connect to the PoleMaster")
                    Body(src.message)
                }
                Actions {
                    if (s.kind != SourceKind.CAMERA) Primary("Use the camera", a.useCamera)
                    else Secondary("Try a simulated sky", a.useSimulator)
                }
            }
            is SourceState.Streaming -> Unit
        }
        return
    }
    val snap = s.snapshot
    if (snap == null) {
        Title("Starting…")
        return
    }
    if (s.manual != null) { ManualBody(s, a); return }
    when (snap.phase) {
        Phase.SEARCHING -> {
            Title("Finding the pole…")
            snap.problem?.let { Body(it.message) }
            if (s.unsolvedSeconds > 20 && snap.detection.stars.size >= 3) {
                Actions { Secondary("Line up by hand", a.startManual) }
            }
        }
        Phase.AXIS -> {
            val rot = abs(snap.rotationDeg)
            val enough = rot >= MIN_ROTATION_DEG
            Title(if (enough) "Hold still" else "Rotate RA about 60°")
            RotationMeter(rot, enough)
        }
        Phase.ADJUST -> {
            val g = snap.guidance
            if (g == null) Title("Adjust the bolts") else Readout(g, snap.guidanceSteady, snap.holdProgress, s.settings.thresholdArcmin)
            if (snap.usingSavedAxis || g?.altArcmin == null) Actions {
                if (snap.usingSavedAxis) TextButton(a.remeasureAxis) { Text("Re-measure axis", color = LocalPalette.current.dim) }
                if (g?.altArcmin == null) TextButton(a.openSettings) { Text("Add location", color = LocalPalette.current.dim) }
            }
        }
        Phase.DONE -> {
            val r = snap.result
            Row(verticalAlignment = Alignment.CenterVertically) {
                CheckGlyph(LocalPalette.current.good, 40.dp)
                Spacer(Modifier.width(12.dp))
                Title("Aligned")
            }
            if (r != null) Body("${formatArcmin(r.errorArcmin)} in ${formatDuration(r.elapsedMs)}")
            Actions {
                Primary("Keep adjusting", a.keepAdjusting)
                Secondary("Start over", a.restart)
            }
        }
    }
}

private const val MIN_ROTATION_DEG = 30.0
private const val GOOD_ROTATION_DEG = 60.0

/** How far RA has turned, against the 60° the axis step wants. */
@Composable
private fun RotationMeter(rot: Double, enough: Boolean) {
    val p = LocalPalette.current
    val color = if (enough) p.good else p.accent
    Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        LinearProgressIndicator(
            { (rot / GOOD_ROTATION_DEG).toFloat().coerceIn(0f, 1f) },
            Modifier.weight(1f), color = color, trackColor = p.faint,
        )
        Spacer(Modifier.width(12.dp))
        Text("${rot.roundToInt()}°", style = MaterialTheme.typography.titleMedium.merge(Mono), color = if (enough) p.good else p.ink, modifier = Modifier.width(44.dp))
    }
}

@Composable
private fun Readout(g: Guidance, steady: Boolean, hold: Double, threshold: Double) {
    val p = LocalPalette.current
    val within = g.totalArcmin < threshold
    val color = if (within) p.good else p.ink
    val alt = g.altArcmin; val az = g.azArcmin
    if (alt != null && az != null) {
        BoltRow("Altitude", if (alt >= 0) "up" else "down", if (alt >= 0) 0f else 180f, abs(alt), color, steady)
        Spacer(Modifier.height(6.dp))
        BoltRow("Azimuth", if (az >= 0) "right" else "left", if (az >= 0) 90f else 270f, abs(az), color, steady)
        Text(
            "Total ${formatArcmin(g.totalArcmin)}",
            style = MaterialTheme.typography.bodyMedium, color = p.dim, modifier = Modifier.padding(top = 8.dp),
        )
    } else {
        Text("Error ${formatArcmin(g.totalArcmin)}", style = MaterialTheme.typography.displaySmall.merge(Mono), color = color)
    }
    if (within && hold > 0) {
        Text("Hold steady", color = p.good, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
        LinearProgressIndicator({ hold.toFloat() }, Modifier.fillMaxWidth().padding(top = 6.dp), color = p.good, trackColor = p.faint)
    }
}

@Composable
private fun BoltRow(name: String, dir: String, angle: Float, amount: Double, color: androidx.compose.ui.graphics.Color, steady: Boolean) {
    val p = LocalPalette.current
    val small = amount < 0.25
    Row(verticalAlignment = Alignment.CenterVertically) {
        ArrowGlyph(if (small) p.faint else if (steady) color else p.dim, angle, 44.dp)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(name, style = MaterialTheme.typography.bodyMedium, color = p.dim)
            Text(
                if (small) "on target" else "$dir ${formatArcmin(amount)}",
                style = MaterialTheme.typography.headlineSmall.merge(Mono).copy(fontSize = 30.sp, fontWeight = FontWeight.SemiBold),
                color = if (steady) color else p.dim,
            )
        }
    }
}

@Composable
private fun ManualBody(s: UiState, a: StepActions) {
    val m = s.manual!!
    when (m.stage) {
        ManualStage.TAP_STAR -> {
            Title(
                when (m.taps.size) {
                    0 -> "Tap a bright star"
                    1 -> "Rotate RA about 30°, then tap the same star"
                    else -> "Rotate again and tap it once more"
                },
            )
            Actions {
                if (m.taps.isNotEmpty()) Secondary("Start over", a.undoTaps)
                Secondary("Cancel", a.stopManual)
            }
        }
        ManualStage.MATCH_CHART -> {
            Title("Line up the chart with the stars")
            Body("Drag and twist with two fingers.")
            Actions {
                Primary("Done", a.chartMatched)
                Secondary("Cancel", a.stopManual)
            }
        }
        ManualStage.ADJUST -> {
            val g = m.guidance
            if (g == null) Title("Adjust the bolts") else Readout(g, true, 0.0, s.settings.thresholdArcmin)
            Actions { Secondary("Cancel", a.stopManual) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SimControls(s: UiState, a: StepActions) {
    val p = LocalPalette.current
    val err = s.manual?.guidance?.totalArcmin ?: s.snapshot?.guidance?.totalArcmin ?: 30.0
    val step = (err * 0.4).coerceIn(0.5, 20.0)
    Column(Modifier.padding(top = 14.dp)) {
        Text("Simulated mount", style = MaterialTheme.typography.bodyMedium, color = p.dim)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton({ a.simRotate(30.0) }) { Text("Rotate RA 30°") }
            TextButton({ a.simBolts(step, 0.0) }) { Text("Alt ▲") }
            TextButton({ a.simBolts(-step, 0.0) }) { Text("Alt ▼") }
            TextButton({ a.simBolts(0.0, -step) }) { Text("Az ◀") }
            TextButton({ a.simBolts(0.0, step) }) { Text("Az ▶") }
        }
    }
}

fun formatArcmin(a: Double): String {
    val v = abs(a)
    return when {
        v >= 60 -> "${(v / 60).toInt()}°${(v % 60).roundToInt().toString().padStart(2, '0')}′"
        v >= 10 -> "${v.roundToInt()}′"
        else -> "%.1f′".format(v)
    }
}

fun formatDuration(ms: Long): String {
    val s = (ms / 1000).toInt()
    return "%d:%02d".format(s / 60, s % 60)
}
