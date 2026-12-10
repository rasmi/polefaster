// The page side of the WebUSB spike: Chrome's device chooser, the firmware load
// into the bare loader, and drawing the frames the USB worker sends back.
import * as P from './protocol.js';
import { Streamer } from './camera.js';

const $ = (id) => document.getElementById(id);
const t0 = performance.now();
const stamp = () => ((performance.now() - t0) / 1000).toFixed(3).padStart(8);

function log(text) {
  const el = $('log');
  el.value += `${stamp()}  ${text}\n`;
  el.scrollTop = el.scrollHeight;
}

function setState(text, kind = '', hint = '') {
  $('state').textContent = text;
  $('state').className = kind;
  $('hint').textContent = hint;
}

const numbers = {};
function show(key, value) {
  numbers[key] = value;
  $('stats').innerHTML = Object.entries(numbers).map(([k, v]) => `<tr><td>${k}</td><td>${v}</td></tr>`).join('');
}

// ---- firmware ------------------------------------------------------------------------------

let blocks = null;
function useHex(text, name) {
  blocks = P.parseIntelHex(text);
  const bytes = blocks.reduce((a, b) => a + b.data.length, 0);
  $('fw').textContent = `${name}: ${bytes.toLocaleString()} bytes in ${blocks.length} writes`;
  log(`firmware ${name}: ${bytes} bytes in ${blocks.length} blocks`);
}
fetch('openpole.hex').then((r) => (r.ok ? r.text() : Promise.reject(new Error(`HTTP ${r.status}`))))
  .then((t) => useHex(t, 'openpole.hex'))
  .catch((e) => { $('fw').textContent = `No openpole.hex next to this page (${e.message}). Choose one below.`; });
$('hexfile').onchange = async (e) => {
  const f = e.target.files[0];
  if (f) try { useHex(await f.text(), f.name); } catch (err) { log(`HEX file rejected: ${err.message}`); }
};

// ---- device handling -----------------------------------------------------------------------

let releasedAt = 0;          // when the loader was told to run OpenPole
let waitingForOpenPole = false;
let streaming = false;

async function loadFirmware(d) {
  // 0xA0 goes only to the bare loader. The FX2 answers it in silicon: sent to a running
  // OpenPole it would freeze the CPU and hang the camera on the bus (hw/INCIDENT-2026-12-08).
  if (!P.isStock(d)) throw new Error(`refusing to send 0xA0 to ${P.idOf(d)}`);
  if (!blocks) throw new Error('no firmware loaded yet');
  setState('Loading OpenPole…');
  const tStart = performance.now();
  await d.open();
  if (d.configuration === null) await d.selectConfiguration(1);
  try { await d.claimInterface(0); } catch (e) { log(`claimInterface(0) on the loader failed, carrying on: ${e.message}`); }
  const write = async (addr, data) => {
    const r = await d.controlTransferOut({ requestType: 'vendor', recipient: 'device', request: P.REQ_FIRMWARE_LOAD, value: addr, index: 0 }, data);
    if (r.status !== 'ok' || r.bytesWritten !== data.length) throw new Error(`write at 0x${addr.toString(16)} failed: ${r.status}`);
  };
  await write(P.CPUCS, Uint8Array.of(1));               // hold the 8051 in reset
  for (const b of blocks) await write(b.address, b.data);
  const tWritten = performance.now();
  releasedAt = performance.now();
  // Releasing reset makes the camera drop off the bus, so this write may report an error.
  await write(P.CPUCS, Uint8Array.of(0)).catch((e) => log(`release write reported "${e.message}" (expected: the camera drops off the bus)`));
  try { await d.close(); } catch (_) { /* already gone */ }
  show('Firmware load', `${(tWritten - tStart).toFixed(0)} ms`);
  log(`firmware written in ${(tWritten - tStart).toFixed(0)} ms; waiting for OpenPole to enumerate`);
  waitingForOpenPole = true;
  setState('Waiting for OpenPole…', '', 'The camera restarts with the new firmware. Chrome treats it as a new device.');
  // Try the second chooser straight away, in case the click that started all this still counts.
  log(`page still has user activation: ${navigator.userActivation?.isActive}`);
  try {
    const d2 = await navigator.usb.requestDevice({ filters: P.OPENPOLE });
    log(`second chooser opened without another click; picked ${P.idOf(d2)} ${((performance.now() - releasedAt) / 1000).toFixed(2)} s after release`);
    await handle(d2);
  } catch (e) {
    log(`second chooser needs a click (${e.name}: ${e.message})`);
    if (!streaming) {
      $('connect2').hidden = false;
      setState('Click "Connect OpenPole"', '', 'Pick the OpenPole camera in Chrome\'s list. It appears within a second or two of the load.');
    }
  }
}

async function handle(d) {
  log(`device ${P.idOf(d)} "${d.manufacturerName ?? ''} ${d.productName ?? ''}" serial ${d.serialNumber ? `"${d.serialNumber}"` : 'none'}`);
  show('Device', `${P.idOf(d)} ${d.productName ?? ''}`);
  if (P.isStock(d)) return loadFirmware(d);
  if (P.isQhy(d)) {
    setState("QHY's firmware is running", 'bad', 'Unplug the PoleMaster, wait a minute, and plug it back in.');
    return;
  }
  if (P.isOpenPole(d)) {
    if (waitingForOpenPole && releasedAt) show('Release to OpenPole picked', `${((performance.now() - releasedAt) / 1000).toFixed(2)} s`);
    waitingForOpenPole = false;
    $('connect2').hidden = true;
    return startStream(d);
  }
}

// ---- streaming -----------------------------------------------------------------------------

let worker = null;
let local = null;        // the Streamer, when reading on the page
let latest = null;       // newest frame waiting to be drawn
let framesDrawn = 0;

function settings() {
  return { exposureMs: +$('exp').value, gain: +$('gain').value, queued: +$('queued').value, readSize: +$('readSize').value };
}

const callbacks = {
  log,
  status: (s) => {
    show('Firmware date', s.firmwareDate);
    show('USB speed', s.highSpeed ? 'high (480 Mb/s)' : 'full (12 Mb/s): use another port or cable');
    show('Sensor ready', s.sensorReady ? 'yes' : 'no');
    show('Camera GUID', s.guid);
  },
  stats: (s) => {
    show('Frames/s', s.fps.toFixed(2));
    show('Frames good / dropped', `${s.good} / ${s.dropped}`);
    show('USB data', `${s.mbps.toFixed(2)} MB/s`);
    show('Longest wait between reads', `${s.maxGapMs.toFixed(0)} ms`);
    show('Reads in flight', s.inFlight);
    show('Frames drawn', framesDrawn);
  },
  frame: (px, meta) => { latest = { px, meta }; requestAnimationFrame(draw); },
  stopped: (reason) => {
    streaming = false; local = null;
    $('stop').disabled = true; $('apply').disabled = true; $('connect').disabled = false;
    log(`stream stopped: ${reason}`);
    if (!/unplugged|stopped|restarting/.test(reason)) setState('Stream stopped', 'bad', reason);
  },
};

async function startStream(d) {
  const s = settings();
  streaming = true;
  $('stop').disabled = false; $('apply').disabled = false; $('connect').disabled = true;
  setState('Starting the stream…');
  const where = $('useWorker').checked ? 'worker' : 'page';
  show('Reading in', where);
  if (where === 'worker') {
    if (!worker) {
      worker = new Worker('worker.js', { type: 'module' });
      worker.onmessage = ({ data: m }) => {
        if (m.type === 'log') log(m.text);
        else if (m.type === 'error') {
          log(`worker error: ${m.text}`);
          if (streaming) callbacks.stopped(`error: ${m.text}`);
          setState('Error', 'bad', m.text);
        }
        else if (m.type === 'ready') log(`USB worker ready; WebUSB in the worker: ${m.usb}`);
        else if (m.type === 'frame') callbacks.frame(new Uint8Array(m.pixels), m.meta);
        else callbacks[m.type]?.(m[m.type] ?? m.reason);
      };
    }
    worker.postMessage({ cmd: 'start', ...s });
  } else {
    local = new Streamer(d, callbacks, s);
    try { await local.start(s.exposureMs, s.gain); } catch (e) { log(`start failed: ${e.message}`); setState('Error', 'bad', e.message); }
  }
  setState('Streaming', 'good', 'The first frame arrives after one exposure.');
}

// ---- drawing -------------------------------------------------------------------------------

const ctx = $('view').getContext('2d');
const image = ctx.createImageData(P.WIDTH, P.HEIGHT);
const lut = new Uint8ClampedArray(256);

function draw() {
  if (!latest) return;
  const { px, meta } = latest;
  latest = null;
  const t = performance.now();
  let lo = 0, hi = 255;
  if ($('stretch').checked) {
    const hist = new Uint32Array(256);
    for (let i = 0; i < px.length; i += 37) hist[px[i]]++;
    const n = Math.ceil(px.length / 37);
    let acc = 0;
    for (lo = 0; lo < 255 && (acc += hist[lo]) < n * 0.005; lo++);
    acc = 0;
    for (hi = 255; hi > lo + 8 && (acc += hist[hi]) < n * 0.0005; hi--);
  }
  for (let v = 0; v < 256; v++) lut[v] = ((v - lo) * 255) / Math.max(1, hi - lo);
  const out = image.data;
  for (let i = 0, j = 0; i < px.length; i++, j += 4) {
    const g = lut[px[i]];
    out[j] = g; out[j + 1] = g; out[j + 2] = g; out[j + 3] = 255;
  }
  ctx.putImageData(image, 0, 0);
  framesDrawn++;
  show('Last frame', `#${meta.seq}, ${meta.exposureUs / 1000} ms, gain ${meta.gain}, drawn in ${(performance.now() - t).toFixed(1)} ms`);
}

// ---- buttons and events --------------------------------------------------------------------

async function choose(filters) {
  try {
    const d = await navigator.usb.requestDevice({ filters });
    await handle(d);
  } catch (e) {
    if (e.name === 'NotFoundError') log('chooser closed without a device');
    else { log(`error: ${e.message}`); setState('Error', 'bad', e.message); }
  }
}

$('connect').onclick = () => choose(P.FILTERS);
$('connect2').onclick = () => choose(P.OPENPOLE);
$('stop').onclick = () => { worker ? worker.postMessage({ cmd: 'stop' }) : local?.stop('stopped'); setState('Stopped'); };
$('apply').onclick = () => {
  const s = settings();
  if (worker && $('useWorker').checked) worker.postMessage({ cmd: 'settings', ...s });
  else local?.setExposure(s.exposureMs, s.gain);
};
$('copy').onclick = async () => {
  const text = `${$('log').value}\n${Object.entries(numbers).map(([k, v]) => `${k}: ${v}`).join('\n')}\n`;
  await navigator.clipboard.writeText(text);
  $('copied').textContent = 'Copied';
  setTimeout(() => { $('copied').textContent = ''; }, 2000);
};

// Keep the page busy on purpose, to see whether reads keep up.
setInterval(() => {
  if (!$('stress').checked) return;
  const end = performance.now() + 300;
  while (performance.now() < end) { /* spin */ }
}, 1000);

log(navigator.userAgent);
if (!window.isSecureContext) setState('This page needs HTTPS', 'bad');
else if (!navigator.usb) setState('This browser has no WebUSB', 'bad', 'Use Chrome, Edge or another Chromium browser.');
else {
  navigator.usb.addEventListener('connect', ({ device: d }) => {
    log(`connect event: ${P.idOf(d)}${releasedAt ? `, ${((performance.now() - releasedAt) / 1000).toFixed(2)} s after release` : ''}`);
    if (P.isOpenPole(d) && !streaming) handle(d);
  });
  navigator.usb.addEventListener('disconnect', ({ device: d }) => {
    log(`disconnect event: ${P.idOf(d)}`);
    if (P.isOpenPole(d) && streaming) {
      local?.stop('unplugged');
      setState('Camera unplugged', 'bad', 'Leave it unplugged for a minute before plugging it back in: after a short unplug it may not come back.');
    }
  });
  // A camera granted earlier and still running OpenPole (say, after reloading this page) streams straight away.
  navigator.usb.getDevices().then((ds) => {
    log(`granted devices on load: ${ds.map(P.idOf).join(', ') || 'none'}`);
    const op = ds.find(P.isOpenPole);
    if (op) handle(op);
  });
}
