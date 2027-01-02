// Vitrina Pedidos (fase 2): el service worker de la app instalada. Cubre solo /pedidos (Inicio y /pedidos/t/<enlace>), nunca
// las otras páginas del dominio (la guía, el sitio…). Guarda SOLO la página (el "cascarón": la misma página para Inicio y los
// negocios, app.js, app.css y los íconos) para que abra rápido; los datos (/v1/…) siempre se piden al servidor
// y nunca se guardan aquí. La versión del servidor va en el nombre de la caché: después de actualizar se ve lo nuevo.
'use strict';
// "-a1": la versión con los avisos push (cambia el service worker aunque la versión del servidor sea la misma).
var CACHE = 'vitrina-pedidos-{{VERSION}}-a1';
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

// ---------- "Avísame en este celular" (avisos push) ----------
// El servidor manda el aviso cifrado para este celular: {title, body, tag, url}. El tag es el del pedido (el aviso nuevo
// reemplaza al de antes; el de "no había…" va aparte). Si la página del pedido está abierta, se pone al día al momento.
self.addEventListener('push', function (e) {
  var d = {};
  try { d = e.data ? e.data.json() : {}; } catch (x) { d = { body: e.data ? e.data.text() : '' }; }
  var url = typeof d.url === 'string' && d.url.indexOf('/pedidos/') === 0 ? d.url : '/pedidos';
  e.waitUntil(Promise.all([
    self.registration.showNotification(d.title || 'Vitrina Pedidos', {
      body: d.body || 'Tu pedido cambió. Toca para verlo.', tag: d.tag || 'vitrina-pedidos', renotify: true, lang: 'es-DO',
      icon: '/tienda-app/icon-192.png', data: { url: url }
    }),
    self.clients.matchAll({ type: 'window', includeUncontrolled: true }).then(function (list) {
      list.forEach(function (c) { try { c.postMessage({ vp: 'aviso', url: url }); } catch (x) { } });
    })
  ]));
});

// Al tocar el aviso: abre el seguimiento del pedido (en la ventana de la app si ya está abierta).
self.addEventListener('notificationclick', function (e) {
  e.notification.close();
  var url = (e.notification.data && e.notification.data.url) || '/pedidos';
  if (url.indexOf('/pedidos') !== 0) url = '/pedidos';
  e.waitUntil(self.clients.matchAll({ type: 'window', includeUncontrolled: true }).then(function (list) {
    var full = new URL(url, self.location.origin).href;
    for (var i = 0; i < list.length; i++) if (list[i].url === full && 'focus' in list[i]) return list[i].focus();
    for (var j = 0; j < list.length; j++) {
      var c = list[j];
      if (new URL(c.url).pathname.indexOf('/pedidos') === 0 && 'navigate' in c) return c.navigate(full).then(function (w) { return w ? w.focus() : self.clients.openWindow(full); }, function () { return self.clients.openWindow(full); });
    }
    return self.clients.openWindow(full);
  }));
});
