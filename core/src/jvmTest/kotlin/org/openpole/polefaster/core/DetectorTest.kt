package org.openpole.polefaster.core

import org.openpole.polefaster.core.align.Diagnosis
import org.openpole.polefaster.core.align.Problem
import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.core.image.StarDetector
import org.openpole.polefaster.core.sim.SimConfig
import org.openpole.polefaster.core.sim.SkySimulator
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DetectorTest {
    @Test
    fun centroidsAreSubPixel() {
        val w = 640; val h = 480
        val rnd = Random(3)
        val truth = ArrayList<DoubleArray>()
        while (truth.size < 40) {
            val c = doubleArrayOf(20 + rnd.nextDouble() * (w - 40), 20 + rnd.nextDouble() * (h - 40), 800 + rnd.nextDouble() * 4000)
            if (truth.all { hypot(it[0] - c[0], it[1] - c[1]) > 20 }) truth.add(c)
        }
        val img = FloatArray(w * h) { 20f + (rnd.nextFloat() - 0.5f) * 6f }
        for ((x0, y0, f) in truth.map { Triple(it[0], it[1], it[2]) }) {
            val s = 1.4
            for (y in (y0 - 8).toInt()..(y0 + 8).toInt()) for (x in (x0 - 8).toInt()..(x0 + 8).toInt()) {
                img[y * w + x] += (f / (2 * PI * s * s) * exp(-((x - x0) * (x - x0) + (y - y0) * (y - y0)) / (2 * s * s))).toFloat()
            }
        }
        // Hot pixels must not be reported.
        val hot = listOf(100 to 100, 300 to 200, 500 to 50)
        for ((x, y) in hot) img[y * w + x] = 250f
        val px = ByteArray(w * h) { img[it].toInt().coerceIn(0, 255).toByte() }
        val det = StarDetector().detect(Frame(w, h, px, 0, 1000, 50))
        var worst = 0.0
        for (t in truth) {
            val d = det.stars.minOf { hypot(it.x - t[0], it.y - t[1]) }
            worst = maxOf(worst, d)
        }
        assertTrue(worst < 0.25, "worst centroid error $worst px")
        for ((x, y) in hot) assertTrue(det.stars.none { hypot(it.x - x, it.y - y) < 2 }, "hot pixel at $x,$y detected")
        assertEquals(truth.size, det.stars.size)
    }

    private val t = 1796360400000L

    @Test
    fun diagnosesBadSkies() {
        val cat = TestSky.catalog
        fun problem(c: SimConfig): Problem? = Diagnosis.of(StarDetector().detect(SkySimulator(cat, c).render(t, 1_000_000)), true)
        assertEquals(Problem.DARK, problem(SimConfig(lensCap = true)))
        assertEquals(Problem.FEW_STARS, problem(SimConfig(transparency = 0.01)))
        assertEquals(Problem.TOO_BRIGHT, problem(SimConfig(background = 200.0)))
        assertEquals(Problem.SOFT_STARS, problem(SimConfig(psfSigma = 5.0, mag6Flux = 30000.0)))
    }
}
