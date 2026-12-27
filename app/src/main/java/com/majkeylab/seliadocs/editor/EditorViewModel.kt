package com.majkeylab.seliadocs.editor

import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.ink.strokes.Stroke
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.majkeylab.seliadocs.R
import com.majkeylab.seliadocs.data.AssetStore
import com.majkeylab.seliadocs.data.AnnotationRect
import com.majkeylab.seliadocs.data.encodeSourceRect
import com.majkeylab.seliadocs.data.BlockEntity
import com.majkeylab.seliadocs.data.ChapterEntity
import com.majkeylab.seliadocs.data.ElementDraft
import com.majkeylab.seliadocs.data.ElementEntity
import com.majkeylab.seliadocs.data.ElementKind
import com.majkeylab.seliadocs.data.LibraryMutationGate
import com.majkeylab.seliadocs.data.NotebookEntity
import com.majkeylab.seliadocs.data.PageEntity
import com.majkeylab.seliadocs.data.PageTextMatch
import com.majkeylab.seliadocs.data.PdfSourceEntity
import com.majkeylab.seliadocs.data.STROKE_ORDER
import com.majkeylab.seliadocs.data.SeliaDocsDatabase
import com.majkeylab.seliadocs.data.SeliaDocsRepository
import com.majkeylab.seliadocs.data.StrokeEntity
import com.majkeylab.seliadocs.data.StrokePayload
import com.majkeylab.seliadocs.documents.WordTextExporter
import com.majkeylab.seliadocs.documents.WordTextImporter
import com.majkeylab.seliadocs.documents.PowerPointImporter
import com.majkeylab.seliadocs.documents.PlainTextImporter
import com.majkeylab.seliadocs.pdf.PdfImporter
import com.majkeylab.seliadocs.pdf.PdfRenderArea
import com.majkeylab.seliadocs.pdf.PdfSandboxClient
import com.majkeylab.seliadocs.pdf.PdfTextSelection
import com.majkeylab.seliadocs.pdf.PdfTextSelector
import com.majkeylab.seliadocs.pdf.PdfTextSearcher
import com.majkeylab.seliadocs.pdf.PdfTextSearchMatch
import com.majkeylab.seliadocs.recognition.ImageOcrResult
import com.majkeylab.seliadocs.recognition.InkMathCandidate
import com.majkeylab.seliadocs.recognition.InkMathDecision
import com.majkeylab.seliadocs.recognition.InkTextRecognizer
import com.majkeylab.seliadocs.recognition.RecognitionFingerprint
import com.majkeylab.seliadocs.recognition.RecognitionLanguage
import com.majkeylab.seliadocs.recognition.RecognitionPoint
import com.majkeylab.seliadocs.recognition.RecognitionRequest
import com.majkeylab.seliadocs.recognition.RecognitionStroke
import com.majkeylab.seliadocs.recognition.boundedRecognitionRequest
import com.majkeylab.seliadocs.recognition.decodeImageOcrRegions
import com.majkeylab.seliadocs.recognition.decideInkMath
import com.majkeylab.seliadocs.recognition.encodeImageOcrRegions
import com.majkeylab.seliadocs.recognition.recognizeImage
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal data class EditorUiState(
    val notebook: NotebookEntity? = null,
    val pages: List<PageEntity> = emptyList(),
    val chapters: List<ChapterEntity> = emptyList(),
    val pdfSources: List<PdfSourceEntity> = emptyList(),
    val strokes: List<StrokeEntity> = emptyList(),
    val elements: List<ElementEntity> = emptyList(),
    val blocks: List<BlockEntity> = emptyList(),
    val selectedPageId: String? = null,
    val pageContentReady: Boolean = false,
    val selectedPageContentRevision: Long = 0L,
    val tool: EditorTool = EditorTool.PEN,
    val selectedStrokeIds: Set<String> = emptySet(),
    val selectedElementId: String? = null,
    val eraserMode: EraserMode = EraserMode.SEGMENT,
    val smartShapePreviewId: String? = null,
    val searchQuery: String = "",
    val searchResults: List<NotebookSearchResult> = emptyList(),
    val searchFailed: Boolean = false,
    val searching: Boolean = false,
    val searchMessage: String? = null,
    val pdfSearchHighlight: PdfSearchHighlight? = null,
    val ocrSearchHighlight: OcrSearchHighlight? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val failed: Boolean = false,
    val wordDocumentMessage: String? = null,
    val importMessage: String? = null,
    val importingPresentation: Boolean = false,
    val recognitionMessage: String? = null,
    val ambiguousMathCandidates: List<InkMathCandidate> = emptyList(),
    val handwritingCandidates: List<String> = emptyList(),
    val pdfSelection: PdfTextSelection? = null,
    val pdfRegion: AnnotationRect? = null,
    val pdfSelecting: Boolean = false,
    val pdfSelectionMessage: String? = null,
) {
    val selectedPage: PageEntity?
        get() = pages.firstOrNull { it.id == selectedPageId } ?: pages.firstOrNull()

    val selectedStrokes: List<StrokeEntity>
        get() = strokes.filter { it.pageId == selectedPage?.id }

    val selectedElements: List<ElementEntity>
        get() = elements.filter { it.pageId == selectedPage?.id }

    val selectedBlocks: List<BlockEntity>
        get() = blocks.filter { it.pageId == selectedPage?.id }

    val selectedElement: ElementEntity?
        get() = elements.firstOrNull { it.id == selectedElementId }

    val selectedPdfSource: PdfSourceEntity?
        get() = pdfSources.firstOrNull { it.id == selectedPage?.pdfSourceId }
}

internal data class OcrSearchHighlight(val elementId: String, val query: String)

private data class EditorContent(
    val pages: List<PageEntity>,
    val strokes: List<StrokeEntity>,
    val elements: List<ElementEntity>,
    val blocks: List<BlockEntity>,
    val pageId: String? = null,
    val selectedPageContentRevision: Long = 0L,
)

private data class PdfPageKey(val pageId: String, val width: Int, val height: Int)

private data class EditorStructure(
    val chapters: List<ChapterEntity>,
    val pdfSources: List<PdfSourceEntity>,
)

private data class PageSnapshot(
    val strokes: List<StrokeEntity>,
    val elements: List<ElementEntity>,
    val blocks: List<BlockEntity>,
) {
    fun hasSameContent(other: PageSnapshot): Boolean =
        elements == other.elements && blocks == other.blocks && strokes.size == other.strokes.size &&
            strokes.indices.all { index ->
                val left = strokes[index]
                val right = other.strokes[index]
                left.id == right.id && left.pageId == right.pageId && left.zIndex == right.zIndex &&
                    left.hasSameInk(right)
            }
}

internal fun estimatePageSnapshotWeight(
    strokes: List<StrokeEntity>,
    elements: List<ElementEntity>,
    blocks: List<BlockEntity>,
): Int {
    val fixedBytes =
        (strokes.size.toLong() + elements.size + blocks.size) * PAGE_HISTORY_ENTITY_OVERHEAD_BYTES
    val strokeBytes = strokes.sumOf { it.estimatedBytes() }
    val elementBytes =
        elements.sumOf { element ->
            element.id.estimatedBytes() +
                element.pageId.estimatedBytes() +
                element.kind.estimatedBytes() +
                element.text.estimatedBytes() +
                element.assetId.estimatedBytes() +
                element.shapeKind.estimatedBytes() +
                element.expression.estimatedBytes() +
                element.resultText.estimatedBytes() +
                element.ocrRegions.estimatedBytes() + element.annotationRects.estimatedBytes() +
                element.sourcePageId.estimatedBytes() + element.sourceRect.estimatedBytes()
        }
    val blockBytes =
        blocks.sumOf { block ->
            block.id.estimatedBytes() +
                block.pageId.estimatedBytes() +
                block.kind.estimatedBytes() +
                block.text.estimatedBytes() +
                block.alignment.estimatedBytes() +
                block.payloadId.estimatedBytes()
        }
    return saturatePageSnapshotWeight(fixedBytes + strokeBytes + elementBytes + blockBytes)
}

internal fun saturatePageSnapshotWeight(bytes: Long): Int {
    require(bytes >= 0)
    return bytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}

/** Unchanged strokes are the same instances in every snapshot, so the history stores their ink once. */
private object SharedStrokeWeight : SharedWeight<PageSnapshot> {
    override fun parts(value: PageSnapshot): List<Any> = value.strokes

    override fun weight(part: Any): Int =
        saturatePageSnapshotWeight(PAGE_HISTORY_ENTITY_OVERHEAD_BYTES + (part as StrokeEntity).estimatedBytes())
}

private fun PageSnapshot.ownWeight(): Int =
    saturatePageSnapshotWeight(
        estimatePageSnapshotWeight(emptyList(), elements, blocks) + strokes.size * PAGE_HISTORY_REFERENCE_BYTES,
    )

private fun StrokeEntity.estimatedBytes(): Long =
    inputs.size + id.estimatedBytes() + pageId.estimatedBytes() + brushKind.estimatedBytes()

private fun String?.estimatedBytes(): Long = orEmpty().length * PAGE_HISTORY_BYTES_PER_CHAR

private const val PAGE_HISTORY_BYTES_PER_CHAR = 2L
private const val PAGE_HISTORY_ENTITY_OVERHEAD_BYTES = 64L
private const val PAGE_HISTORY_REFERENCE_BYTES = 4L
private const val NOTEBOOK_SEARCH_LIMIT = 100

internal data class PagePreviewData(
    val strokes: List<StrokeEntity>,
    val elements: List<ElementEntity>,
    val blocks: List<BlockEntity>,
    val pdfBackground: ImageBitmap? = null,
)

private data class EditorControls(
    val tool: EditorTool = EditorTool.PEN,
    val selectedStrokeIds: Set<String> = emptySet(),
    val selectedElementId: String? = null,
    val eraserMode: EraserMode = EraserMode.SEGMENT,
    val smartShapePreviewId: String? = null,
    val searchQuery: String = "",
    val searchResults: List<NotebookSearchResult> = emptyList(),
    val searchFailed: Boolean = false,
    val searching: Boolean = false,
    val searchMessage: String? = null,
    val pdfSearchHighlight: PdfSearchHighlight? = null,
    val ocrSearchHighlight: OcrSearchHighlight? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val failed: Boolean = false,
    val wordDocumentMessage: String? = null,
    val importMessage: String? = null,
    val importingPresentation: Boolean = false,
    val recognitionMessage: String? = null,
    val ambiguousMathCandidates: List<InkMathCandidate> = emptyList(),
    val handwritingCandidates: List<String> = emptyList(),
    val pdfSelection: PdfTextSelection? = null,
    val pdfSelecting: Boolean = false,
    val pdfSelectionMessage: String? = null,
    val pdfRegion: AnnotationRect? = null,
)

private data class RecognitionSource(
    val id: String,
    val brushKind: String,
    val colorArgb: Int,
    val size: Float,
    val epsilon: Float,
    val inputs: ByteArray,
) {
    fun matches(stroke: StrokeEntity): Boolean =
        id == stroke.id &&
            brushKind == stroke.brushKind &&
            colorArgb == stroke.colorArgb &&
            size == stroke.size &&
            epsilon == stroke.epsilon &&
            inputs.contentEquals(stroke.inputs)
}

private data class RecognitionBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

private data class CapturedRecognition(
    val generation: Long,
    val language: RecognitionLanguage,
    val request: RecognitionRequest,
    val sources: List<RecognitionSource>,
    val bounds: RecognitionBounds,
)

private data class RecognitionPayload(
    val request: RecognitionRequest,
    val bounds: RecognitionBounds,
)

private data class PendingMathAmbiguity(
    val capture: CapturedRecognition,
    val candidates: List<InkMathCandidate>,
)

private data class PendingHandwritingConversion(
    val pageId: String,
    val sources: List<RecognitionSource>,
    val candidates: List<String>,
)

private data class CapturedHandwritingConversion(
    val generation: Long,
    val pageId: String,
    val tool: EditorTool,
    val selectedIds: Set<String>,
    val request: RecognitionRequest,
    val sources: List<RecognitionSource>,
)

private data class RecognitionBurstSession(
    val pageId: String,
    val language: RecognitionLanguage,
    val tool: EditorTool,
    val epoch: Long,
)

@OptIn(ExperimentalCoroutinesApi::class)
internal class EditorViewModel(
    application: Application,
    private val notebookId: String,
    initialTool: EditorTool = EditorTool.PEN,
    private val mutationAllowed: () -> Boolean = { true },
    private val recognizerProvider: suspend (RecognitionLanguage) -> InkTextRecognizer = {
        error("Handwriting recognizer is not configured.")
    },
    private val recognitionDelay: suspend () -> Unit = { delay(RECOGNITION_DEBOUNCE_MS) },
    private val recognitionWriteBoundary: suspend () -> Unit = {},
    private val recognitionCommitBoundary: suspend () -> Unit = {},
    private val imageOcrRecognizer: suspend (File) -> ImageOcrResult = ::recognizeImage,
    private val pdfPageSearcher: suspend (File, Int, String, Boolean) -> List<PdfTextSearchMatch> = PdfTextSearcher(application)::search,
    private val pageContentLoadBoundary: suspend (String) -> Unit = {},
) :
    AndroidViewModel(application) {
    private val repository = SeliaDocsRepository(SeliaDocsDatabase.get(application))
    private val assets = AssetStore(File(application.filesDir, "assets"))
    private val imageImporter = ImageImporter(application.contentResolver, assets)
    private val pdfSandbox = PdfSandboxClient(application)
    // Every visible thumbnail loads at once. One at a time reuses the running sandbox instead of starting many.
    private val thumbnailRender = Semaphore(1)
    private val pdfTextSelector = PdfTextSelector(application)
    private var pdfSelectionJob: Job? = null
    private var pdfSelectionEpoch = 0L
    private val pdfImporter = PdfImporter(application.contentResolver, assets, repository, pdfSandbox)
    private val wordCacheDir = application.cacheDir
    private val wordTextImporter = WordTextImporter(application.contentResolver, wordCacheDir, repository)
    private val powerPointImporter = PowerPointImporter(application, pdfImporter)
    private val plainTextImporter = PlainTextImporter(application.contentResolver, repository)
    private var presentationImportJob: Job? = null
    private val selectedPageId = MutableStateFlow<String?>(null)
    private val controls = MutableStateFlow(EditorControls(tool = initialTool))
    private val strokePaths = StrokePathCache()

    private fun pathOf(stroke: StrokeEntity): StrokePath =
        strokePaths.get(stroke.id, stroke.inputs) { stroke.toStrokePath() }
    private val pendingRecognitionStrokeIds = mutableListOf<String>()
    private var pendingRecognitionPageId: String? = null
    private var pendingRecognitionLanguage: RecognitionLanguage? = null
    private var recognitionJob: Job? = null
    private var candidateChoiceJob: Job? = null
    private var searchJob: Job? = null
    private val imageOcrInFlight = mutableSetOf<String>()
    private var imageOcrFeedback: Pair<String, Long>? = null
    private var latestSearchQuery = ""
    private var recognitionGeneration = 0L
    private var recognitionInvalidationEpoch = 0L
    private var appliedRecognitionGeneration: Long? = null
    private var recognitionCommitInProgress = false
    private var pendingMathAmbiguity: PendingMathAmbiguity? = null
    private var pendingHandwritingConversion: PendingHandwritingConversion? = null
    private var handwritingConversionJob: Job? = null
    private var recognitionBurstSession: RecognitionBurstSession? = null
    private val pageHistories =
        PageHistoryStore<PageSnapshot>(
            maxPages = PAGE_HISTORY_MAX_PAGES,
            maxWeight = PAGE_HISTORY_MAX_BYTES,
            shared = SharedStrokeWeight,
            weightOf = PageSnapshot::ownWeight,
        )
    val inkCache = PageInkCache(INK_CACHE_PAGES, INK_CACHE_STROKES)
    private var neighborPreload: Job? = null
    private var shownPdfPage: PdfPageKey? = null
    private val pdfPages =
        object : LruCache<PdfPageKey, ImageBitmap>(PDF_CACHE_KIBIBYTES) {
            override fun sizeOf(key: PdfPageKey, value: ImageBitmap): Int = value.width * value.height / 256
        }
    private val pages =
        repository.observePages(notebookId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val chapters =
        repository.observeChapters(notebookId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val pdfSources =
        repository.observePdfSources(notebookId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val structure = combine(chapters, pdfSources, ::EditorStructure)
    private val effectiveSelectedPageId =
        combine(pages, selectedPageId) { notebookPages, selected ->
                selected?.takeIf { id -> notebookPages.any { it.id == id } }
                    ?: notebookPages.firstOrNull()?.id
            }
            .distinctUntilChanged()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    private val selectedPageContent =
        effectiveSelectedPageId.flatMapLatest { pageId ->
            if (pageId == null) {
                flowOf(EditorContent(emptyList(), emptyList(), emptyList(), emptyList()))
            } else {
                repository.observePageContent(pageId).map { snapshot ->
                    preload("page ink") { inkCache.preload(snapshot?.strokes.orEmpty(), INK_PRELOAD_PARALLELISM) }
                    preloadNeighbors(pageId)
                    EditorContent(
                        pages = emptyList(),
                        strokes = snapshot?.strokes.orEmpty(),
                        elements = snapshot?.elements.orEmpty(),
                        blocks = snapshot?.blocks.orEmpty(),
                        pageId = snapshot?.page?.id,
                        selectedPageContentRevision = snapshot?.page?.updatedAt ?: 0L,
                    )
                }
                    .onStart { pageContentLoadBoundary(pageId) }
            }
        }
    private val content =
        combine(pages, selectedPageContent) { notebookPages, pageContent ->
            pageContent.copy(pages = notebookPages)
        }

    val state =
        combine(
                repository.observeNotebook(notebookId),
                content,
                effectiveSelectedPageId,
                structure,
                controls,
            ) { notebook, document, selected, notebookStructure, editorControls ->
                val contentReady = selected != null && document.pageId == selected
                EditorUiState(
                    notebook = notebook,
                    pages = document.pages,
                    chapters = notebookStructure.chapters,
                    pdfSources = notebookStructure.pdfSources,
                    strokes = if (contentReady) document.strokes else emptyList(),
                    elements = if (contentReady) document.elements else emptyList(),
                    blocks = if (contentReady) document.blocks else emptyList(),
                    selectedPageId = selected,
                    pageContentReady = contentReady,
                    selectedPageContentRevision = if (contentReady) document.selectedPageContentRevision else 0L,
                    tool = editorControls.tool,
                    selectedStrokeIds = editorControls.selectedStrokeIds,
                    selectedElementId = editorControls.selectedElementId,
                    eraserMode = editorControls.eraserMode,
                    smartShapePreviewId = editorControls.smartShapePreviewId,
                    searchQuery = editorControls.searchQuery,
                    searchResults = editorControls.searchResults,
                    searchFailed = editorControls.searchFailed,
                    searching = editorControls.searching,
                    searchMessage = editorControls.searchMessage,
                    pdfSearchHighlight = editorControls.pdfSearchHighlight,
                    ocrSearchHighlight = editorControls.ocrSearchHighlight,
                    canUndo = editorControls.canUndo,
                    canRedo = editorControls.canRedo,
                    failed = editorControls.failed,
                    wordDocumentMessage = editorControls.wordDocumentMessage,
                    importMessage = editorControls.importMessage,
                    importingPresentation = editorControls.importingPresentation,
                    recognitionMessage = editorControls.recognitionMessage,
                    ambiguousMathCandidates = editorControls.ambiguousMathCandidates,
                    handwritingCandidates = editorControls.handwritingCandidates,
                    pdfSelection = editorControls.pdfSelection,
                    pdfRegion = editorControls.pdfRegion,
                    pdfSelecting = editorControls.pdfSelecting,
                    pdfSelectionMessage = editorControls.pdfSelectionMessage,
                )
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EditorUiState())

    fun selectPage(id: String) {
        dismissPdfSelection()
        controls.value = controls.value.copy(ocrSearchHighlight = null, pdfSearchHighlight = null)
        if (state.value.selectedPage?.id == id) return
        clearRecognition()
        selectedPageId.value = id
        showHistoryControls(id)
    }

    fun selectPreviousPage() {
        val index = state.value.pages.indexOf(state.value.selectedPage)
        state.value.pages.getOrNull(index - 1)?.let { selectPage(it.id) }
    }

    fun selectNextPage() {
        val index = state.value.pages.indexOf(state.value.selectedPage)
        state.value.pages.getOrNull(index + 1)?.let { selectPage(it.id) }
    }

    fun setFingerDrawing(enabled: Boolean) = mutate {
        repository.setFingerDrawing(notebookId, enabled)
    }

    fun selectTool(tool: EditorTool) {
        if (controls.value.tool != tool) dismissPdfSelection()
        if (controls.value.tool != tool) clearRecognition()
        controls.value =
            controls.value.copy(
                tool = tool,
                selectedStrokeIds = if (tool == EditorTool.LASSO) controls.value.selectedStrokeIds else emptySet(),
                selectedElementId = if (tool == EditorTool.LASSO) controls.value.selectedElementId else null,
                ocrSearchHighlight = null,
            )
    }

    fun addPage() {
        val afterPageId = state.value.selectedPage?.id
        mutate {
            val id = repository.addPage(notebookId, afterPageId)
            selectedPageId.value = id
            showHistoryControls(id)
        }
    }

    fun setEraserMode(mode: EraserMode) {
        if (controls.value.eraserMode != mode) clearRecognition()
        controls.value = controls.value.copy(eraserMode = mode)
    }

    fun createChapter(title: String) = mutate {
        repository.createChapter(notebookId, title, DEFAULT_CHAPTER_COLOR)
    }

    fun deleteChapter(id: String) = mutate {
        repository.deleteChapter(id)
    }

    fun renamePage(pageId: String, title: String?) = mutate {
        repository.renamePage(pageId, title)
    }

    fun setPageBookmarked(pageId: String, bookmarked: Boolean) = mutate {
        repository.setPageBookmarked(pageId, bookmarked)
    }

    fun assignPageToChapter(pageId: String, chapterId: String?) = mutate {
        repository.assignPageToChapter(pageId, chapterId)
    }

    fun duplicatePage(id: String) = mutate {
        val duplicateId = repository.duplicatePage(id)
        selectedPageId.value = duplicateId
        showHistoryControls(duplicateId)
    }

    fun deletePage(id: String) = mutate {
        val wasSelected = state.value.selectedPage?.id == id
        val selectionBeforeDelete = selectedPageId.value
        val nextPageId = if (wasSelected) {
            val notebookPages = repository.getPages(notebookId)
            val index = notebookPages.indexOfFirst { it.id == id }
            notebookPages.getOrNull(index + 1)?.id ?: notebookPages.getOrNull(index - 1)?.id
        } else null
        // Other pages' undo can still need image assets; library startup removes unreferenced files.
        val orphanedPdfAsset = repository.deletePage(id)
        pageHistories.remove(id)
        orphanedPdfAsset?.let { assetId ->
            val file = assets.file(assetId)
            check(!file.exists() || file.delete()) { "PDF asset could not be deleted" }
        }
        if (wasSelected && selectedPageId.value == selectionBeforeDelete) {
            selectedPageId.value = nextPageId
            showHistoryControls(nextPageId)
        }
    }

    fun movePage(pageId: String, offset: Int) = mutate {
        require(offset == -1 || offset == 1)
        val notebookPages = repository.getPages(notebookId)
        val index = notebookPages.indexOfFirst { it.id == pageId }
        if (index < 0 || index + offset !in notebookPages.indices) return@mutate
        repository.movePage(notebookId, index, index + offset)
    }

    fun addStroke(
        pageId: String,
        stroke: Stroke,
        shapeAssist: Boolean = true,
        handwritingRecognition: Boolean = false,
        recognitionLanguage: RecognitionLanguage = RecognitionLanguage.CZECH,
        onCommitted: (Long?) -> Unit = {},
        onComplete: (Boolean) -> Unit = {},
    ) {
        dismissPdfSelection()
        val encoded = InkCodec.encode(stroke)
        val toolAtFinish =
            when (encoded.brushKind) {
                BrushKind.PENCIL -> EditorTool.PENCIL
                BrushKind.HIGHLIGHTER -> EditorTool.HIGHLIGHTER
                BrushKind.PRESSURE_PEN, BrushKind.RESPONSIVE_PEN, BrushKind.MARKER -> EditorTool.PEN
            }
        val recognitionEligible =
            handwritingRecognition &&
                (toolAtFinish == EditorTool.PEN || toolAtFinish == EditorTool.PENCIL)
        val callbackEpoch =
            if (recognitionEligible) {
                if (recognitionCommitInProgress) {
                    null
                } else {
                    invalidateRecognitionForNewInk(pageId, recognitionLanguage, toolAtFinish)
                }
            } else {
                clearRecognition()
                recognitionInvalidationEpoch
            }
        var committedRevision: Long? = null
        mutate(cancelRecognition = false, onComplete = { succeeded ->
            onCommitted(committedRevision.takeIf { succeeded })
            onComplete(succeeded)
        }) {
            val effectiveCallbackEpoch =
                callbackEpoch ?: invalidateRecognitionForNewInk(pageId, recognitionLanguage, toolAtFinish)
            val history = history(pageId)
            val page = requireNotNull(state.value.pages.firstOrNull { it.id == pageId })
            val recognition =
                if (shapeAssist && (toolAtFinish == EditorTool.PEN || toolAtFinish == EditorTool.PENCIL)) {
                    withContext(Dispatchers.Default) {
                        recognizeHeldShape(
                            samples =
                                (0 until stroke.inputs.size).map { index ->
                                    val input = stroke.inputs[index]
                                    TimedCanvasPoint(
                                        CanvasPoint(input.x, input.y),
                                        input.elapsedTimeMillis,
                                    )
                                },
                            pageWidth = page.widthPoints.toFloat(),
                            pageHeight = page.heightPoints.toFloat(),
                        )
                    }
                } else {
                    null
                }
            val payload =
                StrokePayload(
                    brushKind = encoded.brushKind.name,
                    colorArgb = encoded.colorArgb,
                    size = encoded.size,
                    epsilon = encoded.epsilon,
                    inputs = encoded.inputs,
                )
            val rawStrokeId = repository.addStroke(pageId, payload)
            if (recognition != null) {
                history.push(snapshot(pageId))
                val id =
                    repository.replaceStrokesWithElement(
                        pageId,
                        setOf(rawStrokeId),
                        ElementDraft(
                            kind = ElementKind.SHAPE,
                            x = recognition.transform.x,
                            y = recognition.transform.y,
                            width = recognition.transform.width,
                            height = recognition.transform.height,
                            rotation = recognition.transform.rotation,
                            shapeKind = recognition.kind.name,
                            colorArgb = encoded.colorArgb,
                            strokeWidth = encoded.size,
                        ),
                    )
                showSmartShapePreview(id)
            }
            history.push(snapshot(pageId))
            updateHistoryControls(history)
            if (
                recognition == null &&
                    recognitionEligible &&
                    effectiveCallbackEpoch == recognitionInvalidationEpoch &&
                    controls.value.tool == toolAtFinish
            ) {
                scheduleRecognition(
                    pageId,
                    rawStrokeId,
                    recognitionLanguage,
                    effectiveCallbackEpoch,
                    toolAtFinish,
                )
            } else if (recognition != null) {
                clearRecognition()
            }
            committedRevision = repository.getPage(pageId)?.updatedAt
        }
    }

    fun eraseStrokes(pageId: String, gesture: EraserGesture) =
        eraseStrokes(pageId, gesture.points, gesture.radius)

    fun eraseStrokes(
        pageId: String,
        points: List<CanvasPoint>,
        radius: Float = MAX_ERASER_RADIUS,
        mode: EraserMode = controls.value.eraserMode,
    ) = mutate {
        if (points.isEmpty() || !radius.isFinite() || radius <= 0f) return@mutate
        val history = history(pageId)
        val original = history.current.strokes
        val remaining =
            when (mode) {
                EraserMode.STROKE -> {
                    withContext(Dispatchers.Default) {
                        val bounds = EraserBounds(points)
                        val geometry = StrokeGeometry(points)
                        original.filterNot { stroke ->
                            val reach = radius + stroke.size / 2f
                            val path = pathOf(stroke)
                            bounds.mayHit(path, reach) &&
                                (geometry.query(path, reach, lasso = false) ?: hitStrokePath(points, reach, path))
                        }
                    }
                }
                EraserMode.SEGMENT -> {
                    withContext(Dispatchers.Default) {
                        val geometry = StrokeGeometry(points)
                        original
                            .flatMap { stroke ->
                                // Leave room for the round ends of the two remaining pieces.
                                stroke.eraseSegments(points, radius + stroke.size / 2f, geometry) { UUID.randomUUID().toString() }
                            }
                            .sortedWith(STROKE_ORDER)
                    }
                }
            }
        // Vector shapes erase as whole objects in both modes; ink follows the selected mode.
        val elements = withContext(Dispatchers.Default) {
            history.current.elements.filterNot { element -> hitShapePath(points, radius, element) }
        }
        if (remaining.size == original.size && remaining.indices.all { remaining[it].id == original[it].id } &&
            elements.size == history.current.elements.size
        ) return@mutate
        if (elements.size == history.current.elements.size) {
            repository.replaceStrokes(pageId, remaining)
        } else {
            repository.replacePageContent(pageId, remaining, elements, history.current.blocks)
        }
        history.push(history.current.copy(strokes = remaining, elements = elements))
        controls.value = controls.value.copy(
            selectedStrokeIds = controls.value.selectedStrokeIds intersect remaining.mapTo(mutableSetOf(), StrokeEntity::id),
            selectedElementId = controls.value.selectedElementId?.takeIf { id -> elements.any { it.id == id } },
        )
        updateHistoryControls(history)
    }

    fun selectStrokes(pageId: String, lasso: List<CanvasPoint>) {
        dismissPdfSelection()
        val strokes = if (lasso.size < 3) emptyList() else
            state.value.strokes.mapNotNull { if (it.pageId == pageId) pathOf(it) else null }
        controls.value =
            controls.value.copy(
                selectedStrokeIds = selectStrokes(lasso, strokes),
                selectedElementId = null,
            )
    }

    fun selectContent(pageId: String, lasso: List<CanvasPoint>, allowOcr: Boolean = true) {
        dismissPdfSelection()
        val elementId =
            selectElementWithLasso(
                lasso,
                state.value.elements.filter { it.pageId == pageId },
            )
        if (elementId != null) {
            selectElement(elementId)
        } else {
            selectStrokes(pageId, lasso)
            if (controls.value.selectedStrokeIds.isEmpty()) selectPdfText(pageId, lasso, allowOcr)
        }
        val page = state.value.selectedPage?.takeIf { it.id == pageId && it.pdfSourceId != null }
        if (page != null && lasso.isNotEmpty() && lasso.all { it.x.isFinite() && it.y.isFinite() }) {
            val left = (lasso.minOf { it.x } / page.widthPoints).coerceIn(0f, 1f)
            val top = (lasso.minOf { it.y } / page.heightPoints).coerceIn(0f, 1f)
            val right = (lasso.maxOf { it.x } / page.widthPoints).coerceIn(0f, 1f)
            val bottom = (lasso.maxOf { it.y } / page.heightPoints).coerceIn(0f, 1f)
            if (left < right && top < bottom) controls.value = controls.value.copy(pdfRegion = AnnotationRect(left, top, right, bottom))
        }
    }

    fun dismissPdfSelection() {
        pdfSelectionEpoch++
        pdfSelectionJob?.cancel()
        pdfSelectionJob = null
        controls.value = controls.value.copy(pdfSelection = null, pdfRegion = null, pdfSelecting = false, pdfSelectionMessage = null)
    }

    private fun selectPdfText(pageId: String, points: List<CanvasPoint>, allowOcr: Boolean) {
        val page = state.value.selectedPage?.takeIf { it.id == pageId && it.pdfSourceId != null } ?: return
        val pageIndex = page.pdfPageIndex ?: return
        if (points.isEmpty() || points.any { !it.x.isFinite() || !it.y.isFinite() }) return
        val left = (points.minOf { it.x } / page.widthPoints).coerceIn(0f, 1f)
        val top = (points.minOf { it.y } / page.heightPoints).coerceIn(0f, 1f)
        val right = (points.maxOf { it.x } / page.widthPoints).coerceIn(0f, 1f)
        val bottom = (points.maxOf { it.y } / page.heightPoints).coerceIn(0f, 1f)
        val epoch = pdfSelectionEpoch
        controls.value = controls.value.copy(
            pdfSelecting = true,
            pdfRegion = if (left < right && top < bottom) AnnotationRect(left, top, right, bottom) else null,
        )
        pdfSelectionJob = viewModelScope.launch {
            try {
                val source = repository.getPdfSource(requireNotNull(page.pdfSourceId))
                val selection = pdfTextSelector.select(assets.requireFile(source.assetId), pageIndex, left, top, right, bottom, allowOcr)
                currentCoroutineContext().ensureActive()
                if (epoch == pdfSelectionEpoch && state.value.selectedPage?.id == pageId) {
                    controls.value = controls.value.copy(
                        pdfSelection = selection, pdfSelecting = false,
                        pdfSelectionMessage = if (selection == null) getApplication<Application>().getString(
                            if (allowOcr) R.string.pdf_no_text else R.string.pdf_ocr_disabled,
                        ) else null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (epoch == pdfSelectionEpoch) controls.value = controls.value.copy(
                    pdfSelecting = false,
                    pdfSelectionMessage = getApplication<Application>().getString(
                        if (failure is UnsupportedOperationException) R.string.pdf_ocr_disabled else R.string.pdf_text_failed,
                    ),
                )
            }
        }
    }

    fun markSelectedPdfText(kind: ElementKind, color: Int) {
        val selection = controls.value.pdfSelection ?: return
        val page = state.value.selectedPage ?: return
        val epoch = pdfSelectionEpoch
        val draft = pdfMarkupDraft(page, selection, kind, color)
        mutate {
            if (epoch != pdfSelectionEpoch || state.value.selectedPage?.id != page.id) return@mutate
            val history = history(page.id)
            val id = repository.addElement(page.id, draft)
            history.push(snapshot(page.id))
            dismissPdfSelection()
            controls.value = controls.value.copy(selectedElementId = id, selectedStrokeIds = emptySet())
            updateHistoryControls(history)
        }
    }

    val excerptNotebooks = repository.observeNotebooks()

    suspend fun excerptPages(notebookId: String): List<PageEntity> = repository.getPages(notebookId)

    fun copyPdfSelectionTo(targetPageId: String, asImage: Boolean = false, onComplete: (Boolean) -> Unit) {
        val selection = controls.value.pdfSelection
        val region = if (asImage) controls.value.pdfRegion else selection?.let {
            AnnotationRect(it.bounds.minOf { b -> b.left }, it.bounds.minOf { b -> b.top },
                it.bounds.maxOf { b -> b.right }, it.bounds.maxOf { b -> b.bottom })
        }
        if (region == null || (!asImage && selection == null)) return onComplete(false)
        val source = state.value.selectedPage ?: return onComplete(false)
        val epoch = pdfSelectionEpoch
        mutate(onComplete = onComplete) {
            check(epoch == pdfSelectionEpoch && state.value.selectedPage?.id == source.id)
            val target = requireNotNull(repository.getPage(targetPageId))
            val history = history(target.id)
            withContext(NonCancellable) {
                var asset: ImportedAsset? = null
                var inserted = false
                try {
                    asset = if (asImage) capturePageExcerpt(
                        getApplication(), assets, source,
                        source.pdfSourceId?.let { repository.getPdfSource(it) },
                        repository.getStrokes(source.id), repository.getElements(source.id), repository.getBlocks(source.id), region,
                    ) else null
                    val transform = if (asset != null) {
                        val scale = minOf(target.widthPoints * 0.7f / asset.width, target.heightPoints * 0.7f / asset.height)
                        val width = asset.width * scale
                        val height = asset.height * scale
                        ElementTransform((target.widthPoints - width) / 2f, (target.heightPoints - height) / 2f, width, height, 0f)
                    } else requireNotNull(initialTextElementTransform(
                        target.widthPoints.toFloat(), target.heightPoints.toFloat(),
                        CanvasPoint(target.widthPoints * 0.1f, target.heightPoints * 0.1f), requireNotNull(selection).text,
                    )) { "Selected text does not fit on the destination page" }
                    repository.addLinkedExcerpt(target.id, ElementDraft(
                        kind = if (asImage) ElementKind.IMAGE else ElementKind.TEXT,
                        text = selection?.text, assetId = asset?.id,
                        x = transform.x, y = transform.y, width = transform.width, height = transform.height,
                        sourcePageId = source.id, sourceRect = encodeSourceRect(region),
                    ))
                    inserted = true
                } finally {
                    if (!inserted) asset?.let { check(it.file.delete() || !it.file.exists()) { "Excerpt asset cleanup failed" } }
                }
            }
            history.push(snapshot(target.id))
            if (state.value.selectedPage?.id == target.id) updateHistoryControls(history)
            dismissPdfSelection()
            controls.value = controls.value.copy(recognitionMessage = getApplication<Application>().getString(R.string.excerpt_saved))
        }
    }

    fun openExcerptSource(elementId: String, onOpen: (PageEntity) -> Unit, onComplete: () -> Unit) {
        viewModelScope.launch {
            try {
                val sourceId = repository.getElement(elementId)?.sourcePageId
                val page = sourceId?.let { repository.getPage(it) }
                if (page == null || repository.getNotebook(page.notebookId).trashedAt != null) {
                    controls.value = controls.value.copy(recognitionMessage = getApplication<Application>().getString(R.string.excerpt_source_missing))
                } else {
                    onOpen(page)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                controls.value = controls.value.copy(failed = true)
            } finally {
                onComplete()
            }
        }
    }

    fun recolorSelectedMarkup(color: Int) {
        val element = state.value.selectedElement?.takeIf { isTextMarkup(it.kind) } ?: return
        mutate {
            val current = repository.getElement(element.id) ?: return@mutate
            val history = history(element.pageId)
            val alpha = (current.colorArgb ?: 0x66FFD54F) and 0xFF000000.toInt()
            repository.updateElement(current.copy(colorArgb = alpha or (color and 0x00FFFFFF)))
            history.push(snapshot(element.pageId))
            updateHistoryControls(history)
        }
    }

    fun selectElement(id: String?) {
        dismissPdfSelection()
        if (controls.value.selectedElementId != id && imageOcrFeedback != null) {
            imageOcrFeedback = null
            controls.value = controls.value.copy(recognitionMessage = null)
        }
        controls.value =
            controls.value.copy(
                selectedElementId = id?.takeIf { candidate ->
                    state.value.elements.any { it.id == candidate }
                },
                selectedStrokeIds = emptySet(),
            )
    }

    fun updateSelectedElement(transform: ElementTransform) {
        val element = state.value.selectedElement ?: return
        val page = state.value.selectedPage ?: return
        mutate {
            val current = repository.getElement(element.id) ?: return@mutate
            val clamped =
                clampElementTransform(
                    transform,
                    page.widthPoints.toFloat(),
                    page.heightPoints.toFloat(),
                    minimumSize = current.minimumTransformSize(),
                ) ?: return@mutate
            val history = history(page.id)
            repository.updateElement(
                current.copy(
                    x = clamped.x,
                    y = clamped.y,
                    width = clamped.width,
                    height = clamped.height,
                    rotation = clamped.rotation,
                ),
            )
            history.push(snapshot(page.id))
            updateHistoryControls(history)
        }
    }

    fun duplicateSelectedElement() {
        val selected = state.value.selectedElement ?: return
        mutate {
            val history = history(selected.pageId)
            val id = repository.duplicateElement(selected.id)
            history.push(snapshot(selected.pageId))
            controls.value = controls.value.copy(selectedElementId = id)
            updateHistoryControls(history)
        }
    }

    fun bringSelectedElementForward() {
        val selected = state.value.selectedElement ?: return
        mutate {
            val history = history(selected.pageId)
            repository.moveElementForward(selected.id)
            history.push(snapshot(selected.pageId))
            updateHistoryControls(history)
        }
    }

    fun deleteSelectedElement() {
        val selected = state.value.selectedElement ?: return
        mutate {
            val history = history(selected.pageId)
            repository.deleteElement(selected.id)
            history.push(snapshot(selected.pageId))
            controls.value = controls.value.copy(selectedElementId = null)
            updateHistoryControls(history)
        }
    }

    fun moveSelectedStrokes(pageId: String, move: InkMove) {
        val delta = move.delta
        val selectedIds = controls.value.selectedStrokeIds
        var saved = false
        mutate(onComplete = { if (!saved) move.onRejected() }) {
            if (!delta.x.isFinite() || !delta.y.isFinite()) return@mutate
            if (selectedIds.isEmpty()) return@mutate
            val history = history(pageId)
            val selectedPoints = withContext(Dispatchers.Default) {
                history.current.strokes
                    .filter { it.id in selectedIds }
                    .flatMap { it.toStrokePath().points }
            }
            if (selectedPoints.isEmpty()) return@mutate
            val page = requireNotNull(state.value.pages.firstOrNull { it.id == pageId })
            val dx =
                delta.x.coerceIn(
                    -selectedPoints.minOf { it.x },
                    page.widthPoints - selectedPoints.maxOf { it.x },
                )
            val dy =
                delta.y.coerceIn(
                    -selectedPoints.minOf { it.y },
                    page.heightPoints - selectedPoints.maxOf { it.y },
                )
            if (dx == 0f && dy == 0f) return@mutate
            val moved = withContext(Dispatchers.Default) {
                history.current.strokes.map { stroke ->
                    if (stroke.id in selectedIds) stroke.translated(dx, dy) else stroke
                }
            }
            repository.replaceStrokes(pageId, moved)
            saved = true
            history.push(history.current.copy(strokes = moved))
            updateHistoryControls(history)
        }
    }

    fun addText(
        pageId: String,
        text: String,
        origin: CanvasPoint? = null,
        insertionId: String? = null,
        onComplete: (Boolean) -> Unit = {},
    ) = mutate(onComplete = onComplete) {
        val normalized = text.trim()
        if (normalized.isEmpty()) return@mutate
        val page = requireNotNull(state.value.pages.firstOrNull { it.id == pageId })
        val history = history(pageId)
        val transform =
            requireNotNull(
                initialTextElementTransform(
                    page.widthPoints.toFloat(),
                    page.heightPoints.toFloat(),
                    origin ?: CanvasPoint(page.widthPoints * 0.15f, page.heightPoints * 0.2f),
                    normalized,
                ),
            ) { "Text does not fit on the page" }
        val element = repository.addElementEntity(
            pageId,
            ElementDraft(
                kind = ElementKind.TEXT,
                x = transform.x,
                y = transform.y,
                width = transform.width,
                height = transform.height,
                text = normalized,
            ),
            insertionId = insertionId,
        )
        val updated = snapshot(pageId)
        if (!history.current.hasSameContent(updated)) history.push(updated)
        controls.value =
            controls.value.copy(
                tool = EditorTool.LASSO,
                selectedStrokeIds = emptySet(),
                selectedElementId = element.id,
            )
        updateHistoryControls(history)
    }

    fun updatePageText(pageId: String, text: String) = mutate { savePageText(pageId, text) }

    fun flushPageTextBeforeClose(
        pageId: String?,
        text: String?,
        onComplete: (Boolean) -> Unit,
    ) {
        clearRecognition()
        viewModelScope.launch {
            val didFail = flushPageText(pageId, text)
            controls.value = controls.value.copy(failed = didFail)
            onComplete(!didFail)
        }
    }

    fun updateTextElement(
        elementId: String,
        text: String,
        onComplete: (Boolean) -> Unit = {},
    ) = mutate(onComplete = onComplete) {
        val normalized = text.trim()
        val element = requireNotNull(state.value.elements.firstOrNull { it.id == elementId })
        require(element.kind == ElementKind.TEXT.name)
        if (text == element.text) return@mutate
        val page = requireNotNull(state.value.pages.firstOrNull { it.id == element.pageId })
        val history = history(page.id)
        if (normalized.isEmpty()) {
            repository.deleteElement(element.id)
            history.push(snapshot(page.id))
            controls.value = controls.value.copy(selectedElementId = null, selectedStrokeIds = emptySet())
            updateHistoryControls(history)
            return@mutate
        }
        val transform =
            requireNotNull(
                resizedTextElementTransform(
                    element.transform(),
                    page.widthPoints.toFloat(),
                    page.heightPoints.toFloat(),
                    normalized,
                ),
            )
        repository.updateElement(
            element.copy(
                text = normalized,
                x = transform.x,
                y = transform.y,
                width = transform.width,
                height = transform.height,
                rotation = transform.rotation,
            ),
        )
        history.push(snapshot(page.id))
        controls.value = controls.value.copy(selectedElementId = element.id, selectedStrokeIds = emptySet())
        updateHistoryControls(history)
    }

    fun flushPageTextBeforeAction(pageId: String?, text: String?, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch {
            if (!mutationAllowed()) {
                onComplete(false)
                return@launch
            }
            val didFail = flushPageText(pageId, text)
            if (didFail) controls.value = controls.value.copy(failed = true)
            onComplete(!didFail)
        }
    }

    private suspend fun flushPageText(pageId: String?, text: String?): Boolean =
        LibraryMutationGate.withLock {
            runCatching {
                if (
                    pageId != null &&
                        text != null &&
                        repository.getPages(notebookId).any { it.id == pageId }
                ) {
                    savePageText(pageId, text)
                }
            }.isFailure
        }

    private suspend fun savePageText(pageId: String, text: String) {
        val history = history(pageId)
        val current = history.current.blocks.singleOrNull()?.text.orEmpty()
        if (current == text) return
        repository.updatePageText(pageId, text)
        history.push(snapshot(pageId))
        updateHistoryControls(history)
    }

    fun searchPageText(query: String, includeImageOcr: Boolean = true) {
        latestSearchQuery = query
        searchJob?.cancel()
        if (query.isBlank()) {
            clearSearch()
            return
        }
        if (!mutationAllowed()) return
        controls.value = controls.value.copy(
            searchQuery = query, searchResults = emptyList(), searchFailed = false,
            searching = true, searchMessage = null, pdfSearchHighlight = null,
        )
        searchJob =
            viewModelScope.launch {
                try {
                    val normalized = query.trim()
                    require(normalized.length <= 256)
                    val matches = repository.searchPageText(notebookId, query, includeImageOcr)
                        .mapTo(mutableListOf()) { NotebookSearchResult(it) }
                    currentCoroutineContext().ensureActive()
                    controls.value = controls.value.copy(searchResults = matches.toList())
                    val sources = repository.getPdfSources(notebookId).associateBy { it.id }
                    val pdfMatches = mutableMapOf<Pair<String, Int>, Result<List<PdfTextSearchMatch>>>()
                    for (page in repository.getPages(notebookId)) {
                        currentCoroutineContext().ensureActive()
                        if (matches.size >= NOTEBOOK_SEARCH_LIMIT) {
                            controls.value = controls.value.copy(searchMessage = getApplication<Application>().getString(R.string.search_result_limit))
                            break
                        }
                        val sourceId = page.pdfSourceId ?: continue
                        try {
                            val source = requireNotNull(sources[sourceId])
                            val index = requireNotNull(page.pdfPageIndex)
                            val found = pdfMatches.getOrPut(source.assetId to index) {
                                runCatching {
                                    pdfPageSearcher(assets.requireFile(source.assetId), index, normalized, includeImageOcr)
                                        .take(NOTEBOOK_SEARCH_LIMIT)
                                }
                            }.getOrThrow()
                            currentCoroutineContext().ensureActive()
                            for (match in found.take(NOTEBOOK_SEARCH_LIMIT - matches.size)) {
                                matches += NotebookSearchResult(
                                    PageTextMatch(page.id, page.pageIndex, normalized),
                                    PdfTextSelection(normalized, match.bounds, match.isOcr),
                                )
                            }
                            controls.value = controls.value.copy(searchResults = matches.sortedBy { it.page.pageIndex })
                        } catch (failure: Exception) {
                            if (failure is CancellationException) throw failure
                            currentCoroutineContext().ensureActive()
                            controls.value = controls.value.copy(searchMessage = getApplication<Application>().getString(
                                if (failure is UnsupportedOperationException) R.string.search_pdf_requires_ocr else R.string.search_pdf_incomplete,
                            ))
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    controls.value = controls.value.copy(
                        searching = false,
                        searchMessage = if (matches.size >= NOTEBOOK_SEARCH_LIMIT)
                            getApplication<Application>().getString(R.string.search_result_limit) else controls.value.searchMessage,
                    )
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    currentCoroutineContext().ensureActive()
                    controls.value = controls.value.copy(searchFailed = true, searching = false)
                }
            }
    }

    fun clearSearch() {
        latestSearchQuery = ""
        searchJob?.cancel()
        searchJob = null
        controls.value =
            controls.value.copy(
                searchQuery = "",
                searchResults = emptyList(),
                searchFailed = false,
                searching = false,
                searchMessage = null,
            )
    }

    fun openSearchResult(result: NotebookSearchResult) {
        val highlight =
            result.page.elementId?.let { elementId ->
                OcrSearchHighlight(elementId, latestSearchQuery.trim())
            }
        selectPage(result.page.pageId)
        clearSearch()
        controls.value =
            controls.value.copy(
                selectedStrokeIds = emptySet(),
                selectedElementId = result.page.elementId,
                ocrSearchHighlight = highlight,
                pdfSearchHighlight = result.pdfMatch?.let { PdfSearchHighlight(result.page.pageId, it) },
            )
        result.page.elementId?.let(::regenerateMissingOcrRegions)
    }

    fun recognizeSelectedImage() {
        val element = state.value.selectedElement?.takeIf { it.kind == ElementKind.IMAGE.name } ?: return
        if (!mutationAllowed()) return
        clearRecognition()
        imageOcrFeedback = element.id to recognitionGeneration
        publishImageOcrMessage(element.id, R.string.image_ocr_running)
        regenerateMissingOcrRegions(element.id)
    }

    private fun publishImageOcrMessage(elementId: String, message: Int) {
        if (
            imageOcrFeedback == (elementId to recognitionGeneration) &&
                controls.value.selectedElementId == elementId && mutationAllowed()
        ) {
            controls.value = controls.value.copy(recognitionMessage = getApplication<Application>().getString(message))
        }
    }

    private fun regenerateMissingOcrRegions(elementId: String) {
        if (!mutationAllowed() || !imageOcrInFlight.add(elementId)) return
        viewModelScope.launch {
            try {
                val element = repository.getElement(elementId) ?: return@launch
                if (element.kind != ElementKind.IMAGE.name) return@launch
                if (decodeImageOcrRegions(element.ocrRegions).isNotEmpty()) {
                    publishImageOcrMessage(elementId, R.string.image_ocr_ready)
                    return@launch
                }
                val assetId = element.assetId ?: return@launch
                val recognized = imageOcrRecognizer(assets.file(assetId))
                currentCoroutineContext().ensureActive()
                val text = recognized.text.trim().take(10_000).takeIf(String::isNotEmpty)
                val regions = encodeImageOcrRegions(recognized.regions).takeIf(String::isNotEmpty)
                if (text == null && regions == null) {
                    publishImageOcrMessage(elementId, R.string.recognition_no_text)
                    return@launch
                }
                LibraryMutationGate.withLock {
                    currentCoroutineContext().ensureActive()
                    if (!mutationAllowed()) return@withLock
                    val current = repository.getElement(elementId)
                    if (
                        current != null &&
                            (current.assetId != assetId || decodeImageOcrRegions(current.ocrRegions).isNotEmpty())
                    ) {
                        return@withLock
                    }
                    if (current != null) {
                        repository.updateElement(current.copy(text = text ?: current.text, ocrRegions = regions))
                    }
                    pageHistories.existing(element.pageId)?.let { history ->
                        history.amend { snapshot ->
                            snapshot.copy(
                                elements = snapshot.elements.map { saved ->
                                    if (saved.id == elementId && saved.assetId == assetId) {
                                        saved.copy(text = text ?: saved.text, ocrRegions = regions)
                                    } else {
                                        saved
                                    }
                                },
                            )
                        }
                        if (state.value.selectedPageId == element.pageId) updateHistoryControls(history)
                    }
                    if (current != null) publishImageOcrMessage(elementId, R.string.image_ocr_ready)
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                Log.e(TAG, "Image text recognition failed", failure)
                publishImageOcrMessage(elementId, R.string.image_ocr_failed)
            } finally {
                imageOcrInFlight.remove(elementId)
            }
        }
    }

    fun importImage(
        pageId: String,
        uri: Uri,
        ocrEnabled: Boolean = true,
        onComplete: (Boolean) -> Unit = {},
    ) = mutate(onComplete = onComplete) {
        val page = requireNotNull(state.value.pages.firstOrNull { it.id == pageId })
        val history = history(pageId)
        val asset = imageImporter.importImage(uri).getOrThrow()
        val elementId =
            runCatching {
                val scale =
                    minOf(
                        page.widthPoints * 0.7f / asset.width,
                        page.heightPoints * 0.7f / asset.height,
                    )
                val width = asset.width * scale
                val height = asset.height * scale
                currentCoroutineContext().ensureActive()
                // Do not treat cancellation after a committed insert as an unowned asset.
                withContext(NonCancellable) {
                    repository.addElement(
                        pageId,
                        ElementDraft(
                            kind = ElementKind.IMAGE,
                            x = (page.widthPoints - width) / 2f,
                            y = (page.heightPoints - height) / 2f,
                            width = width,
                            height = height,
                            assetId = asset.id,
                        ),
                    )
                }
            }
            .getOrElse {
                asset.file.delete()
                throw it
            }
        history.push(snapshot(pageId))
        controls.value =
            controls.value.copy(
                tool = EditorTool.LASSO,
                selectedStrokeIds = emptySet(),
                selectedElementId = elementId,
            )
        updateHistoryControls(history)
        if (ocrEnabled) regenerateMissingOcrRegions(elementId)
    }

    fun duplicateSelectedStrokes() {
        val page = state.value.selectedPage ?: return
        val selectedIds = controls.value.selectedStrokeIds
        if (selectedIds.isEmpty()) return
        mutate {
            val history = history(page.id)
            val selected = history.current.strokes.filter { it.id in selectedIds }
            val points = selected.flatMap { it.toStrokePath().points }
            if (points.isEmpty()) return@mutate
            val dx =
                when {
                    points.maxOf { it.x } + SELECTION_DUPLICATE_OFFSET <= page.widthPoints ->
                        SELECTION_DUPLICATE_OFFSET
                    points.minOf { it.x } - SELECTION_DUPLICATE_OFFSET >= 0f ->
                        -SELECTION_DUPLICATE_OFFSET
                    else -> 0f
                }
            val dy =
                when {
                    points.maxOf { it.y } + SELECTION_DUPLICATE_OFFSET <= page.heightPoints ->
                        SELECTION_DUPLICATE_OFFSET
                    points.minOf { it.y } - SELECTION_DUPLICATE_OFFSET >= 0f ->
                        -SELECTION_DUPLICATE_OFFSET
                    else -> 0f
                }
            val firstZ = (history.current.strokes.maxOfOrNull(StrokeEntity::zIndex) ?: -1) + 1
            val copies =
                selected.mapIndexed { index, stroke ->
                    stroke
                        .copy(id = UUID.randomUUID().toString(), zIndex = firstZ + index)
                        .translated(dx, dy)
                }
            val updated = history.current.strokes + copies
            repository.replaceStrokes(page.id, updated)
            history.push(history.current.copy(strokes = updated))
            controls.value =
                controls.value.copy(
                    selectedStrokeIds = copies.mapTo(mutableSetOf(), StrokeEntity::id),
                )
            updateHistoryControls(history)
        }
    }

    fun deleteSelectedStrokes() {
        val pageId = state.value.selectedPage?.id ?: return
        val selectedIds = controls.value.selectedStrokeIds
        if (selectedIds.isEmpty()) return
        mutate {
            val history = history(pageId)
            val existingIds =
                history.current.strokes.mapTo(mutableSetOf(), StrokeEntity::id) intersect selectedIds
            if (existingIds.isEmpty()) return@mutate
            repository.deleteStrokes(pageId, existingIds)
            history.push(
                history.current.copy(
                    strokes = history.current.strokes.filterNot { it.id in existingIds },
                ),
            )
            controls.value = controls.value.copy(selectedStrokeIds = emptySet())
            updateHistoryControls(history)
        }
    }

    fun recolorSelectedStrokes(colorArgb: Int) {
        val pageId = state.value.selectedPage?.id ?: return
        val selectedIds = controls.value.selectedStrokeIds
        if (selectedIds.isEmpty()) return
        mutate {
            val history = history(pageId)
            val rgb = colorArgb and 0x00FFFFFF
            if (history.current.strokes.none { it.id in selectedIds && (it.colorArgb and 0x00FFFFFF) != rgb }) {
                return@mutate
            }
            val updated =
                history.current.strokes.map { stroke ->
                    if (stroke.id in selectedIds) {
                        stroke.copy(
                            colorArgb = (stroke.colorArgb and 0xFF000000.toInt()) or rgb,
                        )
                    } else {
                        stroke
                    }
                }
            repository.replaceStrokes(pageId, updated)
            history.push(history.current.copy(strokes = updated))
            updateHistoryControls(history)
        }
    }

    fun transformSelectedStrokes(scale: Float, rotationDegrees: Float) {
        val page = state.value.selectedPage ?: return
        val selectedIds = controls.value.selectedStrokeIds
        mutate {
            val history = history(page.id)
            val updated =
                transformStrokeSelection(
                    history.current.strokes,
                    selectedIds,
                    page.widthPoints.toFloat(),
                    page.heightPoints.toFloat(),
                    scale,
                    rotationDegrees,
                ) ?: return@mutate
            repository.replaceStrokes(page.id, updated)
            history.push(history.current.copy(strokes = updated))
            updateHistoryControls(history)
        }
    }

    fun importPdf(uri: Uri, onComplete: (Boolean) -> Unit = {}) {
        val afterPageId = state.value.selectedPage?.id
        mutate(onComplete = onComplete) {
            val imported = pdfImporter.import(notebookId, uri, afterPageId)
            val firstPageId = imported.pageIds.first()
            selectedPageId.value = firstPageId
            showHistoryControls(firstPageId)
        }
    }

    fun importWordText(uri: Uri, onComplete: (Boolean) -> Unit = {}) {
        val afterPageId = state.value.selectedPage?.id
        controls.value = controls.value.copy(wordDocumentMessage = null)
        mutate(onComplete = { succeeded ->
            controls.value = controls.value.copy(wordDocumentMessage = getApplication<Application>().getString(
                if (succeeded) R.string.word_import_complete else R.string.word_import_failed,
            ))
            onComplete(succeeded)
        }) {
            val pageIds = wordTextImporter.import(notebookId, uri, afterPageId)
            selectedPageId.value = pageIds.first()
            controls.value = controls.value.copy(tool = EditorTool.TYPE)
            showHistoryControls(pageIds.first())
        }
    }

    fun importPowerPoint(uri: Uri, renderHost: android.view.ViewGroup, onComplete: (Boolean) -> Unit = {}) {
        if (!mutationAllowed() || presentationImportJob?.isActive == true) {
            onComplete(false)
            return
        }
        clearRecognition()
        val anchor = state.value.selectedPage?.id
        controls.value = controls.value.copy(importingPresentation = true, importMessage = null, failed = false)
        presentationImportJob = viewModelScope.launch {
            var succeeded = false
            try {
                LibraryMutationGate.withLock {
                    check(mutationAllowed()) { "Library is unavailable for import" }
                    val firstPage = powerPointImporter.import(notebookId, uri, anchor, renderHost).first().pageIds.first()
                    selectedPageId.value = firstPage
                    showHistoryControls(firstPage)
                    succeeded = true
                }
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                controls.value = controls.value.copy(importMessage = getApplication<Application>().getString(R.string.presentation_import_timeout))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                controls.value = controls.value.copy(importMessage = getApplication<Application>().getString(
                    R.string.presentation_import_failed, error.message.orEmpty().take(300)))
            } finally {
                controls.value = controls.value.copy(importingPresentation = false)
                presentationImportJob = null
                onComplete(succeeded)
            }
        }
    }

    fun cancelPresentationImport() { presentationImportJob?.cancel() }

    fun dismissImportMessage() {
        controls.value = controls.value.copy(importMessage = null)
    }

    fun importPlainText(uri: Uri, onComplete: (Boolean) -> Unit = {}) {
        val anchor = state.value.selectedPage?.id
        controls.value = controls.value.copy(importMessage = null)
        mutate(onComplete = onComplete) {
            try {
                val pages = plainTextImporter.import(notebookId, uri, anchor)
                selectedPageId.value = pages.first()
                controls.value = controls.value.copy(tool = EditorTool.TYPE)
                showHistoryControls(pages.first())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                controls.value = controls.value.copy(importMessage = getApplication<Application>().getString(
                    R.string.plain_text_import_failed, error.message.orEmpty().take(300)))
                throw error
            }
        }
    }

    fun exportWordText(uri: Uri, onComplete: (Boolean) -> Unit = {}) {
        clearRecognition()
        val application = getApplication<Application>()
        fun complete(succeeded: Boolean) {
            controls.value = controls.value.copy(wordDocumentMessage = application.getString(
                if (succeeded) R.string.word_export_complete else R.string.word_export_failed,
            ))
            onComplete(succeeded)
        }
        if (!mutationAllowed()) {
            complete(false)
            return
        }
        // A later edit can fail while the destination is still being written.
        controls.value = controls.value.copy(wordDocumentMessage = null, failed = false)
        viewModelScope.launch {
            var succeeded = false
            try {
                WordTextExporter.export(wordCacheDir, application.contentResolver, uri) {
                    check(mutationAllowed()) { "Library is unavailable for export" }
                    repository.loadNotebookText(notebookId)
                }
                succeeded = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                controls.value = controls.value.copy(failed = true)
            } finally {
                complete(succeeded)
            }
        }
    }

    fun dismissWordDocumentMessage() {
        controls.value = controls.value.copy(wordDocumentMessage = null)
    }

    fun assetFile(id: String): File = assets.file(id)

    /** [detailed] renders an imported page at twice the size, for the large previews in the page overview. */
    suspend fun loadPagePreview(pageId: String, detailed: Boolean = false): PagePreviewData {
        val scale = if (detailed) 2 else 1
        val page = state.value.pages.firstOrNull { it.id == pageId }
        val pdfBackground =
            page?.pdfSourceId?.let { sourceId ->
                val source = repository.getPdfSource(sourceId)
                val pageIndex = page.pdfPageIndex ?: return@let null
                thumbnailRender.withPermit {
                    pdfSandbox.renderPage(assets.requireFile(source.assetId), pageIndex, 150 * scale, 200 * scale)
                        .asImageBitmap()
                }
            }
        val content = repository.getPageContent(pageId, retain = false)
        return PagePreviewData(
            strokes = content?.strokes.orEmpty(),
            elements = content?.elements.orEmpty(),
            blocks = content?.blocks.orEmpty(),
            pdfBackground = pdfBackground,
        )
    }

    suspend fun renderPdfPage(pageId: String, width: Int, height: Int): ImageBitmap? {
        val page = state.value.pages.firstOrNull { it.id == pageId } ?: return null
        shownPdfPage = PdfPageKey(page.id, width, height)
        return renderPdfPage(page, width, height)
    }

    /** One zoomed-in part of a page. It changes with every pan, so it is not worth caching. */
    suspend fun renderPdfArea(pageId: String, area: PdfRenderArea): ImageBitmap? {
        val page = state.value.pages.firstOrNull { it.id == pageId } ?: return null
        val source = repository.getPdfSource(page.pdfSourceId ?: return null)
        return pdfSandbox
            .renderArea(assets.requireFile(source.assetId), page.pdfPageIndex ?: return null, area)
            .asImageBitmap()
    }

    private suspend fun renderPdfPage(page: PageEntity, width: Int, height: Int): ImageBitmap? {
        val sourceId = page.pdfSourceId ?: return null
        val pageIndex = page.pdfPageIndex ?: return null
        val key = PdfPageKey(page.id, width, height)
        pdfPages[key]?.let { return it }
        val source = repository.getPdfSource(sourceId)
        return pdfSandbox
            .renderPage(assets.requireFile(source.assetId), pageIndex, width, height)
            .asImageBitmap()
            .also { pdfPages.put(key, it) }
    }

    fun cleanSelectedShape(kind: ShapeKind) {
        val page = state.value.selectedPage ?: return
        mutate {
            val selectedIds = controls.value.selectedStrokeIds
            if (selectedIds.isEmpty()) return@mutate
            val history = history(page.id)
            val selectedStrokes = history.current.strokes.filter { it.id in selectedIds }
            // Match the existing geometry order: the earliest selected stroke supplies the style.
            val style = selectedStrokes.firstOrNull() ?: return@mutate
            val paths = selectedStrokes.map(StrokeEntity::toStrokePath)
            val box = shapeBox(paths) ?: return@mutate
            val draft =
                if (kind == ShapeKind.LINE || kind == ShapeKind.ARROW) {
                    val start = paths.first().points.first()
                    val end = paths.last().points.last()
                    val transform =
                        segmentShapeTransform(start, end)?.let {
                            clampElementTransform(
                                it, page.widthPoints.toFloat(), page.heightPoints.toFloat(), MIN_LINE_LENGTH,
                            )
                        } ?: return@mutate
                    ElementDraft(
                        kind = ElementKind.SHAPE,
                        x = transform.x,
                        y = transform.y,
                        width = transform.width,
                        height = transform.height,
                        rotation = transform.rotation,
                        shapeKind = kind.name,
                    )
                } else {
                    val width = box.width.coerceAtLeast(24f).coerceAtMost(page.widthPoints.toFloat())
                    val height = box.height.coerceAtLeast(24f).coerceAtMost(page.heightPoints.toFloat())
                    ElementDraft(
                        kind = ElementKind.SHAPE,
                        x = box.left.coerceIn(0f, page.widthPoints - width),
                        y = box.top.coerceIn(0f, page.heightPoints - height),
                        width = width,
                        height = height,
                        shapeKind = kind.name,
                    )
                }
            repository.replaceStrokesWithElement(page.id, selectedIds,
                draft.copy(colorArgb = style.colorArgb, strokeWidth = style.size))
            history.push(snapshot(page.id))
            controls.value =
                controls.value.copy(selectedStrokeIds = emptySet(), selectedElementId = null)
            updateHistoryControls(history)
        }
    }

    fun recognizeSelectedHandwriting(language: RecognitionLanguage) {
        clearRecognition()
        val page = state.value.selectedPage ?: return
        val selectedIds = controls.value.selectedStrokeIds.toSet()
        val tool = controls.value.tool
        val generation = recognitionGeneration
        if (selectedIds.isEmpty() || !mutationAllowed()) return
        handwritingConversionJob = viewModelScope.launch {
            try {
                val capture =
                    LibraryMutationGate.withLock {
                        currentCoroutineContext().ensureActive()
                        if (
                            !mutationAllowed() ||
                            generation != recognitionGeneration ||
                            state.value.selectedPage?.id != page.id ||
                            controls.value.tool != tool ||
                            controls.value.selectedStrokeIds != selectedIds
                        ) {
                            return@withLock null
                        }
                        val strokesById = repository.getStrokes(page.id).associateBy(StrokeEntity::id)
                        val selected = selectedIds.map { strokesById[it] ?: return@withLock null }
                        val payload =
                            recognitionPayload(
                                page,
                                selected,
                                maxStrokes = MAX_CONVERSION_STROKES,
                                maxPoints = MAX_CONVERSION_POINTS,
                                maxDurationMillis = MAX_CONVERSION_DURATION_MS,
                            )
                        if (payload == null) {
                            controls.value =
                                controls.value.copy(
                                    recognitionMessage =
                                        getApplication<Application>().getString(
                                            R.string.recognition_selection_too_large,
                                        ),
                                )
                            return@withLock null
                        }
                        CapturedHandwritingConversion(
                            generation = generation,
                            pageId = page.id,
                            tool = tool,
                            selectedIds = selectedIds,
                            request = payload.request,
                            sources = selected.map { it.recognitionSource() },
                        )
                    } ?: return@launch
                val recognizer = recognizerProvider(language)
                val candidates =
                    try {
                        recognizer.recognize(capture.request)
                    } finally {
                        recognizer.close()
                    }
                        .map { it.text.trim().take(10_000) }
                        .filter(String::isNotEmpty)
                        .distinct()
                        .take(5)
                currentCoroutineContext().ensureActive()
                LibraryMutationGate.withLock {
                    currentCoroutineContext().ensureActive()
                    if (!revalidateHandwritingConversion(capture)) return@withLock
                    if (candidates.isEmpty()) {
                        controls.value =
                            controls.value.copy(
                                recognitionMessage =
                                    getApplication<Application>().getString(R.string.recognition_no_text),
                            )
                        return@withLock
                    }
                    pendingHandwritingConversion =
                        PendingHandwritingConversion(
                            pageId = capture.pageId,
                            sources = capture.sources,
                            candidates = candidates,
                        )
                    controls.value =
                        controls.value.copy(
                            recognitionMessage = null,
                            handwritingCandidates = candidates,
                        )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (
                    generation != recognitionGeneration ||
                    state.value.selectedPage?.id != page.id ||
                    controls.value.tool != tool ||
                    controls.value.selectedStrokeIds != selectedIds ||
                    !mutationAllowed()
                ) {
                    return@launch
                }
                val message =
                    if (error.message?.contains("not downloaded", ignoreCase = true) == true) {
                        R.string.recognition_model_required
                    } else {
                        R.string.recognition_unavailable
                    }
                controls.value =
                    controls.value.copy(
                        recognitionMessage = getApplication<Application>().getString(message),
                        handwritingCandidates = emptyList(),
                    )
            }
        }
    }

    private suspend fun revalidateHandwritingConversion(capture: CapturedHandwritingConversion): Boolean {
        if (!isHandwritingConversionCurrent(capture)) return false
        val page = repository.getPages(notebookId).firstOrNull { it.id == capture.pageId } ?: return false
        if (
            page.widthPoints.toFloat() != capture.request.pageWidth ||
            page.heightPoints.toFloat() != capture.request.pageHeight
        ) {
            return false
        }
        val strokesById = repository.getStrokes(capture.pageId).associateBy(StrokeEntity::id)
        return capture.sources.all { source -> strokesById[source.id]?.let(source::matches) == true } &&
            isHandwritingConversionCurrent(capture)
    }

    private fun isHandwritingConversionCurrent(capture: CapturedHandwritingConversion): Boolean =
        mutationAllowed() &&
            capture.generation == recognitionGeneration &&
            state.value.selectedPage?.id == capture.pageId &&
            controls.value.tool == capture.tool &&
            controls.value.selectedStrokeIds == capture.selectedIds

    fun addHandwritingCandidateToPage(candidate: String) {
        val conversion = pendingHandwritingConversion ?: return
        if (candidate !in conversion.candidates) return
        pendingHandwritingConversion = null
        controls.value = controls.value.copy(handwritingCandidates = emptyList())
        mutate {
            val strokesById = repository.getStrokes(conversion.pageId).associateBy(StrokeEntity::id)
            if (conversion.sources.any { source -> strokesById[source.id]?.let(source::matches) != true }) {
                return@mutate
            }
            val existing = repository.getBlocks(conversion.pageId).singleOrNull()?.text.orEmpty().trimEnd()
            val updated = if (existing.isEmpty()) candidate else "$existing\n$candidate"
            val history = history(conversion.pageId)
            repository.updatePageText(conversion.pageId, updated)
            history.push(snapshot(conversion.pageId))
            controls.value = controls.value.copy(selectedStrokeIds = emptySet())
            updateHistoryControls(history)
        }
    }

    fun dismissHandwritingCandidates() {
        pendingHandwritingConversion = null
        controls.value = controls.value.copy(handwritingCandidates = emptyList())
    }

    fun addMath(pageId: String, expression: String) = mutate {
        val source = expression.trim().let { value -> if (value.endsWith('=')) value else "$value=" }
        val variables =
            mathVariablesFromText(
                repository.getBlocks(pageId).sortedBy(BlockEntity::orderIndex).joinToString("\n") {
                    it.text.orEmpty()
                },
            )
        val result = formatMathResult(evaluateExpression(source, variables).getOrThrow(), source)
        val page = requireNotNull(state.value.pages.firstOrNull { it.id == pageId })
        val history = history(pageId)
        repository.addElement(
            pageId,
            ElementDraft(
                kind = ElementKind.MATH,
                x = page.widthPoints * 0.15f,
                y = page.heightPoints * 0.35f,
                width = page.widthPoints * 0.7f,
                height = 64f,
                expression = source,
                resultText = "${source.dropLast(1).trim()} = $result",
            ),
        )
        history.push(snapshot(pageId))
        updateHistoryControls(history)
    }

    fun chooseMathCandidate(candidate: InkMathCandidate) {
        val ambiguity = pendingMathAmbiguity ?: return
        if (candidate !in ambiguity.candidates) return
        pendingMathAmbiguity = null
        controls.value =
            controls.value.copy(
                recognitionMessage = null,
                ambiguousMathCandidates = emptyList(),
            )
        if (!mutationAllowed()) return
        candidateChoiceJob?.cancel()
        candidateChoiceJob =
            viewModelScope.launch {
                try {
                    LibraryMutationGate.withLock {
                        if (
                            mutationAllowed() &&
                                revalidateRecognition(ambiguity.capture)
                        ) {
                            insertRecognizedMath(ambiguity.capture, candidate)
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    publishRecognitionMessage(
                        ambiguity.capture.generation,
                        getApplication<Application>().getString(R.string.recognition_unavailable),
                    )
                }
            }
    }

    fun dismissMathCandidates() {
        pendingMathAmbiguity = null
        controls.value = controls.value.copy(ambiguousMathCandidates = emptyList())
    }

    fun exportPdf(uri: Uri, onComplete: (Boolean) -> Unit = {}) {
        clearRecognition()
        if (!mutationAllowed()) {
            onComplete(false)
            return
        }
        val application = getApplication<Application>()
        val resolver = application.contentResolver
        viewModelScope.launch {
            var succeeded = false
            try {
                withContext(Dispatchers.IO) {
                    withPdfExportSnapshot(
                        cacheDir = application.cacheDir,
                        assets = assets,
                        loadContent = {
                            check(mutationAllowed()) { "Library is unavailable for export" }
                            repository.loadNotebook(notebookId)
                        },
                    ) { content, exportAssets ->
                        writePdfToDestination(
                            cacheDir = application.cacheDir,
                            render = { output ->
                                PdfExporter(exportAssets).write(content, output) { source, page, width, height ->
                                    pdfSandbox.renderPage(
                                        exportAssets.requireFile(source.assetId),
                                        requireNotNull(page.pdfPageIndex),
                                        width,
                                        height,
                                    )
                                }
                            },
                            openDestination = { resolver.openOutputStream(uri, "rwt") },
                            deleteDestination = {
                                check(DocumentsContract.deleteDocument(resolver, uri)) {
                                    "Incomplete PDF destination could not be deleted"
                                }
                            },
                        )
                    }
                }
                succeeded = true
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                controls.value = controls.value.copy(failed = true)
            } finally {
                onComplete(succeeded)
            }
        }
    }

    fun undo() {
        val pageId = state.value.selectedPage?.id ?: return
        mutate(cancelRecognition = false) {
            clearRecognition()
            val history = history(pageId)
            val snapshot =
                history.undo { previous ->
                    repository.replacePageContent(pageId, previous.strokes, previous.elements, previous.blocks)
                } ?: return@mutate
            controls.value =
                controls.value.copy(
                    selectedStrokeIds = emptySet(),
                    selectedElementId =
                        controls.value.selectedElementId?.takeIf { id ->
                            snapshot.elements.any { it.id == id }
                        },
                )
            updateHistoryControls(history)
        }
    }

    fun redo() {
        val pageId = state.value.selectedPage?.id ?: return
        mutate(cancelRecognition = false) {
            clearRecognition()
            val history = history(pageId)
            val snapshot =
                history.redo { next ->
                    repository.replacePageContent(pageId, next.strokes, next.elements, next.blocks)
                } ?: return@mutate
            controls.value =
                controls.value.copy(
                    selectedStrokeIds = emptySet(),
                    selectedElementId =
                        controls.value.selectedElementId?.takeIf { id ->
                            snapshot.elements.any { it.id == id }
                        },
                )
            updateHistoryControls(history)
        }
    }

    private suspend fun history(pageId: String): PageHistory<PageSnapshot> {
        val latest = snapshot(pageId)
        val existing = pageHistories.existing(pageId)
        if (existing != null && existing.current.hasSameContent(latest)) return existing
        if (existing != null) {
            pageHistories.remove(pageId)
            if (state.value.selectedPage?.id == pageId) {
                controls.value = controls.value.copy(
                    canUndo = false,
                    canRedo = false,
                    recognitionMessage = getApplication<Application>().getString(R.string.editor_history_refreshed),
                )
            }
        }
        return pageHistories.history(pageId, latest)
    }

    private fun showHistoryControls(pageId: String?) {
        dismissPdfSelection()
        val history = pageId?.let(pageHistories::existing)
        controls.value =
            controls.value.copy(
                selectedStrokeIds = emptySet(),
                selectedElementId = null,
                canUndo = history?.canUndo == true,
                canRedo = history?.canRedo == true,
            )
    }

    private fun updateHistoryControls(history: PageHistory<PageSnapshot>) {
        controls.value = controls.value.copy(canUndo = history.canUndo, canRedo = history.canRedo)
    }

    private suspend fun snapshot(pageId: String): PageSnapshot {
        val content = repository.getPageContent(pageId)
        return PageSnapshot(content?.strokes.orEmpty(), content?.elements.orEmpty(), content?.blocks.orEmpty())
    }

    /** Reads and decodes the pages next to [pageId], so turning a page needs no further ink work. */
    private fun preloadNeighbors(pageId: String) {
        neighborPreload?.cancel()
        neighborPreload = viewModelScope.launch {
            delay(NEIGHBOR_PRELOAD_DELAY_MS)
            val notebookPages = pages.value
            val index = notebookPages.indexOfFirst { it.id == pageId }
            if (index < 0) return@launch
            listOf(index + 1, index - 1).mapNotNull(notebookPages::getOrNull).forEach { neighbor ->
                preload("neighbouring page") {
                    val strokes = repository.getPageContent(neighbor.id)?.strokes.orEmpty()
                    if (inkCache.hasRoomFor(strokes.size)) inkCache.preload(strokes, NEIGHBOR_PRELOAD_PARALLELISM)
                }
                preload("neighbouring PDF page") { preloadPdfPage(neighbor, notebookPages[index]) }
            }
        }
    }

    private suspend fun preloadPdfPage(neighbor: PageEntity, shown: PageEntity) {
        val size = shownPdfPage?.takeIf { it.pageId == shown.id } ?: return
        if (neighbor.widthPoints != shown.widthPoints || neighbor.heightPoints != shown.heightPoints) return
        renderPdfPage(neighbor, size.width, size.height)
    }

    /** Preloading is only a head start: opening the page does the same work again and reports its failure. */
    private suspend fun preload(what: String, load: suspend () -> Unit) {
        try {
            load()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "Could not preload the $what", failure)
        }
    }

    private fun mutate(
        cancelRecognition: Boolean = true,
        onComplete: (Boolean) -> Unit = {},
        block: suspend () -> Unit,
    ) {
        if (cancelRecognition) clearRecognition()
        if (!mutationAllowed()) {
            onComplete(false)
            return
        }
        viewModelScope.launch {
            LibraryMutationGate.withLock {
                if (!mutationAllowed()) {
                    onComplete(false)
                    return@withLock
                }
                val didFail = runCatching { block() }.isFailure
                controls.value = controls.value.copy(failed = didFail)
                onComplete(!didFail)
            }
        }
    }

    private fun scheduleRecognition(
        pageId: String,
        strokeId: String,
        language: RecognitionLanguage,
        callbackEpoch: Long,
        toolAtFinish: EditorTool,
    ) {
        if (
            callbackEpoch != recognitionInvalidationEpoch ||
                controls.value.tool != toolAtFinish
        ) {
            return
        }
        recognitionJob?.cancel()
        if (pendingRecognitionPageId != pageId || pendingRecognitionLanguage != language) {
            pendingRecognitionStrokeIds.clear()
        }
        pendingRecognitionPageId = pageId
        pendingRecognitionLanguage = language
        pendingRecognitionStrokeIds += strokeId
        while (pendingRecognitionStrokeIds.size > MAX_RECOGNITION_STROKES) {
            pendingRecognitionStrokeIds.removeAt(0)
        }
        pendingMathAmbiguity = null
        recognitionGeneration++
        val generation = recognitionGeneration
        controls.value =
            controls.value.copy(
                recognitionMessage = null,
                ambiguousMathCandidates = emptyList(),
            )
        recognitionJob =
            viewModelScope.launch {
                recognitionDelay()
                recognizePendingBurst(generation)
            }
    }

    private suspend fun recognizePendingBurst(generation: Long) {
        val capture =
            try {
                LibraryMutationGate.withLock {
                    captureRecognition(generation)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                publishRecognitionMessage(
                    generation,
                    getApplication<Application>().getString(R.string.recognition_unavailable),
                )
                return
            } ?: return
        val candidates =
            try {
                val recognizer = recognizerProvider(capture.language)
                try {
                    recognizer.recognize(capture.request)
                } finally {
                    recognizer.close()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: IllegalStateException) {
                val message =
                    if (error.message?.contains("not downloaded", ignoreCase = true) == true) {
                        getApplication<Application>().getString(R.string.recognition_model_required)
                    } else {
                        getApplication<Application>().getString(R.string.recognition_unavailable)
                    }
                publishRecognitionMessage(generation, message)
                return
            } catch (_: Exception) {
                publishRecognitionMessage(
                    generation,
                    getApplication<Application>().getString(R.string.recognition_unavailable),
                )
                return
            }
        val variables =
            mathVariablesFromText(
                state.value.selectedBlocks.sortedBy(BlockEntity::orderIndex).joinToString("\n") { it.text.orEmpty() },
            )
        val decision = decideInkMath(candidates, variables)
        try {
            LibraryMutationGate.withLock {
                if (!revalidateRecognition(capture)) return@withLock
                when (decision) {
                    is InkMathDecision.Unique -> insertRecognizedMath(capture, decision.candidate)
                    is InkMathDecision.Ambiguous -> {
                        pendingMathAmbiguity = PendingMathAmbiguity(capture, decision.candidates)
                        controls.value =
                            controls.value.copy(
                                recognitionMessage = null,
                                ambiguousMathCandidates = decision.candidates,
                            )
                    }
                    InkMathDecision.None -> {
                        pendingMathAmbiguity = null
                        controls.value =
                            controls.value.copy(
                                recognitionMessage = null,
                                ambiguousMathCandidates = emptyList(),
                            )
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            publishRecognitionMessage(
                generation,
                getApplication<Application>().getString(R.string.recognition_unavailable),
            )
        }
    }

    private suspend fun captureRecognition(generation: Long): CapturedRecognition? {
        if (generation != recognitionGeneration) return null
        val pageId = pendingRecognitionPageId ?: return null
        val language = pendingRecognitionLanguage ?: return null
        val strokeIds = pendingRecognitionStrokeIds.toList()
        pendingRecognitionStrokeIds.clear()
        pendingRecognitionPageId = null
        pendingRecognitionLanguage = null
        if (strokeIds.isEmpty() || state.value.selectedPage?.id != pageId) return null
        val page = repository.getPages(notebookId).firstOrNull { it.id == pageId } ?: return null
        val strokesById = snapshot(pageId).strokes.associateBy(StrokeEntity::id)
        val sourceStrokes = strokeIds.map { strokesById[it] ?: return null }
        val sources = sourceStrokes.map { it.recognitionSource() }
        val payload = recognitionPayload(page, sourceStrokes) ?: return null
        return CapturedRecognition(
            generation = generation,
            language = language,
            request = payload.request,
            sources = sources,
            bounds = payload.bounds,
        )
    }

    private fun recognitionPayload(
        page: PageEntity,
        sourceStrokes: List<StrokeEntity>,
        maxStrokes: Int = MAX_RECOGNITION_STROKES,
        maxPoints: Int = MAX_RECOGNITION_POINTS,
        maxDurationMillis: Long = MAX_RECOGNITION_DURATION_MS,
    ): RecognitionPayload? {
        if (sourceStrokes.size !in 1..maxStrokes) return null
        var pointCount = 0
        val recognitionStrokes =
            sourceStrokes.map { stroke ->
                val inputs = stroke.toInkStroke().inputs
                if (inputs.size > maxPoints - pointCount) return null
                pointCount += inputs.size
                RecognitionStroke(
                    (0 until inputs.size).map { index ->
                        val input = inputs[index]
                        RecognitionPoint(input.x, input.y, input.elapsedTimeMillis)
                    },
                )
            }
        val points = recognitionStrokes.flatMap(RecognitionStroke::points)
        val burstDuration = recognitionBurstDurationMillis(recognitionStrokes)
        if (points.isEmpty() || burstDuration == null || burstDuration > maxDurationMillis) {
            return null
        }
        val request =
            boundedRecognitionRequest(
                pageId = page.id,
                pageWidth = page.widthPoints.toFloat(),
                pageHeight = page.heightPoints.toFloat(),
                fingerprints = sourceStrokes.map { it.recognitionFingerprint() },
                strokes = recognitionStrokes,
                maxStrokes = maxStrokes,
                maxPoints = maxPoints,
            ) ?: return null
        return RecognitionPayload(
            request = request,
            bounds =
                RecognitionBounds(
                    left = points.minOf(RecognitionPoint::x),
                    top = points.minOf(RecognitionPoint::y),
                    right = points.maxOf(RecognitionPoint::x),
                    bottom = points.maxOf(RecognitionPoint::y),
                ),
        )
    }

    private suspend fun revalidateRecognition(capture: CapturedRecognition): Boolean {
        if (
            capture.generation != recognitionGeneration ||
                appliedRecognitionGeneration == capture.generation ||
                state.value.selectedPage?.id != capture.request.pageId ||
                repository.getPages(notebookId).none { it.id == capture.request.pageId }
        ) {
            return false
        }
        val strokesById = snapshot(capture.request.pageId).strokes.associateBy(StrokeEntity::id)
        return capture.sources.all { source ->
            strokesById[source.id]?.let(source::matches) == true
        } &&
            capture.generation == recognitionGeneration &&
            state.value.selectedPage?.id == capture.request.pageId
    }

    private suspend fun insertRecognizedMath(
        capture: CapturedRecognition,
        candidate: InkMathCandidate,
    ) =
        withContext(NonCancellable) {
            if (appliedRecognitionGeneration == capture.generation) return@withContext
            val page =
                repository.getPages(notebookId).firstOrNull { it.id == capture.request.pageId }
                    ?: return@withContext
            val pageWidth = page.widthPoints.toFloat()
            val pageHeight = page.heightPoints.toFloat()
            val width =
                maxOf(MATH_ELEMENT_MIN_WIDTH, capture.bounds.right - capture.bounds.left)
                    .coerceAtMost(pageWidth)
            val height = MATH_ELEMENT_HEIGHT.coerceAtMost(pageHeight)
            val rightX = capture.bounds.right + MATH_ELEMENT_GAP
            val fitsRight = rightX + width <= pageWidth
            val transform =
                clampElementTransform(
                    ElementTransform(
                        x = if (fitsRight) rightX else capture.bounds.left,
                        y = if (fitsRight) capture.bounds.top else capture.bounds.bottom + MATH_ELEMENT_GAP,
                        width = width,
                        height = height,
                        rotation = 0f,
                    ),
                    pageWidth,
                    pageHeight,
                ) ?: return@withContext
            val history = history(page.id)
            if (!mutationAllowed()) return@withContext
            val preInsert = snapshot(page.id)
            recognitionWriteBoundary()
            if (!revalidateRecognition(capture) || !mutationAllowed()) return@withContext
            recognitionCommitInProgress = true
            try {
                var inserted = false
                var rollbackAttempted = false
                try {
                    val insertedElement =
                        repository.addElementEntity(
                            page.id,
                            ElementDraft(
                                kind = ElementKind.MATH,
                                x = transform.x,
                                y = transform.y,
                                width = transform.width,
                                height = transform.height,
                                rotation = transform.rotation,
                                expression = candidate.expression,
                                resultText = "${candidate.expression.dropLast(1).trim()} = ${candidate.result}",
                            ),
                        )
                    inserted = true
                    recognitionCommitBoundary()
                    if (
                        capture.generation != recognitionGeneration ||
                            state.value.selectedPage?.id != capture.request.pageId ||
                            !mutationAllowed()
                    ) {
                        rollbackAttempted = true
                        try {
                            restoreRecognitionSnapshot(page.id, preInsert)
                        } catch (rollbackFailure: Exception) {
                            invalidateHistoryAfterRollbackFailure(page.id)
                            throw rollbackFailure
                        }
                        return@withContext
                    }
                    history.push(preInsert.copy(elements = preInsert.elements + insertedElement))
                } catch (failure: Exception) {
                    if (inserted && !rollbackAttempted) {
                        try {
                            restoreRecognitionSnapshot(page.id, preInsert)
                        } catch (rollbackFailure: Exception) {
                            failure.addSuppressed(rollbackFailure)
                            invalidateHistoryAfterRollbackFailure(page.id)
                        }
                    }
                    throw failure
                }
                appliedRecognitionGeneration = capture.generation
                pendingMathAmbiguity = null
                updateHistoryControls(history)
                controls.value =
                    controls.value.copy(
                        recognitionMessage = null,
                        ambiguousMathCandidates = emptyList(),
                    )
            } finally {
                recognitionCommitInProgress = false
            }
        }

    private suspend fun restoreRecognitionSnapshot(pageId: String, snapshot: PageSnapshot) {
        repository.replacePageContent(
            pageId,
            snapshot.strokes,
            snapshot.elements,
            snapshot.blocks,
        )
    }

    private suspend fun invalidateHistoryAfterRollbackFailure(pageId: String) {
        pageHistories.remove(pageId)
        try {
            if (repository.getPages(notebookId).any { it.id == pageId }) {
                pageHistories.history(pageId, snapshot(pageId))
            }
        } catch (_: Exception) {
            pageHistories.remove(pageId)
        }
        controls.value =
            controls.value.copy(
                selectedStrokeIds = emptySet(),
                selectedElementId = null,
                canUndo = false,
                canRedo = false,
                failed = true,
            )
    }

    private fun recognitionBurstDurationMillis(strokes: List<RecognitionStroke>): Long? {
        var total = 0L
        strokes.forEachIndexed { index, stroke ->
            val first = stroke.points.firstOrNull()?.timeMillis ?: return null
            if (first < 0L) return null
            var previous = first
            stroke.points.drop(1).forEach { point ->
                if (point.timeMillis < previous) return null
                previous = point.timeMillis
            }
            if (index > 0) {
                total = safeDurationSum(total, RECOGNITION_STROKE_SEPARATOR_MS) ?: return null
            }
            total = safeDurationSum(total, previous - first) ?: return null
        }
        return total
    }

    private fun safeDurationSum(current: Long, value: Long): Long? {
        if (value < 0L || current > Long.MAX_VALUE - value) return null
        return current + value
    }

    private fun publishRecognitionMessage(generation: Long, message: String) {
        if (generation != recognitionGeneration) return
        pendingMathAmbiguity = null
        controls.value =
            controls.value.copy(
                recognitionMessage = message,
                ambiguousMathCandidates = emptyList(),
            )
    }

    private fun clearRecognition() {
        recognitionInvalidationEpoch++
        recognitionGeneration++
        recognitionJob?.cancel()
        recognitionJob = null
        candidateChoiceJob?.cancel()
        candidateChoiceJob = null
        handwritingConversionJob?.cancel()
        handwritingConversionJob = null
        pendingRecognitionStrokeIds.clear()
        pendingRecognitionPageId = null
        pendingRecognitionLanguage = null
        pendingMathAmbiguity = null
        pendingHandwritingConversion = null
        recognitionBurstSession = null
        controls.value =
            controls.value.copy(
                recognitionMessage = null,
                ambiguousMathCandidates = emptyList(),
                handwritingCandidates = emptyList(),
            )
    }

    private fun invalidateRecognitionForNewInk(
        pageId: String,
        language: RecognitionLanguage,
        tool: EditorTool,
    ): Long {
        val session = recognitionBurstSession
        if (
            session == null ||
                session.pageId != pageId ||
                session.language != language ||
                session.tool != tool
        ) {
            recognitionInvalidationEpoch++
            pendingRecognitionStrokeIds.clear()
            pendingRecognitionPageId = null
            pendingRecognitionLanguage = null
            recognitionBurstSession =
                RecognitionBurstSession(
                    pageId = pageId,
                    language = language,
                    tool = tool,
                    epoch = recognitionInvalidationEpoch,
                )
        }
        recognitionGeneration++
        recognitionJob?.cancel()
        recognitionJob = null
        candidateChoiceJob?.cancel()
        candidateChoiceJob = null
        pendingMathAmbiguity = null
        controls.value =
            controls.value.copy(
                recognitionMessage = null,
                ambiguousMathCandidates = emptyList(),
            )
        return requireNotNull(recognitionBurstSession).epoch
    }

    private fun StrokeEntity.recognitionSource(): RecognitionSource =
        RecognitionSource(id, brushKind, colorArgb, size, epsilon, inputs.copyOf())

    private fun StrokeEntity.recognitionFingerprint(): RecognitionFingerprint {
        var hash = id.hashCode()
        hash = 31 * hash + brushKind.hashCode()
        hash = 31 * hash + colorArgb
        hash = 31 * hash + size.toBits()
        hash = 31 * hash + epsilon.toBits()
        hash = 31 * hash + inputs.contentHashCode()
        return RecognitionFingerprint(id, hash)
    }

    private fun showSmartShapePreview(id: String) {
        controls.value = controls.value.copy(smartShapePreviewId = id)
        viewModelScope.launch {
            delay(SMART_SHAPE_PREVIEW_MS)
            if (controls.value.smartShapePreviewId == id) {
                controls.value = controls.value.copy(smartShapePreviewId = null)
            }
        }
    }

    override fun onCleared() {
        recognitionJob?.cancel()
        candidateChoiceJob?.cancel()
        handwritingConversionJob?.cancel()
        searchJob?.cancel()
        // ponytail: orphan images wait for LibraryViewModel cleanup;
        // a global sweep can break another editor's live undo.
    }

    private companion object {
        const val TAG = "EditorViewModel"
        const val DEFAULT_CHAPTER_COLOR = 0xFF3156D9.toInt()
        const val PAGE_HISTORY_MAX_BYTES = 8 * 1024 * 1024
        const val PAGE_HISTORY_MAX_PAGES = 4
        const val PDF_CACHE_KIBIBYTES = 48 * 1024
        const val INK_CACHE_PAGES = 3
        const val INK_CACHE_STROKES = 6_000
        const val INK_PRELOAD_PARALLELISM = 4
        const val NEIGHBOR_PRELOAD_DELAY_MS = 150L
        const val NEIGHBOR_PRELOAD_PARALLELISM = 2
        const val SMART_SHAPE_PREVIEW_MS = 900L
        const val RECOGNITION_DEBOUNCE_MS = 1_000L
        const val MAX_RECOGNITION_STROKES = 32
        const val MAX_RECOGNITION_POINTS = 4_096
        const val MAX_RECOGNITION_DURATION_MS = 10_000L
        const val MAX_CONVERSION_STROKES = 128
        const val MAX_CONVERSION_POINTS = 16_384
        const val MAX_CONVERSION_DURATION_MS = 60_000L
        const val RECOGNITION_STROKE_SEPARATOR_MS = 1L
        const val MATH_ELEMENT_MIN_WIDTH = 160f
        const val MATH_ELEMENT_HEIGHT = 64f
        const val MATH_ELEMENT_GAP = 12f
        const val SELECTION_DUPLICATE_OFFSET = 12f
    }
}
