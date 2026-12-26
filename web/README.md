# SeliaSheets Web

Installable, offline-first student notebooks for modern browsers. [Open the web editor](https://majkey25.github.io/SeliaSheets/app/) or read [web privacy and storage](https://majkey25.github.io/SeliaSheets/privacy/#web). The Pages workflow deploys this directory under `app/` alongside the policy pages.

## Run or install

Install [Blood 0.0.23](https://github.com/anomalyco/blood/releases/tag/v0.0.23), Clang and `wasm-ld` on your PATH. From the repository root, build the eraser and copy the PDF renderer before starting a local preview.

```sh
npm ci --prefix web --ignore-scripts --omit=optional
(cd web/eraser && blood build eraser --target wasm32-unknown --release --emit cdylib -o ../eraser.wasm)
mkdir -p web/vendor
cp app/src/main/assets/licenses/BLOOD-MIT.txt web/vendor/
cp web/node_modules/pdfjs-dist/legacy/build/{pdf.mjs,pdf.worker.mjs} web/vendor/
cp web/node_modules/pdfjs-dist/LICENSE web/vendor/
```

From the repository root, run `python3 -m http.server 4173 --directory web` and open http://localhost:4173. Deploy the files unchanged to an HTTPS static host to install on another device; there is no server application. On iPhone/iPad open the URL in Safari and use **Share → Add to Home Screen**. The first successful load must happen online. Prefer a separate origin from unrelated applications: different paths on the same origin do not isolate IndexedDB.

## Features and limits

- Create named notebooks and pages, type and edit text, choose paper styles, and draw pressure-sensitive ink over a page using a pointer-supported pen. Use the toolbar for pen, highlighter, straight lines, stroke erasing, typing and scrolling. Undo and redo apply to ink on the current page. Use the settings button for zoom, paper, binding, quick colors and finger input. Search checks titles and typed text.
- Use Print / Save PDF for a flattened browser print view of the current notebook. For long text the print view also includes a flowing complete-text appendix. Actual PDF save UI is provided by the OS/browser.
- Use **Export → Back up this notebook** for an editable JSON copy of the open notebook. If you have more than one notebook, **Back up all notebooks** asks for confirmation before downloading the library. Keep these unencrypted files private. Import validates each backup and adds copies without overwriting existing notebooks. Android .seliasheets archives use a different format.
- No accounts, telemetry, remotely loaded runtime dependencies, cloud sync, or note uploads. The app shell is cached by a service worker; notes are stored in IndexedDB. Local storage remembers workspace preferences and the last page ID. Export → Delete this notebook removes one notebook from local storage after confirmation. Other same-origin scripts can access its storage. Browser storage can be lost when site data is cleared or evicted. Don't concurrently edit this library on different tabs; the editor detects conflicting writes and offers the backup export as recovery.
- This is not Android feature parity. PDF import renders up to 24 pages to local JPEG backgrounds and supports editable ink/text layered on them. It does not retain the original PDF or support selectable source text, OCR, forms, password-protected files, or native stylus palm rejection. PDF.js is pinned, copied with its Apache-2.0 license at deployment, and fetched from the same static origin. Existing Web backups remain readable. Older readers may ignore width and highlighting. Apple Pencil pressure, standalone iOS, and system print require physical-device checks before release.

## Verify

`node --test web/*.test.mjs tools/test-eraser.mjs`

The eraser uses a local WebAssembly module for dense pages and falls back to JavaScript on small pages or if the module fails. Tests compare both implementations on the same ink and simulate a failure mid-gesture.

Manual smoke: create a notebook and a second page; type text; draw a stroke; reload; export a backup; import it and verify an independent copy. After first online launch verify page reload in airplane mode, then print the notebook and check text and ink in the Save PDF preview. Node 22+ is recommended for the model tests.
