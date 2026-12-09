package org.openpole.polefaster.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.max

/**
 * Finds a spot for each label on the sky: between [top] and [bottom] (clear of the buttons and
 * the card), and clear of the markers, the arrows and the labels already placed. Each label
 * offers a few spots in order of preference; the first clear one wins, else the least bad. A
 * label stays where it was (kept in [memory] between frames) for as long as that spot stays
 * clear, so it doesn't flick between two spots.
 */
class Placer(
    private val width: Float, height: Float, private val pad: Float,
    private val memory: MutableMap<String, Offset> = mutableMapOf(),
    private val top: Float = 0f, private val bottom: Float = height,
) {
    private val rects = mutableListOf<Rect>()
    private val circles = mutableListOf<Pair<Offset, Float>>()
    private val segments = mutableListOf<Triple<Offset, Offset, Float>>()

    fun circle(c: Offset, r: Float) { circles += c to r }
    fun segment(a: Offset, b: Offset, halfWidth: Float) { segments += Triple(a, b, halfWidth) }

    /** A box's centre [dist] from [anchor] along unit direction [d], so its edge just clears [dist]. */
    fun centre(anchor: Offset, d: Offset, dist: Float, box: IntSize): Offset =
        anchor + d * (dist + abs(d.x) * box.width / 2 + abs(d.y) * box.height / 2)

    /**
     * The top-left of the chosen spot among [centres] for the label [key] of the marker at
     * [anchor]; it is then taken. Once placed, a label keeps the same place beside its marker
     * (remembered relative to [anchor], in [memory]) for as long as that place stays clear,
     * however the view zooms or the marker moves, so it doesn't flick between two spots.
     */
    fun place(key: String, box: IntSize, centres: List<Offset>, anchor: Offset): Offset {
        // Each spot is judged where the label would really go: pushed back inside the band if it
        // pokes out, and costing more the further it had to move.
        val spots = centres.map { inside(rectAt(it, box)) }
        val pushed = centres.indices.map { (spots[it].topLeft - rectAt(centres[it], box).topLeft).getDistance() }
        val hits = spots.map { cost(it) }
        val clear = centres.indices.filter { hits[it] == 0f && pushed[it] <= 4f * pad }
        val i = memory[key]?.let { last -> clear.minByOrNull { (centres[it] - anchor - last).getDistance() } }
            ?: clear.firstOrNull { pushed[it] == 0f } ?: clear.firstOrNull()
            ?: centres.indices.minBy { hits[it] + pushed[it] * 10f }
        memory[key] = centres[i] - anchor
        val r = spots[i]
        rects += r.inflate(pad / 2)
        return r.topLeft
    }

    private fun rectAt(c: Offset, box: IntSize) = Rect(c.x - box.width / 2f, c.y - box.height / 2f, c.x + box.width / 2f, c.y + box.height / 2f)

    private fun inside(r: Rect): Rect {
        val x = r.left.coerceIn(pad, max(pad, width - r.width - pad))
        val y = r.top.coerceIn(top + pad, max(top + pad, bottom - r.height - pad))
        return Rect(x, y, x + r.width, y + r.height)
    }

    private fun cost(r: Rect): Float {
        var c = 0f
        for (o in rects) if (o.overlaps(r)) c += 1000f
        for ((cc, rr) in circles) {
            val dx = cc.x - cc.x.coerceIn(r.left, r.right); val dy = cc.y - cc.y.coerceIn(r.top, r.bottom)
            if (dx * dx + dy * dy < rr * rr) c += 1000f
        }
        for ((a, b, hw) in segments) if (hits(a, b, r.inflate(hw))) c += 1000f
        return c
    }

    /** Whether the segment from [a] to [b] touches [r] (clipped against each edge in turn). */
    private fun hits(a: Offset, b: Offset, r: Rect): Boolean {
        var t0 = 0f; var t1 = 1f
        val dx = b.x - a.x; val dy = b.y - a.y
        for ((p, q) in listOf(-dx to a.x - r.left, dx to r.right - a.x, -dy to a.y - r.top, dy to r.bottom - a.y)) {
            if (p == 0f) {
                if (q < 0f) return false
            } else {
                val t = q / p
                if (p < 0f) { if (t > t1) return false; if (t > t0) t0 = t } else { if (t < t0) return false; if (t < t1) t1 = t }
            }
        }
        return true
    }
}
