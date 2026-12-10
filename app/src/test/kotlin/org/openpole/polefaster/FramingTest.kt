package org.openpole.polefaster

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openpole.polefaster.core.align.AlignmentEngine
import org.openpole.polefaster.core.align.EngineConfig
import org.openpole.polefaster.core.align.Phase
import org.openpole.polefaster.core.align.Snapshot
import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.core.sim.SimConfig
import org.openpole.polefaster.core.sim.SkySimulator
import org.openpole.polefaster.core.sky.Catalog
import org.openpole.polefaster.core.sky.bundled
import org.openpole.polefaster.ui.AlignScreen
import org.openpole.polefaster.ui.BarActions
import org.openpole.polefaster.ui.FrameImage
import org.openpole.polefaster.ui.PoleFasterTheme
import org.openpole.polefaster.ui.StepActions
import org.openpole.polefaster.core.source.SourceState
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.RobolectricTestRunner

/** Renders the view as the mount moves, in one live screen, to see how the framing follows. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class FramingTest {
    @get:Rule val rule = createComposeRule()
    private val noop = StepActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> })
    private val bar = BarActions({}, {}, {})

    private fun state(s: Snapshot, f: Frame, place: Place) = UiState(
        kind = SourceKind.SIMULATOR,
        source = SourceState.Streaming(7.7, 120, 0, "Simulator"),
        snapshot = s, image = FrameImage().render(f, s.detection, true),
        settings = AppSettings(redNight = true, guideSeen = true), place = place, gpsFix = true,
    )

    @Test
    fun southSimulator() {
        val lat = -33.9; val lon = 151.2
        val cat = Catalog.bundled()
        val c = SimConfig(latDeg = lat, lonDeg = lon)
        val sim = SkySimulator(cat, c)
        val engine = AlignmentEngine(cat, EngineConfig(latDeg = lat, lonDeg = lon))
        val place = Place(lat, lon, true)
        var t = 1796360400000L
        var shown by mutableStateOf<UiState?>(null)
        rule.setContent { PoleFasterTheme(true) { shown?.let { AlignScreen(it, noop, { _, _ -> }, { _, _, _ -> }, bar) } } }
        fun show(name: String, s: Snapshot, f: Frame) {
            shown = state(s, f, place)
            rule.waitForIdle()
            rule.onRoot().captureRoboImage("build/screenshots/$name.png")
        }
        var rotated = 0; var axisShot = false; var moves = 0
        for (i in 0 until 90) {
            val f = sim.render(t, 1_000_000); t += 1500
            val s = engine.process(f)
            when (s.phase) {
                Phase.AXIS -> if (s.solution != null) {
                    if (rotated == 1 && !axisShot) { show("f1-axis-sim-south", s, f); axisShot = true }
                    if (rotated < 2) { sim.rotateRa(30.0); rotated++ }
                }
                Phase.ADJUST -> {
                    val g = s.guidance
                    if (g != null && s.guidanceSteady && g.altArcmin != null) {
                        show("f2-adjust-${moves.toString().padStart(2, '0')}", s, f)
                        // Small turns of the bolts, as by hand.
                        val k = if (moves < 12) 0.3 else 1.0
                        sim.adjust(g.altArcmin!! * k, g.azArcmin!! * k); moves++
                    }
                }
                Phase.DONE -> { show("f3-done-sim", s, f); return }
                else -> Unit
            }
        }
    }

    @Test
    fun boltTurnInRealTime() {
        // Each bolt turned in turn, with pauses: frames every second, drawn every 250 ms.
        val lat = -33.9; val lon = 151.2
        val cat = Catalog.bundled()
        val sim = SkySimulator(cat, SimConfig(latDeg = lat, lonDeg = lon))
        val engine = AlignmentEngine(cat, EngineConfig(latDeg = lat, lonDeg = lon))
        val place = Place(lat, lon, true)
        var t = 1796360400000L
        var last: Snapshot? = null
        var rotated = 0
        for (i in 0 until 60) {
            val s = engine.process(sim.render(t, 1_000_000)); t += 1500; last = s
            if (s.phase == Phase.AXIS && s.solution != null && rotated < 2) { sim.rotateRa(30.0); rotated++ }
            if (s.phase == Phase.ADJUST && s.guidanceSteady) break
        }
        val first = sim.render(t, 1_000_000); t += 1000
        last = engine.process(first)
        var shown by mutableStateOf(state(last!!, first, place))
        rule.setContent { PoleFasterTheme(true) { AlignScreen(shown, noop, { _, _ -> }, { _, _, _ -> }, bar) } }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        var n = 0
        // One bolt at a time, as by hand: altitude all the way, a pause, then azimuth.
        val alt0 = last!!.guidance!!.altArcmin!!; val az0 = last!!.guidance!!.azArcmin!!
        fun second(alt: Double = 0.0, az: Double = 0.0) {
            if (alt != 0.0 || az != 0.0) sim.adjust(alt, az)
            val f = sim.render(t, 1_000_000); t += 1000
            val s = engine.process(f); last = s
            shown = state(s, f, place)
            repeat(4) {
                rule.mainClock.advanceTimeBy(250)
                rule.onRoot().captureRoboImage("build/screenshots/anim/${(n++).toString().padStart(3, '0')}.png")
            }
        }
        repeat(3) { second() }
        repeat(8) { second(alt = alt0 / 8) }
        repeat(6) { second() }
        repeat(8) { second(az = az0 / 8) }
        repeat(5) { second() }
    }
}
