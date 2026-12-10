package org.openpole.polefaster.core.camera

/**
 * One open USB device, as each platform's USB API offers it: Android's USB
 * host API in the app, WebUSB on the web. The PoleMaster's control sequences
 * ([PoleMasterControl]) run on top of it, so both apps send the same bytes in
 * the same order. Bulk reads stay with each platform, which feeds them to a
 * [FrameStream].
 */
interface UsbPort {
    val vendorId: Int
    val productId: Int

    /** A vendor request to the device, host to device. True if every byte of [data] was sent. */
    suspend fun controlOut(request: Int, value: Int, index: Int, data: ByteArray): Boolean

    /** A vendor request to the device, device to host, of [length] bytes. Null if fewer came back. */
    suspend fun controlIn(request: Int, value: Int, index: Int, length: Int): ByteArray?
}
