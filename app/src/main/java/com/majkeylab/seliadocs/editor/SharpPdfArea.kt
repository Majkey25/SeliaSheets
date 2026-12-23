package com.majkeylab.seliadocs.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.majkeylab.seliadocs.pdf.PdfProtocol
import com.majkeylab.seliadocs.pdf.PdfRenderArea
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private const val SHARP_PDF_MIN_ZOOM = 1.05f
private const val SHARP_PDF_MARGIN = 0.1f
private const val SHARP_PDF_DELAY_MS = 120L

private class LoadedPdfArea(val image: ImageBitmap, val area: PdfRenderArea)

/**
 * Draws the visible part of a zoomed PDF page at screen resolution over the page-sized image. The previous area
 * stays in place until the next one is ready, and the page-sized image covers everything else.
 */
@Composable
internal fun SharpPdfOverlay(
    pageId: String,
    viewport: PageViewport,
    viewportWidth: Float,
    viewportHeight: Float,
    paperWidth: Float,
    paperHeight: Float,
    load: suspend (String, PdfRenderArea) -> ImageBitmap?,
) {
    var loaded by remember(pageId) { mutableStateOf<LoadedPdfArea?>(null) }
    val latestLoad by rememberUpdatedState(load)
    LaunchedEffect(pageId, viewport, viewportWidth, viewportHeight, paperWidth, paperHeight) {
        val area = visiblePdfArea(viewport, viewportWidth, viewportHeight, paperWidth, paperHeight)
        if (area == null) {
            loaded = null
            return@LaunchedEffect
        }
        delay(SHARP_PDF_DELAY_MS)
        val image =
            try {
                latestLoad(pageId, area)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The page-sized image is still there, only less sharp.
                null
            }
        loaded = image?.let { LoadedPdfArea(it, area) }
    }
    val shown = loaded ?: return
    Canvas(Modifier.fillMaxSize().testTag("pdf-sharp-area")) {
        val scaleX = size.width / shown.area.pageWidth
        val scaleY = size.height / shown.area.pageHeight
        drawImage(
            image = shown.image,
            dstOffset = IntOffset((shown.area.left * scaleX).roundToInt(), (shown.area.top * scaleY).roundToInt()),
            dstSize = IntSize((shown.area.width * scaleX).roundToInt(), (shown.area.height * scaleY).roundToInt()),
        )
    }
}

/** The on-screen part of the zoomed page plus a small margin, or null when the page-sized image is sharp enough. */
internal fun visiblePdfArea(
    viewport: PageViewport,
    viewportWidth: Float,
    viewportHeight: Float,
    paperWidth: Float,
    paperHeight: Float,
): PdfRenderArea? {
    if (viewport.zoom < SHARP_PDF_MIN_ZOOM || viewportWidth <= 0f || viewportHeight <= 0f) return null
    val pageWidth = (paperWidth * viewport.zoom).roundToInt()
    val pageHeight = (paperHeight * viewport.zoom).roundToInt()
    if (pageWidth <= 0 || pageHeight <= 0) return null
    fun range(page: Int, visible: Float, pan: Float): IntRange? {
        val start = (page - visible) / 2f - pan
        val margin = visible * SHARP_PDF_MARGIN
        val from = floor(start - margin).toInt().coerceAtLeast(0)
        val to = ceil(start + visible + margin).toInt().coerceAtMost(page)
        return if (to > from) from..minOf(to, from + PdfProtocol.MAX_RENDER_DIMENSION) else null
    }
    val horizontal = range(pageWidth, viewportWidth, viewport.panX) ?: return null
    val vertical = range(pageHeight, viewportHeight, viewport.panY) ?: return null
    return PdfRenderArea(
        pageWidth = pageWidth,
        pageHeight = pageHeight,
        left = horizontal.first,
        top = vertical.first,
        width = horizontal.last - horizontal.first,
        height = vertical.last - vertical.first,
    ).takeIf(PdfRenderArea::isAllowed)
}
