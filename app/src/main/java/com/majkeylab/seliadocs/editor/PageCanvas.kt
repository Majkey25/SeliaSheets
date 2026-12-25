package com.majkeylab.seliadocs.editor

import android.graphics.BitmapFactory
import android.view.MotionEvent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush as ComposeBrush
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.viewinterop.AndroidView
import androidx.ink.strokes.Stroke
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.majkeylab.seliadocs.R
import com.majkeylab.seliadocs.data.BlockEntity
import com.majkeylab.seliadocs.data.ElementEntity
import com.majkeylab.seliadocs.data.ElementKind
import com.majkeylab.seliadocs.data.PageEntity
import com.majkeylab.seliadocs.data.PAGE_TEXT_BOTTOM
import com.majkeylab.seliadocs.data.PAGE_TEXT_MARGIN
import com.majkeylab.seliadocs.data.PAGE_TEXT_MAX_LENGTH
import com.majkeylab.seliadocs.data.PAGE_TEXT_TOP
import com.majkeylab.seliadocs.data.PaperTemplate
import com.majkeylab.seliadocs.data.StrokeEntity
import com.majkeylab.seliadocs.data.TEXT_ELEMENT_MAX_LENGTH
import com.majkeylab.seliadocs.data.pageTextFits
import com.majkeylab.seliadocs.recognition.ImageOcrRegion
import com.majkeylab.seliadocs.pdf.PdfRenderArea
import com.majkeylab.seliadocs.pdf.PdfTextSelection
import com.majkeylab.seliadocs.data.AnnotationRect
import com.majkeylab.seliadocs.recognition.matchingImageOcrRegions
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// A failed save leaves the page unchanged, so the preview must not wait for it forever.
private const val SAVE_PREVIEW_TIMEOUT_MS = 2_000L

private data class CanvasPageFrame(
    val page: PageEntity?,
    val pageNumber: Int,
    val strokes: List<StrokeEntity>,
    val elements: List<ElementEntity>,
    val blocks: List<BlockEntity>,
    val ocrSearchHighlight: OcrSearchHighlight?,
    val contentReady: Boolean,
    val contentRevision: Long,
) {
    /** AnimatedContent hashes this state in every layout pass; the generated hash would read all ink on the page. */
    override fun hashCode(): Int = page?.id.hashCode()
}

internal data class PaperDisplay(
    val effects: Boolean = true,
    val guides: Boolean = true,
    val numbers: Boolean = true,
    val swipePages: Boolean = true,
)

@Composable
internal fun PageCanvas(
    page: PageEntity?,
    pageNumber: Int,
    pageCount: Int,
    strokes: List<StrokeEntity>,
    elements: List<ElementEntity>,
    blocks: List<BlockEntity>,
    selectedStrokeIds: Set<String>,
    selectedElementId: String?,
    smartShapePreviewId: String? = null,
    ocrSearchHighlight: OcrSearchHighlight? = null,
    fingerDrawing: Boolean,
    tool: EditorTool,
    penWidth: Float,
    highlighterWidth: Float,
    penColorArgb: Int = 0xFF202124.toInt(),
    highlighterColorArgb: Int = 0x66FFD54F,
    pageTransitionEnabled: Boolean,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onStrokeFinished: (String, Stroke) -> Unit,
    onEraseFinished: (String, EraserGesture) -> Unit,
    onSelectContent: (String, List<CanvasPoint>) -> Unit,
    onMoveSelection: (String, InkMove) -> Unit,
    onPageTextChanged: (String, String) -> Unit,
    onCommitElementTransform: (ElementTransform) -> Unit,
    onSelectElement: (String) -> Unit = {},
    assetFile: (String) -> File,
    onPageTextDraftChanged: (String, TextFieldValue) -> Boolean = { _, _ -> true },
    initialPageTextDraft: TextFieldValue? = null,
    pageContentReady: Boolean = true,
    pageContentRevision: Long = 0L,
    pageTextInputEnabled: Boolean = true,
    textPlacementEnabled: Boolean = false,
    textPlacementInputEnabled: Boolean = true,
    textEditingElement: ElementEntity? = null,
    initialInlineTextDraft: InlineTextDraft? = null,
    onTextPlacementDraftChanged: (String, String?, CanvasPoint, String) -> Boolean = { _, _, _, _ -> true },
    onTextPlacementFinished: () -> Unit = {},
    loadPdfPage: suspend (String, Int, Int) -> androidx.compose.ui.graphics.ImageBitmap? = { _, _, _ -> null },
    initialViewport: PageViewport = PageViewport(),
    onCommitInkTransform: (InkSelectionTransform) -> Unit = {},
    inkCanvases: MutableSet<InkCanvasView>? = null,
    pdfSelection: PdfTextSelection? = null,
    pdfRegion: AnnotationRect? = null,
    pageTextFocusEnabled: Boolean = true,
    onViewportChanged: (String, PageViewport) -> Unit = { _, _ -> },
    pdfSearchHighlight: PdfSearchHighlight? = null,
    inkCache: PageInkCache? = null,
    loadPdfArea: (suspend (String, PdfRenderArea) -> androidx.compose.ui.graphics.ImageBitmap?)? = null,
    display: PaperDisplay = PaperDisplay(),
    fitRequest: Int = 0,
    modifier: Modifier = Modifier,
) {
    val frame = CanvasPageFrame(page, pageNumber, strokes, elements, blocks, ocrSearchHighlight, pageContentReady, pageContentRevision)
    val currentPageId = rememberUpdatedState(page?.id)
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        AnimatedContent(
            targetState = frame,
            transitionSpec = {
                pageTransition(
                    pageTransitionEnabled,
                    pageTransitionDirection(initialState.pageNumber, targetState.pageNumber),
                )
            },
            contentKey = { it.page?.id },
            label = "page",
        ) { target ->
            target.page?.let { targetPage ->
                Paper(
                    targetPage,
                    target.pageNumber,
                    pageCount,
                    target.contentReady,
                    target.contentRevision,
                    { currentPageId.value == targetPage.id },
                    target.strokes,
                    target.elements,
                    target.blocks,
                    selectedStrokeIds,
                    selectedElementId,
                    smartShapePreviewId,
                    target.ocrSearchHighlight,
                    fingerDrawing,
                    tool,
                    penWidth,
                    highlighterWidth,
                    penColorArgb,
                    highlighterColorArgb,
                    onPreviousPage,
                    onNextPage,
                    onStrokeFinished,
                    onEraseFinished,
                    onSelectContent,
                    onMoveSelection,
                    onPageTextChanged,
                    onCommitElementTransform,
                    onSelectElement,
                    assetFile,
                    onPageTextDraftChanged,
                    initialPageTextDraft,
                    pageTextInputEnabled,
                    textPlacementEnabled,
                    textPlacementInputEnabled,
                    textEditingElement,
                    initialInlineTextDraft,
                    onTextPlacementDraftChanged,
                    onTextPlacementFinished,
                    loadPdfPage,
                    initialViewport,
                    onCommitInkTransform,
                    inkCanvases,
                    pdfSelection,
                    pdfRegion,
                    pageTextFocusEnabled,
                    onViewportChanged,
                    pdfSearchHighlight?.takeIf { it.pageId == targetPage.id },
                    inkCache,
                    loadPdfArea,
                    display,
                    fitRequest,
                )
            }
        }
    }
}

internal fun pageTransitionDirection(fromPage: Int, toPage: Int): Int = toPage.compareTo(fromPage)

private fun pageTransition(enabled: Boolean, direction: Int): ContentTransform =
    if (enabled) {
        (slideInHorizontally(tween(220)) { direction * it / 5 } + fadeIn(tween(180))) togetherWith
            (slideOutHorizontally(tween(220)) { -direction * it / 5 } + fadeOut(tween(140)))
    } else {
        EnterTransition.None togetherWith ExitTransition.None
    }

@Composable
private fun Paper(
    page: PageEntity,
    pageNumber: Int,
    pageCount: Int,
    contentReady: Boolean,
    contentRevision: Long,
    isCurrentPage: () -> Boolean,
    strokes: List<StrokeEntity>,
    elements: List<ElementEntity>,
    blocks: List<BlockEntity>,
    selectedStrokeIds: Set<String>,
    selectedElementId: String?,
    smartShapePreviewId: String?,
    ocrSearchHighlight: OcrSearchHighlight?,
    fingerDrawing: Boolean,
    tool: EditorTool,
    penWidth: Float,
    highlighterWidth: Float,
    penColorArgb: Int,
    highlighterColorArgb: Int,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onStrokeFinished: (String, Stroke) -> Unit,
    onEraseFinished: (String, EraserGesture) -> Unit,
    onSelectContent: (String, List<CanvasPoint>) -> Unit,
    onMoveSelection: (String, InkMove) -> Unit,
    onPageTextChanged: (String, String) -> Unit,
    onCommitElementTransform: (ElementTransform) -> Unit,
    onSelectElement: (String) -> Unit,
    assetFile: (String) -> File,
    onPageTextDraftChanged: (String, TextFieldValue) -> Boolean,
    initialPageTextDraft: TextFieldValue?,
    pageTextInputEnabled: Boolean,
    textPlacementEnabled: Boolean,
    textPlacementInputEnabled: Boolean,
    textEditingElement: ElementEntity?,
    initialInlineTextDraft: InlineTextDraft?,
    onTextPlacementDraftChanged: (String, String?, CanvasPoint, String) -> Boolean,
    onTextPlacementFinished: () -> Unit,
    loadPdfPage: suspend (String, Int, Int) -> androidx.compose.ui.graphics.ImageBitmap?,
    initialViewport: PageViewport,
    onCommitInkTransform: (InkSelectionTransform) -> Unit,
    inkCanvases: MutableSet<InkCanvasView>?,
    pdfSelection: PdfTextSelection?,
    pdfRegion: AnnotationRect?,
    pageTextFocusEnabled: Boolean,
    onViewportChanged: (String, PageViewport) -> Unit,
    pdfSearchHighlight: PdfSearchHighlight?,
    inkCache: PageInkCache?,
    loadPdfArea: (suspend (String, PdfRenderArea) -> androidx.compose.ui.graphics.ImageBitmap?)?,
    display: PaperDisplay,
    fitRequest: Int,
) {
    val ratio = page.widthPoints.toFloat() / page.heightPoints
    val pageInk = inkCache ?: remember(page.id) { PageInkCache() }
    val decodedStrokes = remember(pageInk, strokes) { pageInk.decode(strokes) }
    val selected =
        remember(strokes, selectedStrokeIds) {
            strokes.mapIndexedNotNull { index, stroke -> index.takeIf { stroke.id in selectedStrokeIds } }.toSet()
        }
    val activeBrush =
        remember(tool, penWidth, highlighterWidth, penColorArgb, highlighterColorArgb) {
            brushFor(tool, penWidth, highlighterWidth, penColorArgb, highlighterColorArgb)
        }
    val selectedElement = elements.firstOrNull { it.id == selectedElementId }
    val selectedInk =
        remember(decodedStrokes, selected) {
            if (selected.isEmpty()) null else InkSelectionGeometry.of(selected.map(decodedStrokes::get))
        }
    val viewport = remember(page.id) { PageViewportState(initialViewport) }
    var appliedFit by remember(page.id) { mutableIntStateOf(fitRequest) }
    LaunchedEffect(fitRequest) {
        if (fitRequest != appliedFit) {
            appliedFit = fitRequest
            viewport.settle(PageViewport())
        }
    }
    var previewTransform by
        remember(
            selectedElement?.id,
            selectedElement?.x,
            selectedElement?.y,
            selectedElement?.width,
            selectedElement?.height,
            selectedElement?.rotation,
        ) {
            mutableStateOf<ElementTransform?>(null)
        }
    val overlayGestureOwned = remember(page.id) { AtomicBoolean(false) }
    BoxWithConstraints(
        Modifier.fillMaxSize().padding(if (display.effects) 8.dp else 0.dp).clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        if (maxWidth <= 0.dp || maxHeight <= 0.dp) return@BoxWithConstraints
        val availableRatio = maxWidth / maxHeight
        val fill = if (display.effects) 0.97f else 1f
        val paperWidth: androidx.compose.ui.unit.Dp
        val paperHeight: androidx.compose.ui.unit.Dp
        if (availableRatio > ratio) {
            paperHeight = maxHeight * fill
            paperWidth = paperHeight * ratio
        } else {
            paperWidth = maxWidth * fill
            paperHeight = paperWidth / ratio
        }
        val density = LocalDensity.current
        val viewportWidthPx = with(density) { maxWidth.toPx() }
        val viewportHeightPx = with(density) { maxHeight.toPx() }
        val paperWidthPx = with(density) { paperWidth.toPx() }
        val paperHeightPx = with(density) { paperHeight.toPx() }
        LaunchedEffect(viewportWidthPx, viewportHeightPx, paperWidthPx, paperHeightPx) {
            if (viewportWidthPx > 0f && viewportHeightPx > 0f && paperWidthPx > 0f && paperHeightPx > 0f) {
                viewport.settle(updatePageViewport(viewport.live,
                    1f, 0f, 0f, 0f, 0f, viewportWidthPx, viewportHeightPx, paperWidthPx, paperHeightPx))
            }
        }
        LaunchedEffect(page.id, viewport.settled) {
            onViewportChanged(page.id, viewport.settled)
        }
        LaunchedEffect(pdfSearchHighlight, viewportWidthPx, viewportHeightPx, paperWidthPx, paperHeightPx) {
            val first = pdfSearchHighlight?.selection?.bounds?.firstOrNull() ?: return@LaunchedEffect
            if (viewportWidthPx <= 0f || viewportHeightPx <= 0f || paperWidthPx <= 0f || paperHeightPx <= 0f) return@LaunchedEffect
            viewport.settle(revealPagePoint(viewport.live,
                (first.left + first.right) / 2f, (first.top + first.bottom) / 2f,
                viewportWidthPx, viewportHeightPx, paperWidthPx, paperHeightPx))
        }
        val zoomDescription = stringResource(R.string.zoom_level, (viewport.settled.zoom * 100).roundToInt())
        val hostView = LocalView.current
        val nativeReleased = remember(page.id) { AtomicBoolean(false) }
        val inkCanvas = remember(page.id) { AtomicReference<InkCanvasView>() }
        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(page.id, lifecycleOwner, inkCanvases) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) inkCanvas.get()?.flushPendingCommits()
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                inkCanvas.get()?.let { view ->
                    view.flushPendingCommits()
                    inkCanvases?.remove(view)
                }
            }
        }
        val dispatchedEvent = remember(page.id) { AtomicReference<MotionEvent>() }
        val eraserPointerId = remember(page.id) { AtomicInteger(-1) }
        val eraserEpoch = remember(page.id) { AtomicInteger() }
        val selectionBounds = remember(page.id) { AtomicReference<Rect?>(null) }
        val viewportModifier =
            Modifier
                .fillMaxSize()
                .testTag("page-viewport")
                .semantics { stateDescription = zoomDescription }
                .pointerInput(page.id, fingerDrawing, paperWidthPx, paperHeightPx, viewportWidthPx, viewportHeightPx) {
                    if (!fingerDrawing) {
                        detectTapGestures(
                            onDoubleTap = {
                                viewport.settle(fitPageWidth(viewportWidthPx, paperWidthPx))
                            },
                        )
                    }
                }
                .pointerInput(page.id, fingerDrawing, tool, display.swipePages, paperWidthPx, paperHeightPx, viewportWidthPx, viewportHeightPx) {
                    awaitEachGesture {
                        val arbiter = PageGestureArbiter()
                        var startCentroid: Offset? = null
                        var lastCentroid: Offset? = null
                        var initialTouchSpan: Float? = null
                        var pinchOwned = false
                        var stylusOwned = false
                        try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            stylusOwned =
                                stylusOwned || event.changes.any { change ->
                                    (change.pressed || change.previousPressed) &&
                                        (change.type == PointerType.Stylus || change.type == PointerType.Eraser)
                                }
                            val touchChanges = event.changes.filter { it.type == PointerType.Touch }
                            val touches = touchChanges.filter { it.pressed }
                            val requiredTouches = if (fingerDrawing) 2 else 1
                            val endingTouches = touchChanges.filter { it.pressed || it.previousPressed }
                            val newPointerDownAfterOwnership =
                                startCentroid != null && touchChanges.any { it.pressed && !it.previousPressed }
                            if (startCentroid == null && touches.size == requiredTouches) {
                                val centroid =
                                    touches.fold(Offset.Zero) { total, change -> total + change.position } /
                                        touches.size.toFloat()
                                startCentroid = centroid
                                lastCentroid = centroid
                            } else if (startCentroid != null && endingTouches.size == requiredTouches) {
                                lastCentroid =
                                    endingTouches.fold(Offset.Zero) { total, change -> total + change.position } /
                                        endingTouches.size.toFloat()
                            }
                            if (endingTouches.size == 2) {
                                val touchSpan = (endingTouches[0].position - endingTouches[1].position).getDistance()
                                val initialSpan = initialTouchSpan
                                if (initialSpan == null) {
                                    initialTouchSpan = touchSpan
                                } else if (kotlin.math.abs(touchSpan - initialSpan) > viewConfiguration.touchSlop) {
                                    pinchOwned = true
                                }
                            }
                            val overlayOwned = overlayGestureOwned.get() && touches.size < 2
                            val gestureOwned = overlayOwned || (tool == EditorTool.TYPE && touches.isNotEmpty())
                            if (
                                canUpdatePageViewport(
                                    hasStylus = stylusOwned,
                                    overlayOwned = overlayOwned,
                                    touchCount = touches.size,
                                    fingerDrawing = fingerDrawing,
                                )
                            ) {
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                if (
                                    (pinchOwned || viewport.live.zoom > 1f) &&
                                        (zoomChange != 1f || panChange.x != 0f || panChange.y != 0f)
                                ) {
                                    val focus = event.calculateCentroid(useCurrent = false)
                                    val updated =
                                        updatePageViewport(
                                            current = viewport.live,
                                            zoomChange = zoomChange,
                                            gesturePanX = panChange.x,
                                            gesturePanY = panChange.y,
                                            focusFromCenterX = focus.x - viewportWidthPx / 2f,
                                            focusFromCenterY = focus.y - viewportHeightPx / 2f,
                                            viewportWidth = viewportWidthPx,
                                            viewportHeight = viewportHeightPx,
                                            pageWidth = paperWidthPx,
                                            pageHeight = paperHeightPx,
                                        )
                                    viewport.follow(updated)
                                    // Input maps through the drawn page, so draw it here before the next event.
                                    Snapshot.sendApplyNotifications()
                                    inkCanvas.get()?.setLiveViewport(viewport.liveZoomRatio, updated.panX, updated.panY)
                                    event.changes.filter { it.type == PointerType.Touch }.forEach { it.consume() }
                                }
                            }
                            // Pen input maps through the laid-out page, so it must not meet a transformed one.
                            if (stylusOwned || (touches.size < 2 && viewport.liveZoomRatio != 1f)) viewport.settle()
                            val start = startCentroid
                            val end = lastCentroid
                            val finished = event.changes.none { it.pressed }
                            if (finished) awaitPointerEvent(PointerEventPass.Final)
                            val turn =
                                arbiter.onGesture(
                                    pageWidth = paperWidthPx,
                                    horizontal = if (start != null && end != null) end.x - start.x else 0f,
                                    vertical = if (start != null && end != null) end.y - start.y else 0f,
                                    pointerCount = touches.size,
                                    fingerDrawing = fingerDrawing,
                                    zoomed = viewport.live.zoom > 1f,
                                    scaleChanged = pinchOwned,
                                    stylusOwned = stylusOwned,
                                    gestureOwned = gestureOwned,
                                    newPointerDownAfterOwnership = newPointerDownAfterOwnership,
                                    canceled = finished && !nativeReleased.get(),
                                    finished = finished,
                                    currentPage = pageNumber - 1,
                                    pageCount = pageCount,
                                )
                            if (display.swipePages && isCurrentPage()) {
                                when (turn) {
                                    PageTurn.NONE -> Unit
                                    PageTurn.PREVIOUS -> onPreviousPage()
                                    PageTurn.NEXT -> onNextPage()
                                }
                            }
                            if (finished) break
                        }
                        } finally {
                            // Lay the page out at its final size once the fingers lift or the gesture is cancelled.
                            viewport.settle()
                        }
                    }
                }
                .motionEventSpy { event ->
                    dispatchedEvent.set(event)
                    val pointerIndex = event.actionIndex
                    val eraserAction = isStylusEraser(event, pointerIndex)
                    if (event.actionMasked == MotionEvent.ACTION_DOWN && !eraserAction) {
                        eraserEpoch.incrementAndGet()
                        eraserPointerId.set(-1)
                    }
                    if (
                        (event.actionMasked == MotionEvent.ACTION_DOWN ||
                            event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) &&
                        eraserAction
                    ) {
                        val location = IntArray(2)
                        hostView.getLocationOnScreen(location)
                        val point =
                            Offset(
                                event.getRawX(pointerIndex) - location[0],
                                event.getRawY(pointerIndex) - location[1],
                        )
                        if (selectionBounds.get()?.contains(point) == true) {
                            eraserEpoch.incrementAndGet()
                            eraserPointerId.set(event.getPointerId(pointerIndex))
                        }
                    }
                    val activeEraserPointer = eraserPointerId.get()
                    val activeEraserEpoch = eraserEpoch.get()
                    if (activeEraserPointer >= 0) {
                        inkCanvas.get()?.dispatchScreenMotionEvent(event)
                    }
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> nativeReleased.set(false)
                        MotionEvent.ACTION_UP -> nativeReleased.set(true)
                    }
                    if (
                        activeEraserPointer >= 0 &&
                        (event.actionMasked == MotionEvent.ACTION_CANCEL ||
                            ((event.actionMasked == MotionEvent.ACTION_UP ||
                                event.actionMasked == MotionEvent.ACTION_POINTER_UP) &&
                                event.getPointerId(pointerIndex) == activeEraserPointer))
                    ) {
                        hostView.post {
                            if (eraserEpoch.get() == activeEraserEpoch) {
                                eraserPointerId.compareAndSet(activeEraserPointer, -1)
                            }
                        }
                    }
                }
        Box(viewportModifier, contentAlignment = Alignment.Center) {
            Surface(
                color = Color(0xFFFFFEFA),
                shape = RoundedCornerShape(if (display.effects) 3.dp else 0.dp),
                shadowElevation = if (display.effects) 4.dp else 0.dp,
                modifier =
                    Modifier
                        .testTag("page-paper")
                        // Reading the zoom while measuring lets Compose lay the page out before the next event.
                        .layout { measurable, _ ->
                            val zoom = viewport.settled.zoom
                            val paper = measurable.measure(
                                Constraints.fixed((paperWidth * zoom).roundToPx(), (paperHeight * zoom).roundToPx()),
                            )
                            layout(paper.width, paper.height) { paper.place(0, 0) }
                        }
                        .offset {
                            IntOffset(viewport.settled.panX.roundToInt(), viewport.settled.panY.roundToInt())
                        }
                        .graphicsLayer {
                            val moving = viewport.live
                            val resting = viewport.settled
                            scaleX = moving.zoom / resting.zoom
                            scaleY = scaleX
                            translationX = moving.panX - resting.panX
                            translationY = moving.panY - resting.panY
                        },
            ) {
                BoxWithConstraints {
                val scaleX = maxWidth.value / page.widthPoints
                val scaleY = maxHeight.value / page.heightPoints
                val isPdfPage = page.pdfSourceId != null && page.pdfPageIndex != null
                val pdfWidth = paperWidthPx.roundToInt().coerceIn(1, 4_096)
                val pdfHeight = paperHeightPx.roundToInt().coerceIn(1, 4_096)
                var pdfRenderAttempt by remember(page.id) { mutableStateOf(0) }
                val pdfRender =
                    if (isPdfPage) {
                        val result by
                            produceState<Result<androidx.compose.ui.graphics.ImageBitmap>?>(
                                null,
                                page.id,
                                pdfWidth,
                                pdfHeight,
                                pdfRenderAttempt,
                            ) {
                                if (value?.isSuccess == true) delay(150) else value = null
                                value =
                                    runCatching {
                                        requireNotNull(loadPdfPage(page.id, pdfWidth, pdfHeight))
                                    }.onFailure { if (it is CancellationException) throw it }
                            }
                        result
                    } else {
                        null
                    }
                if (display.guides) PaperPattern(page.paper, Modifier.fillMaxSize())
                if (display.effects && !isPdfPage) {
                    Box(Modifier.fillMaxSize().drawWithCache {
                        val shade = ComposeBrush.horizontalGradient(
                            0f to Color(0x24745C43), 0.28f to Color(0x0C745C43), 1f to Color.Transparent,
                            endX = size.width * 0.045f,
                        )
                        onDrawBehind { drawRect(shade) }
                    })
                }
                pdfRender?.getOrNull()?.let { image ->
                    Image(
                        bitmap = image,
                        contentDescription = stringResource(R.string.imported_pdf_page, page.pageIndex + 1),
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize().testTag("pdf-rendered-page"),
                    )
                    if (loadPdfArea != null) {
                        SharpPdfOverlay(
                            page.id, viewport.settled, viewportWidthPx, viewportHeightPx, paperWidthPx, paperHeightPx,
                            loadPdfArea,
                        )
                    }
                }
                if (contentReady) PageTextLayer(
                    page = page,
                    blocks = blocks,
                    contentRevision = contentRevision,
                    active = tool == EditorTool.TYPE && pageTextFocusEnabled && isCurrentPage(),
                    scaleX = scaleX,
                    scaleY = scaleY,
                    onTextChanged = onPageTextChanged,
                    onDraftChanged = onPageTextDraftChanged,
                    initialDraft = initialPageTextDraft,
                    inputEnabled = pageTextInputEnabled && isCurrentPage(),
                )
                if ((pdfSelection != null || pdfRegion != null) && selectedStrokeIds.isEmpty() &&
                    selectedElement == null && isCurrentPage()
                ) {
                    PdfSelectionPreview(pdfSelection, pdfRegion, Modifier.fillMaxSize())
                }
                if (pdfSearchHighlight != null && isCurrentPage()) {
                    PdfSelectionPreview(pdfSearchHighlight.selection, null, Modifier.fillMaxSize().testTag("pdf-search-highlight"))
                }
                ElementLayer(
                    page,
                    elements,
                    selectedElementId,
                    smartShapePreviewId,
                    ocrSearchHighlight,
                    previewTransform,
                    assetFile,
                    onSelectElement,
                    textEditingElement?.id,
                )
                AndroidView(
                    factory = { context ->
                        InkCanvasView(context).also { view ->
                            inkCanvas.set(view)
                            inkCanvases?.add(view)
                        }
                    },
                    update = { view ->
                        view.isEnabled = contentReady && pageTextInputEnabled && isCurrentPage()
                        view.setPageSize(page.widthPoints, page.heightPoints)
                        view.setVisibleViewport(
                            viewportWidthPx.roundToInt(), viewportHeightPx.roundToInt(),
                            viewport.settled.panX, viewport.settled.panY,
                        )
                        view.fingerDrawing = fingerDrawing
                        view.tool = tool
                        view.brush = activeBrush
                        view.listener =
                            object : InkCanvasView.Listener {
                                override fun onStrokeFinished(stroke: Stroke) {
                                    onStrokeFinished(page.id, stroke)
                                }

                                override fun onStrokeCanceled(pointerId: Int) = Unit

                                override fun onEraseFinished(points: List<CanvasPoint>, radius: Float) {
                                    onEraseFinished(page.id, EraserGesture(points, radius))
                                }

                                override fun onLassoFinished(points: List<CanvasPoint>) {
                                    onSelectContent(page.id, points)
                                }
                            }
                        if (contentReady) view.setStrokes(decodedStrokes, selected, contentRevision)
                    },
                    modifier = Modifier.fillMaxSize().zIndex(2f).inkPointerInput(inkCanvas, dispatchedEvent),
                )
                InlineTextPlacementLayer(
                    page = page,
                    enabled = textPlacementEnabled && initialInlineTextDraft?.pageId == page.id,
                    inputEnabled = contentReady && textPlacementInputEnabled && isCurrentPage(),
                    editingElement = textEditingElement,
                    initialDraft = initialInlineTextDraft,
                    scaleX = scaleX,
                    scaleY = scaleY,
                    onDraftChanged = onTextPlacementDraftChanged,
                    onFinished = onTextPlacementFinished,
                )
                val selectionEnabled = contentReady && pageTextInputEnabled && isCurrentPage()
                if (selectionEnabled && !textPlacementEnabled && tool == EditorTool.LASSO && selectedElement != null) {
                    ElementSelectionOverlay(
                        page = page,
                        element = selectedElement,
                        scaleX = scaleX,
                        scaleY = scaleY,
                        onPreview = { previewTransform = it },
                        onCommit = onCommitElementTransform,
                        onGestureOwnershipChange = overlayGestureOwned::set,
                        eraserPointerId = eraserPointerId,
                        onBoundsChanged = selectionBounds::set,
                    )
                } else if (selectionEnabled && tool == EditorTool.LASSO && selectedInk != null) {
                    val selectedInkBounds = selectedInk.bounds
                    val margin = selectedInk.margin
                    val savingTransform = remember(selectedInk) { mutableStateOf(false) }
                    DisposableEffect(selectedInk) {
                        onDispose { if (savingTransform.value) inkCanvas.get()?.previewSelection(null) }
                    }
                    if (savingTransform.value) {
                        LaunchedEffect(selectedInk) {
                            delay(SAVE_PREVIEW_TIMEOUT_MS)
                            inkCanvas.get()?.previewSelection(null)
                            savingTransform.value = false
                        }
                    }
                    InkSelectionOverlay(
                        bounds = selectedInkBounds,
                        scaleX = scaleX,
                        scaleY = scaleY,
                        onPreview = { transform ->
                            inkCanvas.get()?.previewSelection(
                                transform?.let {
                                    selectedInk.place(it, page.widthPoints.toFloat(), page.heightPoints.toFloat())
                                },
                            )
                        },
                        onCommit = { transform ->
                            // Keep showing the result until the saved page replaces the selected ink.
                            selectedInk.place(transform, page.widthPoints.toFloat(), page.heightPoints.toFloat())?.let {
                                inkCanvas.get()?.previewSelection(it)
                                savingTransform.value = true
                            }
                            onCommitInkTransform(transform)
                        },
                        onMove = { move -> onMoveSelection(page.id, move) },
                        onMovePreview = { delta -> inkCanvas.get()?.previewMove(delta) },
                        moveLimits = Rect(
                            minOf(0f, -selectedInkBounds.left - margin),
                            minOf(0f, -selectedInkBounds.top - margin),
                            maxOf(0f, page.widthPoints - selectedInkBounds.right + margin),
                            maxOf(0f, page.heightPoints - selectedInkBounds.bottom + margin),
                        ),
                        onGestureOwnershipChange = overlayGestureOwned::set,
                        eraserPointerId = eraserPointerId,
                        onBoundsChanged = selectionBounds::set,
                    )
                }
                when {
                    isPdfPage && pdfRender == null ->
                        Text(
                            text = stringResource(R.string.pdf_render_loading),
                            color = Color(0xFF202124),
                            modifier = Modifier.align(Alignment.Center).zIndex(6f).testTag("pdf-render-loading"),
                        )
                    pdfRender?.isFailure == true ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.align(Alignment.Center).zIndex(6f).testTag("pdf-render-error"),
                        ) {
                            Text(stringResource(R.string.pdf_render_error), color = Color(0xFF202124))
                            TextButton(
                                onClick = { pdfRenderAttempt++ },
                                modifier = Modifier.testTag("pdf-render-retry"),
                            ) {
                                Text(stringResource(R.string.retry))
                            }
                        }
                }
                if (display.numbers && !isPdfPage) {
                    Text(
                        text = stringResource(R.string.page_number, pageNumber),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF7A7770),
                        modifier = Modifier.align(Alignment.BottomCenter).padding(10.dp).zIndex(5f)
                            .testTag("paper-page-number"),
                    )
                }
            }
        }
    }
}

}

@Composable
private fun InlineTextPlacementLayer(
    page: PageEntity,
    enabled: Boolean,
    inputEnabled: Boolean,
    editingElement: ElementEntity?,
    initialDraft: InlineTextDraft?,
    scaleX: Float,
    scaleY: Float,
    onDraftChanged: (String, String?, CanvasPoint, String) -> Boolean,
    onFinished: () -> Unit,
) {
    if (!enabled) return
    var origin by
        remember(page.id, enabled, editingElement?.id, initialDraft?.origin) {
            mutableStateOf(initialDraft?.origin ?: editingElement?.let { CanvasPoint(it.x, it.y) })
        }
    var draft by
        remember(page.id, origin, editingElement?.id) {
            val text = initialDraft?.text ?: editingElement?.text.orEmpty()
            mutableStateOf(TextFieldValue(text, TextRange(text.length)))
        }
    var focusedOnce by remember(page.id, origin) { mutableStateOf(false) }
    var validationError by remember(page.id, editingElement?.id) { mutableStateOf<Int?>(null) }
    val focusRequester = remember(page.id, origin) { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val placementDescription = stringResource(R.string.place_text)
    val currentDraftChanged = rememberUpdatedState(onDraftChanged)
    val point = origin

    Box(Modifier.fillMaxSize().zIndex(4f)) {
        if (point == null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag("inline-text-placement")
                    .pointerInput(page.id) {
                        detectTapGestures { offset ->
                            val selected =
                                CanvasPoint(
                                    offset.x / size.width * page.widthPoints,
                                    offset.y / size.height * page.heightPoints,
                                )
                            if (currentDraftChanged.value(page.id, null, selected, "")) origin = selected
                        }
                    }
                    .semantics {
                        contentDescription = placementDescription
                        onClick {
                            val selected = CanvasPoint(page.widthPoints / 2f, page.heightPoints / 3f)
                            onDraftChanged(page.id, null, selected, "").also { accepted ->
                                if (accepted) origin = selected
                            }
                        }
                    },
            )
            return@Box
        }
        val textTransform: (String) -> ElementTransform? = { text ->
            if (editingElement == null) {
                initialTextElementTransform(
                    page.widthPoints.toFloat(),
                    page.heightPoints.toFloat(),
                    point,
                    text,
                )
            } else {
                resizedTextElementTransform(
                    editingElement.transform(),
                    page.widthPoints.toFloat(),
                    page.heightPoints.toFloat(),
                    text,
                )
            }
        }
        val transform =
            if (editingElement != null && draft.text.isEmpty()) {
                editingElement.transform()
            } else {
                textTransform(draft.text) ?: editingElement?.transform() ?: return@Box
            }
        val finish = {
            if (inputEnabled) onFinished()
        }
        val textStyle = pageTextStyle(scaleY)
        LaunchedEffect(point, inputEnabled) {
            if (inputEnabled) {
                focusRequester.requestFocus()
                keyboard?.show()
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(page.id, point, inputEnabled) { detectTapGestures { finish() } },
        )
        BasicTextField(
            value = draft,
            onValueChange = { value ->
                if (value.text == draft.text) {
                    draft = value
                } else {
                    val error =
                        when {
                            value.text.length > TEXT_ELEMENT_MAX_LENGTH -> R.string.inline_text_too_long
                            editingElement != null && value.text.isEmpty() -> null
                            textTransform(value.text) == null -> R.string.inline_text_does_not_fit
                            else -> null
                        }
                    if (error != null) {
                        validationError = error
                    } else if (onDraftChanged(page.id, editingElement?.id, point, value.text)) {
                        draft = value
                        validationError = null
                    }
                }
            },
            enabled = inputEnabled,
            textStyle = textStyle,
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { finish() }),
            modifier =
                Modifier
                    .offset((transform.x * scaleX).dp, (transform.y * scaleY).dp)
                    .width((transform.width * scaleX).dp)
                    .height((transform.height * scaleY).dp)
                    .rotate(transform.rotation)
                    .zIndex(1f)
                    .focusRequester(focusRequester)
                    .onFocusChanged { state ->
                        if (state.isFocused) {
                            focusedOnce = true
                        } else if (focusedOnce) {
                            finish()
                        }
                    }
                    .testTag("inline-text-editor"),
            decorationBox = { field ->
                Box {
                    if (draft.text.isEmpty()) {
                        Text(
                            text = stringResource(R.string.inline_text_hint),
                            color = Color(0xFF8A8780),
                            style = textStyle,
                        )
                    }
                    field()
                }
            },
        )
        validationError?.let { message ->
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                shape = RoundedCornerShape(4.dp),
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(12.dp)
                        .zIndex(2f),
            ) {
                Text(
                    stringResource(message),
                    modifier =
                        Modifier
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("inline-text-error"),
                )
            }
        }
    }
}

internal class PageTextSync(private var storedText: String) {
    private var submittedText: String? = null

    fun refresh(text: String, draft: TextFieldValue): TextFieldValue? {
        val clean = submittedText == null && draft.text == storedText
        storedText = text
        if (text == submittedText) submittedText = null
        if (!clean || text == draft.text) return null
        return TextFieldValue(
            text = text,
            selection = TextRange(
                draft.selection.start.coerceAtMost(text.length),
                draft.selection.end.coerceAtMost(text.length),
            ),
        )
    }

    fun saveIfChanged(text: String, save: (String) -> Unit) {
        // A deletion can match the last Room snapshot while an older edit is still being written.
        if (text == storedText && (submittedText == null || text == submittedText)) return
        submittedText = text
        save(text)
    }
}

@Composable
private fun PageTextLayer(
    page: PageEntity,
    blocks: List<BlockEntity>,
    contentRevision: Long,
    active: Boolean,
    scaleX: Float,
    scaleY: Float,
    onTextChanged: (String, String) -> Unit,
    onDraftChanged: (String, TextFieldValue) -> Boolean,
    initialDraft: TextFieldValue?,
    inputEnabled: Boolean,
) {
    val storedText = blocks.singleOrNull()?.text.orEmpty()
    var draft by remember(page.id) { mutableStateOf(initialDraft ?: TextFieldValue(storedText)) }
    val sync = remember(page.id) { PageTextSync(storedText) }
    var pageFull by remember(page.id) { mutableStateOf(false) }
    val focusRequester = remember(page.id) { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var ownsFocus by remember(page.id) { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestCallback by rememberUpdatedState(onTextChanged)
    fun saveDraft() = sync.saveIfChanged(draft.text) { latestCallback(page.id, it) }
    val description = stringResource(R.string.page_text_description, page.pageIndex + 1)
    val modifier =
        Modifier
            .fillMaxSize()
            .padding(
                start = (PAGE_TEXT_MARGIN * scaleX).dp,
                top = (PAGE_TEXT_TOP * scaleY).dp,
                end = (PAGE_TEXT_MARGIN * scaleX).dp,
                bottom = (PAGE_TEXT_BOTTOM * scaleY).dp,
            )
            .testTag("page-text")
            .semantics { contentDescription = description }
    val textStyle = pageTextStyle(scaleY, 26f)

    // Room can skip the intermediate text when an edit and its reversal commit together.
    LaunchedEffect(storedText, contentRevision) {
        sync.refresh(storedText, draft)?.let { updatedDraft ->
            // Edit locks must not reject a committed update to a locally clean field.
            onDraftChanged(page.id, updatedDraft)
            draft = updatedDraft
        }
    }
    LaunchedEffect(draft.text, draft.composition, draft.selection, active, inputEnabled) {
        delay(450)
        val completed =
            if (active && inputEnabled && draft.composition == null &&
                draft.selection.collapsed && draft.selection.end == draft.text.length) {
                completeTrailingMath(draft.text)
            } else {
                draft.text
            }
        if (completed != draft.text) {
            pageFull = !pageTextFits(completed, page.widthPoints, page.heightPoints)
            if (!pageFull) {
                val updated = TextFieldValue(completed, selection = TextRange(completed.length))
                if (onDraftChanged(page.id, updated)) {
                    draft = updated
                    return@LaunchedEffect
                }
            }
        }
        saveDraft()
    }
    LaunchedEffect(active, inputEnabled, page.id) {
        if (active && inputEnabled) {
            focusRequester.requestFocus()
            keyboard?.show()
        } else {
            saveDraft()
            if (ownsFocus) focusManager.clearFocus()
        }
    }
    DisposableEffect(page.id, lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) saveDraft()
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            saveDraft()
        }
    }

    if (active) {
        BasicTextField(
            value = draft,
            onValueChange = { value ->
                val fits =
                    value.text.length <= PAGE_TEXT_MAX_LENGTH &&
                        pageTextFits(value.text, page.widthPoints, page.heightPoints)
                pageFull = !fits
                if ((fits || value.text.length < draft.text.length) && onDraftChanged(page.id, value)) {
                    draft = value
                }
            },
            enabled = inputEnabled,
            textStyle = textStyle,
            cursorBrush = SolidColor(Color(0xFF3156D9)),
            modifier = modifier.focusRequester(focusRequester).onFocusChanged { ownsFocus = it.isFocused },
            decorationBox = { field ->
                Box {
                    if (draft.text.isEmpty()) {
                        Text(
                            text = stringResource(R.string.page_text_hint),
                            style = textStyle,
                            color = Color(0xFF8A8780),
                        )
                    }
                    if (pageFull) {
                        Text(
                            text = stringResource(R.string.page_text_full),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.align(Alignment.BottomEnd),
                        )
                    }
                    field()
                }
            },
        )
    } else if (draft.text.isNotEmpty()) {
        Text(text = draft.text, style = textStyle, modifier = modifier)
    }
}

@Composable
private fun ElementLayer(
    page: PageEntity,
    elements: List<ElementEntity>,
    selectedElementId: String?,
    smartShapePreviewId: String?,
    ocrSearchHighlight: OcrSearchHighlight?,
    previewTransform: ElementTransform?,
    assetFile: (String) -> File,
    onSelectElement: (String) -> Unit,
    editingElementId: String?,
) {
    val selectElement = stringResource(R.string.select_element)
    BoxWithConstraints(Modifier.fillMaxSize().zIndex(1f)) {
        val scaleX = maxWidth.value / page.widthPoints
        val scaleY = maxHeight.value / page.heightPoints
        val textStyle = pageTextStyle(scaleY)
        elements.filterNot { it.id == editingElementId }.forEach { element ->
            key(element.id) {
                val transform =
                    previewTransform?.takeIf { element.id == selectedElementId }
                        ?: element.transform()
                val modifier =
                    Modifier
                        .offset((transform.x * scaleX).dp, (transform.y * scaleY).dp)
                        .width((transform.width * scaleX).dp)
                        .height((transform.height * scaleY).dp)
                        .testTag("element-${element.id}")
                        .semantics {
                            customActions =
                                listOf(
                                    androidx.compose.ui.semantics.CustomAccessibilityAction(
                                        selectElement,
                                    ) {
                                        onSelectElement(element.id)
                                        true
                                    },
                                )
                        }
                        .then(
                            if (element.id == smartShapePreviewId) {
                                Modifier.border(
                                    2.dp,
                                    MaterialTheme.colorScheme.primary,
                                    RoundedCornerShape(4.dp),
                                )
                            } else {
                                Modifier
                            },
                        )
                        .rotate(transform.rotation)
                when (runCatching { ElementKind.valueOf(element.kind) }.getOrNull()) {
                    ElementKind.TEXT ->
                        Text(
                            text = element.text.orEmpty(),
                            color = Color(0xFF202124),
                            style = textStyle,
                            modifier = modifier,
                        )
                    ElementKind.MATH -> Surface(
                        color = Color(0xE6FFFEFA),
                        shape = RoundedCornerShape(4.dp),
                        modifier = modifier,
                    ) {
                        Text(
                            text = element.resultText ?: element.text.orEmpty(),
                            color = Color(0xFF202124),
                            style = textStyle,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                    ElementKind.IMAGE -> element.assetId?.let { id ->
                        val highlightedRegions =
                            remember(element.ocrRegions, ocrSearchHighlight) {
                                if (ocrSearchHighlight?.elementId == element.id) {
                                    matchingImageOcrRegions(element.ocrRegions, ocrSearchHighlight.query)
                                } else {
                                    emptyList()
                                }
                            }
                        StoredImage(assetFile(id), modifier, highlightedRegions, element.id)
                    }
                    ElementKind.SHAPE -> CleanShape(element, modifier, transform.width)
                    ElementKind.HIGHLIGHT, ElementKind.UNDERLINE, ElementKind.STRIKEOUT -> PdfMarkupElement(element, modifier)
                    null -> Unit
                }
            }
        }
    }
}

@Composable
private fun pageTextStyle(scaleY: Float, lineHeight: Float = 24f): TextStyle {
    val density = LocalDensity.current
    return MaterialTheme.typography.bodyLarge.copy(
        color = Color(0xFF202124),
        fontFamily = FontFamily.Default,
        fontSize = with(density) { (18f * scaleY).dp.toSp() },
        lineHeight = with(density) { (lineHeight * scaleY).dp.toSp() },
        letterSpacing = 0.sp,
    )
}

@Composable
internal fun CleanShape(element: ElementEntity, modifier: Modifier, displayedWidth: Float = element.width) {
    val kind = element.shapeKind?.let { runCatching { ShapeKind.valueOf(it) }.getOrNull() } ?: return
    Canvas(modifier) {
        val color = Color(element.colorArgb ?: 0xFF202124.toInt())
        val pageScale = size.width / displayedWidth
        val stroke = DrawStroke(width = (element.strokeWidth ?: 3f) * pageScale)
        when (kind) {
            ShapeKind.LINE,
            ShapeKind.ARROW,
            -> {
                val start = androidx.compose.ui.geometry.Offset(0f, size.height / 2f)
                val end = androidx.compose.ui.geometry.Offset(size.width, size.height / 2f)
                val path = Path().apply { moveTo(start.x, start.y); lineTo(end.x, end.y) }
                if (kind == ShapeKind.ARROW) {
                    val head = minOf(18f * pageScale, size.width / 3f)
                    path.moveTo(end.x - head, end.y - head * 0.55f)
                    path.lineTo(end.x, end.y)
                    path.lineTo(end.x - head, end.y + head * 0.55f)
                }
                drawPath(path, color, style = stroke)
            }
            ShapeKind.ELLIPSE -> drawOval(color, style = stroke)
            ShapeKind.RECTANGLE -> drawRect(color, style = stroke)
            ShapeKind.TRIANGLE -> {
                val path =
                    Path().apply {
                        moveTo(size.width / 2f, 0f)
                        lineTo(size.width, size.height)
                        lineTo(0f, size.height)
                        close()
                    }
                drawPath(path, color, style = stroke)
            }
        }
    }
}

@Composable
private fun StoredImage(
    file: File,
    modifier: Modifier,
    highlightedRegions: List<ImageOcrRegion>,
    elementId: String,
) {
    val bitmapResult by
        produceState<Result<androidx.compose.ui.graphics.ImageBitmap>?>(
            null,
            file.path,
            file.lastModified(),
        ) {
            value =
                runCatching {
                    withContext(Dispatchers.IO) { decodePreview(file).asImageBitmap() }
                }.onFailure { if (it is CancellationException) throw it }
        }
    val image = bitmapResult?.getOrNull()
    if (image != null) {
        Box(modifier.clip(RoundedCornerShape(4.dp))) {
            Image(
                bitmap = image,
                contentDescription = stringResource(R.string.inserted_image),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            if (highlightedRegions.isNotEmpty()) {
                val color = MaterialTheme.colorScheme.primary
                Canvas(Modifier.fillMaxSize().testTag("ocr-highlight-$elementId")) {
                    highlightedRegions.forEach { region ->
                        val rect =
                            fittedImageRegionRect(
                                region,
                                size.width,
                                size.height,
                                image.width.toFloat(),
                                image.height.toFloat(),
                            )
                        drawRect(
                            color = color.copy(alpha = 0.24f),
                            topLeft = rect.topLeft,
                            size = rect.size,
                        )
                        drawRect(
                            color = color,
                            topLeft = rect.topLeft,
                            size = rect.size,
                            style = DrawStroke(2.dp.toPx()),
                        )
                    }
                }
            }
        }
    } else if (bitmapResult?.isFailure == true) {
        Text(
            text = stringResource(R.string.image_render_error),
            color = Color(0xFF202124),
            modifier = modifier.testTag("image-render-error"),
        )
    }
}

internal fun fittedImageRegionRect(
    region: ImageOcrRegion,
    containerWidth: Float,
    containerHeight: Float,
    imageWidth: Float,
    imageHeight: Float,
): Rect {
    require(containerWidth > 0f && containerHeight > 0f && imageWidth > 0f && imageHeight > 0f)
    val scale = minOf(containerWidth / imageWidth, containerHeight / imageHeight)
    val fittedWidth = imageWidth * scale
    val fittedHeight = imageHeight * scale
    val offsetX = (containerWidth - fittedWidth) / 2f
    val offsetY = (containerHeight - fittedHeight) / 2f
    return Rect(
        left = offsetX + region.left * fittedWidth,
        top = offsetY + region.top * fittedHeight,
        right = offsetX + region.right * fittedWidth,
        bottom = offsetY + region.bottom * fittedHeight,
    )
}

private fun decodePreview(file: File): android.graphics.Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (bounds.outWidth / sample > 2_048 || bounds.outHeight / sample > 2_048) sample *= 2
    return decodeOrientedImage(file, sample)
}

private fun brushFor(
    tool: EditorTool,
    penWidth: Float,
    highlighterWidth: Float,
    penColorArgb: Int,
    highlighterColorArgb: Int,
) =
    when (tool) {
        EditorTool.TYPE,
        EditorTool.PEN -> InkCodec.createBrush(BrushKind.RESPONSIVE_PEN, penColorArgb, penWidth)
        EditorTool.PENCIL ->
            InkCodec.createBrush(BrushKind.PENCIL, penColorArgb, penWidth * 0.55f)
        EditorTool.HIGHLIGHTER ->
            InkCodec.createBrush(BrushKind.HIGHLIGHTER, highlighterColorArgb, highlighterWidth)
        EditorTool.ERASER,
        EditorTool.LASSO,
        -> InkCodec.createBrush(BrushKind.RESPONSIVE_PEN, penColorArgb, penWidth)
    }

@Composable
private fun PaperPattern(value: String, modifier: Modifier) {
    val template = runCatching { PaperTemplate.valueOf(value) }.getOrDefault(PaperTemplate.BLANK)
    Canvas(modifier) {
        val lineColor = Color(0xFFD5D7DC)
        val spacing = 28.dp.toPx()
        when (template) {
            PaperTemplate.BLANK -> Unit
            PaperTemplate.RULED -> {
                var y = spacing
                while (y < size.height) {
                    drawLine(lineColor, start = androidx.compose.ui.geometry.Offset(0f, y), end = androidx.compose.ui.geometry.Offset(size.width, y))
                    y += spacing
                }
            }
            PaperTemplate.GRID -> {
                var x = spacing
                while (x < size.width) {
                    drawLine(lineColor, start = androidx.compose.ui.geometry.Offset(x, 0f), end = androidx.compose.ui.geometry.Offset(x, size.height))
                    x += spacing
                }
                var y = spacing
                while (y < size.height) {
                    drawLine(lineColor, start = androidx.compose.ui.geometry.Offset(0f, y), end = androidx.compose.ui.geometry.Offset(size.width, y))
                    y += spacing
                }
            }
            PaperTemplate.DOT -> {
                var y = spacing
                while (y < size.height) {
                    var x = spacing
                    while (x < size.width) {
                        drawCircle(lineColor, radius = 1.3.dp.toPx(), center = androidx.compose.ui.geometry.Offset(x, y))
                        x += spacing
                    }
                    y += spacing
                }
            }
        }
    }
}
