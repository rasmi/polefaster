package org.openpole.polefaster

import org.openpole.polefaster.core.align.AxisCalibration

/** Everything the user can set, plus what the app remembers between nights. */
data class AppSettings(
    val autoExposure: Boolean = true,
    val exposureMs: Int = 1000,
    val gain: Int = 50,
    val thresholdArcmin: Double = 2.0,
    val redNight: Boolean = true,
    /** Manual location, which overrides GPS. */
    val manualLat: Double? = null,
    val manualLon: Double? = null,
    val savedAxis: AxisCalibration? = null,
    val guideSeen: Boolean = false,
)

/** Where the observer is, and where that came from. */
data class Place(val lat: Double, val lon: Double, val fromGps: Boolean)

fun AppSettings.place(gps: Place?): Place? = when {
    manualLat != null && manualLon != null -> Place(manualLat, manualLon, false)
    else -> gps
}
