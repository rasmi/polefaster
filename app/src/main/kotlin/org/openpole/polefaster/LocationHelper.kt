package org.openpole.polefaster

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.CancellationSignal

/** One location fix from Android's own LocationManager (no Google Play Services). */
class LocationHelper(context: Context) {
    private val app = context.applicationContext
    private val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    fun hasPermission() = app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun request(onFix: (Place) -> Unit) {
        if (!hasPermission()) return
        val providers = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        // A recent last-known fix is plenty: a few kilometres changes nothing here.
        providers.firstNotNullOfOrNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }?.let {
            onFix(Place(it.latitude, it.longitude, true))
        }
        val p = providers.firstOrNull() ?: return
        try {
            lm.getCurrentLocation(p, CancellationSignal(), app.mainExecutor) { loc ->
                if (loc != null) onFix(Place(loc.latitude, loc.longitude, true))
            }
        } catch (_: Exception) {
            // The provider went away; the last fix (or manual entry) still works.
        }
    }
}
