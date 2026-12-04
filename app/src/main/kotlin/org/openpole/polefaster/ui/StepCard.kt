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
import org.openpole.polefaster.core.align.AxisStage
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
    val saveSession: () -> Unit,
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
                Body("Connect it to this phone with a USB-C OTG cable. The sky appears in a few seconds.")
                Actions { Secondary("Try a simulated sky", a.useSimulator) }
            }
            SourceState.NeedsPermission -> {
                Title("Allow USB access")
                Body("Android asks once so PoleFaster can talk to the PoleMaster. Tap OK, and tick \"always\" so it won't ask again.")
            }
            SourceState.LoadingFirmware, SourceState.Restarting, SourceState.Starting -> {
                Title("Starting the camera…")
                Body(
                    when (src) {
                        SourceState.LoadingFirmware -> "Loading PoleFaster's firmware into the PoleMaster's memory."
                        SourceState.Restarting -> "The PoleMaster is restarting with the new firmware."
                        else -> "Setting up the image sensor."
                    },
                )
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 14.dp), color = LocalPalette.current.accent, trackColor = LocalPalette.current.faint)
            }
            is SourceState.Failed -> {
                Title(if (s.kind == SourceKind.REPLAY) "Replay finished" else "Camera problem")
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
        Title("Waiting for the first image…")
        Body("Exposures take about a second.")
        return
    }
    val m = s.manual
    if (m != null) { ManualBody(s, a); return }
    when (snap.phase) {
        Phase.SEARCHING -> {
            Title("Finding the pole…")
            val pr = snap.problem
            if (pr != null) {
                Body("${pr.title}. ${pr.advice}")
            } else {
                Body("Looking for stars. Point the mount roughly at ${if (s.place?.lat?.let { it < 0 } == true) "the south celestial pole" else "Polaris"}.")
            }
            if (s.unsolvedSeconds > 20 && snap.detection.stars.size >= 3) {
                Actions { Secondary("Line up by hand", a.startManual) }
            }
        }
        Phase.AXIS -> {
            Title("Rotate RA about 60°")
            val rot = abs(snap.rotationDeg).roundToInt()
            Body(
                when (snap.axisStage) {
                    AxisStage.KEEP_ROTATING -> "Turned $rot° so far. Keep going: about 60° is best, then hold still."
                    AxisStage.SETTLING -> if (rot >= 3) "Turned $rot°. Hold still for a moment…" else "Hold still for a moment…"
                    else -> "Loosen the RA clutch and turn the mount either way, then hold still. There's no button to press."
                },
            )
        }
        Phase.ADJUST -> {
            val g = snap.guidance
            if (g == null) { Title("Adjusting"); Body("Waiting for a clear frame…") } else Readout(g, snap.guidanceSteady, snap.holdProgress, s.settings.thresholdArcmin)
            Actions {
                if (snap.usingSavedAxis) TextButton(a.remeasureAxis) { Text("Using your saved axis · Measure again", color = LocalPalette.current.dim) }
                if (g?.altArcmin == null) TextButton(a.openSettings) { Text("Add your location for up/down and left/right", color = LocalPalette.current.dim) }
            }
        }
        Phase.DONE -> {
            val r = snap.result
            Row(verticalAlignment = Alignment.CenterVertically) {
                CheckGlyph(LocalPalette.current.good, 40.dp)
                Spacer(Modifier.width(12.dp))
                Title("Aligned")
            }
            if (r != null) Body("Error ${formatArcmin(r.errorArcmin)} · took ${formatDuration(r.elapsedMs)}. Unplugging returns the camera to stock.")
            Actions {
                Primary("Keep adjusting", a.keepAdjusting)
                Secondary("Save session", a.saveSession)
                Secondary("Start over", a.restart)
            }
        }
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
            "Total ${formatArcmin(g.totalArcmin)}" + if (!steady) " · checking…" else "",
            style = MaterialTheme.typography.bodyMedium, color = p.dim, modifier = Modifier.padding(top = 8.dp),
        )
    } else {
        Text("Error ${formatArcmin(g.totalArcmin)}", style = MaterialTheme.typography.displaySmall.merge(Mono), color = color)
        Body("Move the axis marker onto the pole marker with the altitude and azimuth bolts.")
    }
    if (within && hold > 0) {
        Text("Hold steady…", color = p.good, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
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
            Title(if (m.taps.isEmpty()) "Tap a bright star" else "Rotate RA, then tap the same star")
            Body(
                when (m.taps.size) {
                    0 -> "Lining up by hand. Pick a star you can follow as the mount turns."
                    1 -> "Turn the mount about 30° in RA, hold still, and tap the same star again (1 of 3 taps done)."
                    else -> "Turn about 30° more and tap it once more (2 of 3 taps done)."
                },
            )
            Actions {
                if (m.taps.isNotEmpty()) Secondary("Start the taps again", a.undoTaps)
                Secondary("Back to automatic", a.stopManual)
            }
        }
        ManualStage.MATCH_CHART -> {
            Title("Line up the star chart")
            Body("Drag and twist with two fingers until the chart's circles sit on the stars. Polaris is the brightest one near the pole.")
            Actions {
                Primary("It matches", a.chartMatched)
                Secondary("Back to automatic", a.stopManual)
            }
        }
        ManualStage.ADJUST -> {
            val g = m.guidance
            if (g == null) { Title("Adjusting"); Body("Waiting for a frame…") } else Readout(g, true, 0.0, s.settings.thresholdArcmin)
            Actions { Secondary("Back to automatic", a.stopManual) }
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
