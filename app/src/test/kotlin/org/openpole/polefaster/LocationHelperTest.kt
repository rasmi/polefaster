package org.openpole.polefaster

import android.Manifest
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class LocationHelperTest {
    private val app = RuntimeEnvironment.getApplication()
    private val lm = app.getSystemService(LocationManager::class.java)

    @Test
    fun keepsListeningUntilAFixComes() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(lm).setLocationEnabled(true)
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        val notes = mutableListOf<String>()
        var got: Place? = null
        val job = CoroutineScope(Dispatchers.Unconfined).launch { got = LocationHelper(app).fixes { notes += it }.first() }
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(got)
        // A GPS fix a minute later, say: it arrives because the app is still listening.
        shadowOf(lm).simulateLocation(Location(LocationManager.GPS_PROVIDER).apply {
            latitude = -33.9; longitude = 151.2; accuracy = 8f
            time = System.currentTimeMillis(); elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        })
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(-33.9, got!!.lat, 1e-9)
        assertTrue(job.isCompleted)
        assertTrue(notes.toString(), notes.any { it.contains("fix from gps") })
    }

    @Test
    fun withoutPermissionItEndsAtOnce() = runBlocking {
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        assertNull(LocationHelper(app).fixes { }.firstOrNull())
    }
}
