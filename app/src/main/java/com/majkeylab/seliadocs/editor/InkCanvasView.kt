package com.majkeylab.seliadocs.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.GestureDetector
import android.view.View
import android.widget.FrameLayout
import androidx.core.graphics.withScale
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.strokes.Stroke
import androidx.input.motionprediction.MotionEventPredictor
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class EditorTool { TYPE, PEN, PENCIL, HIGHLIGHTER, ERASER, LASSO }

internal enum class EraserMode { SEGMENT, STROKE }

internal const val MAX_ERASER_RADIUS = 16f
private const val ERASER_RADIUS_DP = 6f

private enum class GestureKind { ERASE, LASSO }

private sealed interface PendingEdit {
    class Ink(val id: InProgressStrokeId, val input: InkInputCapture) : PendingEdit {
        var finished = false
        var stroke: Stroke? = null
    }
    class Gesture(val kind: GestureKind, val points: List<CanvasPoint>, val radius: Float = 0f) : PendingEdit
}

private data class ActiveStroke(val edit: PendingEdit.Ink, val toolType: Int) {
    val id get() = edit.id
}

// shortcut: forward jumps >= 2^62 are ambiguous; add an epoch if arbitrary clock jumps need support.
internal fun isSameOrNewerInkRevision(candidate: Long, previous: Long): Boolean =
    ((candidate - previous) and Long.MAX_VALUE) <= Long.MAX_VALUE / 2

internal fun isStylusEraser(event: MotionEvent, pointerIndex: Int): Boolean {
    val inputTool = event.getToolType(pointerIndex)
    return inputTool == MotionEvent.TOOL_TYPE_ERASER ||
        (inputTool == MotionEvent.TOOL_TYPE_STYLUS &&
            event.buttonState and
            (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY) != 0)
}

internal class InkCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr), InProgressStrokesFinishedListener {
    internal interface Listener {
        fun onStrokeFinished(stroke: Stroke)

        fun onStrokeCanceled(pointerId: Int)

        fun onEraseFinished(points: List<CanvasPoint>, radius: Float) = Unit

        fun onLassoFinished(points: List<CanvasPoint>) = Unit
    }

    private val finishedView = FinishedInkView(context)
    private val movingInk = finishedView.movingInk
    private var inProgressView = InProgressStrokesView(context)
    // Only the API 33+ backend replaces its render thread with each viewport.
    private val replaceAuthoringOnSurfaceChanges = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    private var replaceOnAttach = false
    private var viewportResizePending = false
    private val gestureOverlay = GestureOverlayView(context)
    private val predictor = MotionEventPredictor.newInstance(this)
    private val activeStrokes = mutableMapOf<Int, ActiveStroke>()
    private val pendingEdits = ArrayDeque<PendingEdit>()
    private var pendingCommit: CompletableDeferred<Unit>? = null
    private val gesturePoints = mutableListOf<CanvasPoint>()
    private val identity = Matrix()
    private val viewportInputTransform = Matrix()
    private val liveBounds = Rect()
    private val visibleArea = RectF()
    // Input arrives in screen pixels from this view's corner. Counting a running zoom as part of the size keeps
    // a pen that lands during a pinch correct before and after the next layout.
    private var inputScale = 1f
    private val inputWidth: Float
        get() = width.coerceAtLeast(1) * inputScale
    private val inputHeight: Float
        get() = height.coerceAtLeast(1) * inputScale
    private var viewportWidth = 0
    private var viewportHeight = 0
    private var viewportPanX = 0f
    private var viewportPanY = 0f
    private val touchListener = OnTouchListener { _, event -> handleMotionEvent(event) }
    private var gesturePointerId: Int? = null
    private var gestureKind: GestureKind? = null
    private var gestureRadius = 0f
    private var gestureToolType: Int? = null
    private var pageWidth = 595f
    private var pageHeight = 842f

    var listener: Listener? = null
    // This view owns finger streams for page swipes; taps use the same page transform as stylus selection.
    private val readingTapDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapUp(event: MotionEvent): Boolean {
            if (!isEnabled || fingerDrawing || tool != EditorTool.LASSO || hasActiveInteraction() ||
                event.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER || event.flags and MotionEvent.FLAG_CANCELED != 0
            ) return false
            pendingEdits.addLast(PendingEdit.Gesture(GestureKind.LASSO, listOf(pagePoint(event, event.getPointerId(0)))))
            drainPendingEdits()
            return true
        }
    })
    var fingerDrawing: Boolean = false
    var tool: EditorTool = EditorTool.PEN
    var brush = InkCodec.createBrush(BrushKind.RESPONSIVE_PEN, 0xFF202124.toInt(), 4f)
    internal val hoverPreviewVisible: Boolean
        get() = gestureOverlay.hoverVisible

    init {
        addView(finishedView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(inProgressView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(movingInk, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(gestureOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (replaceOnAttach) {
            replaceInProgressView()
            replaceOnAttach = false
        }
        inProgressView.addFinishedStrokesListener(this)
        inProgressView.eagerInit()
        setOnTouchListener(touchListener)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (!isAttachedToWindow) return
        if (visibility != VISIBLE && inProgressView.width > 0) {
            if (replaceAuthoringOnSurfaceChanges) replaceInProgressView() else flushPendingCommits()
        } else if (visibility == VISIBLE) inProgressView.eagerInit()
    }

    private fun replaceInProgressView() {
        // Ink alpha07 can run an old viewport callback against a new viewport's render thread.
        // Keep each authoring instance tied to one buffer size/window lifetime.
        flushPendingCommits()
        inProgressView.clearFinishedStrokesListeners()
        inProgressView.cancelUnfinishedStrokes()
        removeView(inProgressView)
        inProgressView = InProgressStrokesView(context)
        inProgressView.addFinishedStrokesListener(this)
        addView(inProgressView, 1, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        if (isAttachedToWindow && windowVisibility == VISIBLE) inProgressView.eagerInit()
    }

    fun setStrokes(strokes: List<Stroke>, selected: Set<Int> = emptySet(), contentRevision: Long = 0L) {
        finishedView.setStrokes(strokes, selected, contentRevision)
    }

    fun previewMove(delta: CanvasPoint?) = previewSelection(delta?.let { InkSelectionPlacement(delta = it) })

    /** Moves the selected strokes on screen only. Null puts them back. */
    fun previewSelection(placement: InkSelectionPlacement?) {
        finishedView.hideSelection(placement != null)
        movingInk.visibility = if (placement == null) INVISIBLE else VISIBLE
        val shown = placement ?: InkSelectionPlacement()
        movingInk.pivotX = shown.pivot.x * width / pageWidth
        movingInk.pivotY = shown.pivot.y * height / pageHeight
        movingInk.scaleX = shown.scale
        movingInk.scaleY = shown.scale
        movingInk.rotation = shown.rotationDegrees
        movingInk.translationX = shown.delta.x * width / pageWidth
        movingInk.translationY = shown.delta.y * height / pageHeight
    }

    fun finishStrokeSave(stroke: Stroke, committedRevision: Long?) {
        finishedView.finishStrokeSave(stroke, committedRevision)
    }

    fun beginStrokeSave(stroke: Stroke) {
        finishedView.beginStrokeSave(stroke)
    }

    fun setPageSize(width: Int, height: Int) {
        require(width > 0 && height > 0)
        pageWidth = width.toFloat()
        pageHeight = height.toFloat()
        finishedView.setPageSize(pageWidth, pageHeight)
        movingInk.pageWidth = pageWidth
        movingInk.pageHeight = pageHeight
        gestureOverlay.setPageSize(pageWidth, pageHeight)
    }

    fun setVisibleViewport(width: Int, height: Int, panX: Float, panY: Float) {
        require(width >= 0 && height >= 0 && panX.isFinite() && panY.isFinite())
        if (viewportWidth == width && viewportHeight == height && viewportPanX == panX && viewportPanY == panY) return
        viewportWidth = width
        viewportHeight = height
        viewportPanX = panX
        viewportPanY = panY
        requestLayout()
    }

    /**
     * Follows a running pan or pinch that is drawn as a transform of this view: [zoomRatio] times its laid-out
     * size, with the page centre at [panX], [panY] from the viewport centre.
     */
    fun setLiveViewport(zoomRatio: Float, panX: Float, panY: Float) {
        require(zoomRatio.isFinite() && zoomRatio > 0f && panX.isFinite() && panY.isFinite())
        if (viewportWidth <= 0 || viewportHeight <= 0) return
        val left = ((width * zoomRatio - viewportWidth) / 2f - panX) / zoomRatio
        val top = ((height * zoomRatio - viewportHeight) / 2f - panY) / zoomRatio
        visibleArea.set(left, top, left + viewportWidth / zoomRatio, top + viewportHeight / zoomRatio)
        finishedView.setVisibleArea(visibleArea, zoomRatio)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        liveBounds.set(0, 0, measuredWidth, measuredHeight)
        if (viewportWidth > 0 && viewportHeight > 0) {
            val x = ((measuredWidth - viewportWidth) / 2f - viewportPanX).roundToInt()
            val y = ((measuredHeight - viewportHeight) / 2f - viewportPanY).roundToInt()
            liveBounds.set(x, y, x + viewportWidth, y + viewportHeight)
        }
        viewportResizePending = inProgressView.width > 0 && inProgressView.height > 0 &&
            (inProgressView.width != liveBounds.width() || inProgressView.height != liveBounds.height())
        if (viewportResizePending) {
            if (hasActiveInteraction()) {
                liveBounds.right = liveBounds.left + inProgressView.width
                liveBounds.bottom = liveBounds.top + inProgressView.height
            } else {
                // Older backends can consume early draw requests before a new Surface is ready.
                // Retain their initialized renderer instead of applying the V33 workaround.
                if (replaceAuthoringOnSurfaceChanges) replaceInProgressView()
                viewportResizePending = false
            }
        }
        inProgressView.measure(
            MeasureSpec.makeMeasureSpec(liveBounds.width(), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(liveBounds.height(), MeasureSpec.EXACTLY),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        inProgressView.layout(liveBounds.left, liveBounds.top, liveBounds.right, liveBounds.bottom)
        inputScale = 1f
        visibleArea.set(liveBounds)
        finishedView.setVisibleArea(visibleArea, 1f)
        // Zoom moves the viewport over the page without reallocating the live render buffers.
        viewportInputTransform.setTranslate(-liveBounds.left.toFloat(), -liveBounds.top.toFloat())
        // Ink queues a render action even when its transform setter receives the same matrix.
        if (inProgressView.motionEventToViewTransform != viewportInputTransform) {
            inProgressView.motionEventToViewTransform = viewportInputTransform
        }
        // Separate rectangles avoid the even-odd CLEAR-path failure observed on Huawei Android 10.
        inProgressView.maskPath = Path().apply {
            val w = liveBounds.width().toFloat()
            val h = liveBounds.height().toFloat()
            val pageLeft = (-liveBounds.left).toFloat().coerceIn(0f, w)
            val pageTop = (-liveBounds.top).toFloat().coerceIn(0f, h)
            val pageRight = (width - liveBounds.left).toFloat().coerceIn(0f, w)
            val pageBottom = (height - liveBounds.top).toFloat().coerceIn(0f, h)
            addRect(0f, 0f, w, pageTop, Path.Direction.CW)
            addRect(0f, pageBottom, w, h, Path.Direction.CW)
            addRect(0f, pageTop, pageLeft, pageBottom, Path.Direction.CW)
            addRect(pageRight, pageTop, w, pageBottom, Path.Direction.CW)
        }
    }

    /** Sets how large this view is drawn on the screen compared to its laid-out size. */
    fun setInputScale(scale: Float) {
        require(scale.isFinite() && scale > 0f)
        // The size is rounded to whole pixels, so a smaller change would not lead to a new layout.
        inputScale = if (abs(scale - 1f) * maxOf(width, height) < 1f) 1f else scale
    }

    /** How many touch gestures have started on this view. */
    var touchGestureCount = 0
        private set

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) touchGestureCount++
        return super.dispatchTouchEvent(event)
    }

    fun dispatchScreenMotionEvent(event: MotionEvent): Boolean {
        val location = IntArray(2)
        getLocationOnScreen(location)
        val forwarded = MotionEvent.obtain(event)
        return try {
            forwarded.offsetLocation(
                event.rawX - location[0] - event.x,
                event.rawY - location[1] - event.y,
            )
            dispatchTouchEvent(forwarded)
        } finally {
            forwarded.recycle()
        }
    }

    override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
        val pending = pendingEdits.filterIsInstance<PendingEdit.Ink>().associateBy { it.id }
        strokes.forEach { (id, stroke) -> pending[id]?.stroke = stroke }
        finishedView.addStrokes(strokes.filterKeys { it in pending }.values)
        finishedView.invalidate()
        inProgressView.removeFinishedStrokes(strokes.keys)
        drainPendingEdits()
    }

    private fun drainPendingEdits() {
        while (pendingEdits.isNotEmpty()) {
            when (val edit = pendingEdits.first()) {
                is PendingEdit.Ink -> {
                    val stroke = edit.stroke ?: return
                    pendingEdits.removeFirst()
                    listener?.onStrokeFinished(stroke)
                }
                is PendingEdit.Gesture -> {
                    pendingEdits.removeFirst()
                    when (edit.kind) {
                        GestureKind.ERASE -> listener?.onEraseFinished(edit.points, edit.radius)
                        GestureKind.LASSO -> listener?.onLassoFinished(edit.points)
                    }
                }
            }
        }
        pendingCommit?.complete(Unit)
        pendingCommit = null
        if (viewportResizePending && !hasActiveInteraction()) requestLayout()
    }

    suspend fun awaitPendingCommits() {
        cancelAll(null)
        if (pendingEdits.isEmpty()) return
        val completion = pendingCommit ?: CompletableDeferred<Unit>().also { pendingCommit = it }
        completion.await()
    }

    fun flushPendingCommits() {
        cancelAll(null)
        pendingEdits.filterIsInstance<PendingEdit.Ink>().forEach { edit ->
            if (edit.finished && edit.stroke == null) {
                edit.stroke = edit.input.toStroke().also { finishedView.addStrokes(listOf(it)) }
            }
        }
        finishedView.invalidate()
        drainPendingEdits()
    }

    override fun onDetachedFromWindow() {
        setOnTouchListener(null)
        flushPendingCommits()
        inProgressView.cancelUnfinishedStrokes()
        inProgressView.clearFinishedStrokesListeners()
        activeStrokes.clear()
        clearGesture()
        gestureOverlay.setHover(null, 0f)
        replaceOnAttach = replaceAuthoringOnSurfaceChanges
        super.onDetachedFromWindow()
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        handleHoverEvent(event)
        return super.onHoverEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        if (event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS ||
            event.actionMasked == MotionEvent.ACTION_BUTTON_RELEASE) {
            return updateBarrelTool(event).isNotEmpty() || super.onGenericMotionEvent(event)
        }
        return super.onGenericMotionEvent(event)
    }

    private fun updateBarrelTool(event: MotionEvent): Set<Int> {
        // Most moves are single-pointer and do not change tools. Avoid allocating on this path.
        if (event.pointerCount == 1) {
            if (event.getToolType(0) != MotionEvent.TOOL_TYPE_STYLUS) return emptySet()
            val id = event.getPointerId(0)
            if (id !in activeStrokes && id != gesturePointerId) return emptySet()
            val erase = isStylusEraser(event, 0) || tool == EditorTool.ERASER
            if (erase == (id == gesturePointerId && gestureKind == GestureKind.ERASE)) return emptySet()
        }
        val pointerIds = activeStrokes.keys.toList() + listOfNotNull(gesturePointerId)
        val changed = mutableSetOf<Int>()
        pointerIds.forEach { pointerId ->
            val index = event.findPointerIndex(pointerId)
            if (index < 0 || event.getToolType(index) != MotionEvent.TOOL_TYPE_STYLUS) return@forEach
            val erase = isStylusEraser(event, index) || tool == EditorTool.ERASER
            val erasing = pointerId == gesturePointerId && gestureKind == GestureKind.ERASE
            if (erase != erasing) {
                if (event.historySize > 0) {
                    activeStrokes[pointerId]?.let { stroke ->
                        // Finishing consumes only the current sample, so retain the batched curve first.
                        stroke.edit.input.add(event, pointerId)
                        inProgressView.addToStroke(event, pointerId, stroke.id, null)
                    }
                }
                finishInteraction(event, pointerId)
                startInteraction(event, index)
                changed += pointerId
            }
        }
        return changed
    }

    private fun handleMotionEvent(event: MotionEvent): Boolean {
        predictor.record(event)
        if (event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER || event.pointerCount > 1 || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            readingTapDetector.onTouchEvent(event)
        }
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> startInteraction(event)
            MotionEvent.ACTION_MOVE -> addToInteraction(event)
            MotionEvent.ACTION_UP -> finishInteraction(event)
            MotionEvent.ACTION_CANCEL -> cancelAll(event)
            MotionEvent.ACTION_POINTER_DOWN -> startAdditionalInteraction(event)
            MotionEvent.ACTION_POINTER_UP -> finishInteraction(event) || hasActiveInteraction()
            else -> hasActiveInteraction()
        }.also {
            if (viewportResizePending && !hasActiveInteraction()) requestLayout()
        }
    }

    private fun handleHoverEvent(event: MotionEvent): Boolean {
        val pointerIndex = event.actionIndex
        val inputTool = event.getToolType(pointerIndex)
        if (inputTool != MotionEvent.TOOL_TYPE_STYLUS && inputTool != MotionEvent.TOOL_TYPE_ERASER) {
            gestureOverlay.setHover(null, 0f)
            return false
        }
        val radius = if (tool == EditorTool.ERASER || isStylusEraser(event, pointerIndex)) {
            eraserRadius()
        } else {
            maxOf(brush.size / 2f, 4f)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER -> {
                inProgressView.eagerInit()
                gestureOverlay.setHover(
                    pagePoint(event, event.getPointerId(pointerIndex)),
                    radius,
                )
            }
            MotionEvent.ACTION_HOVER_MOVE ->
                gestureOverlay.setHover(
                    pagePoint(event, event.getPointerId(pointerIndex)),
                    radius,
                )
            MotionEvent.ACTION_HOVER_EXIT -> gestureOverlay.setHover(null, 0f)
        }
        return false
    }

    private fun eraserRadius(): Float {
        val scale = minOf(inputWidth / pageWidth, inputHeight / pageHeight)
        return minOf(MAX_ERASER_RADIUS, ERASER_RADIUS_DP * resources.displayMetrics.density / scale)
    }

    private fun startAdditionalInteraction(event: MotionEvent): Boolean {
        val inputTool = event.getToolType(event.actionIndex)
        if (inputTool == MotionEvent.TOOL_TYPE_FINGER && event.pointerCount > 1) {
            val hasStylus =
                (0 until event.pointerCount).any { index ->
                    index != event.actionIndex &&
                        (event.getToolType(index) == MotionEvent.TOOL_TYPE_STYLUS ||
                            event.getToolType(index) == MotionEvent.TOOL_TYPE_ERASER)
                }
            if (!hasStylus && hasActiveInteraction()) cancelAll(event)
            return true
        }
        if (inputTool == MotionEvent.TOOL_TYPE_STYLUS || inputTool == MotionEvent.TOOL_TYPE_ERASER) {
            cancelFingerStrokes(event)
            cancelFingerGesture()
        }
        if (gesturePointerId != null) return true
        return startInteraction(event) || hasActiveInteraction()
    }

    private fun startInteraction(event: MotionEvent, pointerIndex: Int = event.actionIndex): Boolean {
        val inputTool = event.getToolType(pointerIndex)
        val selectedTool = if (isStylusEraser(event, pointerIndex)) EditorTool.ERASER else tool
        gestureOverlay.setHover(null, 0f)
        if (!canInteract(inputTool, selectedTool)) {
            return inputTool == MotionEvent.TOOL_TYPE_FINGER && selectedTool != EditorTool.TYPE
        }
        requestUnbufferedDispatch(event)
        val pointerId = event.getPointerId(pointerIndex)
        parent?.requestDisallowInterceptTouchEvent(true)
        val gesture =
            when {
                selectedTool == EditorTool.ERASER -> GestureKind.ERASE
                selectedTool == EditorTool.LASSO -> GestureKind.LASSO
                else -> null
            }
        if (gesture != null) {
            gesturePointerId = pointerId
            gestureKind = gesture
            gestureRadius = if (gesture == GestureKind.ERASE) eraserRadius() else 0f
            gestureToolType = inputTool
            gesturePoints.clear()
            addGesturePoint(event, pointerId, includeHistory = false)
            return true
        }
        val inputToWorld = inputTransform(pageWidth, pageHeight)
        val edit = PendingEdit.Ink(
            inProgressView.startStroke(event, pointerId, brush, inputToWorld, identity),
            InkInputCapture(event, pointerId, brush, inputToWorld, inProgressView),
        )
        pendingEdits.addLast(edit)
        activeStrokes[pointerId] =
            ActiveStroke(
                edit,
                inputTool,
            )
        return true
    }

    private fun addToInteraction(event: MotionEvent): Boolean {
        val switched = updateBarrelTool(event)
        gesturePointerId?.let { return it in switched || addGesturePoint(event, it) }
        if (activeStrokes.isEmpty()) return false
        val prediction = predictor.predict()
        try {
            activeStrokes.forEach { (pointerId, stroke) ->
                if (pointerId !in switched) {
                    stroke.edit.input.add(event, pointerId)
                    inProgressView.addToStroke(event, pointerId, stroke.id, prediction)
                }
            }
        } finally {
            prediction?.recycle()
        }
        return true
    }

    private fun finishInteraction(event: MotionEvent, pointerId: Int = event.getPointerId(event.actionIndex)): Boolean {
        if (pointerId == gesturePointerId) return finishGesture(event, pointerId)
        val stroke = activeStrokes.remove(pointerId) ?: return false
        val canceled = event.flags and MotionEvent.FLAG_CANCELED != 0
        if (canceled) {
            pendingEdits.remove(stroke.edit)
            inProgressView.cancelStroke(stroke.id, event)
            listener?.onStrokeCanceled(pointerId)
        } else {
            stroke.edit.input.add(event, pointerId, includeHistory = false)
            stroke.edit.finished = true
            inProgressView.finishStroke(event, pointerId, stroke.id)
        }
        drainPendingEdits()
        if (activeStrokes.isEmpty()) parent?.requestDisallowInterceptTouchEvent(false)
        return true
    }

    private fun cancelAll(event: MotionEvent?): Boolean {
        gestureOverlay.setHover(null, 0f)
        if (activeStrokes.isEmpty() && gesturePointerId == null) return false
        activeStrokes.forEach { (pointerId, stroke) ->
            pendingEdits.remove(stroke.edit)
            inProgressView.cancelStroke(stroke.id, event)
            listener?.onStrokeCanceled(pointerId)
        }
        activeStrokes.clear()
        gesturePointerId?.let { listener?.onStrokeCanceled(it) }
        clearGesture()
        drainPendingEdits()
        parent?.requestDisallowInterceptTouchEvent(false)
        return true
    }

    private fun cancelFingerStrokes(event: MotionEvent) {
        val iterator = activeStrokes.iterator()
        while (iterator.hasNext()) {
            val (pointerId, stroke) = iterator.next()
            if (stroke.toolType != MotionEvent.TOOL_TYPE_FINGER) continue
            pendingEdits.remove(stroke.edit)
            inProgressView.cancelStroke(stroke.id, event)
            listener?.onStrokeCanceled(pointerId)
            iterator.remove()
        }
        drainPendingEdits()
    }

    private fun cancelFingerGesture() {
        if (gestureToolType != MotionEvent.TOOL_TYPE_FINGER) return
        gesturePointerId?.let { listener?.onStrokeCanceled(it) }
        clearGesture()
    }

    private fun finishGesture(event: MotionEvent, pointerId: Int): Boolean {
        addGesturePoint(event, pointerId)
        val points = gesturePoints.toList()
        if (event.flags and MotionEvent.FLAG_CANCELED != 0) {
            listener?.onStrokeCanceled(pointerId)
        } else {
            gestureKind?.let { pendingEdits.addLast(PendingEdit.Gesture(it, points, gestureRadius)) }
        }
        clearGesture()
        drainPendingEdits()
        parent?.requestDisallowInterceptTouchEvent(false)
        return true
    }

    private fun clearGesture() {
        if (gestureKind == GestureKind.ERASE) gestureOverlay.setHover(null, 0f)
        gesturePointerId = null
        gestureKind = null
        gestureToolType = null
        gesturePoints.clear()
        gestureOverlay.setPoints(emptyList())
    }

    private fun addGesturePoint(event: MotionEvent, pointerId: Int, includeHistory: Boolean = true): Boolean {
        val index = event.findPointerIndex(pointerId)
        if (index < 0) return false
        repeat(if (includeHistory) event.historySize else 0) { historyIndex ->
            gesturePoints +=
                CanvasPoint(
                    viewportCoordinateToPage(
                        event.getHistoricalX(index, historyIndex),
                        inputWidth,
                        pageWidth,
                    ),
                    viewportCoordinateToPage(
                        event.getHistoricalY(index, historyIndex),
                        inputHeight,
                        pageHeight,
                    ),
                )
        }
        gesturePoints +=
            pagePoint(event, pointerId)
        if (gestureKind == GestureKind.LASSO) gestureOverlay.setPoints(gesturePoints)
        if (gestureKind == GestureKind.ERASE) gestureOverlay.setHover(gesturePoints.last(), gestureRadius)
        return true
    }

    private fun pagePoint(event: MotionEvent, pointerId: Int): CanvasPoint {
        val index = event.findPointerIndex(pointerId)
        require(index >= 0)
        return CanvasPoint(
            viewportCoordinateToPage(
                event.getX(index),
                inputWidth,
                pageWidth,
            ),
            viewportCoordinateToPage(
                event.getY(index),
                inputHeight,
                pageHeight,
            ),
        )
    }

    private fun inputTransform(targetWidth: Float, targetHeight: Float): Matrix {
        return Matrix().apply {
            setValues(
                floatArrayOf(
                    targetWidth / inputWidth,
                    0f,
                    0f,
                    0f,
                    targetHeight / inputHeight,
                    0f,
                    0f,
                    0f,
                    1f,
                ),
            )
        }
    }

    private fun canInteract(inputTool: Int, selectedTool: EditorTool): Boolean =
        selectedTool != EditorTool.TYPE &&
            (inputTool == MotionEvent.TOOL_TYPE_STYLUS ||
                inputTool == MotionEvent.TOOL_TYPE_ERASER ||
                (inputTool == MotionEvent.TOOL_TYPE_FINGER && fingerDrawing))

    private fun hasActiveInteraction(): Boolean = activeStrokes.isNotEmpty() || gesturePointerId != null
}

private class GestureOverlayView(context: Context) : View(context) {
    private val path = Path()
    private val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(49, 86, 217)
            style = Paint.Style.STROKE
            strokeWidth = 2f
            pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
        }
    private val hoverPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(180, 32, 33, 36)
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * resources.displayMetrics.density
        }
    private var points: List<CanvasPoint> = emptyList()
    private var drawnPoints = 0
    private var hoverPoint: CanvasPoint? = null
    private var hoverRadius = 0f
    private var pageWidth = 595f
    private var pageHeight = 842f
    val hoverVisible: Boolean
        get() = hoverPoint != null

    fun setPageSize(width: Float, height: Float) {
        if (width != pageWidth || height != pageHeight) drawnPoints = 0
        pageWidth = width
        pageHeight = height
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        drawnPoints = 0
    }

    fun setPoints(values: List<CanvasPoint>) {
        // A lasso appends to one list until clearGesture switches to the empty list.
        if (values !== points || values.size < drawnPoints) drawnPoints = 0
        points = values
        invalidate()
    }

    fun setHover(point: CanvasPoint?, radius: Float) {
        if (point == null && hoverPoint == null) return
        hoverPoint = point
        hoverRadius = radius.coerceAtLeast(0f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (points.size >= 2) {
            if (drawnPoints == 0) {
                path.rewind()
                path.moveTo(points.first().x * width / pageWidth, points.first().y * height / pageHeight)
                drawnPoints = 1
            }
            while (drawnPoints < points.size) {
                val point = points[drawnPoints++]
                path.lineTo(point.x * width / pageWidth, point.y * height / pageHeight)
            }
            canvas.drawPath(path, paint)
        }
        hoverPoint?.let { point ->
            canvas.drawCircle(
                point.x * width / pageWidth,
                point.y * height / pageHeight,
                hoverRadius * minOf(width / pageWidth, height / pageHeight),
                hoverPaint,
            )
        }
    }
}

/**
 * Finished ink. Settled strokes come from one [SettledInkLayer]; strokes added since then are drawn on top until
 * the page is idle and the layer can absorb them.
 */
private class FinishedInkView(context: Context) : View(context) {
    val movingInk = MovingInkView(context)
    private val strokes = mutableListOf<Stroke>()
    private val pendingSaves = mutableMapOf<Stroke, Long?>()
    private var suppliedStrokes: List<Stroke> = emptyList()
    private var suppliedRevision: Long? = null
    private val layer = SettledInkLayer()
    private val wholePage = RectF()
    private val strokeToView = Matrix()
    private var suppliedSelection: Set<Int> = emptySet()
    private var selectionHidden = false
    private var pageWidth = 595f
    private var pageHeight = 842f
    // Page units. A gesture changes these without a layout pass.
    private val visiblePage = RectF()
    private var liveScale = 1f
    private var refreshLayer = false
    private val refreshLayerWhenIdle = Runnable {
        refreshLayer = true
        invalidate()
    }

    fun setPageSize(width: Float, height: Float) {
        if (pageWidth == width && pageHeight == height) return
        pageWidth = width
        pageHeight = height
        layer.release()
        invalidate()
    }

    /** [visible] is in this view's pixels. [scale] is the extra magnification a running gesture applies to the view. */
    fun setVisibleArea(visible: RectF, scale: Float) {
        if (width == 0 || height == 0) return
        liveScale = scale
        visiblePage.set(
            visible.left * pageWidth / width,
            visible.top * pageHeight / height,
            visible.right * pageWidth / width,
            visible.bottom * pageHeight / height,
        )
        if (!visiblePage.intersect(0f, 0f, pageWidth, pageHeight)) visiblePage.set(0f, 0f, pageWidth, pageHeight)
        if (layer.strokeCount > 0 && !layerCoversView(exactScale = liveScale == 1f)) invalidate()
    }

    private fun layerCoversView(exactScale: Boolean): Boolean =
        layer.covers(visiblePage, width / pageWidth * liveScale, height / pageHeight * liveScale, exactScale)

    fun setStrokes(values: List<Stroke>, selected: Set<Int>, contentRevision: Long) {
        val previous = suppliedRevision
        if (previous != null && !isSameOrNewerInkRevision(contentRevision, previous)) return
        if (previous == contentRevision && values == suppliedStrokes && selected == suppliedSelection) return
        suppliedSelection = selected
        suppliedStrokes = values.toList()
        suppliedRevision = contentRevision
        applySuppliedStrokes()
        invalidate()
    }

    fun finishStrokeSave(stroke: Stroke, committedRevision: Long?) {
        if (!pendingSaves.containsKey(stroke)) return
        if (committedRevision == null) {
            pendingSaves.remove(stroke)
            strokes.removeAll { it === stroke }
        } else {
            pendingSaves[stroke] = committedRevision
        }
        applySuppliedStrokes()
        invalidate()
    }

    private fun applySuppliedStrokes() {
        val currentRevision = suppliedRevision ?: return
        // Keep optimistic ink until the whole canonical page reaches its saved revision.
        pendingSaves.entries.removeAll { (_, revision) ->
            revision != null && isSameOrNewerInkRevision(currentRevision, revision)
        }
        if (pendingSaves.isNotEmpty()) return
        strokes.clear()
        strokes.addAll(suppliedStrokes)
        movingInk.setSelection(suppliedStrokes, suppliedSelection)
    }

    fun beginStrokeSave(stroke: Stroke) {
        if (strokes.any { it === stroke }) pendingSaves[stroke] = null
    }

    fun addStrokes(values: Collection<Stroke>) {
        strokes.addAll(values)
    }

    fun hideSelection(hide: Boolean) {
        if (selectionHidden == hide) return
        selectionHidden = hide
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scaleX = width / pageWidth
        val scaleY = height / pageHeight
        val hidden = if (selectionHidden) movingInk.selected else emptySet()
        val layered = if (canvas.isHardwareAccelerated) updateLayer(canvas, hidden) else 0
        if (layered > 0) layer.draw(canvas, scaleX, scaleY)
        if (layered == strokes.size) return
        strokeToView.setScale(scaleX * liveScale, scaleY * liveScale)
        canvas.withScale(scaleX, scaleY) {
            for (index in layered until strokes.size) {
                if (index !in hidden) InkPainter.draw(canvas, strokes[index], strokeToView)
            }
        }
    }

    /** Returns how many leading strokes the layer draws. */
    private fun updateLayer(canvas: Canvas, hidden: Set<Int>): Int {
        removeCallbacks(refreshLayerWhenIdle)
        val refresh = refreshLayer
        refreshLayer = false
        if (visiblePage.isEmpty) visiblePage.set(0f, 0f, pageWidth, pageHeight)
        val scaleX = width / pageWidth * liveScale
        val scaleY = height / pageHeight * liveScale
        if (strokes.size < MIN_LAYER_STROKES || !fitsSettledInkLayer(visiblePage, scaleX, scaleY)) {
            layer.release()
            return 0
        }
        val tail = strokes.size - layer.strokeCount
        val reusable = layer.strokeCount > 0 && layer.startsWith(strokes, hidden) && layerCoversView(exactScale = false)
        // The first frame after a zoom lays out the page. Drawing every stroke again waits until that is on screen.
        val sharp = liveScale != 1f || layerCoversView(exactScale = true)
        if (!reusable || tail > MAX_TAIL_STROKES || (refresh && (tail > 0 || !sharp))) {
            val maxTextureSize = minOf(canvas.maximumBitmapWidth, canvas.maximumBitmapHeight)
            if (liveScale < 1f) {
                // Zooming out keeps uncovering more of the page, so draw all of it now instead of in steps.
                wholePage.set(0f, 0f, pageWidth, pageHeight)
                val scale = wholePageInkScale(pageWidth, pageHeight, scaleX)
                layer.record(strokes, hidden, wholePage, pageWidth, pageHeight, scale, scale, maxTextureSize)
            } else {
                layer.record(strokes, hidden, visiblePage, pageWidth, pageHeight, scaleX, scaleY, maxTextureSize)
            }
        } else if (!sharp) {
            postDelayed(refreshLayerWhenIdle, SHARPEN_DELAY_MS)
        } else if (tail > 0) {
            postDelayed(refreshLayerWhenIdle, ABSORB_TAIL_DELAY_MS)
        }
        return layer.strokeCount
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(refreshLayerWhenIdle)
        layer.release()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val MIN_LAYER_STROKES = 24
        const val MAX_TAIL_STROKES = 64
        const val SHARPEN_DELAY_MS = 60L
        const val ABSORB_TAIL_DELAY_MS = 600L
    }
}

// Transform a separate display list while dragging, leaving the rest of the page untouched.
private class MovingInkView(context: Context) : View(context) {
    private val strokeToView = Matrix()
    private var strokes: List<Stroke> = emptyList()
    var selected: Set<Int> = emptySet()
        private set
    var pageWidth = 595f
    var pageHeight = 842f

    init {
        visibility = INVISIBLE
    }

    fun setSelection(values: List<Stroke>, indices: Set<Int>) {
        if (strokes === values && selected == indices) return
        strokes = values
        selected = indices
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        strokeToView.setScale(width / pageWidth, height / pageHeight)
        canvas.withScale(width / pageWidth, height / pageHeight) {
            selected.forEach { index -> strokes.getOrNull(index)?.let { InkPainter.draw(canvas, it, strokeToView) } }
        }
    }
}
