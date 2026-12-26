package com.majkeylab.seliadocs.library

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.majkeylab.seliadocs.data.AssetStore
import com.majkeylab.seliadocs.data.CreateNotebookRequest
import com.majkeylab.seliadocs.data.LibraryMutationGate
import com.majkeylab.seliadocs.data.NotebookEntity
import com.majkeylab.seliadocs.data.SeliaDocsDatabase
import com.majkeylab.seliadocs.data.SeliaDocsRepository
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class LibraryUiState(
    val query: String = "",
    val trash: Boolean = false,
    val notebooks: List<NotebookEntity> = emptyList(),
    val failed: Boolean = false,
)

internal class LibraryViewModel(
    application: Application,
    private val repository: SeliaDocsRepository,
    private val assets: AssetStore,
) : AndroidViewModel(application) {
    constructor(application: Application) : this(
        application,
        SeliaDocsRepository(SeliaDocsDatabase.get(application)),
        AssetStore(File(application.filesDir, "assets")),
    )

    private val query = MutableStateFlow("")
    private val trash = MutableStateFlow(false)
    private val failed = MutableStateFlow(false)
    private val createdId = MutableStateFlow<String?>(null)
    val createdNotebook = createdId.asStateFlow()
    private val activeNotebooks = repository.observeNotebooks()
    private val trashedNotebooks = repository.observeNotebooks(trash = true)

    init {
        mutate {
            assets.deleteUnreferenced(repository.getReferencedAssetIds())
        }
    }

    val state =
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
                    trash = showTrash,
                    notebooks =
                        if (term.isEmpty()) visible else visible.filter { notebook ->
                            notebook.title.contains(term, ignoreCase = true)
                        },
                    failed = didFail,
                )
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState())

    fun setQuery(value: String) {
        query.value = value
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
