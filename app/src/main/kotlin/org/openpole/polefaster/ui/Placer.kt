package org.openpole.polefaster.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds a spot for each label on the sky: on screen, and clear of the markers, the arrows and
 * the labels already placed. Each label offers a few spots in order of preference; the first
 * clear one wins, else the least bad. A label stays where it was (kept in [memory] between
 * frames) for as long as that spot stays clear, so it doesn't flick between two spots.
 */
class Placer(
    private val width: Float, private val height: Float, private val pad: Float,
    private val memory: MutableMap<String, Offset> = mutableMapOf(),
) {
    private val rects = mutableListOf<Rect>()
    private val circles = mutableListOf<Pair<Offset, Float>>()
    private val segments = mutableListOf<Triple<Offset, Offset, Float>>()

    fun circle(c: Offset, r: Float) { circles += c to r }
    fun segment(a: Offset, b: Offset, halfWidth: Float) { segments += Triple(a, b, halfWidth) }

    /** A box's centre [dist] from [anchor] along unit direction [d], so its edge just clears [dist]. */
    fun centre(anchor: Offset, d: Offset, dist: Float, box: IntSize): Offset =
        anchor + d * (dist + abs(d.x) * box.width / 2 + abs(d.y) * box.height / 2)

    /** The top-left of the chosen spot among [centres] for the label [key]; it is then taken. */
    fun place(key: String, box: IntSize, centres: List<Offset>): Offset {
        val costs = centres.map { cost(rectAt(it, box)) }
        // The spot nearest last frame's, if it is still clear (a little past the screen's edge is
        // fine: the label is pushed back on) and has only moved with the sky.
        val kept = memory[key]?.let { last ->
            centres.indices.filter { costs[it] < 20f * pad }.minByOrNull { (centres[it] - last).getDistance() }
                ?.takeIf { (centres[it] - last).getDistance() < 4f * pad }
        }
        val i = kept ?: centres.indices.firstOrNull { costs[it] == 0f } ?: centres.indices.minBy { costs[it] }
        val best = centres[i]
        memory[key] = best
        val r = rectAt(best, box)
        val x = r.left.coerceIn(pad, max(pad, width - r.width - pad))
        val y = r.top.coerceIn(pad, max(pad, height - r.height - pad))
        rects += Rect(x, y, x + r.width, y + r.height).inflate(pad / 2)
        return Offset(x, y)
    }

    private fun rectAt(c: Offset, box: IntSize) = Rect(c.x - box.width / 2f, c.y - box.height / 2f, c.x + box.width / 2f, c.y + box.height / 2f)

    private fun cost(r: Rect): Float {
        val off = max(0f, pad - r.left) + max(0f, r.right - (width - pad)) + max(0f, pad - r.top) + max(0f, r.bottom - (height - pad))
        var c = off * 10f
        for (o in rects) if (o.overlaps(r)) c += 1000f
        for ((cc, rr) in circles) {
            val dx = cc.x - cc.x.coerceIn(r.left, r.right); val dy = cc.y - cc.y.coerceIn(r.top, r.bottom)
            if (dx * dx + dy * dy < rr * rr) c += 1000f
        }
        for ((a, b, hw) in segments) if (hits(a, b, r.inflate(hw))) c += 1000f
        return c
    }

    private fun hits(a: Offset, b: Offset, r: Rect): Boolean {
        val n = min(64, max(2, ((b - a).getDistance() / max(1f, pad)).toInt()))
        for (i in 0..n) if (r.contains(a + (b - a) * (i / n.toFloat()))) return true
        return false
    }
}
