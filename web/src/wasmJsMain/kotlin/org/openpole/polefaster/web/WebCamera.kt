package org.openpole.polefaster.web

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.await
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.khronos.webgl.Int8Array
import org.openpole.polefaster.core.camera.FrameStream
import org.openpole.polefaster.core.camera.PoleMasterControl
import org.openpole.polefaster.core.camera.UsbPort
import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.core.protocol.HexBlock
import org.openpole.polefaster.core.source.FrameSource
import org.openpole.polefaster.core.source.SourceState
import org.openpole.polefaster.core.protocol.PoleMasterProtocol as P
import kotlin.time.TimeSource

/**
 * The PoleMaster over WebUSB, the web app's counterpart of the Android
 * PoleMasterCamera. The steps are the same and come from the same shared code
 * ([PoleMasterControl], [FrameStream]); what differs is how the browser hands
 * out devices:
 *
 *  - A page may open only devices the user picked in Chrome's chooser, and the
 *    chooser opens only from a click ([connect]).
 *  - Loading the firmware turns the camera into a new device (OpenPole), which
 *    needs picking again. Right after the load the click may still count, so
 *    the second chooser is tried straight away; if the browser wants a fresh
 *    click, the card asks for one ([SourceState.NeedsPermission]).
 *  - The bulk reads run in a worker (web/site/usb-core.mjs) and arrive here in
 *    order. Control transfers go through the same worker, which owns the device.
 */
class WebCamera(
    private val scope: CoroutineScope,
    private val firmware: suspend () -> List<HexBlock>,
    private val note: (String) -> Unit = {},
) : FrameSource {
    private val _state = MutableStateFlow<SourceState>(SourceState.NoCamera)
    override val state: StateFlow<SourceState> = _state
    private val _frames = MutableSharedFlow<Frame>(replay = 0, extraBufferCapacity = 2, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val frames: SharedFlow<Frame> = _frames

    /** Whether this browser has WebUSB at all. */
    val supported: Boolean = usbSupported()

    private val lock = Mutex()
    private var running = false
    private var port: WebUsbPort? = null
    private var stream: FrameStream? = null
    /** Bumped on every open and close, so reads from an old stream are ignored. */
    private var generation = 0
    private var exposureUs = 1_000_000
    private var gain = 50

    init {
        if (supported) {
            usbLog { note("usb: $it") }
            usbWatch { kind, connected ->
                note("usb: $kind camera ${if (connected) "connected" else "disconnected"}")
                if (!running) return@usbWatch
                if (connected) rescan()
                else if (port?.kind == kind) scope.launch { lock.withLock { closeStream(SourceState.NoCamera) } }
            }
        }
    }

    override fun start() {
        if (running) return
        running = true
        if (!supported) { _state.value = SourceState.Failed(NO_WEBUSB); return }
        rescan()
    }

    override fun stop() {
        running = false
        scope.launch { lock.withLock { closeStream(SourceState.NoCamera) } }
    }

    /**
     * Opens Chrome's chooser for the camera. Call it straight from a click: the
     * browser opens the chooser only while the click still counts.
     */
    fun connect() {
        if (!supported) return
        running = true
        val again = _state.value == SourceState.NeedsPermission
        val picked = usbRequest(again)
        scope.launch {
            val kind = try { picked.await<JsString>().toString() } catch (e: Throwable) { note("usb: chooser failed: ${e.message}"); "" }
            note("usb: chooser gave '${kind}'")
            if (kind.isNotEmpty() && kind != "click") rescan()
        }
    }

    override fun setExposure(exposureMs: Int, gain: Int) {
        val us = (exposureMs * 1000).coerceIn(1000, P.MAX_EXPOSURE_US)
        if (us == exposureUs && gain == this.gain) return
        exposureUs = us; this.gain = gain
        scope.launch {
            lock.withLock {
                val p = port ?: return@withLock
                if (PoleMasterControl.setExposure(p, us, gain)) stream?.settingsChanged(us, gain)
            }
        }
    }

    private fun rescan() {
        if (!running || !supported || lock.isLocked) return
        scope.launch {
            lock.withLock {
                if (port != null || !running) return@withLock
                when (val kind = usbGranted().await<JsString>().toString()) {
                    "openpole" -> openStream()
                    "stock" -> loadFirmware()
                    "qhy" -> _state.value = SourceState.Failed(REPLUG)
                    else -> {
                        // Keep a message or a pending second pick on screen until something changes.
                        val st = _state.value
                        if (st !is SourceState.Failed && st != SourceState.NeedsPermission && st != SourceState.Restarting) {
                            _state.value = SourceState.NoCamera
                        }
                    }
                }
            }
        }
    }

    private suspend fun open(kind: String): WebUsbPort? = try {
        val info = usbOpen(kind).await<JsAny>()
        WebUsbPort(kind, intField(info, "vendorId"), intField(info, "productId"), intField(info, "packetSize"))
    } catch (e: Throwable) {
        note("usb: couldn't open the $kind camera: ${e.message}")
        null
    }

    private suspend fun loadFirmware() {
        _state.value = SourceState.LoadingFirmware
        val blocks = try { firmware() } catch (e: Throwable) {
            note("usb: no firmware: ${e.message}")
            _state.value = SourceState.Failed(NO_FIRMWARE)
            return
        }
        val p = open("stock") ?: run { _state.value = SourceState.Failed(CANT_OPEN); return }
        val t0 = TimeSource.Monotonic.markNow()
        try {
            // Never sends the loader request to anything but the bare chip: PoleMasterControl checks.
            PoleMasterControl.loadFirmware(p, blocks)
            note("usb: firmware loaded in ${t0.elapsedNow().inWholeMilliseconds} ms")
        } catch (e: Throwable) {
            note("usb: firmware load failed: ${e.message}")
            _state.value = SourceState.Failed(REPLUG)
            return
        } finally {
            try { usbClose().await<JsAny?>() } catch (_: Throwable) { }
        }
        _state.value = SourceState.Restarting
        // The camera comes back as a new device. Chrome's chooser lists it as soon as it appears,
        // so open it now, while the click that started this may still count.
        val kind = try { usbRequest(true).await<JsString>().toString() } catch (e: Throwable) { "" }
        note("usb: second chooser gave '$kind'")
        if (kind == "openpole") openStream()
        else if (running && port == null) _state.value = SourceState.NeedsPermission
    }

    private suspend fun openStream() {
        _state.value = SourceState.Starting
        val p = open("openpole") ?: run { _state.value = SourceState.Failed(CANT_OPEN); return }
        try {
            PoleMasterControl.startStream(p, exposureUs, gain)
        } catch (e: Throwable) {
            note("usb: start failed: ${e.message}")
            try { usbClose().await<JsAny?>() } catch (_: Throwable) { }
            _state.value = SourceState.Failed(REPLUG)
            return
        }
        val highSpeed = PoleMasterControl.readStatus(p)?.highSpeed == true
        val label = if (highSpeed) "PoleMaster" else "PoleMaster (slow USB)"
        val s = FrameStream(exposureUs, gain, p.packetSize, { dateNow().toLong() }) { _frames.tryEmit(it) }
        val gen = ++generation
        port = p; stream = s
        _state.value = SourceState.Streaming(0.0, 0, 0, label)
        val scratch = ByteArray(READ_SIZE)
        var lastReport = TimeSource.Monotonic.markNow()
        try {
            usbStream(QUEUED, READ_SIZE, { view, n ->
                if (gen == generation) {
                    val len = minOf(n, scratch.size)
                    copyView(view, len, scratch)
                    s.accept(scratch, len)
                    if (lastReport.elapsedNow().inWholeMilliseconds > 500) {
                        lastReport = TimeSource.Monotonic.markNow()
                        _state.value = SourceState.Streaming(s.fps, s.framesGood, s.framesDropped, label)
                    }
                }
            }, { message ->
                if (gen == generation) {
                    note("usb: stream stopped: $message")
                    scope.launch { lock.withLock { if (gen == generation) closeStream(SourceState.Failed(LOST)) } }
                }
            }).await<JsAny?>()
        } catch (e: Throwable) {
            note("usb: couldn't start reading: ${e.message}")
            closeStream(SourceState.Failed(REPLUG))
        }
    }

    /** Closes the camera (nothing is sent to it: OpenPole keeps running) and shows [then]. */
    private suspend fun closeStream(then: SourceState) {
        generation++
        val had = port != null
        port = null; stream = null
        if (had) try { usbClose().await<JsAny?>() } catch (_: Throwable) { }
        _state.value = then
    }

    private companion object {
        const val QUEUED = 100
        const val READ_SIZE = 16 * 1024
        const val REPLUG = "Unplug the PoleMaster, wait a minute, and plug it back in. Then connect it again."
        const val CANT_OPEN = "The browser couldn't open the camera. On Linux and Windows the computer needs a one-time setup first; otherwise unplug the PoleMaster, wait a minute, and plug it back in."
        const val LOST = "Connection lost. Check the cable, then connect again."
        const val NO_FIRMWARE = "This copy of PoleFaster is missing the camera's firmware. Reload the page while online."
        const val NO_WEBUSB = "This browser can't use USB cameras. Open PoleFaster in Chrome or Edge on a computer, or use the Android app."
    }
}

/** A camera open in the USB worker. Control transfers go there and back. */
private class WebUsbPort(val kind: String, override val vendorId: Int, override val productId: Int, val packetSize: Int) : UsbPort {
    override suspend fun controlOut(request: Int, value: Int, index: Int, data: ByteArray): Boolean =
        try { usbControlOut(request, value, index, data.toJs()).await<JsBoolean>().toBoolean() } catch (_: Throwable) { false }

    override suspend fun controlIn(request: Int, value: Int, index: Int, length: Int): ByteArray? =
        try { usbControlIn(request, value, index, length).await<JsAny?>()?.let(::viewBytes)?.takeIf { it.size >= length } } catch (_: Throwable) { null }
}

internal fun ByteArray.toJs(): Int8Array {
    val a = Int8Array(size)
    for (i in indices) setInt8(a, i, this[i])
    return a
}

@JsFun("(a, i, v) => { a[i] = v; }")
private external fun setInt8(a: Int8Array, i: Int, v: Byte)
