package com.majkeylab.seliadocs.library

import android.app.Application
import android.os.Build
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
import com.majkeylab.seliadocs.pdf.PdfTextSearcher
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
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
    val pdf: PdfSearch = PdfSearch(),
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

internal const val PDF_BATCH = 20

internal enum class PdfSearchMode { NEEDS_RECOGNITION, TEXT_ONLY, TEXT_AND_SCANS }

internal data class PdfSearch(
    val term: String = "",
    val present: Boolean = false,
    val mode: PdfSearchMode = PdfSearchMode.TEXT_AND_SCANS,
    val checked: Int = 0,
    val pending: Boolean = false,
    val more: Boolean = false,
    val failed: Boolean = false,
    val hits: List<LibraryPageMatch> = emptyList(),
) {
    val limited: Boolean get() = term.isNotEmpty() && mode != PdfSearchMode.TEXT_AND_SCANS
}

private data class SearchOptions(val images: Boolean, val favoritesOnly: Boolean, val limit: Int = LIBRARY_SEARCH_LIMIT)

// A request survives a trip to the editor. Only the search flow reads or writes its page cache.
// A new query, recognition setting, or filter replaces the whole request.
private class PdfBatch(
    val limit: Int = 0,
    val matches: MutableMap<Pair<String, Int>, SearchSnippet?> = mutableMapOf(),
)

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
    private val pdfBatch = MutableStateFlow(PdfBatch())
    private val searcher by lazy { PdfTextSearcher(application) }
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

    // Reading a PDF can require OCR. Only a deliberate tap authorizes a batch.
    private val pdfSearch = combine(query, trash, searchOptions) { value, inTrash, options ->
        (if (inTrash) "" else value.trim()) to options.copy(limit = LIBRARY_SEARCH_LIMIT)
    }.distinctUntilChanged().flatMapLatest { (term, options) ->
        if (term.length !in PAGE_SEARCH_MIN_LENGTH..SEARCH_QUERY_MAX_LENGTH) return@flatMapLatest flowOf(PdfSearch())
        val mode = when {
            options.images -> PdfSearchMode.TEXT_AND_SCANS
            Build.VERSION.SDK_INT >= 35 -> PdfSearchMode.TEXT_ONLY
            else -> PdfSearchMode.NEEDS_RECOGNITION
        }
        pdfBatch.flatMapLatest { batch ->
            val limit = batch.limit
            val cache = batch.matches
            repository.observeLibraryPdfPages(options.favoritesOnly, limit + 1).distinctUntilChanged()
                .transformLatest { pages ->
                    val status = PdfSearch(term, present = pages.isNotEmpty(), mode = mode, more = pages.size > limit)
                    if (limit == 0 || mode == PdfSearchMode.NEEDS_RECOGNITION || pages.isEmpty()) {
                        emit(status)
                        return@transformLatest
                    }
                    val hits = mutableListOf<LibraryPageMatch>()
                    var failed = false
                    val count = minOf(limit, pages.size)
                    for ((index, page) in pages.take(count).withIndex()) {
                        currentCoroutineContext().ensureActive()
                        val key = page.assetId to page.sourceIndex
                        if (key !in cache) {
                            emit(status.copy(checked = index, pending = true, failed = failed, hits = hits.toList()))
                        }
                        try {
                            // A cached null means no matches. A failed read leaves the key absent for Retry.
                            if (key !in cache) {
                                val result = searcher.searchPage(
                                    assets.requireFile(page.assetId), page.sourceIndex, term, options.images,
                                )
                                cache[key] = if (result.matches.isEmpty()) null else pdfSnippet(result.ocrText, term)
                            }
                            val snippet = cache[key] ?: continue
                            hits += LibraryPageMatch(
                                page.notebookId, page.notebookTitle, page.coverColor, page.favorite,
                                page.pageId, page.pageIndex, snippet,
                            )
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            failed = true
                        }
                    }
                    emit(status.copy(checked = count, failed = failed, hits = hits))
                }.catch { failure ->
                    if (failure !is Exception || failure is CancellationException) throw failure
                    emit(PdfSearch(term, mode = mode, failed = true))
                }
        }
    }.flowOn(Dispatchers.IO)

    val state =
        combine(shelf, repository.observePageCounts(), pageSearch, pdfSearch) { library, pageCounts, search, pdf ->
                // The results trail the typed text, so show them only when they answer it.
                val current = search.term == library.query.trim()
                val result = pdf.takeIf { it.term == library.query.trim() } ?: PdfSearch()
                if (library.trash) {
                    library.copy(pageCounts = pageCounts)
                } else {
                    library.copy(
                        pageCounts = pageCounts,
                        pdf = result,
                        pageMatches = (if (current) search.matches else emptyList()).plus(result.hits).distinctBy { it.pageId },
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
            pdfBatch.value = PdfBatch()
            searchOptions.value = searchOptions.value.copy(limit = LIBRARY_SEARCH_LIMIT)
        }
        query.value = value
    }

    fun togglePdfSearch() {
        val pdf = state.value.pdf
        if (trash.value || pdf.term != query.value.trim()) return
        if (!pdf.present) {
            // Retry listing the pages without starting a search or changing recognition.
            if (pdf.failed) pdfBatch.value = PdfBatch()
            return
        }
        if (pdf.mode == PdfSearchMode.NEEDS_RECOGNITION) return
        val current = pdfBatch.value
        val limit = when {
            pdf.pending -> pdf.checked
            pdf.failed && !pdf.more -> maxOf(current.limit, PDF_BATCH)
            else -> pdf.checked + PDF_BATCH
        }
        pdfBatch.value = PdfBatch(limit, current.matches)
    }

    fun morePages() {
        val options = searchOptions.value
        if (state.value.morePages && state.value.pageMatches.size >= options.limit) {
            searchOptions.value = options.copy(limit = options.limit + LIBRARY_SEARCH_LIMIT)
        }
    }

    suspend fun canOpen(match: LibraryPageMatch): Boolean = try {
        val active = repository.isActivePage(match.notebookId, match.pageId)
        active && !trash.value && state.value.query.trim() == query.value.trim() &&
            (!searchOptions.value.favoritesOnly || match.favorite) && match in state.value.pageMatches
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        failed.value = true
        false
    }

    fun setSearchOptions(images: Boolean, favoritesOnly: Boolean) {
        val current = searchOptions.value
        if (images != current.images || favoritesOnly != current.favoritesOnly) {
            pdfBatch.value = PdfBatch()
            searchOptions.value = SearchOptions(images, favoritesOnly)
        }
    }

    fun setTrash(value: Boolean) {
        pdfBatch.value = PdfBatch()
        trash.value = value
    }

    fun createNotebook(request: CreateNotebookRequest) = mutate {
        createdId.value = repository.createNotebook(request)
        pdfBatch.value = PdfBatch()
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
