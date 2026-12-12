package com.majkeylab.seliadocs.library

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.majkeylab.seliadocs.data.AssetStore
import com.majkeylab.seliadocs.data.CoverColor
import com.majkeylab.seliadocs.data.CoverPattern
import com.majkeylab.seliadocs.data.CreateNotebookRequest
import com.majkeylab.seliadocs.data.ElementDraft
import com.majkeylab.seliadocs.data.ElementKind
import com.majkeylab.seliadocs.data.LibraryMutationGate
import com.majkeylab.seliadocs.data.NotebookEntity
import com.majkeylab.seliadocs.data.PageOrientation
import com.majkeylab.seliadocs.data.PaperTemplate
import com.majkeylab.seliadocs.data.PdfPageSpec
import com.majkeylab.seliadocs.data.SeliaDocsDatabase
import com.majkeylab.seliadocs.data.SeliaDocsRepository
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryQueryTest {
    @Test
    fun permanentDeleteRequiresTheSameTrashedNotebookAndKeepsSharedAssets() = runBlocking {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val database = Room.inMemoryDatabaseBuilder(application, SeliaDocsDatabase::class.java).build()
        val repository = SeliaDocsRepository(database, clock = { 100L })
        val request = CreateNotebookRequest(
            "Music", CoverColor.PERIWINKLE, CoverPattern.SOLID, PaperTemplate.BLANK, PageOrientation.PORTRAIT, false,
        )
        val directory = File(application.cacheDir, "library-delete-${System.nanoTime()}")
        val assets = AssetStore(directory)
        val viewModel = withContext(Dispatchers.Main.immediate) { LibraryViewModel(application, repository, assets) }
        suspend fun confirmDelete(displayed: NotebookEntity) {
            withContext(Dispatchers.Main.immediate) { viewModel.deleteNotebook(displayed) }
            // Wait for the queued database change and file cleanup to leave their shared lock.
            withTimeout(5_000) { LibraryMutationGate.withLock {} }
        }
        try {
            // Let startup remove orphans before creating the test files.
            withTimeout(5_000) { LibraryMutationGate.withLock {} }
            val book = repository.createNotebook(request)
            val other = repository.createNotebook(request.copy(title = "Other"))
            val page = repository.getPages(book).single()
            val shared = ElementDraft(ElementKind.IMAGE, 0f, 0f, 64f, 32f, assetId = "shared.png")
            repository.addElement(page.id, shared)
            repository.addElement(page.id, shared.copy(assetId = "only.png"))
            repository.addElement(repository.getPages(other).single().id, shared)
            repository.importPdf(book, "score.pdf", "Score", 10L, "a".repeat(64), listOf(PdfPageSpec(595, 842)))
            assets.prepare()
            val names = listOf("only.png", "score.pdf", "shared.png")
            names.forEach { assets.file(it).writeText("fixture") }
            repository.setTrashed(book, true)
            val beforeRestore = repository.getNotebook(book)
            repository.setTrashed(book, false)
            confirmDelete(beforeRestore)
            assertEquals(null, repository.getNotebook(book).trashedAt)
            assertEquals(names, assets.files().map { it.name })

            repository.updatePageText(page.id, "New")
            repository.setTrashed(book, true)
            confirmDelete(beforeRestore)
            assertEquals("New", repository.loadNotebook(book).blocks.single { it.pageId == page.id }.text)
            assertEquals(names, assets.files().map { it.name })
            confirmDelete(repository.getNotebook(book))
            assertEquals(listOf(other), repository.getAllNotebooks().map { it.id })
            assertEquals(listOf("shared.png"), assets.files().map { it.name })
        } finally {
            viewModel.viewModelScope.cancel()
            database.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun failedCreationPreservesQueryAndExistingNotebook() = runBlocking {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val database = Room.inMemoryDatabaseBuilder(application, SeliaDocsDatabase::class.java).build()
        val repository = SeliaDocsRepository(database)
        val request = CreateNotebookRequest(
            "Physics", CoverColor.PERIWINKLE, CoverPattern.SOLID, PaperTemplate.BLANK, PageOrientation.PORTRAIT, false,
        )
        val viewModel = LibraryViewModel(
            application,
            repository,
            AssetStore(File(application.cacheDir, "library-query-${System.nanoTime()}")),
        )
        try {
            val notebookId = repository.createNotebook(request)
            viewModel.setQuery("Physics")
            withTimeout(5_000) { viewModel.state.first { it.query == "Physics" && it.notebooks.isNotEmpty() } }
            viewModel.createNotebook(request.copy(title = ""))
            val failed = withTimeout(5_000) { viewModel.state.first { it.failed } }
            assertEquals("Physics", failed.query)
            assertEquals(listOf(notebookId), failed.notebooks.map { it.id })
            assertEquals(listOf(notebookId), repository.getAllNotebooks().map { it.id })
        } finally {
            viewModel.viewModelScope.cancel()
            database.close()
        }
    }
}
