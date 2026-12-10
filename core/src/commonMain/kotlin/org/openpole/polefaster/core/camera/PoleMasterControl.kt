package org.openpole.polefaster.core.camera

import kotlinx.coroutines.delay
import org.openpole.polefaster.core.protocol.HexBlock
import org.openpole.polefaster.core.protocol.PoleMasterProtocol as P

/**
 * The PoleMaster's control sequences, for every platform's driver.
 *
 * On plug-in the camera shows up as 1618:0940 with no firmware. [loadFirmware]
 * holds its CPU in reset, writes OpenPole into its RAM and lets it run; it
 * re-enumerates with OpenPole's ID, and [startStream] starts it streaming.
 * Nothing is ever written to the camera's EEPROM.
 *
 * The loader request (0xA0) goes only to the stock camera. The FX2 core
 * answers it itself, so sent to a running OpenPole it would freeze the CPU
 * and leave the camera hung on the bus (FX2 TRM v2.1 §3.8). To stop, a driver
 * just closes the device: OpenPole keeps running until the camera loses
 * power, and the next [startStream] picks it up as it is.
 */
object PoleMasterControl {
    /** How long the sensor takes to set up after D1 A0. */
    const val SENSOR_INIT_MS = 500L

    /**
     * Loads [firmware] into a bare camera and releases its CPU. The camera then
     * drops off the bus and comes back as OpenPole, usually within a second.
     * Refuses (without sending anything) any device that isn't 1618:0940.
     */
    suspend fun loadFirmware(port: UsbPort, firmware: List<HexBlock>) {
        require(P.isStock(port.vendorId, port.productId)) {
            "the firmware loader only talks to a bare PoleMaster (1618:0940)"
        }
        check(loaderWrite(port, P.CPUCS, byteArrayOf(1))) { "the camera did not accept the firmware" }
        for (b in firmware) check(loaderWrite(port, b.address, b.data)) { "firmware write failed at ${b.address}" }
        // Releasing reset makes the camera drop off the bus, so this write may report an error.
        try { loaderWrite(port, P.CPUCS, byteArrayOf(0)) } catch (_: Exception) { }
    }

    /** Reads the D2 status block, or null if the camera didn't answer in full. */
    suspend fun readStatus(port: UsbPort): P.Status? =
        port.controlIn(P.REQ_STATUS, 0, 0, 64)?.takeIf { it.size >= 64 }?.let(P::parseStatus)

    /** Sends one 16-byte D1 command. */
    suspend fun command(port: UsbPort, cmd: ByteArray): Boolean = port.controlOut(P.REQ_COMMAND, 0, 0, cmd)

    /**
     * Starts OpenPole streaming at [exposureUs] and [gain]. Sets the sensor up
     * (D1 A0) only if the firmware says it isn't yet: sent to a sensor that is
     * already running, A0 leaves it with no frame signal, and D2 byte 34 tells
     * the two apart. Then A6 00 restarts the stream cleanly, which also resets
     * the FIFO. Returns the status read before starting. Throws if the camera
     * doesn't answer.
     */
    suspend fun startStream(port: UsbPort, exposureUs: Int, gain: Int): P.Status {
        require(P.isOpenPole(port.vendorId, port.productId)) { "not an OpenPole camera" }
        val st = checkNotNull(readStatus(port)) { "no status from the camera" }
        if (!st.sensorReady) {
            check(command(port, P.init())) { "the camera did not take the sensor setup" }
            delay(SENSOR_INIT_MS)
        }
        check(command(port, P.exposure(exposureUs))) { "the camera did not take the exposure" }
        check(command(port, P.gain(gain))) { "the camera did not take the gain" }
        check(command(port, P.startStream())) { "the camera did not start streaming" }
        return st
    }

    /** Changes exposure and gain while streaming. The next frames mix old and new: see [FrameStream.settingsChanged]. */
    suspend fun setExposure(port: UsbPort, exposureUs: Int, gain: Int): Boolean =
        command(port, P.exposure(exposureUs)) and command(port, P.gain(gain))

    private suspend fun loaderWrite(port: UsbPort, addr: Int, data: ByteArray): Boolean =
        port.controlOut(P.REQ_FIRMWARE_LOAD, addr, 0, data)
}
