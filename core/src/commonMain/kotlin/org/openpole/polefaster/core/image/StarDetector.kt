package org.openpole.polefaster.core.image

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A detected star: sub-pixel centroid (pixel centers at integer + 0.5 are not used: pixel i spans [i, i+1) with center i). */
data class Star(
    val x: Double,
    val y: Double,
    val flux: Double,
    val peak: Int,
    val area: Int,
    /** Root-mean-square radius of the light distribution, pixels. */
    val radius: Double,
)

/** Detection results plus the image statistics used for exposure control and diagnosis. */
class Detection(
    val stars: List<Star>,
    val background: Double,
    val noise: Double,
    /** Fraction of pixels at 255. */
    val saturatedFraction: Double,
    /** Median RMS radius of the brighter unsaturated stars, or NaN. */
    val typicalRadius: Double,
    /** Number of detected blobs rejected as too large (clouds, glow, Moon). */
    val largeBlobs: Int,
    val brightestPeak: Int,
)

/**
 * Finds stars in a frame: a tiled background and noise model, a threshold,
 * connected blobs, and an iterated windowed centroid. Runs in tens of
 * milliseconds on a full 1280 × 960 frame.
 */
class StarDetector(
    private val tile: Int = 64,
    private val sigmas: Double = 5.0,
    private val maxStars: Int = 150,
) {
    // Work buffers, reused between frames of the same size (not thread-safe).
    private var bgMap = FloatArray(0)
    private var thrMap = FloatArray(0)
    private var seen = BooleanArray(0)
    private var stack = IntArray(0)

    fun detect(frame: Frame): Detection {
        val w = frame.width; val h = frame.height
        val px = frame.pixels
        val tx = (w + tile - 1) / tile; val ty = (h + tile - 1) / tile
        val bg = FloatArray(tx * ty); val sd = FloatArray(tx * ty)
        val hist = IntArray(256)
        var saturated = 0L
        for (j in 0 until ty) for (i in 0 until tx) {
            hist.fill(0)
            val x0 = i * tile; val y0 = j * tile
            val x1 = min(w, x0 + tile); val y1 = min(h, y0 + tile)
            var n = 0
            for (y in y0 until y1) {
                val row = y * w
                for (x in x0 until x1) { hist[px[row + x].toInt() and 0xFF]++; n++ }
            }
            saturated += hist[255]
            val p16 = percentile(hist, n, 0.1587); val p50 = percentile(hist, n, 0.5)
            val p84 = percentile(hist, n, 0.8413)
            bg[j * tx + i] = p50
            // The larger side: a dark frame is clipped at 0, which hides the lower half of the noise.
            sd[j * tx + i] = max(0.7f, max(p50 - p16, p84 - p50))
        }
        median3x3(bg, tx, ty); median3x3(sd, tx, ty)
        val sortedBg = bg.sortedArray(); val sortedSd = sd.sortedArray()
        val background = sortedBg[sortedBg.size / 2].toDouble()
        val noise = sortedSd[sortedSd.size / 2].toDouble()

        // Per-pixel background by bilinear interpolation between tile centers.
        if (bgMap.size != w * h) {
            bgMap = FloatArray(w * h); thrMap = FloatArray(w * h)
            seen = BooleanArray(w * h); stack = IntArray(w * h / 4 + 16)
        } else {
            seen.fill(false)
        }
        val bgMap = bgMap; val thrMap = thrMap; val seen = seen; val stack = stack
        for (y in 0 until h) {
            val fy = ((y + 0.5f) / tile - 0.5f).coerceIn(0f, (ty - 1).toFloat())
            val j0 = fy.toInt(); val j1 = min(ty - 1, j0 + 1); val wy = fy - j0
            for (x in 0 until w) {
                val fx = ((x + 0.5f) / tile - 0.5f).coerceIn(0f, (tx - 1).toFloat())
                val i0 = fx.toInt(); val i1 = min(tx - 1, i0 + 1); val wx = fx - i0
                val b = (bg[j0 * tx + i0] * (1 - wx) + bg[j0 * tx + i1] * wx) * (1 - wy) +
                    (bg[j1 * tx + i0] * (1 - wx) + bg[j1 * tx + i1] * wx) * wy
                val s = (sd[j0 * tx + i0] * (1 - wx) + sd[j0 * tx + i1] * wx) * (1 - wy) +
                    (sd[j1 * tx + i0] * (1 - wx) + sd[j1 * tx + i1] * wx) * wy
                bgMap[y * w + x] = b
                thrMap[y * w + x] = b + max(3f, (sigmas * s).toFloat())
            }
        }

        // Connected blobs above threshold (8-connected flood fill).
        val found = ArrayList<Star>()
        var large = 0
        var brightest = 0
        for (start in 0 until w * h) {
            if (seen[start] || (px[start].toInt() and 0xFF) <= thrMap[start]) continue
            var sp = 0; stack[sp++] = start; seen[start] = true
            var area = 0; var flux = 0.0; var sx = 0.0; var sy = 0.0; var peak = 0; var peakIdx = start
            var overflow = false
            while (sp > 0) {
                val p = stack[--sp]
                val v = px[p].toInt() and 0xFF
                val f = v - bgMap[p]
                val x = p % w; val y = p / w
                area++; flux += f; sx += f * x; sy += f * y
                if (v > peak) { peak = v; peakIdx = p }
                for (dy in -1..1) {
                    val yy = y + dy
                    if (yy < 0 || yy >= h) continue
                    for (dx in -1..1) {
                        val xx = x + dx
                        if (xx < 0 || xx >= w) continue
                        val q = yy * w + xx
                        if (!seen[q] && (px[q].toInt() and 0xFF) > thrMap[q]) {
                            seen[q] = true
                            if (sp < stack.size) stack[sp++] = q else overflow = true
                        }
                    }
                }
            }
            if (area > 400 || overflow) { large++; continue }
            if (area < 2 || flux <= 0) continue
            // A single bright pixel with dim neighbors is a hot pixel, not a star.
            val peakExcess = peak - bgMap[peakIdx]
            if (area <= 3 && peakExcess > 0.75 * flux) continue
            val c = refine(px, bgMap, w, h, sx / flux, sy / flux, max(3, sqrt(area.toDouble()).toInt() + 1))
            if (c == null) continue
            if (peak > brightest) brightest = peak
            found.add(Star(c[0], c[1], c[2], peak, area, c[3]))
        }
        found.sortByDescending { it.flux }
        val stars = if (found.size > maxStars) found.subList(0, maxStars).toList() else found
        val radii = stars.filter { it.peak < 250 && it.area >= 4 }.take(20).map { it.radius }.sorted()
        return Detection(
            stars = stars,
            background = background,
            noise = noise,
            saturatedFraction = saturated.toDouble() / (w.toLong() * h),
            typicalRadius = if (radii.isEmpty()) Double.NaN else radii[radii.size / 2],
            largeBlobs = large,
            brightestPeak = brightest,
        )
    }

    /** Windowed, background-subtracted centroid, iterated. Returns x, y, flux, rms radius. */
    private fun refine(px: ByteArray, bg: FloatArray, w: Int, h: Int, x0: Double, y0: Double, r: Int): DoubleArray? {
        var cx = x0; var cy = y0
        var flux = 0.0; var m2 = 0.0
        repeat(3) {
            val ix = floor(cx + 0.5).toInt(); val iy = floor(cy + 0.5).toInt()
            var f = 0.0; var sx = 0.0; var sy = 0.0; var s2 = 0.0
            for (y in max(0, iy - r)..min(h - 1, iy + r)) for (x in max(0, ix - r)..min(w - 1, ix + r)) {
                val dx = x - cx; val dy = y - cy
                if (dx * dx + dy * dy > (r + 0.5) * (r + 0.5)) continue
                val v = (px[y * w + x].toInt() and 0xFF) - bg[y * w + x]
                if (v <= 0) continue
                f += v; sx += v * x; sy += v * y; s2 += v * (dx * dx + dy * dy)
            }
            if (f <= 0) return null
            cx = sx / f; cy = sy / f; flux = f; m2 = s2 / f
        }
        return doubleArrayOf(cx, cy, flux, sqrt(m2))
    }

    private fun percentile(hist: IntArray, n: Int, q: Double): Float {
        val target = q * n
        var acc = 0
        for (v in 0 until 256) {
            val next = acc + hist[v]
            if (next >= target) {
                val frac = if (hist[v] == 0) 0.0 else (target - acc) / hist[v]
                return (v - 0.5 + frac).toFloat()
            }
            acc = next
        }
        return 255f
    }

    private fun median3x3(a: FloatArray, w: Int, h: Int) {
        val copy = a.copyOf()
        val buf = FloatArray(9)
        for (y in 0 until h) for (x in 0 until w) {
            var n = 0
            for (dy in -1..1) for (dx in -1..1) {
                val xx = x + dx; val yy = y + dy
                if (xx in 0 until w && yy in 0 until h) buf[n++] = copy[yy * w + xx]
            }
            buf.sort(0, n)
            a[y * w + x] = buf[n / 2]
        }
    }
}
