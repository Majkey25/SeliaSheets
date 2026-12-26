package com.majkeylab.seliadocs.editor

import android.graphics.BitmapFactory
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import com.majkeylab.seliadocs.data.AssetStore
import com.majkeylab.seliadocs.data.BlockEntity
import com.majkeylab.seliadocs.data.ElementEntity
import com.majkeylab.seliadocs.data.ElementKind
import com.majkeylab.seliadocs.data.decodeAnnotationRects
import com.majkeylab.seliadocs.data.LibraryMutationGate
import com.majkeylab.seliadocs.data.NotebookContent
import com.majkeylab.seliadocs.data.PageEntity
import com.majkeylab.seliadocs.data.PAGE_TEXT_BOTTOM
import com.majkeylab.seliadocs.data.PAGE_TEXT_MARGIN
import com.majkeylab.seliadocs.data.PAGE_TEXT_TOP
import com.majkeylab.seliadocs.data.PdfSourceEntity
import com.majkeylab.seliadocs.data.pageTextLayout
import com.majkeylab.seliadocs.pdf.fitPdfRenderSize
import com.majkeylab.seliadocs.pdf.PdfRenderSize
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import kotlin.math.ceil
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val MAX_IMAGE_DECODE_DIMENSION = 4_096
// Aim for 144 dpi on a 72-point page when the document budget allows it.
private const val EXPORT_PIXELS_PER_POINT = 2f
private const val MAX_IMAGE_DECODE_PIXELS = 16L * 1_024 * 1_024
// PdfDocument holds every drawn photo until the file is written. This keeps them within 256 MB together.
private const val MAX_DOCUMENT_IMAGE_PIXELS = 64L * 1_024 * 1_024

// Reserve all photos and full-size backgrounds before spending pixels on sharper text.
// Prefer consistent resolution across the notebook to making only the first pages sharp.
internal fun exportPdfBackgroundSizes(pages: List<PdfRenderSize>, photoPixels: Long): List<PdfRenderSize> {
    val base = pages.map { fitPdfRenderSize(it.width, it.height) }
    val target = base.map { fitPdfRenderSize(it.width * 2, it.height * 2) }
    return if (target.sumOf { it.width.toLong() * it.height } <= MAX_DOCUMENT_IMAGE_PIXELS - photoPixels) target else base
}

internal fun photoPixelShare(count: Int, backgrounds: List<PdfRenderSize> = emptyList()): Long {
    val reserved = backgrounds.sumOf { it.width.toLong() * it.height }
    // Long PDFs can exhaust the target at 1x. Keep one decode budget for all photos
    // together so a single photographed page stays legible in a long notebook.
    return (MAX_DOCUMENT_IMAGE_PIXELS - reserved).coerceAtLeast(MAX_IMAGE_DECODE_PIXELS) / count.coerceAtLeast(1)
}

/** Shares the photo budget of a document, but never drops below one pixel per page unit. */
internal fun exportImagePixels(share: Long, widthPoints: Float, heightPoints: Float): Long =
    maxOf(
        share,
        // Decoding halves the size at each step, so four times the wanted pixels is the smallest safe limit.
        4L * ceil(widthPoints).toLong().coerceAtLeast(1L) * ceil(heightPoints).toLong().coerceAtLeast(1L),
    )

internal fun imageSampleSize(width: Int, height: Int, targetWidth: Int, targetHeight: Int, maxPixels: Long = MAX_IMAGE_DECODE_PIXELS): Int {
    require(width > 0 && height > 0 && targetWidth > 0 && targetHeight > 0 && maxPixels > 0)
    var sample = 1
    while (width / sample / 2 >= targetWidth && height / sample / 2 >= targetHeight) sample *= 2
    while (
        ((width.toLong() + sample - 1) / sample) * ((height.toLong() + sample - 1) / sample) >
            maxPixels
    ) {
        require(sample <= Int.MAX_VALUE / 2) { "Image dimensions exceed decode budget" }
        sample *= 2
    }
    return sample
}

internal data class PhotoSample(val sampleSize: Int, val pixels: Long)

internal data class PhotoBounds(val width: Int, val height: Int, val widthPoints: Float, val heightPoints: Float) {
    fun plan(share: Long, limit: Long) = planPhotoSample(width, height, widthPoints, heightPoints, share, limit)
}

internal fun planDocumentPhotos(
    photos: Map<String, PhotoBounds>,
    backgrounds: List<PdfRenderSize>,
    limit: Long = MAX_IMAGE_DECODE_PIXELS,
): Map<String, PhotoSample> {
    val originalShare = photoPixelShare(photos.size)
    val original = photos.mapValues { it.value.plan(originalShare, limit) }
    val basePixels = backgrounds.sumOf { it.width.toLong() * it.height }
    if (basePixels + original.values.sumOf { it.pixels } <= MAX_DOCUMENT_IMAGE_PIXELS) return original
    val reducedShare = photoPixelShare(photos.size, backgrounds)
    return photos.mapValues { it.value.plan(reducedShare, limit) }
}

internal fun planPhotoSample(
    width: Int,
    height: Int,
    widthPoints: Float,
    heightPoints: Float,
    share: Long,
    decodeLimit: Long = MAX_IMAGE_DECODE_PIXELS,
): PhotoSample {
    fun target(points: Float) = ceil(points * EXPORT_PIXELS_PER_POINT).toInt().coerceIn(1, MAX_IMAGE_DECODE_DIMENSION)
    val sample = imageSampleSize(
        width, height, target(widthPoints), target(heightPoints),
        minOf(decodeLimit, exportImagePixels(share, widthPoints, heightPoints)),
    )
    fun sampled(pixels: Int) = (pixels.toLong() + sample - 1) / sample
    return PhotoSample(sample, sampled(width) * sampled(height))
}

internal suspend fun withPdfExportSnapshot(
    cacheDir: File,
    assets: AssetStore,
    loadContent: suspend () -> NotebookContent,
    export: suspend (NotebookContent, AssetStore) -> Unit,
) {
    currentCoroutineContext().ensureActive()
    val directory = Files.createTempDirectory(cacheDir.toPath(), "pdf-export-").toFile()
    try {
        val exportAssets = AssetStore(directory)
        val content = LibraryMutationGate.withLock {
            val snapshot = loadContent()
            val pdfSourceIds = snapshot.pages.mapNotNull(PageEntity::pdfSourceId).toSet()
            val assetIds = snapshot.elements.mapNotNull(ElementEntity::assetId).toSet() +
                snapshot.pdfSources.filter { it.id in pdfSourceIds }.map(PdfSourceEntity::assetId)
            assetIds.forEach { id ->
                currentCoroutineContext().ensureActive()
                assets.requireFile(id).inputStream().use { input ->
                    exportAssets.file(id).outputStream().use { output -> copyPdfExportBytes(input, output) }
                }
            }
            snapshot
        }
        currentCoroutineContext().ensureActive()
        export(content, exportAssets)
    } finally {
        directory.deleteRecursively()
    }
}

internal suspend fun writePdfToDestination(
    cacheDir: File,
    render: suspend (OutputStream) -> Unit,
    openDestination: () -> OutputStream?,
    deleteDestination: () -> Unit,
) {
    var temporaryPdf: File? = null
    var destinationOpened = false
    try {
        currentCoroutineContext().ensureActive()
        temporaryPdf = File.createTempFile("seliasheets-", ".pdf", cacheDir)
        temporaryPdf.outputStream().use { render(it) }
        currentCoroutineContext().ensureActive()
        val destination = openDestination() ?: error("PDF destination unavailable")
        destinationOpened = true
        destination.use { output -> temporaryPdf.inputStream().use { copyPdfExportBytes(it, output) } }
        currentCoroutineContext().ensureActive()
    } catch (failure: Throwable) {
        if (destinationOpened) {
            try {
                deleteDestination()
            } catch (cleanupFailure: Throwable) {
                failure.addSuppressed(cleanupFailure)
            }
        }
        throw failure
    } finally {
        temporaryPdf?.delete()
    }
}

private suspend fun copyPdfExportBytes(input: InputStream, output: OutputStream) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = input.read(buffer)
        if (count < 0) return
        if (count == 0) throw IOException("PDF export source could not be read")
        currentCoroutineContext().ensureActive()
        output.write(buffer, 0, count)
    }
}

internal class PdfExporter(private val assets: AssetStore, private val maxImageDecodePixels: Long = MAX_IMAGE_DECODE_PIXELS) {
    suspend fun write(
        content: NotebookContent,
        output: OutputStream,
        renderPdfPage: suspend (PdfSourceEntity, PageEntity, Int, Int) -> android.graphics.Bitmap? =
            { _, _, _, _ -> null },
    ) {
        currentCoroutineContext().ensureActive()
        require(content.pages.isNotEmpty())
        val pdfSources = content.pdfSources.associateBy(PdfSourceEntity::id)
        val strokesByPage = content.strokes.groupBy { it.pageId }
        val elementsByPage = content.elements.groupBy { it.pageId }
        val blocksByPage = content.blocks.groupBy { it.pageId }
        val backgrounds = content.pages.filter { it.pdfSourceId != null }
        val images = content.elements.filter { it.kind == ElementKind.IMAGE.name && it.assetId != null }
        val base = backgrounds.map { fitPdfRenderSize(it.widthPoints, it.heightPoints) }
        val bounds = images.associate { image ->
            currentCoroutineContext().ensureActive()
            image.id to photoBounds(image)
        }
        val photos = planDocumentPhotos(bounds, base, maxImageDecodePixels)
        val sizes = exportPdfBackgroundSizes(base, photos.values.sumOf { it.pixels })
        val sizeByPage = backgrounds.indices.associate { backgrounds[it].id to sizes[it] }
        val document = PdfDocument()
        var documentFailure: Throwable? = null
        try {
            content.pages.sortedBy(PageEntity::pageIndex).forEachIndexed { index, page ->
                currentCoroutineContext().ensureActive()
                val info =
                    PdfDocument.PageInfo.Builder(
                            page.widthPoints,
                            page.heightPoints,
                            index + 1,
                        )
                        .create()
                val pdfPage = document.startPage(info)
                var background: android.graphics.Bitmap? = null
                var pageFailure: Throwable? = null
                try {
                    background =
                        page.pdfSourceId?.let(pdfSources::get)?.let { source ->
                            val size = sizeByPage.getValue(page.id)
                            renderPdfPage(source, page, size.width, size.height)
                        }
                    currentCoroutineContext().ensureActive()
                    renderPage(
                        pdfPage.canvas,
                        page,
                        strokesByPage[page.id].orEmpty(),
                        elementsByPage[page.id].orEmpty(),
                        blocksByPage[page.id].orEmpty(),
                        background,
                        photos,
                    )
                } catch (failure: Throwable) {
                    pageFailure = failure
                    throw failure
                } finally {
                    var cleanupFailure = runCatching { document.finishPage(pdfPage) }.exceptionOrNull()
                    runCatching { background?.recycle() }.exceptionOrNull()?.let { recycleFailure ->
                        cleanupFailure?.addSuppressed(recycleFailure) ?: run { cleanupFailure = recycleFailure }
                    }
                    cleanupFailure?.let { failure ->
                        pageFailure?.addSuppressed(failure) ?: throw failure
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            document.writeTo(output)
            currentCoroutineContext().ensureActive()
        } catch (failure: Throwable) {
            documentFailure = failure
            throw failure
        } finally {
            runCatching(document::close).exceptionOrNull()?.let { cleanupFailure ->
                documentFailure?.addSuppressed(cleanupFailure) ?: throw cleanupFailure
            }
        }
    }

    internal fun renderPage(
        canvas: Canvas,
        page: PageEntity,
        strokes: List<com.majkeylab.seliadocs.data.StrokeEntity>,
        elements: List<ElementEntity>,
        blocks: List<BlockEntity>,
        pdfBackground: android.graphics.Bitmap?,
        photos: Map<String, PhotoSample> = emptyMap(),
    ) {
        canvas.drawColor(Color.rgb(255, 254, 250))
        drawPaper(canvas, page)
        pdfBackground?.let { bitmap ->
            canvas.drawBitmap(
                bitmap,
                null,
                RectF(0f, 0f, page.widthPoints.toFloat(), page.heightPoints.toFloat()),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            )
        }
        drawPageText(canvas, page, blocks)
        elements.sortedBy(ElementEntity::zIndex).forEach { element -> drawElement(canvas, element, photos[element.id]) }
        val renderer = CanvasStrokeRenderer.create()
        strokes.sortedBy { it.zIndex }.forEach { stroke ->
            renderer.draw(canvas, stroke.toInkStroke(), Matrix())
        }
    }

    private fun drawPageText(canvas: Canvas, page: PageEntity, blocks: List<BlockEntity>) {
        val text = blocks.sortedBy(BlockEntity::orderIndex).joinToString("\n") { it.text.orEmpty() }
        if (text.isEmpty()) return
        val layout = pageTextLayout(text, page.widthPoints)
        val available = (page.heightPoints - PAGE_TEXT_TOP - PAGE_TEXT_BOTTOM).coerceAtLeast(1)
        val saved = canvas.save()
        canvas.translate(PAGE_TEXT_MARGIN.toFloat(), PAGE_TEXT_TOP.toFloat())
        if (layout.height > available) {
            // Another device's font can need more lines. Smaller text keeps every line in the export.
            val scale = available.toFloat() / layout.height
            canvas.scale(scale, scale)
        }
        layout.draw(canvas)
        canvas.restoreToCount(saved)
    }

    private fun drawElement(canvas: Canvas, element: ElementEntity, photo: PhotoSample?) {
        val kind = runCatching { ElementKind.valueOf(element.kind) }.getOrNull() ?: return
        val saved = canvas.save()
        canvas.rotate(
            element.rotation,
            element.x + element.width / 2f,
            element.y + element.height / 2f,
        )
        when (kind) {
            ElementKind.TEXT -> drawText(canvas, element.text.orEmpty(), element, 0f)
            ElementKind.MATH -> drawText(canvas, element.resultText.orEmpty(), element, 8f)
            ElementKind.IMAGE -> drawImage(canvas, element, photo)
            ElementKind.SHAPE -> drawShape(canvas, element)
            ElementKind.HIGHLIGHT, ElementKind.UNDERLINE, ElementKind.STRIKEOUT -> {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = element.colorArgb ?: 0x66FFD54F }
                if (kind == ElementKind.HIGHLIGHT) paint.blendMode = BlendMode.MULTIPLY
                decodeAnnotationRects(element.annotationRects).forEach { rect ->
                    val left = element.x + rect.left * element.width
                    val top = element.y + rect.top * element.height
                    val right = element.x + rect.right * element.width
                    val bottom = element.y + rect.bottom * element.height
                    if (kind == ElementKind.HIGHLIGHT) canvas.drawRect(left, top, right, bottom, paint)
                    else {
                        paint.strokeWidth = ((bottom - top) * 0.08f).coerceAtLeast(1f)
                        val y = if (kind == ElementKind.UNDERLINE) bottom else (top + bottom) / 2f
                        canvas.drawLine(left, y, right, y, paint)
                    }
                }
            }
        }
        canvas.restoreToCount(saved)
    }

    private fun drawText(canvas: Canvas, text: String, element: ElementEntity, inset: Float) {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(32, 33, 36); textSize = 18f }
        val width = (element.width - inset * 2f).toInt().coerceAtLeast(1)
        val layout =
            StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setIncludePad(false)
                .setMaxLines((element.height / 22f).toInt().coerceAtLeast(1))
                .build()
        val saved = canvas.save()
        canvas.translate(element.x + inset, element.y + inset)
        layout.draw(canvas)
        canvas.restoreToCount(saved)
    }

    private fun photoBounds(element: ElementEntity): PhotoBounds {
        val file = assets.file(requireNotNull(element.assetId))
        require(file.isFile) { "Image asset missing" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("Image asset is corrupt")
        return PhotoBounds(bounds.outWidth, bounds.outHeight, element.width, element.height)
    }

    private fun drawImage(canvas: Canvas, element: ElementEntity, photo: PhotoSample?) {
        val id = element.assetId ?: return
        val sample = photo ?: photoBounds(element).plan(MAX_DOCUMENT_IMAGE_PIXELS, maxImageDecodePixels)
        val bitmap = decodeOrientedImage(assets.file(id), sample.sampleSize)
        try {
            val scale = minOf(element.width / bitmap.width, element.height / bitmap.height)
            val width = bitmap.width * scale
            val height = bitmap.height * scale
            val left = element.x + (element.width - width) / 2f
            val top = element.y + (element.height - height) / 2f
            canvas.drawBitmap(
                bitmap,
                null,
                RectF(left, top, left + width, top + height),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
            )
        } finally {
            bitmap.recycle()
        }
    }

    private fun drawShape(canvas: Canvas, element: ElementEntity) {
        val kind = element.shapeKind?.let { runCatching { ShapeKind.valueOf(it) }.getOrNull() } ?: return
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = element.colorArgb ?: Color.rgb(32, 33, 36)
                style = Paint.Style.STROKE
                strokeWidth = element.strokeWidth ?: 3f
            }
        val bounds = RectF(element.x, element.y, element.x + element.width, element.y + element.height)
        when (kind) {
            ShapeKind.LINE -> canvas.drawLine(bounds.left, bounds.centerY(), bounds.right, bounds.centerY(), paint)
            ShapeKind.ARROW -> {
                val head = minOf(18f, element.width / 3f)
                val path = Path().apply {
                    moveTo(bounds.left, bounds.centerY())
                    lineTo(bounds.right, bounds.centerY())
                    moveTo(bounds.right - head, bounds.centerY() - head * 0.55f)
                    lineTo(bounds.right, bounds.centerY())
                    lineTo(bounds.right - head, bounds.centerY() + head * 0.55f)
                }
                canvas.drawPath(path, paint)
            }
            ShapeKind.ELLIPSE -> canvas.drawOval(bounds, paint)
            ShapeKind.RECTANGLE -> canvas.drawRect(bounds, paint)
            ShapeKind.TRIANGLE -> {
                val path =
                    Path().apply {
                        moveTo(bounds.centerX(), bounds.top)
                        lineTo(bounds.right, bounds.bottom)
                        lineTo(bounds.left, bounds.bottom)
                        close()
                    }
                canvas.drawPath(path, paint)
            }
        }
    }

}
