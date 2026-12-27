package com.majkeylab.seliadocs.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

internal data class LibraryPdfPage(
    val notebookId: String,
    val notebookTitle: String,
    val coverColor: String,
    val favorite: Boolean,
    val pageId: String,
    val pageIndex: Int,
    val assetId: String,
    val sourceIndex: Int,
)

@Dao
internal interface PageDao {
    @Query(
        """
        SELECT notebooks.id AS notebookId, notebooks.title AS notebookTitle,
               notebooks.coverColor AS coverColor, notebooks.favorite AS favorite,
               pages.id AS pageId, pages.pageIndex, pdf_sources.assetId, pages.pdfPageIndex AS sourceIndex
        FROM pages
        JOIN notebooks ON notebooks.id = pages.notebookId
        JOIN pdf_sources ON pdf_sources.id = pages.pdfSourceId AND pdf_sources.notebookId = notebooks.id
        WHERE notebooks.trashedAt IS NULL AND pages.pdfPageIndex IS NOT NULL
              AND (NOT :favoritesOnly OR notebooks.favorite = 1)
        ORDER BY notebooks.updatedAt DESC, notebooks.id, pages.pageIndex
        LIMIT :limit
        """,
    )
    fun observeLibraryPdfPages(favoritesOnly: Boolean, limit: Int): Flow<List<LibraryPdfPage>>

    @Transaction
    @Query("SELECT * FROM pages WHERE id = :pageId")
    suspend fun getPageContent(pageId: String): PageContentSnapshot?

    @Insert
    suspend fun insertStroke(stroke: StrokeEntity)

    @Insert
    suspend fun insertStrokes(strokes: List<StrokeEntity>)

    @Update
    suspend fun updateStrokes(strokes: List<StrokeEntity>)

    @Query("SELECT * FROM strokes WHERE pageId IN (SELECT id FROM pages WHERE notebookId = :notebookId) ORDER BY zIndex, id")
    suspend fun getStrokesForNotebook(notebookId: String): List<StrokeEntity>

    @Query("SELECT id FROM strokes")
    suspend fun getAllStrokeIds(): List<String>

    @Query("SELECT * FROM strokes WHERE pageId = :pageId ORDER BY zIndex, id")
    suspend fun getStrokes(pageId: String): List<StrokeEntity>

    @Query("SELECT MAX(zIndex) FROM strokes WHERE pageId = :pageId")
    suspend fun getMaxStrokeZIndex(pageId: String): Int?

    @Query("DELETE FROM strokes WHERE pageId = :pageId AND id IN (:ids)")
    suspend fun deleteStrokes(pageId: String, ids: List<String>)

    @Query("DELETE FROM strokes WHERE pageId = :pageId")
    suspend fun deleteStrokes(pageId: String)

    @Query("SELECT * FROM strokes WHERE pageId = :pageId ORDER BY zIndex, id")
    fun observeStrokes(pageId: String): Flow<List<StrokeEntity>>

    @Insert
    suspend fun insertElement(element: ElementEntity)

    @Insert
    suspend fun insertElements(elements: List<ElementEntity>)

    @Update
    suspend fun updateElement(element: ElementEntity)

    @Delete
    suspend fun deleteElement(element: ElementEntity)

    @Query("DELETE FROM elements WHERE pageId = :pageId")
    suspend fun deleteElements(pageId: String)

    @Query("SELECT * FROM elements WHERE pageId IN (SELECT id FROM pages WHERE notebookId = :notebookId) ORDER BY zIndex")
    suspend fun getElementsForNotebook(notebookId: String): List<ElementEntity>

    @Query("SELECT id FROM elements")
    suspend fun getAllElementIds(): List<String>

    @Query("SELECT DISTINCT sourcePageId FROM elements WHERE sourcePageId IS NOT NULL")
    suspend fun getAllSourcePageIds(): List<String>

    @Query("SELECT * FROM elements WHERE pageId = :pageId ORDER BY zIndex")
    suspend fun getElements(pageId: String): List<ElementEntity>

    @Query("SELECT * FROM elements WHERE id = :id")
    suspend fun getElement(id: String): ElementEntity?

    @Query("SELECT MAX(zIndex) FROM elements WHERE pageId = :pageId")
    suspend fun getMaxElementZIndex(pageId: String): Int?

    @Query("SELECT * FROM elements WHERE pageId = :pageId ORDER BY zIndex")
    fun observeElements(pageId: String): Flow<List<ElementEntity>>

    @Query("SELECT COUNT(*) FROM elements WHERE assetId = :assetId")
    suspend fun getAssetReferenceCount(assetId: String): Int

    @Query("SELECT DISTINCT assetId FROM elements WHERE assetId IS NOT NULL")
    suspend fun getAllElementAssetIds(): List<String>

    @Insert
    suspend fun insertBlock(block: BlockEntity)

    @Insert
    suspend fun insertBlocks(blocks: List<BlockEntity>)

    @Update
    suspend fun updateBlock(block: BlockEntity)

    @Query("DELETE FROM blocks WHERE pageId = :pageId")
    suspend fun deleteBlocks(pageId: String)

    @Query("SELECT * FROM blocks WHERE pageId = :pageId ORDER BY orderIndex")
    suspend fun getBlocks(pageId: String): List<BlockEntity>

    @Query("SELECT id FROM blocks")
    suspend fun getAllBlockIds(): List<String>

    @Query("SELECT * FROM blocks WHERE pageId IN (SELECT id FROM pages WHERE notebookId = :notebookId) ORDER BY pageId, orderIndex")
    suspend fun getBlocksForNotebook(notebookId: String): List<BlockEntity>

    @Query("SELECT * FROM blocks WHERE pageId = :pageId ORDER BY orderIndex")
    fun observeBlocks(pageId: String): Flow<List<BlockEntity>>

    // Keep a row for every page, even when it contains only ink or a PDF background.
    @Transaction
    @Query(
        """
        SELECT pageIndex, text FROM (
            SELECT pages.pageIndex, blocks.text, 0 AS sourceOrder, blocks.orderIndex,
                NULL AS y, NULL AS x, NULL AS zIndex
            FROM pages
            LEFT JOIN blocks ON blocks.pageId = pages.id
            WHERE pages.notebookId = :notebookId
            UNION ALL
            SELECT pages.pageIndex, elements.text, 1, NULL, elements.y, elements.x, elements.zIndex
            FROM pages
            INNER JOIN elements ON elements.pageId = pages.id
            WHERE pages.notebookId = :notebookId AND elements.kind = 'TEXT'
        )
        ORDER BY pageIndex, sourceOrder, orderIndex, y, x, zIndex
        """,
    )
    suspend fun getNotebookText(notebookId: String): List<PageTextPart>

    @Query(
        """
        WITH matches AS (
            SELECT pages.id AS pageId, pages.pageIndex AS pageIndex,
                SUBSTR(pages.title, 1, :snippetLength) AS text, 0 AS sourceOrder,
                NULL AS elementId
            FROM pages
            WHERE pages.notebookId = :notebookId
              AND pages.title IS NOT NULL
              AND pages.title GLOB :globPattern
            UNION ALL
            SELECT pages.id, pages.pageIndex, SUBSTR(chapters.title, 1, :snippetLength), 1, NULL
            FROM pages
            INNER JOIN chapters ON chapters.id = pages.chapterId
            WHERE pages.notebookId = :notebookId
              AND chapters.notebookId = pages.notebookId
              AND chapters.title GLOB :globPattern
            UNION ALL
            SELECT pages.id, pages.pageIndex, SUBSTR(blocks.text, 1, :snippetLength), 2, NULL
            FROM pages
            INNER JOIN blocks ON blocks.pageId = pages.id
            WHERE pages.notebookId = :notebookId
              AND blocks.text IS NOT NULL
              AND blocks.text GLOB :globPattern
            UNION ALL
            SELECT pages.id, pages.pageIndex, SUBSTR(elements.text, 1, :snippetLength), 3, NULL
            FROM pages
            INNER JOIN elements ON elements.pageId = pages.id
            WHERE pages.notebookId = :notebookId
              AND elements.kind IN ('TEXT', 'HIGHLIGHT', 'UNDERLINE', 'STRIKEOUT')
              AND elements.text IS NOT NULL
              AND elements.text GLOB :globPattern
            UNION ALL
            SELECT pages.id, pages.pageIndex, SUBSTR(elements.text, 1, :snippetLength), 4, elements.id
            FROM pages
            INNER JOIN elements ON elements.pageId = pages.id
            WHERE pages.notebookId = :notebookId
              AND :includeImageOcr
              AND elements.kind = 'IMAGE'
              AND elements.text IS NOT NULL
              AND elements.text GLOB :globPattern
            UNION ALL
            SELECT pages.id, pages.pageIndex, SUBSTR(elements.expression, 1, :snippetLength), 5, NULL
            FROM pages
            INNER JOIN elements ON elements.pageId = pages.id
            WHERE pages.notebookId = :notebookId
              AND elements.kind = 'MATH'
              AND elements.expression IS NOT NULL
              AND elements.expression GLOB :globPattern
            UNION ALL
            SELECT pages.id, pages.pageIndex, SUBSTR(elements.resultText, 1, :snippetLength), 6, NULL
            FROM pages
            INNER JOIN elements ON elements.pageId = pages.id
            WHERE pages.notebookId = :notebookId
              AND elements.kind = 'MATH'
              AND elements.resultText IS NOT NULL
              AND elements.resultText GLOB :globPattern
        ), priorities AS (
            SELECT pageId, pageIndex, MIN(sourceOrder) AS sourceOrder,
                MIN(CASE WHEN sourceOrder = 4 THEN elementId END) AS elementId
            FROM matches
            GROUP BY pageId, pageIndex
        )
        SELECT matches.pageId, matches.pageIndex, MIN(matches.text) AS text,
            MIN(matches.elementId) AS elementId
        FROM matches
        INNER JOIN priorities
            ON priorities.pageId = matches.pageId
            AND priorities.pageIndex = matches.pageIndex
            AND priorities.sourceOrder = matches.sourceOrder
            AND (priorities.sourceOrder != 4 OR priorities.elementId = matches.elementId)
        GROUP BY matches.pageId, matches.pageIndex
        ORDER BY matches.pageIndex
        LIMIT :limit
        """,
    )
    suspend fun searchPageText(
        notebookId: String,
        globPattern: String,
        snippetLength: Int,
        limit: Int,
        includeImageOcr: Boolean,
    ): List<PageTextMatch>

    @Query(
        """SELECT EXISTS(SELECT 1 FROM pages JOIN notebooks ON notebooks.id = pages.notebookId
            WHERE pages.id = :pageId AND notebooks.id = :notebookId AND notebooks.trashedAt IS NULL)""",
    )
    suspend fun isActivePage(notebookId: String, pageId: String): Boolean

    // One row per page. A chapter title leads to the first page of that chapter.
    @Query(
        """
        SELECT notebooks.id AS notebookId, notebooks.title AS notebookTitle,
            notebooks.coverColor AS coverColor, notebooks.favorite AS favorite,
            pages.id AS pageId, pages.pageIndex AS pageIndex, MIN(matches.text) AS text
        FROM (
            SELECT id AS pageId, title AS text FROM pages WHERE title GLOB :globPattern
            UNION ALL
            SELECT (SELECT id FROM pages WHERE chapterId = chapters.id ORDER BY pageIndex LIMIT 1), title
            FROM chapters WHERE title GLOB :globPattern
            UNION ALL
            SELECT pageId, text FROM blocks WHERE text GLOB :globPattern
            UNION ALL
            SELECT pageId, text FROM elements
            WHERE (kind != 'IMAGE' OR :includeImageOcr) AND text GLOB :globPattern
            UNION ALL
            SELECT pageId, expression FROM elements WHERE expression GLOB :globPattern
            UNION ALL
            SELECT pageId, resultText FROM elements WHERE resultText GLOB :globPattern
        ) AS matches
        INNER JOIN pages ON pages.id = matches.pageId
        INNER JOIN notebooks ON notebooks.id = pages.notebookId
        WHERE notebooks.trashedAt IS NULL AND (NOT :favoritesOnly OR notebooks.favorite = 1)
        GROUP BY pages.id
        ORDER BY notebooks.updatedAt DESC, notebooks.id, pages.pageIndex
        LIMIT :limit
        """,
    )
    fun observeLibraryText(
        globPattern: String,
        limit: Int,
        includeImageOcr: Boolean,
        favoritesOnly: Boolean,
    ): Flow<List<LibraryTextMatch>>
}
