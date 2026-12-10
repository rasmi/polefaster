package org.openpole.polefaster.usb

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import org.openpole.polefaster.core.camera.UsbPort
import org.openpole.polefaster.core.protocol.PoleMasterProtocol as P

/** [UsbPort] over Android's USB host API. Transfers block, so call it off the main thread. */
class AndroidUsbPort(private val device: UsbDevice, val connection: UsbDeviceConnection) : UsbPort {
    override val vendorId: Int get() = device.vendorId
    override val productId: Int get() = device.productId

    override suspend fun controlOut(request: Int, value: Int, index: Int, data: ByteArray): Boolean =
        connection.controlTransfer(P.TYPE_VENDOR_OUT, request, value, index, data, data.size, TIMEOUT_MS) == data.size

    override suspend fun controlIn(request: Int, value: Int, index: Int, length: Int): ByteArray? {
        val b = ByteArray(length)
        return if (connection.controlTransfer(P.TYPE_VENDOR_IN, request, value, index, b, length, TIMEOUT_MS) == length) b else null
    }

    private companion object {
        const val TIMEOUT_MS = 1000
    }
}
