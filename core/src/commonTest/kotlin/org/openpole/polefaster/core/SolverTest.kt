package org.openpole.polefaster.core

import org.openpole.polefaster.core.align.GuidanceMath
import org.openpole.polefaster.core.image.StarDetector
import org.openpole.polefaster.core.sim.SimConfig
import org.openpole.polefaster.core.sim.SkySimulator
import org.openpole.polefaster.core.sky.Astro
import org.openpole.polefaster.core.sky.Vec3
import org.openpole.polefaster.core.solve.PlateSolver
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

/** Plate solving synthetic star fields over many pointings, both hemispheres, scales and lenses. */
class SolverTest {
    private val cat = TestSky.catalog

    private fun check(c: SimConfig, timeMs: Long): Double {
        val sim = SkySimulator(cat, c)
        val frame = sim.render(timeMs, 1_000_000)
        val det = StarDetector().detect(frame)
        val north = c.latDeg >= 0
        val sky = cat.forDate(timeMs, north)
        val pole = Astro.cip(timeMs).let { if (north) it else -it }
        val solver = PlateSolver(sky, pole, frame.width, frame.height)
        val t0 = TimeSource.Monotonic.markNow()
        val sol = assertNotNull(solver.solve(det.stars), "no solve for $c")
        val ms = t0.elapsedNow().toDouble(DurationUnit.MILLISECONDS)
        assertTrue(ms < 1500, "solve took $ms ms")
        assertTrue(sol.matches.size >= 12, "only ${sol.matches.size} matches")
        assertTrue(kotlin.math.abs(sol.scaleArcsec - c.scaleArcsec) < 0.01 * c.scaleArcsec, "scale ${sol.scaleArcsec}")
        // Independent check: the solved pole against where the simulator draws the (refracted) pole.
        val zenithT = Astro.zenithTerrestrial(c.latDeg * Astro.D2R, c.lonDeg * Astro.D2R)
        val poleT = if (north) Vec3.Z else -Vec3.Z
        val truth = sim.project(Astro.refract(poleT, zenithT))!!
        val zen = GuidanceMath.zenithGcrs(timeMs, c.latDeg, c.lonDeg)
        val solved = sol.wcs.skyToPixel(GuidanceMath.target(timeMs, zen, north, aimTruePole = false))!!
        return hypot(solved[0] - truth[0], solved[1] - truth[1])
    }

    @Test
    fun solvesManyPointings() {
        val rnd = Random(11)
        var worst = 0.0
        repeat(24) { i ->
            val c = SimConfig(
                latDeg = if (i % 2 == 0) 20.0 + rnd.nextDouble() * 45 else -(20.0 + rnd.nextDouble() * 40),
                lonDeg = rnd.nextDouble() * 360 - 180,
                scaleArcsec = 22.0 + rnd.nextDouble() * 20,
                k1 = rnd.nextDouble() * 0.01 - 0.003,
                mirrored = i % 5 == 3,
                altErrorArcmin = rnd.nextDouble() * 600 - 300,
                azErrorArcmin = rnd.nextDouble() * 600 - 300,
                cameraOffsetDeg = rnd.nextDouble() * 2,
                cameraOffsetAngleDeg = rnd.nextDouble() * 360,
                cameraRollDeg = rnd.nextDouble() * 360,
                raAngleDeg = rnd.nextDouble() * 360,
                seed = i,
            )
            val t = 1796360400000L + rnd.nextLong(0, 3L * 365 * 86_400_000)
            val err = check(c, t)
            worst = maxOf(worst, err)
            assertTrue(err < 1.0, "pole off by $err px for $c")
        }
        println("worst pole error over 24 fields: $worst px")
    }

    @Test
    fun rejectsSkyAwayFromThePole() {
        // Pointed 40° from the pole: nothing in the catalog matches.
        val c = SimConfig(altErrorArcmin = -40.0 * 60)
        val t = 1796360400000L
        val frame = SkySimulator(cat, c).render(t, 1_000_000)
        val det = StarDetector().detect(frame)
        val solver = PlateSolver(cat.forDate(t, true), Astro.cip(t), frame.width, frame.height)
        assertNull(solver.solve(det.stars))
    }
}
