# PoleFaster for the web

The Android app's screens and alignment flow (the `ui` and `core` modules),
compiled to WebAssembly and drawn with Compose for Web. What differs from
Android is only how it reaches the device:

| | Android | Web |
| --- | --- | --- |
| Camera | USB host API (`usb` module) | WebUSB, reads in a worker (`WebCamera.kt`, `site/usb-core.mjs`) |
| Firmware load and start | `PoleMasterControl` in `core` | the same |
| Location | LocationManager | Geolocation API |
| Settings | SharedPreferences | localStorage, same keys |
| Cues while turning bolts | vibration | short tones, plus vibration on phones |
| Saved sessions | share sheet | a `.pfs` download, same format |
| Screen on | FLAG_KEEP_SCREEN_ON | Screen Wake Lock |
| Testing tools | shake | shake, or the T key |

## The camera in a browser

Chrome opens only devices the user picks in its chooser, and only from a
click. On plug-in the PoleMaster is the bare loader (1618:0940, which Chrome
lists as "Unknown device [1618:0940]"): **Connect camera** opens the chooser,
the app loads OpenPole into the camera's RAM and the camera comes back as
OpenPole (1209:0001, listed as "QHY-PoleMaster"), which to Chrome is a new
device. The app opens the chooser again straight away, which works while the
first click still counts; if Chrome wants a new click, the card asks for one.
After a page reload with the camera still running OpenPole, it streams with no
click. The loader request (0xA0) only ever goes to 1618:0940
(`PoleMasterControl` checks).

The worker (`site/usb-worker.mjs`, logic in `site/usb-core.mjs`) owns the
open device: it keeps 100 reads of 16 KB queued and posts each one to the
page in order, where the shared `FrameStream` rebuilds the frames. The page
sends the control transfers through it.

WebUSB is in Chrome and Edge (and other Chromium browsers) on macOS, Windows,
Linux, ChromeOS and Android; not in Firefox or Safari, where the app still
runs the simulated sky. On Linux the device nodes need a udev rule; on
Windows the camera needs the WinUSB driver (Zadig): both are untested.

## Building and running

```
./gradlew :web:webSite
```

builds the site into `web/build/site`. It still needs two files from outside
Gradle, as `pages.yml` adds them:

- `openpole.hex`, the firmware (`./gradlew :usb:buildFirmware` puts it in
  `usb/build/generated/firmware/`);
- `js-joda.esm.js` from `@js-joda/core@3.2.0` on npm, which kotlinx-datetime
  imports and `index.html` maps by name (there is no bundler).

Then serve the folder over HTTP (any static server) and open it in Chrome.
WebUSB, the wake lock and the offline cache need a secure context:
`https://`, or `http://localhost`. For a deploy, `node web/tools/make-sw.mjs
<site>` fills in the offline cache's file list and version.

## Tests

- `node web/test/usb-core.test.mjs`: the worker's code against a fake
  PoleMaster (`test/fake-camera.mjs`).
- `node web/test/e2e.mjs <site> [screenshot folder]`: the built app in
  headless Chromium with the fake camera: firmware load, the second chooser,
  streaming, saving a session, unplugging, and a reload with OpenPole
  running. Needs Playwright; `CHROME_CHANNEL=chrome` uses an installed Chrome.
