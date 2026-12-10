// What the USB worker does, apart from the worker itself so tests can run it
// with a fake device. The worker owns the open camera: the page sends it the
// control transfers (the shared Kotlin PoleMasterControl decides which) and
// receives every bulk read in order, which the shared FrameStream turns into
// frames. Reading here keeps many reads queued whatever the page is doing:
// the camera's FIFO holds only a few packets, so a pause in reading costs a frame.
import { kindOf } from './usb-ids.mjs';

const vendor = (request, value, index) => ({ requestType: 'vendor', recipient: 'device', request, value, index });

/**
 * usb: navigator.usb (or a fake). post(message, transfer): sends to the page.
 * Returns handle(message), for each message from the page.
 *
 * Requests carry an id and get { type: 'reply', id, value } or { type: 'reply', id, error }.
 * While streaming, every read goes back as { type: 'data', buf, off, n } (buf transferred),
 * and a failure as { type: 'lost', message }.
 */
export function createUsbCore(usb, post) {
  let device = null;
  let endpoint = 0;
  let packetSize = 512;
  let reading = false;
  const log = (text) => post({ type: 'log', text });

  async function open(kind) {
    await close();
    const devices = await usb.getDevices();
    const d = devices.find((x) => kindOf(x) === kind);
    if (!d) throw new Error(`no ${kind} camera among ${devices.length} granted device(s)`);
    if (!d.opened) await d.open();
    if (d.configuration === null) await d.selectConfiguration(1);
    try {
      await d.claimInterface(0);
    } catch (e) {
      // The bare loader takes vendor requests without it; OpenPole's reads need it.
      if (kind === 'openpole') throw e;
      log(`claimInterface(0) on the ${kind} camera failed, carrying on: ${e.message}`);
    }
    const alt = d.configuration.interfaces[0]?.alternate;
    const ep = alt?.endpoints.find((e) => e.direction === 'in' && e.type === 'bulk') ?? alt?.endpoints[0];
    endpoint = ep?.endpointNumber ?? 2;
    packetSize = ep?.packetSize ?? 512;
    device = d;
    return { vendorId: d.vendorId, productId: d.productId, packetSize };
  }

  async function controlOut(m) {
    if (!device) return false;
    try {
      const r = await device.controlTransferOut(vendor(m.request, m.value, m.index), new Uint8Array(m.data));
      return r.status === 'ok' && r.bytesWritten === m.data.byteLength;
    } catch (e) {
      log(`control out 0x${m.request.toString(16)} failed: ${e.message}`);
      return false;
    }
  }

  async function controlIn(m) {
    if (!device) return null;
    try {
      const r = await device.controlTransferIn(vendor(m.request, m.value, m.index), m.length);
      if (r.status !== 'ok' || !r.data) return null;
      return r.data.buffer.slice(r.data.byteOffset, r.data.byteOffset + r.data.byteLength);
    } catch (e) {
      log(`control in 0x${m.request.toString(16)} failed: ${e.message}`);
      return null;
    }
  }

  // Each slot re-queues its own read as soon as the last one is handed on. Reads on one
  // endpoint complete in the order they were queued, so the page sees the bytes in order.
  function stream(queued, readSize) {
    const d = device;
    if (!d) throw new Error('no camera open');
    reading = true;
    let lost = false;
    const fail = (message) => {
      if (lost || !reading || device !== d) return;
      lost = true;
      reading = false;
      post({ type: 'lost', message });
    };
    const slot = async () => {
      while (reading && device === d) {
        let r;
        try {
          r = await d.transferIn(endpoint, readSize);
        } catch (e) {
          fail(e.message);
          return;
        }
        if (!reading || device !== d) return;
        if (r.status === 'stall') {
          log('read stalled; clearing it');
          await d.clearHalt('in', endpoint).catch(() => {});
          continue;
        }
        if (r.status !== 'ok') { log(`read status ${r.status}`); continue; }
        const v = r.data;
        post({ type: 'data', buf: v.buffer, off: v.byteOffset, n: v.byteLength }, [v.buffer]);
      }
    };
    for (let i = 0; i < queued; i++) slot();
  }

  /** Stops reading and closes the camera. Nothing is sent to it: OpenPole keeps running, and the next start resumes it. */
  async function close() {
    reading = false;
    const d = device;
    device = null;
    if (!d) return;
    try { await d.releaseInterface(0); } catch (_) { /* reads still pending, or unplugged */ }
    try { await d.close(); } catch (_) { /* already gone */ }
  }

  return async function handle(m) {
    try {
      let value;
      switch (m.op) {
        case 'open': value = await open(m.kind); break;
        case 'controlOut': value = await controlOut(m); break;
        case 'controlIn': value = await controlIn(m); break;
        case 'stream': stream(m.queued, m.readSize); value = true; break;
        case 'close': await close(); value = true; break;
        default: throw new Error(`unknown request ${m.op}`);
      }
      post({ type: 'reply', id: m.id, value }, value instanceof ArrayBuffer ? [value] : []);
    } catch (e) {
      post({ type: 'reply', id: m.id, error: e?.message ?? String(e) });
    }
  };
}
