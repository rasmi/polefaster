package org.openpole.polefaster.sources

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.openpole.polefaster.Place
import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.core.sim.SimConfig
import org.openpole.polefaster.core.sim.SkySimulator
import org.openpole.polefaster.core.sky.Catalog
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import org.openpole.polefaster.core.source.FrameSource
import org.openpole.polefaster.core.source.SourceState

/**
 * A PoleMaster on a badly aligned mount, simulated from the real catalog,
 * so the whole flow can be tried indoors. The mount's RA axis and bolts
 * are turned with on-screen controls. It shows tonight's sky where you are,
 * so it waits for a location before the first frame.
 */
class SimulatedSource(private val catalog: Catalog, private val where: () -> Place?, private val scope: CoroutineScope) : FrameSource {
    /** The simulated mount, once there is a location. */
    @Volatile var sim: SkySimulator? = null
        private set
    /** Where the simulated sky is. */
    @Volatile var place: Place? = null
        private set
    private val _state = MutableStateFlow<SourceState>(SourceState.Starting)
    override val state: StateFlow<SourceState> = _state
    private val _frames = MutableSharedFlow<Frame>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val frames: SharedFlow<Frame> = _frames
    @Volatile private var exposureMs = 1000
    @Volatile private var gain = 50
    private var job: Job? = null
    private var count = 0L

    override fun start() {
        if (job != null) return
        job = scope.launch(Dispatchers.Default) {
            val model = sim ?: run {
                var p = where()
                while (p == null) { delay(500); p = where() }
                place = p
                SkySimulator(
                    catalog,
                    SimConfig(latDeg = p.lat, lonDeg = p.lon, altErrorArcmin = 75.0, azErrorArcmin = -110.0, seed = (nowMs() % 1000).toInt()),
                ).also { sim = it }
            }
            var last = nowMs()
            while (isActive) {
                val e = exposureMs
                delay(e.toLong() + 130)
                val now = nowMs()
                val f = model.render(now - 130 - e / 2, e * 1000, gain)
                _frames.emit(f)
                count++
                _state.value = SourceState.Streaming(1000.0 / (now - last).coerceAtLeast(1), count, 0, "Simulated sky")
                last = now
            }
        }
    }

    override fun stop() { job?.cancel(); job = null; _state.value = SourceState.NoCamera }

    override fun setExposure(exposureMs: Int, gain: Int) { this.exposureMs = exposureMs; this.gain = gain }
}

private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()
