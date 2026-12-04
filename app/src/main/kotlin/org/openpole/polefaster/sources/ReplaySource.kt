package org.openpole.polefaster.sources

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.core.session.SessionFile
import org.openpole.polefaster.usb.FrameSource
import org.openpole.polefaster.usb.SourceState

/** Plays back a saved session at its original pace, for checking a bug report on a phone. */
class ReplaySource(private val context: Context, private val uri: Uri, private val scope: CoroutineScope) : FrameSource {
    private val _state = MutableStateFlow<SourceState>(SourceState.Starting)
    override val state: StateFlow<SourceState> = _state
    private val _frames = MutableSharedFlow<Frame>(extraBufferCapacity = 1)
    override val frames: SharedFlow<Frame> = _frames
    private var job: Job? = null

    override fun start() {
        if (job != null) return
        job = scope.launch(Dispatchers.IO) {
            try {
                var prev = -1L; var n = 0L
                context.contentResolver.openInputStream(uri)!!.use { input ->
                    for (e in SessionFile.read(input)) {
                        if (e !is SessionFile.Entry.FrameEntry) continue
                        if (prev >= 0) delay((e.timeMs - prev).coerceIn(0, 10_000))
                        prev = e.timeMs
                        _frames.emit(e.frame)
                        _state.value = SourceState.Streaming(0.0, ++n, 0, "Replay")
                    }
                }
                _state.value = SourceState.Failed("End of the recorded session.")
            } catch (e: Exception) {
                _state.value = SourceState.Failed("Couldn't read that session file.")
            }
        }
    }

    override fun stop() { job?.cancel(); job = null }

    override fun setExposure(exposureMs: Int, gain: Int) = Unit
}
