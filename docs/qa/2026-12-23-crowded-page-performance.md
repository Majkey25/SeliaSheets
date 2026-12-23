# Crowded page performance

Release: `0.11.0`, version code 34, package `com.majkeylab.seliadocs`.

## Measurements

Device: Huawei YAL-L21, Android 10, 1080 × 2340 at 60 Hz. The notebook held six pages with 800 synthetic pen strokes each. Both builds were non-debuggable, unminified, compiled ahead of time, and measured with the same script. Other work on the phone was paused by a shared lock.

| Measurement | 0.10.5 | 0.11.0 |
| --- | ---: | ---: |
| Turn to the next page, median | 636 ms | 166 ms |
| Turn to the previous page, median | 691 ms | 188 ms |
| Longest main-thread stall during page turns | 518 ms | 96 ms |
| Pinch to zoom in, median frame | 55.6 ms | 6.1 ms |
| Pinch to zoom out, median frame | 68.2 ms | 11.8 ms |
| Pan a zoomed page, median frame | 16.2 ms | 6.9 ms |
| Write 20 strokes, median frame | 38.6 ms | 8.9 ms |
| Save a finished stroke, median | 57 ms | 29 ms |
| Memory allocated while writing 20 strokes | 63.3 MB | 27.1 MB |
| Render one PDF page at screen size, median | 451 ms | 201 ms |

These are single runs on one phone. They show the size of the change, not a guarantee for other devices. Zooming out still has one longer frame, up to 162 ms, while the whole page is drawn again.

## What changed

- `PageInkCache` decodes strokes and traces outlines on background threads and preloads the neighbouring pages.
- `SettledInkLayer` holds finished ink in one GPU texture. New strokes are drawn over it and absorbed when the page is idle.
- `PageViewportState` keeps layout still during a gesture and moves the page as a layer.
- `PageContentCache` follows the page revision, so an edit reads and writes only the rows it changes.
- `PageHistory` charges a stroke shared by several states once.
- `PdfSandboxClient` keeps an idle sandbox for five seconds for the same document and reads raw pixels. The output size must match the request exactly.
