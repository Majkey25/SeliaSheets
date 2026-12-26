package com.majkeylab.seliadocs.editor

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class StrokeGeometryDeviceTest {
    @Test
    fun denseStrokesMatchKotlinAcrossLassoSweepAndSegmentErasing() {
        assumeTrue(System.getProperty("os.arch").orEmpty() in setOf("aarch64", "arm64"))
        assertTrue("The arm64 build must load the Blood kernel", StrokeKernel.available)
        val random = Random(21837)
        fun path(size: Int) = List(size) {
            CanvasPoint(random.nextInt(64).toFloat(), random.nextInt(64).toFloat())
        }
        // The native lasso processes up to 64 samples in each parity mask.
        val sizes = listOf(41, 63, 64, 65, 129)
        repeat(128) { test ->
            val gesture = path(17)
            val stroke = StrokePath("test", path(sizes[test % sizes.size]))
            val radius = (test % 6) / 4f
            val geometry = StrokeGeometry(gesture)
            val expected = stroke.points.count { it.inside(gesture) } > stroke.points.size / 2
            assertEquals(expected, geometry.query(stroke, 0f, lasso = true))
            assertEquals(hitStrokePath(gesture, radius, stroke), geometry.query(stroke, radius, lasso = false))
            val mask = requireNotNull(geometry.mask(stroke.points.size, radius) {
                stroke.points.flatMap { listOf(it.x, it.y) }.toFloatArray()
            })
            for ((i, p) in stroke.points.withIndex()) {
                assertEquals(hitStroke(p, radius, StrokePath("gesture", gesture)), mask[i].toInt() != 0)
            }
        }
        val brush = StrokeGeometry(List(32) { CanvasPoint(it.toFloat(), 0f) })
        for (y in listOf(1f, 1.00001f, 40f)) {
            val stroke = StrokePath("line", List(32) { CanvasPoint(it.toFloat(), y) })
            assertEquals(y <= 1f, brush.query(stroke, 1f, lasso = false))
        }
        assertEquals(0, StrokeKernel.evaluate(floatArrayOf(1f), floatArrayOf(1f, 2f), 1f, false, null))
    }
}
