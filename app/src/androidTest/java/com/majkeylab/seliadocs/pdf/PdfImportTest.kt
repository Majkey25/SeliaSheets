package com.majkeylab.seliadocs.pdf

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Process
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.majkeylab.seliadocs.data.AssetStore
import com.majkeylab.seliadocs.data.CoverColor
import com.majkeylab.seliadocs.data.CoverPattern
import com.majkeylab.seliadocs.data.CreateNotebookRequest
import com.majkeylab.seliadocs.data.PageMode
import com.majkeylab.seliadocs.data.PageOrientation
import com.majkeylab.seliadocs.data.PaperTemplate
import com.majkeylab.seliadocs.data.SeliaDocsDatabase
import com.majkeylab.seliadocs.data.SeliaDocsRepository
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfImportTest {
    private lateinit var application: Application
    private lateinit var database: SeliaDocsDatabase
    private lateinit var repository: SeliaDocsRepository
    private lateinit var root: File
    private lateinit var assets: AssetStore
    private lateinit var sandbox: PdfSandboxClient

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        database =
            Room.inMemoryDatabaseBuilder(application, SeliaDocsDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        var nextId = 0
        repository = SeliaDocsRepository(database, clock = { 1_000L }, idFactory = { "id-${nextId++}" })
        root = File(application.cacheDir, "pdf-import-${System.nanoTime()}")
        assets = AssetStore(root)
        sandbox = PdfSandboxClient(application)
    }

    @After
    fun tearDown() {
        database.close()
        root.deleteRecursively()
    }

    @Test
    fun validPdfCreatesBackedPagesAndRendersInSandbox() = runBlocking {
        val notebookId = repository.createNotebook(request())
        val source = File(application.cacheDir, "source-${System.nanoTime()}.pdf")
        createPdf(source)
        try {
            val importer = PdfImporter(application.contentResolver, assets, repository, sandbox, idFactory = { "asset" })

            val imported = importer.import(notebookId, Uri.fromFile(source))

            assertEquals(2, imported.pageCount)
            val pdfSource = repository.getPdfSources(notebookId).single()
            val pages = repository.getPages(notebookId).filter { it.pdfSourceId == pdfSource.id }
            assertEquals(listOf(0, 1), pages.map { it.pdfPageIndex })
            assertTrue(pages.all { it.pageMode == PageMode.PDF.name })
            val installed = assets.requireFile(pdfSource.assetId)
            val inspected = sandbox.inspect(installed)
            assertTrue(inspected.sandboxUid != application.applicationInfo.uid)
            val bitmap = sandbox.renderPage(installed, 0, 240, 320)
            try {
                assertEquals(240, bitmap.width)
                assertEquals(320, bitmap.height)
                assertTrue((0 until bitmap.width step 8).any { x ->
                    (0 until bitmap.height step 8).any { y -> bitmap.getPixel(x, y) != Color.WHITE }
                })
            } finally {
                bitmap.recycle()
            }
        } finally {
            source.delete()
        }
    }

    @Test
    fun renderedAreaMatchesTheSamePartOfTheWholePage() = runBlocking {
        val source = File(application.cacheDir, "area-${System.nanoTime()}.pdf")
        createPdf(source)
        try {
            val whole = sandbox.renderPage(source, 0, 480, 640)
            val area = sandbox.renderArea(source, 0, PdfRenderArea(480, 640, left = 40, top = 30, width = 320, height = 400))
            assertEquals(320 to 400, area.width to area.height)
            var ink = 0
            var different = 0
            for (y in 0 until area.height) for (x in 0 until area.width) {
                val expected = Color.red(whole.getPixel(x + 40, y + 30))
                if (expected < 128) ink++
                if (kotlin.math.abs(expected - Color.red(area.getPixel(x, y))) > 64) different++
            }
            assertTrue("The area has no page content", ink > 20)
            assertTrue("$different pixels differ for $ink ink pixels", different <= ink / 4)
            val outside = runCatching { sandbox.renderArea(source, 0, PdfRenderArea(480, 640, 400, 0, 100, 100)) }
            assertTrue(outside.isFailure)
        } finally {
            source.delete()
        }
    }

    @Test
    fun overlappingDocumentsNeverShareASandboxProcess() = runBlocking {
        val sources = List(2) { File(application.cacheDir, "isolated-$it-${System.nanoTime()}.pdf").also(::createPdf) }
        try {
            sandbox.renderPage(sources[0], 0, 120, 160)
            val processes = sources.map { source -> async { sandbox.inspect(source).sandboxUid } }.awaitAll()
            assertEquals(2, processes.toSet().size)
        } finally {
            sources.forEach(File::delete)
        }
    }

    @Test
    fun corruptPdfLeavesNotebookAndAssetsUnchanged() = runBlocking {
        val notebookId = repository.createNotebook(request())
        val source = File(application.cacheDir, "corrupt-${System.nanoTime()}.pdf")
        source.writeText("%PDF-not really a PDF")
        try {
            val importer = PdfImporter(application.contentResolver, assets, repository, sandbox)

            val failure = runCatching { importer.import(notebookId, Uri.fromFile(source)) }.exceptionOrNull()

            assertTrue(failure != null)
            assertTrue(repository.getPdfSources(notebookId).isEmpty())
            assertEquals(1, repository.getPages(notebookId).size)
            assertTrue(assets.files().isEmpty())
        } finally {
            source.delete()
        }
    }

    @Test
    fun cancellationAfterDatabaseCommitKeepsTheReferencedPdfAsset() = runBlocking {
        database.close()
        val importJob = Job()
        val cancelledAfterCommit = AtomicBoolean()
        database = Room.inMemoryDatabaseBuilder(application, SeliaDocsDatabase::class.java)
            .openHelperFactory(object : SupportSQLiteOpenHelper.Factory {
                override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
                    val helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
                    fun monitor(delegate: SupportSQLiteDatabase): SupportSQLiteDatabase =
                        object : SupportSQLiteDatabase by delegate {
                            override fun endTransaction() {
                                delegate.endTransaction()
                                if (!delegate.inTransaction() && delegate.query("SELECT COUNT(*) FROM pdf_sources").use {
                                        it.moveToFirst() && it.getInt(0) > 0
                                    } && cancelledAfterCommit.compareAndSet(false, true)) {
                                    // Cancel only after SQLite has committed; Room still has to resume its caller.
                                    importJob.cancel()
                                }
                            }
                        }
                    return object : SupportSQLiteOpenHelper by helper {
                        override val writableDatabase: SupportSQLiteDatabase get() = monitor(helper.writableDatabase)
                        override val readableDatabase: SupportSQLiteDatabase get() = monitor(helper.readableDatabase)
                    }
                }
            })
            .build()
        repository = SeliaDocsRepository(database)
        val book = repository.createNotebook(request())
        val anchor = repository.getPages(book).single().id
        val source = File(application.cacheDir, "cancel-import-${System.nanoTime()}.pdf")
        createPdf(source)
        try {
            val importer = PdfImporter(application.contentResolver, assets, repository, sandbox)
            val importing = CoroutineScope(Dispatchers.IO + importJob).async {
                importer.import(book, Uri.fromFile(source), afterPageId = anchor)
            }
            val failure = runCatching { importing.await() }.exceptionOrNull()
            importing.join()

            assertTrue("Cancellation must happen after the actual SQLite commit", cancelledAfterCommit.get())
            assertTrue(failure is CancellationException)
            val pdf = repository.getPdfSources(book).single()
            val pages = repository.getPages(book)
            assertEquals(listOf(0, 1, 2), pages.map { it.pageIndex })
            assertEquals(listOf(0, 1), pages.filter { it.pdfSourceId == pdf.id }.map { it.pdfPageIndex })
            val installed = assets.requireFile(pdf.assetId)
            assertEquals(2, sandbox.inspect(installed).pages.size)
            assertEquals(listOf(installed.name), assets.files().map { it.name })
        } finally {
            importJob.cancel()
            source.delete()
        }
    }

    @Test
    fun rejectedBindingAndSecurityFailureReleaseConnection() = runBlocking {
        for (denied in listOf(false, true)) {
            var unbindCount = 0
            val rejection = SecurityException("Binding denied")
            val context = object : ContextWrapper(application) {
                override fun getApplicationContext(): Context = this
                override fun bindIsolatedService(
                    service: Intent, flags: Int, instanceName: String, executor: Executor, connection: ServiceConnection,
                ): Boolean {
                    if (denied) throw rejection
                    return false
                }
                override fun unbindService(connection: ServiceConnection) { unbindCount++ }
            }
            val failure = runCatching {
                PdfSandboxClient(context).inspect(File(application.cacheDir, "unused.pdf"))
            }.exceptionOrNull()
            if (denied) {
                assertSame(rejection, failure)
            } else {
                assertTrue(failure is IOException)
                assertEquals("PDF sandbox could not be started", failure?.message)
            }
            assertEquals(1, unbindCount)
        }
    }

    @Test
    fun bindingDeathFailsPendingClientAndUnbinds() = runBlocking {
        val unbound = AtomicBoolean()
        val context =
            object : ContextWrapper(application) {
                override fun getApplicationContext(): Context = this

                override fun bindIsolatedService(
                    service: Intent, flags: Int, instanceName: String, executor: Executor, connection: ServiceConnection,
                ): Boolean {
                    connection.onBindingDied(ComponentName(packageName, PdfRenderService::class.java.name))
                    return true
                }

                override fun unbindService(connection: ServiceConnection) {
                    unbound.set(true)
                }
            }

        val failure =
            runCatching {
                PdfSandboxClient(context).inspect(File(application.cacheDir, "unused.pdf"))
            }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertEquals("PDF sandbox binding died while connecting", failure?.message)
        assertTrue(unbound.get())
    }

    @Test
    fun pdfWatchdogExpiresWhileOperationIsStillRunning() {
        val scheduler = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
        val expired = CountDownLatch(1)
        try {
            val result = withPdfOperationDeadline(scheduler, 20, expired::countDown) {
                assertTrue("Watchdog must run independently of the blocked operation", expired.await(2, TimeUnit.SECONDS))
                "finished"
            }
            assertEquals("finished", result)
            assertTrue(scheduler.queue.isEmpty())
        } finally {
            scheduler.shutdownNow()
        }
    }

    @Test
    fun pdfWatchdogIsRemovedAfterSuccessAndFailure() {
        val scheduler = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
        val expired = AtomicBoolean()
        val expectedFailure = IOException("PDF operation failed")
        try {
            listOf(false, true).forEach { fail ->
                val result = runCatching {
                    withPdfOperationDeadline(scheduler, 30_000, { expired.set(true) }) {
                        if (fail) throw expectedFailure
                        "finished"
                    }
                }
                if (fail) assertSame(expectedFailure, result.exceptionOrNull())
                else assertEquals("finished", result.getOrThrow())
                assertTrue("Finished operation must not retain an alarm", scheduler.queue.isEmpty())
                assertFalse(expired.get())
            }
        } finally {
            scheduler.shutdownNow()
        }
    }

    @Test
    fun pdfServiceIsConfinedToItsNonExportedIsolatedProcess() {
        val info = application.packageManager.getServiceInfo(ComponentName(application, PdfRenderService::class.java), 0)
        assertFalse(info.exported)
        assertTrue(info.flags and ServiceInfo.FLAG_ISOLATED_PROCESS != 0)
        assertFalse(Process.isIsolated())
        val service = PdfRenderService()
        try {
            assertEquals("Renderer must reject binding in the app process", null, service.onBind(null))
        } finally {
            service.onDestroy()
        }
    }

    private fun createPdf(file: File) {
        val document = PdfDocument()
        try {
            listOf(595 to 842, 842 to 595).forEachIndexed { index, (width, height) ->
                val page = document.startPage(PdfDocument.PageInfo.Builder(width, height, index + 1).create())
                page.canvas.drawRect(40f, 50f, 300f, 180f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK })
                document.finishPage(page)
            }
            file.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
    }

    private fun request() =
        CreateNotebookRequest(
            "PDF notebook",
            CoverColor.PERIWINKLE,
            CoverPattern.SOLID,
            PaperTemplate.RULED,
            PageOrientation.PORTRAIT,
            false,
        )
}
