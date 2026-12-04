package org.openpole.polefaster.core.protocol

/**
 * Rebuilds frames from the camera's bulk transfers.
 *
 * The firmware sends 1,228,800 pixel bytes per frame, then a 5-byte marker
 * packet starting AA 11 CC EE. A marker always ends a transfer (it is a
 * short packet), so only a transfer whose last 5 bytes are a marker and
 * whose length is 5 more than a whole number of packets counts as one. A
 * frame is kept only when exactly the right number of bytes arrived since
 * the previous marker; anything else is dropped and counted.
 */
class FrameAssembler(
    private val frameBytes: Int = PoleMasterProtocol.FRAME_BYTES,
    private val packetSize: Int = 512,
    private val onFrame: (ByteArray) -> Unit,
) {
    private var buf = ByteArray(frameBytes)
    private var count = 0L
    private var synced = false

    var framesGood = 0L; private set
    var framesDropped = 0L; private set

    fun reset() { count = 0; synced = false }

    fun accept(data: ByteArray, length: Int) {
        if (length <= 0) return
        val isMarker = length % packetSize == PoleMasterProtocol.MARKER_PACKET && length >= 5 &&
            PoleMasterProtocol.MARKER.indices.all { data[length - 5 + it] == PoleMasterProtocol.MARKER[it] }
        val payload = if (isMarker) length - 5 else length
        if (payload > 0) {
            if (count + payload <= frameBytes) System.arraycopy(data, 0, buf, count.toInt(), payload)
            count += payload
        }
        if (isMarker) {
            if (synced) {
                if (count == frameBytes.toLong()) {
                    framesGood++
                    val frame = buf
                    buf = ByteArray(frameBytes)
                    onFrame(frame)
                } else {
                    framesDropped++
                }
            }
            synced = true
            count = 0
        }
    }
}
