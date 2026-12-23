package com.majkeylab.seliadocs.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageViewportTest {
    @Test
    fun revealMatchKeepsZoomAndClampsPageEdges() {
        val middle = revealPagePoint(PageViewport(2f, 200f, 300f), 0.6f, 0.4f, 500f, 700f, 500f, 700f)
        assertEquals(2f, middle.zoom)
        assertEquals(-100f, middle.panX, 0.001f)
        assertEquals(140f, middle.panY, 0.001f)
        val corner = revealPagePoint(PageViewport(2f), 1f, 1f, 500f, 700f, 500f, 700f)
        assertEquals(-250f, corner.panX, 0.001f)
        assertEquals(-350f, corner.panY, 0.001f)
        val fitted = revealPagePoint(PageViewport(), 1f, 1f, 500f, 700f, 500f, 700f)
        assertEquals(1f, fitted.zoom, 0f)
        assertEquals(0f, fitted.panX, 0f)
        assertEquals(0f, fitted.panY, 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun revealRejectsNonFinitePoint() {
        revealPagePoint(PageViewport(), Float.NaN, 0.5f, 500f, 700f, 500f, 700f)
    }

    @Test
    fun gestureChangesOnlyTheLiveViewportUntilItSettles() {
        val state = PageViewportState(PageViewport(zoom = 2f, panX = 10f))
        state.follow(PageViewport(zoom = 3f, panX = 25f))
        assertEquals(PageViewport(zoom = 2f, panX = 10f), state.settled)
        assertEquals(1.5f, state.liveZoomRatio, 0.001f)
        state.settle()
        assertEquals(PageViewport(zoom = 3f, panX = 25f), state.settled)
        assertEquals(1f, state.liveZoomRatio, 0f)
    }

    @Test
    fun sharpPdfAreaCoversTheVisiblePartOfAZoomedPage() {
        assertEquals(null, visiblePdfArea(PageViewport(), 500f, 700f, 500f, 700f))
        val middle = requireNotNull(visiblePdfArea(PageViewport(zoom = 3f), 500f, 700f, 500f, 700f))
        assertEquals(1_500 to 2_100, middle.pageWidth to middle.pageHeight)
        assertTrue(middle.left in 400..500 && middle.left + middle.width in 1_000..1_100)
        assertTrue(middle.top in 600..700 && middle.top + middle.height in 1_400..1_500)
        val corner = requireNotNull(visiblePdfArea(PageViewport(3f, 500f, 700f), 500f, 700f, 500f, 700f))
        assertEquals(0 to 0, corner.left to corner.top)
        assertTrue(corner.width >= 500 && corner.height >= 700 && corner.isAllowed())
    }

    @Test
    fun zoomKeepsGestureFocusStable() {
        val result =
            updatePageViewport(
                current = PageViewport(),
                zoomChange = 2f,
                gesturePanX = 0f,
                gesturePanY = 0f,
                focusFromCenterX = 100f,
                focusFromCenterY = -50f,
                viewportWidth = 500f,
                viewportHeight = 700f,
                pageWidth = 500f,
                pageHeight = 700f,
            )

        assertEquals(2f, result.zoom)
        assertEquals(-100f, result.panX)
        assertEquals(50f, result.panY)
    }

    @Test
    fun panIsClampedToScaledPageBounds() {
        val result =
            updatePageViewport(
                current = PageViewport(zoom = 2f),
                zoomChange = 1f,
                gesturePanX = 10_000f,
                gesturePanY = -10_000f,
                focusFromCenterX = 0f,
                focusFromCenterY = 0f,
                viewportWidth = 500f,
                viewportHeight = 700f,
                pageWidth = 500f,
                pageHeight = 700f,
            )

        assertEquals(250f, result.panX)
        assertEquals(-350f, result.panY)
    }

    @Test
    fun fitWidthNeverShrinksOrExceedsMaximumZoom() {
        assertEquals(1f, fitPageWidth(400f, 500f).zoom)
        assertEquals(2f, fitPageWidth(1_000f, 500f).zoom)
        assertEquals(5f, fitPageWidth(10_000f, 500f).zoom)
    }

    @Test
    fun inputCoordinateUsesMeasuredViewSize() {
        assertEquals(600f, viewportCoordinateToPage(300f, 500f, 1_000f), 0.001f)
        assertEquals(
            300f,
            viewportCoordinateToPage(
                coordinate = 300f,
                viewSize = 1_000f,
                pageSize = 1_000f,
            ),
            0.001f,
        )
        assertEquals(
            200f,
            viewportCoordinateToPage(
                coordinate = 200f,
                viewSize = 1_000f,
                pageSize = 1_000f,
            ),
            0.001f,
        )
    }

    @Test
    fun pageTransitionDirectionMatchesPageOrder() {
        assertEquals(1, pageTransitionDirection(1, 2))
        assertEquals(-1, pageTransitionDirection(2, 1))
        assertEquals(0, pageTransitionDirection(2, 2))
    }

    @Test
    fun overlayOwnershipBlocksViewportUpdates() {
        assertFalse(
            canUpdatePageViewport(
                hasStylus = false,
                overlayOwned = true,
                touchCount = 2,
                fingerDrawing = false,
            ),
        )
        assertTrue(
            canUpdatePageViewport(
                hasStylus = false,
                overlayOwned = false,
                touchCount = 2,
                fingerDrawing = false,
            ),
        )
    }
}
