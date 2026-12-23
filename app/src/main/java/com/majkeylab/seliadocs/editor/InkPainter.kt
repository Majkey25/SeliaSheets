package com.majkeylab.seliadocs.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.os.Build
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke

/**
 * The one renderer behind every page view. Ink caches each stroke's outline inside the renderer, so sharing it lets
 * the editor trace outlines on a background thread and keep them when a page is opened again.
 *
 * Ink's renderer is not thread-safe. The lock is held for one stroke at a time, so drawing never waits long.
 */
internal object InkPainter {
    private val renderer = CanvasStrokeRenderer.create()
    private val identity = Matrix()
    private val discarded by lazy { Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)) }

    @Synchronized
    fun draw(canvas: Canvas, stroke: Stroke, strokeToScreen: Matrix) = renderer.draw(canvas, stroke, strokeToScreen)

    /** Traces the outline ahead of time. Android 14 and later draw the stroke mesh directly and need no outline. */
    @Synchronized
    fun prepare(stroke: Stroke) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) renderer.draw(discarded, stroke, identity)
    }
}
