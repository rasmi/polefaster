package org.openpole.polefaster

import androidx.compose.runtime.Composable
import com.github.takahirom.roborazzi.captureRoboImage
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
import org.openpole.polefaster.ui.GuideScreen
import org.openpole.polefaster.ui.PoleFasterTheme
import org.openpole.polefaster.ui.SettingsActions
import org.openpole.polefaster.ui.SettingsSheet
import org.openpole.polefaster.ui.StepActions
import org.openpole.polefaster.ui.TestingActions
import org.openpole.polefaster.ui.TestingSheet
import org.openpole.polefaster.core.source.SourceState
import org.openpole.polefaster.SourceKind
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.RobolectricTestRunner

/**
 * Renders the main screens from real engine output on a simulated sky, as
 * PNGs in app/build/screenshots, so the UI can be reviewed without a phone.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreensTest {
    private val noop = StepActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> })
    private val start = 1796360400000L

    private fun session(lat: Double = 52.0, lon: Double = 5.0, located: Boolean = true): List<Pair<Snapshot, Frame>> {
        val cat = Catalog.bundled()
        val c = SimConfig(latDeg = lat, lonDeg = lon)
        val sim = SkySimulator(cat, c)
        val engine = AlignmentEngine(cat, if (located) EngineConfig(latDeg = c.latDeg, lonDeg = c.lonDeg) else EngineConfig())
        val out = ArrayList<Pair<Snapshot, Frame>>()
        var t = start; var rotated = 0
        for (i in 0 until 40) {
            val f = sim.render(t, 1_000_000)
            val s = engine.process(f)
            out.add(s to f)
            when (s.phase) {
                Phase.AXIS -> if (rotated < 2 && s.solution != null) { sim.rotateRa(30.0); rotated++ }
                Phase.ADJUST -> s.guidance?.takeIf { s.guidanceSteady && it.totalArcmin > 1.2 }?.let { g -> g.altArcmin?.let { sim.adjust(it * 0.75, g.azArcmin!! * 0.75) } }
                Phase.DONE -> return out
                else -> Unit
            }
            t += 1500
        }
        return out
    }

    private fun state(s: Snapshot, f: Frame, red: Boolean = true, place: Place? = Place(52.0, 5.0, true)) = UiState(
        source = SourceState.Streaming(7.7, 120, 0, "PoleMaster"),
        snapshot = s, image = FrameImage().render(f, s.detection, red),
        settings = AppSettings(redNight = red, guideSeen = true), place = place, gpsFix = true,
    )

    private fun shot(name: String, content: @Composable () -> Unit) =
        captureRoboImage("build/screenshots/$name.png") { content() }

    @Test
    fun screens() {
        val run = session()
        val searching = run.first()
        val axis = run.first { it.first.phase == Phase.AXIS }
        val adjust = run.first { it.first.phase == Phase.ADJUST && it.first.guidanceSteady }
        val close = run.last { it.first.phase == Phase.ADJUST }
        val done = run.last()
        shot("1-plug-in") { PoleFasterTheme(true) { AlignScreen(UiState(settings = AppSettings(guideSeen = true)), noop, { _, _ -> }, { _, _, _ -> }, bar) } }
        shot("2-axis") { PoleFasterTheme(true) { AlignScreen(state(axis.first, axis.second), noop, { _, _ -> }, { _, _, _ -> }, bar) } }
        shot("3-adjust") { PoleFasterTheme(true) { AlignScreen(state(adjust.first, adjust.second), noop, { _, _ -> }, { _, _, _ -> }, bar) } }
        shot("4-adjust-close") { PoleFasterTheme(true) { AlignScreen(state(close.first, close.second), noop, { _, _ -> }, { _, _, _ -> }, bar) } }
        shot("5-done") { PoleFasterTheme(true) { AlignScreen(state(done.first, done.second), noop, { _, _ -> }, { _, _, _ -> }, bar) } }
        shot("6-adjust-plain") { PoleFasterTheme(false) { AlignScreen(state(adjust.first, adjust.second, red = false), noop, { _, _ -> }, { _, _, _ -> }, bar) } }
        shot("3b-adjust-held") { PoleFasterTheme(true) { org.openpole.polefaster.ui.LiveView(state(adjust.first, adjust.second).copy(exposureMs = 1000, gain = 50), org.openpole.polefaster.ui.ViewTransform(), { _, _ -> }, { _, _, _ -> }, detailsShown = true) } }
        shot("7-guide") { PoleFasterTheme(true) { GuideScreen(BuildConfig.VERSION_NAME, {}) } }
        shot("10-settings") { PoleFasterTheme(true) { settings(state(adjust.first, adjust.second)) } }
        shot("11-testing") { PoleFasterTheme(true) { TestingSheet(state(adjust.first, adjust.second), TestingActions({}, {}, {}, {})) } }
        state(adjust.first, adjust.second, place = Place(-33.87, 151.21, false)).let { st ->
            val typed = st.copy(settings = st.settings.copy(manualLat = -33.87, manualLon = 151.21))
            shot("10b-settings-typed") { PoleFasterTheme(true) { settings(typed) } }
        }
        shot("8-searching") { PoleFasterTheme(true) { AlignScreen(state(searching.first, searching.second).copy(snapshot = null), noop, { _, _ -> }, { _, _, _ -> }, bar) } }
    }

    @Test
    fun south() {
        // Sydney: the view turns so the zenith is up and "Right" points right here too.
        val run = session(-33.9, 151.2)
        val adjust = run.first { it.first.phase == Phase.ADJUST && it.first.guidanceSteady }
        val sydney = Place(-33.9, 151.2, true)
        val axis = run.first { it.first.phase == Phase.AXIS && it.first.solution != null }
        shot("2b-axis-south") { PoleFasterTheme(true) { AlignScreen(state(axis.first, axis.second, place = sydney), noop, { _, _ -> }, { _, _, _ -> }, bar) } }
        shot("3c-adjust-south") { PoleFasterTheme(true) { AlignScreen(state(adjust.first, adjust.second, place = sydney), noop, { _, _ -> }, { _, _, _ -> }, bar) } }
    }

    @Test
    fun noLocation() {
        // Without a location the bolt step waits, and so does the simulator.
        val run = session(located = false)
        val adjust = run.first { it.first.phase == Phase.ADJUST && it.first.guidanceSteady }
        shot("3d-adjust-no-location") { PoleFasterTheme(true) { AlignScreen(state(adjust.first, adjust.second, place = null), noop, { _, _ -> }, { _, _, _ -> }, bar) } }
        val waiting = UiState(kind = SourceKind.SIMULATOR, source = SourceState.Starting, settings = AppSettings(guideSeen = true))
        shot("8b-sim-waiting") { PoleFasterTheme(true) { AlignScreen(waiting, noop, { _, _ -> }, { _, _, _ -> }, bar) } }
        shot("8b2-location-slow") { PoleFasterTheme(true) { AlignScreen(waiting.copy(locationSlow = true), noop, { _, _ -> }, { _, _, _ -> }, bar) } }
        shot("8c-location-not-allowed") { PoleFasterTheme(true) { AlignScreen(waiting.copy(locationStatus = LocationStatus.NOT_ALLOWED), noop, { _, _ -> }, { _, _, _ -> }, bar) } }
        shot("8d-location-off") { PoleFasterTheme(true) { AlignScreen(waiting.copy(locationStatus = LocationStatus.OFF), noop, { _, _ -> }, { _, _, _ -> }, bar) } }
    }

    @Test
    @Config(qualifiers = "w840dp-h700dp-xhdpi")
    fun unfolded() {
        val run = session()
        val adjust = run.first { it.first.phase == Phase.ADJUST && it.first.guidanceSteady }
        shot("9-unfolded-adjust") { PoleFasterTheme(true) { AlignScreen(state(adjust.first, adjust.second), noop, { _, _ -> }, { _, _, _ -> }, bar) } }
    }

    private val settingsNoop = SettingsActions({}, {}, {}, {})
    private val bar = BarActions({}, {}, {})

    @Composable
    private fun settings(s: UiState) = SettingsSheet(s, settingsNoop)
}
