package org.openpole.polefaster.core.solve

import org.openpole.polefaster.core.sky.Vec3
import kotlin.math.sqrt

/** Least-squares fitting of a [Wcs] to matched pixel/sky pairs. */
object WcsFit {
    class Pair(val x: Double, val y: Double, val sky: Vec3)

    fun fit(pairs: List<Pair>, cx: Double, cy: Double, k1: Double = 0.0, fitDistortion: Boolean = false): Wcs? {
        if (pairs.size < 3) return null
        var t = pairs.fold(Vec3(0.0, 0.0, 0.0)) { a, p -> a + p.sky }.normalized()
        var wcs: Wcs? = null
        var k = k1
        repeat(3) {
            wcs = fitAffine(pairs, Tangent(t), cx, cy, k) ?: return null
            t = wcs!!.pixelToSky(cx, cy)
        }
        if (fitDistortion && pairs.size >= 20) {
            // Golden-section search on k1.
            var lo = -0.06; var hi = 0.06
            val g = (sqrt(5.0) - 1) / 2
            fun cost(kk: Double) = fitAffine(pairs, Tangent(t), cx, cy, kk)?.let { rms(it, pairs) } ?: Double.MAX_VALUE
            var a = hi - g * (hi - lo); var b = lo + g * (hi - lo)
            var fa = cost(a); var fb = cost(b)
            repeat(30) {
                if (fa < fb) { hi = b; b = a; fb = fa; a = hi - g * (hi - lo); fa = cost(a) }
                else { lo = a; a = b; fa = fb; b = lo + g * (hi - lo); fb = cost(b) }
            }
            k = (lo + hi) / 2
            repeat(2) {
                wcs = fitAffine(pairs, Tangent(t), cx, cy, k) ?: return null
                t = wcs!!.pixelToSky(cx, cy)
            }
        }
        return wcs
    }

    private fun fitAffine(pairs: List<Pair>, tan: Tangent, cx: Double, cy: Double, k1: Double): Wcs? {
        // Normal equations for [u v 1] · coeffs = ξ (and η).
        val ata = DoubleArray(9); val bx = DoubleArray(3); val by = DoubleArray(3)
        for (p in pairs) {
            val s = tan.project(p.sky) ?: continue
            val u0 = p.x - cx; val v0 = p.y - cy
            val f = 1 + k1 * (u0 * u0 + v0 * v0) / (Wcs.R0 * Wcs.R0)
            val r = doubleArrayOf(u0 * f, v0 * f, 1.0)
            for (i in 0 until 3) {
                for (j in 0 until 3) ata[i * 3 + j] += r[i] * r[j]
                bx[i] += r[i] * s[0]; by[i] += r[i] * s[1]
            }
        }
        val cX = solve3(ata, bx) ?: return null
        val cY = solve3(ata, by) ?: return null
        return Wcs(tan, doubleArrayOf(cX[0], cX[1], cX[2], cY[0], cY[1], cY[2]), cx, cy, k1)
    }

    fun rms(w: Wcs, pairs: List<Pair>): Double {
        var s = 0.0; var n = 0
        for (p in pairs) {
            val q = w.skyToPixel(p.sky) ?: continue
            val dx = q[0] - p.x; val dy = q[1] - p.y
            s += dx * dx + dy * dy; n++
        }
        return if (n == 0) Double.MAX_VALUE else sqrt(s / n)
    }

    /** Solves a 3×3 system by Cramer's rule; null when singular. */
    fun solve3(a: DoubleArray, b: DoubleArray): DoubleArray? {
        fun det(m: DoubleArray) = m[0] * (m[4] * m[8] - m[5] * m[7]) - m[1] * (m[3] * m[8] - m[5] * m[6]) + m[2] * (m[3] * m[7] - m[4] * m[6])
        val d = det(a)
        if (kotlin.math.abs(d) < 1e-300) return null
        return DoubleArray(3) { c ->
            val m = a.copyOf()
            for (r in 0 until 3) m[r * 3 + c] = b[r]
            det(m) / d
        }
    }
}
