# Changelog

All notable changes to PenJot are documented here.

## [0.14.0] - 2026-12-27

* Find pages across notebooks, search imported PDFs and return to the page you were reading. Save favorite pens and create a notebook without leaving search.

## [0.13.3] - 2026-12-26

* SeliaSheets is now PenJot. Your notebooks, handwriting and existing backup files still work. New backups use the PenJot name.

## [0.13.2] - 2026-12-26

* Export a single notebook from the backup screen. Android now checks the memory needed for restore before writing the backup.
* Short PDF exports render imported pages at up to twice the previous resolution in each direction.
* The web editor cancels accidental multi-touch marks, retains pen pressure changes and redraws an eraser preview at most once per frame.
* The web editor retries an interrupted save and protects unsaved work from further edits if storage remains unavailable. You can still export the notes.
* Restore a full 200-notebook backup on a fresh browser. Printing reuses a single drawing surface and identifies unreadable images.

## [0.13.1] - 2026-12-26

* Android uses Blood to test dense pen strokes against the lasso and both eraser modes on ARM64. Other devices keep the Kotlin implementation.
* The web eraser processes a page in WebAssembly and keeps the JavaScript fallback for browsers without support.

## [0.13.0] - 2026-12-26

* Android reuses decoded handwriting for lasso and whole-stroke eraser gestures. Distant strokes skip exact segment checks.
* Android writing mode supports Ctrl+F for notebook search, Ctrl+N to add pages and Ctrl+Y to redo.
* The [web editor](https://majkey25.github.io/SeliaSheets/app/) adds highlighting, straight lines, stroke erasing, undo and redo, search, paper zoom and optional binding. Users can choose pen-only or finger input.
* In the web editor, drawing no longer repaints all previous strokes on every pointer movement. The editor remembers the last page. Users can delete individual notebooks.
* The landing page now links directly to the web editor. Policies cover browser storage, backup limits, shared origins and deletion.

## [0.12.0] - 2026-12-26

* Write with a pen or finger on a fresh install. Change the input mode for the open notebook in the editor. Existing notebooks and saved defaults keep their previous choice.
* Pick ink colors and widths directly. Tap the eraser once to use it and again to choose a mode.
* Move the toolbar to the top or bottom, hide tools while writing and fit the page after zooming.
* Turn paper effects, page numbers, guides, swipe navigation and quick controls on or off. Display settings leave the document and its PDF export intact.
* Keep ink aligned with ruled, dotted and squared paper when you resize the page. The editor uses the same spacing as the PDF.
* Switch the library between covers and a list. Filter favorites, sort by name or last edit, and clear the search in one tap.
* Keep your filter and sorting choices when returning from a notebook. Back now respects the active pane in split view.
* Reuse the lasso outline as it grows and skip unnecessary tool checks during pointer movement.

## [0.11.0] - 2026-12-23

### Added

* Redraw the visible part of a zoomed PDF page at screen resolution, so small print stays readable while you annotate.

### Changed

* Prepare handwriting in the background and load the previous and next page ahead of time, so turning a crowded page no longer freezes the app.
* Draw finished handwriting from one graphics layer. Pinching, panning, and adding a stroke no longer redraw every stroke on the page.
* Save only the strokes that changed. Writing or erasing on a full page no longer reads or rewrites the whole page.
* Keep the PDF renderer ready between pages of the same document and pass its pixels without a PNG round trip. PDF pages, thumbnails, and search start faster.
* Prepare page thumbnails in the background, so scrolling Contents stays smooth.
* Compile the app's own code when it is installed instead of after days of use.
* Update AndroidX Ink to 1.1.0-alpha14.

### Fixed

* Keep up to 100 Undo steps on crowded pages. Each step used to store a full copy of the page, so a full page could keep only a few.
* Keep the first pen stroke when the pen lands while your fingers still zoom or move the page, and put it under the pen.
* Delete selections of more than 999 strokes on Android 10 and 11.
* Keep resized or rotated handwriting in its new place while the change is saved.
* Restore backups of large libraries and pages with many photos. The app could create such a backup and then refuse to restore it.
* Restore backups that contain a line or arrow next to a page edge, or page text that is longer in this device's font.
* Shorten or export page text that no longer fits after moving to a device with another font.
* Import Word files that have page numbers in the header or footer.
* Export photos to PDF with twice the detail. Notebooks with hundreds of photos keep the previous detail to save memory.
* Leave `E=` and `pi=` alone while you write a formula, use your own value for `e`, accept a decimal comma, and stop showing rounding noise such as 0.30000000000000004.
* Show the current number of notebooks and pages on the Backup screen.
* Keep a new notebook form or rename dialog open when the device rotates.

## [0.10.5] - 2026-12-13

### Fixed

* Keep the eraser small on screen as you zoom in. A circle shows its reach for both eraser modes.
* Select a stroke only when more than half of its points are inside the lasso. Show one outline around the selection.
* Move selected handwriting with your finger or pen on a zoomed page. The preview follows the drag and stays in place while the change is saved.
* Reuse unchanged ink when the page updates and skip detailed erasing work on distant strokes.

## [0.10.4] - 2026-12-12

### Fixed

* Keep a delayed autosave from bringing back page text you just deleted.
* Check that the notebook in Trash still matches the one you selected before deleting it permanently.

### Changed

* Read only page text and text boxes for Word export, preserving page breaks and text order.

## [0.10.3] - 2026-10-31

### Fixed

- Reuse the ink viewport transformation matrix during layout while preserving the native renderer's independent snapshots.
- Show singular notebook and page counts correctly in the backup summary.

## [0.10.2] - 2026-10-31

### Changed

- Use the current AndroidX window API for edge-to-edge display, preserving navigation-button contrast and theme-aware system icons.
- Update the hash-locked CI packaging dependency to address GHSA-xmj3-9gf7-h52w. Python tooling is not included in the Android app.

## [0.10.1] - 2026-10-31

### Fixed

- Keep the drawing tools and notebook creation actions above the phone keyboard.
- Keep the current PDF image visible while resizing and avoid rendering intermediate resize frames.
- Preserve the last page thumbnail when an obsolete preview load is cancelled.

## [0.10.0-beta.5] - 2026-10-24

### Fixed

- Remove external donation actions from Google Play builds while preserving them in GitHub APKs.
- Open the source directory directly from Play builds, keeping privacy and license links available.

## [0.10.0-beta.2] - 2026-10-13

### Added

- Thirteen appearance choices, custom light/dark colors, interface fonts, text sizes, and corner styles.
- Move pages earlier or later from Contents, including filtered chapter and bookmark views.
- Restore the selected page, workspace context, and inline text drafts after process recreation.

### Fixed

- Keep newly saved ink visible until the canonical page reaches the screen, including shape conversion and Undo.
- Keep stored ink above page text when switching between writing and typing; retain native text input.
- Correct moving pinch coordinates, slow stylus selection drags, rotated image movement, and transform state after Undo.
- Preserve batched stylus input when a barrel button changes the tool.
- Keep images needed by Undo after page deletion and select the neighboring page.
- Complete typed arithmetic after IME composition without making overflowing text unsavable.
- Reject unsupported Word equations rather than silently discarding them; preserve image proportions in PDF export.
- Validate backup entry paths and directory payloads, reduce retained validation payloads, and clean abandoned restore staging without deleting an active restore.
- Bound native PDF operations to 30 seconds in the isolated renderer. A timed-out renderer disconnects concurrent PDF operations; retry the failed operation.
- Release PDF service connections when binding is rejected or denied by Android permissions.
- Preserve the selected import location after process recreation and honor combined app/system text size in compact layouts.
- Keep notebook text geometry independent of the interface font, matching stored layout and export.
- Erase corrected vector shapes by their outline, preserving mixed ink/shape Undo; keep legacy shape geometry stable across zoom and PDF export.
- Release OCR bitmaps on cancellation and avoid temporary segment lists during erasing.

### Verification limits

- Local acceptance uses the connected Android 10 phone. Emulator compatibility jobs remain available only by explicit manual CI dispatch.
- Injected stylus tests do not certify physical pressure, tilt, hover, palm rejection, or vendor handwriting keyboards. Those require a compatible tablet and active pen.
- Word/PowerPoint conversion and flattened PDF export retain the limits in `docs/IMPORT_FORMATS.md`.

## [0.10.0-beta.1] - 2026-09-27

### Added

- Import ordinary PPTX slides locally as annotatable notebook pages, preserving chapter placement.
- Import TXT and literal Markdown as editable page text, and BMP/GIF files as still images.
- Read bundled renderer licenses offline in Settings.

### Fixed

- Keep content from the previous page out of a newly opened page's draft. Editing waits for the matching page data; save and Back remain available while loading.
- Open notebooks by tapping their titles, with a separate accessible actions button.
- Clear old search results before showing the selected result's highlight.
- Stop cancelled PDF exports before publishing incomplete output.
- Reject incomplete images during import and backup restore.
- Render presentations on older Android WebViews and preserve chart category labels.

### Limits

- PPTX conversion creates static, rasterized PDF backgrounds, not editable PowerPoint objects. It supports up to 100 slides and 32 MiB input. Fonts and some effects may differ; export from PowerPoint to PDF when exact layout matters.
- Legacy Office, OpenDocument, spreadsheets, and SVG are not general import formats. See [supported formats](docs/IMPORT_FORMATS.md).

## [0.9.0-beta.1] - 2026-09-23

### Added

- Three-step notebook, input, and backup introduction. Skip it or reopen it from Settings.
- Six Material color palettes with light/dark previews, named selections, and keyboard controls. Paper and drawings keep their colors.
- Optional notebook-opening cover animation. New installations start with animations off; existing choices are preserved.
- Import ordinary `.docx` body text as editable pages after the current page. Export typed page text and text boxes to a new `.docx`.

### Fixed

- Save drafts in both workspace panes before Word or PDF export. Failed saves retain the export destination for retry.
- Resume settings observation after temporary storage-read failures, without resetting the last known preferences.

### Limits

- Word conversion is plain text, not full Word editing. Images, styles, headers, notes, and source layout remain only in the original file. Original Word files are not included in notebook backups.
- Word imports are limited to 16 MiB compressed, 32 MiB inflated, 1,000,000 content characters, and 2,000 inserted pages. XML size, nesting, and event limits also apply. Unsafe or unsupported files fail before page insertion.
- Native PDF source-text editing remains a capability test, not an available editor tool. PDF annotation and flattened export are unchanged.

## [0.8.0-beta.2] - 2026-09-22

### Added

- Open a second notebook in a resizable tablet split or a phone dialog, with independent pages, drafts, and zoom.
- Search PDF body text and stored highlights, underlines, and strikeouts. Open matches at their page region. Scanned pages and older Android versions use opt-in local OCR.
- Insert note pages or PDF slides after the current page while preserving its chapter and paper dimensions.
- Choose custom RGB/hex brush colors and pen/pencil opacity without losing opacity when changing presets.
- Filter bookmarked pages, jump to a page number, or preview page position with a slider.

### Fixed

- Save both editor sessions before leaving the workspace. Failed writes retain drafts and offer Retry.
- Keep popup controls visible above the keyboard, including after activity recreation.
- Prevent stale Undo history from replacing content edited through another session.
- Retire successfully saved page drafts so later navigation cannot overwrite another pane's newer text.
- Preserve completed ink when replacing drawing surfaces during resizing, backgrounding, or reattachment.
- Route search-result navigation through the existing text and ink save barrier.
- Use state-based name fields, focus the chapter/page name editor, and support keyboard Done. Chapter names now follow the storage limit before saving.
- Keep tool icons readable independently of the selected brush opacity and color.
- Preserve pen color, opacity, and page-space width when correcting shapes, including backup and PDF/PNG exports. Transparent arrow joins no longer darken from overlapping paint passes.
- Keep PDF and image assets when cancellation arrives after their database insert commits.

## [0.7.0-beta.2] - 2026-09-12

### Fixed

- Selecting a diagram no longer offers unrelated native PDF text outside the selected area. Off-region results fall back to local OCR or image capture.

## [0.7.0-beta.1] - Unreleased candidate

### Added

- Select PDF text with Lasso, then copy, highlight, underline, or strike out the selection. Android 15+ uses native PDF text. Older devices and scanned pages use local OCR when enabled.
- Copy text or capture a page region into a notebook with a link back to its source. Captures include PDF content, text, annotations, and ink.
- Edit, recolor, duplicate, delete, and undo text marks. Move and resize captured images with the existing selection handles.

### Fixed

- Finger taps select content in Lasso mode without enabling finger drawing. Swipes and pinches retain page navigation and zoom behavior.
- Small text marks retain their size when moved or duplicated.
- Exported highlights preserve black source text. Small image captures preserve detail instead of downsampling the full image to the crop size.

### Changed

- Editable backups use format 6 for PDF marks and source links. Formats 1–5 remain readable. New backups require an updated reader.
- Room migration 4→5 preserves existing content and adds nullable annotation metadata.

## [0.6.4-beta.1] - 2026-09-12

### Fixed

- Settings refreshes no longer replace highlights while their saves are pending. Failed saves remove unsaved ink, and completed groups reconcile with the latest page snapshot.
- Highlighter opacity is validated so an invisible saved brush setting cannot disagree with the controls.

### Added

- Highlighter opacity slider from 10% to 80%. Color changes preserve opacity. The unrelated Smart shapes switch is hidden for highlighters.

## [0.6.3-beta.1] - 2026-09-12

### Fixed

- Live ink stays under the pen on zoomed and panned pages. The low-latency drawing surface is limited to the visible viewport without changing stored stroke coordinates.
- Native screen-pixel regressions cover highlighter visibility before pen-up, after handoff, and after saving without switching tools.

## [0.6.2-beta.1] - 2026-09-08

### Fixed

- Pressing or releasing either stylus barrel button during a stroke switches between ink and erasing without changing the selected tool.
- Ink and eraser edits commit in their original order, including when a palm is touching the page.
- Finished strokes survive immediate page removal. Back, Undo, Redo, and keyboard page navigation wait for pending ink.
- Retained input excludes duplicate samples and predictions while preserving the zoom transform and supported pen axes.

## [0.6.1-beta.1] - 2026-09-06

### Changed

- New pen strokes respond across the full stylus-pressure range. Existing pen strokes retain their original appearance, and finger drawing keeps a fixed width.
- Editable backups use format 5 for the new pen. Formats 1–4 remain readable; new backups require an updated reader.

### Fixed

- A resting palm no longer pans a zoomed page after the pen or hardware eraser lifts.
- Partial erasing preserves pencil direction when stylus orientation crosses zero degrees.

## [0.6.0-beta.1] - 2026-09-05

### Added

- Added a Pencil brush whose size responds to pressure, whose width and opacity respond to tilt, and whose tip rotation follows orientation. Older stored strokes remain readable.
- Added a non-writing stylus hover preview.
- Added scale, rotate, duplicate, recolor, and delete actions for lasso-selected ink.

### Changed

- Updated AndroidX Ink from `1.0.0` to `1.1.0-alpha07`.
- Replaced text-heavy phone and tablet toolbars with fixed Material icon palettes and on-demand brush and eraser controls.
- Editable backups use format 4 for Pencil strokes. Older backups remain readable; new backups require SeliaSheets 0.6 or later.
- Enabled R8 and resource shrinking, pinned CI actions to reviewed revisions, and made invalid signing paths fail during Gradle configuration.

### Fixed

- Initialized the ink engine when the canvas attaches so the first finger or short pen stroke does not depend on a preceding hover event.
- Retained unsaved inline text through Activity recreation and saved it before tool changes or editor exit.
- Let text fields keep their own Undo, Redo, Page Up, and Page Down keyboard events.
- Saved pending text before importing or exporting documents; clearing an existing text object can be undone.
- Validated text against page bounds and kept page typography consistent across system font sizes and PDF export.
- Moved image OCR and PDF rendering outside the document save lock; added OCR retry and PDF rendering error feedback.
- Applied image EXIF orientation and preserved recognized image text through Undo/Redo.
- Prevented a closed editor's background cleanup from deleting image files still needed by another editor's Undo history. Orphan cleanup now waits for library startup or explicit notebook deletion.
- Bounded backup manifests and checksum data, enforced element and asset relationships, and removed incomplete export destinations after failure.
- Excluded private app data from Android cloud backup and device transfer.

### Security

- Overrode ML Kit's vulnerable transitive OkHttp `3.12.1` dependency with OkHttp `4.12.0`.

## [0.5.3-beta.1] - 2026-09-01

### Added

- Made Pencil strokes wider and lighter when an active stylus starts at a steeper tilt while retaining pressure sensitivity and stored tilt/orientation samples.

### Fixed

- Routed inverted eraser tips and both barrel-button erase gestures through selected image overlays at zoom.
- Preserved normal stylus image transforms, delayed two-finger pinch zoom, and back-to-back eraser-to-pen transitions.

## [0.5.2-beta.1] - 2026-09-01

### Fixed

- Made primary and secondary active-stylus barrel buttons act as a temporary eraser without changing the selected pen tool.

## [0.5.1-beta.1] - 2026-08-31

### Added

- Added exact on-page highlighting for matching OCR text inside imported images.
- Persisted bounded OCR line regions across notebook backup and restore.

### Fixed

- Regenerated missing OCR regions lazily for notebooks migrated from older versions.
- Rejected malformed OCR-region metadata during backup validation.
- Bounded backup JSON parsing on low-memory Android 10 devices without requiring field order.

## [0.5.0-beta.1] - 2026-08-31

### Added

- Added bundled on-device OCR so text in imported images appears in notebook search.
- Added selected-handwriting conversion into normal full-page text while preserving the original ink.
- Added percentages, common functions, constants, and earlier page variables to typed and handwritten math.

### Fixed

- Preserved active-stylus pressure and page coordinates after pinch zoom, canvas reattachment, and Activity recreation.
- Prevented stale handwriting candidates from appearing after a page change.
- Gave debug installs a distinct launcher label without changing the in-app SeliaSheets title.

## [0.4.2-beta.1] - 2026-08-30

### Added

- Added continuous pen and highlighter width sliders with live previews and wider ranges.

### Fixed

- Kept stylus, lasso, and eraser input aligned and reachable after live page zoom.
- Selected imported images immediately so move, resize, rotate, Undo, and Redo are available without another selection step.

## [0.4.1-beta.1] - 2026-08-30

### Fixed

- Enlarged the installed adaptive and themed launcher artwork while preserving its centered layout, colors, and transparent foreground.

## [0.4.0-beta.1] - 2026-08-29

### Added

- Expanded notebook search to page titles, chapter titles, movable text, math expressions, and math results.
- Kept one search result per matching page when several content types contain the same query.

## [0.3.1-beta.1] - 2026-08-29

### Fixed

- Enlarged the installed launcher icon while keeping its visible artwork inside the adaptive safe zone.
- Added native themed-icon support for Android 13 and later launchers.

## [0.3.0-beta.1] - 2026-08-28

### Added

- Optional on-device handwriting recognition for simple single-line arithmetic after an explicit Google ML Kit language-model download.

### Changed

- Updated privacy and Play data-safety disclosures for Google ML Kit Digital Ink Recognition.

## [0.2.1-beta.1] - 2026-08-26

### Added

- One-finger page turns when finger drawing is off and two-finger page turns when it is on.
- Compact phone editor controls with accessible More and Insert menus.

### Changed

- Hardened backup replacement, large-notebook export, chapter ordering, text autosave, and bounded Undo memory.
- Improved stylus/finger ownership, page-gesture cancellation, system insets, and adaptive phone/tablet layouts.
- Made PDF export failure-safe and kept Undo/Redo history aligned with transactional writes.
- Preserved pending text across Back, Settings, and Activity recreation before clearing editor state.

## [0.2.0-beta.1] - 2026-08-25

### Added

- Full-page typing with autosave, Undo, Redo, search, backup, and PDF export.
- Chapters, page titles, bookmarks, live page previews, and a compact Contents sheet.
- Pan and zoom, segment erasing, draw-and-hold smart shapes, and precise polygon lasso selection.
- Isolated-process PDF import and annotation with editable backup preservation.
- Android 10 and Android 17 acceptance coverage with 97 instrumentation tests.

### Changed

- Renamed the public app and repository to SeliaSheets.
- Moved secondary editor actions into an accessible overflow menu.
- Renamed new editable backup files to `.seliasheets`; existing backup content remains compatible.

## [0.1.0-beta.1] - 2026-08-24

### Added

- Offline notebook library with covers, search, favorites, trash, and ordered pages.
- AndroidX Ink pen, pencil, highlighter, eraser, lasso, movement, and bounded undo/redo.
- Private text and image elements, deterministic shape cleanup, and local arithmetic.
- Complete PDF export through Android's system document picker.
- English settings, theme and drawing defaults, privacy links, and optional support control.
- Android 10 through Android 17 support with API 29 and API 37 emulator acceptance evidence.

[0.1.0-beta.1]: https://github.com/Majkey25/SeliaSheets/releases/tag/v0.1.0-beta.1
[0.2.0-beta.1]: https://github.com/Majkey25/SeliaSheets/releases/tag/v0.2.0-beta.1
[0.2.1-beta.1]: https://github.com/Majkey25/SeliaSheets/releases/tag/v0.2.1-beta.1
[0.3.0-beta.1]: https://github.com/Majkey25/SeliaSheets/releases/tag/v0.3.0-beta.1
[0.3.1-beta.1]: https://github.com/Majkey25/SeliaSheets/releases/tag/v0.3.1-beta.1
[0.4.0-beta.1]: https://github.com/Majkey25/SeliaSheets/releases/tag/v0.4.0-beta.1
[0.4.1-beta.1]: https://github.com/Majkey25/SeliaSheets/releases/tag/v0.4.1-beta.1
[0.4.2-beta.1]: https://github.com/Majkey25/SeliaSheets/releases/tag/v0.4.2-beta.1
[0.5.0-beta.1]: https://github.com/Majkey25/SeliaSheets/releases/tag/v0.5.0-beta.1
[0.5.1-beta.1]: https://github.com/Majkey25/SeliaSheets/releases/tag/v0.5.1-beta.1
[0.5.2-beta.1]: https://github.com/Majkey25/SeliaSheets/releases/tag/v0.5.2-beta.1
[0.5.3-beta.1]: https://github.com/Majkey25/SeliaSheets/releases/tag/v0.5.3-beta.1
[0.6.0-beta.1]: https://github.com/Majkey25/SeliaSheets/releases/tag/v0.6.0-beta.1
