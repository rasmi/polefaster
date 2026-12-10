package org.openpole.polefaster.core.align

import org.openpole.polefaster.core.sky.Astro
import org.openpole.polefaster.core.sky.Mat3
import org.openpole.polefaster.core.sky.Vec3
import org.openpole.polefaster.core.solve.Wcs
import kotlin.math.abs
import kotlin.math.atan2

/** A solved frame placed in the Earth-fixed frame, where the mount's axis does not move. */
class PlacedFrame(val wcs: Wcs, val timeMs: Long) {
    private val toT: Mat3 = Astro.gcrsToTerrestrial(timeMs)
    fun pixelToEarth(x: Double, y: Double): Vec3 = toT * wcs.pixelToSky(x, y)
    fun earthToPixel(v: Vec3): DoubleArray? = wcs.skyToPixel(toT.transposed() * v)
}

/** Result of an RA-axis fit: the pixel the axis passes through and its direction (Earth-fixed). */
class AxisFitResult(val x: Double, val y: Double, val axis: Vec3, val rotationDeg: Double, val residualPx: Double)

object AxisFit {
    /**
     * Finds the pixel whose Earth-fixed direction is the same in both frames:
     * the camera turned about the RA axis between them, so that pixel is
     * where the axis passes through the image. Earth's rotation between the
     * frames is taken out by working in the Earth-fixed frame.
     */
    fun fit(a: PlacedFrame, b: PlacedFrame, guessX: Double, guessY: Double): AxisFitResult? {
        var x = guessX; var y = guessY
        val h = 1.0
        repeat(30) {
            val f0 = a.pixelToEarth(x, y) - b.pixelToEarth(x, y)
            val fx = (a.pixelToEarth(x + h, y) - b.pixelToEarth(x + h, y)) - f0
            val fy = (a.pixelToEarth(x, y + h) - b.pixelToEarth(x, y + h)) - f0
            // Least squares on the 3×2 Jacobian.
            val jtj00 = fx dot fx; val jtj01 = fx dot fy; val jtj11 = fy dot fy
            val g0 = fx dot f0; val g1 = fy dot f0
            val det = jtj00 * jtj11 - jtj01 * jtj01
            if (abs(det) < 1e-30) return null
            val dx = -(jtj11 * g0 - jtj01 * g1) / det * h
            val dy = -(-jtj01 * g0 + jtj00 * g1) / det * h
            x += dx.coerceIn(-500.0, 500.0); y += dy.coerceIn(-500.0, 500.0)
            if (abs(x) > 50_000 || abs(y) > 50_000) return null
            if (dx * dx + dy * dy < 1e-6) return@repeat
        }
        val va = a.pixelToEarth(x, y); val vb = b.pixelToEarth(x, y)
        val axis = (va + vb).normalized()
        val residual = va.angleTo(vb) / a.wcs.scale
        return AxisFitResult(x, y, axis, rotationBetween(a, b, axis), residual)
    }

    /** Rough starting point: the fixed point of the rigid 2-D motion of matched pixels. */
    fun rigidGuess(p1: List<DoubleArray>, p2: List<DoubleArray>): DoubleArray? {
        val n = p1.size
        if (n < 3) return null
        val m1x = p1.sumOf { it[0] } / n; val m1y = p1.sumOf { it[1] } / n
        val m2x = p2.sumOf { it[0] } / n; val m2y = p2.sumOf { it[1] } / n
        var sc = 0.0; var ss = 0.0
        for (i in 0 until n) {
            val ax = p1[i][0] - m1x; val ay = p1[i][1] - m1y
            val bx = p2[i][0] - m2x; val by = p2[i][1] - m2y
            sc += ax * bx + ay * by; ss += ax * by - ay * bx
        }
        val th = atan2(ss, sc)
        val c = kotlin.math.cos(th); val s = kotlin.math.sin(th)
        // p2 = R p1 + t, fixed point A = (I - R)^-1 t
        val tx = m2x - (c * m1x - s * m1y); val ty = m2y - (s * m1x + c * m1y)
        val a00 = 1 - c; val a01 = s; val a10 = -s; val a11 = 1 - c
        val det = a00 * a11 - a01 * a10
        if (abs(det) < 1e-4) return null
        return doubleArrayOf((a11 * tx - a01 * ty) / det, (-a10 * tx + a00 * ty) / det)
    }

    /** Signed rotation (degrees) of the camera about [axis] from frame [a] to frame [b]. */
    fun rotationBetween(a: PlacedFrame, b: PlacedFrame, axis: Vec3): Double {
        val cx = a.wcs.cx; val cy = a.wcs.cy
        fun dirOf(f: PlacedFrame): Vec3 {
            val d = f.pixelToEarth(cx + 300, cy) - f.pixelToEarth(cx - 300, cy)
            return (d - axis * (d dot axis)).normalized()
        }
        val da = dirOf(a); val db = dirOf(b)
        return atan2((da cross db) dot axis, da dot db) / Astro.D2R
    }

    /** Camera rotation about the pole between two frames (used before the axis is known). */
    fun rotationAboutPole(a: PlacedFrame, b: PlacedFrame, north: Boolean): Double =
        rotationBetween(a, b, if (north) Vec3.Z else -Vec3.Z)

    /** Pixel distance between where two frames put the same image point on the sky (stillness check). */
    fun motionPx(a: PlacedFrame, b: PlacedFrame): Double {
        val cx = a.wcs.cx; val cy = a.wcs.cy
        var worst = 0.0
        for ((dx, dy) in listOf(0.0 to 0.0, 500.0 to 0.0, 0.0 to 400.0)) {
            val d = a.pixelToEarth(cx + dx, cy + dy).angleTo(b.pixelToEarth(cx + dx, cy + dy)) / a.wcs.scale
            if (d > worst) worst = d
        }
        return worst
    }
}

/** Circle through three taps of the same star at different RA angles: the manual axis. */
object Circle {
    fun through(p1: DoubleArray, p2: DoubleArray, p3: DoubleArray): DoubleArray? {
        val ax = p1[0]; val ay = p1[1]; val bx = p2[0]; val by = p2[1]; val cx = p3[0]; val cy = p3[1]
        val d = 2 * (ax * (by - cy) + bx * (cy - ay) + cx * (ay - by))
        if (abs(d) < 1e-9) return null
        val a2 = ax * ax + ay * ay; val b2 = bx * bx + by * by; val c2 = cx * cx + cy * cy
        return doubleArrayOf(
            (a2 * (by - cy) + b2 * (cy - ay) + c2 * (ay - by)) / d,
            (a2 * (cx - bx) + b2 * (ax - cx) + c2 * (bx - ax)) / d,
        )
    }
}
