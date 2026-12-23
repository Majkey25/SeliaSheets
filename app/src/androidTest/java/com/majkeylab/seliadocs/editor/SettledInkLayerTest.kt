package com.majkeylab.seliadocs.editor

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.HandlerThread
import android.view.PixelCopy
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The cached texture must show exactly the ink that direct drawing shows, at rest and during a gesture. */
class SettledInkLayerTest {
    @get:Rule
    val scenario = ActivityScenarioRule(ComponentActivity::class.java)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var canvas: InkCanvasView
    private lateinit var activity: ComponentActivity

    @Test
    fun manyStrokesMatchTheSameStrokesDrawnInSmallGroups() {
        val strokes = strokes(120)
        show(PAGE_WIDTH, PAGE_HEIGHT, PAGE_WIDTH, PAGE_HEIGHT)
        val layered = capture { it.setStrokes(strokes, contentRevision = 1) }
        // Below the layer threshold every stroke is drawn directly, so the groups are the reference.
        val direct = strokes.chunked(20).mapIndexed { index, group ->
            capture { it.setStrokes(group, contentRevision = 2L + index) }
        }
        assertInkMatches(layered, direct)
    }

    @Test
    fun zoomedAndPannedPageShowsTheVisibleInk() {
        val strokes = strokes(120)
        val zoomedWidth = PAGE_WIDTH * 3
        val zoomedHeight = PAGE_HEIGHT * 3
        show(zoomedWidth, zoomedHeight, PAGE_WIDTH, PAGE_HEIGHT)
        val offsets = listOf(0 to 0, PAGE_WIDTH to PAGE_HEIGHT, PAGE_WIDTH * 2 to PAGE_HEIGHT * 2)
        offsets.forEachIndexed { step, (left, top) ->
            fun place(view: InkCanvasView) {
                view.x = -left.toFloat()
                view.y = -top.toFloat()
                view.setVisibleViewport(
                    PAGE_WIDTH, PAGE_HEIGHT,
                    (zoomedWidth - PAGE_WIDTH) / 2f - left, (zoomedHeight - PAGE_HEIGHT) / 2f - top,
                )
            }
            val layered = capture { place(it); it.setStrokes(strokes, contentRevision = 100L * step + 1) }
            val direct = strokes.chunked(20).mapIndexed { index, group ->
                capture { it.setStrokes(group, contentRevision = 100L * step + 2 + index) }
            }
            assertInkMatches(layered, direct)
        }
    }

    @Test
    fun strokesAddedAfterTheLayerAppearAtOnceAndStayWhenAbsorbed() {
        val strokes = strokes(121)
        show(PAGE_WIDTH, PAGE_HEIGHT, PAGE_WIDTH, PAGE_HEIGHT)
        capture { it.setStrokes(strokes.dropLast(1), contentRevision = 1) }
        val added = capture { it.setStrokes(strokes, contentRevision = 2) }
        Thread.sleep(1_000)
        val absorbed = capture { }
        assertEquals("Absorbing the new stroke changed the page", 0, differentPixels(added, absorbed))
        val whole = capture { it.setStrokes(strokes.reversed(), contentRevision = 3) }
        assertTrue("The added stroke is missing", differentPixels(added, whole) <= inkPixels(whole) / 100)
    }

    @Test
    fun inkIsStillThereAfterTheAppReturnsFromTheBackground() {
        show(PAGE_WIDTH, PAGE_HEIGHT, PAGE_WIDTH, PAGE_HEIGHT)
        val before = capture { it.setStrokes(strokes(120), contentRevision = 1) }
        assertTrue(inkPixels(before) > 500)
        scenario.scenario.moveToState(Lifecycle.State.CREATED)
        Thread.sleep(500)
        scenario.scenario.moveToState(Lifecycle.State.RESUMED)
        Thread.sleep(500)
        assertEquals(0, differentPixels(before, capture { }))
    }

    @Test
    fun removedStrokesDisappear() {
        val strokes = strokes(120)
        show(PAGE_WIDTH, PAGE_HEIGHT, PAGE_WIDTH, PAGE_HEIGHT)
        val before = capture { it.setStrokes(strokes, contentRevision = 1) }
        val after = capture { it.setStrokes(strokes.take(60), contentRevision = 2) }
        assertTrue(inkPixels(after) < inkPixels(before) * 3 / 4)
        assertEquals(0, inkPixels(capture { it.setStrokes(emptyList(), contentRevision = 3) }))
    }

    @Test
    fun zoomingOutDuringAGestureNeverLeavesInkBlank() {
        val strokes = strokes(120)
        val zoomedWidth = PAGE_WIDTH * 4
        val zoomedHeight = PAGE_HEIGHT * 4
        show(zoomedWidth, zoomedHeight, PAGE_WIDTH, PAGE_HEIGHT)
        capture { view ->
            view.x = -(zoomedWidth - PAGE_WIDTH) / 2f
            view.y = -(zoomedHeight - PAGE_HEIGHT) / 2f
            view.setVisibleViewport(PAGE_WIDTH, PAGE_HEIGHT, 0f, 0f)
            view.setStrokes(strokes, contentRevision = 1)
        }
        // The same view shrunk by a gesture must fill in the parts of the page that come into view.
        val gesture = capture { view ->
            view.scaleX = 0.25f
            view.scaleY = 0.25f
            view.setLiveViewport(0.25f, 0f, 0f)
        }
        capture { view ->
            view.scaleX = 1f
            view.scaleY = 1f
            view.x = 0f
            view.y = 0f
            view.layoutParams = FrameLayout.LayoutParams(PAGE_WIDTH, PAGE_HEIGHT)
        }
        Thread.sleep(400)
        val settled = capture { }
        val columns = 8
        val rows = 10
        repeat(columns * rows) { cell ->
            val area = Rect(
                cell % columns * PAGE_WIDTH / columns, cell / columns * PAGE_HEIGHT / rows,
                (cell % columns + 1) * PAGE_WIDTH / columns, (cell / columns + 1) * PAGE_HEIGHT / rows,
            )
            val expected = inkPixels(settled, area)
            if (expected > 40) {
                assertTrue("Ink is missing in $area during the gesture", inkPixels(gesture, area) > expected / 2)
            }
        }
    }

    @Test
    fun regionStaysOnThePageAndWithinTheTexture() {
        val region = Rect()
        settledInkRegion(RectF(0f, 0f, 595f, 842f), 595f, 842f, 2f, 2f, 16_384, region)
        assertEquals(Rect(0, 0, 1_190, 1_684), region)
        settledInkRegion(RectF(200f, 300f, 400f, 500f), 595f, 842f, 5f, 5f, 16_384, region)
        assertTrue(region.contains(1_000, 1_500) && region.contains(1_999, 2_499))
        assertTrue(region.left >= 0 && region.top >= 0 && region.right <= 2_975 && region.bottom <= 4_210)
        settledInkRegion(RectF(0f, 0f, 595f, 842f), 595f, 842f, 20f, 20f, 4_096, region)
        assertTrue(region.width() <= 4_096 && region.height() <= 4_096)
    }

    private fun strokes(count: Int): List<Stroke> = List(count) { index ->
        val batch = MutableStrokeInputBatch()
        val left = 20f + index % 10 * 55f
        val top = 30f + index / 10 * 60f
        repeat(24) { point ->
            batch.add(
                InputToolType.STYLUS, left + point * 1.8f, top + 14f * sin(index + point / 3f), point * 6L,
                0.035f, 0.4f, 0.4f, 1f,
            )
        }
        Stroke(InkCodec.createBrush(BrushKind.RESPONSIVE_PEN, Color.BLACK, 3f), batch)
    }

    private fun show(width: Int, height: Int, viewportWidth: Int, viewportHeight: Int) {
        scenario.scenario.onActivity { current ->
            activity = current
            canvas = InkCanvasView(current).apply { setPageSize(595, 842) }
            val viewport = FrameLayout(current).apply {
                setBackgroundColor(Color.WHITE)
                clipChildren = true
                addView(canvas, FrameLayout.LayoutParams(width, height))
            }
            current.setContentView(
                FrameLayout(current).apply { addView(viewport, FrameLayout.LayoutParams(viewportWidth, viewportHeight)) },
            )
        }
        instrumentation.waitForIdleSync()
    }

    private fun capture(change: (InkCanvasView) -> Unit): Bitmap {
        scenario.scenario.onActivity { change(canvas) }
        instrumentation.waitForIdleSync()
        // One frame applies the change and the next one proves that it reached the screen.
        repeat(3) {
            val drawn = CountDownLatch(1)
            scenario.scenario.onActivity { canvas.postOnAnimation(drawn::countDown) }
            assertTrue(drawn.await(5, TimeUnit.SECONDS))
        }
        val thread = HandlerThread("pixel-copy").apply { start() }
        val bitmap = Bitmap.createBitmap(PAGE_WIDTH, PAGE_HEIGHT, Bitmap.Config.ARGB_8888)
        val copied = CountDownLatch(1)
        var result = -1
        try {
            scenario.scenario.onActivity { current ->
                val location = IntArray(2)
                (canvas.parent as FrameLayout).getLocationInWindow(location)
                val area = Rect(location[0], location[1], location[0] + PAGE_WIDTH, location[1] + PAGE_HEIGHT)
                PixelCopy.request(current.window, area, bitmap, { result = it; copied.countDown() }, Handler(thread.looper))
            }
            assertTrue(copied.await(5, TimeUnit.SECONDS))
        } finally {
            thread.quitSafely()
        }
        assertEquals(PixelCopy.SUCCESS, result)
        return bitmap
    }

    private fun assertInkMatches(layered: Bitmap, direct: List<Bitmap>) {
        val actual = layered.pixels()
        val expected = IntArray(actual.size) { 255 }
        direct.forEach { part ->
            part.pixels().forEachIndexed { index, value -> expected[index] = minOf(expected[index], value) }
        }
        val ink = expected.count { it < 128 }
        assertTrue("The reference has no ink", ink > 500)
        val different = actual.indices.count { abs(actual[it] - expected[it]) > 48 }
        assertTrue("$different of $ink ink pixels differ", different <= ink / 100)
    }

    private fun differentPixels(first: Bitmap, second: Bitmap): Int {
        val left = first.pixels()
        val right = second.pixels()
        return left.indices.count { abs(left[it] - right[it]) > 48 }
    }

    private fun inkPixels(bitmap: Bitmap, area: Rect = Rect(0, 0, bitmap.width, bitmap.height)): Int {
        val pixels = IntArray(area.width() * area.height())
        bitmap.getPixels(pixels, 0, area.width(), area.left, area.top, area.width(), area.height())
        return pixels.count { Color.red(it) < 160 }
    }

    private fun Bitmap.pixels(): IntArray =
        IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
            .also { values -> values.indices.forEach { values[it] = Color.red(values[it]) } }

    private companion object {
        const val PAGE_WIDTH = 595
        const val PAGE_HEIGHT = 842
    }
}
