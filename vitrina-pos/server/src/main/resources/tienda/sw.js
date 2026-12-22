// Vitrina Pedidos (fase 2): el service worker de la app instalada. Cubre solo /pedidos (Inicio y /pedidos/t/<enlace>), nunca
// las otras páginas del dominio (la guía, el sitio…). Guarda SOLO la página (el "cascarón": la misma página para Inicio y los
// negocios, app.js, app.css y los íconos) para que abra rápido; los datos (/v1/…) siempre se piden al servidor
// y nunca se guardan aquí. La versión del servidor va en el nombre de la caché: después de actualizar se ve lo nuevo.
'use strict';
var CACHE = 'vitrina-pedidos-{{VERSION}}';
var SHELL = ['/pedidos', '/tienda-app/app.js?v={{VERSION}}', '/tienda-app/app.css?v={{VERSION}}', '/tienda-app/icon-192.png', '/tienda-app/nunito-sans.woff2', '/pedidos/manifest.webmanifest'];

self.addEventListener('install', function (e) {
  e.waitUntil(caches.open(CACHE).then(function (c) { return c.addAll(SHELL); }).then(function () { return self.skipWaiting(); }));
});

self.addEventListener('activate', function (e) {
  e.waitUntil(caches.keys().then(function (keys) {
    return Promise.all(keys.filter(function (k) { return k.indexOf('vitrina-pedidos-') === 0 && k !== CACHE; }).map(function (k) { return caches.delete(k); }));
  }).then(function () { return self.clients.claim(); }));
});

function isApp(path) { return path === '/pedidos' || (path.indexOf('/pedidos/') === 0 && path !== '/pedidos/manifest.webmanifest'); }

self.addEventListener('fetch', function (e) {
  var req = e.request;
  if (req.method !== 'GET') return;
  var url = new URL(req.url);
  if (url.origin !== self.location.origin) return;
  // Los datos nunca se guardan: los pide la página al servidor.
  if (url.pathname.indexOf('/v1/') === 0) return;
  // La página de la app (Inicio y las páginas de los negocios): se abre la guardada al instante y se busca la nueva por detrás.
  if (req.mode === 'navigate' && isApp(url.pathname)) {
    e.respondWith(caches.open(CACHE).then(function (c) {
      return c.match('/pedidos').then(function (cached) {
        var fresh = fetch(req).then(function (r) { if (r.ok) c.put('/pedidos', r.clone()); return r; });
        if (cached) { fresh.catch(function () { }); return cached; }
        return fresh;
      });
    }));
    return;
  }
  // Los archivos de la página (los que cambian llevan la versión en el enlace).
  if (url.pathname.indexOf('/tienda-app/') === 0 || url.pathname === '/pedidos/manifest.webmanifest') {
    e.respondWith(caches.open(CACHE).then(function (c) {
      return c.match(req).then(function (hit) {
        return hit || fetch(req).then(function (r) { if (r.ok && (url.pathname.indexOf('/tienda-app/icon') === 0 || url.pathname === '/tienda-app/nunito-sans.woff2' || url.search)) c.put(req, r.clone()); return r; });
      });
    }));
  }
});
