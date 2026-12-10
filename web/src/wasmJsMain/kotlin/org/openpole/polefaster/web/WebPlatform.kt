package org.openpole.polefaster.web

import kotlinx.coroutines.await
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import org.khronos.webgl.Int8Array
import org.openpole.polefaster.AppSettings
import org.openpole.polefaster.Feedback
import org.openpole.polefaster.LocationSource
import org.openpole.polefaster.Place
import org.openpole.polefaster.SavedSession
import org.openpole.polefaster.SessionSaver
import org.openpole.polefaster.SettingsStore
import org.openpole.polefaster.core.align.AxisCalibration
import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.core.session.SessionFormat
import kotlin.math.roundToInt

/** [SettingsStore] in localStorage, under the same keys the Android app uses. */
class WebSettingsStore : SettingsStore {
    private fun get(k: String) = storageGet("polefaster.$k")
    private fun set(k: String, v: Any?) = storageSet("polefaster.$k", v?.toString())

    override fun load(): AppSettings {
        fun dbl(k: String) = get(k)?.toDoubleOrNull()
        fun int(k: String, d: Int) = get(k)?.toIntOrNull() ?: d
        fun bool(k: String, d: Boolean) = get(k)?.toBooleanStrictOrNull() ?: d
        val x = dbl("axisX"); val y = dbl("axisY"); val scale = dbl("axisScale")
        return AppSettings(
            autoExposure = bool("autoExposure", true),
            exposureMs = int("exposureMs", 1000),
            gain = int("gain", 50),
            thresholdArcmin = dbl("threshold") ?: 2.0,
            redNight = bool("redNight", true),
            manualLat = dbl("manualLat"), manualLon = dbl("manualLon"),
            savedAxis = if (x != null && y != null && scale != null) AxisCalibration(x, y, scale, int("axisParity", 1)) else null,
            guideSeen = bool("guideSeen", false),
        )
    }

    override fun save(s: AppSettings) {
        set("autoExposure", s.autoExposure)
        set("exposureMs", s.exposureMs)
        set("gain", s.gain)
        set("threshold", s.thresholdArcmin)
        set("redNight", s.redNight)
        set("manualLat", s.manualLat); set("manualLon", s.manualLon)
        val a = s.savedAxis
        set("axisX", a?.x); set("axisY", a?.y); set("axisScale", a?.scaleArcsec); set("axisParity", a?.parity)
        set("guideSeen", s.guideSeen)
    }
}

/**
 * Location from the browser's Geolocation API. "Allowed" means the browser
 * has said yes: until then the card offers a button that asks, since a prompt
 * nobody clicked for is easy to dismiss by mistake. The browser can't say
 * whether the computer's location is switched off, so that shows up as no fix.
 */
class WebLocation : LocationSource {
    override fun hasPermission() = locationPermission() == "granted"

    override fun enabled() = true

    override fun fixes(note: (String) -> Unit): Flow<Place> = callbackFlow {
        note("location: asking the browser")
        val id = watchLocation({ lat, lon, accuracy ->
            note("location: fix ±${accuracy.roundToInt()} m")
            trySend(Place(lat, lon, true))
        }, { error -> note("location: $error") })
        awaitClose { stopLocation(id) }
    }
}

/** Sound cues while turning the bolts (laptops can't buzz), plus a buzz on phones that can. */
class WebFeedback : Feedback {
    override fun better() = cue("better")
    override fun worse() = cue("worse")
    override fun arrived() = cue("arrived")
}

/** Builds the session file in the browser and saves it to the downloads folder. */
class DownloadSessionSaver : SessionSaver {
    override suspend fun save(header: String, log: String, frames: List<Frame>): SavedSession {
        val now = dateNow().toLong()
        val parts = JsArray<Int8Array>()
        fun add(b: ByteArray) { parts[parts.length] = b.toJs() }
        add(SessionFormat.MAGIC)
        add(SessionFormat.logRecord(now, header))
        add(SessionFormat.logRecord(now, log))
        for (f in frames) {
            val px = if (f.pixels.size == f.width * f.height) f.pixels else f.pixels.copyOf(f.width * f.height)
            val body = deflate(px.toJs()).await<Int8Array>()
            add(SessionFormat.frameHeader(f, body.length))
            parts[parts.length] = body
        }
        val name = "polefaster-${stamp()}.pfs"
        return SavedSession(name, download(name, parts))
    }

    private fun stamp(): String = localStamp()
}

/** Local time as yyyyMMdd-HHmmss, as the Android app names its files. */
@JsFun("() => { const d = new Date(); const p = (n) => String(n).padStart(2, '0'); return '' + d.getFullYear() + p(d.getMonth() + 1) + p(d.getDate()) + '-' + p(d.getHours()) + p(d.getMinutes()) + p(d.getSeconds()); }")
private external fun localStamp(): String
