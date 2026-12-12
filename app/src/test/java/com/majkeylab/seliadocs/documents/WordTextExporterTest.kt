package com.majkeylab.seliadocs.documents

import com.majkeylab.seliadocs.data.LibraryMutationGate
import com.majkeylab.seliadocs.data.PageTextPart
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class WordTextExporterTest {
    @Test
    fun exportWaitsForPendingSaveAndAllowsAnotherEditDuringOutput() = runBlocking {
        var stored = "Before save"
        val export = LibraryMutationGate.withLock {
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                withWordExportSnapshot(loadText = { listOf(PageTextPart(0, stored)) }) { paragraphs ->
                    val edit = launch(start = CoroutineStart.UNDISPATCHED) {
                        LibraryMutationGate.withLock { stored = "Later edit" }
                    }
                    assertTrue("Destination write blocked the next edit", edit.isCompleted)
                    assertEquals(listOf("Saved"), paragraphs)
                }
            }
            stored = "Saved"
            job
        }
        export.join()
        assertEquals("Later edit", stored)
    }

    @Test
    fun emptyPagesAndBoxOnlyPagesKeepBreaksWithoutDuplicatingImportedOnes() = runBlocking {
        val parts = listOf(
            PageTextPart(0, null),
            PageTextPart(1, null),
            PageTextPart(1, "Box\u000C"),
            PageTextPart(2, "Body"),
            PageTextPart(2, "Box"),
            PageTextPart(3, null),
            PageTextPart(4, null),
        )
        withWordExportSnapshot({ parts }) { paragraphs ->
            assertEquals(listOf("", "\u000CBox\u000C", "Body\nBox", "\u000C", "\u000C"), paragraphs)
        }
    }

    @Test
    fun cancellationAfterSnapshotDoesNotStartOutput() = runBlocking {
        val export = launch {
            withWordExportSnapshot(loadText = {
                cancel()
                listOf(PageTextPart(0, "Draft"))
            }) { fail("Cancelled export opened the destination") }
        }
        export.join()
        assertTrue(export.isCancelled)
    }
}
