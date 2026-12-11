package org.openpole.polefaster.web

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import kotlinx.browser.document
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import org.openpole.polefaster.AlignController
import org.openpole.polefaster.core.protocol.HexBlock
import org.openpole.polefaster.core.protocol.IntelHex
import org.openpole.polefaster.core.sky.Catalog
import org.openpole.polefaster.core.source.SourceState
import org.openpole.polefaster.ui.AlignScreen
import org.openpole.polefaster.ui.BarActions
import org.openpole.polefaster.ui.GuideScreen
import org.openpole.polefaster.ui.PoleFasterTheme
import org.openpole.polefaster.ui.SettingsActions
import org.openpole.polefaster.ui.SettingsSheet
import org.openpole.polefaster.ui.StepActions
import org.openpole.polefaster.ui.TestingActions
import org.openpole.polefaster.ui.TestingSheet
import org.openpole.polefaster.ui.useSkyFont

/**
 * The web app: loads the font and the star catalog, then shows the same
 * screens as the Android app, driven by the same AlignController, with the
 * camera over WebUSB and the browser's own location, storage and sound.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    val scope = MainScope()
    scope.launch {
        // Inter, as on Android. Bundled, so text looks right offline.
        useSkyFont(viewBytes(fetchBytes("inter.ttf").await()))
        val stars = viewBytes(fetchBytes("stars.bin").await())
        start(scope, stars)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private fun start(scope: kotlinx.coroutines.CoroutineScope, stars: ByteArray) {
    // The firmware is fetched now, so it's ready when a camera is plugged in, and fetched again
    // on its own if the network drops. A failed fetch is started afresh on the next try.
    var firmware: Deferred<List<HexBlock>>? = null
    fun firmwareLoad() = firmware?.takeUnless { it.isCancelled }
        ?: scope.async { retrying { IntelHex.parse(fetchText("openpole.hex").await<JsString>().toString()) } }.also { firmware = it }
    firmwareLoad()
    var log: AlignController? = null
    val camera = WebCamera(scope, firmware = { firmwareLoad().await() }, note = { line -> log?.note(line) })
    val vm = AlignController(
        scope, { Catalog.parse(stars) }, camera,
        WebSettingsStore(), WebLocation(), WebFeedback(), DownloadSessionSaver(), WEB_VERSION,
    )
    log = vm
    onLocationPermission { vm.refreshLocation() }
    // Location turns the error into altitude and azimuth: ask for it up front, as Android does.
    askLocation { vm.refreshLocation() }
    onShake { vm.showTesting(true) }
    onKey { key ->
        when (key) {
            "t", "T" -> vm.showTesting(true)
            "Escape" -> { vm.showGuide(false); vm.showSettings(false); vm.showTesting(false) }
        }
    }

    // Where the browser asks: the button that asks for location, or the settings to type one in.
    val fixLocation = {
        if (locationPermission() == "denied") vm.showSettings(true)
        else askLocation { vm.refreshLocation() }
    }
    val steps = StepActions(
        useSimulator = vm::useSimulator, useCamera = vm::useCamera,
        startManual = vm::startManual, stopManual = vm::stopManual, undoTaps = vm::manualUndoTaps, chartMatched = vm::chartMatched,
        remeasureAxis = vm::remeasureAxis, restart = { vm.restart() },
        openSettings = { vm.showSettings(true) },
        fixLocation = fixLocation,
        simRotate = { d -> vm.simulator?.sim?.rotateRa(d) }, simBolts = { alt, az -> vm.simulator?.sim?.adjust(alt, az) },
        connectCamera = if (camera.supported) ({ vm.cameraPlugged(); camera.connect() }) else null,
        openSetup = { openPage("setup.html") },
    )
    val settings = SettingsActions(
        update = vm::updateSettings,
        useGps = fixLocation,
        forgetAxis = vm::remeasureAxis,
        close = { vm.showSettings(false) },
    )
    val testing = TestingActions(
        useSimulator = { vm.useSimulator(); vm.showTesting(false) },
        useCamera = { vm.useCamera(); vm.showTesting(false) },
        saveSession = vm::saveSession,
        close = { vm.showTesting(false) },
    )
    vm.onStart()

    ComposeViewport(document.body!!, configure = { fontFallbackUrl = null }) {
        val s by vm.ui.collectAsState()
        // Keep the screen on while the sky is showing, as the Android app does.
        LaunchedEffect(s.source is SourceState.Streaming) { keepAwake(s.source is SourceState.Streaming) }
        // The saver has already put the file in the downloads.
        LaunchedEffect(s.savedSession) { if (s.savedSession != null) vm.clearSavedSession() }
        PoleFasterTheme(night = s.settings.redNight) {
            if (s.showGuide) {
                GuideScreen(WEB_VERSION, onClose = { vm.showGuide(false) }, plugInto = "this computer")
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

/** Runs [block], trying again after 0.5, 1 and 2 seconds if it throws. */
private suspend fun <T> retrying(block: suspend () -> T): T {
    var wait = 500L
    repeat(3) {
        try { return block() } catch (e: Throwable) { delay(wait); wait *= 2 }
    }
    return block()
}
    document.getElementById("loading")?.remove()
}
