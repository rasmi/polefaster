package org.openpole.polefaster.core

import org.openpole.polefaster.core.protocol.FrameAssembler
import org.openpole.polefaster.core.protocol.IntelHex
import org.openpole.polefaster.core.protocol.PoleMasterProtocol
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ProtocolTest {
    private fun record(addr: Int, data: List<Int>, type: Int = 0): String {
        val bytes = listOf(data.size, addr shr 8, addr and 0xFF, type) + data
        val sum = (0x100 - (bytes.sum() and 0xFF)) and 0xFF
        return ":" + (bytes + sum).joinToString("") { "%02X".format(it) }
    }

    @Test
    fun hexMergesContiguousRecords() {
        val text = listOf(
            record(0x0000, listOf(0x02, 0x00, 0x69)),
            record(0x0003, listOf(1, 2, 3, 4)),
            record(0x0100, listOf(9, 9)),
            ":00000001FF",
        ).joinToString("\n")
        val blocks = IntelHex.parse(text)
        assertEquals(2, blocks.size)
        assertEquals(0, blocks[0].address)
        assertContentEquals(byteArrayOf(2, 0, 0x69, 1, 2, 3, 4), blocks[0].data)
        assertEquals(0x100, blocks[1].address)
    }

    @Test
    fun hexRejectsBadChecksumAndMissingEnd() {
        assertFailsWith<IllegalArgumentException> { IntelHex.parse(":0300000002006993\n:00000001FF") }
        assertFailsWith<IllegalArgumentException> { IntelHex.parse(record(0, listOf(1))) }
    }

    @Test
    fun hexSplitsLongRuns() {
        val lines = (0 until 100).map { record(it * 16, List(16) { it }) } + ":00000001FF"
        val blocks = IntelHex.parse(lines.joinToString("\n"), maxBlock = 512)
        assertEquals(listOf(0, 512, 1024, 1536), blocks.map { it.address })
        assertEquals(1600, blocks.sumOf { it.data.size })
    }

    @Test
    fun commandBytesFollowTheSpec() {
        assertContentEquals(byteArrayOf(0xA0.toByte(), 0, 0, 1, 0, 1) + ByteArray(10), PoleMasterProtocol.init())
        assertContentEquals(byteArrayOf(0xA3.toByte(), 0x00, 0x0F, 0x42, 0x40) + ByteArray(11), PoleMasterProtocol.exposure(1_000_000))
        assertContentEquals(
            byteArrayOf(0xA4.toByte(), 0, 2, 0, 0x32, 0, 2, 0, 0x32, 0, 2, 0, 0x32) + ByteArray(3),
            PoleMasterProtocol.gain(0x32),
        )
        assertContentEquals(byteArrayOf(0xA6.toByte(), 0) + ByteArray(14), PoleMasterProtocol.startStream())
    }

    @Test
    fun exposureMathMatchesTheSpecTable() {
        // 1 s at 24 MHz is 7,608 lines of 131 µs.
        assertEquals(7608L * 131, PoleMasterProtocol.effectiveExposureUs(1_000_000))
        assertEquals(744L * 131, PoleMasterProtocol.effectiveExposureUs(100_000))
        assertEquals(131L, PoleMasterProtocol.effectiveExposureUs(1_000))
    }

    @Test
    fun statusBlockParses() {
        val b = ByteArray(64)
        b[0] = 24; b[8] = 0x20.toByte(); b[7] = 0x4E; b[9] = 17; b[10] = 10; b[11] = 13
        b[28] = 0x05; b[29] = 0x00; b[30] = 0x03; b[31] = 0xC0.toByte(); b[32] = 8; b[33] = 2
        val s = PoleMasterProtocol.parseStatus(b)
        assertEquals(24, s.clockMhz); assertEquals(20_000L, s.exposureUs); assertEquals("2017-10-13", s.firmwareDate)
        assertEquals(1280, s.width); assertEquals(960, s.height); assertEquals(true, s.highSpeed)
        assertEquals(false, s.sensorReady)
        b[34] = 1
        assertEquals(true, PoleMasterProtocol.parseStatus(b).sensorReady)
    }

    private val marker = byteArrayOf(0xAA.toByte(), 0x11, 0xCC.toByte(), 0xEE.toByte(), 0)

    @Test
    fun assemblerKeepsOnlyExactFrames() {
        val frameBytes = 4096
        val frames = ArrayList<ByteArray>()
        val asm = FrameAssembler(frameBytes, 512) { frames.add(it) }
        val chunk = 1024
        fun sendFrame(bytes: Int, fill: Int) {
            var left = bytes
            while (left > 0) { val n = minOf(chunk, left); asm.accept(ByteArray(n) { fill.toByte() }, n); left -= n }
            asm.accept(marker, 5)
        }
        sendFrame(1000, 1) // before the first marker: not a frame
        sendFrame(frameBytes, 2)
        sendFrame(frameBytes - 512, 3) // short: dropped
        sendFrame(frameBytes, 4)
        sendFrame(frameBytes + 512, 5) // long: dropped
        assertEquals(listOf(2, 4), frames.map { it[0].toInt() })
        assertEquals(2, asm.framesGood); assertEquals(2, asm.framesDropped)
    }

    @Test
    fun markerMustEndAShortTransfer() {
        val frames = ArrayList<ByteArray>()
        val asm = FrameAssembler(1024, 512) { frames.add(it) }
        asm.accept(marker, 5)
        // Pixel data that happens to contain the marker bytes in a full packet is not a marker.
        val fake = ByteArray(512).also { System.arraycopy(marker, 0, it, 507, 5) }
        asm.accept(fake, 512); asm.accept(ByteArray(512), 512)
        asm.accept(marker, 5)
        assertEquals(1, frames.size)
        // A marker tacked onto the end of a partial transfer still closes the frame.
        val tail = ByteArray(1024 + 5).also { System.arraycopy(marker, 0, it, 1024, 5) }
        asm.accept(tail, tail.size)
        assertEquals(2, frames.size)
    }
}
