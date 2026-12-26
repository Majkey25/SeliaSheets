import assert from "node:assert/strict";
import {readFile} from "node:fs/promises";
import test from "node:test";
import {runInNewContext} from "node:vm";

const source = await readFile(new URL("./sw.js", import.meta.url), "utf8");
const scope = "https://example.test/SeliaSheets/app/";

function worker(unavailable) {
  const handlers = {};
  const entries = new Set();
  const url = path => new URL(path, scope).href;
  const cache = {
    async addAll(paths) {
      if (paths.includes(unavailable)) throw new TypeError("Failed to fetch");
      for (const path of paths) entries.add(url(path));
    },
    async add(path) { await this.addAll([path]); },
    async match(request) {
      const key = request.url ?? url(request);
      return entries.has(key) ? key : undefined;
    },
  };
  runInNewContext(source, {
    URL,
    self: {
      registration: {scope},
      addEventListener(name, handler) { handlers[name] = handler; },
    },
    caches: {async open() { return cache; }},
    fetch: async () => { throw new TypeError("Offline"); },
  });
  return {
    install() { return new Promise(resolve => handlers.install({waitUntil: resolve})); },
    request(path, method = "GET") {
      let response;
      handlers.fetch({request: {url: url(path), method}, respondWith(p) { response = p; }});
      return response;
    },
  };
}

test("a missing or blocked Wasm module leaves the JavaScript editor available offline", async () => {
  const sw = worker("./eraser.wasm");
  await sw.install();
  for (const file of ["index.html", "app.mjs", "model.mjs", "eraser.mjs"]) {
    assert.equal(await sw.request(file), scope + file);
  }
  await assert.rejects(sw.request("eraser.wasm"), /Offline/);
});

test("offline Wasm uses only the existing exact GET allowlist", async () => {
  const sw = worker();
  await sw.install();
  assert.equal(await sw.request("eraser.wasm"), scope + "eraser.wasm");
  for (const path of ["../eraser.wasm", "eraser.wasm?v=2", "other.wasm", "https://other.test/eraser.wasm"]) {
    assert.equal(sw.request(path), undefined);
  }
  assert.equal(sw.request("eraser.wasm", "POST"), undefined);
});

test("the JavaScript fallback remains a required part of the shell", async () => {
  await assert.rejects(worker("./eraser.mjs").install(), /Failed to fetch/);
});
