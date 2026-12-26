# SeliaSheets

[![Android CI](https://github.com/Majkey25/SeliaSheets/actions/workflows/android.yml/badge.svg)](https://github.com/Majkey25/SeliaSheets/actions/workflows/android.yml)
[![Android 10+](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com/about/versions/10)
[![Release](https://img.shields.io/github/v/release/Majkey25/SeliaSheets?include_prereleases)](https://github.com/Majkey25/SeliaSheets/releases)
[![License](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

<p align="center">
  <img src="branding/seliasheets-android-icon-preview.png" width="220" alt="SeliaSheets notebook and stylus icon">
</p>

SeliaSheets is a private, offline-first Android notebook for students. It combines ordered paper pages, AndroidX Ink, full-page typing, chapters, imported PDFs, images, smart shapes, local arithmetic, and editable backups.

[Open the web notebook on iPhone, iPad or desktop](https://majkey25.github.io/SeliaSheets/app/) · [Web privacy and storage](https://majkey25.github.io/SeliaSheets/privacy/#web)

In Safari, choose Share → Add to Home Screen. The web edition saves locally on a shared GitHub Pages origin. Avoid sensitive data. It has separate web backups and no Android sync. See the [web guide](web/README.md).

Download `0.13.1` | [Android APK](https://github.com/Majkey25/SeliaSheets/releases/download/v0.13.1/SeliaSheets-0.13.1.apk) · [Checksums](https://github.com/Majkey25/SeliaSheets/releases/download/v0.13.1/SHA256SUMS) · [Release notes](https://github.com/Majkey25/SeliaSheets/releases/tag/v0.13.1).

New installations start with **Pen + finger**. Draw with one finger and use two to pan a zoomed page, turn pages at normal zoom or pinch to zoom. Tap **Pen + finger** to switch to **Pen only** and navigate with one finger. Your pen works in both modes. Existing notebooks and saved defaults keep their previous setting.

Use the quick controls for ink colors and widths. Tap the active tool again for more options. Under **Settings → Workspace**, move the tools, hide the shortcuts, adjust the paper display or disable swipe navigation. Use **More → Hide tools** for more room to write. See [supported import formats and limits](docs/IMPORT_FORMATS.md).

In Android writing mode, use Ctrl+F for search, Ctrl+N to open the add-pages dialog and Ctrl+Y to redo. These shortcuts leave text editing to the active field.

Google Play distribution depends on its review and testing track. The GitHub APK and Google Play app use different signing keys. Keep the same distribution channel when updating to preserve your installation and data.

## Highlights

- Android 10 and later (`minSdk 29`; compiled and targeted for API 37).
- AndroidX Ink with pressure, stylus eraser, palm cancellation, and motion prediction.
- Pen, pencil, highlighter, segment and whole-stroke erasers, polygon lasso selection, and up to 100-step undo/redo.
- Custom RGB/hex brush colors, continuous width controls, and pen/pencil/highlighter opacity with live previews.
- A library with covers or compact rows, a favorites filter, sorting by title or recent edits, chapters, page titles, bookmarks, search across stored titles, text, and math, and trash.
- Second-notebook workspace with a resizable tablet split or a keyboard-aware phone dialog. Each pane keeps its own page, draft, and zoom; a shared page has one writable pane.
- Add a note page or PDF slides after the current page, or move a page earlier/later from Contents. Inserted notes preserve the current page dimensions and chapter.
- Import `.docx` body text as editable notebook pages and export typed text to a new Word file. Conversion excludes source formatting, images, headers, and notes; keep the original separately.
- Four illustrated starting templates with a live cover, paper, and orientation preview.
- Blank, ruled, grid, and dot paper in portrait or landscape.
- Private image import through Android Photo Picker with MIME, dimension, allocation, and corruption checks.
- Bundled on-device Latin OCR makes imported image text searchable and can be disabled in Settings.
- Direct full-page typing plus movable text boxes and private Photo Picker image import.
- Isolated-process PDF import, text selection, and editable highlights, underlines, and strikeouts. Scanned pages and Android 10–14 use local OCR when enabled.
- Search PDF body text and stored text marks, then open the matching page region. Search is bounded to 100 results and reports pages it cannot search.
- Linked text excerpts and cropped page images, including annotations and ink, with navigation back to their source page.
- Draw-and-hold lines, arrows, ellipses, rectangles, and triangles with preserved pen color, opacity, width, raw-ink Undo, and shape Redo.
- PDF export containing every page, paper pattern, ink, text, image, shape, math result, and imported PDF background.
- PDF export is flattened. Editable annotations and original PDF sources remain in notebook backups.
- Portable `.seliasheets` backups with validation, merge, replace, and rollback protection.
- Working settings for default tools, widths, finger drawing, paper, orientation, theme, and motion.
- Appearance offers 13 theme choices with independent light/dark previews, custom colors, interface font and size, and corner styles. Material uses wallpaper colors on Android 12+, with a standard palette on earlier versions. Custom colors are harmonized for readable text and controls.
- A replayable introduction and optional notebook-opening/page animations. Animations start disabled on new installations.
- No first-party account, ads, analytics, telemetry, or cloud sync.
- Optional on-device handwriting recognition for simple single-line arithmetic after an explicit Google model download.

## Send a handout or move your notes?

A classmate who only needs to read a worksheet can use a PDF. To keep moving ink strokes or editing typed text on another device, create a `.seliasheets` backup.

```mermaid
flowchart TD
    Notes["Notebook pages"] --> PDF["Flattened PDF"]
    Notes --> Archive["Editable backup"]
    Archive --> Validate["Validate in staging"]
    Validate --> Merge["Merge with local notebooks"]
    Validate --> Replace["Prepare rollback and replace"]
```

A PDF includes the visible page, including its background. The backup retains editable objects and imported PDF sources. Check [BackupValidator](app/src/main/java/com/majkeylab/seliadocs/backup/BackupValidator.kt) for rejected files and [BackupImporter](app/src/main/java/com/majkeylab/seliadocs/backup/BackupImporter.kt) for restore behavior.

## Screenshots

| Phone editor | Settings |
| --- | --- |
| ![Phone editor](docs/qa/screenshots/2026-09-05-phone-editor.png) | ![Settings](docs/qa/screenshots/2026-09-05-phone-settings.png) |

## Privacy

Hosted policies: [Privacy](https://majkey25.github.io/SeliaSheets/privacy/) · [Terms and conditions](https://majkey25.github.io/SeliaSheets/terms/) · [Refunds](https://majkey25.github.io/SeliaSheets/refunds/) · [Cookies](https://majkey25.github.io/SeliaSheets/cookies/). The app's existing **Privacy policy** and **Source code** buttons lead to these links.

Notebook content, raw ink, OCR text, and recognition results stay in private app storage unless the user exports them. Image text recognition is enabled by default for imported images and can be disabled in Settings. Handwriting recognition is off by default and requires an explicit Google model download. Google ML Kit processes recognition input and output on-device but collects SDK metadata and metrics for diagnostics and usage analytics. See the [privacy policy](PRIVACY.md) and [Google Play data-safety notes](docs/play-store/DATA_SAFETY.md).

## Build

Install JDK 17, Android SDK platforms 29 and 37, Android NDK 28.2.13676358, Python 3 and [Blood 0.0.23](https://github.com/anomalyco/blood/releases/tag/v0.0.23). Put `blood` on your PATH. Gradle builds the ARM64 handwriting kernel and its JNI bridge from [source](blood). Other ABIs use the existing Kotlin implementation.

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest assembleRelease bundleRelease
```

The default release bundle is unsigned. Publication uses an external upload keystore that is never committed. See [release signing](docs/RELEASE.md).

## Verification

The `0.10.0-beta.3` security changes passed 161 JVM tests and 76 focused Android 11 emulator tests covering backup validation and restore, PowerPoint preflight, and notebook search. These checks include valid backup round trips and rejection before library mutation; they do not replace physical stylus or Google Play runtime checks.

Version `0.10.0-beta.2` passed 651 tests on a physical Android 10 phone, with ten expected platform/hardware/opt-in skips, plus 156 JVM tests and merged-main CI. Protected Play-runtime checks remain pending a normal Store update. See the [editor hardening record](docs/qa/2026-10-13-editor-hardening.md) for artifacts, test history, and active-pen limits.

The PDF study increment adds screen-pixel, export-pixel, linked-excerpt, migration, backup, and real input-routing checks. See the [PDF study verification record](docs/qa/2026-09-12-pdf-study-tools.md). Current backups use format 7 for shape styles and require an updated reader; formats 1–6 remain readable.

Version `0.8.0-beta.2` adds workspace, PDF search, shape-style preservation, and import recovery. See the [workspace/search verification record](docs/qa/2026-09-12-workspace-search.md) for completed checks and limits.

Version `0.9.0-beta.1` adds Word text conversion, onboarding, palettes, and optional cover animation. See the [study workspace checks](docs/qa/2026-09-23-study-workspace.md). It is not a full Word layout editor, PDF source-text editor, or professional graphics suite.

The [September 19 capability comparison](docs/qa/2026-09-19-notes-and-drawing-comparison.md) separates documented competitor workflows, current changes, and missing graphics/study features. Name fields use native Compose text-input behavior; direct stylus handwriting requires a compatible Android 14+ device and keyboard.

Live highlighter checks compare native screen pixels before pen-up and after handoff at fit, zoom, pan, and after pinching. A separate editor test checks visibility after saving without a tool switch. See the [highlighter regression record](docs/qa/2026-09-12-highlighter-visibility.md).

`0.6.2-beta.1` handles barrel-button changes while writing and preserves pending ink before Back, Undo, and page navigation. Huawei runs reported 58 input tests and 77 nearby editor tests, with overlap and three expected input/API skips. The signed APK passed a native-window ink pixel check; 100 JVM tests passed. See the [verification record](docs/qa/2026-09-08-stylus-handoff.md) for evidence and limits. Physical active-pen hardware still requires a compatible test device. Format-5 backups require an updated reader; formats 1–4 remain readable.

## Scope

This beta does not include movable/resizable phone pop-ups, FLOW pages, Quick Note and Inbox, rich-text styles, tables, graphs, study sets, masking tape, audio, accounts, cloud sync, or collaboration. Native PDF search does not OCR embedded scanned regions on mixed-content pages. Optional handwriting recognition supports only simple single-line arithmetic candidates; it is not general two-dimensional math or LaTeX recognition. Typed arithmetic and confirmed shape cleanup work locally without a downloaded model. Hardware-specific pressure, tilt, hover, eraser, and side-button behavior still requires QA on a compatible active-stylus device.

## Support

Optional support does not unlock features or change priority: [Buy Me a Coffee](https://www.buymeacoffee.com/majkey).

For bugs and feature requests, use [GitHub Issues](https://github.com/Majkey25/SeliaSheets/issues). For privacy questions, email [majkeylab@gmail.com](mailto:majkeylab@gmail.com).

## Contributing

Anyone can contribute. See [Contributing](CONTRIBUTING.md) for the fork-and-PR process and how to check your change.

## License

Original source code is available under the [MIT License](LICENSE). Third-party components retain their own terms. See [third-party notices](THIRD_PARTY_NOTICES.md).

[Earlier copies](https://github.com/Majkey25/SeliaSheets/tree/9cf244aa5464a7df981181b7323a577883c38c7e) distributed under the [Apache License 2.0](LICENSES/Apache-2.0.txt) retain that grant.
