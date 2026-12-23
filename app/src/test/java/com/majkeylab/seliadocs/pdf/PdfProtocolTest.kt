package com.majkeylab.seliadocs.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfProtocolTest {
    @Test
    fun renderAreaMustStayInsideThePageAndTheLimits() {
        assertTrue(PdfRenderArea(1_000, 2_000).run { isWholePage && isAllowed() })
        assertTrue(PdfRenderArea(20_000, 28_000, 19_000, 27_000, 1_000, 1_000).isAllowed())
        assertFalse(PdfRenderArea(1_000, 2_000, 1, 0, 1_000, 2_000).isAllowed())
        assertFalse(PdfRenderArea(1_000, 2_000, -1, 0, 100, 100).isAllowed())
        assertFalse(PdfRenderArea(1_000, 2_000, 0, 0, 0, 100).isAllowed())
        assertFalse(PdfRenderArea(1_000, 2_000, Int.MAX_VALUE, 0, 100, 100).isAllowed())
        assertFalse(PdfRenderArea(4_097, 100).isAllowed())
        assertFalse(PdfRenderArea(40_000, 40_000, 0, 0, 100, 100).isAllowed())
    }

    @Test
    fun captureLimitDoesNotLowerDefaultPdfExportResolution() {
        assertEquals(PdfRenderSize(2_048, 1_024), fitPdfRenderSize(14_400, 7_200, maxDimension = 2_048))
        assertEquals(PdfRenderSize(4_096, 2_048), fitPdfRenderSize(14_400, 7_200))
    }

    @Test(expected = IllegalArgumentException::class)
    fun zeroRenderLimitIsRejected() {
        fitPdfRenderSize(595, 842, maxDimension = 0)
    }

    @Test
    fun renderSizeFitsSandboxLimitsWithoutChangingAspectRatio() {
        assertEquals(PdfRenderSize(595, 842), fitPdfRenderSize(595, 842))
        assertEquals(PdfRenderSize(4_096, 2_048), fitPdfRenderSize(14_400, 7_200))
    }
}
