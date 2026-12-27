package com.majkeylab.seliadocs.data

import androidx.room.withTransaction
import com.majkeylab.seliadocs.editor.clampElementTransform
import com.majkeylab.seliadocs.editor.minimumTransformSize
import com.majkeylab.seliadocs.editor.transform
import com.majkeylab.seliadocs.documents.MAX_WORD_TEXT_PAGES
import com.majkeylab.seliadocs.recognition.MAX_OCR_REGION_DATA_LENGTH
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

internal const val SEARCH_QUERY_MAX_LENGTH = 256
private const val SEARCH_RESULT_LIMIT = 100
private const val SEARCH_SNIPPET_LENGTH = 240
internal const val LIBRARY_SEARCH_LIMIT = 50
// Android 10 and 11 accept at most 999 variables in one SQLite statement.
private const val SQL_ID_BATCH = 500

internal class SeliaDocsRepository(
    private val database: SeliaDocsDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
    private val idFactory: () -> String = { UUID.randomUUID().toString() },
) {
    private val notebooks = database.notebookDao()
    private val pageContent = database.pageDao()
    private val contentCache = PageContentCache()

    fun observeNotebooks(query: String = "", trash: Boolean = false): Flow<List<NotebookEntity>> =
        notebooks.observeNotebooks(query.trim(), trash)

    fun observeNotebook(id: String): Flow<NotebookEntity> =
        notebooks.observeNotebook(id).filterNotNull()

    fun observePages(notebookId: String): Flow<List<PageEntity>> =
        notebooks.observePages(notebookId)

    fun observePageCounts(): Flow<Map<String, Int>> =
        notebooks.observePageCounts()
            .map { counts -> counts.associate { it.notebookId to it.pageCount } }
            .distinctUntilChanged()

    fun observeChapters(notebookId: String): Flow<List<ChapterEntity>> =
        notebooks.observeChapters(notebookId)

    fun observePdfSources(notebookId: String): Flow<List<PdfSourceEntity>> =
        notebooks.observePdfSources(notebookId)

    fun observeStrokes(pageId: String): Flow<List<StrokeEntity>> =
        pageContent.observeStrokes(pageId)

    fun observeElements(pageId: String): Flow<List<ElementEntity>> =
        pageContent.observeElements(pageId)

    fun observeBlocks(pageId: String): Flow<List<BlockEntity>> =
        pageContent.observeBlocks(pageId)

    fun observePageContent(pageId: String): Flow<PageContentSnapshot?> =
        notebooks.observePage(pageId).distinctUntilChanged().map { page -> page?.let { getPageContent(it.id) } }

    /**
     * Reads the ink rows only when the page revision differs from the cached one. Pass [retain] = false for a
     * one-off read, such as a preview, that must not push the open pages out of the cache.
     */
    suspend fun getPageContent(pageId: String, retain: Boolean = true): PageContentSnapshot? {
        val page = notebooks.getPage(pageId) ?: return null
        contentCache.current(page)?.let { return it }
        val loaded = pageContent.getPageContent(pageId) ?: return null
        return withContext(Dispatchers.Default) {
            val content = loaded.canonical(contentCache.latest(pageId))
            if (retain) contentCache.put(content)
            content
        }
    }

    suspend fun createNotebook(request: CreateNotebookRequest): String {
        val title = request.title.trim()
        require(title.isNotEmpty())
        val notebookId = idFactory()
        val pageId = idFactory()
        val now = clock()
        val (width, height) = pageSize(request.orientation)
        database.withTransaction {
            notebooks.insertNotebook(
                NotebookEntity(
                    id = notebookId,
                    title = title,
                    coverColor = request.coverColor.name,
                    coverPattern = request.coverPattern.name,
                    defaultPaper = request.paper.name,
                    orientation = request.orientation.name,
                    fingerDrawing = request.fingerDrawing,
                    favorite = false,
                    createdAt = now,
                    updatedAt = now,
                    trashedAt = null,
                ),
            )
            notebooks.insertPage(
                PageEntity(
                    id = pageId,
                    notebookId = notebookId,
                    pageIndex = 0,
                    paper = request.paper.name,
                    widthPoints = width,
                    heightPoints = height,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        }
        return notebookId
    }

    suspend fun getNotebook(id: String): NotebookEntity =
        requireNotNull(notebooks.getNotebook(id)) { "Notebook not found" }

    suspend fun getAllNotebooks(): List<NotebookEntity> = notebooks.getAllNotebooks()

    suspend fun getPages(notebookId: String): List<PageEntity> = notebooks.getPages(notebookId)

    suspend fun getPage(id: String): PageEntity? = notebooks.getPage(id)

    suspend fun isActivePage(notebookId: String, pageId: String) = pageContent.isActivePage(notebookId, pageId)

    suspend fun getChapters(notebookId: String): List<ChapterEntity> = notebooks.getChapters(notebookId)

    suspend fun getPdfSources(notebookId: String): List<PdfSourceEntity> = notebooks.getPdfSources(notebookId)

    suspend fun getPdfSource(id: String): PdfSourceEntity =
        requireNotNull(notebooks.getPdfSource(id)) { "PDF source not found" }

    suspend fun getStrokes(pageId: String): List<StrokeEntity> = pageContent.getStrokes(pageId)

    suspend fun getElements(pageId: String): List<ElementEntity> = pageContent.getElements(pageId)

    suspend fun getElement(id: String): ElementEntity? = pageContent.getElement(id)

    suspend fun getBlocks(pageId: String): List<BlockEntity> = pageContent.getBlocks(pageId)

    suspend fun searchPageText(
        notebookId: String,
        query: String,
        includeImageOcr: Boolean = true,
    ): List<PageTextMatch> {
        val normalized = query.trim()
        if (normalized.isEmpty() || normalized.length > SEARCH_QUERY_MAX_LENGTH) return emptyList()
        return pageContent.searchPageText(
            notebookId = notebookId,
            globPattern = normalized.toUnicodeCaseInsensitiveGlob(),
            snippetLength = SEARCH_SNIPPET_LENGTH,
            limit = SEARCH_RESULT_LIMIT,
            includeImageOcr = includeImageOcr,
        )
    }

    fun observeLibraryPdfPages(favoritesOnly: Boolean, limit: Int): Flow<List<LibraryPdfPage>> {
        require(limit > 0)
        return pageContent.observeLibraryPdfPages(favoritesOnly, limit)
    }

    /** Fast local matches. PDF body text is searched separately on request. */
    fun observeLibraryText(
        query: String,
        includeImageOcr: Boolean = true,
        favoritesOnly: Boolean = false,
        limit: Int = LIBRARY_SEARCH_LIMIT,
    ): Flow<List<LibraryTextMatch>> {
        val normalized = query.trim()
        if (normalized.isEmpty() || normalized.length > SEARCH_QUERY_MAX_LENGTH) return flowOf(emptyList())
        return pageContent.observeLibraryText(
            globPattern = normalized.toUnicodeCaseInsensitiveGlob(),
            limit = limit,
            includeImageOcr = includeImageOcr,
            favoritesOnly = favoritesOnly,
        )
    }

    suspend fun getAssetReferenceCount(assetId: String): Int =
        pageContent.getAssetReferenceCount(assetId)

    suspend fun getReferencedAssetIds(): Set<String> =
        (pageContent.getAllElementAssetIds() + notebooks.getAllPdfAssetIds()).toSet()

    suspend fun importPdf(
        notebookId: String,
        assetId: String,
        displayName: String,
        byteSize: Long,
        sha256: String,
        pages: List<PdfPageSpec>,
        afterPageId: String? = null,
    ): PdfImportResult = importPdfs(
        notebookId,
        listOf(PdfImportSpec(assetId, displayName, byteSize, sha256, pages)),
        afterPageId,
    ).single()

    suspend fun importPdfs(
        notebookId: String,
        sources: List<PdfImportSpec>,
        afterPageId: String? = null,
    ): List<PdfImportResult> {
        require(sources.size in 1..MAX_PDF_IMPORT_SOURCES)
        var totalBytes = 0L
        var totalPages = 0
        sources.forEach { source ->
            require(source.assetId.isNotBlank() && source.displayName.isNotBlank())
            require(source.byteSize > 0L && source.byteSize <= MAX_PDF_IMPORT_BYTES - totalBytes)
            require(source.sha256.matches(Regex("[0-9a-f]{64}")))
            require(source.pages.isNotEmpty() && source.pages.size <= MAX_PDF_IMPORT_PAGES - totalPages)
            require(source.pages.all { it.widthPoints in 1..14_400 && it.heightPoints in 1..14_400 })
            totalBytes += source.byteSize
            totalPages += source.pages.size
        }
        val now = clock()
        return database.withTransaction {
            val notebook = getNotebook(notebookId)
            val anchor = makeRoomAfterPage(notebookId, afterPageId, totalPages)
            var nextPageIndex = anchor?.let { it.pageIndex + 1 }
                ?: ((notebooks.getMaxPageIndex(notebookId) ?: -1) + 1)
            val results = sources.map { source ->
                val sourceId = idFactory()
                val pageIds = List(source.pages.size) { idFactory() }
                notebooks.insertPdfSource(
                    PdfSourceEntity(
                        id = sourceId,
                        notebookId = notebookId,
                        assetId = source.assetId,
                        displayName = source.displayName.trim().take(255),
                        pageCount = source.pages.size,
                        byteSize = source.byteSize,
                        sha256 = source.sha256,
                        createdAt = now,
                    ),
                )
                source.pages.forEachIndexed { index, spec ->
                    notebooks.insertPage(
                        PageEntity(
                            id = pageIds[index],
                            notebookId = notebookId,
                            pageIndex = nextPageIndex++,
                            paper = PaperTemplate.BLANK.name,
                            widthPoints = spec.widthPoints,
                            heightPoints = spec.heightPoints,
                            chapterId = anchor?.chapterId,
                            title = source.displayName.substringBeforeLast('.').take(160).takeIf(String::isNotBlank),
                            pageMode = PageMode.PDF.name,
                            createdAt = now,
                            updatedAt = now,
                            pdfSourceId = sourceId,
                            pdfPageIndex = index,
                        ),
                    )
                }
                PdfImportResult(sourceId, pageIds)
            }
            touch(notebook)
            results
        }
    }

    suspend fun importWordText(
        notebookId: String,
        texts: List<String>,
        widthPoints: Int,
        heightPoints: Int,
        afterPageId: String? = null,
    ): List<String> {
        require(texts.isNotEmpty() && texts.size <= MAX_WORD_TEXT_PAGES)
        require(widthPoints in 1..14_400 && heightPoints in 1..14_400)
        require(texts.all { pageTextFits(it, widthPoints, heightPoints) }) { "Word text exceeds printable area" }
        return database.withTransaction {
            val notebook = getNotebook(notebookId)
            val anchor = makeRoomAfterPage(notebookId, afterPageId, texts.size)
            val (defaultWidth, defaultHeight) = pageSize(PageOrientation.valueOf(notebook.orientation))
            require(widthPoints == (anchor?.widthPoints ?: defaultWidth) &&
                heightPoints == (anchor?.heightPoints ?: defaultHeight)) { "Page dimensions changed during import" }
            val firstIndex = anchor?.let { it.pageIndex + 1 }
                ?: ((notebooks.getMaxPageIndex(notebookId) ?: -1) + 1)
            val now = clock()
            val pageIds = texts.mapIndexed { index, text ->
                val pageId = idFactory()
                notebooks.insertPage(PageEntity(
                    id = pageId,
                    notebookId = notebookId,
                    pageIndex = firstIndex + index,
                    paper = anchor?.paper ?: notebook.defaultPaper,
                    widthPoints = widthPoints,
                    heightPoints = heightPoints,
                    chapterId = anchor?.chapterId,
                    createdAt = now,
                    updatedAt = now,
                ))
                if (text.isNotEmpty()) pageContent.insertBlock(BlockEntity(
                    id = idFactory(), pageId = pageId, orderIndex = 0, kind = BlockKind.PARAGRAPH.name,
                    text = text, checked = false, indent = 0, alignment = "START", payloadId = null,
                ))
                pageId
            }
            touch(notebook)
            pageIds
        }
    }

    suspend fun updatePageText(pageId: String, text: String) {
        require(text.length <= PAGE_TEXT_MAX_LENGTH)
        database.withTransaction {
            val page = requireNotNull(notebooks.getPage(pageId)) { "Page not found" }
            val blocks = pageContent.getBlocks(pageId)
            require(blocks.size <= 1) { "Paper page text must use one block" }
            val existing = blocks.firstOrNull()
            // Text restored from a device with another font may already be too long. Shortening it must still work.
            require(
                pageTextFits(text, page.widthPoints, page.heightPoints) || text.length < existing?.text.orEmpty().length,
            ) { "Page text exceeds printable area" }
            when {
                text.isEmpty() -> pageContent.deleteBlocks(pageId)
                existing == null ->
                    pageContent.insertBlock(
                        BlockEntity(
                            id = idFactory(),
                            pageId = pageId,
                            orderIndex = 0,
                            kind = BlockKind.PARAGRAPH.name,
                            text = text,
                            checked = false,
                            indent = 0,
                            alignment = "START",
                            payloadId = null,
                        ),
                    )
                else -> pageContent.updateBlock(existing.copy(text = text))
            }
            touchPage(page)
        }
    }

    suspend fun createChapter(notebookId: String, title: String, colorArgb: Int): String {
        val normalized = title.trim()
        require(normalized.isNotEmpty() && normalized.length <= 120)
        val id = idFactory()
        database.withTransaction {
            val notebook = getNotebook(notebookId)
            notebooks.insertChapter(
                ChapterEntity(
                    id = id,
                    notebookId = notebookId,
                    title = normalized,
                    colorArgb = colorArgb,
                    orderIndex = (notebooks.getMaxChapterIndex(notebookId) ?: -1) + 1,
                ),
            )
            touch(notebook)
        }
        return id
    }

    suspend fun renameChapter(id: String, title: String) {
        val normalized = title.trim()
        require(normalized.isNotEmpty() && normalized.length <= 120)
        database.withTransaction {
            val chapter = requireNotNull(notebooks.getChapter(id)) { "Chapter not found" }
            notebooks.updateChapter(chapter.copy(title = normalized))
            touch(getNotebook(chapter.notebookId))
        }
    }

    suspend fun deleteChapter(id: String) {
        database.withTransaction {
            val chapter = requireNotNull(notebooks.getChapter(id)) { "Chapter not found" }
            notebooks.clearChapterFromPages(id)
            notebooks.deleteChapter(chapter)
            replaceChapterOrder(chapter.notebookId, notebooks.getChapters(chapter.notebookId))
            touch(getNotebook(chapter.notebookId))
        }
    }

    suspend fun assignPageToChapter(pageId: String, chapterId: String?) {
        database.withTransaction {
            val page = requireNotNull(notebooks.getPage(pageId)) { "Page not found" }
            val chapter = chapterId?.let { requireNotNull(notebooks.getChapter(it)) { "Chapter not found" } }
            require(chapter == null || chapter.notebookId == page.notebookId) { "Chapter belongs to another notebook" }
            touchPage(page.copy(chapterId = chapterId))
        }
    }

    suspend fun renamePage(pageId: String, title: String?) {
        val normalized = title?.trim()?.takeIf(String::isNotEmpty)
        require(normalized == null || normalized.length <= 160)
        database.withTransaction {
            val page = requireNotNull(notebooks.getPage(pageId)) { "Page not found" }
            touchPage(page.copy(title = normalized))
        }
    }

    suspend fun setPageBookmarked(pageId: String, bookmarked: Boolean) {
        database.withTransaction {
            val page = requireNotNull(notebooks.getPage(pageId)) { "Page not found" }
            touchPage(page.copy(bookmarked = bookmarked))
        }
    }

    suspend fun addStroke(pageId: String, payload: StrokePayload): String {
        val id = idFactory()
        editPage(pageId) { content ->
            val stroke =
                StrokeEntity(
                    id = id,
                    pageId = pageId,
                    zIndex = (pageContent.getMaxStrokeZIndex(pageId) ?: -1) + 1,
                    brushKind = payload.brushKind,
                    colorArgb = payload.colorArgb,
                    size = payload.size,
                    epsilon = payload.epsilon,
                    inputs = payload.inputs,
                )
            pageContent.insertStroke(stroke)
            content?.copy(strokes = content.strokes + stroke)
        }
        return id
    }

    suspend fun deleteStrokes(pageId: String, ids: Set<String>) {
        if (ids.isEmpty()) return
        editPage(pageId) { content ->
            deleteStrokeRows(pageId, ids)
            content?.copy(strokes = content.strokes.filterNot { it.id in ids })
        }
    }

    suspend fun replaceStrokes(pageId: String, strokes: List<StrokeEntity>) {
        require(strokes.all { it.pageId == pageId })
        editPage(pageId) { content ->
            writeStrokes(pageId, content?.strokes, strokes)
            content?.copy(strokes = strokes.sortedWith(STROKE_ORDER))
        }
    }

    /**
     * Commits one content edit. [edit] receives the current content when it is cached and returns the content
     * it leaves behind, or null when the next reader must load it.
     */
    private suspend fun editPage(
        pageId: String,
        edit: suspend (PageContentSnapshot?) -> PageContentSnapshot?,
    ) {
        try {
            database.withTransaction {
                val page = requireNotNull(notebooks.getPage(pageId)) { "Page not found" }
                val edited = edit(contentCache.current(page))
                val committed = touchPage(page)
                if (edited != null) contentCache.put(edited.copy(page = committed))
            }
        } catch (failure: Throwable) {
            // A rolled-back revision number can be reused by the next edit.
            contentCache.remove(pageId)
            throw failure
        }
    }

    private suspend fun deleteStrokeRows(pageId: String, ids: Collection<String>) {
        ids.chunked(SQL_ID_BATCH).forEach { pageContent.deleteStrokes(pageId, it) }
    }

    /** Writes only the rows that differ from [previous]; without it the whole page is replaced. */
    private suspend fun writeStrokes(pageId: String, previous: List<StrokeEntity>?, next: List<StrokeEntity>) {
        if (previous == null) {
            pageContent.deleteStrokes(pageId)
            if (next.isNotEmpty()) pageContent.insertStrokes(next)
            return
        }
        val stored = previous.associateBy(StrokeEntity::id)
        val nextIds = next.mapTo(HashSet(next.size), StrokeEntity::id)
        require(nextIds.size == next.size) { "Stroke IDs must be unique" }
        val (existing, added) = next.partition { it.id in stored }
        deleteStrokeRows(pageId, stored.keys.filterNot(nextIds::contains))
        pageContent.updateStrokes(existing.filterNot { it.hasSameContent(stored.getValue(it.id)) })
        pageContent.insertStrokes(added)
    }

    suspend fun addElement(pageId: String, draft: ElementDraft): String =
        addElementEntity(pageId, draft).id

    suspend fun addLinkedExcerpt(targetPageId: String, draft: ElementDraft): ElementEntity {
        require((draft.kind == ElementKind.TEXT || draft.kind == ElementKind.IMAGE) && draft.sourcePageId != null && draft.sourceRect != null)
        require(draft.shapeKind == null && draft.expression == null && draft.resultText == null)
        if (draft.kind == ElementKind.TEXT) require(draft.assetId == null)
        return database.withTransaction {
            val source = requireNotNull(notebooks.getPage(draft.sourcePageId)) { "Source page not found" }
            val target = requireNotNull(notebooks.getPage(targetPageId)) { "Target page not found" }
            listOf(source, target).forEach { page ->
                require(requireNotNull(notebooks.getNotebook(page.notebookId)).trashedAt == null) { "Notebook is in trash" }
            }
            addElementEntity(targetPageId, draft)
        }
    }

    suspend fun addElementEntity(pageId: String, draft: ElementDraft, insertionId: String? = null): ElementEntity {
        validateElement(draft)
        require(insertionId == null || (insertionId.isNotBlank() && draft.kind == ElementKind.TEXT))
        val id = insertionId ?: idFactory()
        return database.withTransaction {
            val page = requireNotNull(notebooks.getPage(pageId)) { "Page not found" }
            if (insertionId != null) {
                pageContent.getElement(insertionId)?.let { existing ->
                    require(existing.pageId == pageId && existing.kind == ElementKind.TEXT.name) { "Insertion ID belongs to another element" }
                    return@withTransaction existing
                }
            }
            val element =
                elementFromDraft(
                    id,
                    pageId,
                    (pageContent.getMaxElementZIndex(pageId) ?: -1) + 1,
                    draft,
                )
            pageContent.insertElement(element)
            touchPage(page)
            element
        }
    }

    suspend fun replaceStrokesWithElement(
        pageId: String,
        strokeIds: Set<String>,
        draft: ElementDraft,
    ): String {
        require(strokeIds.isNotEmpty())
        validateElement(draft)
        val id = idFactory()
        editPage(pageId) { content ->
            val strokes = content?.strokes ?: pageContent.getStrokes(pageId)
            require(strokes.mapTo(HashSet(), StrokeEntity::id).containsAll(strokeIds)) { "Stroke not found" }
            deleteStrokeRows(pageId, strokeIds)
            val element =
                elementFromDraft(
                    id,
                    pageId,
                    (pageContent.getMaxElementZIndex(pageId) ?: -1) + 1,
                    draft,
                )
            pageContent.insertElement(element)
            content?.copy(strokes = strokes.filterNot { it.id in strokeIds }, elements = content.elements + element)
        }
        return id
    }

    suspend fun updateElement(element: ElementEntity) {
        validateElement(element)
        database.withTransaction {
            requireNotNull(pageContent.getElement(element.id)) { "Element not found" }
            pageContent.updateElement(element)
            val page = requireNotNull(notebooks.getPage(element.pageId)) { "Page not found" }
            touchPage(page)
        }
    }

    suspend fun duplicateElement(id: String): String {
        val duplicateId = idFactory()
        database.withTransaction {
            val source = requireNotNull(pageContent.getElement(id)) { "Element not found" }
            val page = requireNotNull(notebooks.getPage(source.pageId)) { "Page not found" }
            val transform =
                requireNotNull(
                    clampElementTransform(
                        source.transform().copy(x = source.x + 12f, y = source.y + 12f),
                        page.widthPoints.toFloat(),
                        page.heightPoints.toFloat(),
                        minimumSize = source.minimumTransformSize(),
                    ),
                )
            pageContent.insertElement(
                source.copy(
                    id = duplicateId,
                    zIndex = (pageContent.getMaxElementZIndex(source.pageId) ?: -1) + 1,
                    x = transform.x,
                    y = transform.y,
                    width = transform.width,
                    height = transform.height,
                    rotation = transform.rotation,
                ),
            )
            touchPage(page)
        }
        return duplicateId
    }

    suspend fun moveElementForward(id: String) {
        database.withTransaction {
            val selected = requireNotNull(pageContent.getElement(id)) { "Element not found" }
            val next =
                pageContent.getElements(selected.pageId)
                    .firstOrNull { element -> element.zIndex > selected.zIndex }
                    ?: return@withTransaction
            pageContent.updateElement(selected.copy(zIndex = next.zIndex))
            pageContent.updateElement(next.copy(zIndex = selected.zIndex))
            val page = requireNotNull(notebooks.getPage(selected.pageId)) { "Page not found" }
            touchPage(page)
        }
    }

    suspend fun deleteElement(id: String): ElementEntity {
        val element = requireNotNull(pageContent.getElement(id)) { "Element not found" }
        database.withTransaction {
            pageContent.deleteElement(element)
            val page = requireNotNull(notebooks.getPage(element.pageId)) { "Page not found" }
            touchPage(page)
        }
        return element
    }

    suspend fun replaceElements(pageId: String, elements: List<ElementEntity>) {
        require(elements.all { it.pageId == pageId })
        elements.forEach(::validateElement)
        database.withTransaction {
            val page = requireNotNull(notebooks.getPage(pageId)) { "Page not found" }
            pageContent.deleteElements(pageId)
            if (elements.isNotEmpty()) pageContent.insertElements(elements)
            touchPage(page)
        }
    }

    suspend fun replacePageContent(
        pageId: String,
        strokes: List<StrokeEntity>,
        elements: List<ElementEntity>,
        blocks: List<BlockEntity>,
    ) {
        require(
            strokes.all { it.pageId == pageId } &&
                elements.all { it.pageId == pageId } &&
                blocks.all { it.pageId == pageId },
        )
        elements.forEach(::validateElement)
        editPage(pageId) { content ->
            writeStrokes(pageId, content?.strokes, strokes)
            if (content?.elements != elements) {
                pageContent.deleteElements(pageId)
                pageContent.insertElements(elements)
            }
            if (content?.blocks != blocks) {
                pageContent.deleteBlocks(pageId)
                pageContent.insertBlocks(blocks)
            }
            content?.copy(
                strokes = strokes.sortedWith(STROKE_ORDER),
                elements = elements.sortedBy(ElementEntity::zIndex),
                blocks = blocks.sortedBy(BlockEntity::orderIndex),
            )
        }
    }

    suspend fun addPage(notebookId: String, afterPageId: String? = null): String {
        val id = idFactory()
        database.withTransaction {
            val notebook = getNotebook(notebookId)
            val anchor = makeRoomAfterPage(notebookId, afterPageId, 1)
            val (width, height) = pageSize(PageOrientation.valueOf(notebook.orientation))
            val index = anchor?.let { it.pageIndex + 1 }
                ?: ((notebooks.getMaxPageIndex(notebookId) ?: -1) + 1)
            notebooks.insertPage(
                PageEntity(
                    id = id,
                    notebookId = notebookId,
                    pageIndex = index,
                    paper = anchor?.paper ?: notebook.defaultPaper,
                    widthPoints = anchor?.widthPoints ?: width,
                    heightPoints = anchor?.heightPoints ?: height,
                    chapterId = anchor?.chapterId,
                    createdAt = clock(),
                    updatedAt = clock(),
                ),
            )
            touch(notebook)
        }
        return id
    }

    private suspend fun makeRoomAfterPage(notebookId: String, afterPageId: String?, count: Int): PageEntity? {
        if (afterPageId == null) return null
        val anchor = requireNotNull(notebooks.getPage(afterPageId)) { "Page not found" }
        require(anchor.notebookId == notebookId) { "Page belongs to another notebook" }
        // Move from the end so the unique page-index constraint stays valid throughout the transaction.
        notebooks.getPages(notebookId).asReversed().takeWhile { it.pageIndex > anchor.pageIndex }.forEach { page ->
            notebooks.updatePageIndex(page.id, page.pageIndex + count)
        }
        return anchor
    }

    suspend fun movePage(notebookId: String, fromIndex: Int, toIndex: Int) {
        database.withTransaction {
            val pages = notebooks.getPages(notebookId).toMutableList()
            require(fromIndex in pages.indices && toIndex in pages.indices)
            pages.add(toIndex, pages.removeAt(fromIndex))
            replacePageOrder(notebookId, pages)
            touch(requireNotNull(notebooks.getNotebook(notebookId)))
        }
    }

    suspend fun duplicatePage(pageId: String): String {
        val newId = idFactory()
        database.withTransaction {
            val source = requireNotNull(notebooks.getPage(pageId)) { "Page not found" }
            val now = clock()
            val sourceStrokes = pageContent.getStrokes(pageId)
            val sourceElements = pageContent.getElements(pageId)
            val sourceBlocks = pageContent.getBlocks(pageId)
            val pages = notebooks.getPages(source.notebookId).toMutableList()
            val duplicate =
                source.copy(
                    id = newId,
                    pageIndex = source.pageIndex + 1,
                    createdAt = now,
                    updatedAt = now,
                )
            pages.add(source.pageIndex + 1, duplicate)
            notebooks.insertPage(duplicate.copy(pageIndex = pages.size + 10_000))
            sourceStrokes.forEach { stroke ->
                pageContent.insertStroke(stroke.copy(id = idFactory(), pageId = newId))
            }
            sourceElements.forEach { element ->
                pageContent.insertElement(
                    element.copy(
                        id = idFactory(), pageId = newId,
                        sourcePageId = if (element.sourcePageId == pageId) newId else element.sourcePageId,
                    ),
                )
            }
            sourceBlocks.forEach { block ->
                pageContent.insertBlock(block.copy(id = idFactory(), pageId = newId))
            }
            replacePageOrder(source.notebookId, pages)
            touch(requireNotNull(notebooks.getNotebook(source.notebookId)))
        }
        return newId
    }

    suspend fun deletePage(pageId: String): String? =
        database.withTransaction {
            val page = requireNotNull(notebooks.getPage(pageId)) { "Page not found" }
            require(notebooks.getPageCount(page.notebookId) > 1) { "A notebook needs one page" }
            notebooks.deletePage(page)
            replacePageOrder(page.notebookId, notebooks.getPages(page.notebookId))
            touch(requireNotNull(notebooks.getNotebook(page.notebookId)))
            page.pdfSourceId?.let { sourceId ->
                if (notebooks.getPdfPageReferenceCount(sourceId) == 0) {
                    val source = requireNotNull(notebooks.getPdfSource(sourceId))
                    notebooks.deletePdfSource(source)
                    return@withTransaction source.assetId
                }
            }
            null
        }

    suspend fun renameNotebook(id: String, title: String) {
        val normalized = title.trim()
        require(normalized.isNotEmpty())
        database.withTransaction {
            touch(getNotebook(id).copy(title = normalized))
        }
    }

    suspend fun setFingerDrawing(notebookId: String, enabled: Boolean) {
        database.withTransaction {
            touch(getNotebook(notebookId).copy(fingerDrawing = enabled))
        }
    }

    suspend fun setFavorite(id: String, favorite: Boolean) {
        database.withTransaction {
            touch(getNotebook(id).copy(favorite = favorite))
        }
    }

    suspend fun setTrashed(id: String, trashed: Boolean) {
        database.withTransaction {
            val notebook = getNotebook(id)
            // A restore and a second trip to Trash can share a clock tick.
            val revision = nextRevision(notebook.updatedAt)
            notebooks.updateNotebook(notebook.copy(trashedAt = revision.takeIf { trashed }, updatedAt = revision))
        }
    }

    suspend fun deleteNotebook(id: String) {
        notebooks.deleteNotebook(getNotebook(id))
    }

    suspend fun deleteTrashedNotebook(displayed: NotebookEntity): List<String> =
        database.withTransaction {
            require(displayed.trashedAt != null && getNotebook(displayed.id) == displayed) {
                "The notebook in Trash changed"
            }
            val assetIds = notebooks.getNotebookAssetIds(displayed.id)
            notebooks.deleteNotebook(displayed)
            assetIds
        }

    suspend fun loadNotebookText(id: String): List<PageTextPart> =
        pageContent.getNotebookText(id).also { require(it.isNotEmpty()) { "Notebook not found" } }

    suspend fun loadNotebook(id: String): NotebookContent =
        database.withTransaction {
            val notebook = getNotebook(id)
            val pages = getPages(id)
            NotebookContent(
                notebook = notebook,
                pages = pages,
                strokes = pageContent.getStrokesForNotebook(id),
                elements = pageContent.getElementsForNotebook(id),
                blocks = pageContent.getBlocksForNotebook(id),
                chapters = notebooks.getChapters(id),
                pdfSources = notebooks.getPdfSources(id),
            )
        }

    private suspend fun replacePageOrder(notebookId: String, pages: List<PageEntity>) {
        notebooks.offsetPageIndexes(notebookId, 10_000)
        pages.forEachIndexed { index, page -> notebooks.updatePageIndex(page.id, index) }
    }

    private suspend fun replaceChapterOrder(notebookId: String, chapters: List<ChapterEntity>) {
        if (chapters.isEmpty()) return
        notebooks.offsetChapterIndexes(notebookId, chapters.maxOf(ChapterEntity::orderIndex) + 1)
        chapters.forEachIndexed { index, chapter -> notebooks.updateChapterIndex(chapter.id, index) }
    }

    private suspend fun touch(notebook: NotebookEntity) {
        notebooks.updateNotebook(notebook.copy(updatedAt = nextRevision(notebook.updatedAt)))
    }

    private fun nextRevision(previous: Long): Long {
        val now = clock()
        return when {
            now > previous -> now
            previous == Long.MAX_VALUE -> 0L
            else -> previous + 1
        }
    }

    private suspend fun touchPage(page: PageEntity): PageEntity {
        val touched = page.copy(updatedAt = nextRevision(page.updatedAt))
        notebooks.updatePage(touched)
        touch(requireNotNull(notebooks.getNotebook(page.notebookId)))
        return touched
    }

    internal fun pageSize(orientation: PageOrientation): Pair<Int, Int> =
        if (orientation == PageOrientation.PORTRAIT) 595 to 842 else 842 to 595

    private fun validateElement(draft: ElementDraft) {
        require(
            draft.x.isFinite() &&
                draft.y.isFinite() &&
                draft.width.isFinite() &&
                draft.height.isFinite() &&
                draft.rotation.isFinite() &&
                draft.width > 0f &&
                draft.height > 0f,
        )
        when (draft.kind) {
            ElementKind.TEXT ->
                require(!draft.text.isNullOrBlank() && draft.text.length <= TEXT_ELEMENT_MAX_LENGTH)
            ElementKind.IMAGE ->
                require(
                    !draft.assetId.isNullOrBlank() &&
                        (draft.text?.length ?: 0) <= 10_000 &&
                        (draft.ocrRegions?.length ?: 0) <= MAX_OCR_REGION_DATA_LENGTH,
                )
            ElementKind.SHAPE -> require(!draft.shapeKind.isNullOrBlank())
            ElementKind.MATH -> require(!draft.expression.isNullOrBlank() && !draft.resultText.isNullOrBlank())
            ElementKind.HIGHLIGHT, ElementKind.UNDERLINE, ElementKind.STRIKEOUT -> {
                require(!draft.text.isNullOrBlank() && draft.text.length <= TEXT_ELEMENT_MAX_LENGTH)
                require(draft.assetId == null && draft.shapeKind == null && draft.expression == null && draft.resultText == null)
            }
        }
        if (draft.kind != ElementKind.IMAGE) require(draft.ocrRegions == null)
        validateAnnotationFields(draft.kind, draft.colorArgb, draft.annotationRects, draft.sourcePageId, draft.sourceRect, draft.strokeWidth)
    }

    private fun validateElement(element: ElementEntity) {
        validateElement(
            ElementDraft(
                kind = ElementKind.valueOf(element.kind),
                x = element.x,
                y = element.y,
                width = element.width,
                height = element.height,
                rotation = element.rotation,
                text = element.text,
                assetId = element.assetId,
                shapeKind = element.shapeKind,
                expression = element.expression,
                resultText = element.resultText,
                ocrRegions = element.ocrRegions,
                colorArgb = element.colorArgb,
                annotationRects = element.annotationRects,
                sourcePageId = element.sourcePageId,
                sourceRect = element.sourceRect,
                strokeWidth = element.strokeWidth,
            ),
        )
    }

    private fun elementFromDraft(
        id: String,
        pageId: String,
        zIndex: Int,
        draft: ElementDraft,
    ) =
        ElementEntity(
            id = id,
            pageId = pageId,
            zIndex = zIndex,
            kind = draft.kind.name,
            x = draft.x,
            y = draft.y,
            width = draft.width,
            height = draft.height,
            rotation = draft.rotation,
            text = draft.text,
            assetId = draft.assetId,
            shapeKind = draft.shapeKind,
            expression = draft.expression,
            resultText = draft.resultText,
            ocrRegions = draft.ocrRegions,
            colorArgb = draft.colorArgb,
            annotationRects = draft.annotationRects,
            sourcePageId = draft.sourcePageId,
            sourceRect = draft.sourceRect,
            strokeWidth = draft.strokeWidth,
        )

}

private fun String.toUnicodeCaseInsensitiveGlob(): String =
    buildString(length * 3 + 2) {
        append('*')
        this@toUnicodeCaseInsensitiveGlob.forEach { character ->
            when {
                character == '*' -> append("[*]")
                character == '?' -> append("[?]")
                character == '[' -> append("[[]")
                character == ']' -> append("[]]")
                else -> {
                    val lower = character.lowercaseChar()
                    val upper = character.uppercaseChar()
                    val title = character.titlecaseChar()
                    if (lower == upper && upper == title && title == character) {
                        append(character)
                    } else {
                        append('[').append(lower)
                        if (upper != lower) append(upper)
                        if (title != lower && title != upper) append(title)
                        if (character != lower && character != upper && character != title) append(character)
                        append(']')
                    }
                }
            }
        }
        append('*')
    }
