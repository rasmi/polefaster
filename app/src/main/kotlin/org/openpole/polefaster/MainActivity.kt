package org.openpole.polefaster

import android.Manifest
import android.net.Uri
import android.provider.Settings
import android.content.Intent
import android.hardware.SensorManager
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import org.openpole.polefaster.ui.AlignScreen
import org.openpole.polefaster.ui.BarActions
import org.openpole.polefaster.ui.GuideScreen
import org.openpole.polefaster.ui.PoleFasterTheme
import org.openpole.polefaster.ui.SettingsActions
import org.openpole.polefaster.ui.SettingsSheet
import org.openpole.polefaster.ui.StepActions
import org.openpole.polefaster.ui.TestingActions
import org.openpole.polefaster.ui.TestingSheet

class MainActivity : ComponentActivity() {
    private val model: AlignViewModel by viewModels()
    private val vm get() = model.controller

    /** Set while the card's "Allow" asks, so a refusal Android no longer shows a prompt for opens the app's settings. */
    private var askedFromCard = false

    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) vm.refreshLocation()
        else if (askedFromCard && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
        askedFromCard = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        intent?.let { if (it.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) model.onUsbIntent(it) }
        // Location turns the error into altitude and azimuth: ask for it up front.
        if (savedInstanceState == null) askLocation()

        val steps = StepActions(
            useSimulator = vm::useSimulator, useCamera = vm::useCamera,
            startManual = vm::startManual, stopManual = vm::stopManual, undoTaps = vm::manualUndoTaps, chartMatched = vm::chartMatched,
            remeasureAxis = vm::remeasureAxis, restart = { vm.restart() },
            openSettings = { vm.showSettings(true) },
            fixLocation = ::fixLocation,
            simRotate = { d -> vm.simulator?.sim?.rotateRa(d) }, simBolts = { alt, az -> vm.simulator?.sim?.adjust(alt, az) },
        )
        val settings = SettingsActions(
            update = vm::updateSettings,
            useGps = ::askLocation,
            forgetAxis = vm::remeasureAxis,
            close = { vm.showSettings(false) },
        )
        val testing = TestingActions(
            useSimulator = { vm.useSimulator(); vm.showTesting(false) },
            useCamera = { vm.useCamera(); vm.showTesting(false) },
            saveSession = vm::saveSession,
            close = { vm.showTesting(false) },
        )

        setContent {
            val s by vm.ui.collectAsStateWithLifecycle()
            // Always dim, to keep dark-adapted eyes dark-adapted.
            LaunchedEffect(Unit) {
                window.attributes = window.attributes.apply { screenBrightness = 0.12f }
            }
            LaunchedEffect(s.savedSession) {
                val saved = s.savedSession ?: return@LaunchedEffect
                val f = File(saved.location)
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", f)
                val share = Intent(Intent.ACTION_SEND).setType("application/octet-stream")
                    .putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, "PoleFaster session ${f.name}")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(share, "Share the session"))
                vm.clearSavedSession()
            }
            PoleFasterTheme(night = s.settings.redNight) {
                if (s.showGuide) {
                    BackHandler { vm.showGuide(false) }
                    GuideScreen(BuildConfig.VERSION_NAME, onClose = { vm.showGuide(false) })
                } else {
                    AlignScreen(
                        s, steps,
                        onTap = vm::manualTap, onChartMove = vm::moveChart,
                        bar = BarActions(
                            info = { vm.showGuide(true) }, settings = { vm.showSettings(true) },
                            night = { vm.updateSettings { it.copy(redNight = !it.redNight) } },
                        ),
                    )
                    if (s.showSettings) SettingsSheet(s, settings)
                    if (s.showTesting) TestingSheet(s, testing)
                }
            }
        }
    }

    /** From the card: ask for permission, or open the settings when location is off. */
    private fun fixLocation() {
        if (!vm.hasLocationPermission()) { askedFromCard = true; askLocation() }
        else startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
    }

    private fun askLocation() {
        if (vm.hasLocationPermission()) vm.refreshLocation() else locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) model.onUsbIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        vm.onStart()
    }

    // Shaking the phone opens the testing tools.
    private val shake = ShakeDetector { vm.showTesting(true) }

    override fun onResume() {
        super.onResume()
        shake.start(getSystemService(SensorManager::class.java))
    }

    override fun onPause() {
        super.onPause()
        shake.stop()
    }

    override fun onStop() {
        super.onStop()
        // Leaving the app closes the camera; a fold or rotation does not.
        if (!isChangingConfigurations) vm.onStop()
    }
}
