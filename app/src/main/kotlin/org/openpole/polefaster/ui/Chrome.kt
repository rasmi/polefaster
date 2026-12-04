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

/** The small chip with connection, frame rate and dropped frames. */
@Composable
fun StatusChip(s: UiState, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val (dot, label) = when (val src = s.source) {
        is SourceState.Streaming -> {
            val parts = mutableListOf(src.label)
            if (src.fps > 0) parts.add(String.format(Locale.US, "%.1f fps", src.fps))
            parts.add(if (s.exposureMs >= 1000) String.format(Locale.US, "%.1f s", s.exposureMs / 1000.0) else "${s.exposureMs} ms")
            if (src.dropped > 0) parts.add("${src.dropped} dropped")
            (if (src.dropped > 0) p.warn else p.good) to parts.joinToString(" · ")
        }
        SourceState.NoCamera -> p.faint to "No camera"
        SourceState.NeedsPermission -> p.warn to "Waiting for USB permission"
        SourceState.LoadingFirmware, SourceState.Restarting, SourceState.Starting -> p.accent to "Starting camera"
        is SourceState.Failed -> p.warn to "Camera problem"
    }
    Row(
        modifier.clip(RoundedCornerShape(50)).background(p.card).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = p.dim)
    }
}

@Composable
fun RoundButton(description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    IconButton(onClick, Modifier.clip(CircleShape).background(p.card).semantics { contentDescription = description }) { content() }
}
