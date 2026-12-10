package org.openpole.polefaster.core.protocol

/**
 * The PoleMaster's USB protocol, as the app uses it (see the firmware spec).
 * Everything here is plain bytes, so it is tested without a device.
 */
object PoleMasterProtocol {
    /** The stock camera, before firmware is loaded. */
    const val STOCK_VID = 0x1618
    const val STOCK_PID = 0x0940
    /** QHY's own firmware, in case it is already loaded by another app. */
    const val QHY_PID = 0x0941
    /** OpenPole: pid.codes vendor, our product, and the shared test product used until ours is assigned. */
    const val OPENPOLE_VID = 0x1209
    const val OPENPOLE_PID = 0x8915
    const val OPENPOLE_TEST_PID = 0x0001

    /** FX2 firmware load: vendor OUT request 0xA0 writes RAM at wValue. */
    const val REQ_FIRMWARE_LOAD = 0xA0
    const val CPUCS = 0xE600
    const val REQ_COMMAND = 0xD1
    const val REQ_STATUS = 0xD2
    const val TYPE_VENDOR_OUT = 0x40
    const val TYPE_VENDOR_IN = 0xC0

    const val WIDTH = 1280
    const val HEIGHT = 960
    const val FRAME_BYTES = WIDTH * HEIGHT
    val MARKER = byteArrayOf(0xAA.toByte(), 0x11, 0xCC.toByte(), 0xEE.toByte())
    const val MARKER_PACKET = 5

    /** Exposures above this use the firmware's clock freeze; alignment never needs them. */
    const val MAX_EXPOSURE_US = 8_000_000

    fun isStock(vid: Int, pid: Int) = vid == STOCK_VID && pid == STOCK_PID
    fun isOpenPole(vid: Int, pid: Int) = vid == OPENPOLE_VID && (pid == OPENPOLE_PID || pid == OPENPOLE_TEST_PID)

    private fun command(vararg bytes: Int) = ByteArray(16).also { b -> bytes.forEachIndexed { i, v -> b[i] = v.toByte() } }

    /** A0: sensor reset and full init; mode 0 is continuous video. */
    fun init(mode: Int = 0) = command(0xA0, mode, 0, 1, 0, 1)

    /** A3: exposure in microseconds. */
    fun exposure(us: Int): ByteArray {
        require(us in 1..MAX_EXPOSURE_US)
        return command(0xA3, us ushr 24 and 0xFF, us ushr 16 and 0xFF, us ushr 8 and 0xFF, us and 0xFF)
    }

    /** A4: gain, sent as the old app did: analog 2 and digital [digital] for each color channel. */
    fun gain(digital: Int): ByteArray {
        require(digital in 0..0xFFFF)
        val hi = digital ushr 8; val lo = digital and 0xFF
        return command(0xA4, 0, 2, hi, lo, 0, 2, hi, lo, 0, 2, hi, lo)
    }

    /** A6 00: (re)start streaming cleanly at the next frame start. */
    fun startStream() = command(0xA6, 0x00)

    /** A6 22: stop the sensor streaming (clears its stream bit), so nothing fills the FIFO while no one reads. */
    fun stopStream() = command(0xA6, 0x22)

    /** D2 status block fields the app shows. */
    class Status(
        val clockMhz: Int, val exposureUs: Long, val firmwareDate: String, val width: Int, val height: Int, val bitsPerPixel: Int, val highSpeed: Boolean,
        /** Byte 34: 1 once a D1 A0 has finished setting up the sensor. Always 0 on QHY's firmware. */
        val sensorReady: Boolean,
    )

    fun parseStatus(b: ByteArray): Status {
        require(b.size >= 64)
        fun u8(i: Int) = b[i].toInt() and 0xFF
        fun u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
        fun u32(i: Int) = (u8(i).toLong() shl 24) or (u8(i + 1).toLong() shl 16) or (u8(i + 2).toLong() shl 8) or u8(i + 3).toLong()
        return Status(
            clockMhz = u8(0),
            exposureUs = u32(5),
            firmwareDate = "${2000 + u8(9)}-${u8(10).toString().padStart(2, '0')}-${u8(11).toString().padStart(2, '0')}",
            width = u16(28), height = u16(30), bitsPerPixel = u8(32), highSpeed = u8(33) == 2,
            sensorReady = u8(34) == 1,
        )
    }

    /** Effective exposure the firmware will use for [us] at the default line time and 24 MHz (spec: Exposure). */
    fun effectiveExposureUs(us: Int, lineLength: Int = 3150, clockMhz: Int = 24): Long {
        val lines = ((us.toLong() / lineLength) * clockMhz).coerceIn(1, 65000)
        return lines * (lineLength / clockMhz)
    }
}
