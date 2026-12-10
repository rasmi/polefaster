package org.openpole.polefaster.core.align

import org.openpole.polefaster.core.image.Star
import org.openpole.polefaster.core.sky.Astro
import org.openpole.polefaster.core.sky.SkyStar
import org.openpole.polefaster.core.sky.Vec3
import org.openpole.polefaster.core.solve.Tangent
import org.openpole.polefaster.core.solve.Wcs
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * The manual fallback for skies the solver can't use: a star chart of the
 * pole region, drawn from the catalog for tonight, that the user drags and
 * turns until it lies on the stars in the image. Its pole is then the
 * target. Between frames the chart follows the stars by matching the
 * detections, so it stays put while the bolts are turned.
 */
class ManualTemplate(
    stars: List<SkyStar>,
    val pole: Vec3,
    private val width: Int,
    private val height: Int,
    scaleArcsec: Double = 30.0,
    parity: Int = 1,
    maxMag: Float = 7.0f,
    radiusDeg: Double = 7.0,
) {
    class ChartStar(val xi: Double, val eta: Double, val mag: Float, val name: String?)

    private val tangent = Tangent(pole)
    val chart: List<ChartStar> = stars.filter { it.mag <= maxMag && it.dir.angleTo(pole) < radiusDeg * Astro.D2R }
        .mapNotNull { s -> tangent.project(s.dir)?.let { ChartStar(it[0], it[1], s.mag, s.name) } }

    /** Pixel position of the pole, chart rotation (radians), radians per pixel, mirroring. */
    var poleX = width / 2.0
    var poleY = height / 2.0
    var rotation = 0.0
    var scale = scaleArcsec * Astro.AS2R
    var parity = parity

    private var lastStars: List<Star>? = null

    /** Pixel position of a chart star. */
    fun toPixel(c: ChartStar): DoubleArray {
        val wcs = toWcs()
        return wcs.skyToPixel(tangent.deproject(c.xi, c.eta)) ?: doubleArrayOf(Double.NaN, Double.NaN)
    }

    /** The chart as a WCS, so guidance works exactly as with a solve. */
    fun toWcs(): Wcs {
        val cx = (width - 1) / 2.0; val cy = (height - 1) / 2.0
        val c = cos(rotation) * scale; val s = sin(rotation) * scale
        val a0 = c; val a1 = -s * parity; val a3 = s; val a4 = c * parity
        val u0 = poleX - cx; val v0 = poleY - cy
        return Wcs(tangent, doubleArrayOf(a0, a1, -(a0 * u0 + a1 * v0), a3, a4, -(a3 * u0 + a4 * v0)), cx, cy)
    }

    /** Move the chart with the stars from the previous frame to this one. */
    fun follow(stars: List<Star>) {
        val prev = lastStars
        lastStars = stars
        if (prev == null || prev.size < 3 || stars.size < 3) return
        val bin = 4.0
        val votes = HashMap<Long, Int>()
        for (a in prev.take(30)) for (b in stars.take(30)) {
            val dx = b.x - a.x; val dy = b.y - a.y
            if (abs(dx) > 150 || abs(dy) > 150) continue
            val key = (floor(dx / bin).toLong() shl 32) xor (floor(dy / bin).toLong() and 0xffffffffL)
            votes[key] = (votes[key] ?: 0) + 1
        }
        val best = votes.maxByOrNull { it.value } ?: return
        if (best.value < 3) return
        val kx = best.key shr 32; val ky = (best.key and 0xffffffffL).toInt()
        // Refine with the mean of the pairs in the winning bin.
        var sx = 0.0; var sy = 0.0; var n = 0
        for (a in prev.take(30)) for (b in stars.take(30)) {
            val dx = b.x - a.x; val dy = b.y - a.y
            if (floor(dx / bin).toLong() == kx && floor(dy / bin).toLong() == ky.toLong()) { sx += dx; sy += dy; n++ }
        }
        if (n > 0) { poleX += sx / n; poleY += sy / n }
    }
}
