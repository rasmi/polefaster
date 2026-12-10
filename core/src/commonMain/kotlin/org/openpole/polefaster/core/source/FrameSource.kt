package org.openpole.polefaster.core.source

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.openpole.polefaster.core.image.Frame

/** What a frame source is doing, in words the status chip can show. */
sealed interface SourceState {
    /** Nothing plugged in. */
    data object NoCamera : SourceState
    /** Android needs the user's permission to open the camera. */
    data object NeedsPermission : SourceState
    data object LoadingFirmware : SourceState
    /** Firmware loaded; waiting for the camera to come back with its new identity. */
    data object Restarting : SourceState
    data object Starting : SourceState
    data class Streaming(val fps: Double, val good: Long, val dropped: Long, val label: String) : SourceState
    data class Failed(val message: String) : SourceState
}

/** A source of frames: the real camera, the simulator or a recorded session. */
interface FrameSource {
    val state: StateFlow<SourceState>
    val frames: SharedFlow<Frame>
    fun start()
    fun stop()
    fun setExposure(exposureMs: Int, gain: Int)
}
