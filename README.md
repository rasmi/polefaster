# PoleFaster

Fast, simple polar alignment with the QHY PoleMaster, on an Android phone or
in Chrome on a computer ([rasmi.github.io/polefaster](https://rasmi.github.io/polefaster/)).

Plug the PoleMaster into your phone and PoleFaster shows the sky, finds the
celestial pole by recognising the stars, finds your mount's RA axis from one
rotation, and then tells you which bolt to turn and how far until you're
aligned. No star picking, no templates to rotate, no yearly tables that run out.
It works fully offline and needs no Google Play Services.

## How it works

- **Camera.** The PoleMaster is a Cypress FX2 USB camera. PoleFaster loads
  [OpenPole](https://github.com/rasmi/openpole), an open firmware, into the
  camera's RAM at every plug-in (it never writes the camera's EEPROM), then
  streams 1280 × 960 frames over Android's USB host API. OpenPole stays in
  RAM until the camera is unplugged; after that it is stock again.
- **Finding the pole.** Each frame's stars are detected and matched against a
  bundled catalog of about 10,000 Hipparcos stars around both poles
  (triangle matching, then a least-squares fit with lens distortion). The
  pole for tonight comes from the IAU 2006/2000 precession-nutation model,
  with proper motion and aberration applied to the stars; it is checked
  against ERFA in the tests.
- **Finding the axis.** You rotate the mount in RA and hold still; the pixel
  that stays fixed in the Earth's frame between the two solved frames is the
  axis. It is saved for later nights.
- **Guiding.** The error between the axis and the pole is split into
  altitude and azimuth using your location (from GPS via Android's own
  location service, or typed in), updated with every frame. A light tick
  says a turn helped, a heavier click says it made things worse, and a
  buzz says you're there.

If the sky can't be recognised (haze, bright moon), a manual mode uses three
taps on one star for the axis and a catalog star chart that you line up by hand.

## Building

You need JDK 17 or newer, the Android SDK, and SDCC 4.2.0 for the firmware
(`apt install sdcc` on Debian 12 or Ubuntu 24.04).

```
git clone --recurse-submodules https://github.com/rasmi/polefaster
cd polefaster
./gradlew :core:jvmTest :app:assembleDebug
```

The `buildFirmware` task builds OpenPole from the `openpole` submodule and
bundles the HEX file in the APK. Without SDCC, pass a prebuilt one:
`-Ppolefaster.firmwareHex=path/to/openpole.hex`. The USB ID the firmware
reports is set with `-Ppolefaster.usbVid` / `-Ppolefaster.usbPid`
(default 1209:0001, the pid.codes test ID; 1209:8915 once assigned).

The core tests also run as WebAssembly in Node.js 22 or newer:
`./gradlew :core:wasmJsNodeTest`.

`./gradlew :app:testDebugUnitTest` renders the main screens from simulated
sessions into `app/build/screenshots`.

### The web app

The same screens and alignment flow run in the browser, with the camera over
WebUSB. `./gradlew :web:webSite` builds the site into `web/build/site`; see
[web/README.md](web/README.md) for what it needs added before serving, and
for its tests. `pages.yml` builds, tests and publishes it to GitHub Pages.

## Layout

| Module | What it is |
|--------|------------|
| `core` | Kotlin Multiplatform (JVM and WebAssembly): USB protocol and frame assembly, star detection, catalog, sky model, plate solver, axis fit, the alignment flow, a sky simulator and session recording. Tested on a laptop. |
| `ui` | Compose Multiplatform (Android and WebAssembly): the screens and the alignment controller, shared by both apps. |
| `usb` | The PoleMaster driver for Android's USB host API, and the firmware build. |
| `app` | The Android app: a thin shell around `ui`, with Android's USB, location, settings and haptics. |
| `web` | The web app: `ui` in the browser, with the camera over WebUSB (in a worker), and the browser's location, storage, sound and offline cache. |
| `openpole` | The firmware, as a git submodule. |
| `spike` | Throwaway pages from planning the web version: a WebUSB test, a solver benchmark (`:spike-bench`) and a bare Compose for Web page (`:spike-compose`). Published under `usb/`, `bench/` and `compose/` next to the web app. |
| `tools/build_catalog.py` | Rebuilds `core/src/commonMain/resources/polefaster/stars.bin` from the Hipparcos catalogue. |

## Testing without a camera

Shake the phone to open the testing tools. *Try a simulated sky* runs the
whole flow on a simulated, badly aligned mount, with buttons to rotate RA and
turn the bolts (it is also offered when no PoleMaster is plugged in, and
plugging one in goes back to the camera). *Save session* writes the recent
frames and log to a file you can share.
The core tests run whole
simulated sessions in both hemispheres and check the final error against the
simulator's ground truth.

## Releases

Pushing a `v*` tag builds a signed APK and attaches it to a GitHub release
(see `.github/workflows/release.yml` for the signing secrets). For F-Droid,
`fdroid/org.openpole.polefaster.yml` is a draft build recipe and
`fastlane/` holds the store text.

## Credits

Star positions from the Hipparcos Catalogue (ESA, 1997), via NASA HEASARC.
QHY and PoleMaster are trademarks of QHYCCD; this project is not affiliated
with them, and contains none of QHY's software.

## License

MIT
