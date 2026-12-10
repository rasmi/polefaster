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

/**
 * The one-screen first-run guide, also behind the ⓘ button. [plugInto] is what
 * the camera plugs into: "your phone" in the Android app, "this computer" on the web.
 */
@Composable
fun GuideScreen(version: String, onClose: () -> Unit, plugInto: String = "your phone") {
    val p = LocalPalette.current
    Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("PoleFaster", style = MaterialTheme.typography.displaySmall, color = p.ink)
            Text("Polar alignment with the QHY PoleMaster.", style = MaterialTheme.typography.bodyLarge, color = p.dim)
            Spacer(Modifier.height(4.dp))
            Section("Before you start")
            Bullet("Attach the PoleMaster to the mount and level the mount.")
            Bullet("Point the mount roughly at the pole.")
            Bullet("Plug the PoleMaster into $plugInto.")
            Section("Then")
            Step(1, "PoleFaster finds the pole.")
            Step(2, "Rotate RA about 60° when asked, so it can find the mount's axis.")
            Step(3, "Turn the altitude and azimuth bolts as the arrows show until it turns green.")
            Spacer(Modifier.height(8.dp))
            Button(onClose, colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = Color.Black)) { Text("Start") }
            Text(
                "PoleFaster $version · Star data: ESA Hipparcos",
                style = MaterialTheme.typography.bodyMedium, color = p.dim, modifier = Modifier.padding(top = 16.dp),
            )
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
