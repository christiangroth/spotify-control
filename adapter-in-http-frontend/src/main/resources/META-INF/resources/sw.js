// Service worker for the spotify-control web app.
// Intentionally minimal: no fetch handler and no caching, so all requests keep going straight to the server.
// It exists so the home screen web app has an active service worker, which is the prerequisite for web push.

self.addEventListener('install', function () {
  self.skipWaiting();
});

self.addEventListener('activate', function (event) {
  event.waitUntil(self.clients.claim());
});
