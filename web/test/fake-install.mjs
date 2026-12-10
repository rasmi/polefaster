// Swaps in the fake PoleMaster for a browser test: web/test/e2e.mjs serves
// bridge.mjs with this imported first, so navigator.usb is the fake before the
// app looks, and the USB "worker" runs the real worker code in the page.
import { createFakeUsb } from './fake-camera.mjs';
import { createUsbCore } from '../usb-core.mjs';

const usb = createFakeUsb(globalThis.fakeOptions ?? {});
if (globalThis.fakeOptions?.grantedAtStart) for (const d of usb.devices) usb.granted.add(d);
Object.defineProperty(Navigator.prototype, 'usb', { configurable: true, get: () => usb });
globalThis.fakeUsb = usb;

globalThis.polefasterTestWorker = () => {
  // A real MessageChannel, so messages are cloned and transferred as a worker's would be.
  const toPage = new MessageChannel();
  const w = { onmessage: null, onerror: null };
  toPage.port1.onmessage = (e) => w.onmessage?.(e);
  const handle = createUsbCore(usb, (m, transfer) => toPage.port2.postMessage(m, transfer ?? []));
  const toWorker = new MessageChannel();
  toWorker.port2.onmessage = (e) => handle(e.data);
  w.postMessage = (m, transfer) => toWorker.port1.postMessage(m, transfer ?? []);
  return w;
};
