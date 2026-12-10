package org.openpole.polefaster

import android.content.Context
import org.openpole.polefaster.core.align.AxisCalibration

/** [SettingsStore] in SharedPreferences. */
class AndroidSettingsStore(context: Context) : SettingsStore {
    private val prefs = context.getSharedPreferences("polefaster", Context.MODE_PRIVATE)

    override fun load(): AppSettings = with(prefs) {
        fun dbl(k: String) = if (contains(k)) getString(k, null)?.toDoubleOrNull() else null
        val axis = if (contains("axisX")) AxisCalibration(
            dbl("axisX")!!, dbl("axisY")!!, dbl("axisScale")!!, getInt("axisParity", 1),
        ) else null
        AppSettings(
            autoExposure = getBoolean("autoExposure", true),
            exposureMs = getInt("exposureMs", 1000),
            gain = getInt("gain", 50),
            thresholdArcmin = dbl("threshold") ?: 2.0,
            redNight = getBoolean("redNight", true),
            manualLat = dbl("manualLat"), manualLon = dbl("manualLon"),
            savedAxis = axis,
            guideSeen = getBoolean("guideSeen", false),
        )
    }

    override fun save(s: AppSettings) {
        prefs.edit().apply {
            putBoolean("autoExposure", s.autoExposure)
            putInt("exposureMs", s.exposureMs)
            putInt("gain", s.gain)
            putString("threshold", s.thresholdArcmin.toString())
            putBoolean("redNight", s.redNight)
            fun d(k: String, v: Double?) { if (v == null) remove(k) else putString(k, v.toString()) }
            d("manualLat", s.manualLat); d("manualLon", s.manualLon)
            val a = s.savedAxis
            d("axisX", a?.x); d("axisY", a?.y); d("axisScale", a?.scaleArcsec)
            putInt("axisParity", a?.parity ?: 1)
            putBoolean("guideSeen", s.guideSeen)
        }.apply()
    }
}
