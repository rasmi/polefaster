// Drives the USB worker's code against the fake PoleMaster: node web/test/usb-core.test.mjs
import assert from 'node:assert/strict';
import { createUsbCore } from '../site/usb-core.mjs';
import { createFakeUsb } from './fake-camera.mjs';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function harness(usb) {
  const out = [];
  let id = 0;
  const handle = createUsbCore(usb, (m) => out.push(m));
  const call = async (op, args = {}) => {
    const my = ++id;
    await handle({ id: my, op, ...args });
    const r = out.find((m) => m.type === 'reply' && m.id === my);
    if (r.error !== undefined) throw new Error(r.error);
    return r.value;
  };
  return { out, call };
}

const cmd = (...b) => { const a = new Uint8Array(16); b.forEach((v, i) => { a[i] = v; }); return a.buffer; };

// The bare loader: opens, takes the writes; the release makes it come back as OpenPole.
{
  const usb = createFakeUsb({ state: 'stock', minFrameMs: 5 });
  await usb.requestDevice({ filters: [{ vendorId: 0x1618 }] });
  const { call, out } = harness(usb);
  await assert.rejects(call('open', { kind: 'openpole' }), /no openpole camera/);
  const info = await call('open', { kind: 'stock' });
  assert.deepEqual(info, { vendorId: 0x1618, productId: 0x0940, packetSize: 512 });
  assert.equal(await call('controlOut', { request: 0xA0, value: 0xE600, index: 0, data: Uint8Array.of(1).buffer }), true);
  assert.equal(await call('controlOut', { request: 0xA0, value: 0x0000, index: 0, data: new Uint8Array(1023).buffer }), true);
  // The release write fails as the camera drops off the bus: false, not an exception.
  assert.equal(await call('controlOut', { request: 0xA0, value: 0xE600, index: 0, data: Uint8Array.of(0).buffer }), false);
  assert.ok(out.some((m) => m.type === 'log' && /control out 0xa0 failed/.test(m.text)));
  await call('close');
  assert.deepEqual(usb.loaderWrites.map((w) => [w.addr, w.n]), [[0xE600, 1], [0, 1023], [0xE600, 1]]);
  await sleep(400);
  assert.equal((await usb.getDevices()).length, 0, 'OpenPole is a new device with no grant yet');
  assert.equal(usb.devices[0].kind, 'openpole');
}

// OpenPole: status, commands, then every read in order, then a clean close.
{
  const usb = createFakeUsb({ state: 'openpole', minFrameMs: 5 });
  await usb.requestDevice({ filters: [{ vendorId: 0x1209 }] });
  const { call, out } = harness(usb);
  await call('open', { kind: 'openpole' });
  const st = await call('controlIn', { request: 0xD2, value: 0, index: 0, length: 64 });
  assert.ok(st instanceof ArrayBuffer && st.byteLength === 64);
  assert.equal(new DataView(st).getUint8(34), 0, 'sensor not set up yet');
  for (const c of [cmd(0xA0, 0, 0, 1, 0, 1), cmd(0xA3, 0, 0, 0x27, 0x10), cmd(0xA4, 0, 2, 0, 50), cmd(0xA6, 0)]) {
    assert.equal(await call('controlOut', { request: 0xD1, value: 0, index: 0, data: c }), true);
  }
  assert.equal(await call('stream', { queued: 8, readSize: 16384 }), true);
  for (let i = 0; i < 300 && usb.framesSent < 3; i++) await sleep(10);
  await call('close');
  const data = out.filter((m) => m.type === 'data');
  // 75 full reads of 16 KB make a frame, then the 5-byte marker.
  const lengths = data.map((m) => m.n);
  assert.deepEqual(lengths.slice(0, 76), [...Array(75).fill(16384), 5]);
  const bytes = lengths.reduce((a, b) => a + b, 0);
  assert.ok(bytes >= 3 * (1280 * 960 + 5), `got ${bytes} bytes`);
  assert.equal(new Uint8Array(data[0].buf, data[0].off, 1)[0], 0, 'frame 0 first');
  assert.equal(new Uint8Array(data[76].buf, data[76].off, 1)[0], 1, 'then frame 1');
  assert.equal(usb.violations.length, 0);
  assert.ok(!out.some((m) => m.type === 'lost'), 'closing is not a lost connection');
}

// Unplugging while streaming reports one lost connection.
{
  const usb = createFakeUsb({ state: 'openpole', minFrameMs: 5 });
  await usb.requestDevice({ filters: [{ vendorId: 0x1209 }] });
  const { call, out } = harness(usb);
  await call('open', { kind: 'openpole' });
  await call('controlOut', { request: 0xD1, value: 0, index: 0, data: cmd(0xA0) });
  await call('controlOut', { request: 0xD1, value: 0, index: 0, data: cmd(0xA6, 0) });
  await call('stream', { queued: 16, readSize: 16384 });
  await sleep(50);
  usb.unplug();
  await sleep(50);
  assert.equal(out.filter((m) => m.type === 'lost').length, 1);
}

console.log('usb-core.mjs: all checks passed');
