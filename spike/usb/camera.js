// Opens a running OpenPole camera and streams frames from it, the way
// PoleMasterCamera.openStream/streamLoop do on Android. Runs in the USB worker,
// or on the page itself when the worker is turned off (to compare the two).
import * as P from './protocol.js';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const vendor = (request) => ({ requestType: 'vendor', recipient: 'device', request, value: 0, index: 0 });

export class Streamer {
  /**
   * device: a USBDevice showing OpenPole's ID.
   * on: { log(text), status(statusBlock), stats(object), frame(Uint8Array, meta), stopped(reason) }
   */
  constructor(device, on, { queued = 64, readSize = 16384 } = {}) {
    this.device = device;
    this.on = on;
    this.queued = queued;
    this.readSize = readSize;
    this.running = false;
    this.exposureUs = 1_000_000;
    this.gain = 50;
    this.settle = 0;
    this.seq = 0;
  }

  async command(cmd) {
    const r = await this.device.controlTransferOut(vendor(P.REQ_COMMAND), cmd);
    if (r.status !== 'ok' || r.bytesWritten !== cmd.length) throw new Error(`D1 ${cmd[0].toString(16)} failed: ${r.status}`);
  }

  async readStatus() {
    const r = await this.device.controlTransferIn(vendor(P.REQ_STATUS), 64);
    if (r.status !== 'ok') throw new Error(`D2 failed: ${r.status}`);
    return P.parseStatus(r.data);
  }

  async setExposure(exposureMs, gain) {
    const us = Math.min(Math.max(Math.round(exposureMs * 1000), 1000), P.MAX_EXPOSURE_US);
    this.exposureUs = us; this.gain = gain;
    if (!this.running) return;
    await this.command(P.exposure(us));
    await this.command(P.gain(gain));
    this.settle = 2;   // the next frames mix old and new settings
    this.on.log(`exposure ${us / 1000} ms, gain ${gain}`);
  }

  async start(exposureMs, gain) {
    const d = this.device;
    this.exposureUs = Math.round(exposureMs * 1000); this.gain = gain;
    const t0 = performance.now();
    if (!d.opened) await d.open();
    if (d.configuration === null) await d.selectConfiguration(1);
    await d.claimInterface(0);
    const alt = d.configuration.interfaces[0].alternate;
    const ep = alt.endpoints.find((e) => e.direction === 'in' && e.type === 'bulk') ?? alt.endpoints[0];
    this.endpoint = ep.endpointNumber;
    this.packetSize = ep.packetSize;
    // Set up the sensor (D1 A0) only if the firmware says it isn't yet: sent to a sensor that is
    // already running, A0 leaves it with no frame signal. D2 byte 34 tells them apart.
    const st = await this.readStatus();
    this.on.status(st);
    if (!st.sensorReady) {
      this.on.log('sensor not set up yet: sending D1 A0');
      await this.command(P.init());
      await sleep(500);
    } else {
      this.on.log('sensor already set up (D2 byte 34 = 1)');
    }
    await this.command(P.exposure(this.exposureUs));
    await this.command(P.gain(this.gain));
    await this.command(P.startStream());
    const st2 = await this.readStatus();
    this.on.status(st2);
    this.on.log(`streaming from endpoint ${this.endpoint} (${this.packetSize}-byte packets, ${st2.highSpeed ? 'high' : 'full'} speed) ` +
      `after ${(performance.now() - t0).toFixed(0)} ms; ${this.queued} reads of ${this.readSize} bytes queued`);
    this.running = true;
    this.loop();
  }

  loop() {
    const asm = new P.FrameAssembler(this.packetSize, (px) => {
      const now = performance.now();
      if (this.lastFrame) {
        const dt = now - this.lastFrame;
        this.fps = this.fps ? this.fps * 0.7 + 0.3 * 1000 / dt : 1000 / dt;
      }
      this.lastFrame = now;
      if (this.settle > 0) { this.settle--; return; }
      this.on.frame(px, { seq: this.seq++, exposureUs: this.exposureUs, gain: this.gain, timeMs: Date.now() });
    });
    this.asm = asm;
    let bytes = 0, transfers = 0, maxGap = 0, lastDone = performance.now(), lastReport = lastDone, inFlight = 0;
    let bytesAtReport = 0;
    const report = (now) => {
      const dt = (now - lastReport) / 1000;
      this.on.stats({
        fps: this.fps ?? 0, good: asm.good, dropped: asm.dropped, transfers, inFlight,
        mbps: (bytes - bytesAtReport) / dt / 1e6, maxGapMs: maxGap,
      });
      bytesAtReport = bytes; lastReport = now; maxGap = 0;
    };
    // Every slot re-queues its own read as soon as its data is handed on. Reads on one endpoint
    // complete in the order they were queued, so the assembler sees the bytes in order.
    const slot = async () => {
      while (this.running) {
        inFlight++;
        let r;
        try {
          r = await this.device.transferIn(this.endpoint, this.readSize);
        } catch (e) {
          inFlight--;
          if (this.running) this.stop(`USB read failed: ${e.message}`);
          return;
        }
        inFlight--;
        const now = performance.now();
        maxGap = Math.max(maxGap, now - lastDone);
        lastDone = now;
        transfers++;
        if (r.status !== 'ok') { this.on.log(`read status ${r.status}`); if (r.status === 'stall') await this.device.clearHalt('in', this.endpoint).catch(() => {}); continue; }
        const n = r.data.byteLength;
        bytes += n;
        asm.accept(new Uint8Array(r.data.buffer, r.data.byteOffset, n));
        if (now - lastReport > 500) report(now);
      }
    };
    for (let i = 0; i < this.queued; i++) slot();
  }

  /** Stops reading and closes the device. Nothing is sent to the camera, as on Android:
   *  the sensor keeps streaming, and the next start resumes it with A6 00. */
  async stop(reason = 'stopped') {
    if (!this.running && !this.device.opened) return;
    this.running = false;
    try { await this.device.releaseInterface(0); } catch (_) { /* reads still pending, or unplugged */ }
    try { await this.device.close(); } catch (_) { /* already gone */ }
    this.on.stopped(reason);
  }
}
