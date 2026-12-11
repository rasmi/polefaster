package org.openpole.polefaster.core

import org.openpole.polefaster.core.align.AutoExposure
import org.openpole.polefaster.core.image.StarDetector
import org.openpole.polefaster.core.sim.SimConfig
import org.openpole.polefaster.core.sim.SkySimulator
import org.openpole.polefaster.core.sky.Astro
import kotlin.test.Test
import kotlin.test.assertTrue

class ControlTest {
    private val cat = TestSky.catalog
    private val t = 1796360400000L

    @Test
    fun autoExposureFindsStarsAndBacksOffFromBrightSky() {
        val ae = AutoExposure(exposureMs = 200)
        val sim = SkySimulator(cat, SimConfig(mag6Flux = 800.0))
        val det = StarDetector()
        repeat(10) {
            val f = sim.render(t, ae.exposureMs * 1000, ae.gain)
            ae.update(det.detect(f), f.exposureUs, f.gain, solved = false)
        }
        val stars = det.detect(sim.render(t, ae.exposureMs * 1000, ae.gain)).stars.size
        assertTrue(ae.exposureMs > 200 && stars >= 20, "exposure ${ae.exposureMs} ms, $stars stars")

        val bright = AutoExposure(exposureMs = 4000)
        val moon = SkySimulator(cat, SimConfig(background = 60.0))
        repeat(6) {
            val f = moon.render(t, bright.exposureMs * 1000, bright.gain)
            bright.update(det.detect(f), f.exposureUs, f.gain, solved = false)
        }
        assertTrue(bright.exposureMs < 4000, "exposure ${bright.exposureMs} ms")
    }

    /**
     * "Up" must raise the polar axis and "Right" must turn the mount to the right as seen
     * standing behind it facing the pole (east in the north, west in the south), checked
     * against plain geometry rather than the guidance code's own conventions.
     */
    @Test
    fun boltDirectionsMatchTheMount() {
        for (lat in listOf(52.0, -34.0)) {
            val lon = 151.0
            val zen = Astro.zenithTerrestrial(lat * Astro.D2R, lon * Astro.D2R)
            val pole = if (lat >= 0) org.openpole.polefaster.core.sky.Vec3.Z else -org.openpole.polefaster.core.sky.Vec3.Z
            // East at this place; the observer's right when facing the pole is east in the north, west in the south.
            val east = (org.openpole.polefaster.core.sky.Vec3.Z cross zen).normalized()
            val rightHand = if (lat >= 0) east else -east
            val sim = SkySimulator(TestSky.catalog, SimConfig(latDeg = lat, lonDeg = lon))
            val a0 = sim.axis()
            sim.adjust(10.0, 0.0)
            val a1 = sim.axis()
            assertTrue((a1 dot zen) > (a0 dot zen), "Up raises the axis at lat $lat")
            sim.adjust(0.0, 10.0)
            val a2 = sim.axis()
            assertTrue((a2 dot rightHand) > (a1 dot rightHand), "Right turns the mount to the right at lat $lat")
        }
    }
}
