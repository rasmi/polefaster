package org.openpole.polefaster.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** The one-screen first-run guide, also behind the ⓘ button. */
@Composable
fun GuideScreen(needsLocation: Boolean, onAllowLocation: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("PoleFaster", style = MaterialTheme.typography.displaySmall, color = p.ink)
            Text("Polar alignment with the QHY PoleMaster, in about three minutes.", style = MaterialTheme.typography.bodyLarge, color = p.dim)
            Spacer(Modifier.height(4.dp))
            Section("Before you start")
            Bullet("Fit the PoleMaster to the mount's RA axis with its adapter, and level the mount.")
            Bullet("Point the mount roughly at the pole: at Polaris in the north; in the south, due south and tilted up by your latitude. Within a few degrees is fine.")
            Bullet("Plug the PoleMaster into this phone with a USB-C OTG cable. Android may ask to allow access once.")
            Section("What happens")
            Step(1, "The sky appears and PoleFaster finds the pole on its own.")
            Step(2, "Rotate the mount about 60° in RA and hold still. PoleFaster finds the axis it turns around. On later nights it remembers it.")
            Step(3, "Turn the altitude and azimuth bolts the way the arrows say. Ticks speed up as you get closer; it turns green under 2′.")
            Step(4, "Hold steady for 3 seconds and you're done. Unplug: the camera goes back to normal.")
            Section("Good to know")
            Bullet("Everything works offline. Your location (from GPS, or typed in settings) turns the error into up/down and left/right.")
            Bullet("No camera yet? Try the simulated sky to see how it works.")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (needsLocation) {
                    OutlinedButton(onAllowLocation, colors = ButtonDefaults.outlinedButtonColors(contentColor = p.ink)) { Text("Use my location") }
                }
                Button(onClose, colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = Color.Black)) { Text("Start") }
            }
        }
    }
}

@Composable
private fun Section(t: String) = Text(t, style = MaterialTheme.typography.titleMedium, color = LocalPalette.current.ink, modifier = Modifier.padding(top = 8.dp))

@Composable
private fun Bullet(t: String) = Row {
    Box(Modifier.padding(top = 10.dp, end = 12.dp).size(6.dp).clip(CircleShape).background(LocalPalette.current.dim))
    Text(t, style = MaterialTheme.typography.bodyLarge, color = LocalPalette.current.dim)
}

@Composable
private fun Step(n: Int, t: String) = Row {
    Box(Modifier.padding(end = 12.dp).size(28.dp).clip(CircleShape).background(LocalPalette.current.faint), contentAlignment = Alignment.Center) {
        Text("$n", color = LocalPalette.current.ink, textAlign = TextAlign.Center)
    }
    Text(t, style = MaterialTheme.typography.bodyLarge, color = LocalPalette.current.dim)
}
