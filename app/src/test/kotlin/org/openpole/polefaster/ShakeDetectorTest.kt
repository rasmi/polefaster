package org.openpole.polefaster

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ShakeDetectorTest {
    private val ms = 1_000_000L

    /** Feeds samples every 20 ms; returns how many shakes were seen. */
    private fun run(d: ShakeDetector, from: Long, toMs: Long, accelerating: (Long) -> Boolean): Int {
        var n = 0
        var t = from
        while (t <= toMs) { if (d.add(t * ms, accelerating(t))) n++; t += 20 }
        return n
    }

    @Test
    fun aHardShakeCountsOnce() {
        val d = ShakeDetector {}
        assertEquals(1, run(d, 0, 900) { true })
    }

    @Test
    fun bumpsAndCarryingDoNot() {
        val d = ShakeDetector {}
        // A knock every 200 ms (a single sample each), and otherwise still.
        assertEquals(0, run(d, 0, 5000) { it % 200 == 0L })
        // Briefly accelerating, for less than a quarter second.
        assertFalse(run(d, 6000, 6200) { true } > 0)
    }
}
