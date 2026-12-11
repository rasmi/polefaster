// A fake PoleMaster behind a fake navigator.usb, for testing the web app's
// camera code without a camera. It behaves like the real one as far as the
// app can tell: the bare loader takes the 0xA0 writes and, once released,
// drops off the bus and comes back as OpenPole, a new device the page has no
// grant for; OpenPole answers D2 and D1 and streams frames as whole 512-byte
// packets followed by a 5-byte marker, one frame per exposure.

const STOCK = { vendorId: 0x1618, productId: 0x0940 };
const OPENPOLE = { vendorId: 0x1209, productId: 0x0001 };
const W = 1280, H = 960, FRAME = W * H;

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const matches = (d, filters) => filters.some((f) => f.vendorId === d.vendorId && (f.productId === undefined || f.productId === d.productId));
const usbError = (name, text) => (typeof DOMException === 'function' ? new DOMException(text, name) : Object.assign(new Error(text), { name }));

/** A star field: a dim noisy background and a few dozen stars of different brightness. */
function starField(seed) {
  let s = seed >>> 0 || 1;
  const rnd = () => ((s = (s * 1664525 + 1013904223) >>> 0) / 4294967296);
  const px = new Uint8Array(FRAME);
  for (let i = 0; i < FRAME; i++) px[i] = 8 + ((rnd() * 6) | 0);
  for (let k = 0; k < 60; k++) {
    const cx = 40 + rnd() * (W - 80), cy = 40 + rnd() * (H - 80), peak = 40 + rnd() * 200;
    for (let y = -4; y <= 4; y++) for (let x = -4; x <= 4; x++) {
      const i = ((cy + y) | 0) * W + ((cx + x) | 0);
      px[i] = Math.min(255, px[i] + peak * Math.exp(-(x * x + y * y) / 2.2));
    }
  }
  return px;
}

class FakeDevice {
  constructor(usb, id, kind) {
    Object.assign(this, id);
    this.usb = usb;
    this.kind = kind;
    this.opened = false;
    this.configuration = null;
    this.serialNumber = undefined;
    // As the real ones report: the bare loader has no strings; OpenPole calls itself QHY-PoleMaster.
    this.manufacturerName = kind === 'stock' ? undefined : 'OpenPole';
    this.productName = kind === 'stock' ? undefined : 'QHY-PoleMaster';
    this.gone = false;
    this.tail = Promise.resolve();
    // OpenPole
    this.sensorReady = false;
    this.streaming = false;
    this.exposureUs = 1_000_000;
    this.gain = 0;
    this.offset = 0;
    this.nextFrameAt = 0;
    this.frameNo = 0;
    this.frame = null;
    this.commands = [];
  }

  check() { if (this.gone) throw usbError('NotFoundError', 'The device was disconnected.'); }
  async open() {
    this.check();
    if (this.usb.openFails) throw usbError('SecurityError', 'Access denied.');
    this.opened = true;
  }
  async close() { this.opened = false; }
  async selectConfiguration() {
    this.check();
    this.configuration = { interfaces: [{ alternate: { endpoints: [{ direction: 'in', type: 'bulk', endpointNumber: 2, packetSize: 512 }] } }] };
  }
  async claimInterface() { this.check(); if (!this.opened) throw usbError('InvalidStateError', 'not open'); }
  async releaseInterface() { this.check(); }
  async clearHalt() {}

  async controlTransferOut(setup, data) {
    this.check();
    const bytes = new Uint8Array(data.buffer ?? data, data.byteOffset ?? 0, data.byteLength);
    if (this.kind === 'stock') {
      if (setup.request !== 0xA0) throw new Error(`the loader got request 0x${setup.request.toString(16)}`);
      this.usb.loaderWrites.push({ addr: setup.value, n: bytes.length, first: bytes[0] });
      if (setup.value === 0xE600 && bytes[0] === 0) {
        // Released: the camera drops off the bus and comes back as OpenPole.
        const c = this.usb.choosers;
        if (c.length) c[c.length - 1].afterLoad = true;
        setTimeout(() => this.usb.reenumerate(this), 10);
        throw usbError('NetworkError', 'A transfer error has occurred.');
      }
      return { status: 'ok', bytesWritten: bytes.length };
    }
    if (setup.request === 0xA0) {
      this.usb.violations.push('0xA0 sent to a running OpenPole');
      this.gone = true;
      throw usbError('NetworkError', 'hung');
    }
    if (setup.request !== 0xD1) throw new Error(`OpenPole got request 0x${setup.request.toString(16)}`);
    this.commands.push(bytes[0]);
    if (bytes[0] === 0xA0) this.sensorReady = true;
    if (bytes[0] === 0xA3) this.exposureUs = ((bytes[1] << 24) | (bytes[2] << 16) | (bytes[3] << 8) | bytes[4]) >>> 0;
    if (bytes[0] === 0xA4) this.gain = (bytes[3] << 8) | bytes[4];
    if (bytes[0] === 0xA6) {
      this.streaming = bytes[1] === 0 && this.sensorReady;
      this.offset = 0;
      this.nextFrameAt = Date.now() + this.frameMs();
    }
    return { status: 'ok', bytesWritten: bytes.length };
  }

  async controlTransferIn(setup, length) {
    this.check();
    if (this.kind !== 'openpole' || setup.request !== 0xD2) throw new Error(`unexpected control in 0x${setup.request.toString(16)}`);
    const v = new DataView(new ArrayBuffer(Math.min(length, 64)));
    v.setUint8(9, 26); v.setUint8(10, 12); v.setUint8(11, 10);
    v.setUint16(28, W); v.setUint16(30, H); v.setUint8(32, 8); v.setUint8(33, 2);
    v.setUint8(34, this.sensorReady ? 1 : 0);
    return { status: 'ok', data: v };
  }

  frameMs() { return Math.max(this.usb.minFrameMs, this.exposureUs / 1000); }

  // Reads complete in the order they were queued, as on a real endpoint.
  transferIn(ep, length) {
    const p = this.tail.then(() => this.read(ep, length));
    this.tail = p.catch(() => {});
    return p;
  }

  async read(ep, length) {
    for (;;) {
      this.check();
      if (!this.opened) throw usbError('InvalidStateError', 'The device must be opened first.');
      if (this.streaming) break;
      await sleep(10);
    }
    if (this.offset === 0) {
      // Expose, noticing an unplug or a close meanwhile.
      while (Date.now() < this.nextFrameAt) {
        await sleep(Math.min(10, this.nextFrameAt - Date.now()));
        this.check();
        if (!this.opened) throw usbError('InvalidStateError', 'The device must be opened first.');
      }
      this.frame = starField(this.frameNo + 1);
      this.frame[0] = this.frameNo & 0xFF;
    }
    if (this.offset < FRAME) {
      const n = Math.min(length - (length % 512), FRAME - this.offset);
      const out = this.frame.slice(this.offset, this.offset + n);
      this.offset += n;
      this.usb.bytesSent += n;
      return { status: 'ok', data: new DataView(out.buffer) };
    }
    // The end-of-frame marker, a short packet.
    this.offset = 0;
    this.nextFrameAt = Date.now() + this.frameMs();
    this.frameNo++;
    this.usb.framesSent++;
    return { status: 'ok', data: new DataView(Uint8Array.of(0xAA, 0x11, 0xCC, 0xEE, this.frameNo & 0xFF).buffer) };
  }
}

/**
 * A fake navigator.usb with one PoleMaster plugged in.
 * options.state: 'stock' (just plugged in, the default) or 'openpole' (already running OpenPole).
 * options.chooserNeedsClick: the second chooser, after the firmware load, refuses without a new click.
 * options.minFrameMs: the fastest frame interval (the real camera's readout is about 130 ms).
 * options.openFails: the operating system won't let the browser open the camera (Linux without the udev rule).
 */
export function createFakeUsb({ state = 'stock', chooserNeedsClick = false, minFrameMs = 130, openFails = false } = {}) {
  const listeners = { connect: [], disconnect: [] };
  const usb = {
    devices: [],
    granted: new Set(),
    loaderWrites: [],
    violations: [],
    choosers: [],
    framesSent: 0,
    bytesSent: 0,
    minFrameMs,
    openFails,

    async getDevices() { return this.devices.filter((d) => this.granted.has(d)); },

    async requestDevice({ filters }) {
      const n = this.choosers.length;
      const active = globalThis.navigator?.userActivation?.isActive ?? true;
      this.choosers.push({ filters, active });
      if (!active || (chooserNeedsClick && n > 0 && this.choosers[n - 1].afterLoad)) {
        throw usbError('SecurityError', 'Must be handling a user gesture to show a permission request.');
      }
      // The chooser lists devices as they appear; the "user" picks the first that fits.
      for (let t = 0; t < 3000; t += 20) {
        const d = this.devices.find((x) => matches(x, filters));
        if (d) { this.granted.add(d); return d; }
        await sleep(20);
      }
      throw usbError('NotFoundError', 'No device selected.');
    },

    addEventListener(type, f) { listeners[type]?.push(f); },

    emit(type, device) {
      if (this.granted.has(device)) for (const f of listeners[type]) f({ type, device });
    },

    plug(kind) {
      const d = new FakeDevice(this, kind === 'stock' ? STOCK : OPENPOLE, kind);
      this.devices.push(d);
      this.emit('connect', d);
      return d;
    },

    unplug() {
      for (const d of this.devices.splice(0)) {
        d.gone = true;
        this.emit('disconnect', d);
        this.granted.delete(d);
      }
    },

    reenumerate(loader) {
      loader.gone = true;
      this.devices = this.devices.filter((d) => d !== loader);
      this.emit('disconnect', loader);
      this.granted.delete(loader);
      setTimeout(() => this.plug('openpole'), 340);
    },
  };
  usb.plug(state);
  return usb;
}
