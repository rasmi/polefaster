package org.openpole.polefaster

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Location fixes from Android's own LocationManager (no Google Play Services). */
class LocationHelper(context: Context) {
    private val app = context.applicationContext
    private val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private fun granted(p: String) = app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    fun hasPermission() = granted(Manifest.permission.ACCESS_COARSE_LOCATION) || granted(Manifest.permission.ACCESS_FINE_LOCATION)

    /**
     * One current fix, or null if none came (GPS off, no signal yet). A last-known position is
     * used only if it is a couple of minutes old at most: an older one may be from somewhere else.
     */
    @SuppressLint("MissingPermission")
    suspend fun fix(): Place? {
        if (!hasPermission()) return null
        val providers = buildList {
            if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }.filter { p -> try { lm.isProviderEnabled(p) } catch (_: Exception) { false } }
        providers.firstNotNullOfOrNull { p ->
            try { lm.getLastKnownLocation(p) } catch (_: Exception) { null }?.takeIf { ageMs(it) < RECENT_MS }
        }?.let { return it.toPlace() }
        if (providers.isEmpty()) return null
        // Ask every provider at once and take the first fix: GPS works with no network but can
        // take a while indoors, while the network one is usually quick.
        return coroutineScope {
            val fixes = Channel<Location?>(providers.size)
            val asks = providers.map { p -> launch { fixes.send(current(p)) } }
            var first: Location? = null
            for (i in providers.indices) { first = fixes.receive(); if (first != null) break }
            asks.forEach { it.cancel() }
            first?.toPlace()
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun current(provider: String): Location? = suspendCancellableCoroutine { cont ->
        val cancel = CancellationSignal()
        cont.invokeOnCancellation { cancel.cancel() }
        try {
            // Android gives up and returns null on its own after about 30 s without a fix.
            lm.getCurrentLocation(provider, cancel, app.mainExecutor) { loc -> if (cont.isActive) cont.resume(loc) }
        } catch (_: Exception) {
            if (cont.isActive) cont.resume(null)
        }
    }

    private fun ageMs(l: Location) = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000

    private fun Location.toPlace() = Place(latitude, longitude, true)

    private companion object {
        const val RECENT_MS = 2 * 60_000L
    }
}
