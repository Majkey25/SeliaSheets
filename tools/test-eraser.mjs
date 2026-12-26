import test from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { startEraser } from "../web/eraser.mjs";

const bytes = await readFile(new URL("../web/eraser.wasm", import.meta.url));
const {instance, module} = await WebAssembly.instantiate(bytes);
const kernel = instance.exports;
kernel.__wasm_call_ctors?.();

function tracked(overrides = {}) {
  const calls = {steps: 0, frees: 0};
  return {
    calls, ...kernel,
    sweep(...args) { calls.steps++; return kernel.sweep(...args); },
    blood_free(...args) { calls.frees++; kernel.blood_free(...args); },
    ...overrides,
  };
}

test("the compiled module uses no host imports and agrees with JS on every sweep", () => {
  assert.deepEqual(WebAssembly.Module.imports(module), []);
  let seed = 937;
  const rand = () => (seed = Math.imul(1664525, seed) + 1013904223 >>> 0) / 4294967296;
  const strokes = Array.from({length: 800}, (_, i) => {
    const x = rand()*950, y = rand()*1350;
    return {
      points: Array.from({length: 1 + i % 64}, () => [x + 50*rand(), y + 50*rand(), rand()]),
      marker: i % 4 === 0, scale: [.5, 1, 2][i % 3],
    };
  });
  const wasm = tracked(), accelerated = startEraser(wasm, strokes), reference = startEraser(null, strokes);
  for (let i=0; i<96; i++) {
    const a = [rand()*1000, rand()*1414], b = i%2 ? [a[0]+90,a[1]+40] : a;
    reference.step(a,b);
    accelerated.step(a,b);
    assert.deepEqual(accelerated.removed, reference.removed);
  }
  accelerated.close();
  assert.deepEqual(wasm.calls, {steps: 96, frees: 1});
});

test("boundary hits, fast crossings and a failed step preserve earlier removals", () => {
  const strokes = Array.from({length: 700}, (_, i) => ({points: [[100, i*2, .5], [300, i*2, .5]]}));
  const next = startEraser(null, strokes);
  let failed = false;
  const wasm = tracked({sweep(...args) {
    if (failed) throw new WebAssembly.RuntimeError("test trap");
    return kernel.sweep(...args);
  }});
  const session = startEraser(wasm, strokes);
  for (const [from,to] of [[[200,0],[200,100]],[[100,202.25],[100,202.25]],[[100,800],[100,900]]]) {
    next.step(from,to,0);
    session.step(from,to,0);
    assert.deepEqual(session.removed, next.removed);
    if (to[1] > 200) failed = true;
  }
  assert.ok(session.removed.has(100));
  session.close();
  assert.equal(wasm.calls.frees, 1);
});

test("new gestures start empty and out-of-memory keeps JS active", () => {
  const strokes = Array.from({length: 512}, () => ({marker: true, points: [[50,75,.5]]}));
  for (const engine of [kernel, kernel, tracked({blood_alloc() { return 0; }})]) {
    const session = startEraser(engine, strokes);
    session.step([50,49],[50,49]);
    assert.equal(session.removed.size, 0);
    session.step([50,50],[50,50]);
    assert.equal(session.removed.size, 512);
    session.close();
  }
});

test("small pages skip Wasm and closing a gesture releases the page buffer", () => {
  const wasm = tracked();
  const line = {points: [[100, 200, .5], [300, 200, .5]]};
  const small = startEraser(wasm, [line]);
  small.step([200, 190], [200, 210]);
  assert.deepEqual([...small.removed], [0]);
  small.close();
  assert.deepEqual(wasm.calls, {steps: 0, frees: 0});

  const page = Array(8000).fill(line);
  const sizes = [];
  for (let i=0; i<10; i++) {
    const gesture = startEraser(wasm, page);
    gesture.step([0, 0], [0, 5]);
    gesture.close();
    gesture.close();
    sizes.push(wasm.memory.buffer.byteLength);
  }
  assert.deepEqual(wasm.calls, {steps: 10, frees: 10});
  assert.equal(sizes.at(-1), sizes[1]);
});

test("an initial touch erases a long stroke without packing it or changing the drawing", () => {
  const points = Array.from({length: 6000}, (_, i) => [100 + i/10, 300, .5]);
  const pen = {points, scale: 2};
  const wasm = tracked();
  const gesture = startEraser(wasm, [pen]);
  gesture.step([100, 304.5], [100, 304.5], 0);
  assert.deepEqual([...gesture.removed], [0]);
  gesture.close();
  assert.deepEqual(wasm.calls, {steps: 0, frees: 0});
  assert.equal(pen.points.length, 6000);

  const marker = {points: points.map(([x, y, p]) => [x, y+100, p]), marker: true};
  const page = [pen, marker];
  const original = structuredClone(page);
  const mixed = startEraser(wasm, page);
  mixed.step([100, 415], [100, 415], 0);
  assert.deepEqual([...mixed.removed], [1]);
  mixed.step([500, 298], [500, 298], 0);
  assert.deepEqual(mixed.removed, new Set([0, 1]));
  mixed.close();
  assert.deepEqual(wasm.calls, {steps: 2, frees: 1});
  assert.deepEqual(page, original);
});
