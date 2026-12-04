package org.openpole.polefaster.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.core.protocol.FrameAssembler
import org.openpole.polefaster.core.protocol.HexBlock
import org.openpole.polefaster.core.protocol.IntelHex
import org.openpole.polefaster.core.protocol.PoleMasterProtocol as P
import java.nio.ByteBuffer
import java.util.concurrent.TimeoutException

/**
 * The QHY PoleMaster over Android's USB host API.
 *
 * On plug-in the camera shows up as 1618:0940 with no firmware. We hold its
 * CPU in reset, write OpenPole (bundled in the APK) into its RAM and let it
 * run; it re-enumerates with OpenPole's ID, and we start streaming. Nothing
 * is ever written to the camera's EEPROM. On [stop] the firmware hands USB
 * back to the chip's loader, so the camera is stock again.
 */
class PoleMasterCamera(
    context: Context,
    private val scope: CoroutineScope,
) : FrameSource {
    private val app = context.applicationContext
    private val usb = app.getSystemService(Context.USB_SERVICE) as UsbManager
    private val _state = MutableStateFlow<SourceState>(SourceState.NoCamera)
    override val state: StateFlow<SourceState> = _state
    private val _frames = MutableSharedFlow<Frame>(replay = 0, extraBufferCapacity = 2, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val frames: SharedFlow<Frame> = _frames

    private val lock = Mutex()
    private var running = false
    private var receiverRegistered = false
    private var connection: UsbDeviceConnection? = null
    private var iface: UsbInterface? = null
    private var device: UsbDevice? = null
    private var streamThread: Thread? = null
    private var watchJob: Job? = null
    private var permissionAsked: String? = null

    @Volatile private var exposureUs = 1_000_000
    @Volatile private var gain = 50
    /** Frames to discard after a settings change (they mix old and new settings). */
    @Volatile private var settle = 0

    private val firmware: List<HexBlock> by lazy {
        IntelHex.parse(app.assets.open(FIRMWARE_ASSET).bufferedReader().readText())
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val d = intent.usbDevice() ?: return
                    if (d.deviceName == device?.deviceName) scope.launch { lock.withLock { closeStream() }; rescan() }
                    else rescan()
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED, ACTION_PERMISSION -> rescan()
            }
        }
    }

    override fun start() {
        if (running) return
        running = true
        if (!receiverRegistered) {
            val f = IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
                addAction(ACTION_PERMISSION)
            }
            app.registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }
        rescan()
        // Some phones do not broadcast attach events to running apps: poll as well.
        watchJob = scope.launch(Dispatchers.IO) {
            while (running) { delay(1000); if (connection == null) rescan() }
        }
    }

    override fun stop() {
        running = false
        watchJob?.cancel()
        if (receiverRegistered) { quietly { app.unregisterReceiver(receiver) }; receiverRegistered = false }
        scope.launch(Dispatchers.IO) { lock.withLock { closeStream(returnToStock = true) } }
        _state.value = SourceState.NoCamera
    }

    /** Called by the activity when Android opens it for a newly attached camera. */
    fun onUsbIntent(intent: Intent) {
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) rescan()
    }

    override fun setExposure(exposureMs: Int, gain: Int) {
        val us = (exposureMs * 1000).coerceIn(1000, P.MAX_EXPOSURE_US)
        if (us == exposureUs && gain == this.gain) return
        exposureUs = us; this.gain = gain
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                val c = connection ?: return@withLock
                command(c, P.exposure(us)); command(c, P.gain(gain))
                settle = 2
            }
        }
    }

    private fun rescan() {
        if (!running) return
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                if (connection != null) return@withLock
                val devices = usb.deviceList.values
                val ours = devices.firstOrNull { P.isOpenPole(it.vendorId, it.productId) }
                val stock = devices.firstOrNull { P.isStock(it.vendorId, it.productId) }
                val qhy = devices.firstOrNull { it.vendorId == P.STOCK_VID && it.productId == P.QHY_PID }
                when {
                    ours != null -> if (permitted(ours)) openStream(ours)
                    stock != null -> if (permitted(stock)) loadFirmware(stock)
                    qhy != null -> _state.value = SourceState.Failed("The PoleMaster is running QHY's firmware. Unplug it and plug it back in.")
                    _state.value is SourceState.Restarting -> Unit
                    else -> _state.value = SourceState.NoCamera
                }
            }
        }
    }

    private fun permitted(d: UsbDevice): Boolean {
        if (usb.hasPermission(d)) return true
        _state.value = SourceState.NeedsPermission
        // Ask once per device; Android shows its own dialog.
        if (permissionAsked != d.deviceName) {
            permissionAsked = d.deviceName
            val intent = Intent(ACTION_PERMISSION).setPackage(app.packageName)
            val pi = PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            usb.requestPermission(d, pi)
        }
        return false
    }

    private suspend fun loadFirmware(d: UsbDevice) {
        _state.value = SourceState.LoadingFirmware
        val c = usb.openDevice(d)
        if (c == null) { _state.value = SourceState.Failed("Couldn't open the PoleMaster."); return }
        try {
            val t0 = SystemClock.elapsedRealtime()
            check(loaderWrite(c, P.CPUCS, byteArrayOf(1))) { "the camera did not accept the firmware" }
            for (b in firmware) check(loaderWrite(c, b.address, b.data)) { "firmware write failed at ${b.address}" }
            // Releasing reset makes the camera drop off the bus, so this write may report an error.
            loaderWrite(c, P.CPUCS, byteArrayOf(0))
            Log.i(TAG, "firmware loaded in ${SystemClock.elapsedRealtime() - t0} ms")
            _state.value = SourceState.Restarting
        } catch (e: Exception) {
            Log.w(TAG, "firmware load failed", e)
            _state.value = SourceState.Failed("Loading the camera firmware failed. Unplug the PoleMaster and plug it back in.")
        } finally {
            c.close()
        }
        // Watch for the camera to come back as OpenPole.
        scope.launch(Dispatchers.IO) {
            repeat(40) {
                delay(250)
                if (connection != null || !running) return@launch
                if (usb.deviceList.values.any { P.isOpenPole(it.vendorId, it.productId) }) { rescan(); return@launch }
            }
            if (_state.value == SourceState.Restarting) {
                _state.value = SourceState.Failed("The camera didn't restart with the new firmware. Unplug it and plug it back in.")
            }
        }
    }

    private fun loaderWrite(c: UsbDeviceConnection, addr: Int, data: ByteArray): Boolean =
        c.controlTransfer(P.TYPE_VENDOR_OUT, P.REQ_FIRMWARE_LOAD, addr, 0, data, data.size, 1000) == data.size

    private fun command(c: UsbDeviceConnection, cmd: ByteArray): Boolean =
        c.controlTransfer(P.TYPE_VENDOR_OUT, P.REQ_COMMAND, 0, 0, cmd, cmd.size, 1000) == cmd.size

    private suspend fun openStream(d: UsbDevice) {
        _state.value = SourceState.Starting
        val c = usb.openDevice(d) ?: run { _state.value = SourceState.Failed("Couldn't open the PoleMaster."); return }
        val i = d.getInterface(0)
        if (!c.claimInterface(i, true)) { c.close(); _state.value = SourceState.Failed("Couldn't claim the PoleMaster."); return }
        val ep: UsbEndpoint = (0 until i.endpointCount).map { i.getEndpoint(it) }
            .firstOrNull { it.direction == UsbConstants.USB_DIR_IN && it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }
            ?: i.getEndpoint(0)
        try {
            check(command(c, P.init()))
            delay(500)
            check(command(c, P.exposure(exposureUs)))
            check(command(c, P.gain(gain)))
            check(command(c, P.startStream()))
        } catch (e: Exception) {
            c.releaseInterface(i); c.close()
            _state.value = SourceState.Failed("The PoleMaster didn't respond. Unplug it and plug it back in.")
            return
        }
        connection = c; iface = i; device = d
        val status = ByteArray(64)
        val highSpeed = c.controlTransfer(P.TYPE_VENDOR_IN, P.REQ_STATUS, 0, 0, status, 64, 1000) == 64 &&
            P.parseStatus(status).highSpeed
        val label = if (highSpeed) "PoleMaster" else "PoleMaster (USB 1.1: slow)"
        _state.value = SourceState.Streaming(0.0, 0, 0, label)
        streamThread = Thread({ streamLoop(c, ep, label) }, "polemaster-stream").also { it.start() }
    }

    private fun streamLoop(c: UsbDeviceConnection, ep: UsbEndpoint, label: String) {
        val readoutMs = 130L
        var lastFrame = SystemClock.elapsedRealtime()
        var fps = 0.0
        var seq = 0L
        val asm = FrameAssembler(packetSize = ep.maxPacketSize) { px ->
            val now = System.currentTimeMillis()
            val t = SystemClock.elapsedRealtime()
            val dt = (t - lastFrame).coerceAtLeast(1)
            lastFrame = t
            fps = if (fps == 0.0) 1000.0 / dt else fps * 0.7 + 0.3 * 1000.0 / dt
            if (settle > 0) { settle--; return@FrameAssembler }
            val exp = exposureUs
            _frames.tryEmit(Frame(P.WIDTH, P.HEIGHT, px, now - readoutMs - exp / 2000, exp, gain, seq++))
        }
        val requests = ArrayList<UsbRequest>()
        try {
            repeat(QUEUED) {
                val r = UsbRequest()
                if (!r.initialize(c, ep)) error("couldn't set up USB reads")
                val buf = ByteBuffer.allocateDirect(READ_SIZE)
                r.clientData = buf
                if (!r.queue(buf)) error("couldn't queue USB reads")
                requests.add(r)
            }
            val scratch = ByteArray(READ_SIZE)
            var lastReport = 0L
            while (connection === c) {
                val r = try { c.requestWait(2000) } catch (_: TimeoutException) { null } ?: continue
                val buf = r.clientData as ByteBuffer
                val n = buf.position()
                buf.flip(); buf.get(scratch, 0, n); buf.clear()
                asm.accept(scratch, n)
                if (connection === c) r.queue(buf)
                val now = SystemClock.elapsedRealtime()
                if (now - lastReport > 500) {
                    lastReport = now
                    _state.value = SourceState.Streaming(fps, asm.framesGood, asm.framesDropped, label)
                }
            }
        } catch (e: Exception) {
            if (connection === c) {
                Log.w(TAG, "stream stopped", e)
                _state.value = SourceState.Failed("Lost the camera's video stream. Check the cable.")
            }
        } finally {
            requests.forEach { r -> quietly { r.cancel(); r.close() } }
        }
    }

    private fun closeStream(returnToStock: Boolean = false) {
        val c = connection ?: return
        val i = iface
        connection = null
        streamThread?.join(3000)
        streamThread = null
        if (returnToStock) {
            // The loader's "hold CPU in reset" write: OpenPole answers by handing USB back to the chip.
            quietly { loaderWrite(c, P.CPUCS, byteArrayOf(1)) }
        }
        quietly { if (i != null) c.releaseInterface(i) }
        c.close()
        iface = null; device = null; permissionAsked = null
        _state.value = SourceState.NoCamera
    }

    private inline fun quietly(block: () -> Unit) {
        try { block() } catch (_: Exception) { }
    }

    private fun Intent.usbDevice(): UsbDevice? = getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)

    companion object {
        private const val TAG = "PoleMaster"
        const val FIRMWARE_ASSET = "openpole.hex"
        private const val ACTION_PERMISSION = "org.openpole.polefaster.USB_PERMISSION"
        private const val QUEUED = 100
        private const val READ_SIZE = 16 * 1024
    }
}
