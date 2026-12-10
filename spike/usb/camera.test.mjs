// Drives camera.js against a fake OpenPole, without a camera: node spike/usb/camera.test.mjs
import assert from 'node:assert/strict';
import * as P from './protocol.js';
import { Streamer } from './camera.js';

// A fake device that streams frames the way the firmware does: whole 512-byte packets of
// pixels, then a 5-byte marker packet. A read ends when it is full or at a short packet.
function fakeOpenPole({ frames = 5, frameBytes = P.FRAME_BYTES } = {}) {
  const sent = [];
  let sensorReady = false, streaming = false, frame = 0, offset = 0;
  const statusBlock = () => {
    const v = new DataView(new ArrayBuffer(64));
    v.setUint8(9, 26); v.setUint8(10, 12); v.setUint8(11, 9);
    v.setUint16(28, 1280); v.setUint16(30, 960); v.setUint8(32, 8); v.setUint8(33, 2);
    v.setUint8(34, sensorReady ? 1 : 0);
    return v;
  };
  return {
    vendorId: 0x1209, productId: 0x0001, opened: false, configuration: null, sent,
    async open() { this.opened = true; },
    async close() { this.opened = false; },
    async selectConfiguration() {
      this.configuration = { interfaces: [{ alternate: { endpoints: [{ direction: 'in', type: 'bulk', endpointNumber: 2, packetSize: 512 }] } }] };
    },
    async claimInterface() {}, async releaseInterface() {},
    async controlTransferOut(setup, data) {
      assert.equal(setup.request, P.REQ_COMMAND, '0xA0 must never reach a running OpenPole');
      sent.push(data[0]);
      if (data[0] === 0xA0) sensorReady = true;
      if (data[0] === 0xA6) streaming = true;
      return { status: 'ok', bytesWritten: data.length };
    },
    async controlTransferIn(setup) { assert.equal(setup.request, P.REQ_STATUS); return { status: 'ok', data: statusBlock() }; },
    async transferIn(ep, len) {
      assert.equal(ep, 2);
      await new Promise((r) => setImmediate(r));
      if (!this.opened) throw new Error('device closed');
      if (!streaming || frame >= frames) { await new Promise((r) => setTimeout(r, 5)); return { status: 'ok', data: new DataView(new ArrayBuffer(0)) }; }
      const out = [];
      let n = 0;
      while (n + 512 <= len && offset < frameBytes) {
        const p = new Uint8Array(Math.min(512, frameBytes - offset)).fill(frame & 0xFF);
        out.push(p); n += p.length; offset += p.length;
        if (p.length < 512) break;
      }
      if (offset >= frameBytes && n + 5 <= len && (n === 0 || n % 512 === 0)) {
        out.push(Uint8Array.of(0xAA, 0x11, 0xCC, 0xEE, frame & 0xFF)); n += 5;
        frame++; offset = 0;
      }
      const buf = new Uint8Array(n);
      let o = 0;
      for (const p of out) { buf.set(p, o); o += p.length; }
      return { status: 'ok', data: new DataView(buf.buffer) };
    },
  };
}

const d = fakeOpenPole({ frames: 6 });
const got = [];
let stoppedWith = null;
const s = new Streamer(d, {
  log: () => {}, status: () => {}, stats: () => {},
  frame: (px, meta) => got.push({ first: px[0], last: px[px.length - 1], seq: meta.seq }),
  stopped: (r) => { stoppedWith = r; },
}, { queued: 16, readSize: 16384 });
await s.start(1000, 50);
assert.deepEqual(d.sent, [0xA0, 0xA3, 0xA4, 0xA6], 'D1 A0 only when the sensor is not set up, then exposure, gain, start');
for (let i = 0; i < 400 && got.length < 5; i++) await new Promise((r) => setTimeout(r, 10));
await s.stop('stopped');
// Frame 0 arrives before the first marker is seen, so it is discarded; frames 1-5 come through whole.
assert.equal(got.length, 5);
got.forEach((f, i) => { assert.equal(f.first, i + 1); assert.equal(f.last, i + 1); assert.equal(f.seq, i); });
assert.equal(s.asm.dropped, 0);
assert.equal(stoppedWith, 'stopped');

// A second start on the same camera skips D1 A0: the sensor is already running.
const d2 = fakeOpenPole({ frames: 0 });
await d2.controlTransferOut({ request: P.REQ_COMMAND }, P.init());
d2.sent.length = 0;
const s2 = new Streamer(d2, { log: () => {}, status: () => {}, stats: () => {}, frame: () => {}, stopped: () => {} });
await s2.start(500, 60);
await s2.stop();
assert.deepEqual(d2.sent, [0xA3, 0xA4, 0xA6]);

console.log('camera.js: all checks passed');
