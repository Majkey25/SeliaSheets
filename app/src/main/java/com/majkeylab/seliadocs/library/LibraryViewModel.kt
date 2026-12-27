package com.majkeylab.seliadocs.library

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.majkeylab.seliadocs.data.AssetStore
import com.majkeylab.seliadocs.data.CreateNotebookRequest
import com.majkeylab.seliadocs.data.LibraryMutationGate
import com.majkeylab.seliadocs.data.LIBRARY_SEARCH_LIMIT
import com.majkeylab.seliadocs.data.NotebookEntity
import com.majkeylab.seliadocs.data.SEARCH_QUERY_MAX_LENGTH
import com.majkeylab.seliadocs.data.ReadingPositions
import com.majkeylab.seliadocs.data.SeliaDocsDatabase
import com.majkeylab.seliadocs.data.SeliaDocsRepository
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class LibraryUiState(
    val query: String = "",
    val trash: Boolean = false,
    val notebooks: List<NotebookEntity> = emptyList(),
    val failed: Boolean = false,
    val pageCounts: Map<String, Int> = emptyMap(),
    val pageMatches: List<LibraryPageMatch> = emptyList(),
    val searchingPages: Boolean = false,
    val pageSearchFailed: Boolean = false,
    val morePages: Boolean = false,
    val loaded: Boolean = false,
)

/** A page found by searching inside the notebooks. */
internal data class LibraryPageMatch(
    val notebookId: String,
    val notebookTitle: String,
    val coverColor: String,
    val favorite: Boolean,
    val pageId: String,
    val pageIndex: Int,
    val snippet: SearchSnippet,
)

private data class SearchOptions(val images: Boolean, val favoritesOnly: Boolean, val limit: Int = LIBRARY_SEARCH_LIMIT)

private data class PageSearch(
    val term: String,
    val matches: List<LibraryPageMatch> = emptyList(),
    val failed: Boolean = false,
    val pending: Boolean = false,
    val hasMore: Boolean = false,
)

internal const val PAGE_SEARCH_MIN_LENGTH = 2
private const val PAGE_SEARCH_DELAY_MS = 250L

@OptIn(ExperimentalCoroutinesApi::class)
internal class LibraryViewModel(
    application: Application,
    private val repository: SeliaDocsRepository,
    private val assets: AssetStore,
    private val positions: ReadingPositions = ReadingPositions.create(application),
) : AndroidViewModel(application) {
    constructor(application: Application) : this(
        application,
        SeliaDocsRepository(SeliaDocsDatabase.get(application)),
        AssetStore(File(application.filesDir, "assets")),
    )

    private val query = MutableStateFlow("")
    private val trash = MutableStateFlow(false)
    private val failed = MutableStateFlow(false)
    private val searchOptions = MutableStateFlow(SearchOptions(images = false, favoritesOnly = false))
    private val createdId = MutableStateFlow<String?>(null)
    val createdNotebook = createdId.asStateFlow()
    private val activeNotebooks = repository.observeNotebooks()
    private val trashedNotebooks = repository.observeNotebooks(trash = true)

    init {
        mutate {
            assets.deleteUnreferenced(repository.getReferencedAssetIds())
        }
    }

    private val shelf =
        combine(query, trash, activeNotebooks, trashedNotebooks, failed) {
                search,
                showTrash,
                active,
                trashed,
                didFail,
            ->
                val visible = if (showTrash) trashed else active
                val term = search.trim()
                LibraryUiState(
                    query = search,
                    loaded = true,
                    trash = showTrash,
                    notebooks =
                        if (term.isEmpty()) visible else visible.filter { notebook ->
                            notebook.title.contains(term, ignoreCase = true)
                        },
                    failed = didFail,
                )
            }

    private val pageSearch: Flow<PageSearch> =
        combine(query, searchOptions, trash) { search, options, inTrash ->
            (if (inTrash) "" else search.trim()) to options
        }
            .distinctUntilChanged()
            .transformLatest { (term, options) ->
                if (term.length !in PAGE_SEARCH_MIN_LENGTH..SEARCH_QUERY_MAX_LENGTH) {
                    emit(PageSearch(term))
                } else {
                    if (options.limit == LIBRARY_SEARCH_LIMIT) {
                        emit(PageSearch(term, pending = true))
                        delay(PAGE_SEARCH_DELAY_MS)
                    }
                    emitAll(findPages(term, options))
                }
            }

    val state =
        combine(shelf, repository.observePageCounts(), pageSearch) { library, pageCounts, search ->
                // The results trail the typed text, so show them only when they answer it.
                val current = search.term == library.query.trim()
                if (library.trash) {
                    library.copy(pageCounts = pageCounts)
                } else {
                    library.copy(
                        pageCounts = pageCounts,
                        pageMatches = if (current) search.matches else emptyList(),
                        searchingPages = !current || search.pending,
                        pageSearchFailed = current && search.failed,
                        morePages = current && search.hasMore,
                    )
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState())

    private fun findPages(term: String, options: SearchOptions): Flow<PageSearch> =
        repository.observeLibraryText(term, options.images, options.favoritesOnly, options.limit + 1)
            .map { pages ->
                val matches = pages.take(options.limit).map { page ->
                    LibraryPageMatch(
                        page.notebookId, page.notebookTitle, page.coverColor, page.favorite,
                        page.pageId, page.pageIndex, searchSnippet(page.text, term),
                    )
                }
                PageSearch(term, matches, hasMore = pages.size > options.limit)
            }
            .flowOn(Dispatchers.Default)
            .catch { failure ->
                if (failure !is Exception || failure is CancellationException) throw failure
                emit(PageSearch(term, failed = true))
            }

    fun setQuery(value: String) {
        if (query.value.trim() != value.trim()) {
            searchOptions.value = searchOptions.value.copy(limit = LIBRARY_SEARCH_LIMIT)
        }
        query.value = value
    }

    fun morePages() {
        val options = searchOptions.value
        if (state.value.morePages && state.value.pageMatches.size == options.limit) {
            searchOptions.value = options.copy(limit = options.limit + LIBRARY_SEARCH_LIMIT)
        }
    }

    suspend fun canOpen(match: LibraryPageMatch): Boolean = try {
        val active = repository.isActivePage(match.notebookId, match.pageId)
        active && !trash.value && match in state.value.pageMatches
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        failed.value = true
        false
    }

    fun setSearchOptions(images: Boolean, favoritesOnly: Boolean) {
        val current = searchOptions.value
        if (images != current.images || favoritesOnly != current.favoritesOnly) {
            searchOptions.value = SearchOptions(images, favoritesOnly)
        }
    }

    fun setTrash(value: Boolean) {
        trash.value = value
    }

    fun createNotebook(request: CreateNotebookRequest) = mutate {
        createdId.value = repository.createNotebook(request)
        query.value = ""
    }

    fun notebookShown(id: String) {
        createdId.compareAndSet(id, null)
    }

    fun setFavorite(id: String, favorite: Boolean) = mutate {
        repository.setFavorite(id, favorite)
    }

    fun setTrashed(id: String, trashed: Boolean) = mutate {
        repository.setTrashed(id, trashed)
    }

    fun renameNotebook(id: String, title: String) = mutate {
        repository.renameNotebook(id, title)
    }

    fun deleteNotebook(displayed: NotebookEntity) = mutate {
        val assetIds = repository.deleteTrashedNotebook(displayed)
        positions.forget(displayed.id)
        if (assetIds.isNotEmpty()) assets.deleteUnreferenced(repository.getReferencedAssetIds(), assetIds)
    }

    private fun mutate(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                // Queue commands in tap order, then do file scans and cleanup off the UI thread.
                LibraryMutationGate.withLock { withContext(Dispatchers.IO) { block() } }
                failed.value = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed.value = true
            }
        }
    }
}

internal fun normalizeTitle(raw: String, fallback: String): String = raw.trim().ifEmpty { fallback }
