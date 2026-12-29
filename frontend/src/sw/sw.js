// The AHMS Service Worker (AHMS-156): opens the app without a connection. The build puts VERSION and FILES above
// this text (plugin.js). It never touches /api, and takes over only when every AHMS tab is closed, so work is
// never swapped mid-way.
/* global VERSION, FILES, self, caches, fetch, Request, URL */

const CACHE_PREFIX = 'ahms-shell-'
const CACHE = CACHE_PREFIX + VERSION
const APP_PAGE = '/index.html'

self.addEventListener('install', (event) => {
  event.waitUntil(
    // Past the browser's HTTP cache, which may still hold the previous page.
    caches
      .open(CACHE)
      .then((cache) => cache.addAll(FILES.map((file) => new Request(file, { cache: 'reload' })))),
  )
})

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((names) =>
        Promise.all(
          names
            .filter((name) => name.startsWith(CACHE_PREFIX) && name !== CACHE)
            .map((name) => caches.delete(name)),
        ),
      ),
  )
})

/** What to answer from the cache for this request, or null to leave it to the browser. */
function cachedPath(request) {
  if (request.method !== 'GET') return null
  const { origin, pathname } = new URL(request.url)
  if (origin !== self.location.origin) return null
  if (pathname === '/api' || pathname.startsWith('/api/')) return null
  // Every page of the app is the same file; the router reads the address.
  if (request.mode === 'navigate') return APP_PAGE
  return FILES.includes(pathname) ? pathname : null
}

self.addEventListener('fetch', (event) => {
  const path = cachedPath(event.request)
  if (!path) return
  event.respondWith(
    caches
      .open(CACHE)
      // These are the build's own files, whatever headers the web server varies them by.
      .then((cache) => cache.match(path, { ignoreVary: true }))
      .then((cached) => cached ?? fetch(event.request)),
  )
})
