package com.majkeylab.seliadocs.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokeHitTestTest {
    @Test
    fun cachedInputsSurviveReloadButNeverAStrokeTransformation() {
        val cache = StrokePathCache(capacity = 34)
        var decodes = 0
        fun get(id: String, x: Int) = cache.get(id, byteArrayOf(x.toByte())) {
            decodes++
            StrokePath(id, listOf(CanvasPoint(x.toFloat(), 0f)))
        }
        get("a", 1)
        get("b", 2)
        get("a", 1)
        assertEquals(2, decodes)
        assertEquals(4f, get("a", 4).points.first().x)
        get("c", 1)
        get("a", 4)
        assertEquals(4, decodes)
        get("b", 2)
        assertEquals(5, decodes)
    }

    @Test
    fun boundingCheckPreservesCrossingsAndExactRadiusContacts() {
        val eraser = listOf(CanvasPoint(5f, 0f), CanvasPoint(5f, 10f))
        val bounds = EraserBounds(eraser)
        val cross = StrokePath("a", listOf(CanvasPoint(-20f, 5f), CanvasPoint(30f, 5f)))
        assertTrue(bounds.mayHit(cross, 0f))
        assertTrue(bounds.mayHit(StrokePath("b", listOf(CanvasPoint(7f, 2f))), 2f))
        assertFalse(bounds.mayHit(StrokePath("c", listOf(CanvasPoint(7.01f, 2f))), 2f))
    }

    @Test
    fun crowdedPageSkipsDistantStrokesWithoutChangingHitsOrLassoMajority() {
        val eraser = List(48) { CanvasPoint(50f, it.toFloat()) }
        val bounds = EraserBounds(eraser)
        val page = List(1_000) { i ->
            StrokePath("$i", List(20) { CanvasPoint((i % 100).toFloat(), (i / 100 * 20 + it).toFloat()) })
        }
        val expected = page.filter { hitStrokePath(eraser, 1f, it) }
        val candidates = page.filter { bounds.mayHit(it, 1f) }
        assertEquals(9, candidates.size)
        assertEquals(expected, candidates.filter { hitStrokePath(eraser, 1f, it) })
        val selected = page.filter { stroke -> stroke.points.count { it.inside(square) } > stroke.points.size / 2 }
        assertEquals(selected.map { it.id }.toSet(), selectStrokes(square, page))
    }

    private val square =
        listOf(
            CanvasPoint(0f, 0f),
            CanvasPoint(10f, 0f),
            CanvasPoint(10f, 10f),
            CanvasPoint(0f, 10f),
        )

    @Test
    fun lassoSelectsStrokeWithMajorityInside() {
        val inside = StrokePath("inside", listOf(CanvasPoint(2f, 2f), CanvasPoint(8f, 8f)))
        val outside = StrokePath("outside", listOf(CanvasPoint(12f, 2f), CanvasPoint(14f, 8f)))
        val neighbor = StrokePath("neighbor", listOf(CanvasPoint(9f, 4f), CanvasPoint(24f, 4f)))

        assertEquals(setOf("inside"), selectStrokes(square, listOf(inside, outside, neighbor)))
    }

    @Test
    fun eraserUsesDistanceToStrokeSegments() {
        val stroke = StrokePath("line", listOf(CanvasPoint(0f, 0f), CanvasPoint(10f, 0f)))

        assertTrue(hitStroke(CanvasPoint(5f, 1f), 2f, stroke))
        assertFalse(hitStroke(CanvasPoint(5f, 3f), 2f, stroke))
    }

    @Test
    fun fastEraserCrossingHitsSparseStrokeSegment() {
        val stroke = StrokePath("line", listOf(CanvasPoint(0f, 50f), CanvasPoint(100f, 50f)))
        val eraser = listOf(CanvasPoint(50f, 0f), CanvasPoint(50f, 100f))

        assertTrue(hitStrokePath(eraser, 1f, stroke))
    }

    @Test
    fun eraserChecksLastSegmentOfMultiPointPaths() {
        val stroke = StrokePath("corner", listOf(CanvasPoint(0f, 0f), CanvasPoint(10f, 0f), CanvasPoint(10f, 10f)))
        val eraser = listOf(CanvasPoint(20f, 20f), CanvasPoint(20f, 5f), CanvasPoint(5f, 5f))

        assertTrue(hitStroke(CanvasPoint(10f, 5f), 0f, stroke))
        assertTrue(hitStrokePath(eraser, 0f, StrokePath("point", listOf(CanvasPoint(10f, 5f)))))
        assertTrue(hitStrokePath(eraser, 0f, stroke))
        assertFalse(hitStrokePath(eraser, 0f, StrokePath("miss", listOf(CanvasPoint(10f, 6f)))))
    }
}
