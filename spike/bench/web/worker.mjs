// Runs the Kotlin/Wasm benchmark off the page's thread.
globalThis.benchLog = (text) => postMessage({ type: 'log', text });

const loaded = import('./bench.mjs');
loaded.then(
  () => postMessage({ type: 'ready' }),
  (e) => postMessage({ type: 'error', text: `Could not load the WebAssembly module: ${e && e.message || e}` }),
);

onmessage = async ({ data }) => {
  try {
    const bench = await loaded;
    if (data.cmd === 'run') {
      const t0 = performance.now();
      postMessage({ type: 'log', text: `timer: ${bench.timerResolution()}` });
      const catalog = new Uint8Array(await (await fetch('stars.bin')).arrayBuffer());
      const report = bench.runBench(catalog, data.frames, data.rounds);
      const frame = new Uint8Array(1280 * 960);
      for (let i = 0; i < frame.length; i++) frame[i] = (i * 2654435761) >>> 24;
      const copy = bench.timeFrameCopy(frame, 9);
      postMessage({ type: 'done', report, copy, seconds: (performance.now() - t0) / 1000 });
    }
  } catch (e) {
    postMessage({ type: 'error', text: String(e && e.stack || e) });
  }
};
