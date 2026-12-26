# Notebook workspace checks

## Setup

The comparison used a Huawei YAL-L21 on Android 10 with a 1080 × 2340 screen. It used the same English UI, default zoom, light theme and synthetic ruled notebook for both builds. The baseline was the CI debug APK from `aee928f` (0.11.0). The candidate used the application sources from `d3e0a5d` (0.12.0). Only test code and this record changed after the signed artifacts were built.

Both debug installations used a separate application ID from the installed Play app. The test packages were removed and the previous foreground app was restored.

## Observations

The initial page width on this 360 dp phone increased from approximately 880 to 1,001 pixels, including the binding. The editor now uses the PDF renderer's 28-point line spacing. Hiding guides changes the editor only.

Four process-cold launches per version with one notebook gave these Android activity start times. They do not measure ink latency or establish a startup improvement.

| Version | TotalTime samples (ms) | Median (ms) |
| --- | --- | --- |
| 0.11.0 | 1261, 1232, 1235, 1236 | 1235.5 |
| 0.12.0 | 1268, 1236, 1235, 1227 | 1235.5 |

## Regression checks

The 178 JVM tests passed. The following Android checks passed on the phone across several runs. Overlapping reruns are counted once.

| Area | Distinct tests |
| --- | ---: |
| Stylus routing | 41 |
| Page navigation and writing | 23 |
| Zoom and viewport | 42 |
| Compact and responsive editor | 46 |
| Library | 13 |
| Settings storage and UI | 13 |
| Layout insets | 4 |
| Accessible tool selection | 2 |
| Split view and Back | 2 |
| PDF editing and export | 7 |

A generic shell swipe did not leave visible ink. A Compose touch test then checked the stored input type and the presence of blue pen pixels on the page before and after reopening. Highlighter tests checked touch input at 360, 800 and 1280 dp. The stylus suite injected pen, eraser and palm events. No physical pen or tablet was available.

The first compact editor run passed 45 of 46 tests. Inline text placement failed in the simulated 1280 × 744 dp viewport. Waiting for the popup to close did not fix it. That viewport ended above the physical phone keyboard but inherited its full bottom inset. Isolating the forced tablet viewport from the phone's IME inset fixed the two expanded-layout checks on rerun. The native-window test separately verified inline text placement, keyboard visibility and saving on the phone.
