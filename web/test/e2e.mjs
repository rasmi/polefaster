// The web app end to end in headless Chromium, with a fake PoleMaster:
//   node web/test/e2e.mjs <built site folder> [screenshot folder]
// Needs Playwright (the playwright or playwright-core package) and Chromium;
// set CHROME_CHANNEL=chrome to use an installed Google Chrome instead.
// The site folder is web/build/site plus openpole.hex and js-joda.esm.js.
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { mkdir, readFile } from 'node:fs/promises';
import { inflateSync } from 'node:zlib';
import { createRequire } from 'node:module';
import { execSync } from 'node:child_process';
import { extname, join, resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const site = resolve(process.argv[2] ?? 'web/build/site');
const shots = process.argv[3];
if (shots) await mkdir(shots, { recursive: true });
const testDir = dirname(fileURLToPath(import.meta.url));

function loadPlaywright() {
  const roots = [process.cwd(), testDir];
  try { roots.push(execSync('npm root -g').toString().trim()); } catch (_) { /* no npm */ }
  for (const root of roots) {
    const req = createRequire(join(root, 'noop.js'));
    for (const name of ['playwright', 'playwright-core']) {
      try { return req(name); } catch (_) { /* next */ }
    }
  }
  throw new Error('Playwright is not installed');
}
const { chromium } = loadPlaywright();

// ---- a static server for the site, with web/test under /test/ ----

const types = { '.html': 'text/html', '.mjs': 'text/javascript', '.js': 'text/javascript', '.wasm': 'application/wasm', '.json': 'application/json',
  '.webmanifest': 'application/manifest+json', '.svg': 'image/svg+xml', '.png': 'image/png', '.ttf': 'font/ttf' };
const server = createServer(async (req, res) => {
  let path = decodeURIComponent(new URL(req.url, 'http://x').pathname);
  if (path.endsWith('/')) path += 'index.html';
  const file = path.startsWith('/test/') ? join(testDir, path.slice(6)) : join(site, path);
  try {
    let body = await readFile(file);
    // The bridge loads the fake camera first.
    if (path === '/bridge.mjs') body = Buffer.concat([Buffer.from("import './test/fake-install.mjs';\n"), body]);
    res.writeHead(200, { 'content-type': types[extname(file)] ?? 'application/octet-stream', 'cache-control': 'no-store' });
    res.end(body);
  } catch (_) {
    res.writeHead(404);
    res.end();
  }
});
await new Promise((r) => server.listen(0, '127.0.0.1', r));
const base = `http://127.0.0.1:${server.address().port}/`;

const browser = await chromium.launch({ channel: process.env.CHROME_CHANNEL || undefined, args: ['--enable-unsafe-swiftshader'] });
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function open(fakeOptions) {
  const ctx = await browser.newContext({
    viewport: { width: 1280, height: 800 }, deviceScaleFactor: 1,
    geolocation: { latitude: -33.87, longitude: 151.21 }, permissions: ['geolocation'],
  });
  await ctx.addInitScript((o) => { globalThis.fakeOptions = o; }, fakeOptions);
  const page = await ctx.newPage();
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()); });
  await page.goto(base);
  await page.waitForFunction(() => !document.getElementById('loading'), null, { timeout: 60_000 });
  return { page, ctx, errors };
}

/** Clicks the button Compose's accessibility tree names [name], where it is on the canvas. */
async function click(page, name, timeout = 10_000) {
  const b = page.getByRole('button', { name, exact: true });
  await b.first().waitFor({ state: 'attached', timeout });
  const box = await b.first().boundingBox();
  assert.ok(box, `no box for "${name}"`);
  await page.mouse.click(box.x + box.width / 2, box.y + box.height / 2);
}

async function waitText(page, text, timeout = 15_000) {
  await page.getByText(text, { exact: false }).first().waitFor({ state: 'attached', timeout });
}

const fake = (page) => page.evaluate(() => ({
  writes: fakeUsb.loaderWrites, violations: fakeUsb.violations, choosers: fakeUsb.choosers.length,
  commands: fakeUsb.devices.find((d) => d.kind === 'openpole')?.commands ?? [], framesSent: fakeUsb.framesSent,
}));

async function shot(page, name) {
  if (shots) await page.screenshot({ path: join(shots, `${name}.png`) });
}

const hex = (await readFile(join(site, 'openpole.hex'), 'utf8')).split(/\s+/).filter((l) => l.slice(7, 9) === '00');
const firmwareBytes = hex.reduce((n, l) => n + parseInt(l.slice(1, 3), 16), 0);

// 1. A camera just plugged in: one click loads the firmware, and the second chooser opens by itself.
{
  const { page, ctx, errors } = await open({ state: 'stock', minFrameMs: 150 });
  await click(page, 'Start');
  await waitText(page, 'Plug in your PoleMaster');
  await shot(page, 'camera-1-plug-in');
  await click(page, 'Connect camera');
  await waitText(page, 'Finding the pole');
  for (let i = 0; i < 100 && (await fake(page)).framesSent < 4; i++) await sleep(100);
  await sleep(1500);
  await shot(page, 'camera-2-streaming');
  const f = await fake(page);
  assert.deepEqual(f.violations, []);
  assert.deepEqual([f.writes[0].addr, f.writes[0].first], [0xE600, 1], 'holds the CPU in reset first');
  assert.deepEqual([f.writes.at(-1).addr, f.writes.at(-1).first], [0xE600, 0], 'releases it last');
  assert.equal(f.writes.slice(1, -1).reduce((n, w) => n + w.n, 0), firmwareBytes, 'writes the whole firmware');
  assert.deepEqual(f.commands, [0xA0, 0xA3, 0xA4, 0xA6], 'sets the sensor up, then exposure, gain, start');
  assert.equal(f.choosers, 2, 'the loader, then OpenPole');
  assert.ok(f.framesSent >= 4);
  // The testing sheet's "Save session" downloads a session file the Android tools can read.
  await page.keyboard.press('t');
  const download = page.waitForEvent('download');
  await click(page, 'Save session');
  const file = await readFile(await (await download).path());
  assert.equal(file.subarray(0, 8).toString(), 'PFSESS1\n');
  const records = [];
  for (let o = 8; o < file.length;) {
    const len = file.readInt32BE(o + 9);
    records.push({ type: file[o], payload: file.subarray(o + 13, o + 13 + len) });
    o += 13 + len;
  }
  const frames = records.filter((r) => r.type === 1);
  assert.equal(records.filter((r) => r.type === 2).length, 2, 'header and log');
  assert.ok(frames.length >= 1, 'recent frames');
  const f0 = frames[0].payload;
  assert.deepEqual([f0.readUInt16BE(0), f0.readUInt16BE(2)], [1280, 960]);
  assert.equal(inflateSync(f0.subarray(20)).length, 1280 * 960);
  await page.keyboard.press('Escape');
  console.log(`ok: saved a session (${frames.length} frames, ${(file.length / 1e6).toFixed(1)} MB)`);
  // Unplugged: back to the first card.
  await page.evaluate(() => fakeUsb.unplug());
  await waitText(page, 'Plug in your PoleMaster');
  assert.deepEqual(errors, []);
  await ctx.close();
  console.log(`ok: firmware load (${firmwareBytes} bytes) and streaming, then unplug`);
}

// 2. The browser wants a fresh click for the second chooser: the card asks for one.
{
  const { page, ctx, errors } = await open({ state: 'stock', chooserNeedsClick: true });
  await click(page, 'Start');
  await click(page, 'Connect camera');
  await waitText(page, 'Connect the camera again');
  await shot(page, 'camera-3-connect-again');
  await click(page, 'Connect camera');
  await waitText(page, 'Finding the pole');
  assert.deepEqual((await fake(page)).violations, []);
  assert.deepEqual(errors, []);
  await ctx.close();
  console.log('ok: a second click when the browser asks for one');
}

// 3. A page reload with OpenPole still running and still granted: streams with no click,
//    and never sends the loader request to it.
{
  const { page, ctx, errors } = await open({ state: 'openpole', grantedAtStart: true });
  await click(page, 'Start');
  await waitText(page, 'Finding the pole');
  const f = await fake(page);
  assert.deepEqual(f.violations, []);
  assert.equal(f.choosers, 0);
  assert.deepEqual(errors, []);
  await ctx.close();
  console.log('ok: picks up a running OpenPole after a reload');
}

// 4. The computer won't let the browser open the camera (Linux without the udev rule): say so, with help.
{
  const { page, ctx, errors } = await open({ state: 'stock', openFails: true });
  await click(page, 'Start');
  await click(page, 'Connect camera');
  await waitText(page, "couldn't open the camera");
  await page.getByRole('button', { name: 'Setup help', exact: true }).first().waitFor({ state: 'attached' });
  await shot(page, 'camera-4-cant-open');
  assert.deepEqual((await fake(page)).writes, []);
  assert.deepEqual(errors, []);
  await ctx.close();
  console.log('ok: setup help when the camera can\'t be opened');
}

await browser.close();
server.close();
console.log('web app: all end-to-end checks passed');
