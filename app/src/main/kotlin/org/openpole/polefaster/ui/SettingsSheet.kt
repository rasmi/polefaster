package org.openpole.polefaster.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.openpole.polefaster.AppSettings
import org.openpole.polefaster.BuildConfig
import org.openpole.polefaster.SourceKind
import org.openpole.polefaster.UiState
import java.util.Locale
import kotlin.math.roundToInt

class SettingsActions(
    val update: ((AppSettings) -> AppSettings) -> Unit,
    val useGps: () -> Unit,
    val useSimulator: () -> Unit,
    val useCamera: () -> Unit,
    val replay: () -> Unit,
    val saveSession: () -> Unit,
    val forgetAxis: () -> Unit,
    val close: () -> Unit,
)

/** Everything optional lives here, out of the way. */
@Suppress("DEPRECATION") // the value-based Slider is still the simplest fit here
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsSheet(s: UiState, a: SettingsActions) {
    val p = LocalPalette.current
    val st = s.settings
    ModalBottomSheet(a.close, containerColor = p.card) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).navigationBarsPadding()) {
            Header("Camera")
            Toggle("Automatic exposure and gain", st.autoExposure) { v -> a.update { it.copy(autoExposure = v) } }
            if (!st.autoExposure) {
                Labeled("Exposure ${if (st.exposureMs >= 1000) String.format(Locale.US, "%.1f s", st.exposureMs / 1000.0) else "${st.exposureMs} ms"}") {
                    Slider(st.exposureMs.toFloat(), { v -> a.update { it.copy(exposureMs = (v / 50).roundToInt() * 50) } }, valueRange = 100f..4000f)
                }
                Labeled("Gain ${st.gain}") {
                    Slider(st.gain.toFloat(), { v -> a.update { it.copy(gain = v.roundToInt()) } }, valueRange = 32f..200f)
                }
            }
            Divider()
            Header("Alignment")
            Labeled("Aligned when under ${formatArcmin(st.thresholdArcmin)}") {
                Slider(st.thresholdArcmin.toFloat(), { v -> a.update { it.copy(thresholdArcmin = (v * 2).roundToInt() / 2.0) } }, valueRange = 0.5f..5f, steps = 8)
            }
            Text("Aim for", style = MaterialTheme.typography.bodyLarge, color = p.ink, modifier = Modifier.padding(top = 8.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                SegmentedButton(!st.aimTruePole, { a.update { it.copy(aimTruePole = false) } }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Refracted pole") }
                SegmentedButton(st.aimTruePole, { a.update { it.copy(aimTruePole = true) } }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("True pole") }
            }
            Text(
                "Refracted pole tracks best.",
                style = MaterialTheme.typography.bodyMedium, color = p.dim, modifier = Modifier.padding(top = 6.dp),
            )
            if (st.savedAxis != null) {
                TextButton(a.forgetAxis, Modifier.padding(top = 4.dp)) { Text("Forget saved axis") }
            }
            Divider()
            Header("Location")
            val place = s.place
            val manual = st.manualLat != null && st.manualLon != null
            Text(
                when {
                    manual -> "Set by hand"
                    place == null -> "Waiting for GPS"
                    s.gpsFix -> "From GPS"
                    else -> "Last GPS fix"
                },
                style = MaterialTheme.typography.bodyMedium, color = p.dim,
            )
            // The fields always show the location in use; edit them to override GPS.
            fun fmt(v: Double?) = v?.let { String.format(Locale.US, "%.4f", it) } ?: ""
            var lat by remember(place) { mutableStateOf(fmt(place?.lat)) }
            var lon by remember(place) { mutableStateOf(fmt(place?.lon)) }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(lat, { lat = it }, Modifier.weight(1f), label = { Text("Latitude") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(lon, { lon = it }, Modifier.weight(1f), label = { Text("Longitude") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
            val la = lat.replace(',', '.').toDoubleOrNull(); val lo = lon.replace(',', '.').toDoubleOrNull()
            val valid = la != null && lo != null && la in -90.0..90.0 && lo in -180.0..180.0
            val edited = lat != fmt(place?.lat) || lon != fmt(place?.lon)
            if (edited || manual) FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (edited) OutlinedButton({ a.update { it.copy(manualLat = la, manualLon = lo) } }, enabled = valid) { Text("Use these") }
                OutlinedButton({ a.update { it.copy(manualLat = null, manualLon = null) }; a.useGps() }) { Text("Use GPS") }
            }
            Divider()
            Header("Feedback and display")
            Toggle("Vibrate while adjusting", st.haptics) { v -> a.update { it.copy(haptics = v) } }
            Toggle("Tone while adjusting", st.sound) { v -> a.update { it.copy(sound = v) } }
            Toggle("Red night mode", st.redNight) { v -> a.update { it.copy(redNight = v) } }
            Toggle("Dim the screen", st.dimScreen) { v -> a.update { it.copy(dimScreen = v) } }
            Divider()
            Header("Testing")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (s.kind == SourceKind.CAMERA) OutlinedButton(a.useSimulator) { Text("Try a simulated sky") }
                else OutlinedButton(a.useCamera) { Text("Use the camera") }
                OutlinedButton(a.replay) { Text("Replay a session") }
                OutlinedButton(a.saveSession, enabled = s.snapshot != null) { Text("Save session") }
            }
            Text(
                "PoleFaster ${BuildConfig.VERSION_NAME} · Star data: ESA Hipparcos",
                style = MaterialTheme.typography.bodyMedium, color = p.faint, modifier = Modifier.padding(vertical = 20.dp),
            )
        }
    }
}

@Composable
private fun Header(t: String) = Text(t, style = MaterialTheme.typography.titleMedium, color = LocalPalette.current.ink, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(top = 14.dp), color = LocalPalette.current.faint)

@Composable
private fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = LocalPalette.current.ink, modifier = Modifier.weight(1f))
        Spacer(Modifier.padding(4.dp))
        Switch(value, onChange)
    }

@Composable
private fun Labeled(label: String, content: @Composable () -> Unit) = Column(Modifier.padding(top = 6.dp)) {
    Text(label, style = MaterialTheme.typography.bodyLarge, color = LocalPalette.current.ink)
    content()
}
