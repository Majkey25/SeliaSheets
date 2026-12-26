const cacheName = "seliasheets-web-v10-penjot";
const shell = ["./","./index.html","./style.css","./app.mjs","./model.mjs","./eraser.mjs","./icons.mjs","./pdf-import.mjs","./vendor/pdf.mjs","./vendor/pdf.worker.mjs","./manifest.webmanifest","./icon.svg","./icon-180.png","./icon-192.png","./icon-512.png"];
const wasm = "./eraser.wasm";
const allowed = new Set([...shell, wasm].map(path => new URL(path, self.registration.scope).href));
self.addEventListener("install", e => e.waitUntil((async () => {
  const cache = await caches.open(cacheName);
  await cache.addAll(shell);
  try { await cache.add(wasm); } catch { /* The JavaScript eraser works offline on its own. */ }
})()));
self.addEventListener("activate", e => e.waitUntil((async () => {
  for (const key of await caches.keys()) if (key.startsWith("seliasheets-web-") && key !== cacheName) await caches.delete(key);
  await self.clients.claim();
})()));
self.addEventListener("fetch", e => {
  const request = e.request;
  if (request.method !== "GET") return;
  const url = new URL(request.url);
  if (!allowed.has(url.href) && !(request.mode === "navigate" && url.origin === location.origin && url.pathname === new URL(self.registration.scope).pathname)) return;
  e.respondWith(caches.open(cacheName).then(async cache => (await cache.match(request.mode === "navigate" ? "./index.html" : request)) || fetch(request)));
});
