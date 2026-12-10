package org.openpole.polefaster

import android.os.SystemClock

import android.app.Application
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openpole.polefaster.core.align.AlignmentEngine
import org.openpole.polefaster.core.align.AutoExposure
import org.openpole.polefaster.core.align.Circle
import org.openpole.polefaster.core.align.EngineConfig
import org.openpole.polefaster.core.align.Guidance
import org.openpole.polefaster.core.align.GuidanceMath
import org.openpole.polefaster.core.align.ManualTemplate
import org.openpole.polefaster.core.align.Phase
import org.openpole.polefaster.core.align.Snapshot
import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.core.session.SessionFile
import org.openpole.polefaster.core.sky.Astro
import org.openpole.polefaster.core.sky.Catalog
import org.openpole.polefaster.core.sky.bundled
import org.openpole.polefaster.ui.FrameImage
import org.openpole.polefaster.sources.SimulatedSource
import org.openpole.polefaster.usb.FrameSource
import org.openpole.polefaster.usb.PoleMasterCamera
import org.openpole.polefaster.usb.SourceState
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.max

enum class SourceKind { CAMERA, SIMULATOR }

enum class ManualStage { TAP_STAR, MATCH_CHART, ADJUST }

class ChartDot(val x: Float, val y: Float, val mag: Float, val name: String?)

/** The by-hand fallback: three taps for the axis, then a star chart lined up on the image. */
data class ManualUi(
    val stage: ManualStage,
    val taps: List<DoubleArray>,
    val axis: DoubleArray?,
    val chart: List<ChartDot>,
    val poleX: Double,
    val poleY: Double,
    val guidance: Guidance?,
)

data class UiState(
    val kind: SourceKind = SourceKind.CAMERA,
    val source: SourceState = SourceState.NoCamera,
    val snapshot: Snapshot? = null,
    val image: ImageBitmap? = null,
    val imageWidth: Int = Frame.POLEMASTER_WIDTH,
    val imageHeight: Int = Frame.POLEMASTER_HEIGHT,
    val exposureMs: Int = 1000,
    val gain: Int = 50,
    val settings: AppSettings = AppSettings(),
    val place: Place? = null,
    val gpsFix: Boolean = false,
    val manual: ManualUi? = null,
    val showGuide: Boolean = false,
    val showSettings: Boolean = false,
    val showTesting: Boolean = false,
    /** Seconds the sky has gone unsolved, for suggesting the manual mode. */
    val unsolvedSeconds: Int = 0,
    val savedSession: File? = null,
    val locationStatus: LocationStatus = LocationStatus.OK,
    /** Waiting for a location has gone on long enough to offer typing it in. */
    val locationSlow: Boolean = false,
)

/** Why there may be no location: not allowed, or switched off for the device. */
enum class LocationStatus { OK, NOT_ALLOWED, OFF }

/** A fix older than this may be from somewhere else. */
private const val LOCATION_MAX_AGE_MS = 10 * 60_000L
/** How long to wait for a fix before offering to type the location in. */
/** A change in the gap counts as better or worse past this much, or this share of it, whichever is more. */
private const val CUE_NOISE_ARCMIN = 0.1
private const val CUE_NOISE_FRACTION = 0.03
private const val LOCATION_SLOW_MS = 10_000L
private const val AE_START_MS = 1000
private const val AE_START_GAIN = 50

@OptIn(ExperimentalCoroutinesApi::class)
class AlignViewModel(app: Application) : AndroidViewModel(app) {
    private val store = SettingsStore(app)
    private val location = LocationHelper(app)
    val feedback = Feedback(app)
    private val _ui = MutableStateFlow(UiState(settings = store.load()).let { it.copy(showGuide = !it.settings.guideSeen, place = it.settings.place(null)) })
    val ui: StateFlow<UiState> = _ui

    private val catalog: Catalog by lazy { Catalog.bundled() }
    private var engine: AlignmentEngine? = null
    private val worker = Dispatchers.Default.limitedParallelism(1)
    private val camera = PoleMasterCamera(app, viewModelScope)
    private var source: FrameSource = camera
    private var collectJob: Job? = null
    private var stateJob: Job? = null
    private val ae = AutoExposure()
    private var started = false
    private var gps: Place? = null
    /** Time of the last solved frame (or of the first frame), for the "can't solve" hint. */
    private var sinceMs = 0L
    private var template: ManualTemplate? = null
    private val recent = ArrayDeque<Frame>()
    private val log = StringBuilder()
    private var lastPhase: Phase? = null

    init {
        refreshLocation()
        viewModelScope.launch(worker) {
            val e = AlignmentEngine(catalog, engineConfig(_ui.value))
            engine = e
            e.prepare(System.currentTimeMillis())
        }
        attach(camera)
        viewModelScope.launch { feedbackLoop() }
        viewModelScope.launch {
            while (true) {
                delay(1000)
                if (started && gps == null) refreshLocation()
                val slow = started && gps == null && locationJob?.isActive == true &&
                    SystemClock.elapsedRealtime() - waitStartMs > LOCATION_SLOW_MS
                if (slow != _ui.value.locationSlow) _ui.update { it.copy(locationSlow = slow) }
            }
        }
    }

    /** Where the sky is: the simulated sky's own place, or the user's. */
    private fun skyPlace(s: UiState): Place? = simulator?.place ?: s.place

    private fun engineConfig(s: UiState) = EngineConfig(
        thresholdArcmin = s.settings.thresholdArcmin,
        latDeg = skyPlace(s)?.lat, lonDeg = skyPlace(s)?.lon,
        savedAxis = if (s.kind == SourceKind.CAMERA) s.settings.savedAxis else null,
    )

    private var gpsTimeMs = 0L
    private var locationJob: Job? = null
    private var waitStartMs = 0L

    /**
     * While the app is open without a fix, listens for one (and stops once it comes). A fix older
     * than [LOCATION_MAX_AGE_MS] is dropped first, so a position from somewhere else is never used.
     * Called on start, after a permission answer, and every couple of seconds while waiting, so
     * switching location on is noticed.
     */
    fun refreshLocation() {
        if (gps != null && SystemClock.elapsedRealtime() - gpsTimeMs > LOCATION_MAX_AGE_MS) setGps(null)
        val status = when {
            !location.hasPermission() -> LocationStatus.NOT_ALLOWED
            !location.enabled() -> LocationStatus.OFF
            else -> LocationStatus.OK
        }
        if (status != _ui.value.locationStatus) _ui.update { it.copy(locationStatus = status) }
        if (gps != null || !started || status != LocationStatus.OK || locationJob?.isActive == true) return
        waitStartMs = SystemClock.elapsedRealtime()
        locationJob = viewModelScope.launch {
            location.fixes(::note).firstOrNull()?.let { setGps(it) }
        }
    }

    private fun note(line: String) = synchronized(log) { log.append("${System.currentTimeMillis()} $line\n") }

    private fun setGps(p: Place?) {
        gps = p
        gpsTimeMs = SystemClock.elapsedRealtime()
        updateSettings { it }
        _ui.update { it.copy(gpsFix = p != null) }
    }

    fun hasLocationPermission() = location.hasPermission()

    // ---- Lifecycle and sources ----

    fun onStart() { started = true; source.start(); refreshLocation() }

    // Leaving the app stops listening for a location; coming back starts again if there is none.
    fun onStop() { started = false; source.stop(); locationJob?.cancel() }

    /** A PoleMaster plugged in: to the camera, from the simulated sky too. */
    fun onUsbIntent(intent: android.content.Intent) {
        if (_ui.value.kind != SourceKind.CAMERA) useCamera()
        camera.onUsbIntent(intent)
    }

    fun useCamera() = switchTo(camera, SourceKind.CAMERA)

    fun useSimulator() = switchTo(SimulatedSource(catalog, { _ui.value.place }, viewModelScope), SourceKind.SIMULATOR)


    val simulator: SimulatedSource? get() = source as? SimulatedSource

    private fun switchTo(s: FrameSource, kind: SourceKind) {
        source.stop()
        source = s
        _ui.update { it.copy(kind = kind, snapshot = null, image = null, manual = null, savedSession = null) }
        template = null
        sinceMs = 0L
        viewModelScope.launch(worker) {
            engine?.updateConfig(engineConfig(_ui.value))
            engine?.restart()
        }
        attach(s)
        if (started) s.start()
    }

    private fun attach(s: FrameSource) {
        collectJob?.cancel(); stateJob?.cancel()
        stateJob = viewModelScope.launch {
            s.state.collect { st ->
                _ui.update { it.copy(source = st) }
                // Each reconnect starts from a short exposure, so the first image comes quickly
                // instead of after the long exposure a dark scene had ramped up to.
                if (st !is SourceState.Streaming && _ui.value.settings.autoExposure && (ae.exposureMs != AE_START_MS || ae.gain != AE_START_GAIN)) {
                    ae.exposureMs = AE_START_MS; ae.gain = AE_START_GAIN
                    s.setExposure(AE_START_MS, AE_START_GAIN)
                }
            }
        }
        collectJob = viewModelScope.launch(worker) {
            // Drop frames while busy so the live view never falls behind.
            s.frames.buffer(1, BufferOverflow.DROP_OLDEST).collect { process(it, s) }
        }
        val st = _ui.value.settings
        if (st.autoExposure) s.setExposure(ae.exposureMs, ae.gain) else s.setExposure(st.exposureMs, st.gain)
    }

    // ---- Frame processing ----

    private fun process(frame: Frame, s: FrameSource) {
        val e = engine ?: return
        val snap = e.process(frame)
        val st = _ui.value
        if (st.settings.autoExposure) {
            if (ae.update(snap.detection, frame.exposureUs, frame.gain, snap.solution != null)) s.setExposure(ae.exposureMs, ae.gain)
        }
        // Remember a newly measured axis for this camera and mount.
        val axis = e.axis
        if (st.kind == SourceKind.CAMERA && axis != null && !snap.usingSavedAxis && axis != st.settings.savedAxis && snap.phase != Phase.AXIS) {
            updateSettings { it.copy(savedAxis = axis) }
        }
        record(frame, snap)
        val manual = st.manual?.let { manualStep(it, snap, frame) }
        val image = render(frame, snap, st.settings.redNight)
        if (sinceMs == 0L || snap.solution != null) sinceMs = frame.timeMs
        val unsolved = ((frame.timeMs - sinceMs) / 1000).toInt()
        _ui.update {
            it.copy(
                snapshot = snap, image = image, imageWidth = frame.width, imageHeight = frame.height,
                exposureMs = frame.exposureUs / 1000, gain = frame.gain, manual = manual,
                unsolvedSeconds = unsolved,
            )
        }
        if (snap.phase == Phase.DONE && lastPhase != Phase.DONE) viewModelScope.launch(Dispatchers.Default) { feedback.arrived() }
        // Each measured axis goes into the session log, so measurements can be compared.
        if (snap.phase == Phase.ADJUST && lastPhase == Phase.AXIS) {
            engine?.axis?.let { a -> note("axis: measured at ${"%.2f".format(a.x)}, ${"%.2f".format(a.y)} px after turning ${"%.1f".format(snap.rotationDeg)}°") }
        }
        lastPhase = snap.phase
    }

    private val frameImage = FrameImage()

    private fun render(f: Frame, s: Snapshot, red: Boolean): ImageBitmap = frameImage.render(f, s.detection, red)

    private fun record(f: Frame, s: Snapshot) {
        recent.addLast(f)
        while (recent.size > 20) recent.removeFirst()
        val g = s.guidance
        synchronized(log) {
            log.append("${f.timeMs} seq=${f.seq} exp=${f.exposureUs} gain=${f.gain} phase=${s.phase} stars=${s.detection.stars.size} ")
                .append("bg=${"%.1f".format(s.detection.background)} matches=${s.solution?.matches?.size ?: 0} ")
                .append("rms=${s.solution?.rmsPx?.let { "%.2f".format(it) } ?: "-"} solveMs=${s.solveMs} ")
                .append("error=${g?.totalArcmin?.let { "%.2f".format(it) } ?: "-"} alt=${g?.altArcmin?.let { "%.2f".format(it) } ?: "-"} az=${g?.azArcmin?.let { "%.2f".format(it) } ?: "-"} ")
                .append("problem=${s.problem ?: "-"}\n")
            if (log.length > 400_000) log.delete(0, 100_000)
        }
    }

    /** Writes the recent frames and the log to a session file for sharing. */
    fun saveSession() {
        viewModelScope.launch(worker) {
            val dir = File(getApplication<Application>().getExternalFilesDir(null), "sessions").also { it.mkdirs() }
            val name = "polefaster-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".pfs"
            val file = File(dir, name)
            val st = _ui.value
            SessionFile.Writer(file.outputStream()).use { w ->
                w.log(System.currentTimeMillis(), "PoleFaster ${BuildConfig.VERSION_NAME}, source ${st.kind}, place ${st.place}, settings ${st.settings.copy(savedAxis = null)}, axis ${engine?.axis}")
                w.log(System.currentTimeMillis(), synchronized(log) { log.toString() })
                recent.forEach { w.frame(it) }
            }
            _ui.update { it.copy(savedSession = file) }
        }
    }

    fun clearSavedSession() = _ui.update { it.copy(savedSession = null) }

    // ---- Flow controls ----

    fun remeasureAxis() { viewModelScope.launch(worker) { engine?.remeasureAxis() }; updateSettings { it.copy(savedAxis = null) } }
    fun restart() {
        // In the simulator, a fresh mount that is far out again.
        if (simulator != null) { useSimulator(); return }
        viewModelScope.launch(worker) { engine?.restart(); _ui.update { it.copy(manual = null) } }
    }

    // ---- Manual fallback ----

    fun startManual() {
        val st = _ui.value
        val t = System.currentTimeMillis()
        val north = st.snapshot?.north ?: ((skyPlace(st)?.lat ?: 1.0) >= 0)
        val pole = Astro.cip(t).let { if (north) it else -it }
        val sol = st.snapshot?.solution
        template = ManualTemplate(catalog.forDate(t, north), pole, st.imageWidth, st.imageHeight, sol?.scaleArcsec ?: 30.0, sol?.wcs?.parity ?: 1)
        _ui.update { it.copy(manual = ManualUi(ManualStage.TAP_STAR, emptyList(), null, chartDots(), template!!.poleX, template!!.poleY, null)) }
    }

    fun stopManual() { template = null; _ui.update { it.copy(manual = null) } }

    /** A tap on the image while in manual mode, in image pixels. */
    fun manualTap(x: Double, y: Double) {
        val m = _ui.value.manual ?: return
        if (m.stage != ManualStage.TAP_STAR) return
        // Snap to the nearest detected star.
        val star = _ui.value.snapshot?.detection?.stars?.minByOrNull { hypot(it.x - x, it.y - y) }
            ?.takeIf { hypot(it.x - x, it.y - y) < 40 }
        val p = star?.let { doubleArrayOf(it.x, it.y) } ?: doubleArrayOf(x, y)
        val taps = m.taps + listOf(p)
        if (taps.size < 3) { _ui.update { it.copy(manual = m.copy(taps = taps)) }; return }
        val center = Circle.through(taps[0], taps[1], taps[2])
        if (center == null) { _ui.update { it.copy(manual = m.copy(taps = emptyList())) }; return }
        _ui.update { it.copy(manual = m.copy(taps = taps, axis = center, stage = ManualStage.MATCH_CHART)) }
    }

    fun manualUndoTaps() { _ui.value.manual?.let { m -> _ui.update { it.copy(manual = m.copy(taps = emptyList(), axis = null, stage = ManualStage.TAP_STAR)) } } }

    /** Drag or turn the chart (pixels and radians, from gestures). */
    fun moveChart(dx: Double, dy: Double, rotate: Double) {
        val t = template ?: return
        t.poleX += dx; t.poleY += dy; t.rotation += rotate
        _ui.value.manual?.let { m -> _ui.update { it.copy(manual = m.copy(chart = chartDots(), poleX = t.poleX, poleY = t.poleY)) } }
    }

    fun chartMatched() { _ui.value.manual?.let { m -> _ui.update { it.copy(manual = m.copy(stage = ManualStage.ADJUST)) } } }

    private fun chartDots(): List<ChartDot> {
        val t = template ?: return emptyList()
        return t.chart.map { c -> val p = t.toPixel(c); ChartDot(p[0].toFloat(), p[1].toFloat(), c.mag, c.name) }
    }

    private fun manualStep(m: ManualUi, snap: Snapshot, frame: Frame): ManualUi {
        val t = template ?: return m
        if (m.stage == ManualStage.ADJUST) t.follow(snap.detection.stars)
        val axis = m.axis
        val st = _ui.value
        val guidance = if (m.stage == ManualStage.ADJUST && axis != null) {
            val zen = skyPlace(st)?.let { GuidanceMath.zenithGcrs(frame.timeMs, it.lat, it.lon) }
            GuidanceMath.compute(t.toWcs(), axis[0], axis[1], t.pole, zen)
        } else null
        return m.copy(chart = chartDots(), poleX = t.poleX, poleY = t.poleY, guidance = guidance)
    }

    // ---- Settings ----

    fun updateSettings(block: (AppSettings) -> AppSettings) {
        val s = block(_ui.value.settings)
        store.save(s)
        _ui.update { it.copy(settings = s, place = s.place(gps)) }
        val cfg = engineConfig(_ui.value)
        viewModelScope.launch(worker) { engine?.updateConfig(cfg) }
        if (!s.autoExposure) source.setExposure(s.exposureMs, s.gain)
    }

    fun showGuide(show: Boolean) {
        _ui.update { it.copy(showGuide = show) }
        if (!show && !_ui.value.settings.guideSeen) updateSettings { it.copy(guideSeen = true) }
    }

    fun showSettings(show: Boolean) = _ui.update { it.copy(showSettings = show) }

    fun showTesting(show: Boolean) = _ui.update { it.copy(showTesting = show) }

    // ---- Haptics ----

    /**
     * After each frame while adjusting: did the gap shrink or grow since the last cue? Changes
     * smaller than the noise wait and add up, so a slow turn still counts once it is clear.
     */
    private suspend fun feedbackLoop() {
        var last: Double? = null
        _ui.map { st ->
            val s = st.snapshot
            val g = st.manual?.guidance ?: s?.guidance
            val active = g?.altArcmin != null && (st.manual?.stage == ManualStage.ADJUST || s?.phase == Phase.ADJUST)
            if (active) g!!.totalArcmin else null
        }.distinctUntilChanged().collect { err ->
            val prev = last
            if (err == null || prev == null) { last = err; return@collect }
            val noise = max(CUE_NOISE_ARCMIN, err * CUE_NOISE_FRACTION)
            when {
                prev - err > noise -> { last = err; withContext(Dispatchers.Default) { feedback.better() } }
                err - prev > noise -> { last = err; withContext(Dispatchers.Default) { feedback.worse() } }
            }
        }
    }

    override fun onCleared() { source.stop() }
}
