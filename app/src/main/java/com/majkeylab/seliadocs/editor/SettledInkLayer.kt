package com.majkeylab.seliadocs.editor

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderNode
import androidx.ink.strokes.Stroke
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * A GPU texture of finished strokes covering the visible part of the page plus a margin.
 *
 * The display list is recorded once. Panning, pinching, and drawing a new stroke reuse the texture, so their
 * cost does not grow with the number of strokes on the page.
 */
internal class SettledInkLayer {
    private val node = RenderNode("settled-ink").apply { setUseCompositingLayer(true, null) }
    private val strokeToLayer = Matrix()
    private var strokes: List<Stroke> = emptyList()
    private var hidden: Set<Int> = emptySet()
    private val region = Rect()
    private var scaleX = 0f
    private var scaleY = 0f

    /** Android drops the display list while the app is in the background, so check before every reuse. */
    val strokeCount: Int
        get() = if (node.hasDisplayList()) strokes.size else 0

    /** True when the recorded strokes still start [current] and nothing in them was hidden or shown. */
    fun startsWith(current: List<Stroke>, currentHidden: Set<Int>): Boolean =
        strokes.size <= current.size && hidden == currentHidden &&
            strokes.indices.all { strokes[it] === current[it] }

    /** True when the texture covers [visible] (page units) and is close enough to the requested resolution. */
    fun covers(visible: RectF, wantedScaleX: Float, wantedScaleY: Float, exactScale: Boolean): Boolean {
        if (strokeCount == 0 || scaleX <= 0f || scaleY <= 0f) return false
        val ratio = wantedScaleX / scaleX
        if (if (exactScale) scaleX != wantedScaleX || scaleY != wantedScaleY else ratio !in MIN_REUSE_RATIO..MAX_REUSE_RATIO) {
            return false
        }
        return region.left <= visible.left * scaleX + EDGE_TOLERANCE &&
            region.top <= visible.top * scaleY + EDGE_TOLERANCE &&
            region.right >= visible.right * scaleX - EDGE_TOLERANCE &&
            region.bottom >= visible.bottom * scaleY - EDGE_TOLERANCE
    }

    fun record(
        current: List<Stroke>,
        currentHidden: Set<Int>,
        visible: RectF,
        pageWidth: Float,
        pageHeight: Float,
        wantedScaleX: Float,
        wantedScaleY: Float,
        maxTextureSize: Int,
    ) {
        strokes = current.toList()
        hidden = currentHidden
        scaleX = wantedScaleX
        scaleY = wantedScaleY
        // Whole layer pixels keep the texture aligned with the screen when nothing is moving.
        settledInkRegion(visible, pageWidth, pageHeight, scaleX, scaleY, maxTextureSize, region)
        node.setPosition(0, 0, region.width(), region.height())
        val canvas = node.beginRecording(region.width(), region.height())
        try {
            strokeToLayer.setScale(scaleX, scaleY)
            strokeToLayer.postTranslate(-region.left.toFloat(), -region.top.toFloat())
            canvas.concat(strokeToLayer)
            val left = region.left / scaleX
            val top = region.top / scaleY
            val right = region.right / scaleX
            val bottom = region.bottom / scaleY
            strokes.forEachIndexed { index, stroke ->
                if (index in hidden) return@forEachIndexed
                val bounds = stroke.shape.computeBoundingBox() ?: return@forEachIndexed
                if (bounds.xMax >= left && bounds.xMin <= right && bounds.yMax >= top && bounds.yMin <= bottom) {
                    InkPainter.draw(canvas, stroke, strokeToLayer)
                }
            }
        } finally {
            node.endRecording()
        }
    }

    /** Draws the texture into a canvas whose unit is one view pixel at [viewScaleX] by [viewScaleY] per page unit. */
    fun draw(canvas: Canvas, viewScaleX: Float, viewScaleY: Float) {
        val checkpoint = canvas.save()
        if (viewScaleX != scaleX || viewScaleY != scaleY) canvas.scale(viewScaleX / scaleX, viewScaleY / scaleY)
        canvas.translate(region.left.toFloat(), region.top.toFloat())
        canvas.drawRenderNode(node)
        canvas.restoreToCount(checkpoint)
    }

    fun release() {
        strokes = emptyList()
        hidden = emptySet()
        scaleX = 0f
        scaleY = 0f
        node.discardDisplayList()
    }

    private companion object {
        // A pinch shows the texture stretched and gets a sharp one when it ends.
        const val MIN_REUSE_RATIO = 0.25f
        const val MAX_REUSE_RATIO = 4f
        const val EDGE_TOLERANCE = 1f
    }
}

/** The layer pixels to draw: the visible page area with a margin, bounded by the page, texture size, and memory. */
internal fun settledInkRegion(
    visible: RectF,
    pageWidth: Float,
    pageHeight: Float,
    scaleX: Float,
    scaleY: Float,
    maxTextureSize: Int,
    out: Rect,
) {
    val width = (visible.width() * scaleX).coerceAtLeast(1f)
    val height = (visible.height() * scaleY).coerceAtLeast(1f)
    val growth = sqrt(MAX_LAYER_PIXELS / (width * height)).coerceIn(1f, 1f + 2f * REGION_MARGIN)
    val marginX = width * (growth - 1f) / 2f
    val marginY = height * (growth - 1f) / 2f
    fun range(start: Float, end: Float, margin: Float, pageEnd: Float): IntRange {
        val pageLimit = ceil(pageEnd).toInt().coerceAtLeast(1)
        val from = floor(start - margin).toInt().coerceIn(0, pageLimit - 1)
        val to = ceil(end + margin).toInt().coerceIn(from + 1, pageLimit)
        return from..minOf(to, from + maxTextureSize.coerceAtLeast(1))
    }
    val horizontal = range(visible.left * scaleX, visible.right * scaleX, marginX, pageWidth * scaleX)
    val vertical = range(visible.top * scaleY, visible.bottom * scaleY, marginY, pageHeight * scaleY)
    out.set(horizontal.first, vertical.first, horizontal.last, vertical.last)
}

/** The largest scale, up to [wanted], at which a layer of the whole page stays within the memory limit. */
internal fun wholePageInkScale(pageWidth: Float, pageHeight: Float, wanted: Float): Float =
    minOf(wanted, sqrt(MAX_LAYER_PIXELS / (pageWidth * pageHeight)))

/** False when even the visible area alone would need an unreasonably large texture. */
internal fun fitsSettledInkLayer(visible: RectF, scaleX: Float, scaleY: Float): Boolean =
    visible.width() * scaleX * visible.height() * scaleY <= MAX_LAYER_PIXELS * 2f

private const val REGION_MARGIN = 0.25f
// About 32 MiB of texture memory at four bytes per pixel.
private const val MAX_LAYER_PIXELS = 8_388_608f
