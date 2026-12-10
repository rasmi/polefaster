package org.openpole.polefaster

import kotlinx.coroutines.flow.Flow
import org.openpole.polefaster.core.image.Frame

/*
 * What each platform supplies to the shared AlignController: Android does
 * these with SharedPreferences, LocationManager, the vibrator and files; the
 * web app with localStorage, the Geolocation API, sound and downloads.
 */

/** Keeps [AppSettings] between runs. */
interface SettingsStore {
    fun load(): AppSettings
    fun save(s: AppSettings)
}

/** Where the observer is, from the device. */
interface LocationSource {
    fun hasPermission(): Boolean

    /** Whether location is switched on for the whole device. */
    fun enabled(): Boolean

    /** Fixes as they come, for as long as this is collected. [note] hears what happens, for the session log. */
    fun fixes(note: (String) -> Unit): Flow<Place>
}

/** Says whether the last turn of a bolt helped, without looking. */
interface Feedback {
    fun better()
    fun worse()
    fun arrived()
}

/** A saved session, ready to share: its file name and where the platform put it. */
data class SavedSession(val name: String, val location: String)

/** Writes the recent frames and the log somewhere the user can share them from. */
interface SessionSaver {
    suspend fun save(header: String, log: String, frames: List<Frame>): SavedSession
}

/** Runs [block] holding [lock] where there are threads; just runs it where there are none. */
internal expect inline fun <T> locked(lock: Any, block: () -> T): T

/** Unix time in milliseconds. */
internal fun nowMs(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()
