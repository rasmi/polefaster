package org.openpole.polefaster

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/**
 * Calls [onShake] when the phone is shaken hard: most of the last half second spent
 * accelerating well past gravity. A phone on a mount, or carried, never comes close.
 */
class ShakeDetector(private val onShake: () -> Unit) : SensorEventListener {
    private val samples = ArrayDeque<Pair<Long, Boolean>>()
    private var lastShakeNs = Long.MIN_VALUE / 2
    private var sensors: SensorManager? = null

    fun start(sm: SensorManager) {
        val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        sensors = sm
        sm.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() {
        sensors?.unregisterListener(this)
        sensors = null
        samples.clear()
    }

    override fun onSensorChanged(e: SensorEvent) {
        val (x, y, z) = Triple(e.values[0], e.values[1], e.values[2])
        if (add(e.timestamp, x * x + y * y + z * z > ACCEL_SQ)) onShake()
    }

    /** Adds one sample; true when it completes a shake. Kept apart from Android for tests. */
    fun add(timeNs: Long, accelerating: Boolean): Boolean {
        samples.addLast(timeNs to accelerating)
        while (samples.isNotEmpty() && timeNs - samples.first().first > WINDOW_NS) samples.removeFirst()
        val span = timeNs - samples.first().first
        val busy = samples.count { it.second }
        if (span >= MIN_SPAN_NS && busy * 4 >= samples.size * 3 && timeNs - lastShakeNs > COOLDOWN_NS) {
            lastShakeNs = timeNs
            samples.clear()
            return true
        }
        return false
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object {
        /** 13 m/s², about 1.3 g: well past gravity alone. */
        const val ACCEL_SQ = 13f * 13f
        const val WINDOW_NS = 500_000_000L
        const val MIN_SPAN_NS = 250_000_000L
        const val COOLDOWN_NS = 1_500_000_000L
    }
}
