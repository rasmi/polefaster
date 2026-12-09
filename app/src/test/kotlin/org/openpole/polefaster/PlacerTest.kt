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
            return p.place("label", box, listOf(a, b))
        }
        assertEquals(80f, frame(blockA = false).x)  // the first choice, when clear
        assertEquals(280f, frame(blockA = true).x)  // moves when it is covered
        assertEquals(280f, frame(blockA = false).x) // and doesn't flick back
    }
}
