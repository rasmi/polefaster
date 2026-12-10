// The PoleMaster's USB protocol, as PoleFaster uses it. A JavaScript copy of
// core/protocol (PoleMasterProtocol.kt, IntelHex.kt, FrameAssembler.kt) for the
// WebUSB spike. Loaded as an ES module by both the page and the USB worker.

export const STOCK = { vendorId: 0x1618, productId: 0x0940 };   // bare FX2 loader, no firmware
export const QHY = { vendorId: 0x1618, productId: 0x0941 };     // QHY's own firmware
export const OPENPOLE = [
  { vendorId: 0x1209, productId: 0x8915 },
  { vendorId: 0x1209, productId: 0x0001 },                      // pid.codes test ID, until 8915 is assigned
];
export const FILTERS = [STOCK, QHY, ...OPENPOLE];

export const REQ_FIRMWARE_LOAD = 0xA0;
export const CPUCS = 0xE600;
export const REQ_COMMAND = 0xD1;
export const REQ_STATUS = 0xD2;

export const WIDTH = 1280;
export const HEIGHT = 960;
export const FRAME_BYTES = WIDTH * HEIGHT;
export const MARKER = [0xAA, 0x11, 0xCC, 0xEE];
export const MARKER_PACKET = 5;
export const MAX_EXPOSURE_US = 8_000_000;

const is = (d, id) => d.vendorId === id.vendorId && d.productId === id.productId;
export const isStock = (d) => is(d, STOCK);
export const isQhy = (d) => is(d, QHY);
export const isOpenPole = (d) => OPENPOLE.some((id) => is(d, id));
export const hex4 = (n) => n.toString(16).padStart(4, '0');
export const idOf = (d) => `${hex4(d.vendorId)}:${hex4(d.productId)}`;

function command(...bytes) {
  const b = new Uint8Array(16);
  bytes.forEach((v, i) => { b[i] = v & 0xFF; });
  return b;
}

/** D1 A0: sensor reset and full init; mode 0 is continuous video. */
export const init = (mode = 0) => command(0xA0, mode, 0, 1, 0, 1);

/** D1 A3: exposure in microseconds. */
export function exposure(us) {
  if (!(us >= 1 && us <= MAX_EXPOSURE_US)) throw new RangeError(`exposure ${us} µs`);
  return command(0xA3, us >>> 24, us >>> 16, us >>> 8, us);
}

/** D1 A4: gain, as the old app sent it: analog 2 and digital [digital] for each colour channel. */
export function gain(digital) {
  if (!(digital >= 0 && digital <= 0xFFFF)) throw new RangeError(`gain ${digital}`);
  const hi = digital >>> 8, lo = digital & 0xFF;
  return command(0xA4, 0, 2, hi, lo, 0, 2, hi, lo, 0, 2, hi, lo);
}

/** D1 A6 00: (re)start streaming cleanly at the next frame start. */
export const startStream = () => command(0xA6, 0x00);

/** The D2 status block's fields that the app shows. */
export function parseStatus(view) {
  if (view.byteLength < 64) throw new Error(`short status block (${view.byteLength} bytes)`);
  const u8 = (i) => view.getUint8(i);
  const u16 = (i) => view.getUint16(i, false);
  const u32 = (i) => view.getUint32(i, false);
  const guid = Array.from({ length: 16 }, (_, i) => u8(48 + i).toString(16).padStart(2, '0')).join('');
  return {
    clockMhz: u8(0),
    exposureUs: u32(5),
    firmwareDate: `${2000 + u8(9)}-${String(u8(10)).padStart(2, '0')}-${String(u8(11)).padStart(2, '0')}`,
    width: u16(28), height: u16(30), bitsPerPixel: u8(32), highSpeed: u8(33) === 2,
    sensorReady: u8(34) === 1,
    guid,
  };
}

/**
 * Parses an Intel HEX file into blocks of at most maxBlock bytes, checking
 * every checksum (IntelHex.kt). Returns [{address, data: Uint8Array}].
 */
export function parseIntelHex(text, maxBlock = 1024) {
  const records = [];
  let upper = 0, ended = false;
  const lines = text.split(/\r?\n/);
  lines.forEach((raw, n) => {
    const line = raw.trim();
    if (!line) return;
    if (ended) throw new Error(`data after end-of-file record (line ${n + 1})`);
    if (line[0] !== ':' || line.length < 11 || line.length % 2 !== 1) throw new Error(`bad HEX record on line ${n + 1}`);
    const bytes = new Uint8Array((line.length - 1) / 2);
    for (let i = 0; i < bytes.length; i++) bytes[i] = parseInt(line.substr(1 + 2 * i, 2), 16);
    const len = bytes[0];
    if (bytes.length !== len + 5) throw new Error(`record length mismatch on line ${n + 1}`);
    if (bytes.reduce((a, b) => a + b, 0) & 0xFF) throw new Error(`checksum error on line ${n + 1}`);
    const addr = (bytes[1] << 8) | bytes[2];
    switch (bytes[3]) {
      case 0x00: records.push({ address: upper + addr, data: bytes.slice(4, 4 + len) }); break;
      case 0x01: ended = true; break;
      case 0x02: upper = ((bytes[4] << 8) | bytes[5]) << 4; break;
      case 0x04: upper = ((bytes[4] << 8) | bytes[5]) * 65536; break;
      case 0x03: case 0x05: break;  // start address: not used by the FX2 loader
      default: throw new Error(`unsupported HEX record type ${bytes[3]} on line ${n + 1}`);
    }
  });
  if (!ended) throw new Error('missing end-of-file record');
  records.sort((a, b) => a.address - b.address);
  const merged = [];
  let cur = null;
  for (const r of records) {
    if (cur && r.address === cur.address + cur.length && cur.length + r.data.length <= maxBlock) {
      cur.parts.push(r.data); cur.length += r.data.length;
    } else {
      if (cur) merged.push(cur);
      cur = { address: r.address, parts: [r.data], length: r.data.length };
    }
  }
  if (cur) merged.push(cur);
  const blocks = merged.map((m) => {
    const data = new Uint8Array(m.length);
    let o = 0;
    for (const p of m.parts) { data.set(p, o); o += p.length; }
    return { address: m.address, data };
  });
  for (const b of blocks) {
    if (b.address + b.data.length > 0x4000) throw new Error("firmware writes outside the FX2LP's 16 KB of RAM");
  }
  return blocks;
}

/**
 * Rebuilds frames from bulk transfers (FrameAssembler.kt). The firmware sends
 * 1,228,800 pixel bytes, then a 5-byte marker packet starting AA 11 CC EE that
 * ends its transfer. A frame is kept only when exactly the right number of bytes
 * arrived since the previous marker.
 */
export class FrameAssembler {
  constructor(packetSize, onFrame, frameBytes = FRAME_BYTES) {
    this.packetSize = packetSize;
    this.onFrame = onFrame;
    this.frameBytes = frameBytes;
    this.buf = new Uint8Array(frameBytes);
    this.count = 0;
    this.synced = false;
    this.good = 0;
    this.dropped = 0;
  }

  reset() { this.count = 0; this.synced = false; }

  /** data: a Uint8Array holding one transfer's bytes. */
  accept(data) {
    const length = data.length;
    if (length <= 0) return;
    let isMarker = length % this.packetSize === MARKER_PACKET && length >= 5;
    if (isMarker) for (let i = 0; i < 4; i++) if (data[length - 5 + i] !== MARKER[i]) { isMarker = false; break; }
    const payload = isMarker ? length - 5 : length;
    if (payload > 0) {
      if (this.count + payload <= this.frameBytes) this.buf.set(payload === length ? data : data.subarray(0, payload), this.count);
      this.count += payload;
    }
    if (isMarker) {
      if (this.synced) {
        if (this.count === this.frameBytes) {
          this.good++;
          const frame = this.buf;
          this.buf = new Uint8Array(this.frameBytes);
          this.onFrame(frame);
        } else {
          this.dropped++;
        }
      }
      this.synced = true;
      this.count = 0;
    }
  }
}
