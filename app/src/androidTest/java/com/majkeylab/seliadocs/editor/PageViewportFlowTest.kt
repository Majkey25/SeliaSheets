package com.majkeylab.seliadocs.editor

import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.swipe
import androidx.test.platform.app.InstrumentationRegistry
import com.majkeylab.seliadocs.data.ElementEntity
import com.majkeylab.seliadocs.data.PageEntity
import com.majkeylab.seliadocs.data.PaperTemplate
import com.majkeylab.seliadocs.data.StrokeEntity
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import kotlinx.coroutines.CompletableDeferred

class PageViewportFlowTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun resizingPdfKeepsItsImageUntilTheReplacementIsReady() {
        var shorter by mutableStateOf(false)
        val calls = AtomicInteger()
        val release = CompletableDeferred<Unit>()
        renderPage(
            EditorTool.PEN,
            page = PageEntity("pdf-resize", "notebook", 0, PaperTemplate.BLANK.name, 595, 842,
                pdfSourceId = "source", pdfPageIndex = 0),
            loadPdfPage = { _, _, _ ->
                if (calls.incrementAndGet() > 1) release.await()
                Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
            },
            modifier = Modifier.layout { measurable, constraints ->
                val height = (constraints.maxHeight * if (shorter) 0.5f else 1f).toInt()
                val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = height))
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            },
        )
        compose.onNodeWithTag("pdf-rendered-page").assertIsDisplayed()
        try {
            compose.runOnIdle { shorter = true }
            compose.waitUntil(5_000) { calls.get() >= 2 }
            compose.onNodeWithTag("pdf-rendered-page").assertIsDisplayed()
            compose.onNodeWithTag("pdf-render-loading").assertDoesNotExist()
        } finally {
            release.complete(Unit)
        }
    }

    @Test
    fun highlighterIsVisibleBeforeLiftAndAfterHandoffWithoutChangingTools() {
        assertHighlighterVisibleAtZoom(1f)
    }

    @Test
    fun zoomedHighlighterIsVisibleBeforeLiftAndAfterHandoffWithoutChangingTools() {
        assertHighlighterVisibleAtZoom(2f)
    }

    @Test
    fun pannedHighlighterStaysUnderThePen() {
        assertHighlighterVisibleAtZoom(2f, panX = 120f, panY = -80f)
    }

    @Test
    fun oppositelyPannedHighlighterStaysUnderThePen() {
        assertHighlighterVisibleAtZoom(2f, panX = -120f, panY = 80f)
    }

    @Test
    fun highlighterStaysUnderThePenAfterPinching() {
        assertHighlighterVisibleAtZoom(1f, pinchFirst = true)
    }

    @Test
    fun highlighterDoesNotBleedOutsideThePaper() {
        assertHighlighterVisibleAtZoom(1f, checkPaperClip = true)
    }

    @Test
    fun pinchingKeepsTheLiveSurfaceSizeStable() {
        renderPage(EditorTool.HIGHLIGHTER)
        fun surfaceSize() = compose.runOnIdle {
            val canvas = requireNotNull(findInkCanvas(compose.activity.window.decorView))
            val live = (0 until canvas.childCount).map(canvas::getChildAt)
                .filterIsInstance<androidx.ink.authoring.InProgressStrokesView>().single()
            live.width to live.height
        }
        val before = surfaceSize()
        pinchToMaximumZoom()
        assertEquals("Pinch must transform ink without replacing its render buffers", before, surfaceSize())
    }

    @Test
    fun movingPinchCentroidKeepsTheSamePagePointUnderTheFingers() {
        renderPage(EditorTool.PEN, initialViewport = PageViewport(zoom = 2f))
        val viewport = compose.onNodeWithTag("page-viewport")
        val bounds = viewport.fetchSemanticsNode().boundsInRoot
        val before = visiblePaperPoint(0.5f, 0.5f)
        val paperWidth = compose.runOnIdle {
            requireNotNull(findInkCanvas(compose.activity.window.decorView)).width
        }
        val distance = minOf(bounds.width, bounds.height) * 0.08f
        val translation = if (paperWidth > bounds.width) Offset(distance, 0f) else Offset(0f, distance)

        viewport.performTouchInput {
            down(0, center + Offset(-distance, 0f))
            down(1, center + Offset(distance, 0f))
            updatePointerTo(0, center + translation + Offset(-distance * 1.5f, 0f))
            updatePointerTo(1, center + translation + Offset(distance * 1.5f, 0f))
            move(16)
            up(1)
            up(0)
        }
        compose.waitForIdle()

        assertEquals("Zoom 300%", zoomDescription(viewport))
        val after = visiblePaperPoint(0.5f, 0.5f)
        assertEquals("The page point must follow the moving centroid on X", before.x + translation.x, after.x, 2f)
        assertEquals("The page point must follow the moving centroid on Y", before.y + translation.y, after.y, 2f)
    }

    @Test
    fun wideningViewportWithoutResizingPaperUpdatesPanLimits() {
        var widthFraction by mutableStateOf(0.6f)
        compose.setContent {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                PageCanvas(
                    page = PageEntity("page", "notebook", 0, PaperTemplate.BLANK.name, 500, 500),
                    pageNumber = 1,
                    pageCount = 1,
                    strokes = emptyList(),
                    elements = emptyList(),
                    blocks = emptyList(),
                    selectedStrokeIds = emptySet(),
                    selectedElementId = null,
                    fingerDrawing = false,
                    tool = EditorTool.PEN,
                    penWidth = 4f,
                    highlighterWidth = 16f,
                    pageTransitionEnabled = false,
                    onPreviousPage = {},
                    onNextPage = {},
                    onStrokeFinished = { _, _ -> },
                    onEraseFinished = { _, _ -> },
                    onSelectContent = { _, _ -> },
                    onMoveSelection = { _, _ -> },
                    onPageTextChanged = { _, _ -> },
                    onCommitElementTransform = {},
                    assetFile = { File(it) },
                    initialViewport = PageViewport(zoom = 3f),
                    modifier = Modifier.width(maxWidth * widthFraction).height(minOf(maxHeight, maxWidth * 0.5f)),
                )
            }
        }
        val viewport = compose.onNodeWithTag("page-viewport")
        viewport.performTouchInput {
            swipe(center, center + Offset(width * 0.1f, 0f), 300)
        }
        val before = viewport.fetchSemanticsNode().boundsInRoot
        val paperWidth = compose.runOnIdle {
            requireNotNull(findInkCanvas(compose.activity.window.decorView)).width
        }

        compose.runOnIdle { widthFraction = 1f }
        compose.waitForIdle()
        val resized = viewport.fetchSemanticsNode().boundsInRoot
        assertTrue("The viewport must widen", resized.width > before.width)
        assertEquals("Only viewport width changes", before.height, resized.height, 1f)
        compose.runOnIdle {
            assertEquals("Paper size must stay unchanged", paperWidth,
                requireNotNull(findInkCanvas(compose.activity.window.decorView)).width)
        }
        assertTrue("The zoomed paper must cover the widened viewport", paperWidth > resized.width)
        viewport.performTouchInput {
            swipe(Offset(width * 0.1f, centerY), Offset(width * 0.9f, centerY), 300)
        }
        compose.waitForIdle()

        assertEquals("Pan must stop at the widened viewport edge",
            rootPoint(resized.topLeft).x, visiblePaperPoint(0f, 0.5f).x, 2f)
    }

    private fun assertHighlighterVisibleAtZoom(
        zoom: Float,
        panX: Float = 0f,
        panY: Float = 0f,
        pinchFirst: Boolean = false,
        checkPaperClip: Boolean = false,
    ) {
        val finished = AtomicReference<Stroke>()
        renderPage(
            EditorTool.HIGHLIGHTER,
            page = PageEntity("page", "notebook", 0, PaperTemplate.BLANK.name, 595, 842),
            initialViewport = PageViewport(zoom = zoom, panX = panX, panY = panY),
            onStrokeFinished = finished::set,
        )
        if (pinchFirst) pinchToMaximumZoom()
        waitForNativeInputReady()
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val sample = screenPaperPoint(0.5f, 0.4f)
        fun blue(point: Offset = sample): Int {
            val bitmap = requireNotNull(automation.takeScreenshot())
            return try {
                android.graphics.Color.blue(bitmap.getPixel(point.x.roundToInt(), point.y.roundToInt()))
            } finally {
                bitmap.recycle()
            }
        }
        val before = blue()
        val outside = if (checkPaperClip) screenPaperPoint(1.02f, 0.4f) else null
        val outsideBefore = outside?.let { blue(it) }
        val start = screenPaperPoint(0.4f, 0.4f)
        val end = screenPaperPoint(if (checkPaperClip) 1.02f else 0.6f, 0.4f)
        fun inject(event: MotionEvent) {
            try {
                assertTrue("Native stylus input was rejected", automation.injectInputEvent(event, true))
            } finally {
                event.recycle()
            }
        }
        val time = android.os.SystemClock.uptimeMillis()
        inject(stylusEvent(time, time, MotionEvent.ACTION_DOWN, start.x, start.y))
        try {
            repeat(10) { index ->
                val point = start + (end - start) * ((index + 1) / 10f)
                inject(stylusEvent(time, time + (index + 1) * 16, MotionEvent.ACTION_MOVE, point.x, point.y))
            }
            compose.waitUntil(5_000) { blue() < before - 15 }
            if (outside != null) assertEquals("Live ink crossed the paper edge", outsideBefore, blue(outside))
        } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
            val bitmap = requireNotNull(automation.takeScreenshot())
            try {
                File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null),
                    "highlighter-zoom-${zoom.toInt()}.png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            } finally {
                bitmap.recycle()
            }
            throw AssertionError("Invisible wet highlighter: initialZoom=$zoom pinchFirst=$pinchFirst start=$start end=$end sample=$sample before=$before after=${blue()}", failure)
        } finally {
            inject(stylusEvent(time, time + 176, MotionEvent.ACTION_UP, end.x, end.y))
        }
        compose.waitUntil(10_000) { finished.get() != null }
        val first = requireNotNull(finished.get()).inputs[0]
        assertEquals(595f * 0.4f, first.x, 2f)
        assertEquals(842f * 0.4f, first.y, 2f)
        automation.waitForIdle(100, 2_000)
        compose.waitUntil(5_000) { blue() < before - 15 }
        if (outside != null) assertEquals("Finished ink crossed the paper edge", outsideBefore, blue(outside))
    }

    @Test
    fun pagePenCommitsWithTheFullRangePressureBrush() {
        val finished = AtomicReference<Stroke>()
        renderPage(EditorTool.PEN, onStrokeFinished = finished::set)
        dispatchStylusGesture(visiblePaperPoint(0.35f, 0.48f), visiblePaperPoint(0.65f, 0.54f))
        compose.waitUntil(10_000) { finished.get() != null }
        assertEquals(BrushKind.RESPONSIVE_PEN, InkCodec.encode(requireNotNull(finished.get())).brushKind)
    }

    @Test
    fun restingPalmDoesNotPanAfterStylusLift() {
        assertPalmDoesNotPanAfterPenLift(MotionEvent.TOOL_TYPE_STYLUS)
    }

    @Test
    fun restingPalmDoesNotPanAfterHardwareEraserLift() {
        assertPalmDoesNotPanAfterPenLift(MotionEvent.TOOL_TYPE_ERASER)
    }

    private fun assertPalmDoesNotPanAfterPenLift(penTool: Int) {
        val commits = AtomicInteger()
        renderPage(
            EditorTool.PEN,
            initialViewport = PageViewport(zoom = 2f),
            onStrokeFinished = { commits.incrementAndGet() },
            onEraseFinished = { commits.incrementAndGet() },
        )
        val before = visiblePaperPoint(0.5f, 0.5f)
        val palm = before + Offset(0f, 80f)
        val pen = before - Offset(0f, 80f)
        val movedPalm = palm + Offset(90f, 90f)
        val downTime = android.os.SystemClock.uptimeMillis()
        fun event(time: Long, action: Int, palmPoint: Offset, includePen: Boolean): MotionEvent {
            val count = if (includePen) 2 else 1
            return MotionEvent.obtain(
                downTime, downTime + time, action, count,
                Array(count) { index ->
                    MotionEvent.PointerProperties().apply {
                        id = index
                        toolType = if (index == 0) MotionEvent.TOOL_TYPE_FINGER else penTool
                    }
                },
                Array(count) { index ->
                    MotionEvent.PointerCoords().apply {
                        val point = if (index == 0) palmPoint else pen
                        x = point.x
                        y = point.y
                        pressure = 0.7f
                    }
                },
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, 0,
            )
        }
        dispatchEvents(
            event(0, MotionEvent.ACTION_DOWN, palm, false),
            event(16, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), palm, true),
            event(32, MotionEvent.ACTION_MOVE, palm, true),
            event(48, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), palm, true),
        )
        compose.waitUntil(10_000) { commits.get() == 1 }
        dispatchEvents(
            event(64, MotionEvent.ACTION_MOVE, movedPalm, false),
            event(80, MotionEvent.ACTION_UP, movedPalm, false),
        )
        compose.waitForIdle()
        val after = visiblePaperPoint(0.5f, 0.5f)
        assertEquals("Resting palm moved the page after pen lift", before.x, after.x, 0.5f)
        assertEquals(before.y, after.y, 0.5f)

        // A new finger gesture must still navigate after the palm has lifted.
        dispatchFingerGesture(palm, movedPalm)
        compose.waitForIdle()
        assertTrue(
            "A fresh finger gesture must pan along an available axis",
            (visiblePaperPoint(0.5f, 0.5f) - after).getDistance() > 10f,
        )
    }

    @Test
    fun externalTabletStylusPreservesPressureAtZoom() {
        assumeTrue(
            InstrumentationRegistry.getArguments().getString("externalTabletStylus") == "true",
        )
        val finished = AtomicReference<Stroke>()
        renderPage(
            EditorTool.PEN,
            initialViewport = PageViewport(zoom = 2f),
            onStrokeFinished = finished::set,
        )
        waitForNativeInputReady()
        logInputMarker(
            "READY_PRESSURE",
            "pen",
            listOf(
                screenPaperPoint(0.5f, 0.5f),
                screenPaperPoint(0.55f, 0.5f),
                screenPaperPoint(0.6f, 0.5f),
            ),
        )

        compose.waitUntil(30_000) { finished.get() != null }

        val stroke = requireNotNull(finished.get())
        val pressures = (0 until stroke.inputs.size).map { stroke.inputs[it].pressure }
        assertTrue(pressures.min() <= 0.25f)
        assertTrue(pressures.max() >= 0.75f)
        val first = stroke.inputs[0]
        assertEquals(595f * 0.5f, first.x, 12f)
        assertEquals(842f * 0.5f, first.y, 12f)
    }

    @Test
    fun externalTabletStylusDrawsAfterLivePinch() {
        assumeTrue(
            InstrumentationRegistry.getArguments().getString("externalTabletStylus") == "true",
        )
        val finished = AtomicReference<Stroke>()
        val pinchReleased = AtomicBoolean(false)
        renderPage(
            EditorTool.PEN,
            onStrokeFinished = finished::set,
            modifier = Modifier.motionEventSpy { event ->
                if (event.actionMasked == MotionEvent.ACTION_UP &&
                    event.getToolType(event.actionIndex) == MotionEvent.TOOL_TYPE_FINGER) {
                    pinchReleased.set(true)
                }
            },
        )
        val viewport = compose.onNodeWithTag("page-viewport")
        waitForNativeInputReady()
        logInputMarker(
            "READY_PINCH",
            "touch",
            listOf(
                screenPaperPoint(0.46f, 0.5f),
                screenPaperPoint(0.54f, 0.5f),
                screenPaperPoint(0.3f, 0.5f),
                screenPaperPoint(0.7f, 0.5f),
            ),
        )
        compose.waitUntil(30_000) {
            pinchReleased.get() &&
                zoomDescription(viewport).removePrefix("Zoom ").removeSuffix("%").toInt() > 100
        }
        compose.waitForIdle()
        logInputMarker(
            "READY_AFTER_PINCH",
            "pen",
            listOf(
                screenPaperPoint(0.5f, 0.5f),
                screenPaperPoint(0.55f, 0.5f),
                screenPaperPoint(0.6f, 0.5f),
            ),
        )

        compose.waitUntil(30_000) { finished.get() != null }

        assertTrue(zoomDescription(viewport).removePrefix("Zoom ").removeSuffix("%").toInt() > 100)
        val stroke = requireNotNull(finished.get())
        val pressures = (0 until stroke.inputs.size).map { stroke.inputs[it].pressure }
        assertTrue(pressures.min() <= 0.25f)
        assertTrue(pressures.max() >= 0.75f)
        val first = stroke.inputs[0]
        assertEquals(595f * 0.5f, first.x, 12f)
        assertEquals(842f * 0.5f, first.y, 12f)
    }

    @Test
    fun twoFingerPinchZoomsPage() {
        compose.setContent {
            PageCanvas(
                page = PageEntity("page", "notebook", 0, PaperTemplate.RULED.name, 595, 842),
                pageNumber = 1,
                pageCount = 1,
                strokes = emptyList(),
                elements = emptyList(),
                blocks = emptyList(),
                selectedStrokeIds = emptySet(),
                selectedElementId = null,
                fingerDrawing = false,
                tool = EditorTool.TYPE,
                penWidth = 4f,
                highlighterWidth = 16f,
                pageTransitionEnabled = false,
                onPreviousPage = {},
                onNextPage = {},
                onStrokeFinished = { _, _ -> },
                onEraseFinished = { _, _ -> },
                onSelectContent = { _, _ -> },
                onMoveSelection = { _, _ -> },
                onPageTextChanged = { _, _ -> },
                onCommitElementTransform = {},
                assetFile = { File(it) },
            )
        }
        val viewport = compose.onNodeWithTag("page-viewport")

        viewport.performTouchInput {
            pinch(
                start0 = center + Offset(-40f, 0f),
                end0 = center + Offset(-140f, 0f),
                start1 = center + Offset(40f, 0f),
                end1 = center + Offset(140f, 0f),
                durationMillis = 300,
            )
        }
        compose.waitUntil(3_000) { zoomDescription(viewport) != "Zoom 100%" }

        assertTrue(zoomDescription(viewport).removePrefix("Zoom ").removeSuffix("%").toInt() > 100)
    }

    @Test
    fun failedPdfRenderRetriesWithSameRequest() {
        val calls = AtomicInteger()
        val firstRequest = AtomicReference<Triple<String, Int, Int>>()
        val retryRequest = AtomicReference<Triple<String, Int, Int>>()
        val page =
            PageEntity(
                "pdf-page",
                "notebook",
                0,
                PaperTemplate.BLANK.name,
                595,
                842,
                pdfSourceId = "source",
                pdfPageIndex = 0,
            )
        renderPage(
            EditorTool.TYPE,
            page = page,
            loadPdfPage = { pageId, width, height ->
                val request = Triple(pageId, width, height)
                if (calls.getAndIncrement() == 0) {
                    firstRequest.set(request)
                    null
                } else {
                    retryRequest.set(request)
                    Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
                }
            },
        )

        compose.onNodeWithTag("pdf-render-error").assertExists()
        assertEquals(1, calls.get())
        compose.onNodeWithTag("pdf-render-retry").performClick()
        compose.waitUntil(3_000) { calls.get() == 2 }

        compose.onNodeWithTag("pdf-rendered-page").assertExists()
        assertEquals(firstRequest.get(), retryRequest.get())
    }

    @Test
    fun pinchingPdfDoesNotRenderAgain() {
        val calls = AtomicInteger()
        val page =
            PageEntity(
                "pdf-page",
                "notebook",
                0,
                PaperTemplate.BLANK.name,
                595,
                842,
                pdfSourceId = "source",
                pdfPageIndex = 0,
            )
        renderPage(
            EditorTool.TYPE,
            page = page,
            loadPdfPage = { _, _, _ ->
                calls.incrementAndGet()
                Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImageBitmap()
            },
        )
        compose.onNodeWithTag("pdf-rendered-page").assertExists()
        assertEquals(1, calls.get())

        pinchToMaximumZoom()
        compose.waitForIdle()

        assertEquals(1, calls.get())
    }

    @Test
    fun rootStylusWithKnownZoomAndPanCommitsAtVisiblePaperPoint() {
        assumeTrue(android.os.Build.VERSION.SDK_INT > android.os.Build.VERSION_CODES.Q)
        val finished = AtomicReference<Stroke>()
        renderPage(
            EditorTool.PEN,
            initialViewport = PageViewport(zoom = 2f, panX = 120f, panY = -80f),
            onStrokeFinished = finished::set,
        )
        val viewport = compose.onNodeWithTag("page-viewport")
        assertEquals("Zoom 200%", zoomDescription(viewport))
        val rootPoint = visiblePaperPoint(xFraction = 0.5f, yFraction = 0.5f)
        val downTime = android.os.SystemClock.uptimeMillis()
        compose.runOnUiThread {
            val target: View
            val point: Offset
            if (android.os.Build.VERSION.SDK_INT == android.os.Build.VERSION_CODES.Q) {
                target = requireNotNull(findInkCanvas(compose.activity.window.decorView))
                point = Offset(target.width * 0.5f, target.height * 0.5f)
            } else {
                target = compose.activity.window.decorView
                point = rootPoint
            }
            target.dispatchTouchEvent(
                stylusEvent(downTime, downTime, MotionEvent.ACTION_DOWN, point.x, point.y),
            )
            target.dispatchTouchEvent(
                stylusEvent(downTime, downTime + 16, MotionEvent.ACTION_UP, point.x, point.y),
            )
        }
        compose.waitUntil(10_000) { finished.get() != null }

        val first = requireNotNull(finished.get()).inputs[0]
        assertEquals(595f * 0.5f, first.x, 4f)
        assertEquals(842f * 0.5f, first.y, 4f)
    }

    @Test
    fun rootStylusAfterPinchCommitsAtVisiblePaperPoint() {
        val finished = AtomicReference<Stroke>()
        renderPage(EditorTool.PEN, onStrokeFinished = finished::set)
        pinchToMaximumZoom()
        val rootPoint = visiblePaperPoint(xFraction = 0.58f, yFraction = 0.46f)
        val downTime = android.os.SystemClock.uptimeMillis()
        compose.runOnUiThread {
            val decor = compose.activity.window.decorView
            decor.dispatchTouchEvent(
                stylusEvent(downTime, downTime, MotionEvent.ACTION_DOWN, rootPoint.x, rootPoint.y),
            )
            decor.dispatchTouchEvent(
                stylusEvent(downTime, downTime + 16, MotionEvent.ACTION_UP, rootPoint.x, rootPoint.y),
            )
        }
        compose.waitUntil(10_000) { finished.get() != null }

        val first = requireNotNull(finished.get()).inputs[0]
        assertEquals(595f * 0.58f, first.x, 4f)
        assertEquals(842f * 0.46f, first.y, 4f)
    }

    @Test
    fun penLandingDuringAPinchCommitsWhereItTouchesThePage() = penAfterCanceledPinch(applyChanges = false)

    @Test
    fun penLandingBeforeTheZoomedPageIsLaidOutCommitsWhereItTouchesThePage() = penAfterCanceledPinch(applyChanges = true)

    /** [applyChanges] tells Compose about the new zoom before the pen lands, but still leaves no frame for a layout. */
    private fun penAfterCanceledPinch(applyChanges: Boolean) {
        val finished = AtomicReference<Stroke>()
        renderPage(EditorTool.PEN, onStrokeFinished = finished::set)
        val center = visiblePaperPoint(xFraction = 0.5f, yFraction = 0.5f)
        val pen = visiblePaperPoint(xFraction = 0.62f, yFraction = 0.4f)
        val downTime = android.os.SystemClock.uptimeMillis()
        fun fingers(time: Long, action: Int, reach: Float, count: Int = 2): MotionEvent = MotionEvent.obtain(
            downTime, downTime + time, action, count,
            Array(count) { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } },
            Array(count) {
                MotionEvent.PointerCoords().apply {
                    x = center.x + if (it == 0) -reach else reach
                    y = center.y
                    pressure = 0.7f
                }
            },
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        // One main-thread block leaves no frame for a layout between the pinch and the pen.
        compose.runOnUiThread {
            val decor = compose.activity.window.decorView
            val pointerDown = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            listOf(
                fingers(0, MotionEvent.ACTION_DOWN, 100f, count = 1),
                fingers(8, pointerDown, 100f),
                fingers(16, MotionEvent.ACTION_MOVE, 150f),
                fingers(24, MotionEvent.ACTION_MOVE, 200f),
                fingers(32, MotionEvent.ACTION_CANCEL, 200f),
            ).forEach { event -> decor.dispatchTouchEvent(event); event.recycle() }
            if (applyChanges) Snapshot.sendApplyNotifications()
            val penDown = stylusEvent(downTime + 40, downTime + 40, MotionEvent.ACTION_DOWN, pen.x, pen.y)
            decor.dispatchTouchEvent(penDown)
            penDown.recycle()
        }
        compose.waitForIdle()
        val zoom = zoomDescription(compose.onNodeWithTag("page-viewport")).removePrefix("Zoom ").removeSuffix("%").toInt()
        assertTrue("The pinch must zoom before the pen lands, was $zoom%", zoom >= 150)
        val topLeft = visiblePaperPoint(xFraction = 0f, yFraction = 0f)
        val bottomRight = visiblePaperPoint(xFraction = 1f, yFraction = 1f)
        val end = pen + Offset(60f, 40f)
        compose.runOnUiThread {
            val decor = compose.activity.window.decorView
            listOf(
                stylusEvent(downTime + 40, downTime + 80, MotionEvent.ACTION_MOVE, end.x, end.y),
                stylusEvent(downTime + 40, downTime + 96, MotionEvent.ACTION_UP, end.x, end.y),
            ).forEach { event -> decor.dispatchTouchEvent(event); event.recycle() }
        }
        compose.waitUntil(10_000) { finished.get() != null }

        val inputs = requireNotNull(finished.get()).inputs
        fun expected(point: Offset) = Offset(
            595f * (point.x - topLeft.x) / (bottomRight.x - topLeft.x),
            842f * (point.y - topLeft.y) / (bottomRight.y - topLeft.y),
        )
        val first = inputs[0]
        val last = inputs[inputs.size - 1]
        assertEquals(expected(pen).x, first.x, 4f)
        assertEquals(expected(pen).y, first.y, 4f)
        assertEquals(expected(end).x, last.x, 4f)
        assertEquals(expected(end).y, last.y, 4f)
    }

    @Test
    fun rootFingerAtFittedZoomCommitsWithoutStylusHoverWarmup() {
        val finished = AtomicReference<Stroke>()
        renderPage(
            EditorTool.PEN,
            fingerDrawing = true,
            onStrokeFinished = finished::set,
        )
        assertEquals("Zoom 100%", zoomDescription(compose.onNodeWithTag("page-viewport")))
        compose.runOnUiThread {
            assertTrue(requireNotNull(findInkCanvas(compose.activity.window.decorView)).fingerDrawing)
        }
        val start = visiblePaperPoint(xFraction = 0.35f, yFraction = 0.62f)
        val end = visiblePaperPoint(xFraction = 0.65f, yFraction = 0.72f)

        dispatchFingerGesture(start, end)

        compose.waitUntil(10_000) { finished.get() != null }
    }

    @Test
    fun rootFingerAfterStylusCommitsWithoutStylusHoverWarmup() {
        val finished = AtomicReference<Stroke>()
        renderPage(
            EditorTool.PEN,
            fingerDrawing = true,
            onStrokeFinished = finished::set,
        )
        val stylusStart = visiblePaperPoint(xFraction = 0.35f, yFraction = 0.48f)
        val stylusEnd = visiblePaperPoint(xFraction = 0.65f, yFraction = 0.54f)
        dispatchStylusGesture(stylusStart, stylusEnd)
        compose.waitUntil(10_000) { finished.get() != null }
        finished.set(null)
        val start = visiblePaperPoint(xFraction = 0.35f, yFraction = 0.62f)
        val end = visiblePaperPoint(xFraction = 0.65f, yFraction = 0.72f)

        dispatchFingerGesture(start, end)

        compose.waitUntil(10_000) { finished.get() != null }
    }

    @Test
    fun rootLassoAfterPinchReturnsVisiblePaperPoint() {
        val selected = AtomicReference<List<CanvasPoint>>()
        renderPage(EditorTool.LASSO, onLassoFinished = selected::set)
        pinchToMaximumZoom()
        val rootPoint = visiblePaperPoint(xFraction = 0.55f, yFraction = 0.52f)
        val downTime = android.os.SystemClock.uptimeMillis()
        compose.runOnUiThread {
            val decor = compose.activity.window.decorView
            decor.dispatchTouchEvent(
                stylusEvent(downTime, downTime, MotionEvent.ACTION_DOWN, rootPoint.x, rootPoint.y),
            )
            decor.dispatchTouchEvent(
                stylusEvent(downTime, downTime + 16, MotionEvent.ACTION_UP, rootPoint.x, rootPoint.y),
            )
        }
        compose.waitUntil(10_000) { selected.get() != null }

        val last = requireNotNull(selected.get()).last()
        assertEquals(595f * 0.55f, last.x, 4f)
        assertEquals(842f * 0.52f, last.y, 4f)
    }

    @Test
    fun rootEraserAfterPinchReturnsVisiblePaperPoint() {
        val erased = AtomicReference<EraserGesture>()
        renderPage(EditorTool.ERASER, onEraseFinished = erased::set)
        pinchToMaximumZoom()
        val rootPoint = visiblePaperPoint(xFraction = 0.45f, yFraction = 0.48f)
        val downTime = android.os.SystemClock.uptimeMillis()
        compose.runOnUiThread {
            val decor = compose.activity.window.decorView
            decor.dispatchTouchEvent(
                stylusEvent(downTime, downTime, MotionEvent.ACTION_DOWN, rootPoint.x, rootPoint.y),
            )
            decor.dispatchTouchEvent(
                stylusEvent(downTime, downTime + 16, MotionEvent.ACTION_UP, rootPoint.x, rootPoint.y),
            )
        }
        compose.waitUntil(10_000) { erased.get() != null }

        val gesture = requireNotNull(erased.get())
        val last = gesture.points.last()
        val paper = compose.onNodeWithTag("page-paper").fetchSemanticsNode()
        assertEquals(6f * compose.activity.resources.displayMetrics.density, gesture.radius * paper.size.width / 595f, 0.1f)
        assertEquals(595f * 0.45f, last.x, 4f)
        assertEquals(842f * 0.48f, last.y, 4f)
    }

    @Test
    fun rootLassoWithKnownZoomAndPanReturnsVisiblePaperPoint() {
        val selected = AtomicReference<List<CanvasPoint>>()
        renderPage(
            EditorTool.LASSO,
            initialViewport = PageViewport(zoom = 2f, panX = 120f, panY = -80f),
            onLassoFinished = selected::set,
        )
        val viewport = compose.onNodeWithTag("page-viewport")
        assertEquals("Zoom 200%", zoomDescription(viewport))
        val rootPoint = visiblePaperPoint(xFraction = 0.5f, yFraction = 0.5f)
        val downTime = android.os.SystemClock.uptimeMillis()
        compose.runOnUiThread {
            compose.activity.window.decorView.dispatchTouchEvent(
                stylusEvent(downTime, downTime, MotionEvent.ACTION_DOWN, rootPoint.x, rootPoint.y),
            )
            compose.activity.window.decorView.dispatchTouchEvent(
                stylusEvent(downTime, downTime + 16, MotionEvent.ACTION_UP, rootPoint.x, rootPoint.y),
            )
        }
        compose.waitUntil(10_000) { selected.get() != null }

        val last = requireNotNull(selected.get()).last()
        assertEquals(595f * 0.5f, last.x, 4f)
        assertEquals(842f * 0.5f, last.y, 4f)
    }

    @Test
    fun selectedElementRootDragDoesNotPanViewportOrTurnPage() {
        val committed = AtomicReference<ElementTransform>()
        val turns = AtomicInteger()
        val element = element()
        compose.setContent {
            PageCanvas(
                page = PageEntity("page", "notebook", 1, PaperTemplate.RULED.name, 595, 842),
                pageNumber = 2,
                pageCount = 3,
                strokes = emptyList(),
                elements = listOf(element),
                blocks = emptyList(),
                selectedStrokeIds = emptySet(),
                selectedElementId = element.id,
                fingerDrawing = false,
                tool = EditorTool.LASSO,
                penWidth = 4f,
                highlighterWidth = 16f,
                pageTransitionEnabled = false,
                onPreviousPage = turns::incrementAndGet,
                onNextPage = turns::incrementAndGet,
                onStrokeFinished = { _, _ -> },
                onEraseFinished = { _, _ -> },
                onSelectContent = { _, _ -> },
                onMoveSelection = { _, _ -> },
                onPageTextChanged = { _, _ -> },
                onCommitElementTransform = committed::set,
                assetFile = { File(it) },
                initialViewport = PageViewport(zoom = 2f),
            )
        }
        compose.waitForIdle()
        val handleCenter =
            compose.onNodeWithTag("element-move-handle").fetchSemanticsNode().boundsInRoot.center
        val down = rootPoint(handleCenter)
        val move = down + Offset(300f, 0f)
        val before = visiblePaperPoint(xFraction = 0.5f, yFraction = 0.5f)
        val downTime = android.os.SystemClock.uptimeMillis()

        compose.runOnUiThread {
            val decor = compose.activity.window.decorView
            decor.dispatchTouchEvent(fingerEvent(downTime, downTime, MotionEvent.ACTION_DOWN, down.x, down.y))
        }
        compose.waitForIdle()
        compose.runOnUiThread {
            val decor = compose.activity.window.decorView
            decor.dispatchTouchEvent(fingerEvent(downTime, downTime + 16, MotionEvent.ACTION_MOVE, move.x, move.y))
            decor.dispatchTouchEvent(fingerEvent(downTime, downTime + 32, MotionEvent.ACTION_UP, move.x, move.y))
        }
        compose.waitUntil(3_000) { committed.get() != null }
        val after = visiblePaperPoint(xFraction = 0.5f, yFraction = 0.5f)

        assertTrue(requireNotNull(committed.get()).x > element.x)
        assertEquals(0, turns.get())
        assertEquals(before.x, after.x, 0.5f)
        assertEquals(before.y, after.y, 0.5f)
    }

    @Test
    fun selectedElementDoesNotBlockStylusErasers() {
        val erased = AtomicInteger()
        val lastErase = AtomicReference<List<CanvasPoint>>()
        val committed = AtomicReference<ElementTransform>()
        val element = element()
        renderSelectedElement(
            element = element,
            initialViewport = PageViewport(zoom = 2f, panX = 120f, panY = -80f),
            onEraseFinished = { points ->
                if (points.isNotEmpty()) {
                    lastErase.set(points)
                    erased.incrementAndGet()
                }
            },
            onCommit = committed::set,
        )
        val handle = compose.onNodeWithTag("element-move-handle").fetchSemanticsNode().boundsInRoot.center
        val rootPoint = rootPoint(handle)
        val movedPoint = rootPoint + Offset(80f, 0f)
        listOf(
            MotionEvent.TOOL_TYPE_ERASER to 0,
            MotionEvent.TOOL_TYPE_STYLUS to MotionEvent.BUTTON_STYLUS_PRIMARY,
            MotionEvent.TOOL_TYPE_STYLUS to MotionEvent.BUTTON_STYLUS_SECONDARY,
        ).forEach { (toolType, buttonState) ->
            dispatchStylusGesture(rootPoint, movedPoint, toolType, buttonState)
        }
        compose.waitForIdle()
        assertEquals("eraser callbacks; transform=$committed", 3, erased.get())

        val first = requireNotNull(lastErase.get()).first()
        assertEquals(element.x + element.width / 2f, first.x, 4f)
        assertEquals(element.y + element.height / 2f, first.y, 4f)
        assertEquals(null, committed.get())
    }

    @Test
    fun selectedElementPaddingErasesOnceWithoutTransforming() {
        val erased = AtomicInteger()
        val commits = AtomicInteger()
        renderSelectedElement(
            element().copy(x = 262.5f, y = 401f, width = 70f, height = 40f),
            onEraseFinished = { erased.incrementAndGet() },
            onCommit = { commits.incrementAndGet() },
        )
        waitForNativeInputReady()
        val overlay = compose.onNodeWithTag("element-selection").fetchSemanticsNode().boundsInRoot
        val handles = listOf("element-move-handle", "element-resize-handle", "element-rotate-handle")
            .map { compose.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot }
        val paddingPoint = (overlay.topLeft + handles.first().topLeft) / 2f
        val paddingEnd = paddingPoint + Offset(0f, (handles.first().top - overlay.top) / 4f)
        listOf(paddingPoint, paddingEnd).forEach { point ->
            assertTrue("Gesture must stay inside the overlay padding", overlay.contains(point))
            assertTrue("Gesture must stay outside the transform handles", handles.none { it.contains(point) })
        }
        val start = rootPoint(paddingPoint)
        val end = rootPoint(paddingEnd)
        listOf(
            MotionEvent.TOOL_TYPE_ERASER to 0,
            MotionEvent.TOOL_TYPE_STYLUS to MotionEvent.BUTTON_STYLUS_PRIMARY,
            MotionEvent.TOOL_TYPE_STYLUS to MotionEvent.BUTTON_STYLUS_SECONDARY,
        ).forEach { (toolType, buttonState) ->
            dispatchStylusGesture(start, end, toolType, buttonState)
            compose.waitForIdle()
            assertEquals("Erase callbacks for tool=$toolType buttons=$buttonState", 1, erased.get())
            assertEquals("Eraser must not transform the element", 0, commits.get())
            erased.set(0)
        }
    }

    @Test
    fun selectedInkHandlesDoNotBlockStylusErasers() {
        val erased = AtomicInteger()
        val committed = AtomicReference<InkSelectionTransform>()
        renderSelectedInk(
            onEraseFinished = { if (it.isNotEmpty()) erased.incrementAndGet() },
            onCommit = committed::set,
        )
        val handle = compose.onNodeWithTag("ink-resize-handle").fetchSemanticsNode().boundsInRoot.center
        val start = rootPoint(handle)

        listOf(
            MotionEvent.TOOL_TYPE_ERASER to 0,
            MotionEvent.TOOL_TYPE_STYLUS to MotionEvent.BUTTON_STYLUS_PRIMARY,
            MotionEvent.TOOL_TYPE_STYLUS to MotionEvent.BUTTON_STYLUS_SECONDARY,
        ).forEach { (toolType, buttonState) ->
            dispatchStylusGesture(start, start + Offset(80f, 0f), toolType, buttonState)
        }
        compose.waitForIdle()

        assertEquals(3, erased.get())
        assertEquals(null, committed.get())
    }

    @Test
    fun selectedInkCanStillResizeWithARegularStylus() {
        val committed = AtomicReference<InkSelectionTransform>()
        val commits = AtomicInteger()
        renderSelectedInk(onCommit = {
            committed.set(it)
            commits.incrementAndGet()
        })
        val handle = compose.onNodeWithTag("ink-resize-handle").fetchSemanticsNode().boundsInRoot.center
        val start = rootPoint(handle)
        val slop = ViewConfiguration.get(compose.activity).scaledTouchSlop.toFloat()

        dispatchStylusGesture(
            start, start + Offset(slop * 6f, slop * 6f),
            intermediatePositions = listOf(0.125f, 0.25f, 0.375f, 2f, 4f).map {
                start + Offset(slop * it, slop * it)
            },
        )
        compose.waitUntil(3_000) { committed.get() != null }
        compose.waitForIdle()

        assertEquals(1, commits.get())
        assertTrue(requireNotNull(committed.get()).scale > 1f)
    }

    @Test
    fun zoomedFingerDragMovesSmallInkByFullDistanceWithoutPanning() {
        val moves = mutableListOf<InkMove>()
        var revision by mutableStateOf(1L)
        renderSelectedInk(
            stroke = strokeEntity(290f, 417f, 305f, 425f),
            initialViewport = PageViewport(3f),
            revision = { revision },
            onMove = moves::add,
        )
        val start = screenPaperPoint(0.5f, 0.5f)
        val size = screenPaperPoint(1f, 1f) - screenPaperPoint(0f, 0f)
        val body = compose.onNodeWithTag("ink-move-handle")
        val original = body.fetchSemanticsNode().boundsInRoot.center
        val delta = Offset(100f, 50f)
        body.performTouchInput {
            down(center)
            moveBy(delta / 2f)
        }
        compose.runOnIdle { revision++ }
        compose.waitForIdle()
        body.performTouchInput { moveBy(delta / 2f) }
        compose.waitForIdle()
        val preview = body.fetchSemanticsNode().boundsInRoot.center
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        compose.waitUntil(3_000) {
            val bitmap = requireNotNull(automation.takeScreenshot())
            try {
                fun isInk(point: Offset) =
                    android.graphics.Color.red(bitmap.getPixel(point.x.roundToInt(), point.y.roundToInt())) < 100
                isInk(start + delta) && !isInk(start)
            } finally {
                bitmap.recycle()
            }
        }
        body.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(start, screenPaperPoint(0.5f, 0.5f))
        assertEquals(1, moves.size)
        assertEquals(delta.x * 595f / size.x, moves.single().delta.x, 0.5f)
        assertEquals(delta.y * 842f / size.y, moves.single().delta.y, 0.5f)
        assertEquals(original.x + delta.x, preview.x, 1f)
        assertEquals(original.y + delta.y, preview.y, 1f)
        assertEquals(preview, body.fetchSemanticsNode().boundsInRoot.center)
        compose.runOnIdle { moves.single().onRejected() }
        assertEquals(original, body.fetchSemanticsNode().boundsInRoot.center)
    }

    @Test
    fun cancelAndPinchReleaseInkWithoutMovingIt() {
        val moves = mutableListOf<InkMove>()
        renderSelectedInk(onMove = moves::add)
        val body = compose.onNodeWithTag("ink-move-handle")
        val original = body.fetchSemanticsNode().boundsInRoot.center
        body.performTouchInput {
            down(center)
            moveBy(Offset(60f, 20f))
            cancel()
        }
        compose.waitForIdle()
        assertEquals(original, body.fetchSemanticsNode().boundsInRoot.center)
        body.performTouchInput {
            down(0, center)
            down(1, center + Offset(40f, 0f))
            updatePointerTo(0, center - Offset(30f, 0f))
            updatePointerTo(1, center + Offset(70f, 0f))
            move()
            up(1)
            up(0)
        }
        compose.waitForIdle()
        assertTrue(moves.isEmpty())
        assertTrue(zoomDescription(compose.onNodeWithTag("page-viewport")).removePrefix("Zoom ").removeSuffix("%").toInt() > 100)
    }

    @Test
    fun selectedInkBodyMovesWithARegularStylus() {
        val moved = AtomicReference<CanvasPoint>()
        val moves = AtomicInteger()
        renderSelectedInk(onMove = {
            moved.set(it.delta)
            moves.incrementAndGet()
        })
        val body = compose.onNodeWithTag("ink-move-handle").fetchSemanticsNode().boundsInRoot.center
        val start = rootPoint(body)
        val slop = ViewConfiguration.get(compose.activity).scaledTouchSlop.toFloat()

        dispatchStylusGesture(
            start, start + Offset(slop * 6f, 0f),
            intermediatePositions = listOf(0.25f, 0.5f, 0.75f, 2f, 4f).map {
                start + Offset(slop * it, 0f)
            },
        )
        compose.waitUntil(3_000) { moved.get() != null }
        compose.waitForIdle()

        assertEquals(1, moves.get())
        assertTrue(requireNotNull(moved.get()).x > 0f)
        assertEquals(0f, requireNotNull(moved.get()).y, 1f)
    }

    @Test
    fun selectedElementCanStillMoveWithStylus() {
        val committed = AtomicReference<ElementTransform>()
        val selections = AtomicInteger()
        val element = element()
        renderSelectedElement(
            element = element,
            onSelectContent = { selections.incrementAndGet() },
            onCommit = committed::set,
        )
        val handle = compose.onNodeWithTag("element-move-handle").fetchSemanticsNode().boundsInRoot.center
        val start = rootPoint(handle)
        val end = start + Offset(120f, 0f)
        dispatchStylusGesture(start, end)
        compose.waitUntil(1_000) { committed.get() != null }

        assertTrue(requireNotNull(committed.get()).x > element.x)
        assertEquals(0, selections.get())
    }

    @Test
    fun selectedImageMovesWithGradualStylusWithoutDrawingSelectingOrTurningPage() {
        val source = File.createTempFile("selected-image-stylus-", ".png", compose.activity.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            try {
                source.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
            val element = element().copy(kind = "IMAGE", text = null, assetId = source.absolutePath)
            val committed = AtomicReference<ElementTransform>()
            val commits = AtomicInteger()
            val strokes = AtomicInteger()
            val selections = AtomicInteger()
            val pageTurns = AtomicInteger()
            renderSelectedElement(
                element = element,
                pageCount = 2,
                onNextPage = { pageTurns.incrementAndGet() },
                onStrokeFinished = { strokes.incrementAndGet() },
                onSelectContent = { selections.incrementAndGet() },
                onCommit = {
                    committed.set(it)
                    commits.incrementAndGet()
                },
            )
            val handle = compose.onNodeWithTag("element-move-handle").fetchSemanticsNode().boundsInRoot.center
            val start = rootPoint(handle)
            val slop = ViewConfiguration.get(compose.activity).scaledTouchSlop.toFloat()
            dispatchStylusGesture(
                start, start - Offset(slop * 6f, 0f),
                intermediatePositions = listOf(0.25f, 0.5f, 0.75f, 2f, 4f).map {
                    start - Offset(slop * it, 0f)
                },
            )
            compose.waitUntil(3_000) { committed.get() != null }
            compose.waitForIdle()

            assertEquals(1, commits.get())
            assertTrue(requireNotNull(committed.get()).x < element.x)
            assertEquals(element.y, requireNotNull(committed.get()).y, 0.1f)
            assertEquals(0, strokes.get())
            assertEquals(0, selections.get())
            assertEquals(0, pageTurns.get())
        } finally {
            source.delete()
        }
    }

    @Test
    fun reusedPointerIdDoesNotClearNextEraserGesture() {
        val erased = AtomicInteger()
        val element = element()
        renderSelectedElement(element, onEraseFinished = { erased.incrementAndGet() })
        val handle = compose.onNodeWithTag("element-move-handle").fetchSemanticsNode().boundsInRoot.center
        val point = rootPoint(handle)
        val moved = point + Offset(60f, 0f)
        val firstDown = android.os.SystemClock.uptimeMillis()
        val secondDown = firstDown + 32

        dispatchEvents(
            stylusEvent(firstDown, firstDown, MotionEvent.ACTION_DOWN, point.x, point.y, MotionEvent.TOOL_TYPE_ERASER),
            stylusEvent(firstDown, firstDown + 16, MotionEvent.ACTION_UP, point.x, point.y, MotionEvent.TOOL_TYPE_ERASER),
            stylusEvent(secondDown, secondDown, MotionEvent.ACTION_DOWN, point.x, point.y, MotionEvent.TOOL_TYPE_ERASER),
        )
        compose.waitForIdle()
        dispatchEvents(
            stylusEvent(secondDown, secondDown + 16, MotionEvent.ACTION_MOVE, moved.x, moved.y, MotionEvent.TOOL_TYPE_ERASER),
            stylusEvent(secondDown, secondDown + 32, MotionEvent.ACTION_UP, moved.x, moved.y, MotionEvent.TOOL_TYPE_ERASER),
        )
        compose.waitForIdle()

        assertEquals(2, erased.get())
    }

    @Test
    fun normalStylusCanStartBeforeEraserClearRuns() {
        val erased = AtomicInteger()
        val selected = AtomicInteger()
        val committed = AtomicReference<ElementTransform>()
        val finished = AtomicReference<Stroke>()
        val element = element()
        var tool by mutableStateOf(EditorTool.LASSO)
        var selectedElementId by mutableStateOf<String?>(element.id)
        renderSelectedElement(
            element,
            tool = { tool },
            selectedElementId = { selectedElementId },
            onStrokeFinished = finished::set,
            onEraseFinished = { erased.incrementAndGet() },
            onSelectContent = { selected.incrementAndGet() },
            onCommit = committed::set,
        )
        val handle = compose.onNodeWithTag("element-move-handle").fetchSemanticsNode().boundsInRoot.center
        val point = rootPoint(handle)
        val moved = point + Offset(80f, 0f)
        val eraserDown = android.os.SystemClock.uptimeMillis()
        val stylusDown = eraserDown + 32

        dispatchEvents(
            stylusEvent(eraserDown, eraserDown, MotionEvent.ACTION_DOWN, point.x, point.y, MotionEvent.TOOL_TYPE_ERASER),
            stylusEvent(eraserDown, eraserDown + 16, MotionEvent.ACTION_UP, point.x, point.y, MotionEvent.TOOL_TYPE_ERASER),
            stylusEvent(stylusDown, stylusDown, MotionEvent.ACTION_DOWN, point.x, point.y),
        )
        compose.waitForIdle()
        dispatchEvents(
            stylusEvent(stylusDown, stylusDown + 16, MotionEvent.ACTION_MOVE, moved.x, moved.y),
            stylusEvent(stylusDown, stylusDown + 32, MotionEvent.ACTION_UP, moved.x, moved.y),
        )
        compose.waitUntil(1_000) { committed.get() != null }

        assertEquals(1, erased.get())
        assertEquals(0, selected.get())
        assertTrue(requireNotNull(committed.get()).x > element.x)

        compose.runOnUiThread {
            tool = EditorTool.PEN
            selectedElementId = null
        }
        compose.waitForIdle()
        val inkStart = visiblePaperPoint(0.2f, 0.2f)
        dispatchStylusGesture(inkStart, inkStart + Offset(60f, 40f))
        compose.waitUntil(1_000) { finished.get() != null }

        assertEquals(0, selected.get())
    }

    @Test
    fun delayedSecondFingerPinchesSelectedElement() {
        val commits = AtomicInteger()
        renderSelectedElement(element(), onCommit = { commits.incrementAndGet() })
        val viewport = compose.onNodeWithTag("page-viewport")

        compose.onNodeWithTag("element-selection").performTouchInput {
            val start0 = center + Offset(-20f, 0f)
            val start1 = center + Offset(20f, 0f)
            down(0, start0)
            advanceEventTime(100)
            down(1, start1)
            updatePointerTo(0, center + Offset(-90f, 0f))
            updatePointerTo(1, center + Offset(90f, 0f))
            move(300)
            up(0)
            up(1)
        }
        compose.waitForIdle()

        assertTrue(zoomDescription(viewport).removePrefix("Zoom ").removeSuffix("%").toInt() > 100)
        assertEquals(0, commits.get())
    }

    @Test
    fun fingerTapSelectsAtFitWhileSwipeTurnsPageAndStylusStillLassos() {
        assertFingerSelectionAndNavigation(zoomFirst = false)
    }

    @Test
    fun fingerTapSelectsAfterRealPinchAndPanWhileStylusStillLassos() {
        assertFingerSelectionAndNavigation(zoomFirst = true)
    }

    private fun assertFingerSelectionAndNavigation(zoomFirst: Boolean) {
        val target = element().copy(x = 262.5f, y = 401f, width = 70f, height = 40f)
        var selectedId by mutableStateOf<String?>(null)
        val selections = AtomicReference<List<CanvasPoint>>(emptyList())
        val selectionCalls = AtomicInteger()
        val finished = AtomicInteger()
        val nextPages = AtomicInteger()
        val transforms = AtomicInteger()
        renderSelectedElement(
            target,
            selectedElementId = { selectedId },
            pageCount = 2,
            onNextPage = { nextPages.incrementAndGet() },
            onStrokeFinished = { finished.incrementAndGet() },
            onSelectContent = { points ->
                selections.set(points)
                selectionCalls.incrementAndGet()
                selectedId = selectElementWithLasso(points, listOf(target))
            },
            onCommit = { transforms.incrementAndGet() },
        )
        waitForNativeInputReady()
        if (zoomFirst) pinchToMaximumZoom()
        else assertEquals("Zoom 100%", zoomDescription(compose.onNodeWithTag("page-viewport")))

        fun tapTarget() {
            compose.onNodeWithTag("element-${target.id}").assertIsDisplayed().performClick()
            compose.waitUntil(5_000) { selectedId == target.id }
            compose.onNodeWithTag("element-selection").assertIsDisplayed()
            val point = selections.get().single()
            assertEquals(target.x + target.width / 2f, point.x, 3f)
            assertEquals(target.y + target.height / 2f, point.y, 3f)
        }
        fun deselectByBlankTap() {
            val bounds = compose.onNodeWithTag("element-${target.id}").fetchSemanticsNode().boundsInRoot
            val blank = rootPoint(bounds.topLeft - Offset(80f, 80f))
            dispatchFingerGesture(blank, blank)
            compose.waitUntil(5_000) { selectedId == null }
        }

        tapTarget()
        deselectByBlankTap()
        val callsBeforeSwipe = selectionCalls.get()
        if (zoomFirst) {
            val before = visiblePaperPoint(0.5f, 0.5f)
            val bounds = compose.onNodeWithTag("element-${target.id}").fetchSemanticsNode().boundsInRoot
            val start = rootPoint(bounds.topLeft - Offset(80f, 80f))
            dispatchFingerGesture(start, start + Offset(0f, 80f))
            compose.waitUntil(5_000) { visiblePaperPoint(0.5f, 0.5f).y > before.y + 10f }
            assertEquals("Panning must not turn a page", 0, nextPages.get())
        } else {
            dispatchFingerGesture(visiblePaperPoint(0.8f, 0.15f), visiblePaperPoint(0.2f, 0.15f))
            compose.waitUntil(5_000) { nextPages.get() == 1 }
        }
        compose.waitForIdle()
        assertEquals("A finger swipe must not become a selection", callsBeforeSwipe, selectionCalls.get())
        assertEquals("Navigation must not draw ink", 0, finished.get())
        assertEquals("Navigation must not move the element", 0, transforms.get())

        tapTarget()
        deselectByBlankTap()
        val bounds = compose.onNodeWithTag("element-${target.id}").fetchSemanticsNode().boundsInRoot
        val topLeft = rootPoint(bounds.topLeft - Offset(15f, 15f))
        val bottomRight = rootPoint(bounds.bottomRight + Offset(15f, 15f))
        val corners = listOf(topLeft, Offset(bottomRight.x, topLeft.y), bottomRight,
            Offset(topLeft.x, bottomRight.y), topLeft)
        val time = android.os.SystemClock.uptimeMillis()
        dispatchEvents(
            *corners.mapIndexed { index, point ->
                stylusEvent(time, time + index * 16L,
                    if (index == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE, point.x, point.y)
            }.toTypedArray(),
            stylusEvent(time, time + 80, MotionEvent.ACTION_UP, topLeft.x, topLeft.y),
        )
        compose.waitUntil(5_000) { selectedId == target.id }
        compose.onNodeWithTag("element-selection").assertIsDisplayed()
        assertTrue("Stylus must produce a lasso, not a finger tap", selections.get().size >= 4)
        assertEquals("Lasso must not draw ink", 0, finished.get())
        assertEquals("Lasso must not move the element", 0, transforms.get())
    }

    private fun zoomDescription(viewport: androidx.compose.ui.test.SemanticsNodeInteraction): String =
        viewport.fetchSemanticsNode().config[SemanticsProperties.StateDescription]

    private fun visiblePaperPoint(xFraction: Float, yFraction: Float): Offset {
        val result = AtomicReference<Offset>()
        compose.runOnUiThread {
            val decor = compose.activity.window.decorView
            val canvas = requireNotNull(findInkCanvas(decor))
            val transform = Matrix()
            canvas.transformMatrixToGlobal(transform)
            decor.transformMatrixToLocal(transform)
            val point = floatArrayOf(canvas.width * xFraction, canvas.height * yFraction)
            transform.mapPoints(point)
            result.set(Offset(point[0], point[1]))
        }
        return requireNotNull(result.get())
    }

    private fun rootPoint(point: Offset): Offset {
        val result = AtomicReference<Offset>()
        compose.runOnUiThread {
            val location = IntArray(2)
            compose.activity.findViewById<View>(android.R.id.content).getLocationInWindow(location)
            result.set(point + Offset(location[0].toFloat(), location[1].toFloat()))
        }
        return requireNotNull(result.get())
    }

    private fun screenPaperPoint(xFraction: Float, yFraction: Float): Offset {
        val result = AtomicReference<Offset>()
        compose.runOnUiThread {
            val canvas = requireNotNull(findInkCanvas(compose.activity.window.decorView))
            val transform = Matrix()
            canvas.transformMatrixToGlobal(transform)
            val point = floatArrayOf(canvas.width * xFraction, canvas.height * yFraction)
            transform.mapPoints(point)
            result.set(Offset(point[0], point[1]))
        }
        return requireNotNull(result.get())
    }

    private fun waitForNativeInputReady() {
        compose.waitUntil(10_000) {
            compose.runOnIdle { compose.activity.window.decorView.hasWindowFocus() }
        }
        compose.waitForIdle()
    }

    private fun logInputMarker(name: String, kind: String, points: List<Offset>) {
        val coordinates = points.joinToString(";") { "${it.x.roundToInt()},${it.y.roundToInt()}" }
        Log.i("SeliaSheetsStylusQA", "$name $kind=$coordinates")
    }

    private fun pinchToMaximumZoom() {
        val viewport = compose.onNodeWithTag("page-viewport")
        viewport.performTouchInput {
            pinch(
                start0 = center + Offset(-40f, 0f),
                end0 = center + Offset(-160f, 0f),
                start1 = center + Offset(40f, 0f),
                end1 = center + Offset(160f, 0f),
                durationMillis = 300,
            )
        }
        compose.waitUntil(3_000) {
            zoomDescription(viewport).removePrefix("Zoom ").removeSuffix("%").toInt() >= 300
        }
    }

    private fun findInkCanvas(view: View): InkCanvasView? {
        if (view is InkCanvasView) return view
        if (view !is ViewGroup) return null
        for (index in 0 until view.childCount) {
            findInkCanvas(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun renderSelectedElement(
        element: ElementEntity,
        tool: () -> EditorTool = { EditorTool.LASSO },
        selectedElementId: () -> String? = { element.id },
        initialViewport: PageViewport = PageViewport(),
        pageCount: Int = 1,
        onNextPage: () -> Unit = {},
        onStrokeFinished: (Stroke) -> Unit = {},
        onEraseFinished: (List<CanvasPoint>) -> Unit = {},
        onSelectContent: (List<CanvasPoint>) -> Unit = {},
        onCommit: (ElementTransform) -> Unit = {},
    ) {
        compose.setContent {
            PageCanvas(
                page = PageEntity("page", "notebook", 0, PaperTemplate.RULED.name, 595, 842),
                pageNumber = 1,
                pageCount = pageCount,
                strokes = emptyList(),
                elements = listOf(element),
                blocks = emptyList(),
                selectedStrokeIds = emptySet(),
                selectedElementId = selectedElementId(),
                fingerDrawing = false,
                tool = tool(),
                penWidth = 4f,
                highlighterWidth = 16f,
                pageTransitionEnabled = false,
                onPreviousPage = {},
                onNextPage = onNextPage,
                onStrokeFinished = { _, stroke -> onStrokeFinished(stroke) },
                onEraseFinished = { _, gesture -> onEraseFinished(gesture.points) },
                onSelectContent = { _, points -> onSelectContent(points) },
                onMoveSelection = { _, _ -> },
                onPageTextChanged = { _, _ -> },
                onCommitElementTransform = onCommit,
                assetFile = { File(it) },
                initialViewport = initialViewport,
            )
        }
        compose.waitForIdle()
    }

    private fun renderSelectedInk(
        stroke: StrokeEntity = strokeEntity(),
        initialViewport: PageViewport = PageViewport(),
        revision: () -> Long = { 0L },
        onEraseFinished: (List<CanvasPoint>) -> Unit = {},
        onCommit: (InkSelectionTransform) -> Unit = {},
        onMove: (InkMove) -> Unit = {},
    ) {
        compose.setContent {
            PageCanvas(
                initialViewport = initialViewport,
                pageContentRevision = revision(),
                page = PageEntity("page", "notebook", 0, PaperTemplate.RULED.name, 595, 842),
                pageNumber = 1,
                pageCount = 1,
                strokes = listOf(stroke),
                elements = emptyList(),
                blocks = emptyList(),
                selectedStrokeIds = setOf(stroke.id),
                selectedElementId = null,
                fingerDrawing = false,
                tool = EditorTool.LASSO,
                penWidth = 4f,
                highlighterWidth = 16f,
                pageTransitionEnabled = false,
                onPreviousPage = {},
                onNextPage = {},
                onStrokeFinished = { _, _ -> },
                onEraseFinished = { _, gesture -> onEraseFinished(gesture.points) },
                onSelectContent = { _, _ -> },
                onMoveSelection = { _, move -> onMove(move) },
                onPageTextChanged = { _, _ -> },
                onCommitElementTransform = {},
                onCommitInkTransform = onCommit,
                assetFile = { File(it) },
            )
        }
        compose.waitForIdle()
    }

    private fun dispatchStylusGesture(
        start: Offset,
        end: Offset,
        toolType: Int = MotionEvent.TOOL_TYPE_STYLUS,
        buttonState: Int = 0,
        intermediatePositions: List<Offset> = emptyList(),
    ) {
        val downTime = android.os.SystemClock.uptimeMillis()
        val moves = (intermediatePositions + end).mapIndexed { index, point ->
            stylusEvent(downTime, downTime + (index + 1) * 16L, MotionEvent.ACTION_MOVE, point.x, point.y, toolType, buttonState)
        }
        dispatchEvents(
            stylusEvent(downTime, downTime, MotionEvent.ACTION_DOWN, start.x, start.y, toolType, buttonState),
            *moves.toTypedArray(),
            stylusEvent(downTime, downTime + (moves.size + 1) * 16L, MotionEvent.ACTION_UP, end.x, end.y, toolType, buttonState),
        )
    }

    private fun dispatchFingerGesture(start: Offset, end: Offset) {
        val downTime = android.os.SystemClock.uptimeMillis()
        dispatchEvents(
            fingerEvent(downTime, downTime, MotionEvent.ACTION_DOWN, start.x, start.y),
            fingerEvent(downTime, downTime + 16, MotionEvent.ACTION_MOVE, end.x, end.y),
            fingerEvent(downTime, downTime + 32, MotionEvent.ACTION_UP, end.x, end.y),
        )
    }

    private fun dispatchEvents(vararg events: MotionEvent) {
        compose.runOnUiThread {
            val decor = compose.activity.window.decorView
            events.forEach { event ->
                try {
                    decor.dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
            }
        }
    }

    private fun renderPage(
        tool: EditorTool,
        page: PageEntity = PageEntity("page", "notebook", 0, PaperTemplate.RULED.name, 595, 842),
        loadPdfPage: suspend (String, Int, Int) -> androidx.compose.ui.graphics.ImageBitmap? = { _, _, _ -> null },
        initialViewport: PageViewport = PageViewport(),
        fingerDrawing: Boolean = false,
        onStrokeFinished: (Stroke) -> Unit = {},
        onLassoFinished: (List<CanvasPoint>) -> Unit = {},
        onEraseFinished: (EraserGesture) -> Unit = {},
        modifier: Modifier = Modifier,
    ) {
        compose.setContent {
            PageCanvas(
                page = page,
                modifier = modifier,
                pageNumber = 1,
                pageCount = 1,
                strokes = emptyList(),
                elements = emptyList(),
                blocks = emptyList(),
                selectedStrokeIds = emptySet(),
                selectedElementId = null,
                fingerDrawing = fingerDrawing,
                tool = tool,
                penWidth = 4f,
                highlighterWidth = 16f,
                pageTransitionEnabled = false,
                onPreviousPage = {},
                onNextPage = {},
                onStrokeFinished = { _, stroke -> onStrokeFinished(stroke) },
                onEraseFinished = { _, points -> onEraseFinished(points) },
                onSelectContent = { _, points -> onLassoFinished(points) },
                onMoveSelection = { _, _ -> },
                onPageTextChanged = { _, _ -> },
                onCommitElementTransform = {},
                assetFile = { File(it) },
                loadPdfPage = loadPdfPage,
                initialViewport = initialViewport,
            )
        }
        compose.waitForIdle()
    }

    private fun stylusEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float,
        toolType: Int = MotionEvent.TOOL_TYPE_STYLUS,
        buttonState: Int = 0,
    ): MotionEvent =
        MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            arrayOf(
                MotionEvent.PointerProperties().apply {
                    id = 0
                    this.toolType = toolType
                },
            ),
            arrayOf(
                MotionEvent.PointerCoords().apply {
                    this.x = x
                    this.y = y
                    pressure = 0.7f
                    orientation = 0.3f
                    setAxisValue(MotionEvent.AXIS_TILT, 0.4f)
                },
            ),
            0,
            buttonState,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_STYLUS,
            0,
        )

    private fun fingerEvent(downTime: Long, eventTime: Long, action: Int, x: Float, y: Float): MotionEvent =
        MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            arrayOf(
                MotionEvent.PointerProperties().apply {
                    id = 0
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                },
            ),
            arrayOf(
                MotionEvent.PointerCoords().apply {
                    this.x = x
                    this.y = y
                    pressure = 0.8f
                    size = 0.8f
                },
            ),
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )

    private fun element() =
        ElementEntity(
            id = "element",
            pageId = "page",
            zIndex = 0,
            kind = "TEXT",
            x = 180f,
            y = 220f,
            width = 100f,
            height = 60f,
            rotation = 0f,
            text = "Physics",
            assetId = null,
            shapeKind = null,
            expression = null,
            resultText = null,
        )

    private fun strokeEntity(x1: Float = 180f, y1: Float = 220f, x2: Float = 280f, y2: Float = 280f): StrokeEntity {
        val inputs =
            MutableStrokeInputBatch().apply {
                add(InputToolType.STYLUS, x1, y1, 0L, 0.01f, 0.5f, 0f, 0f)
                add(InputToolType.STYLUS, x2, y2, 16L, 0.01f, 0.5f, 0f, 0f)
            }
        val encoded =
            InkCodec.encode(
                Stroke(
                    InkCodec.createBrush(BrushKind.PRESSURE_PEN, 0xFF202124.toInt(), 4f),
                    inputs,
                ),
            )
        return StrokeEntity(
            "stroke",
            "page",
            0,
            encoded.brushKind.name,
            encoded.colorArgb,
            encoded.size,
            encoded.epsilon,
            encoded.inputs,
        )
    }
}
