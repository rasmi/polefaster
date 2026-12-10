package org.openpole.polefaster

import android.content.Context
import android.os.VibrationEffect
import android.os.VibratorManager

/**
 * Says whether the last turn of a bolt helped, without looking: a light tick when the gap
 * shrinks, a heavier click when it grows, and a buzz on arriving within the threshold.
 */
class VibratorFeedback(context: Context) : Feedback {
    private val vibrator = (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator

    override fun better() = vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))

    override fun worse() = vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))

    override fun arrived() = vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 60, 80, 60, 80, 160), intArrayOf(0, 255, 0, 255, 0, 255), -1))
}
