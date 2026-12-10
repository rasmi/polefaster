// The PoleMaster's USB identities, as the web app's JavaScript needs them.
// The Kotlin side has the same list in core (PoleMasterProtocol).

export const STOCK = { vendorId: 0x1618, productId: 0x0940 };   // bare FX2 loader, no firmware
export const QHY = { vendorId: 0x1618, productId: 0x0941 };     // QHY's own firmware
export const OPENPOLE = [
  { vendorId: 0x1209, productId: 0x8915 },
  { vendorId: 0x1209, productId: 0x0001 },                      // pid.codes test ID, until 8915 is assigned
];
export const FILTERS = [STOCK, QHY, ...OPENPOLE];

const is = (d, id) => d.vendorId === id.vendorId && d.productId === id.productId;

/** 'openpole', 'stock', 'qhy', or '' for anything else. */
export function kindOf(d) {
  if (OPENPOLE.some((id) => is(d, id))) return 'openpole';
  if (is(d, STOCK)) return 'stock';
  if (is(d, QHY)) return 'qhy';
  return '';
}

/** The device to use out of several: OpenPole first, then the bare loader, then QHY's firmware. */
export function pick(devices) {
  for (const kind of ['openpole', 'stock', 'qhy']) {
    const d = devices.find((x) => kindOf(x) === kind);
    if (d) return d;
  }
  return null;
}
