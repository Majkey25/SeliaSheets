package com.majkeylab.seliadocs.editor

import androidx.compose.ui.geometry.Rect
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import com.majkeylab.seliadocs.data.MAX_STROKE_WIDTH
import kotlin.math.cos
import kotlin.math.sin

/** Where a selection is shown: scaled and rotated around [pivot], then moved by [delta]. All in page units. */
internal data class InkSelectionPlacement(
    val pivot: CanvasPoint = CanvasPoint(0f, 0f),
    val scale: Float = 1f,
    val rotationDegrees: Float = 0f,
    val delta: CanvasPoint = CanvasPoint(0f, 0f),
)

/** The selected strokes' points, read once so a running drag can place the selection without rebuilding ink. */
internal class InkSelectionGeometry private constructor(
    private val points: FloatArray,
    private val minBrushSize: Float,
    private val maxBrushSize: Float,
) {
    private val extent = extent { x, y, include -> include(x, y) }

    /** How far the widest stroke reaches past its points. */
    val margin: Float = maxBrushSize / 2f
    val bounds: Rect = extent.inflate(margin)

    /** The same placement [transformStrokeSelection] commits, or null when it would reject the transform. */
    fun place(transform: InkSelectionTransform, pageWidth: Float, pageHeight: Float): InkSelectionPlacement? {
        val scale = transform.scale
        if (scale <= 0f || !scale.isFinite() || !transform.rotationDegrees.isFinite()) return null
        if (minBrushSize * scale < MIN_TRANSFORMED_BRUSH_SIZE || maxBrushSize * scale > MAX_STROKE_WIDTH) return null
        val rotation = transform.rotationDegrees % 360f
        val radians = Math.toRadians(rotation.toDouble()).toFloat()
        val cosine = cos(radians)
        val sine = sin(radians)
        val center = extent.center
        val moved = extent { x, y, include ->
            val dx = (x - center.x) * scale
            val dy = (y - center.y) * scale
            include(center.x + dx * cosine - dy * sine, center.y + dx * sine + dy * cosine)
        }
        if (moved.width > pageWidth || moved.height > pageHeight) return null
        return InkSelectionPlacement(
            pivot = CanvasPoint(center.x, center.y),
            scale = scale,
            rotationDegrees = rotation,
            delta = CanvasPoint(shiftInside(moved.left, moved.right, pageWidth), shiftInside(moved.top, moved.bottom, pageHeight)),
        )
    }

    private inline fun extent(map: (Float, Float, (Float, Float) -> Unit) -> Unit): Rect {
        var left = Float.POSITIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        val include = { x: Float, y: Float ->
            left = minOf(left, x)
            top = minOf(top, y)
            right = maxOf(right, x)
            bottom = maxOf(bottom, y)
        }
        for (index in points.indices step 2) map(points[index], points[index + 1], include)
        return Rect(left, top, right, bottom)
    }

    companion object {
        fun of(strokes: List<Stroke>): InkSelectionGeometry? {
            val count = strokes.sumOf { it.inputs.size }
            if (count == 0) return null
            val points = FloatArray(count * 2)
            val input = StrokeInput()
            var offset = 0
            strokes.forEach { stroke ->
                repeat(stroke.inputs.size) { index ->
                    stroke.inputs.populate(index, input)
                    points[offset++] = input.x
                    points[offset++] = input.y
                }
            }
            return InkSelectionGeometry(points, strokes.minOf { it.brush.size }, strokes.maxOf { it.brush.size })
        }
    }
}

private fun shiftInside(start: Float, end: Float, limit: Float): Float =
    when {
        start < 0f -> -start
        end > limit -> limit - end
        else -> 0f
    }
