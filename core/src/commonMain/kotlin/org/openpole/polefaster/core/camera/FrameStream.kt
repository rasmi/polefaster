package org.openpole.polefaster.core.camera

import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.core.protocol.FrameAssembler
import org.openpole.polefaster.core.protocol.PoleMasterProtocol as P
import kotlin.concurrent.Volatile
import kotlin.time.TimeSource

/**
 * Turns the camera's bulk reads into [Frame]s: rebuilds each frame, drops the
 * ones a settings change spoils, stamps each with the middle of its exposure
 * and keeps the frame rate. Each platform's read loop calls [accept] with
 * every transfer it reads, in order.
 *
 * [exposureUs] and [gain] may be changed from another thread than the one
 * calling [accept] (see [settingsChanged]).
 */
class FrameStream(
    exposureUs: Int,
    gain: Int,
    packetSize: Int = 512,
    /** Unix time in milliseconds, for frame time stamps. */
    private val wallClockMs: () -> Long,
    private val onFrame: (Frame) -> Unit,
) {
    @Volatile var exposureUs: Int = exposureUs; private set
    @Volatile var gain: Int = gain; private set
    /** Frames still to discard after a settings change (they mix old and new settings). */
    @Volatile private var settle = 0

    /** Frames per second, smoothed. */
    var fps = 0.0; private set
    private var lastFrame = TimeSource.Monotonic.markNow()
    private var seq = 0L

    private val assembler = FrameAssembler(packetSize = packetSize) { px ->
        val now = wallClockMs()
        val dt = lastFrame.elapsedNow().inWholeMilliseconds.coerceAtLeast(1)
        lastFrame = TimeSource.Monotonic.markNow()
        fps = if (fps == 0.0) 1000.0 / dt else fps * 0.7 + 0.3 * 1000.0 / dt
        if (settle > 0) { settle--; return@FrameAssembler }
        val exp = this.exposureUs
        onFrame(Frame(P.WIDTH, P.HEIGHT, px, now - READOUT_MS - exp / 2000, exp, this.gain, seq++))
    }

    val framesGood: Long get() = assembler.framesGood
    val framesDropped: Long get() = assembler.framesDropped

    /** Feeds one bulk transfer of [length] bytes. */
    fun accept(data: ByteArray, length: Int) = assembler.accept(data, length)

    /** Call once the camera has taken new settings: the next [SETTLE_FRAMES] frames are dropped. */
    fun settingsChanged(exposureUs: Int, gain: Int) {
        this.exposureUs = exposureUs
        this.gain = gain
        settle = SETTLE_FRAMES
    }

    companion object {
        /** From the end of an exposure to the frame's last byte arriving. */
        const val READOUT_MS = 130L
        const val SETTLE_FRAMES = 2
    }
}
