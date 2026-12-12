package com.majkeylab.seliadocs.documents

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import com.majkeylab.seliadocs.data.LibraryMutationGate
import com.majkeylab.seliadocs.data.PageTextPart
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal suspend fun withWordExportSnapshot(
    loadText: suspend () -> List<PageTextPart>,
    export: suspend (List<String>) -> Unit,
) {
    val parts = LibraryMutationGate.withLock(loadText)
    withContext(Dispatchers.IO) {
        val pageTexts = parts.groupBy(PageTextPart::pageIndex, PageTextPart::text).values
            .map { it.filterNotNull().joinToString("\n") }
        val paragraphs = pageTexts.mapIndexed { index, text ->
            if (index == 0 || pageTexts[index - 1].endsWith('\u000C')) text else "\u000C$text"
        }
        currentCoroutineContext().ensureActive()
        export(paragraphs)
    }
}

internal object WordTextExporter {
    suspend fun export(
        cacheDir: File,
        resolver: ContentResolver,
        uri: Uri,
        loadText: suspend () -> List<PageTextPart>,
    ) = withWordExportSnapshot(loadText) { paragraphs ->
        val temporary = File.createTempFile("word-export-", ".docx", cacheDir)
        var destinationOpened = false
        try {
            temporary.outputStream().use { WordTextCodec.write(paragraphs, it) }
            currentCoroutineContext().ensureActive()
            val destination = resolver.openOutputStream(uri, "rwt") ?: throw IOException("Word destination unavailable")
            destinationOpened = true
            destination.use { output ->
                temporary.inputStream().use { input ->
                    val buffer = ByteArray(8_192)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
        } catch (failure: Throwable) {
            if (destinationOpened) {
                try {
                    check(DocumentsContract.deleteDocument(resolver, uri)) { "Incomplete Word copy could not be deleted" }
                } catch (cleanupFailure: Throwable) {
                    failure.addSuppressed(cleanupFailure)
                }
            }
            throw failure
        } finally {
            temporary.delete()
        }
    }
}
