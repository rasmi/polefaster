package org.openpole.polefaster

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.VibrationEffect
import android.os.VibratorManager
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Says whether the last turn of a bolt helped, without looking: a rising blip and a tick when
 * the gap shrinks, a falling blip and a heavier click when it grows, and a chime and a buzz
 * on arriving within the threshold. The tones follow the phone: silent on silent or vibrate.
 */
class Feedback(context: Context) {
    private val vibrator = (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    private val rate = 22050
    private val audio = context.getSystemService(AudioManager::class.java)
    private val sound get() = audio?.ringerMode == AudioManager.RINGER_MODE_NORMAL

    fun better() {
        vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        if (sound) play(chirp(660.0, 990.0, 90))
    }

    fun worse() {
        vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
        if (sound) play(chirp(520.0, 330.0, 120))
    }

    fun arrived() {
        vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 60, 80, 60, 80, 160), intArrayOf(0, 255, 0, 255, 0, 255), -1))
        if (sound) play(chirp(1047.0, 1047.0, 90) + silence(30) + chirp(1319.0, 1319.0, 90) + silence(30) + chirp(1568.0, 1568.0, 180))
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

    /** A tone gliding from [from] to [to] Hz, with soft edges. */
    private fun chirp(from: Double, to: Double, ms: Int): ShortArray {
        val n = rate * ms / 1000
        var phase = 0.0
        return ShortArray(n) { i ->
            val f = from + (to - from) * i / n
            phase += 2 * PI * f / rate
            val env = min(1.0, min(i, n - i) / (rate * 0.008))
            (sin(phase) * env * 9000).toInt().toShort()
        }
    }

    private fun silence(ms: Int) = ShortArray(rate * ms / 1000)

    /** Blocks for the sound's length. */
    private fun play(pcm: ShortArray) {
        val t = track ?: return
        synchronized(t) {
            try {
                if (t.playState != AudioTrack.PLAYSTATE_PLAYING) t.play()
                t.write(pcm, 0, pcm.size)
            } catch (_: Exception) {
            }
        }
    }
}
