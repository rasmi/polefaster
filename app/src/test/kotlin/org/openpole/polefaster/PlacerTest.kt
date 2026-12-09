package org.openpole.polefaster

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test
import org.openpole.polefaster.ui.Placer

class PlacerTest {
    private val box = IntSize(40, 20)
    private val a = Offset(100f, 100f)
    private val b = Offset(300f, 100f)

    @Test
    fun aLabelStaysPutWhileItsSpotIsClear() {
        val memory = mutableMapOf<String, Offset>()
        fun frame(blockA: Boolean): Offset {
            val p = Placer(1000f, 1000f, 10f, memory)
            if (blockA) p.circle(a, 30f)
            return p.place("label", box, listOf(a, b), Offset.Zero)
        }
        assertEquals(80f, frame(blockA = false).x)  // the first choice, when clear
        assertEquals(280f, frame(blockA = true).x)  // moves when it is covered
        assertEquals(280f, frame(blockA = false).x) // and doesn't flick back
    }

    @Test
    fun aLabelKeepsItsSideAsItsMarkerMovesAndTheViewZooms() {
        val memory = mutableMapOf<String, Offset>()
        fun frame(marker: Offset, gap: Float, rightFirst: Boolean): Offset {
            val p = Placer(1000f, 1000f, 10f, memory)
            val right = marker + Offset(gap, 0f); val left = marker - Offset(gap, 0f)
            return p.place("label", box, if (rightFirst) listOf(right, left) else listOf(left, right), marker)
        }
        assertEquals(330f, frame(Offset(300f, 300f), 50f, rightFirst = true).x)   // right of the marker
        // The marker moves and the view zooms; the preferred side changes, but the label stays right.
        assertEquals(560f, frame(Offset(500f, 400f), 80f, rightFirst = false).x)
    }

    @Test
    fun anArrowsLabelSitsJustBesideItAndSlidesAlongIt() {
        val memory = mutableMapOf<String, Offset>()
        val down = Offset(0f, 1f)
        val label = IntSize(100, 20)
        // A rightward arrow ending at a target ringed 50 wide, its label just below it.
        fun frame(start: Float): Offset {
            val p = Placer(1000f, 1000f, 10f, memory)
            val from = Offset(start, 500f); val to = Offset(600f, 500f)
            p.segment(from, to, 12f); p.circle(to, 50f)
            return p.along("Right", label, from, to, listOf(down, -down), 15f)
        }
        val long = frame(100f)
        assertEquals(515f, long.y, 0.01f)          // just below the arrow
        assertEquals(300f, long.x, 0.01f)          // and centred under it
        val short = frame(500f)
        assertEquals(515f, short.y, 0.01f)         // still just below it,
        // Slid left, its corner just clear of the target's ring, and staying there as the arrow shortens.
        val clear = 600f - kotlin.math.sqrt(50f * 50f - 15f * 15f)
        assertEquals(clear, short.x + 100f, 0.5f)
        assertEquals(clear, frame(560f).x + 100f, 0.5f)
    }
}
