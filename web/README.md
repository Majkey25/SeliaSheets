# SeliaSheets Web

Installable, offline-first student notebooks for modern browsers. This standalone edition lives entirely in `web/`; it does not change the Android build, app storage, or published site.

## Run or install

For a local preview install the locked PDF renderer and copy the static runtime before starting the server:

```sh
npm ci --prefix web --ignore-scripts --omit=optional
mkdir -p web/vendor
cp web/node_modules/pdfjs-dist/legacy/build/{pdf.mjs,pdf.worker.mjs} web/vendor/
```

From the repository root, run `python3 -m http.server 4173 --directory web` and open http://localhost:4173. Deploy the files unchanged to an HTTPS static host to install on another device; there is no server application. On iPhone/iPad open the URL in Safari and use **Share → Add to Home Screen**. The first successful load must happen online. Prefer a separate origin from unrelated applications: different paths on the same origin do not isolate IndexedDB.

## Features and limits

- Create named notebooks and pages, type and edit text, choose paper styles, and draw pressure-sensitive ink over a page using a pointer-supported pen. Use the Pen/Text buttons to switch layers and Undo ink to remove the last stroke.
- Use Print / Save PDF for a flattened browser print view of the current notebook. For long text the print view also includes a flowing complete-text appendix. Actual PDF save UI is provided by the OS/browser.
- Backup produces the web edition's editable JSON format. Import validates contents and adds copies without overwriting existing notebooks. Use backups before clearing website data; they are not encrypted. Android .seliasheets archives are not interchangeable.
- No accounts, telemetry, remotely loaded runtime dependencies, cloud sync, or note uploads. The app shell is cached by a service worker; notes are stored in IndexedDB. Other same-origin scripts can access its storage. Browser storage can be lost when site data is cleared or evicted. Don't concurrently edit this library on different tabs; the editor detects conflicting writes and offers the backup export as recovery.
- This is not Android feature parity. PDF import renders up to 24 pages to local JPEG backgrounds and supports editable ink/text layered on them. It does not retain the original PDF or support selectable source text, OCR, forms, password-protected files, or native stylus palm rejection. PDF.js is pinned, copied with its Apache-2.0 license at deployment, and fetched from the same static origin. Existing Web backups remain readable. Apple Pencil pressure, standalone iOS, and system print require physical-device checks before release.

## Verify

`node --test web/*.test.mjs`

Manual smoke: create a notebook and a second page; type text; draw a stroke; reload; export a backup; import it and verify an independent copy. After first online launch verify page reload in airplane mode, then print the notebook and check text and ink in the Save PDF preview. Node 22+ is recommended for the model tests.
