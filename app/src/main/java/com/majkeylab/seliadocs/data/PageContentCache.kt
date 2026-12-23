package com.majkeylab.seliadocs.data

internal const val PAGE_CONTENT_CACHE_PAGES = 5

/** Stroke order on a page. Pieces of one erased stroke share its zIndex, so the id breaks the tie. */
internal val STROKE_ORDER: Comparator<StrokeEntity> = compareBy(StrokeEntity::zIndex, StrokeEntity::id)

/**
 * Committed page content, kept so an edit does not read every stroke on the page again.
 *
 * Every write to strokes, elements or blocks also advances [PageEntity.updatedAt] in the same transaction.
 * A cached snapshot is therefore current exactly while its page row has the stored revision.
 */
internal class PageContentCache(private val maxPages: Int = PAGE_CONTENT_CACHE_PAGES) {
    private val snapshots = LinkedHashMap<String, PageContentSnapshot>(maxPages + 1, 0.75f, true)

    @Synchronized
    fun current(page: PageEntity): PageContentSnapshot? {
        val snapshot = snapshots[page.id]?.takeIf { it.page.updatedAt == page.updatedAt } ?: return null
        // Reordering pages changes the row without touching its content or revision.
        return if (snapshot.page == page) snapshot else snapshot.copy(page = page).also { snapshots[page.id] = it }
    }

    @Synchronized
    fun latest(pageId: String): PageContentSnapshot? = snapshots[pageId]

    @Synchronized
    fun put(snapshot: PageContentSnapshot) {
        snapshots[snapshot.page.id] = snapshot
        if (snapshots.size > maxPages) snapshots.remove(snapshots.keys.first())
    }

    @Synchronized
    fun remove(pageId: String) {
        snapshots.remove(pageId)
    }
}

/** Sorts freshly read rows and keeps the instances already known to be equal. */
internal fun PageContentSnapshot.canonical(known: PageContentSnapshot?): PageContentSnapshot {
    val knownStrokes = known?.strokes.orEmpty().associateBy(StrokeEntity::id)
    return copy(
        strokes =
            strokes.sortedWith(STROKE_ORDER).map { stroke ->
                knownStrokes[stroke.id]?.takeIf { it.hasSameContent(stroke) } ?: stroke
            },
        elements = elements.sortedBy(ElementEntity::zIndex),
        blocks = blocks.sortedBy(BlockEntity::orderIndex),
    )
}

/** Data-class equality compares the input array by reference; Room returns a new array for every read. */
internal fun StrokeEntity.hasSameContent(other: StrokeEntity): Boolean =
    this === other ||
        (id == other.id && pageId == other.pageId && zIndex == other.zIndex && brushKind == other.brushKind &&
            colorArgb == other.colorArgb && size == other.size && epsilon == other.epsilon &&
            inputs.contentEquals(other.inputs))
