package org.openpole.polefaster.core.camera

import kotlinx.coroutines.test.runTest
import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.core.protocol.HexBlock
import org.openpole.polefaster.core.protocol.PoleMasterProtocol as P
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A camera that records every control transfer and answers D2 with a chosen status. */
private class FakePort(
    override val vendorId: Int,
    override val productId: Int,
    var sensorReady: Boolean = false,
    val failAt: Int = -1,
) : UsbPort {
    val sent = ArrayList<Triple<Int, Int, List<Byte>>>()

    override suspend fun controlOut(request: Int, value: Int, index: Int, data: ByteArray): Boolean {
        sent.add(Triple(request, value, data.toList()))
        return sent.size - 1 != failAt
    }

    override suspend fun controlIn(request: Int, value: Int, index: Int, length: Int): ByteArray? {
        if (request != P.REQ_STATUS) return null
        return ByteArray(length).also { it[33] = 2; it[34] = if (sensorReady) 1 else 0; it[28] = 5; it[30] = 3; it[31] = 0xC0.toByte() }
    }

    /** The first byte of each D1 command sent, as hex. */
    fun commands() = sent.filter { it.first == P.REQ_COMMAND }.map { (it.third[0].toInt() and 0xFF).toString(16) }
}

class CameraTest {
    private val firmware = listOf(HexBlock(0x0000, byteArrayOf(1, 2, 3)), HexBlock(0x0100, byteArrayOf(4, 5)))

    @Test
    fun firmwareGoesInBetweenResetAndRelease() = runTest {
        val port = FakePort(P.STOCK_VID, P.STOCK_PID)
        PoleMasterControl.loadFirmware(port, firmware)
        assertEquals(listOf(P.REQ_FIRMWARE_LOAD), port.sent.map { it.first }.distinct())
        assertEquals(listOf(P.CPUCS, 0x0000, 0x0100, P.CPUCS), port.sent.map { it.second })
        assertEquals(listOf<Byte>(1), port.sent.first().third)
        assertEquals(listOf<Byte>(0), port.sent.last().third)
    }

    @Test
    fun theLoaderNeverTalksToARunningCamera() = runTest {
        for ((vid, pid) in listOf(P.OPENPOLE_VID to P.OPENPOLE_PID, P.OPENPOLE_VID to P.OPENPOLE_TEST_PID, P.STOCK_VID to P.QHY_PID)) {
            val port = FakePort(vid, pid)
            assertFailsWith<IllegalArgumentException> { PoleMasterControl.loadFirmware(port, firmware) }
            assertTrue(port.sent.isEmpty(), "sent ${port.sent.size} transfers to $vid:$pid")
        }
    }

    @Test
    fun aFailedWriteStopsTheLoad() = runTest {
        val port = FakePort(P.STOCK_VID, P.STOCK_PID, failAt = 1)
        assertFailsWith<IllegalStateException> { PoleMasterControl.loadFirmware(port, firmware) }
        assertEquals(2, port.sent.size)
    }

    @Test
    fun streamingSetsTheSensorUpOnlyWhenItNeedsIt() = runTest {
        val cold = FakePort(P.OPENPOLE_VID, P.OPENPOLE_TEST_PID, sensorReady = false)
        PoleMasterControl.startStream(cold, 1_000_000, 50)
        assertEquals(listOf("a0", "a3", "a4", "a6"), cold.commands())
        assertEquals(0x00.toByte(), cold.sent.last().third[1])

        val warm = FakePort(P.OPENPOLE_VID, P.OPENPOLE_PID, sensorReady = true)
        val st = PoleMasterControl.startStream(warm, 250_000, 80)
        assertEquals(listOf("a3", "a4", "a6"), warm.commands())
        assertTrue(st.highSpeed)
        assertEquals(1280, st.width)
        assertEquals(960, st.height)
    }

    @Test
    fun streamingRefusesTheBareCamera() = runTest {
        assertFailsWith<IllegalArgumentException> { PoleMasterControl.startStream(FakePort(P.STOCK_VID, P.STOCK_PID), 1_000_000, 50) }
    }

    @Test
    fun framesAreStampedAndASettingsChangeDropsTwo() {
        val frames = ArrayList<Frame>()
        var now = 1_000_000L
        val stream = FrameStream(exposureUs = 1_000_000, gain = 50, wallClockMs = { now }) { frames.add(it) }
        val packet = ByteArray(16384)
        val marker = byteArrayOf(0xAA.toByte(), 0x11, 0xCC.toByte(), 0xEE.toByte(), 0)
        fun frame() {
            repeat(P.FRAME_BYTES / packet.size) { stream.accept(packet, packet.size) }
            stream.accept(marker, 5)
        }
        stream.accept(marker, 5) // the first marker only synchronises
        frame()
        assertEquals(1, frames.size)
        assertEquals(now - FrameStream.READOUT_MS - 500, frames[0].timeMs)
        assertEquals(1_000_000, frames[0].exposureUs)

        stream.settingsChanged(200_000, 90)
        repeat(3) { now += 1000; frame() }
        assertEquals(2, frames.size, "two frames after the change are dropped")
        assertEquals(200_000, frames[1].exposureUs)
        assertEquals(90, frames[1].gain)
        assertEquals(now - FrameStream.READOUT_MS - 100, frames[1].timeMs)
        assertEquals(listOf(0L, 1L), frames.map { it.seq })
        assertEquals(4L, stream.framesGood)
        assertEquals(0L, stream.framesDropped)
        assertTrue(stream.fps > 0)
    }
}
