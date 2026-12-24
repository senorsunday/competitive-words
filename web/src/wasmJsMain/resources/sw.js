const CACHE_NAME = 'cw-wasm-v2';
const CORE_ASSETS = [
  './',
  './index.html',
  './styles.css',
  './app.js',
  './multiplayer.js',
  './manifest.webmanifest',
  './icon.svg'
];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME)
      .then((cache) => cache.addAll(CORE_ASSETS).catch(() => {}))
      .then(() => self.skipWaiting())
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

// Webpack names the engine by its content hash, so a cached copy never goes stale.
function isImmutableAsset(url) {
  return url.pathname.toLowerCase().endsWith('.wasm');
}

// Served from cache at once, then refreshed for the next visit: these keep their names when they change.
function isRevalidatedAsset(url) {
  const path = url.pathname.toLowerCase();
  return path.endsWith('.lex') ||
    path.endsWith('.lex.gz') ||
    path.endsWith('.ttf') ||
    path.endsWith('.woff2') ||
    path.endsWith('.svg');
}

function fetchAndCache(req, options) {
  return fetch(req, options).then((res) => {
    if (res && res.ok) {
      const clone = res.clone();
      caches.open(CACHE_NAME).then((cache) => cache.put(req, clone)).catch(() => {});
    }
    return res;
  });
}

self.addEventListener('fetch', (event) => {
  const req = event.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin !== self.location.origin) return;

  if (isImmutableAsset(url)) {
    event.respondWith(caches.match(req).then((cached) => cached || fetchAndCache(req)));
    return;
  }

  if (isRevalidatedAsset(url)) {
    event.respondWith(
      caches.match(req).then((cached) => {
        if (!cached) return fetchAndCache(req);
        event.waitUntil(fetchAndCache(req, { cache: 'no-cache' }).catch(() => {}));
        return cached;
      })
    );
    return;
  }

  // Network-first for HTML/JS/CSS so updates deploy immediately while still working offline
  event.respondWith(
    fetchAndCache(req).catch(() =>
      caches.match(req).then((cached) => {
        if (cached) return cached;
        // Only a page load may fall back to the app shell; scripts and data must fail as themselves.
        return req.mode === 'navigate' ? caches.match('./index.html') : Response.error();
      })
    )
  );
});
