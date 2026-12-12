// Panel Vitrina como app: guarda SOLO los archivos de la página (html, css, js, íconos, letra) para abrir sin internet.
// Nunca guarda ni toca lo que responde /admin/v1 ni ningún pedido con la clave (Authorization).
// Primero la red (así se ve lo nuevo después de vitrina-actualizar); sin red, la copia guardada.
"use strict";
const VERSION = "{{VERSION}}";
// REV: se sube al cambiar los archivos del panel sin cambiar la versión (así el panel instalado toma lo nuevo).
const REV = 2;
const CACHE = "panel-vitrina-" + VERSION + "." + REV;
const SHELL = ["/panel/", "/panel/app.css?v=" + VERSION, "/panel/app.js?v=" + VERSION, "/panel/manifest.webmanifest",
  "/panel/icon-192.png?v=" + VERSION, "/panel/icon-512.png?v=" + VERSION, "/panel/nunito-sans.woff2"];
const STATIC = /^\/panel\/(|index\.html|app\.css|app\.js|manifest\.webmanifest|icon-192\.png|icon-512\.png|icon-maskable-512\.png|nunito-sans\.woff2)$/;

self.addEventListener("install", (e) => {
  e.waitUntil(caches.open(CACHE).then((c) => c.addAll(SHELL)).catch(() => {}).then(() => self.skipWaiting()));
});

self.addEventListener("activate", (e) => {
  e.waitUntil(caches.keys().then((keys) => Promise.all(keys.filter((k) => k.startsWith("panel-vitrina-") && k !== CACHE).map((k) => caches.delete(k))))
    .then(() => self.clients.claim()));
});

self.addEventListener("fetch", (e) => {
  const req = e.request;
  if (req.method !== "GET" || req.headers.has("Authorization")) return;
  const url = new URL(req.url);
  if (url.origin !== self.location.origin) return;
  const isPage = req.mode === "navigate" && (url.pathname === "/panel" || url.pathname.startsWith("/panel/"));
  if (!isPage && !STATIC.test(url.pathname)) return;
  e.respondWith((async () => {
    const cache = await caches.open(CACHE);
    try {
      const res = await fetch(req);
      if (res.ok && res.type === "basic") cache.put(isPage ? "/panel/" : req, res.clone()).catch(() => {});
      return res;
    } catch (err) {
      const hit = await cache.match(isPage ? "/panel/" : req);
      if (hit) return hit;
      const loose = await cache.match(req, { ignoreSearch: true });
      if (loose) return loose;
      throw err;
    }
  })());
});
