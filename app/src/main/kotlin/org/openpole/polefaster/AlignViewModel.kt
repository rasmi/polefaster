package org.openpole.polefaster

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import org.openpole.polefaster.core.session.SessionFile
import org.openpole.polefaster.core.sky.Catalog
import org.openpole.polefaster.core.sky.bundled
import org.openpole.polefaster.core.image.Frame
import org.openpole.polefaster.usb.PoleMasterCamera
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Holds the shared [AlignController] across rotations, with Android's camera and services. */
class AlignViewModel(app: Application) : AndroidViewModel(app) {
    private val camera = PoleMasterCamera(app, viewModelScope)
    private val location = LocationHelper(app)

    val controller = AlignController(
        scope = viewModelScope,
        loadCatalog = { Catalog.bundled() },
        camera = camera,
        store = AndroidSettingsStore(app),
        location = location,
        feedback = VibratorFeedback(app),
        sessions = FileSessionSaver(app),
        appVersion = BuildConfig.VERSION_NAME,
    )

    /** A PoleMaster plugged in: to the camera, from the simulated sky too. */
    fun onUsbIntent(intent: Intent) {
        controller.cameraPlugged()
        camera.onUsbIntent(intent)
    }

    override fun onCleared() = controller.close()
}

/** Saves sessions as .pfs files in the app's external files, where the share sheet can reach them. */
private class FileSessionSaver(private val app: Application) : SessionSaver {
    override suspend fun save(header: String, log: String, frames: List<Frame>): SavedSession {
        val dir = File(app.getExternalFilesDir(null), "sessions").also { it.mkdirs() }
        val name = "polefaster-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".pfs"
        val file = File(dir, name)
        SessionFile.Writer(file.outputStream()).use { w ->
            w.log(System.currentTimeMillis(), header)
            w.log(System.currentTimeMillis(), log)
            frames.forEach { w.frame(it) }
        }
        return SavedSession(file.name, file.absolutePath)
    }
}
