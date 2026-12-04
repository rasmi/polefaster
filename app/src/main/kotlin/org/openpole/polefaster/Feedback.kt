package org.openpole.polefaster

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.VibrationEffect
import android.os.VibratorManager
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Haptic ticks and an optional tone that speed up as the error shrinks, so
 * the bolts can be turned without watching the screen.
 */
class Feedback(context: Context) {
    private val vibrator = (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    private val rate = 22050

    fun tick() {
        vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
    }

    fun success() {
        vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 60, 80, 60, 80, 160), intArrayOf(0, 255, 0, 255, 0, 255), -1))
    }

    /** Short beep whose pitch rises as the error falls. */
    fun beep(errorArcmin: Double, threshold: Double) {
        val closeness = 1.0 - min(1.0, (errorArcmin - threshold).coerceAtLeast(0.0) / 30.0)
        val freq = 440.0 + 660.0 * closeness
        val n = rate * 70 / 1000
        val pcm = ShortArray(n) { i ->
            val env = min(1.0, min(i, n - i) / (rate * 0.008))
            (sin(2 * PI * freq * i / rate) * env * 6000).toInt().toShort()
        }
        try {
            val t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(n * 2)
                .build()
            t.write(pcm, 0, n)
            t.setNotificationMarkerPosition(n)
            t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(track: AudioTrack) { track.release() }
                override fun onPeriodicNotification(track: AudioTrack) = Unit
            })
            t.play()
        } catch (_: Exception) {
            // No audio output available: the haptics still work.
        }
    }

    /** Time between ticks for an error: slow when far, fast when close. */
    fun intervalMs(errorArcmin: Double): Long = (150 + 70 * min(errorArcmin, 25.0)).toLong()
}
