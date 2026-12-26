import {intersectsStroke} from "./model.mjs";

// The drawing model stays in JavaScript. Only the current gesture borrows
// Wasm memory, and a failed step can be retried before applying any hits.
export async function loadEraser() {
  try {
    const response = await fetch(new URL("./eraser.wasm", import.meta.url));
    if (!response.ok) return null;
    const {instance} = await WebAssembly.instantiate(await response.arrayBuffer());
    instance.exports.__wasm_call_ctors?.();
    return instance.exports;
  } catch {
    return null;
  }
}

function pack(kernel, strokes) {
  if (!kernel) return null;
  let length = 0;
  for (const stroke of strokes) length += 2 + stroke.points.length * 3;
  if (length < 1536) return null;
  const count = strokes.length;
  const bytes = length * 8 + count;
  const address = kernel.blood_alloc(bytes, 16) >>> 0;
  if (!address) return null;
  try {
    const data = new Float64Array(kernel.memory.buffer, address, length);
    let cursor = 0;
    for (const {points, scale = 1, marker} of strokes) {
      data[cursor] = cursor + 2 + points.length * 3;
      data[cursor + 1] = marker ? -scale : scale;
      cursor += 2;
      for (const point of points) {
        data[cursor++] = point[0];
        data[cursor++] = point[1];
        data[cursor++] = point[2];
      }
    }
    const flags = address + length * 8;
    new Uint8Array(kernel.memory.buffer, flags, count).fill(0);
    return {
      step(from, to, radius) {
        if (count !== strokes.length || kernel.sweep(address, length, flags, count, from[0], from[1], to[0], to[1], radius) !== 1) return null;
        return new Uint8Array(kernel.memory.buffer, flags, count);
      },
      close() { kernel.blood_free(address, bytes); },
    };
  } catch (error) {
    kernel.blood_free(address, bytes);
    throw error;
  }
}

export function startEraser(kernel, strokes) {
  const removed = new Set();
  let packed;
  try { packed = pack(kernel, strokes); } catch { packed = null; }
  function close() {
    try { packed?.close(); } catch { /* A trapped module cannot reclaim its buffer. */ }
    packed = null;
  }
  return {
    removed,
    close,
    step(from, to, radius = 10) {
      if (packed) {
        let flags;
        try { flags = packed.step(from, to, radius); } catch { flags = null; }
        if (flags) {
          for (let i = 0; i < flags.length; i++) if (flags[i]) removed.add(i);
          return;
        }
        close();
      }
      strokes.forEach((s, i) => {
        if (!removed.has(i) && intersectsStroke(s, from, to, radius)) removed.add(i);
      });
    },
  };
}
