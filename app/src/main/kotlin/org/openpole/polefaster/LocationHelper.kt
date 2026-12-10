package org.openpole.polefaster

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.location.LocationListener
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Location fixes from Android's own LocationManager (no Google Play Services). */
class LocationHelper(context: Context) : LocationSource {
    private val app = context.applicationContext
    private val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private fun granted(p: String) = app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    override fun hasPermission() = granted(Manifest.permission.ACCESS_COARSE_LOCATION) || granted(Manifest.permission.ACCESS_FINE_LOCATION)

    /** Whether location is switched on for the whole device. */
    override fun enabled(): Boolean = try { lm.isLocationEnabled } catch (_: Exception) { true }

    /**
     * Fixes as they come, from every enabled provider at once, for as long as this is collected
     * (the status bar shows the location icon meanwhile). It listens rather than making one-off
     * requests, since those give up after about 30 s, often before GPS has finished a cold start.
     * Android's last known position comes first if it is recent: an older one may be from
     * somewhere else. [note] hears what happens, for the session log.
     */
    @SuppressLint("MissingPermission")
    override fun fixes(note: (String) -> Unit): Flow<Place> = callbackFlow {
        if (!hasPermission()) {
            note("location: not allowed")
            close(); awaitClose { }; return@callbackFlow
        }
        val providers = buildList {
            // GPS works with no network, so use it when allowed.
            if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }.filter { p -> try { lm.isProviderEnabled(p) } catch (_: Exception) { false } }
        note("location: on=${enabled()} listening to $providers")
        providers.mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (_: Exception) { null } }
            .filter { ageMs(it) < RECENT_MS }
            .maxByOrNull { it.elapsedRealtimeNanos }
            ?.let { note("location: last known from ${it.provider}, ${ageMs(it) / 1000} s old, ±${it.accuracy.toInt()} m"); trySend(it.toPlace()) }
        val listener = LocationListener { l ->
            note("location: fix from ${l.provider}, ±${l.accuracy.toInt()} m")
            trySend(l.toPlace())
        }
        for (p in providers) {
            try { lm.requestLocationUpdates(p, 1000L, 0f, listener, Looper.getMainLooper()) }
            catch (e: Exception) { note("location: $p refused: ${e.message}") }
        }
        awaitClose { lm.removeUpdates(listener) }
    }

    private fun ageMs(l: Location) = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000

    private fun Location.toPlace() = Place(latitude, longitude, true)

    private companion object {
        /** Ten minutes: a quick setup after a drive could already be at a different site. */
        const val RECENT_MS = 10 * 60_000L
    }
}
