package com.majkeylab.seliadocs.editor

import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.brush.SelfOverlap
import androidx.ink.brush.StockBrushes
import androidx.ink.storage.decode
import androidx.ink.storage.encode
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.StrokeInputBatch
import com.majkeylab.seliadocs.data.StrokeEntity
import com.majkeylab.seliadocs.data.MAX_STROKE_WIDTH
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// Keep existing families unchanged: stored strokes use these names to reconstruct their appearance.
internal enum class BrushKind { PRESSURE_PEN, PENCIL, MARKER, HIGHLIGHTER, RESPONSIVE_PEN }

internal data class EncodedStroke(
    val brushKind: BrushKind,
    val colorArgb: Int,
    val size: Float,
    val epsilon: Float,
    val inputs: ByteArray,
)

internal object InkCodec {
    fun encode(stroke: Stroke): EncodedStroke {
        return EncodedStroke(
            brushKind = brushKind(stroke.brush),
            colorArgb = stroke.brush.colorIntArgb,
            size = stroke.brush.size,
            epsilon = stroke.brush.epsilon,
            inputs = encodeInputs(stroke.inputs),
        )
    }

    fun decode(value: EncodedStroke): Stroke =
        Stroke(createBrush(value.brushKind, value.colorArgb, value.size, value.epsilon), decodeInputs(value.inputs))

    fun decodeInputs(bytes: ByteArray): StrokeInputBatch =
        ByteArrayInputStream(bytes).use { StrokeInputBatch.decode(it) }

    fun encodeInputs(inputs: StrokeInputBatch): ByteArray =
        ByteArrayOutputStream().use { output ->
            inputs.encode(output)
            output.toByteArray()
        }

    fun createBrush(
        kind: BrushKind,
        colorArgb: Int,
        size: Float,
        epsilon: Float = 0.1f,
    ): Brush =
        Brush.createWithColorIntArgb(brushFamily(kind), colorArgb, size, epsilon)

    private fun brushKind(brush: Brush): BrushKind =
        BrushKind.entries.firstOrNull { kind -> brush.family == brushFamily(kind) }
            ?: error("Unsupported brush family")

    private fun brushFamily(kind: BrushKind) =
        when (kind) {
            BrushKind.PRESSURE_PEN ->
                StockBrushes.pressurePen(StockBrushes.PressurePenVersion.V1)
            BrushKind.PENCIL -> SeliaInkBrushes.pencil
            BrushKind.RESPONSIVE_PEN -> SeliaInkBrushes.pen
            BrushKind.MARKER -> StockBrushes.marker(StockBrushes.MarkerVersion.V1)
            BrushKind.HIGHLIGHTER ->
                StockBrushes.highlighter(
                    SelfOverlap.DISCARD,
                    StockBrushes.HighlighterVersion.V1,
                )
        }
}

internal fun StrokeEntity.toInkStroke(): Stroke =
    InkCodec.decode(
        EncodedStroke(
            brushKind = BrushKind.valueOf(brushKind),
            colorArgb = colorArgb,
            size = size,
            epsilon = epsilon,
            inputs = inputs,
        ),
    )

internal fun StrokeEntity.hasSameInk(other: StrokeEntity): Boolean =
    this === other || brushKind == other.brushKind && colorArgb == other.colorArgb && size == other.size &&
        epsilon == other.epsilon && inputs.contentEquals(other.inputs)

/**
 * Decoded ink of the most recently used pages.
 *
 * Decoding builds a native mesh for every stroke, and the first drawing traces its outline. The editor calls
 * [preload] on background threads before it shows a page, so the main thread only looks up finished strokes.
 */
internal class PageInkCache(private val maxPages: Int = 1, private val maxStrokes: Int = Int.MAX_VALUE) {
    private class DecodedStroke(val source: StrokeEntity, val stroke: Stroke)

    private val pages = LinkedHashMap<String, Map<String, DecodedStroke>>(maxPages + 1, 0.75f, true)
    private var shownPageId: String? = null

    /** Returns the ink of the page on screen, which stays cached until another page is shown. */
    fun decode(strokes: List<StrokeEntity>): List<Stroke> {
        val pageId = strokes.firstOrNull()?.pageId ?: return emptyList()
        synchronized(pages) { shownPageId = pageId }
        val known = known(pageId)
        val decoded = strokes.map { known.find(it) ?: DecodedStroke(it, it.toInkStroke()) }
        retain(pageId, decoded)
        return decoded.map(DecodedStroke::stroke)
    }

    /** Whether a page of [strokeCount] strokes fits next to the page on screen. */
    fun hasRoomFor(strokeCount: Int): Boolean =
        synchronized(pages) { (pages[shownPageId]?.size ?: 0) + strokeCount <= maxStrokes }

    suspend fun preload(strokes: List<StrokeEntity>, parallelism: Int = 1) {
        val pageId = strokes.firstOrNull()?.pageId ?: return
        withContext(Dispatchers.Default.limitedParallelism(parallelism)) {
            val known = known(pageId)
            val decoded =
                strokes.chunked(PRELOAD_BATCH).map { batch ->
                    async {
                        batch.map { stroke ->
                            ensureActive()
                            known.find(stroke)
                                ?: DecodedStroke(stroke, stroke.toInkStroke()).also { InkPainter.prepare(it.stroke) }
                        }
                    }
                }.awaitAll().flatten()
            retain(pageId, decoded)
        }
    }

    private fun known(pageId: String): Map<String, DecodedStroke> = synchronized(pages) { pages[pageId].orEmpty() }

    private fun Map<String, DecodedStroke>.find(stroke: StrokeEntity): DecodedStroke? =
        get(stroke.id)?.takeIf { it.source.hasSameInk(stroke) }

    private fun retain(pageId: String, strokes: List<DecodedStroke>) {
        val page = strokes.associateBy { it.source.id }
        synchronized(pages) {
            pages[pageId] = page
            while (pages.size > maxPages || pages.values.sumOf { it.size } > maxStrokes) {
                pages.remove(pages.keys.firstOrNull { it != pageId && it != shownPageId } ?: break)
            }
        }
    }

    private companion object {
        const val PRELOAD_BATCH = 32
    }
}

internal fun StrokeEntity.toStrokePath(): StrokePath {
    val batch = InkCodec.decodeInputs(inputs)
    val input = StrokeInput()
    return StrokePath(id, List(batch.size) { index ->
        batch.populate(index, input)
        CanvasPoint(input.x, input.y)
    })
}

internal fun StrokeEntity.translated(dx: Float, dy: Float): StrokeEntity {
    val batch = InkCodec.decodeInputs(inputs)
    val movedInputs =
        MutableStrokeInputBatch().apply {
            repeat(batch.size) { index ->
                val input = batch[index]
                add(
                    input.toolType,
                    input.x + dx,
                    input.y + dy,
                    input.elapsedTimeMillis,
                    input.strokeUnitLengthCm,
                    input.pressure,
                    input.tiltRadians,
                    input.orientationRadians,
                )
            }
        }
    return copy(inputs = InkCodec.encodeInputs(movedInputs))
}

internal fun StrokeEntity.transformed(
    center: CanvasPoint,
    scale: Float,
    rotationRadians: Float,
): StrokeEntity {
    require(center.x.isFinite() && center.y.isFinite())
    require(scale > 0f && scale.isFinite() && rotationRadians.isFinite())
    val stroke = toInkStroke()
    val cosine = cos(rotationRadians)
    val sine = sin(rotationRadians)
    val transformedInputs =
        MutableStrokeInputBatch().apply {
            repeat(stroke.inputs.size) { index ->
                val input = stroke.inputs[index]
                val dx = (input.x - center.x) * scale
                val dy = (input.y - center.y) * scale
                val orientation =
                    if (input.hasOrientation) {
                        (input.orientationRadians + rotationRadians).normalizedOrientation()
                    } else {
                        StrokeInput.NO_ORIENTATION
                    }
                add(
                    input.toolType,
                    center.x + dx * cosine - dy * sine,
                    center.y + dx * sine + dy * cosine,
                    input.elapsedTimeMillis,
                    input.strokeUnitLengthCm.takeIf { it > 0f }?.div(scale)
                        ?: input.strokeUnitLengthCm,
                    input.pressure,
                    input.tiltRadians,
                    orientation,
                )
            }
        }
    val brush = InkCodec.createBrush(BrushKind.valueOf(brushKind), colorArgb, size * scale, epsilon)
    val encoded = InkCodec.encode(Stroke(brush, transformedInputs))
    return copy(size = encoded.size, inputs = encoded.inputs)
}

private fun Float.normalizedOrientation(): Float {
    val wrapped = this % TWO_PI
    return if (wrapped < 0f) wrapped + TWO_PI else wrapped
}

private const val TWO_PI = 6.2831855f

internal fun transformStrokeSelection(
    strokes: List<StrokeEntity>,
    selectedIds: Set<String>,
    pageWidth: Float,
    pageHeight: Float,
    scale: Float,
    rotationDegrees: Float,
): List<StrokeEntity>? {
    if (
        selectedIds.isEmpty() || scale <= 0f || !scale.isFinite() ||
            !rotationDegrees.isFinite() || pageWidth <= 0f || pageHeight <= 0f
    ) {
        return null
    }
    val rotation = rotationDegrees % 360f
    if (scale == 1f && rotation == 0f) return strokes
    val selected = strokes.filter { it.id in selectedIds }
    val points = selected.flatMap { it.toStrokePath().points }
    if (
        points.isEmpty() ||
            selected.any { it.size * scale !in MIN_TRANSFORMED_BRUSH_SIZE..MAX_STROKE_WIDTH }
    ) {
        return null
    }
    val center =
        CanvasPoint(
            (points.minOf { it.x } + points.maxOf { it.x }) / 2f,
            (points.minOf { it.y } + points.maxOf { it.y }) / 2f,
        )
    var transformed =
        selected.map { stroke ->
            stroke.transformed(center, scale, Math.toRadians(rotation.toDouble()).toFloat())
        }
    val transformedPoints = transformed.flatMap { it.toStrokePath().points }
    val minX = transformedPoints.minOf { it.x }
    val maxX = transformedPoints.maxOf { it.x }
    val minY = transformedPoints.minOf { it.y }
    val maxY = transformedPoints.maxOf { it.y }
    if (maxX - minX > pageWidth || maxY - minY > pageHeight) return null
    val dx = when {
        minX < 0f -> -minX
        maxX > pageWidth -> pageWidth - maxX
        else -> 0f
    }
    val dy = when {
        minY < 0f -> -minY
        maxY > pageHeight -> pageHeight - maxY
        else -> 0f
    }
    if (dx != 0f || dy != 0f) transformed = transformed.map { it.translated(dx, dy) }
    val transformedById = transformed.associateBy(StrokeEntity::id)
    return strokes.map { stroke -> transformedById[stroke.id] ?: stroke }
}

internal const val MIN_TRANSFORMED_BRUSH_SIZE = 0.5f

internal fun StrokeEntity.eraseSegments(
    eraser: List<CanvasPoint>,
    radius: Float,
    geometry: StrokeGeometry = StrokeGeometry(eraser),
    idFactory: () -> String,
): List<StrokeEntity> {
    require(radius > 0f)
    if (eraser.isEmpty()) return listOf(this)
    val batch = InkCodec.decodeInputs(inputs)
    val left = eraser.minOf(CanvasPoint::x) - radius
    val right = eraser.maxOf(CanvasPoint::x) + radius
    val top = eraser.minOf(CanvasPoint::y) - radius
    val bottom = eraser.maxOf(CanvasPoint::y) + radius
    val input = StrokeInput()
    var before = true
    var after = true
    var above = true
    var below = true
    for (index in 0 until batch.size) {
        batch.populate(index, input)
        before = before && input.x < left
        after = after && input.x > right
        above = above && input.y < top
        below = below && input.y > bottom
        if (!before && !after && !above && !below) break
    }
    if (before || after || above || below) return listOf(this)
    val samples = denseSamples(batch, (radius / 2f).coerceAtMost(8f))
    val mask = geometry.mask(samples.size, radius) {
        val data = FloatArray(2 * samples.size)
        samples.forEachIndexed { index, sample ->
            data[2 * index] = sample.x
            data[2 * index + 1] = sample.y
        }
        data
    }
    val erased =
        mask?.map { it.toInt() != 0 } ?: samples.map { sample ->
            val point = CanvasPoint(sample.x, sample.y)
            if (eraser.size == 1) {
                distanceSquared(point, eraser.single()) <= radius * radius
            } else {
                for (index in 1 until eraser.size) {
                    if (distanceToSegmentSquared(point, eraser[index - 1], eraser[index]) <= radius * radius) {
                        return@map true
                    }
                }
                false
            }
        }
    if (erased.none { it }) return listOf(this)
    val pieces = sampleRuns(samples, erased).filter { it.size >= 2 }
    // Pieces keep the zIndex of their stroke and are ordered by ID, so ascending IDs preserve the drawing direction.
    val ids = List(pieces.size) { idFactory() }.sorted()
    return pieces
        .mapIndexed { piece, run ->
            val inputs =
                MutableStrokeInputBatch().apply {
                    run.forEach { sample ->
                        add(
                            sample.toolType,
                            sample.x,
                            sample.y,
                            sample.elapsedTimeMillis,
                            sample.strokeUnitLengthCm,
                            sample.pressure,
                            sample.tiltRadians,
                            sample.orientationRadians,
                        )
                    }
                }
            copy(id = ids[piece], inputs = InkCodec.encodeInputs(inputs))
        }
}

private data class InkSample(
    val toolType: InputToolType,
    val x: Float,
    val y: Float,
    val elapsedTimeMillis: Long,
    val strokeUnitLengthCm: Float,
    val pressure: Float,
    val tiltRadians: Float,
    val orientationRadians: Float,
)

private fun denseSamples(inputs: StrokeInputBatch, spacing: Float): List<InkSample> {
    if (inputs.size == 0) return emptyList()
    require(inputs.size <= MAX_DENSE_SAMPLES) { "Stroke is too dense for segment erasing" }
    val lengths =
        (0 until inputs.size - 1).map { index ->
            val start = inputs[index]
            val end = inputs[index + 1]
            hypot(end.x - start.x, end.y - start.y)
        }
    val additionalBudget = (MAX_DENSE_SAMPLES - inputs.size).coerceAtLeast(1)
    val effectiveSpacing = max(spacing, lengths.sum() / additionalBudget)
    val samples = mutableListOf(inputs[0].toSample())
    repeat(inputs.size - 1) { index ->
        val start = inputs[index]
        val end = inputs[index + 1]
        val remainingSegments = inputs.size - 2 - index
        val maxSteps = (MAX_DENSE_SAMPLES - samples.size - remainingSegments).coerceAtLeast(1)
        val steps = ceil(lengths[index] / effectiveSpacing).toInt().coerceIn(1, minOf(4_096, maxSteps))
        repeat(steps) { step ->
            val progress = (step + 1f) / steps
            samples +=
                InkSample(
                    toolType = start.toolType,
                    x = lerp(start.x, end.x, progress),
                    y = lerp(start.y, end.y, progress),
                    elapsedTimeMillis =
                        (start.elapsedTimeMillis +
                                (end.elapsedTimeMillis - start.elapsedTimeMillis) * progress.toDouble())
                            .roundToLong(),
                    strokeUnitLengthCm = lerp(start.strokeUnitLengthCm, end.strokeUnitLengthCm, progress),
                    pressure = lerp(start.pressure, end.pressure, progress),
                    tiltRadians = lerp(start.tiltRadians, end.tiltRadians, progress),
                    orientationRadians = lerpOrientation(start.orientationRadians, end.orientationRadians, progress),
                )
        }
    }
    return samples
}

private fun androidx.ink.strokes.StrokeInput.toSample() =
    InkSample(
        toolType,
        x,
        y,
        elapsedTimeMillis,
        strokeUnitLengthCm,
        pressure,
        tiltRadians,
        orientationRadians,
    )

private fun sampleRuns(samples: List<InkSample>, erased: List<Boolean>): List<List<InkSample>> {
    val runs = mutableListOf<MutableList<InkSample>>()
    samples.forEachIndexed { index, sample ->
        if (!erased[index]) {
            if (index == 0 || erased[index - 1]) runs.add(mutableListOf())
            runs.last() += sample
        }
    }
    return runs
}

private fun lerp(start: Float, end: Float, progress: Float): Float = start + (end - start) * progress

private fun lerpOrientation(start: Float, end: Float, progress: Float): Float {
    if (start == StrokeInput.NO_ORIENTATION) return start
    val halfTurn = TWO_PI / 2f
    val delta = (end - start + halfTurn).normalizedOrientation() - halfTurn
    return (start + delta * progress).normalizedOrientation()
}

private const val MAX_DENSE_SAMPLES = 100_000
