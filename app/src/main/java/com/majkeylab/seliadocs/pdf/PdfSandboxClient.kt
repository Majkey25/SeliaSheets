package com.majkeylab.seliadocs.pdf

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.majkeylab.seliadocs.data.MAX_PDF_IMPORT_SOURCES
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val BIND_TIMEOUT_MILLIS = 10_000L

internal data class PdfPageSize(val width: Int, val height: Int)

internal data class PdfDocumentInfo(val pages: List<PdfPageSize>, val sandboxUid: Int)

internal class PdfSandboxClient(context: Context) {
    private val application = context.applicationContext

    suspend fun searchText(file: File, pageIndex: Int, query: String): PdfSearchPageResult {
        require(pageIndex >= 0)
        val term = normalizePdfSearchQuery(query)
        if (term.isEmpty()) return PdfSearchPageResult(emptyList(), hasText = false)
        return withService(reuseFor = file) { service ->
            withContext(Dispatchers.IO) {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                    val result = service.searchText(descriptor, pageIndex, term)
                    result.requireSuccess()
                    decodePdfSearchResult(result)
                }
            }
        }
    }

    suspend fun selectText(
        file: File,
        pageIndex: Int,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
    ): PdfTextSelection? {
        require(pageIndex >= 0)
        validatePdfSelectionCoordinates(startX, startY, endX, endY)
        return withService(reuseFor = file) { service ->
            withContext(Dispatchers.IO) {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                    val result = service.selectText(descriptor, pageIndex, startX, startY, endX, endY)
                    result.requireSuccess()
                    decodePdfTextSelection(result)
                }
            }
        }
    }

    suspend fun inspect(file: File): PdfDocumentInfo = inspectMany(listOf(file)).single()

    suspend fun inspectMany(files: List<File>): List<PdfDocumentInfo> {
        require(files.size in 1..MAX_PDF_IMPORT_SOURCES)
        return withService { service ->
            withContext(Dispatchers.IO) {
                files.map { file ->
                    currentCoroutineContext().ensureActive()
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                        val result = service.inspect(descriptor)
                        result.requireSuccess()
                        val count = result.getInt(PdfProtocol.PAGE_COUNT)
                        val widths = result.getIntArray(PdfProtocol.PAGE_WIDTHS) ?: throw IOException("PDF widths missing")
                        val heights = result.getIntArray(PdfProtocol.PAGE_HEIGHTS) ?: throw IOException("PDF heights missing")
                        val sandboxUid = result.getInt(PdfProtocol.SANDBOX_UID)
                        require(count in 1..PdfProtocol.MAX_PAGES && widths.size == count && heights.size == count)
                        require(sandboxUid > 0)
                        PdfDocumentInfo(
                            pages = List(count) { index -> PdfPageSize(widths[index], heights[index]) },
                            sandboxUid = sandboxUid,
                        )
                    }
                }
            }
        }
    }

    suspend fun renderPage(file: File, pageIndex: Int, width: Int, height: Int): Bitmap =
        renderArea(file, pageIndex, PdfRenderArea(width, height))

    suspend fun renderArea(file: File, pageIndex: Int, area: PdfRenderArea): Bitmap =
        withService(reuseFor = file) { service ->
            withContext(Dispatchers.IO) {
                val root = File(application.cacheDir, "pdf-render")
                require((root.isDirectory || root.mkdirs()) && root.canWrite())
                val output = File.createTempFile("page-", ".rgba", root)
                val received = File.createTempFile("page-", ".rgba", root)
                try {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { source ->
                        ParcelFileDescriptor.open(
                            output,
                            ParcelFileDescriptor.MODE_CREATE or
                                ParcelFileDescriptor.MODE_TRUNCATE or
                                ParcelFileDescriptor.MODE_WRITE_ONLY,
                        ).use { destination ->
                            service.renderPage(
                                source, pageIndex, area.pageWidth, area.pageHeight,
                                area.left, area.top, area.width, area.height, destination,
                            ).requireSuccess()
                        }
                    }
                    readRenderedPixels(output, received, area.width, area.height)
                } finally {
                    output.delete()
                    received.delete()
                }
            }
        }

    /**
     * The sandbox is untrusted and may still hold [output] open. Shortening a mapped file crashes the reader, so
     * only a private copy of exactly the requested size is mapped.
     */
    private fun readRenderedPixels(output: File, received: File, width: Int, height: Int): Bitmap {
        val expected = width.toLong() * height * BYTES_PER_PIXEL
        return RandomAccessFile(output, "r").use { source ->
            RandomAccessFile(received, "rw").use { copy ->
                var copied = 0L
                while (copied < expected) {
                    val count = source.channel.transferTo(copied, expected - copied, copy.channel)
                    if (count <= 0L) break
                    copied += count
                }
                if (copied != expected || source.length() != expected) throw IOException("Rendered PDF page is invalid")
                val pixels = copy.channel.map(FileChannel.MapMode.READ_ONLY, 0L, expected)
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(pixels) }
            }
        }
    }

    /**
     * Starting an isolated process takes longer than rendering a page, so the sandbox stays bound for a short time
     * after a call that names its document. Each binding has its own process, and an idle one is released before
     * another document is opened.
     */
    private suspend fun <T> withService(reuseFor: File? = null, block: suspend (IPdfRenderService) -> T): T {
        val key = reuseFor?.path
        val bound = key?.let { warmService.take(it) } ?: bind()
        var healthy = false
        try {
            return block(bound.service).also { healthy = true }
        } finally {
            if (key != null && healthy) {
                warmService.keep(key, bound)
            } else {
                bound.release()
            }
        }
    }

    private suspend fun bind(): BoundService =
        withTimeoutOrNull(BIND_TIMEOUT_MILLIS) {
            suspendCancellableCoroutine { continuation ->
                val delivered = AtomicBoolean()
                val connection =
                    object : ServiceConnection {
                        private fun fail(message: String) {
                            if (!delivered.compareAndSet(false, true)) return
                            runCatching { application.unbindService(this) }
                            continuation.resumeWithException(IOException(message))
                        }

                        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                            val service = IPdfRenderService.Stub.asInterface(binder)
                            if (service == null) {
                                fail("PDF sandbox unavailable")
                                return
                            }
                            if (delivered.compareAndSet(false, true)) {
                                continuation.resume(BoundService(application, service, this))
                            }
                        }

                        override fun onServiceDisconnected(name: ComponentName?) {
                            fail("PDF sandbox disconnected while connecting")
                        }

                        override fun onBindingDied(name: ComponentName?) {
                            fail("PDF sandbox binding died while connecting")
                        }

                        override fun onNullBinding(name: ComponentName?) =
                            fail("PDF sandbox returned no binder")
                    }
                val intent = Intent(application, PdfRenderService::class.java)
                val started = try {
                    // Plain bindings to one service share a process. A unique instance name keeps documents apart.
                    application.bindIsolatedService(
                        intent, Context.BIND_AUTO_CREATE, "pdf_${nextInstance.incrementAndGet()}",
                        application.mainExecutor, connection,
                    )
                } catch (error: SecurityException) {
                    runCatching { application.unbindService(connection) }
                    throw error
                }
                if (!started) {
                    if (delivered.compareAndSet(false, true)) {
                        runCatching { application.unbindService(connection) }
                        continuation.resumeWithException(IOException("PDF sandbox could not be started"))
                    }
                    return@suspendCancellableCoroutine
                }
                continuation.invokeOnCancellation {
                    delivered.set(true)
                    runCatching { application.unbindService(connection) }
                }
            }
        } ?: throw IOException("PDF sandbox connection timed out")

    private fun android.os.Bundle.requireSuccess() {
        if (!getBoolean(PdfProtocol.SUCCESS)) {
            throw IOException(getString(PdfProtocol.ERROR) ?: PdfProtocol.ERROR_INVALID)
        }
    }

    private class BoundService(
        private val application: Context,
        val service: IPdfRenderService,
        private val connection: ServiceConnection,
    ) {
        fun isAlive(): Boolean = service.asBinder().isBinderAlive

        fun release() {
            runCatching { application.unbindService(connection) }
        }
    }

    /** Holds at most one idle sandbox. A busy one has been taken out, so a concurrent call starts its own process. */
    private class WarmService {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private var document: String? = null
        private var idle: BoundService? = null
        private var expiry: Job? = null

        @Synchronized
        fun take(key: String): BoundService? {
            expiry?.cancel()
            val candidate = idle
            idle = null
            if (candidate == null) return null
            if (document == key && candidate.isAlive()) return candidate
            candidate.release()
            return null
        }

        @Synchronized
        fun keep(key: String, bound: BoundService) {
            expiry?.cancel()
            idle?.release()
            document = key
            idle = bound
            expiry = scope.launch {
                delay(WARM_SERVICE_MILLIS)
                expire(bound)
            }
        }

        @Synchronized
        private fun expire(bound: BoundService) {
            if (idle !== bound) return
            idle = null
            bound.release()
        }
    }

    private companion object {
        const val BYTES_PER_PIXEL = 4
        const val WARM_SERVICE_MILLIS = 5_000L
        val warmService = WarmService()
        val nextInstance = AtomicLong()
    }
}

@Suppress("DEPRECATION") // Bundle.get preserves type validation on Android 10 as well.
internal fun decodePdfTextSelection(result: android.os.Bundle): PdfTextSelection? {
    val found = result.get(PdfProtocol.SELECTION_FOUND) as? Boolean ?: throw IOException("PDF selection status missing or invalid")
    if (!found) return null
    val text = result.getString(PdfProtocol.SELECTION_TEXT) ?: throw IOException("PDF selection text missing")
    val coordinates = result.getFloatArray(PdfProtocol.SELECTION_BOUNDS)
        ?: throw IOException("PDF selection bounds missing")
    if (text.length > PdfProtocol.MAX_SELECTION_TEXT || coordinates.size > PdfProtocol.MAX_SELECTION_BOUNDS * 4) {
        throw IOException(PdfProtocol.ERROR_LIMIT)
    }
    if (coordinates.size % 4 != 0) throw IOException("Invalid PDF selection bounds")
    return try {
        PdfTextSelection(
            text,
            List(coordinates.size / 4) { index ->
                val offset = index * 4
                PdfTextBounds(coordinates[offset], coordinates[offset + 1], coordinates[offset + 2], coordinates[offset + 3])
            },
            isOcr = false,
        )
    } catch (error: IllegalArgumentException) {
        throw IOException("Invalid PDF selection", error)
    }
}

@Suppress("DEPRECATION") // Type-check Binder payloads on Android 10 too.
internal fun decodePdfSearchResult(result: android.os.Bundle): PdfSearchPageResult {
    val hasText = result.get(PdfProtocol.SEARCH_HAS_TEXT) as? Boolean ?: throw IOException("PDF text status missing or invalid")
    val counts = result.getIntArray(PdfProtocol.SEARCH_MATCH_COUNTS) ?: throw IOException("PDF search match counts missing")
    val coordinates = result.getFloatArray(PdfProtocol.SEARCH_BOUNDS) ?: throw IOException("PDF search bounds missing")
    if (counts.size > PdfProtocol.MAX_SEARCH_MATCHES || coordinates.size > PdfProtocol.MAX_SELECTION_BOUNDS * 4) {
        throw IOException(PdfProtocol.ERROR_LIMIT)
    }
    val total = counts.sumOf { it.toLong() }
    if (counts.any { it <= 0 } || total * 4 != coordinates.size.toLong() || (!hasText && counts.isNotEmpty())) {
        throw IOException("Invalid PDF search shape")
    }
    return try {
        var offset = 0
        PdfSearchPageResult(counts.map { count ->
            PdfTextSearchMatch(List(count) {
                val rect = PdfTextBounds(coordinates[offset], coordinates[offset + 1], coordinates[offset + 2], coordinates[offset + 3])
                offset += 4
                rect
            }, isOcr = false)
        }, hasText)
    } catch (error: IllegalArgumentException) {
        throw IOException("Invalid PDF search bounds", error)
    }
}
