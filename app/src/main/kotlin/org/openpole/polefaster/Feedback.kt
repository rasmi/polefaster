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

    /**
     * One audio track for the life of the app, at media volume. A new static track per beep
     * relied on a playback callback to be released, which never comes on a thread without a
     * Looper, so the tracks leaked until Android refused to make more and the tone went silent.
     */
    private val track: AudioTrack? by lazy {
        try {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), rate / 5 * 2))
                .build().also { it.play() }
        } catch (_: Exception) {
            null // No audio output: the haptics still work.
        }
    }

    /** Short beep whose pitch rises as the error falls. Blocks for the beep's length. */
    fun beep(errorArcmin: Double, threshold: Double) {
        val closeness = 1.0 - min(1.0, (errorArcmin - threshold).coerceAtLeast(0.0) / 30.0)
        val freq = 440.0 + 660.0 * closeness
        val n = rate * 70 / 1000
        val pcm = ShortArray(n) { i ->
            val env = min(1.0, min(i, n - i) / (rate * 0.008))
            (sin(2 * PI * freq * i / rate) * env * 9000).toInt().toShort()
        }
        val t = track ?: return
        synchronized(t) {
            try {
                if (t.playState != AudioTrack.PLAYSTATE_PLAYING) t.play()
                t.write(pcm, 0, n)
            } catch (_: Exception) {
            }
        }
    }

    /** Time between ticks for an error: slow when far, fast when close. */
    fun intervalMs(errorArcmin: Double): Long = (150 + 70 * min(errorArcmin, 25.0)).toLong()
}
