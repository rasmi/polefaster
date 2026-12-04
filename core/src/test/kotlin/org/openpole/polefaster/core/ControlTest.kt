package org.openpole.polefaster.core

import org.openpole.polefaster.core.align.AutoExposure
import org.openpole.polefaster.core.align.GuidanceMath
import org.openpole.polefaster.core.align.ManualTemplate
import org.openpole.polefaster.core.align.Circle
import org.openpole.polefaster.core.image.StarDetector
import org.openpole.polefaster.core.sim.SimConfig
import org.openpole.polefaster.core.sim.SkySimulator
import org.openpole.polefaster.core.sky.Astro
import org.openpole.polefaster.core.solve.PlateSolver
import org.openpole.polefaster.core.solve.Tangent
import kotlin.math.hypot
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

    @Test
    fun manualChartGivesTheSameTargetAsASolve() {
        val c = SimConfig()
        val sim = SkySimulator(cat, c)
        val f = sim.render(t, 1_000_000)
        val det = StarDetector().detect(f)
        val sol = PlateSolver(cat.forDate(t, true), Astro.cip(t), f.width, f.height).solve(det.stars)!!
        val pole = Astro.cip(t)
        val template = ManualTemplate(cat.forDate(t, true), pole, f.width, f.height, sol.scaleArcsec, sol.wcs.parity)
        // A user who lined the chart up perfectly: same pole pixel and rotation as the solve.
        val pp = sol.wcs.skyToPixel(pole)!!
        template.poleX = pp[0]; template.poleY = pp[1]
        var best = Double.MAX_VALUE; var bestRot = 0.0
        for (k in 0 until 3600) {
            template.rotation = k * 0.1 * Astro.D2R
            val err = template.chart.filter { it.mag < 5 }.sumOf { cs ->
                val a = template.toPixel(cs)
                val s = sol.wcs.skyToPixel(Tangent(pole).deproject(cs.xi, cs.eta))!!
                hypot(a[0] - s[0], a[1] - s[1])
            }
            if (err < best) { best = err; bestRot = template.rotation }
        }
        template.rotation = bestRot
        val zen = GuidanceMath.zenithGcrs(t, c.latDeg, c.lonDeg)
        val ax = sim.axisPixel()
        val gm = GuidanceMath.compute(template.toWcs(), ax[0], ax[1], pole, zen)!!
        val gs = GuidanceMath.compute(sol.wcs, ax[0], ax[1], pole, zen)!!
        assertTrue(kotlin.math.abs(gm.totalArcmin - gs.totalArcmin) < 1.0, "manual ${gm.totalArcmin}′ vs solve ${gs.totalArcmin}′")

        // The chart follows the stars when the view shifts.
        template.follow(det.stars)
        sim.adjust(10.0, 0.0)
        val shifted = StarDetector().detect(sim.render(t, 1_000_000))
        template.follow(shifted.stars)
        val sol2 = PlateSolver(cat.forDate(t, true), Astro.cip(t), f.width, f.height).solve(shifted.stars)!!
        val pp2 = sol2.wcs.skyToPixel(pole)!!
        val drift = hypot(template.poleX - pp2[0], template.poleY - pp2[1])
        assertTrue(drift < 2.0, "chart drifted $drift px from the stars")
    }

    @Test
    fun circleThroughThreeTaps() {
        val c = Circle.through(doubleArrayOf(110.0, 20.0), doubleArrayOf(10.0, 120.0), doubleArrayOf(-90.0, 20.0))!!
        assertTrue(hypot(c[0] - 10.0, c[1] - 20.0) < 1e-9)
    }
}
