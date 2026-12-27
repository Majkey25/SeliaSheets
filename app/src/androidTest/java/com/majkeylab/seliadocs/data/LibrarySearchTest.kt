package com.majkeylab.seliadocs.data

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.majkeylab.seliadocs.library.LibraryViewModel
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibrarySearchTest {
    @Test
    fun findsOnePerPageAcrossNotebooksAndLeavesOutTrash() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, SeliaDocsDatabase::class.java).build()
        var now = 0L
        val repository = SeliaDocsRepository(database, clock = { ++now })
        suspend fun notebook(title: String) = repository.createNotebook(CreateNotebookRequest(
            title, CoverColor.SAGE, CoverPattern.SOLID, PaperTemplate.BLANK, PageOrientation.PORTRAIT, false,
        ))
        try {
            val physics = notebook("Physics")
            val photoPage = repository.getPages(physics).single().id
            repository.addElement(
                photoPage, ElementDraft(ElementKind.IMAGE, 0f, 0f, 64f, 32f, text = "Osmosis photo", assetId = "photo.png"),
            )
            val chapterPage = repository.addPage(physics)
            repository.assignPageToChapter(chapterPage, repository.createChapter(physics, "OSMOSIS lab", 0))
            repository.createChapter(physics, "Osmosis without pages", 0)

            val biology = notebook("Biology")
            val textPage = repository.addPage(biology)
            repository.updatePageText(textPage, "Water moves by osmosis")
            repository.renamePage(textPage, "Osmosis")

            val trashed = notebook("Old")
            repository.updatePageText(repository.getPages(trashed).single().id, "osmosis")
            repository.setTrashed(trashed, true)

            val matches = repository.observeLibraryText(" osmosis ").first()
            assertEquals(listOf(textPage, photoPage, chapterPage), matches.map { it.pageId })
            assertEquals(listOf("Biology", "Physics", "Physics"), matches.map { it.notebookTitle })
            assertEquals(listOf(1, 0, 1), matches.map { it.pageIndex })
            assertEquals(
                listOf(textPage, chapterPage),
                repository.observeLibraryText("osmosis", includeImageOcr = false).first().map { it.pageId },
            )
            assertEquals(emptyList<LibraryTextMatch>(), repository.observeLibraryText("osm*sis").first())
            assertEquals(mapOf(physics to 2, biology to 2, trashed to 1), repository.observePageCounts().first())
            repository.setFavorite(physics, true)
            // More recent hits would crowd out the favorite if filtered after the result limit.
            repeat(50) { repository.renamePage(repository.addPage(biology), "Osmosis lab $it") }
            assertEquals(setOf(biology), repository.observeLibraryText("osmosis").first().map { it.notebookId }.toSet())
            assertEquals(53, repository.observeLibraryText("osmosis", limit = 100).first().size)
            val store = ViewModelStore()
            try {
                val assets = AssetStore(File(context.cacheDir, "library-search-" + System.nanoTime()))
                val model = LibraryViewModel(context.applicationContext as Application, repository, assets)
                InstrumentationRegistry.getInstrumentation().runOnMainSync { store.put("search", model) }
                model.setSearchOptions(images = true, favoritesOnly = false)
                model.setQuery("osmosis")
                withTimeout(10_000) {
                    model.state.first { it.morePages && it.pageMatches.size == 50 }
                    model.morePages()
                    val match = model.state.first { it.pageMatches.size == 53 }.pageMatches[50]
                    assertEquals(true, model.canOpen(match))
                    // Returning from the editor reapplies the same filters. Force a fresh Room emission.
                    model.setSearchOptions(images = true, favoritesOnly = false)
                    repository.renameNotebook(biology, "Biology notes")
                    val refreshed = model.state.first { state ->
                        state.pageMatches.any { it.notebookTitle == "Biology notes" }
                    }
                    assertEquals(53, refreshed.pageMatches.size)
                }
            } finally {
                InstrumentationRegistry.getInstrumentation().runOnMainSync { store.clear() }
            }
            assertEquals(true, repository.isActivePage(physics, photoPage))
            assertEquals(false, repository.isActivePage(biology, photoPage))
            val onlyFavorites = repository.observeLibraryText("osmosis", favoritesOnly = true)
            assertEquals(listOf(photoPage, chapterPage), onlyFavorites.first().map { it.pageId })
            withTimeout(10_000) {
                onlyFavorites.onEach { if (it.isNotEmpty()) repository.setTrashed(physics, true) }
                    .first { it.isEmpty() }
            }
            assertEquals(false, repository.isActivePage(physics, photoPage))
        } finally {
            database.close()
        }
    }
}
