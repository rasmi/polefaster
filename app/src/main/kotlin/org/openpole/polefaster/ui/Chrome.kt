package org.openpole.polefaster.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.openpole.polefaster.UiState
import org.openpole.polefaster.usb.SourceState
import java.util.Locale

/** Camera details, one per line, shown while the image is pressed and held. */
fun cameraDetails(s: UiState): List<String> {
    val src = s.source as? SourceState.Streaming ?: return emptyList()
    return buildList {
        add("Exposure " + if (s.exposureMs >= 1000) String.format(Locale.US, "%.1f s", s.exposureMs / 1000.0) else "${s.exposureMs} ms")
        add("Gain ${s.gain}")
        if (src.fps > 0) add(String.format(Locale.US, "%.1f fps", src.fps))
        if (src.dropped > 0) add("${src.dropped} frames dropped")
    }
}

@Composable
fun RoundButton(description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    IconButton(onClick, Modifier.semantics { contentDescription = description }) { content() }
}

/** An on/off icon button; the icon itself shows the state. */
@Composable
fun RoundToggle(description: String, on: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) =
    IconToggleButton(on, { onClick() }, Modifier.semantics { contentDescription = description }) { content() }
