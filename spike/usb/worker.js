// The USB worker: finds the camera the page was granted, opens it and streams
// frames, so a busy page never holds up the reads. WebUSB works in dedicated
// workers, but requestDevice() does not: the page asks, the worker reads.
import * as P from './protocol.js';
import { Streamer } from './camera.js';

let streamer = null;
const log = (text) => postMessage({ type: 'log', text });

onmessage = async ({ data: m }) => {
  try {
    if (m.cmd === 'start') {
      if (!navigator.usb) throw new Error('WebUSB is not available in this worker');
      if (streamer) await streamer.stop('restarting');
      const devices = await navigator.usb.getDevices();
      const d = devices.find((x) => P.isOpenPole(x) && (m.serial === undefined || x.serialNumber === m.serial));
      if (!d) throw new Error(`the worker sees ${devices.length} granted device(s), none of them OpenPole`);
      log(`worker opening ${P.idOf(d)}`);
      streamer = new Streamer(d, {
        log,
        status: (s) => postMessage({ type: 'status', status: s }),
        stats: (s) => postMessage({ type: 'stats', stats: s }),
        frame: (px, meta) => postMessage({ type: 'frame', pixels: px.buffer, meta }, [px.buffer]),
        stopped: (reason) => { postMessage({ type: 'stopped', reason }); streamer = null; },
      }, { queued: m.queued, readSize: m.readSize });
      await streamer.start(m.exposureMs, m.gain);
    } else if (m.cmd === 'settings') {
      await streamer?.setExposure(m.exposureMs, m.gain);
    } else if (m.cmd === 'stop') {
      await streamer?.stop('stopped');
    }
  } catch (e) {
    postMessage({ type: 'error', text: e.message });
    try { await streamer?.stop(`error: ${e.message}`); } catch (_) { /* ignore */ }
  }
};

postMessage({ type: 'ready', usb: !!navigator.usb });
