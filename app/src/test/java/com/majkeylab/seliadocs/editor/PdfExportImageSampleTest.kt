package com.majkeylab.seliadocs.editor

import com.majkeylab.seliadocs.pdf.PdfRenderSize
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PdfExportImageSampleTest {
    @Test
    fun pdfBackgroundsUseAvailableResolutionWithoutUpscalingLongDocuments() {
        val page = PdfRenderSize(595, 842)
        val a4 = exportPdfBackgroundSizes(List(4) { page }, 0L).first()
        assertEquals(1_190, a4.width)
        assertEquals(1_684, a4.height)
        val longBook = exportPdfBackgroundSizes(List(300) { page }, 0L).first()
        assertEquals(595, longBook.width)
        assertEquals(842, longBook.height)
        val large = exportPdfBackgroundSizes(listOf(PdfRenderSize(14_400, 7_200)), 0L).single()
        assertEquals(4_096, large.width)
        assertEquals(2_048, large.height)
        val mixed = List(25) { page } + List(6) { large }
        assertEquals(mixed, exportPdfBackgroundSizes(mixed, 0L))
        assertEquals(listOf(page), exportPdfBackgroundSizes(listOf(page), 66_000_000L))
    }

    @Test
    fun captureImageBudgetIsFourMegapixelsWithoutChangingDefaultExport() {
        assertEquals(2, imageSampleSize(4_096, 4_096, 4_096, 4_096, maxPixels = 4L * 1_024 * 1_024))
        assertEquals(1, imageSampleSize(4_096, 4_096, 4_096, 4_096))
        assertEquals(1, imageSampleSize(512, 512, 512, 512, maxPixels = 4L * 1_024 * 1_024))
    }

    @Test(expected = IllegalArgumentException::class)
    fun zeroImageBudgetIsRejected() {
        imageSampleSize(100, 100, 100, 100, maxPixels = 0)
    }

    @Test
    fun manyPhotosShareTheDocumentBudget() {
        val few = imageSampleSize(4_032, 3_024, 892, 670, maxPixels = exportImagePixels(photoPixelShare(4), 446f, 335f))
        val many = imageSampleSize(4_032, 3_024, 892, 670, maxPixels = exportImagePixels(photoPixelShare(300), 446f, 335f))
        assertEquals("A few photos keep two pixels per point", 4, few)
        assertEquals("Hundreds of photos keep at least one", 8, many)
        assertTrue(300L * (4_032 / many) * (3_024 / many) <= 64L * 1_024 * 1_024)
    }

    @Test
    fun fourSmallPhotosLeaveEnoughRoomForSharpPdfText() {
        val pages = listOf(PdfRenderSize(595, 842))
        val inputs = (1..4).associate { it.toString() to PhotoBounds(4_032, 3_024, 200f, 150f) }
        val photos = planDocumentPhotos(inputs, pages).values
        assertEquals(504L * 378, photos.first().pixels)
        assertEquals(PdfRenderSize(1_190, 1_684), exportPdfBackgroundSizes(pages, photos.sumOf { it.pixels }).single())
    }

    @Test
    fun smallerPhotosLeaveRoomForLargerPhotosInTheSameNotebook() {
        val pages = List(80) { PdfRenderSize(595, 842) }
        val inputs = (1..80).associate {
            it.toString() to if (it <= 20) PhotoBounds(4_032, 3_024, 446f, 335f) else PhotoBounds(4_032, 3_024, 200f, 150f)
        }
        val photos = planDocumentPhotos(inputs, pages).values
        assertEquals(20, photos.count { it.sampleSize == 4 })
        assertEquals(60, photos.count { it.sampleSize == 8 })
    }

    @Test
    fun mixedPagesReserveSpaceForBackgroundsWithoutPenalizingASinglePhoto() {
        fun sample(photos: Int, pages: Int): Int {
            val inputs = (1..photos).associate { it.toString() to PhotoBounds(1_008, 756, 446f, 335f) }
            return planDocumentPhotos(inputs, List(pages) { PdfRenderSize(595, 842) }).values.first().sampleSize
        }
        assertEquals(2, sample(80, 80))
        assertEquals(1, sample(1, 88))
        assertEquals(1, sample(1, 150))
        assertEquals(2, sample(80, 150))
    }

    @Test
    fun largeImageUsesPowerOfTwoSample() {
        assertEquals(8, imageSampleSize(8_192, 8_192, 1_024, 1_024))
    }

    @Test
    fun smallerImageUsesFullResolution() {
        assertEquals(1, imageSampleSize(1_000, 800, 1_200, 900))
    }

    @Test
    fun pixelCeilingSamplesLargeImageEvenWhenTargetIsFourK() {
        assertEquals(2, imageSampleSize(8_000, 8_000, 4_096, 4_096))
    }

    @Test
    fun successfulRenderCompletesBeforeDestinationCopyAndDeletesTempFile() = runBlocking {
        val cache = Files.createTempDirectory("pdf-export-test-").toFile()
        val destination = ByteArrayOutputStream()
        var renderCompleted = false
        try {
            writePdfToDestination(
                cache,
                render = {
                    it.write(byteArrayOf(1, 2, 3))
                    renderCompleted = true
                },
                openDestination = {
                    assertEquals(true, renderCompleted)
                    destination
                },
                deleteDestination = { fail("Successful destination must not be deleted") },
            )

            assertArrayEquals(byteArrayOf(1, 2, 3), destination.toByteArray())
            assertEquals(emptyList<File>(), cache.listFiles().orEmpty().toList())
        } finally {
            cache.deleteRecursively()
        }
    }

    @Test
    fun failedRenderPreservesUnopenedDestinationAndDeletesTempFile() = runBlocking {
        val cache = Files.createTempDirectory("pdf-export-test-").toFile()
        var destinationOpened = false
        var destinationDeleted = false
        val expected = IllegalStateException("render failed")
        try {
            val actual =
                try {
                    writePdfToDestination(
                        cache,
                        render = { throw expected },
                        openDestination = {
                            destinationOpened = true
                            OutputStream.nullOutputStream()
                        },
                        deleteDestination = { destinationDeleted = true },
                    )
                    fail("Expected render failure")
                } catch (failure: IllegalStateException) {
                    failure
                }

            assertSame(expected, actual)
            assertFalse(destinationOpened)
            assertFalse(destinationDeleted)
            assertEquals(emptyList<File>(), cache.listFiles().orEmpty().toList())
        } finally {
            cache.deleteRecursively()
        }
    }

    @Test
    fun cancelledRenderPreservesUnopenedDestinationAndDeletesTempFile() = runBlocking {
        val cache = Files.createTempDirectory("pdf-export-test-").toFile()
        val expected = CancellationException("render cancelled")
        var destinationDeleted = false
        try {
            var actual: CancellationException? = null
            try {
                writePdfToDestination(
                    cache,
                    render = { throw expected },
                    openDestination = {
                        fail("Cancelled render must not open destination")
                        OutputStream.nullOutputStream()
                    },
                    deleteDestination = { destinationDeleted = true },
                )
                fail("Expected render cancellation")
            } catch (failure: CancellationException) {
                actual = failure
            }

            assertSame(expected, actual)
            assertFalse(destinationDeleted)
            assertEquals(emptyList<File>(), cache.listFiles().orEmpty().toList())
        } finally {
            cache.deleteRecursively()
        }
    }

    @Test
    fun jobCancelledByCompletedRenderDoesNotOpenDestination() {
        val cache = Files.createTempDirectory("pdf-export-test-").toFile()
        val job = Job()
        var destinationOpened = false
        var destinationDeleted = false
        try {
            val failure = runCatching {
                runBlocking(job) {
                    writePdfToDestination(
                        cache,
                        render = { output -> output.write(byteArrayOf(1, 2, 3)); job.cancel() },
                        openDestination = { destinationOpened = true; ByteArrayOutputStream() },
                        deleteDestination = { destinationDeleted = true },
                    )
                }
            }.exceptionOrNull()

            assertTrue(failure is CancellationException)
            assertFalse(destinationOpened)
            assertFalse(destinationDeleted)
            assertEquals(emptyList<File>(), cache.listFiles().orEmpty().toList())
        } finally {
            job.cancel()
            cache.deleteRecursively()
        }
    }

    @Test
    fun jobCancelledWhileOpeningDestinationClosesAndDeletesWithoutWriting() {
        val cache = Files.createTempDirectory("pdf-export-test-").toFile()
        val job = Job()
        var destinationClosed = false
        var destinationDeleted = false
        val destination = object : ByteArrayOutputStream() {
            override fun close() { destinationClosed = true }
        }
        try {
            val failure = runCatching {
                runBlocking(job) {
                    writePdfToDestination(
                        cache,
                        render = { it.write(byteArrayOf(1, 2, 3)) },
                        openDestination = { job.cancel(); destination },
                        deleteDestination = { destinationDeleted = true },
                    )
                }
            }.exceptionOrNull()

            assertTrue(failure is CancellationException)
            assertEquals(0, destination.size())
            assertTrue(destinationClosed)
            assertTrue(destinationDeleted)
            assertEquals(emptyList<File>(), cache.listFiles().orEmpty().toList())
        } finally {
            job.cancel()
            cache.deleteRecursively()
        }
    }

    @Test
    fun jobCancelledByFirstCopyWriteStopsAndDeletesEvenOnLastChunk() {
        for (size in listOf(3, DEFAULT_BUFFER_SIZE * 3)) {
            val cache = Files.createTempDirectory("pdf-export-test-").toFile()
            val job = Job()
            var destinationDeleted = false
            val destination = object : ByteArrayOutputStream() {
                override fun write(bytes: ByteArray, offset: Int, length: Int) {
                    super.write(bytes, offset, length)
                    job.cancel()
                }
            }
            try {
                val failure = runCatching {
                    runBlocking(job) {
                        writePdfToDestination(
                            cache,
                            render = { it.write(ByteArray(size)) },
                            openDestination = { destination },
                            deleteDestination = { destinationDeleted = true },
                        )
                    }
                }.exceptionOrNull()

                assertTrue(failure is CancellationException)
                assertEquals(minOf(size, DEFAULT_BUFFER_SIZE), destination.size())
                assertTrue(destinationDeleted)
                assertEquals(emptyList<File>(), cache.listFiles().orEmpty().toList())
            } finally {
                job.cancel()
                cache.deleteRecursively()
            }
        }
    }

    @Test
    fun jobCancelledWhenDestinationClosesDeletesCompletedCopy() {
        val cache = Files.createTempDirectory("pdf-export-test-").toFile()
        val job = Job()
        var destinationDeleted = false
        val destination = object : ByteArrayOutputStream() {
            override fun close() { job.cancel() }
        }
        try {
            val failure = runCatching {
                runBlocking(job) {
                    writePdfToDestination(
                        cache,
                        render = { it.write(byteArrayOf(1, 2, 3)) },
                        openDestination = { destination },
                        deleteDestination = { destinationDeleted = true },
                    )
                }
            }.exceptionOrNull()

            assertTrue(failure is CancellationException)
            assertTrue(destinationDeleted)
            assertEquals(emptyList<File>(), cache.listFiles().orEmpty().toList())
        } finally {
            job.cancel()
            cache.deleteRecursively()
        }
    }

    @Test
    fun failedCopyDeletesDestinationAndTempWithoutMaskingFailure() = runBlocking {
        val cache = Files.createTempDirectory("pdf-export-test-").toFile()
        val expected = IOException("copy failed")
        var destinationDeleted = false
        try {
            var actual: IOException? = null
            try {
                writePdfToDestination(
                    cache,
                    render = { it.write(byteArrayOf(1, 2, 3)) },
                    openDestination = {
                        object : OutputStream() {
                            override fun write(value: Int) = throw expected
                        }
                    },
                    deleteDestination = {
                        destinationDeleted = true
                        throw IllegalStateException("delete failed")
                    },
                )
                fail("Expected copy failure")
            } catch (failure: IOException) {
                actual = failure
            }

            assertSame(expected, actual)
            assertEquals("delete failed", actual?.suppressed?.single()?.message)
            assertEquals(true, destinationDeleted)
            assertEquals(emptyList<File>(), cache.listFiles().orEmpty().toList())
        } finally {
            cache.deleteRecursively()
        }
    }
}
