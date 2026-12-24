const cacheName = "seliasheets-web-v1";
const shell = ["./","./index.html","./style.css","./app.mjs","./model.mjs","./manifest.webmanifest","./icon.svg"];
self.addEventListener("install", e => e.waitUntil(caches.open(cacheName).then(cache => cache.addAll(shell))));
self.addEventListener("activate", e => e.waitUntil((async () => {
  for (const key of await caches.keys()) if (key.startsWith("seliasheets-web-") && key !== cacheName) await caches.delete(key);
  await self.clients.claim();
})()));
self.addEventListener("fetch", e => {
  const request = e.request;
  if (request.method !== "GET") return;
  const url = new URL(request.url);
  if (!shell.some(path => new URL(path, self.registration.scope).href === url.href) && !(request.mode === "navigate" && url.origin === location.origin && url.pathname === new URL(self.registration.scope).pathname)) return;
  e.respondWith(caches.open(cacheName).then(async cache => request.mode === "navigate" ? (await fetch(request).catch(() => null)) || (await cache.match("./index.html")) : (await cache.match(request)) || fetch(request)));
});
