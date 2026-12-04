package org.openpole.polefaster.core.align

import org.openpole.polefaster.core.image.Detection

/**
 * Picks exposure and gain from what each frame shows: long enough to see
 * plenty of stars, short enough for quick updates and no washed-out sky.
 * Changes are only made from frames taken with the current settings.
 */
class AutoExposure(
    var exposureMs: Int = 1000,
    var gain: Int = 50,
    private val minMs: Int = 100,
    private val maxMs: Int = 4000,
    private val minGain: Int = 32,
    private val maxGain: Int = 160,
) {
    /** Returns true when the settings changed. */
    fun update(det: Detection, frameExposureUs: Int, frameGain: Int, solved: Boolean): Boolean {
        if (frameExposureUs / 1000 != exposureMs || frameGain != gain) return false
        val n = det.stars.size
        val oldE = exposureMs; val oldG = gain
        when {
            det.saturatedFraction > 0.02 || det.background > 150 -> {
                if (gain > 50) gain = maxOf(minGain, gain * 2 / 3) else exposureMs = maxOf(minMs, exposureMs / 2)
            }
            n < 20 && det.background < 90 -> {
                if (exposureMs < maxMs) exposureMs = minOf(maxMs, (exposureMs * 1.6).toInt())
                else gain = minOf(maxGain, gain + 25)
            }
            // Plenty of stars: shorten for faster updates while the solve stays strong.
            n >= 90 && solved && exposureMs > 400 -> exposureMs = maxOf(400, (exposureMs * 0.7).toInt())
        }
        return exposureMs != oldE || gain != oldG
    }
}
