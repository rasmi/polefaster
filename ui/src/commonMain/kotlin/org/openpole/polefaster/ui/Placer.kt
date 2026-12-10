package org.openpole.polefaster.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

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
    fun place(key: String, box: IntSize, centres: List<Offset>, anchor: Offset): Offset = place(key, box, centres, anchor, false)!!

    /** As [place], but null (and nothing taken) when none of [centres] is clear: for a label that can go. */
    fun placeIfClear(key: String, box: IntSize, centres: List<Offset>, anchor: Offset): Offset? = place(key, box, centres, anchor, true)

    private fun place(key: String, box: IntSize, centres: List<Offset>, anchor: Offset, optional: Boolean): Offset? {
        // Each spot is judged where the label would really go: pushed back inside the band if it
        // pokes out, and costing more the further it had to move.
        val spots = centres.map { inside(rectAt(it, box)) }
        val pushed = centres.indices.map { (spots[it].topLeft - rectAt(centres[it], box).topLeft).getDistance() }
        val hits = spots.map { cost(it) }
        val clear = centres.indices.filter { hits[it] == 0f && pushed[it] <= 4f * pad }
        if (optional && clear.isEmpty()) return null
        val i = memory[key]?.let { last -> clear.minByOrNull { (centres[it] - anchor - last).getDistance() } }
            ?: clear.firstOrNull { pushed[it] == 0f } ?: clear.firstOrNull()
            ?: centres.indices.minBy { hits[it] + pushed[it] * 10f }
        memory[key] = centres[i] - anchor
        val r = spots[i]
        rects += r.inflate(pad / 2)
        return r.topLeft
    }

    /**
     * The top-left of the label [key] of the arrow from [from] to [to]: [gap] beside the arrow, on
     * the first of [sides] (unit normals to it) that has room, and as near the arrow's middle as is
     * clear. As the arrow moves, the label slides along it (past its start, and past its point if
     * [pastPoint]) to stay in the band and clear of the rest. With [ahead], a label that can't sit
     * beside the arrow goes on the arrow's line just before its start, reading into it, rather than
     * off to one side of it. It only moves to the far side of something in its way once that side
     * is much nearer the middle, so it doesn't flick between the two.
     */
    fun along(key: String, box: IntSize, from: Offset, to: Offset, sides: List<Offset>, gap: Float, pastPoint: Boolean = true, ahead: Boolean = false): Offset =
        along(key, box, from, to, sides, gap, pastPoint, ahead, optional = false)!!

    /** As [along], but null (and nothing taken) when there is no clear spot. */
    fun alongIfClear(key: String, box: IntSize, from: Offset, to: Offset, sides: List<Offset>, gap: Float, pastPoint: Boolean = true, ahead: Boolean = false): Offset? =
        along(key, box, from, to, sides, gap, pastPoint, ahead, optional = true)

    private fun along(
        key: String, box: IntSize, from: Offset, to: Offset, sides: List<Offset>, gap: Float,
        pastPoint: Boolean, ahead: Boolean, optional: Boolean,
    ): Offset? {
        val len = (to - from).getDistance()
        val dir = if (len > 0f) (to - from) / len else Offset(1f, 0f)
        val mid = len / 2f
        // How far the label reaches along the arrow from its centre.
        val reach = abs(dir.x) * box.width / 2 + abs(dir.y) * box.height / 2
        // Side 0 and 1 are beside the arrow; side 2 is on its line, before its start.
        class Run(val side: Int, val base: Offset, val lo: Float, val hi: Float) {
            val at = mid.coerceIn(lo, hi)
            val off = abs(at - mid)
            // The other side only when it is a label's width nearer the middle; with [ahead], the
            // line before the start rather than off to one side of it.
            val score = off + when {
                side == 2 -> box.width.toFloat()
                ahead && at < 0f -> 2f * box.width + side * box.width
                else -> side * box.width.toFloat()
            }
        }
        val runs = mutableListOf<Run>()
        val lines = sides.map { n -> from + n * (gap + abs(n.x) * box.width / 2 + abs(n.y) * box.height / 2) } +
            (if (ahead) listOf(from) else emptyList())
        // Before the start, the label is centred on the arrow's line as far as the screen allows,
        // pushed in from the edge (not across to one side of the line) when the arrow is near it.
        fun rectFor(k: Int, s: Float) = rectAt(lines[k] + dir * s, box).let { if (k == sides.size) inside(it) else it }
        lines.forEachIndexed { k, base ->
            // The line the label's centre slides along, and where on it the label is on screen.
            fun ok(s: Float) = rectFor(k, s).let { fits(it) && cost(it) == 0f }
            // The exact end of a clear stretch, between a clear and a blocked spot.
            fun edge(clear: Float, blocked: Float): Float {
                var c = clear; var b = blocked
                repeat(6) { val m = (c + b) / 2f; if (ok(m)) c = m else b = m }
                return c
            }
            var a = -1e6f; var b = 1e6f
            fun clip(p: Float, d: Float, lo: Float, hi: Float) {
                if (abs(d) < 1e-6f) { if (p < lo || p > hi) { a = 1f; b = 0f } }
                else { val t1 = (lo - p) / d; val t2 = (hi - p) / d; a = max(a, min(t1, t2)); b = min(b, max(t1, t2)) }
            }
            clip(base.x, dir.x, 0f, width); clip(base.y, dir.y, top, bottom)
            if (k == sides.size) b = min(b, -reach - gap) else if (!pastPoint) b = min(b, len - reach)
            val step = pad / 2f
            var lo = Float.NaN; var last = Float.NaN
            var s = a + step / 2f
            while (s <= b) {
                if (ok(s)) { if (lo.isNaN()) lo = if (last.isNaN()) s else edge(s, last) }
                else if (!lo.isNaN()) { runs += Run(k, base, lo, edge(last, s)); lo = Float.NaN }
                last = s; s += step
            }
            if (!lo.isNaN()) runs += Run(k, base, lo, last)
        }
        val best = runs.minByOrNull { it.score }
            ?: return if (optional) null else place(key, box, sides.flatMap { n -> listOf(0.5f, 0.25f, 0.75f, 0f, 1f).map { t -> centre(from + (to - from) * t, n, gap, box) } }, to)
        // The stretch it was on last time, side and all, unless another is much better.
        val kept = memory[key]?.let { prev ->
            val p = to + prev
            runs.minBy { r -> (rectFor(r.side, ((p - r.base).let { it.x * dir.x + it.y * dir.y }).coerceIn(r.lo, r.hi)).center - p).getDistance() }
        }
        val run = if (kept != null && kept.score <= best.score + 4f * pad + if (kept.side != best.side) box.width else 0) kept else best
        val r = rectFor(run.side, run.at)
        memory[key] = r.center - to
        rects += r.inflate(pad / 2)
        return r.topLeft
    }

    private fun fits(r: Rect) = r.left >= pad && r.right <= width - pad && r.top >= top + pad && r.bottom <= bottom - pad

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
