package com.majkeylab.seliadocs.editor

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.random.Random
import kotlin.system.measureNanoTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class StrokeGeometryBenchmarkDeviceTest {
    @Test
    fun compareCrowdedPageGestures() {
        assumeTrue(System.getProperty("os.arch").orEmpty() in setOf("aarch64", "arm64"))
        assertTrue(StrokeKernel.available)
        val random = Random(33125)
        val page = List(300) { id ->
            StrokePath("$id", List(64) { i ->
                CanvasPoint((id % 25) * 40 + i.toFloat(), (id / 25) * 40 + random.nextFloat() * 10)
            })
        }
        for (size in listOf(120, 470)) {
            val polygon = List(120) {
                val angle = it * Math.PI / 60
                CanvasPoint(480f + (size * kotlin.math.cos(angle)).toFloat(), 240f + (size * kotlin.math.sin(angle)).toFloat())
            }
            compare("Lasso r=$size", {
                val bounds = EraserBounds(polygon)
                page.filter { it.hasMajorityInside(polygon, bounds) }.mapTo(mutableSetOf()) { it.id }
            }, { selectStrokes(polygon, page) })
        }
        val eraser = List(96) { CanvasPoint(it * 10f, it * 5f) }
        compare("Eraser", {
            val bounds = EraserBounds(eraser)
            page.filter { bounds.mayHit(it, 3f) && hitStrokePath(eraser, 3f, it) }
        }, {
            val bounds = EraserBounds(eraser)
            val geometry = StrokeGeometry(eraser)
            page.filter { bounds.mayHit(it, 3f) && requireNotNull(geometry.query(it, 3f, lasso = false)) }
        })
    }

    private fun compare(name: String, reference: () -> Any, actual: () -> Any) {
        val kotlinTimes = mutableListOf<Long>()
        val kernelTimes = mutableListOf<Long>()
        val expected = reference()
        fun sample(action: () -> Any, times: MutableList<Long>, warmup: Boolean) {
            val result: Any
            val elapsed = measureNanoTime { result = action() }
            assertEquals(expected, result)
            if (!warmup) times += elapsed
        }
        repeat(13) { index ->
            if (index % 2 == 0) {
                sample(reference, kotlinTimes, index < 4)
                sample(actual, kernelTimes, index < 4)
            } else {
                sample(actual, kernelTimes, index < 4)
                sample(reference, kotlinTimes, index < 4)
            }
        }
        val message = "$name median µs, Kotlin ${kotlinTimes.sorted()[4] / 1000}, integrated ${kernelTimes.sorted()[4] / 1000}"
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("bloodTiming", message) })
    }
}
