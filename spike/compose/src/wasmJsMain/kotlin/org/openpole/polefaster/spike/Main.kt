package org.openpole.polefaster.spike

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeViewport
import kotlinx.browser.document
import kotlin.math.cos
import kotlin.math.sin

/** The smallest page that looks like PoleFaster: a dark Material 3 screen, a button and a drawn star field. */
@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    ComposeViewport(document.body!!) {
        MaterialTheme(colorScheme = darkColorScheme()) {
            Surface(Modifier.fillMaxSize()) {
                var turns by mutableIntStateOf(0)
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("PoleFaster", style = MaterialTheme.typography.headlineMedium)
                    Text("A bare Compose Multiplatform page, to measure its download size.")
                    Button(onClick = { turns++ }) { Text("Turn ($turns)") }
                    Canvas(Modifier.fillMaxWidth().aspectRatio(4f / 3f)) {
                        drawRect(Color.Black)
                        for (i in 0 until 200) {
                            val a = i * 2.39996 + turns * 0.3
                            val r = size.minDimension * 0.48f * kotlin.math.sqrt(i / 200f)
                            drawCircle(Color.White, radius = 1f + (i % 4), center = Offset(size.width / 2 + r * cos(a).toFloat(), size.height / 2 + r * sin(a).toFloat()))
                        }
                    }
                }
            }
        }
    }
}
