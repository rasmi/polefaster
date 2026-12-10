// The USB worker. WebUSB works in dedicated workers once the page has been
// granted the device; only the chooser (requestDevice) has to stay in the page.
import { createUsbCore } from './usb-core.mjs';

const handle = createUsbCore(navigator.usb, (m, transfer) => postMessage(m, transfer ?? []));
onmessage = ({ data }) => handle(data);
