package com.majkeylab.seliadocs.editor

import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntSize
import java.util.concurrent.atomic.AtomicReference

/**
 * Closes two gaps in how Compose sends touch to the hosted ink view.
 *
 * Compose moves the input to the view's corner on the screen but ignores a running zoom, so the view gets the
 * drawn scale before each event.
 *
 * Once the page takes a gesture over, Compose ignores the view until the last finger lifts. A pen that lands
 * during a pinch cancels the fingers instead of lifting them, so its first stroke would never reach the view.
 * That gesture is delivered here. [motionEvent] holds the event that Compose is dispatching.
 */
internal fun Modifier.inkPointerInput(
    view: AtomicReference<InkCanvasView>,
    motionEvent: AtomicReference<MotionEvent>,
): Modifier = this then InkPointerInputElement(view, motionEvent)

private data class InkPointerInputElement(
    val view: AtomicReference<InkCanvasView>,
    val motionEvent: AtomicReference<MotionEvent>,
) : ModifierNodeElement<InkPointerInputNode>() {
    override fun create() = InkPointerInputNode(view, motionEvent)

    override fun update(node: InkPointerInputNode) {
        node.view = view
        node.motionEvent = motionEvent
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "inkPointerInput"
    }
}

private class InkPointerInputNode(
    var view: AtomicReference<InkCanvasView>,
    var motionEvent: AtomicReference<MotionEvent>,
) : Modifier.Node(), PointerInputModifierNode {
    private var intercepted = false
    private var gesturesBefore = 0
    private var delivering = false

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        val target = view.get() ?: return
        when (pass) {
            // Compose hands the start of a gesture to the view between these two passes.
            PointerEventPass.Initial -> {
                if (bounds.width > 0) target.setInputScale(drawnWidth(bounds) / bounds.width)
                intercepted = pointerEvent.changes.any { it.isConsumed }
                gesturesBefore = target.touchGestureCount
            }
            PointerEventPass.Main -> {
                val event = motionEvent.get() ?: return
                if (intercepted) {
                    cancelDelivery()
                    return
                }
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    delivering = target.touchGestureCount == gesturesBefore
                }
                if (delivering) deliver(event, target, pointerEvent)
            }
            PointerEventPass.Final -> Unit
        }
    }

    private fun drawnWidth(bounds: IntSize): Float {
        val coordinates = requireLayoutCoordinates()
        return coordinates.localToRoot(Offset(bounds.width.toFloat(), 0f)).x - coordinates.localToRoot(Offset.Zero).x
    }

    private fun deliver(event: MotionEvent, target: InkCanvasView, pointerEvent: PointerEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> Unit
            else -> return
        }
        val origin = requireLayoutCoordinates().localToRoot(Offset.Zero)
        event.offsetLocation(-origin.x, -origin.y)
        val handled = try {
            target.dispatchTouchEvent(event)
        } finally {
            event.offsetLocation(origin.x, origin.y)
        }
        if (handled) pointerEvent.changes.forEach { it.consume() }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) delivering = handled
        if (event.actionMasked == MotionEvent.ACTION_UP) delivering = false
    }

    override fun onCancelPointerInput() = cancelDelivery()

    override fun onDetach() = cancelDelivery()

    // Objects under the ink stay reachable, as they are with a plain hosted view.
    override fun sharePointerInputWithSiblings() = true

    private fun cancelDelivery() {
        if (!delivering) return
        delivering = false
        val now = SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        view.get()?.dispatchTouchEvent(cancel)
        cancel.recycle()
    }
}
