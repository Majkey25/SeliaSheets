package com.majkeylab.seliadocs.backup

/** Conservative working-set estimates, scaled to the device rather than a document count. */
internal class BackupMemoryBudget(private val heapBytes: Long, private val estimateOnly: Boolean = false) {
    var exceeded = false
        private set
    private var entryIndexBytes = 0L
    var indexBytes = 0L
        private set
    private var metadataBytes = 0L
    private val pageBytes = mutableMapOf<String, Long>()
    private val pageImageBytes = mutableMapOf<String, Long>()
    var notebookBytes = 0L
        private set

    fun entry(name: String, directoryPathLength: Int) {
        val bytes = 1024L + (name.length + directoryPathLength) * 8L
        entryIndexBytes = add(entryIndexBytes, bytes, heapBytes / 4, "entryIndex")
    }

    fun record(record: BackupRecord) {
        // IDs, relationship collections and restore remapping coexist during validation/import.
        val idCharacters = when (record) {
            is BackupNotebook -> record.id.length.toLong()
            is BackupPage -> record.id.length.toLong() + record.notebookId.length + record.chapterId.orEmpty().length + record.pdfSourceId.orEmpty().length
            is BackupChapter -> record.id.length.toLong() + record.notebookId.length
            is BackupPdfSource -> record.id.length.toLong() + record.notebookId.length + record.assetId.length
            is BackupStroke -> record.id.length.toLong() + record.pageId.length
            is BackupElement -> record.id.length.toLong() + record.pageId.length + record.assetId.orEmpty().length + record.sourcePageId.orEmpty().length
            is BackupBlock -> record.id.length.toLong() + record.pageId.length + record.payloadId.orEmpty().length
        }
        val fixedBytes = when (record) {
            is BackupStroke, is BackupElement, is BackupBlock -> CONTENT_INDEX_BYTES
            else -> 1024L
        }
        indexBytes = add(indexBytes, fixedBytes + idCharacters * 2, heapBytes / 4, "recordIndex")
        val metadata = when (record) {
            is BackupNotebook -> 1024L + record.title.toByteArray(Charsets.UTF_8).size * 2L
            is BackupPage -> 1024L + record.title.orEmpty().length * 2L
            is BackupChapter -> 1024L + record.title.length * 2L
            is BackupPdfSource -> 1024L + record.displayName.length * 2L
            else -> 0L
        }
        metadataBytes = add(metadataBytes, metadata, heapBytes / 16, "metadata")
        if (record is BackupNotebook) notebookBytes += metadata
        if (record is BackupElement) {
            val characters = record.text.orEmpty().length.toLong() + record.expression.orEmpty().length +
                record.resultText.orEmpty().length + record.ocrRegions.orEmpty().length + record.annotationRects.orEmpty().length
            // Compose nodes, text layout and entity copies remain live together.
            page(record.pageId, 4096 + characters * 8)
        }
        if (record is BackupBlock) page(record.pageId, 4096 + record.text.orEmpty().length * 8L)
    }

    fun stroke(pageId: String, encodedBytes: Int, points: Int) {
        // Encoded history, decoded inputs and native stroke meshes all contribute.
        page(pageId, 2048L + encodedBytes * 2L + points * 128L)
    }

    fun image(pageId: String, previewPixels: Long) {
        // Bitmap pixels live outside the Java heap, so photos do not compete with ink. Each element keeps one bitmap.
        pageImageBytes[pageId] = add(pageImageBytes[pageId] ?: 0, previewPixels * 4, heapBytes, "pageContent")
    }

    fun checkLibrary(existingNotebookBytes: Long, importedNotebookBytes: Long) {
        add(existingNotebookBytes, importedNotebookBytes, heapBytes / 16, "libraryMetadata")
    }

    fun checkIndex(existingBytes: Long, importedBytes: Long) {
        add(existingBytes, importedBytes, heapBytes / 4, "recordIndex")
    }

    private fun page(id: String, bytes: Long) {
        pageBytes[id] = add(pageBytes[id] ?: 0, bytes, heapBytes / 3, "pageContent")
    }

    private fun add(current: Long, bytes: Long, limit: Long, field: String): Long {
        if (bytes < 0 || current > Long.MAX_VALUE - bytes) throw BackupFailure.LimitExceeded(field)
        if (current + bytes > limit) {
            if (!estimateOnly) throw BackupFailure.LimitExceeded(field)
            exceeded = true
        }
        return current + bytes
    }

    companion object {
        /** An ID string with its set, map, and sort entries during restore. The library query uses the same value. */
        const val CONTENT_INDEX_BYTES = 384L
    }
}
