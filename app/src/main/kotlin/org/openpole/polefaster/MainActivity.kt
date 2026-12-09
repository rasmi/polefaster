package org.openpole.polefaster

import android.Manifest
import android.content.Intent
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
import org.openpole.polefaster.ui.AlignScreen
import org.openpole.polefaster.ui.GuideScreen
import org.openpole.polefaster.ui.PoleFasterTheme
import org.openpole.polefaster.ui.SettingsActions
import org.openpole.polefaster.ui.SettingsSheet
import org.openpole.polefaster.ui.StepActions

class MainActivity : ComponentActivity() {
    private val vm: AlignViewModel by viewModels()

    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) vm.refreshLocation()
    }

    private val openSession = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.replay(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC // the volume keys set the tone's volume
        intent?.let { if (it.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) vm.onUsbIntent(it) }
        // Location turns the error into altitude and azimuth: ask for it up front.
        if (savedInstanceState == null) askLocation()

        val steps = StepActions(
            useSimulator = vm::useSimulator, useCamera = vm::useCamera,
            startManual = vm::startManual, stopManual = vm::stopManual, undoTaps = vm::manualUndoTaps, chartMatched = vm::chartMatched,
            remeasureAxis = vm::remeasureAxis, keepAdjusting = { vm.keepAdjusting() }, restart = { vm.restart() },
            openSettings = { vm.showSettings(true) },
            simRotate = { d -> vm.simulator?.sim?.rotateRa(d) }, simBolts = { alt, az -> vm.simulator?.sim?.adjust(alt, az) },
        )
        val settings = SettingsActions(
            update = vm::updateSettings,
            useGps = ::askLocation,
            useSimulator = { vm.useSimulator(); vm.showSettings(false) },
            useCamera = { vm.useCamera(); vm.showSettings(false) },
            replay = { openSession.launch(arrayOf("*/*")); vm.showSettings(false) },
            saveSession = vm::saveSession,
            forgetAxis = vm::remeasureAxis,
            close = { vm.showSettings(false) },
        )

        setContent {
            val s by vm.ui.collectAsStateWithLifecycle()
            LaunchedEffect(s.settings.dimScreen) {
                window.attributes = window.attributes.apply {
                    screenBrightness = if (s.settings.dimScreen) 0.12f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
            }
            LaunchedEffect(s.savedSession) {
                val f = s.savedSession ?: return@LaunchedEffect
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
                    GuideScreen(onClose = { vm.showGuide(false) })
                } else {
                    AlignScreen(
                        s, steps,
                        onTap = vm::manualTap, onChartMove = vm::moveChart,
                        onInfo = { vm.showGuide(true) }, onSettings = { vm.showSettings(true) },
                    )
                    if (s.showSettings) SettingsSheet(s, settings)
                }
            }
        }
    }

    private fun askLocation() {
        if (vm.hasLocationPermission()) vm.refreshLocation() else locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) vm.onUsbIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        vm.onStart()
    }

    override fun onStop() {
        super.onStop()
        // Leaving the app closes the camera; a fold or rotation does not.
        if (!isChangingConfigurations) vm.onStop()
    }
}
