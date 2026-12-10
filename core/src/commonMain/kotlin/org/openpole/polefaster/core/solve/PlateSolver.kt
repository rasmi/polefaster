package org.openpole.polefaster.core.solve

import org.openpole.polefaster.core.image.Star
import org.openpole.polefaster.core.sky.Astro
import org.openpole.polefaster.core.sky.SkyStar
import org.openpole.polefaster.core.sky.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.time.TimeSource

/** A plate solution: the frame's WCS and the detections matched to catalog stars. */
class Solution(
    val wcs: Wcs,
    /** Pairs of (detection index, catalog star). */
    val matches: List<kotlin.Pair<Int, SkyStar>>,
    val rmsPx: Double,
    /** Number of catalog stars expected in the frame (bright enough to be matched). */
    val expected: Int,
) {
    val scaleArcsec: Double get() = wcs.scale / Astro.AS2R

    /** A solve is strong when many stars agree tightly. */
    val strong: Boolean get() = matches.size >= 12 && rmsPx < 1.5
}

/**
 * Plate solver for frames near one celestial pole.
 *
 * It indexes triangles of bright catalog stars around a grid of field
 * centers covering the polar cap, looks up triangles of the brightest
 * detections by their side ratios (which do not depend on scale or
 * rotation), and checks each hypothesis by projecting the catalog into the
 * image and counting matches. A frame that follows a solved one is solved
 * much faster by [solveNear].
 */
class PlateSolver(
    sky: List<SkyStar>,
    pole: Vec3,
    private val width: Int,
    private val height: Int,
    /** Plausible plate scales, arcsec per pixel. */
    private val minScale: Double = 12.0,
    private val maxScale: Double = 90.0,
    capRadiusDeg: Double = 20.0,
    gridStepDeg: Double = 2.0,
    private val patternRadiusDeg: Double = 5.0,
    private val patternStars: Int = 14,
    private val verifyRadiusDeg: Double = 9.0,
    private val verifyStars: Int = 150,
) {
    private val cx = (width - 1) / 2.0
    private val cy = (height - 1) / 2.0
    private val stars: List<SkyStar> = sky
    private val centers = ArrayList<Center>()
    private val index = HashMap<Int, IntArrayList>()
    private val triA = IntArrayList(); private val triB = IntArrayList(); private val triC = IntArrayList()
    private val triCenter = IntArrayList()
    private val triR1 = DoubleArrayList(); private val triR2 = DoubleArrayList()

    /** Fixed after the first solve to reject mirrored false matches; 0 = either. */
    var parity: Int = 0

    private class Center(val tan: Tangent, val pattern: IntArray, val verify: IntArray, val vx: DoubleArray, val vy: DoubleArray)

    init {
        val poleTan = Tangent(pole)
        val step = gridStepDeg * Astro.D2R
        val n = (capRadiusDeg / gridStepDeg).toInt()
        val seen = HashSet<Long>()
        for (i in -n..n) for (j in -n..n) {
            if (hypot(i.toDouble(), j.toDouble()) * gridStepDeg > capRadiusDeg) continue
            val c = poleTan.deproject(tan(i * step), tan(j * step))
            val tan = Tangent(c)
            val cosPat = cos(patternRadiusDeg * Astro.D2R)
            val cosVer = cos(verifyRadiusDeg * Astro.D2R)
            val pat = ArrayList<Int>(); val ver = ArrayList<Int>()
            for ((k, s) in stars.withIndex()) { // brightest first
                val d = s.dir dot c
                if (d >= cosVer && ver.size < verifyStars) ver.add(k)
                if (d >= cosPat && pat.size < patternStars) pat.add(k)
            }
            val vx = DoubleArray(ver.size); val vy = DoubleArray(ver.size)
            for ((m, k) in ver.withIndex()) {
                val p = tan.project(stars[k].dir)!!
                vx[m] = p[0]; vy[m] = p[1]
            }
            val center = Center(tan, pat.toIntArray(), ver.toIntArray(), vx, vy)
            val ci = centers.size
            centers.add(center)
            val pts = pat.map { tan.project(stars[it].dir)!! }
            for (a in pat.indices) for (b in a + 1 until pat.size) for (cc in b + 1 until pat.size) {
                val ids = intArrayOf(pat[a], pat[b], pat[cc]).sortedArray()
                val key = (ids[0].toLong() shl 42) or (ids[1].toLong() shl 21) or ids[2].toLong()
                if (!seen.add(key)) continue
                val tri = canonical(pts[a], pts[b], pts[cc]) ?: continue
                val order = intArrayOf(pat[a], pat[b], pat[cc])
                triA.add(order[tri.v[0]]); triB.add(order[tri.v[1]]); triC.add(order[tri.v[2]])
                triCenter.add(ci); triR1.add(tri.r1); triR2.add(tri.r2)
                index.getOrPut(binKey(tri.r1, tri.r2)) { IntArrayList() }.add(triA.size - 1)
            }
        }
    }

    val triangleCount: Int get() = triA.size

    /** Full solve with no prior. Returns null when no hypothesis is convincing. */
    fun solve(detections: List<Star>, maxImageStars: Int = 16, deadlineMs: Long = 2500): Solution? {
        if (detections.size < 6) return null
        val start = TimeSource.Monotonic.markNow()
        val grid = DetectionGrid(detections.take(80), width, height)
        val img = detections.take(maxImageStars)
        var best: Solution? = null
        val tol = 0.012
        val minSide = 25.0
        val ip = img.map { doubleArrayOf(it.x, it.y) }
        // Try triangles of the brightest stars first.
        for (c in 2 until img.size) for (b in 1 until c) for (a in 0 until b) {
            if (start.elapsedNow().inWholeMilliseconds > deadlineMs) return best
            val tri = canonical(ip[a], ip[b], ip[c]) ?: continue
            if (tri.shortest < minSide) continue
            val order = intArrayOf(a, b, c)
            val p1 = ip[order[tri.v[0]]]; val p2 = ip[order[tri.v[1]]]; val p3 = ip[order[tri.v[2]]]
            val k1 = floor(tri.r1 / BIN).toInt(); val k2 = floor(tri.r2 / BIN).toInt()
            for (d1 in -1..1) for (d2 in -1..1) {
                val list = index[(k1 + d1) * 1024 + (k2 + d2)] ?: continue
                for (li in 0 until list.size) {
                    val t = list[li]
                    if (abs(triR1[t] - tri.r1) > tol || abs(triR2[t] - tri.r2) > tol) continue
                    val center = centers[triCenter[t]]
                    val q1 = center.tan.project(stars[triA[t]].dir)!!
                    val q2 = center.tan.project(stars[triB[t]].dir)!!
                    val q3 = center.tan.project(stars[triC[t]].dir)!!
                    val sim = Similarity.fit(arrayOf(p1, p2, p3), arrayOf(q1, q2, q3), parity) ?: continue
                    val scaleAs = sim.scale / Astro.AS2R
                    if (scaleAs < minScale || scaleAs > maxScale) continue
                    if (quickCount(center, sim, grid) < 6) continue
                    val sol = verify(center, sim, detections, grid) ?: continue
                    if (best == null || sol.matches.size > best.matches.size) best = sol
                    if (sol.matches.size >= 20 || (sol.matches.size >= 12 && sol.matches.size >= 0.5 * sol.expected)) {
                        if (parity == 0) parity = sol.wcs.parity
                        return sol
                    }
                }
            }
        }
        best?.let { if (parity == 0) parity = it.wcs.parity }
        return best
    }

    /** Solve a frame expected to be close to [prev]: vote for the shift, then match and refit. */
    fun solveNear(prev: Wcs, detections: List<Star>, maxShiftPx: Double = 200.0): Solution? {
        if (detections.size < 6) return null
        val predicted = ArrayList<kotlin.Pair<SkyStar, DoubleArray>>()
        for (s in stars) {
            if (s.mag > 9.5f) continue
            val p = prev.skyToPixel(s.dir) ?: continue
            if (p[0] < -maxShiftPx || p[1] < -maxShiftPx || p[0] > width + maxShiftPx || p[1] > height + maxShiftPx) continue
            predicted.add(s to p)
            if (predicted.size >= 120) break
        }
        if (predicted.size < 6) return null
        // Vote on the translation between bright detections and predicted places.
        val bin = 6.0
        val votes = HashMap<Long, Int>()
        val top = detections.take(25)
        for (d in top) for ((_, p) in predicted.take(60)) {
            val dx = d.x - p[0]; val dy = d.y - p[1]
            if (abs(dx) > maxShiftPx || abs(dy) > maxShiftPx) continue
            val kx = floor(dx / bin).toLong(); val ky = floor(dy / bin).toLong()
            for (ox in 0..1) for (oy in 0..1) {
                val key = ((kx + ox) shl 32) xor ((ky + oy) and 0xffffffffL)
                votes[key] = (votes[key] ?: 0) + 1
            }
        }
        val bestKey = votes.maxByOrNull { it.value }?.key ?: return null
        if ((votes[bestKey] ?: 0) < 5) return null
        val shiftX = ((bestKey shr 32).toDouble()) * bin
        val shiftY = ((bestKey and 0xffffffffL).toInt().toDouble()) * bin
        val grid = DetectionGrid(detections.take(100), width, height)
        val pairs = ArrayList<WcsFit.Pair>()
        val used = HashSet<Int>()
        for ((s, p) in predicted) {
            val i = grid.nearest(p[0] + shiftX, p[1] + shiftY, bin * 1.5) ?: continue
            if (!used.add(i)) continue
            pairs.add(WcsFit.Pair(detections[i].x, detections[i].y, s.dir))
        }
        if (pairs.size < 6) return null
        val wcs = WcsFit.fit(pairs, cx, cy, prev.k1) ?: return null
        return refine(wcs, detections, grid, prev.k1)
    }

    private fun quickCount(center: Center, sim: Similarity, grid: DetectionGrid): Int {
        var count = 0; var inside = 0
        for (m in center.verify.indices) {
            val p = sim.inverse(center.vx[m], center.vy[m])
            if (p[0] < 0 || p[1] < 0 || p[0] >= width || p[1] >= height) continue
            inside++
            if (grid.nearest(p[0], p[1], 4.0) != null) count++
            if (inside >= 30) break
        }
        return count
    }

    private fun verify(center: Center, sim: Similarity, detections: List<Star>, grid: DetectionGrid): Solution? {
        val pairs = ArrayList<WcsFit.Pair>()
        val used = HashSet<Int>()
        for (m in center.verify.indices) {
            val p = sim.inverse(center.vx[m], center.vy[m])
            if (p[0] < 0 || p[1] < 0 || p[0] >= width || p[1] >= height) continue
            val i = grid.nearest(p[0], p[1], 5.0) ?: continue
            if (!used.add(i)) continue
            pairs.add(WcsFit.Pair(detections[i].x, detections[i].y, stars[center.verify[m]].dir))
        }
        if (pairs.size < 7) return null
        val wcs = WcsFit.fit(pairs, cx, cy) ?: return null
        return refine(wcs, detections, grid, 0.0)
    }

    /** Re-match every catalog star in the frame against the detections and refit, twice. */
    private fun refine(start: Wcs, detections: List<Star>, grid: DetectionGrid, k1: Double): Solution? {
        var wcs = start
        var matches: List<kotlin.Pair<Int, SkyStar>> = emptyList()
        var expected = 0
        for (tol in doubleArrayOf(4.0, 2.5, 2.5)) {
            val pairs = ArrayList<WcsFit.Pair>()
            val m = ArrayList<kotlin.Pair<Int, SkyStar>>()
            val used = HashSet<Int>()
            expected = 0
            val faintest = detections.size
            for (s in stars) {
                val p = wcs.skyToPixel(s.dir) ?: continue
                if (p[0] < 2 || p[1] < 2 || p[0] >= width - 2 || p[1] >= height - 2) continue
                if (expected < faintest) expected++
                val i = grid.nearest(p[0], p[1], tol) ?: continue
                if (!used.add(i)) continue
                pairs.add(WcsFit.Pair(detections[i].x, detections[i].y, s.dir))
                m.add(i to s)
            }
            if (pairs.size < 7) return null
            wcs = WcsFit.fit(pairs, cx, cy, if (pairs.size >= 20) wcs.k1 else k1, fitDistortion = pairs.size >= 25) ?: return null
            matches = m
        }
        val pairs = matches.map { WcsFit.Pair(detections[it.first].x, detections[it.first].y, it.second.dir) }
        val rms = WcsFit.rms(wcs, pairs)
        // A real match leaves a small residual; a chance alignment does not.
        if (rms > 2.0) return null
        val scaleAs = wcs.scale / Astro.AS2R
        if (scaleAs < minScale || scaleAs > maxScale) return null
        if (parity != 0 && wcs.parity != parity) return null
        return Solution(wcs, matches, rms, expected)
    }

    private class Tri(val v: IntArray, val r1: Double, val r2: Double, val shortest: Double)

    /** Orders a triangle's vertices by the opposite side (shortest first) and returns its side ratios. */
    private fun canonical(p0: DoubleArray, p1: DoubleArray, p2: DoubleArray): Tri? {
        val d0 = hypot(p1[0] - p2[0], p1[1] - p2[1]) // opposite vertex 0
        val d1 = hypot(p0[0] - p2[0], p0[1] - p2[1])
        val d2 = hypot(p0[0] - p1[0], p0[1] - p1[1])
        val d = doubleArrayOf(d0, d1, d2)
        val v = intArrayOf(0, 1, 2).sortedBy { d[it] }.toIntArray()
        val longest = d[v[2]]
        if (longest <= 0) return null
        val r1 = d[v[0]] / longest; val r2 = d[v[1]] / longest
        // Skip nearly isosceles or degenerate triangles, whose vertex order is ambiguous.
        if (r2 - r1 < 0.03 || 1 - r2 < 0.03 || r1 < 0.15) return null
        return Tri(v, r1, r2, d[v[0]])
    }

    private fun binKey(r1: Double, r2: Double) = floor(r1 / BIN).toInt() * 1024 + floor(r2 / BIN).toInt()

    companion object {
        private const val BIN = 0.012
    }
}

/** Similarity transform pixel → tangent plane (complex form), with optional mirroring. */
class Similarity(private val ar: Double, private val ai: Double, private val br: Double, private val bi: Double, private val mirror: Boolean) {
    val scale: Double get() = sqrt(ar * ar + ai * ai)

    fun inverse(xi: Double, eta: Double): DoubleArray {
        val wr = xi - br; val wi = eta - bi
        val n = ar * ar + ai * ai
        val zr = (wr * ar + wi * ai) / n
        val zi = (wi * ar - wr * ai) / n
        return if (mirror) doubleArrayOf(zr, -zi) else doubleArrayOf(zr, zi)
    }

    companion object {
        fun fit(p: Array<DoubleArray>, q: Array<DoubleArray>, parity: Int): Similarity? {
            val crossP = (p[1][0] - p[0][0]) * (p[2][1] - p[0][1]) - (p[1][1] - p[0][1]) * (p[2][0] - p[0][0])
            val crossQ = (q[1][0] - q[0][0]) * (q[2][1] - q[0][1]) - (q[1][1] - q[0][1]) * (q[2][0] - q[0][0])
            val mirror = (crossP > 0) != (crossQ > 0)
            if (parity == 1 && mirror) return null
            if (parity == -1 && !mirror) return null
            val zs = p.map { if (mirror) doubleArrayOf(it[0], -it[1]) else it }
            val zmr = zs.sumOf { it[0] } / 3; val zmi = zs.sumOf { it[1] } / 3
            val wmr = q.sumOf { it[0] } / 3; val wmi = q.sumOf { it[1] } / 3
            var nr = 0.0; var ni = 0.0; var d = 0.0
            for (k in 0 until 3) {
                val zr = zs[k][0] - zmr; val zi = zs[k][1] - zmi
                val wr = q[k][0] - wmr; val wi = q[k][1] - wmi
                // (w)(conj z)
                nr += wr * zr + wi * zi
                ni += wi * zr - wr * zi
                d += zr * zr + zi * zi
            }
            if (d <= 0) return null
            val ar = nr / d; val ai = ni / d
            val br = wmr - (ar * zmr - ai * zmi)
            val bi = wmi - (ar * zmi + ai * zmr)
            // Reject if the three points do not fit a similarity (shape mismatch).
            for (k in 0 until 3) {
                val xr = ar * zs[k][0] - ai * zs[k][1] + br
                val xi = ar * zs[k][1] + ai * zs[k][0] + bi
                val err = hypot(xr - q[k][0], xi - q[k][1]) / sqrt(ar * ar + ai * ai)
                if (err > 6.0) return null
            }
            return Similarity(ar, ai, br, bi, mirror)
        }
    }
}

/** Spatial hash of detections for nearest-neighbor lookups. */
class DetectionGrid(private val stars: List<Star>, width: Int, height: Int, private val cell: Int = 16) {
    private val gw = width / cell + 1
    private val gh = height / cell + 1
    private val heads = IntArray(gw * gh) { -1 }
    private val next = IntArray(stars.size)

    init {
        for ((i, s) in stars.withIndex()) {
            val gx = (s.x / cell).toInt(); val gy = (s.y / cell).toInt()
            if (gx !in 0 until gw || gy !in 0 until gh) { next[i] = -1; continue }
            next[i] = heads[gy * gw + gx]; heads[gy * gw + gx] = i
        }
    }

    /** Index of the nearest detection within [r] pixels, or null. */
    fun nearest(x: Double, y: Double, r: Double): Int? {
        val gx0 = max(0, ((x - r) / cell).toInt()); val gx1 = min(gw - 1, ((x + r) / cell).toInt())
        val gy0 = max(0, ((y - r) / cell).toInt()); val gy1 = min(gh - 1, ((y + r) / cell).toInt())
        if (gx0 > gx1 || gy0 > gy1) return null
        var best = -1; var bd = r * r
        for (gy in gy0..gy1) for (gx in gx0..gx1) {
            var i = heads[gy * gw + gx]
            while (i >= 0) {
                val dx = stars[i].x - x; val dy = stars[i].y - y
                val d = dx * dx + dy * dy
                if (d <= bd) { bd = d; best = i }
                i = next[i]
            }
        }
        return if (best >= 0) best else null
    }
}

/** Minimal growable primitive lists, to keep the index compact. */
class IntArrayList {
    private var a = IntArray(16)
    var size = 0; private set
    fun add(v: Int) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
    operator fun get(i: Int) = a[i]
}

class DoubleArrayList {
    private var a = DoubleArray(16)
    var size = 0; private set
    fun add(v: Double) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
    operator fun get(i: Int) = a[i]
}
