package org.openpole.polefaster.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.openpole.polefaster.SourceKind
import org.openpole.polefaster.UiState

class TestingActions(
    val useSimulator: () -> Unit,
    val useCamera: () -> Unit,
    val saveSession: () -> Unit,
    val close: () -> Unit,
)

/** Tools for trying and debugging the app, opened by shaking the phone. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TestingSheet(s: UiState, a: TestingActions) {
    val p = LocalPalette.current
    ModalBottomSheet(a.close, containerColor = p.card) {
        Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding()) {
            Text("Testing", style = MaterialTheme.typography.titleMedium, color = p.ink, modifier = Modifier.padding(bottom = 10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (s.kind == SourceKind.CAMERA) OutlinedButton(a.useSimulator) { Text("Try a simulated sky") }
                else OutlinedButton(a.useCamera) { Text("Use the camera") }
                OutlinedButton(a.saveSession, enabled = s.snapshot != null) { Text("Save session") }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
