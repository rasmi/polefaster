package org.openpole.polefaster.ui

import androidx.compose.foundation.BorderStroke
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
import org.openpole.polefaster.LocationStatus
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
    val restart: () -> Unit,
    val openSettings: () -> Unit,
    /** Asks for location permission, or opens the settings to switch location on. */
    val fixLocation: () -> Unit,
    val simRotate: (Double) -> Unit,
    val simBolts: (Double, Double) -> Unit,
)

/** The single card that always says the one thing to do next. */
@Composable
fun StepCard(state: UiState, a: StepActions, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Surface(modifier, color = androidx.compose.ui.graphics.Color.Transparent, contentColor = p.sky, tonalElevation = 0.dp) {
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
private fun Title(text: String, color: androidx.compose.ui.graphics.Color = LocalPalette.current.sky) = Text(text, style = MaterialTheme.typography.titleLarge, color = color)

@Composable
private fun Body(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 20.sp, lineHeight = 28.sp), color = LocalPalette.current.sky, modifier = Modifier.padding(top = 6.dp))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Actions(content: @Composable () -> Unit) =
    FlowRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun Primary(text: String, onClick: () -> Unit) =
    Button(onClick, colors = ButtonDefaults.buttonColors(containerColor = LocalPalette.current.sky, contentColor = androidx.compose.ui.graphics.Color.Black)) { Text(text) }

@Composable
private fun Secondary(text: String, onClick: () -> Unit) =
    OutlinedButton(onClick, colors = ButtonDefaults.outlinedButtonColors(contentColor = LocalPalette.current.sky), border = BorderStroke(1.dp, LocalPalette.current.sky)) { Text(text) }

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
                // The simulated sky is the sky where you are, so it waits for a location.
                if (s.kind == SourceKind.SIMULATOR && s.place == null) WaitingForLocation(s, a) else {
                    Title("Connecting…")
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 14.dp), color = LocalPalette.current.sky, trackColor = LocalPalette.current.faint)
                }
            }
            is SourceState.Failed -> {
                Title("Can't connect to the PoleMaster")
                Body(src.message)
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
            // Which bolt to turn depends on where you are, so wait for a location first.
            val noPlace = g != null && g.altArcmin == null && g.totalArcmin >= s.settings.thresholdArcmin
            when {
                g == null -> Title("Adjust the bolts")
                noPlace -> WaitingForLocation(s, a)
                else -> Readout(g, s.settings.thresholdArcmin)
            }
            if (snap.usingSavedAxis) Actions {
                TextButton(a.remeasureAxis) { Text("Re-measure axis", color = LocalPalette.current.sky) }
            }
        }
        Phase.DONE -> {
            // Live: it goes back to the arrows on its own if the mount moves off.
            val err = snap.guidance?.totalArcmin ?: snap.result?.errorArcmin
            Row(verticalAlignment = Alignment.CenterVertically) {
                CheckGlyph(LocalPalette.current.good, 40.dp)
                Spacer(Modifier.width(12.dp))
                // Green means aligned, everywhere.
                Title("Aligned", LocalPalette.current.good)
            }
            if (err != null) Body("${formatArcmin(err)} from the pole")
            // A simulated mount can start again from far out; a real one just stays aligned.
            if (s.kind == SourceKind.SIMULATOR) Actions { Secondary("Start over", a.restart) }
        }
    }
}

@Composable
private fun WaitingForLocation(s: UiState, a: StepActions) {
    when (s.locationStatus) {
        LocationStatus.NOT_ALLOWED -> {
            Title("Allow location")
            Actions { Primary("Allow", a.fixLocation); Secondary("Type it in", a.openSettings) }
        }
        LocationStatus.OFF -> {
            Title("Turn on location")
            Actions { Primary("Turn on", a.fixLocation); Secondary("Type it in", a.openSettings) }
        }
        LocationStatus.OK -> {
            Title("Waiting for location…")
            // Usually a fix comes within seconds; typing it in is offered only if it doesn't.
            if (s.locationSlow) Actions { Secondary("Type it in", a.openSettings) }
        }
    }
}

private const val MIN_ROTATION_DEG = 45.0
private const val GOOD_ROTATION_DEG = 60.0

/** How far RA has turned, against the 60° the axis step wants. */
@Composable
private fun RotationMeter(rot: Double, enough: Boolean) {
    val p = LocalPalette.current
    val color = if (enough) p.good else p.sky
    Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        LinearProgressIndicator(
            { (rot / GOOD_ROTATION_DEG).toFloat().coerceIn(0f, 1f) },
            Modifier.weight(1f), color = color, trackColor = p.faint,
        )
        Spacer(Modifier.width(12.dp))
        Text("${rot.roundToInt()}°", style = MaterialTheme.typography.titleMedium.merge(Mono), color = if (enough) p.good else p.sky, modifier = Modifier.width(56.dp))
    }
}

/** The total error, large; the arrows on the image say which bolt to turn. */
@Composable
private fun Readout(g: Guidance, threshold: Double) {
    val p = LocalPalette.current
    val within = g.totalArcmin < threshold
    val color = if (within) p.good else p.sky
    Row(verticalAlignment = Alignment.Bottom) {
        Text(formatArcmin(g.totalArcmin), style = MaterialTheme.typography.displaySmall.merge(Mono), color = color)
        Spacer(Modifier.width(10.dp))
        Text(if (within) "Hold steady" else "to go", style = MaterialTheme.typography.titleLarge, color = color, modifier = Modifier.padding(bottom = 6.dp))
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
            if (g == null) Title("Adjust the bolts") else Readout(g, s.settings.thresholdArcmin)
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
        Text("Simulated mount", style = MaterialTheme.typography.bodyMedium, color = p.sky)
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

