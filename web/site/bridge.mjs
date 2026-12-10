// The browser services the Kotlin app calls, gathered on globalThis.polefaster
// before the app starts: the camera (Chrome's chooser here, the reads in the
// USB worker), the wake lock, sound cues, location, storage and downloads.
import { FILTERS, OPENPOLE, kindOf, pick } from './usb-ids.mjs';

const usb = globalThis.navigator?.usb;

// ---- the USB worker -------------------------------------------------------------------------

let worker = null;
let nextId = 1;
const pending = new Map();
let onData = null;
let onLost = null;
let onLog = (text) => console.log(`[usb] ${text}`);

function ensureWorker() {
  if (worker) return worker;
  // Tests swap in a fake camera running in the page (see web/test).
  worker = globalThis.polefasterTestWorker?.() ?? new Worker(new URL('./usb-worker.mjs', import.meta.url), { type: 'module' });
  worker.onmessage = ({ data: m }) => {
    switch (m.type) {
      case 'data': onData?.(new DataView(m.buf, m.off, m.n), m.n); break;
      case 'lost': onLost?.(m.message ?? 'lost'); break;
      case 'log': onLog(m.text); break;
      case 'reply': {
        const p = pending.get(m.id);
        pending.delete(m.id);
        if (p) (m.error !== undefined ? p.reject(new Error(m.error)) : p.resolve(m.value));
        break;
      }
    }
  };
  worker.onerror = (e) => {
    const err = new Error(`USB worker failed: ${e.message ?? e}`);
    for (const p of pending.values()) p.reject(err);
    pending.clear();
    worker = null;
  };
  return worker;
}

function call(op, args = {}, transfer = []) {
  const w = ensureWorker();
  const id = nextId++;
  return new Promise((resolve, reject) => {
    pending.set(id, { resolve, reject });
    w.postMessage({ id, op, ...args }, transfer);
  });
}

const camera = {
  supported: () => !!usb,

  /**
   * Chrome's chooser. Resolves the kind picked ('openpole', 'stock', 'qhy'), '' if the
   * chooser was closed, or 'click' if the page needs a fresh click to open it.
   */
  async request(onlyOpenPole) {
    try {
      return kindOf(await usb.requestDevice({ filters: onlyOpenPole ? OPENPOLE : FILTERS }));
    } catch (e) {
      if (e.name === 'NotFoundError') return '';
      if (e.name === 'SecurityError') return 'click';
      throw e;
    }
  },

  /** The kind of camera this page may already open, or ''. */
  async granted() {
    const d = pick(await usb.getDevices());
    return d ? kindOf(d) : '';
  },

  /** Opens the granted camera of this kind in the worker; resolves { vendorId, productId, packetSize }. */
  open: (kind) => call('open', { kind }),

  controlOut(request, value, index, bytes) {
    return call('controlOut', { request, value, index, data: bytes.buffer }, [bytes.buffer]);
  },

  /** Resolves a DataView of what came back, or null. */
  async controlIn(request, value, index, length) {
    const buf = await call('controlIn', { request, value, index, length });
    return buf ? new DataView(buf) : null;
  },

  /** Starts the reads; data(view, length) hears every one in order, lost(message) a failure. */
  stream(queued, readSize, data, lost) {
    onData = data;
    onLost = lost;
    return call('stream', { queued, readSize });
  },

  close() {
    onData = null;
    onLost = null;
    return worker ? call('close') : Promise.resolve(true);
  },

  /** change(kind, connected) for each of our cameras that this page may open coming or going. */
  watch(change) {
    if (!usb) return;
    usb.addEventListener('connect', (e) => { const k = kindOf(e.device); if (k) change(k, true); });
    usb.addEventListener('disconnect', (e) => { const k = kindOf(e.device); if (k) change(k, false); });
  },

  log(fn) { onLog = fn; },
};

// ---- keeping the screen on ------------------------------------------------------------------

let wantAwake = false;
let lock = null;
async function takeLock() {
  if (!wantAwake || lock || document.visibilityState !== 'visible' || !navigator.wakeLock) return;
  try {
    lock = await navigator.wakeLock.request('screen');
    lock.addEventListener('release', () => { lock = null; });
  } catch (_) { /* refused, e.g. on battery saver: the screen may sleep */ }
}
document.addEventListener('visibilitychange', takeLock);
function keepAwake(on) {
  wantAwake = on;
  if (on) takeLock();
  else if (lock) { lock.release().catch(() => {}); lock = null; }
}

// ---- cues while turning the bolts --------------------------------------------------------------

let audio = null;
// Browsers start sound only after a click, so the first click anywhere wakes it.
addEventListener('pointerdown', () => {
  audio ??= new AudioContext();
  if (audio.state === 'suspended') audio.resume();
}, { capture: true });

function tone(freq, start, length, volume = 0.08) {
  const t = audio.currentTime + start;
  const osc = audio.createOscillator();
  const gain = audio.createGain();
  osc.frequency.value = freq;
  gain.gain.setValueAtTime(0, t);
  gain.gain.linearRampToValueAtTime(volume, t + 0.01);
  gain.gain.exponentialRampToValueAtTime(0.0001, t + length);
  osc.connect(gain).connect(audio.destination);
  osc.start(t);
  osc.stop(t + length + 0.02);
}

/** 'better': a light high tick; 'worse': a lower, longer one; 'arrived': three rising notes. Phones also buzz. */
function cue(kind) {
  const buzz = { better: 15, worse: [40], arrived: [60, 80, 60, 80, 160] }[kind];
  try { navigator.vibrate?.(buzz); } catch (_) { /* not allowed before a click */ }
  if (!audio || audio.state !== 'running') return;
  if (kind === 'better') tone(1320, 0, 0.06);
  else if (kind === 'worse') tone(330, 0, 0.14);
  else if (kind === 'arrived') { tone(660, 0, 0.12); tone(880, 0.14, 0.12); tone(1320, 0.28, 0.3); }
}

// ---- location ---------------------------------------------------------------------------------

let permission = 'prompt';
const permissionWatchers = [];
navigator.permissions?.query({ name: 'geolocation' }).then((s) => {
  permission = s.state;
  s.onchange = () => { permission = s.state; permissionWatchers.forEach((f) => f()); };
  permissionWatchers.forEach((f) => f());
}).catch(() => {});

const location = {
  /** 'granted', 'prompt' or 'denied'. */
  permission: () => permission,
  onPermission(f) { permissionWatchers.push(f); },
  /** fix(lat, lon, accuracyMetres) for each fix, error(text) on failure; returns the watch id. */
  watch(fix, error) {
    if (!navigator.geolocation) { error('this browser has no location'); return -1; }
    return navigator.geolocation.watchPosition(
      (p) => fix(p.coords.latitude, p.coords.longitude, p.coords.accuracy),
      (e) => error(`${e.code === 1 ? 'not allowed' : e.code === 2 ? 'unavailable' : 'timed out'}: ${e.message}`),
      { enableHighAccuracy: true, maximumAge: 10 * 60_000 },
    );
  },
  stop(id) { if (id >= 0) navigator.geolocation?.clearWatch(id); },
  /** Asks once, which shows the browser's prompt; done(true) if allowed. */
  ask(done) {
    if (!navigator.geolocation) { done(false); return; }
    navigator.geolocation.getCurrentPosition(() => done(true), (e) => done(e.code !== 1), { maximumAge: 10 * 60_000, timeout: 60_000 });
  },
};

// ---- sessions ---------------------------------------------------------------------------------

/** zlib-wrapped deflate, the same as java.util.zip.Deflater, which session files use for pixels. */
async function deflate(bytes) {
  const s = new Blob([bytes]).stream().pipeThrough(new CompressionStream('deflate'));
  return new Uint8Array(await new Response(s).arrayBuffer());
}

/** Saves parts (Uint8Arrays) as one file in the browser's downloads. */
function download(name, parts) {
  const url = URL.createObjectURL(new Blob(parts, { type: 'application/octet-stream' }));
  const a = document.createElement('a');
  a.href = url;
  a.download = name;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 60_000);
  return url;
}

// ---- shaking the phone opens the testing tools, as on Android ------------------------------------

function onShake(f) {
  const samples = [];
  let last = -Infinity;
  addEventListener('devicemotion', (e) => {
    const a = e.accelerationIncludingGravity;
    if (!a || a.x === null) return;
    const t = e.timeStamp;
    samples.push([t, a.x * a.x + a.y * a.y + a.z * a.z > 13 * 13]);
    while (samples.length && t - samples[0][0] > 500) samples.shift();
    const busy = samples.filter((s) => s[1]).length;
    if (t - samples[0][0] >= 250 && busy * 4 >= samples.length * 3 && t - last > 1500) {
      last = t;
      samples.length = 0;
      f();
    }
  });
}

globalThis.polefaster = { camera, keepAwake, cue, location, deflate, download, onShake };
