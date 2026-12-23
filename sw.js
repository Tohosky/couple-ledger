const CACHE_NAME = 'couple-ledger-v5';
const SHELL_URLS = [
  '/couple-ledger/',
  '/couple-ledger/index.html',
  '/couple-ledger/manifest.json',
  '/couple-ledger/icon-192.png',
  '/couple-ledger/icon-512.png',
  'https://cdn.jsdelivr.net/npm/chart.js@4.4.1/dist/chart.umd.min.js'
];

self.addEventListener('install', (e) => {
  e.waitUntil(
    caches.open(CACHE_NAME)
      .then((cache) => cache.addAll(SHELL_URLS))
      .catch(() => {})
      .then(() => self.skipWaiting())
  );
});

self.addEventListener('activate', (e) => {
  e.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', (e) => {
  const url = e.request.url;
  if (e.request.method !== 'GET' || url.includes('script.google.com') || url.includes('script.googleusercontent.com')) {
    return;
  }
  const isNav = e.request.mode === 'navigate' || (e.request.headers.get('accept') || '').includes('text/html');
  e.respondWith(
    caches.open(CACHE_NAME).then((cache) =>
      cache.match(e.request, { ignoreSearch: isNav }).then((cached) => {
        const netFetch = fetch(e.request).then((resp) => {
          if (resp && (resp.status === 200 || resp.type === 'opaque')) {
            const key = isNav ? '/couple-ledger/' : e.request;
            cache.put(key, resp.clone()).catch(() => {});
          }
          return resp;
        }).catch(() => cached);
        return cached || netFetch;
      })
    )
  );
});
