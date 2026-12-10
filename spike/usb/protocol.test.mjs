// Checks protocol.js without a camera: node spike/usb/protocol.test.mjs [path/to/openpole.hex]
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import * as P from './protocol.js';

// Commands match PoleMasterProtocol.kt byte for byte.
assert.deepEqual([...P.exposure(1_000_000)].slice(0, 5), [0xA3, 0x00, 0x0F, 0x42, 0x40]);
assert.deepEqual([...P.gain(0x0132)].slice(0, 13), [0xA4, 0, 2, 1, 0x32, 0, 2, 1, 0x32, 0, 2, 1, 0x32]);
assert.deepEqual([...P.init()].slice(0, 6), [0xA0, 0, 0, 1, 0, 1]);
assert.deepEqual([...P.startStream()].slice(0, 2), [0xA6, 0]);
assert.equal(P.init().length, 16);

// Status block fields.
const sb = new DataView(new ArrayBuffer(64));
sb.setUint8(0, 48); sb.setUint32(5, 1_000_000); sb.setUint8(9, 26); sb.setUint8(10, 12); sb.setUint8(11, 9);
sb.setUint16(28, 1280); sb.setUint16(30, 960); sb.setUint8(32, 8); sb.setUint8(33, 2); sb.setUint8(34, 1);
const st = P.parseStatus(sb);
assert.equal(st.firmwareDate, '2026-12-09');
assert.equal(st.width, 1280); assert.equal(st.height, 960);
assert.ok(st.highSpeed && st.sensorReady);

// HEX parsing: checksums, merging, and the 16 KB limit.
const rec = (addr, type, data) => {
  const b = [data.length, addr >> 8, addr & 0xFF, type, ...data];
  b.push((0x100 - (b.reduce((a, x) => a + x, 0) & 0xFF)) & 0xFF);
  return ':' + b.map((x) => x.toString(16).padStart(2, '0').toUpperCase()).join('');
};
const eof = rec(0, 1, []);
assert.equal(eof, ':00000001FF');
const blocks = P.parseIntelHex([rec(0, 0, [0x02, 0x00, 0x69]), rec(3, 0, [0x12, 0x00, 0x10]), eof].join('\n'));
assert.equal(blocks.length, 1);
assert.deepEqual([...blocks[0].data], [0x02, 0x00, 0x69, 0x12, 0x00, 0x10]);
const bad = rec(0, 0, [1, 2, 3]).slice(0, -2) + '00';
assert.throws(() => P.parseIntelHex([bad, eof].join('\n')), /checksum/);
assert.throws(() => P.parseIntelHex(rec(0, 0, [1])), /end-of-file/);
assert.throws(() => P.parseIntelHex([rec(0x3FFF, 0, [1, 2]), eof].join('\n')), /16 KB/);

if (process.argv[2]) {
  const fw = P.parseIntelHex(readFileSync(process.argv[2], 'utf8'));
  const bytes = fw.reduce((a, b) => a + b.data.length, 0);
  assert.ok(fw.every((b) => b.data.length <= 1024 && b.address + b.data.length <= 0x4000));
  console.log(`${process.argv[2]}: ${bytes} bytes in ${fw.length} blocks`);
}

// Frame assembly: two frames split across 16 KB transfers, each ended by the marker packet.
const frames = [];
const asm = new P.FrameAssembler(512, (f) => frames.push(f), 4096);
const marker = Uint8Array.of(0xAA, 0x11, 0xCC, 0xEE, 0x00);
const chunk = (v, n) => new Uint8Array(n).fill(v);
asm.accept(chunk(9, 1000));          // the tail of a frame we joined part-way: not synced yet
asm.accept(marker);
for (const v of [1, 2]) { asm.accept(chunk(v, 2048)); asm.accept(chunk(v, 2048)); asm.accept(marker); }
asm.accept(chunk(3, 2048)); asm.accept(marker); // short frame: dropped
assert.equal(frames.length, 2);
assert.equal(asm.good, 2); assert.equal(asm.dropped, 1);
assert.ok(frames[0].every((x) => x === 1) && frames[1].every((x) => x === 2));
// A marker can share a transfer with the frame's last bytes.
const tail = new Uint8Array(512 + 5); tail.fill(4, 0, 512); tail.set(marker, 512);
asm.accept(chunk(4, 4096 - 512)); asm.accept(tail);
assert.equal(frames.length, 3);
assert.ok(frames[2].every((x) => x === 4));

console.log('protocol.js: all checks passed');
