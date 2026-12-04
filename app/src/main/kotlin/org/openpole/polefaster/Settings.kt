package org.openpole.polefaster

import android.content.Context
import org.openpole.polefaster.core.align.AxisCalibration

/** Everything the user can set, plus what the app remembers between nights. */
data class AppSettings(
    val autoExposure: Boolean = true,
    val exposureMs: Int = 1000,
    val gain: Int = 50,
    val thresholdArcmin: Double = 2.0,
    val aimTruePole: Boolean = false,
    val haptics: Boolean = true,
    val sound: Boolean = false,
    val redNight: Boolean = true,
    val dimScreen: Boolean = true,
    /** Manual location, used when there is no GPS fix. */
    val manualLat: Double? = null,
    val manualLon: Double? = null,
    /** Last GPS fix, so the app works offline on the next night. */
    val lastLat: Double? = null,
    val lastLon: Double? = null,
    val savedAxis: AxisCalibration? = null,
    val guideSeen: Boolean = false,
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("polefaster", Context.MODE_PRIVATE)

    fun load(): AppSettings = with(prefs) {
        fun dbl(k: String) = if (contains(k)) getString(k, null)?.toDoubleOrNull() else null
        val axis = if (contains("axisX")) AxisCalibration(
            dbl("axisX")!!, dbl("axisY")!!, dbl("axisScale")!!, getInt("axisParity", 1),
        ) else null
        AppSettings(
            autoExposure = getBoolean("autoExposure", true),
            exposureMs = getInt("exposureMs", 1000),
            gain = getInt("gain", 50),
            thresholdArcmin = dbl("threshold") ?: 2.0,
            aimTruePole = getBoolean("aimTruePole", false),
            haptics = getBoolean("haptics", true),
            sound = getBoolean("sound", false),
            redNight = getBoolean("redNight", true),
            dimScreen = getBoolean("dimScreen", true),
            manualLat = dbl("manualLat"), manualLon = dbl("manualLon"),
            lastLat = dbl("lastLat"), lastLon = dbl("lastLon"),
            savedAxis = axis,
            guideSeen = getBoolean("guideSeen", false),
        )
    }

    fun save(s: AppSettings) {
        prefs.edit().apply {
            putBoolean("autoExposure", s.autoExposure)
            putInt("exposureMs", s.exposureMs)
            putInt("gain", s.gain)
            putString("threshold", s.thresholdArcmin.toString())
            putBoolean("aimTruePole", s.aimTruePole)
            putBoolean("haptics", s.haptics)
            putBoolean("sound", s.sound)
            putBoolean("redNight", s.redNight)
            putBoolean("dimScreen", s.dimScreen)
            fun d(k: String, v: Double?) { if (v == null) remove(k) else putString(k, v.toString()) }
            d("manualLat", s.manualLat); d("manualLon", s.manualLon)
            d("lastLat", s.lastLat); d("lastLon", s.lastLon)
            val a = s.savedAxis
            d("axisX", a?.x); d("axisY", a?.y); d("axisScale", a?.scaleArcsec)
            putInt("axisParity", a?.parity ?: 1)
            putBoolean("guideSeen", s.guideSeen)
        }.apply()
    }
}

/** Where the observer is, and where that came from. */
data class Place(val lat: Double, val lon: Double, val fromGps: Boolean)

fun AppSettings.place(gps: Place?): Place? = when {
    manualLat != null && manualLon != null -> Place(manualLat, manualLon, false)
    gps != null -> gps
    lastLat != null && lastLon != null -> Place(lastLat, lastLon, true)
    else -> null
}
