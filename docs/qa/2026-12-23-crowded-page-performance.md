# Crowded page performance

Release: `0.11.0`, version code 34, package `com.majkeylab.seliadocs`.

## Measurements

Device: Huawei YAL-L21, Android 10, 1080 × 2340 at 60 Hz. The notebook held six pages with 800 synthetic pen strokes each. Both builds were non-debuggable, unminified, compiled ahead of time, and measured with the same script. Other work on the phone was paused by a shared lock.

| Measurement | 0.10.5 | 0.11.0 |
| --- | ---: | ---: |
| Turn to the next page, median | 690 ms | 192 ms |
| Turn to the previous page, median | 720 ms | 194 ms |
| Longest main-thread stall during page turns | 519 ms | 165 ms |
| Pinch to zoom in, median frame | 62 ms | 21 ms |
| Pinch to zoom out, median frame | 81 ms | 13 ms |
| Pan a zoomed page, median frame | 14.5 ms | 13.2 ms |
| Write 20 strokes, median frame | 42 ms | 15 ms |
| Save a finished stroke, median | 62 ms | 39 ms |
| Memory allocated while writing 20 strokes | 63 MB | 31 MB |
| Render one PDF page at screen size, median | 417 ms | 195 ms |

Version 0.10.5 ran twice and the table shows the mean. Version 0.11.0 ran three times at commit 6ebadb8 and the table shows the median, except for the PDF row, which has one run. Single runs of 0.11.0 varied from 176 to 237 ms for the next page and from 8 to 21 ms for the zoom-in frame. These results come from one phone. They show the size of the change, not a guarantee for other devices. Zooming out still has one longer frame, up to 265 ms, while the whole page is drawn again.

## What changed

- `PageInkCache` decodes strokes and traces outlines on background threads and preloads the neighbouring pages.
- `SettledInkLayer` holds finished ink in one GPU texture. New strokes are drawn over it and absorbed when the page is idle.
- `PageViewportState` keeps layout still during a gesture and moves the page as a layer.
- `PageContentCache` follows the page revision, so an edit reads and writes only the rows it changes.
- `PageHistory` charges a stroke shared by several states once.
- `PdfSandboxClient` keeps an idle sandbox for five seconds for the same document and reads raw pixels. The output size must match the request exactly.
