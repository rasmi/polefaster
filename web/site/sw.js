// The offline copy. Dark sites often have no signal, so once PoleFaster has
// loaded, everything it needs (the app, Skia, the font, the star catalog and
// the camera firmware) comes from this cache. web/tools/make-sw.mjs fills in
// the file list and a version that changes with any file, at deploy time.
const VERSION = 'dev';
const FILES = [];

const CACHE = `polefaster-${VERSION}`;
const scope = new URL(self.registration.scope);
const ours = new Set(FILES.map((f) => new URL(f, scope).href));
const index = new URL('index.html', scope).href;

self.addEventListener('install', (e) => {
  e.waitUntil((async () => {
    const cache = await caches.open(CACHE);
    // Skip the browser's HTTP cache, which could hold files from the last version.
    await cache.addAll(FILES.map((f) => new Request(new URL(f, scope), { cache: 'reload' })));
    await self.skipWaiting();
  })());
});

self.addEventListener('activate', (e) => {
  e.waitUntil((async () => {
    for (const k of await caches.keys()) if (k.startsWith('polefaster-') && k !== CACHE) await caches.delete(k);
    await self.clients.claim();
  })());
});

self.addEventListener('fetch', (e) => {
  const r = e.request;
  if (r.method !== 'GET') return;
  const url = new URL(r.url);
  url.search = '';
  let key = url.href;
  if (key === scope.href) key = index;
  if (!ours.has(key)) return;
  e.respondWith((async () => (await caches.match(key, { cacheName: CACHE })) ?? fetch(r))());
});
