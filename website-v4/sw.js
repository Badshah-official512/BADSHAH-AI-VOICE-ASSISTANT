/* BADSHAH AI service worker (v7.3) — precached shell + network-first pages, cache-first assets
   WS4 offline fix (2026-11-30): the shell is precached at install so the app OPENS without net.
   Pages are network-first (updates keep flowing online) + stored on success + cache fallback,
   with navigations falling back to the cached shell. A fetch failure NEVER rejects respondWith. */
const CACHE = 'badshah-v790-3'; /* bumped 2026-11-30 (WS4 offline fix): activate purges the badshah-v790-2 cache. version.json stays 33/7.9.0 — the SW cache name is the version signal, as in the blur fix. */
const SHELL = ['/', '/app.html', '/app-ui.css', '/orb.css', '/bh-core.js', '/config.js',
  '/bh-app.js', '/orb.js', '/manifest.webmanifest', '/manifest.json',
  '/icon-192.png', '/icon-512.png', '/version.json', '/icon.png',
  /* WS4 FIX (2026-11-30, D5): version.json + icon.png were fetched on every boot
     but never precached, so they 504'd on a cold offline open after a single online
     load. Cache name stays badshah-v790-3 — the changed sw.js bytes trigger the
     SW update and the same-name cache is refilled on install. */
  '/assets/face-orb.webp', '/assets/badshah-body-red.webp', '/assets/badshah-hero-red.webp',
  '/assets/chat-bg-v4.webp', '/assets/fonts/fonts-local.css',
  '/assets/fonts/inter-400.woff2', '/assets/fonts/inter-600.woff2',
  '/assets/fonts/inter-700.woff2', '/assets/fonts/inter-800.woff2',
  '/assets/fonts/baloo-2-700.woff2', '/assets/fonts/baloo-2-800.woff2'];
self.addEventListener('install', e => {
  /* Per-entry catch: one missing file must not fail the whole precache (c.addAll would). */
  e.waitUntil(caches.open(CACHE).then(c => Promise.all(SHELL.map(u => c.add(u).catch(() => {})))));
  self.skipWaiting();
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(ks => Promise.all(ks.filter(k => k !== CACHE).map(k => caches.delete(k)))).then(() => self.clients.claim()));
});
self.addEventListener('fetch', e => {
  const url = new URL(e.request.url);
  if (e.request.method !== 'GET' || url.origin !== location.origin) return;
  if (url.pathname.startsWith('/assets/') || url.pathname === '/manifest.webmanifest') {
    e.respondWith(caches.open(CACHE).then(async c => {
      const hit = await c.match(e.request);
      if (hit) return hit;
      try {
        const res = await fetch(e.request);
        if (res.ok) c.put(e.request, res.clone());
        return res;
      } catch (err) {
        /* WS4: a cache miss offline used to reject respondWith (ERR_FAILED). Never reject. */
        return new Response('Offline', { status: 504, statusText: 'Offline' });
      }
    }));
    return;
  }
  /* Pages / CSS / JS: network-first, store a good copy, fall back to cache;
     navigations fall back to the cached shell itself. */
  e.respondWith((async () => {
    try {
      const res = await fetch(e.request);
      if (res.ok) { const c = await caches.open(CACHE); c.put(e.request, res.clone()); }
      return res;
    } catch (err) {
      const hit = await caches.match(e.request);
      if (hit) return hit;
      if (e.request.mode === 'navigate') {
        const shell = await caches.match('/app.html');
        if (shell) return shell;
      }
      return new Response('Offline', { status: 504, statusText: 'Offline' });
    }
  })());
});
