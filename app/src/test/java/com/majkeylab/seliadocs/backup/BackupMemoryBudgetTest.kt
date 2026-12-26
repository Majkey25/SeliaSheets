package com.majkeylab.seliadocs.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupMemoryBudgetTest {
    @Test
    fun pageCostsAddUpWithinAPageButNotAcrossPages() {
        val budget = BackupMemoryBudget(48 * 1024)
        repeat(2) { budget.stroke("first", 1024, 32) } // 8192 bytes each, together the whole ink budget.
        repeat(12) { budget.image("first", 1024) } // Repeated photos each keep a bitmap outside the Java heap.
        budget.image("second", 1024)
        budget.stroke("second", 1024, 32)
        assertEquals("pageContent", assertThrows(BackupFailure.LimitExceeded::class.java) {
            budget.stroke("first", 0, 0)
        }.field)
        assertEquals("pageContent", assertThrows(BackupFailure.LimitExceeded::class.java) {
            budget.image("first", 1)
        }.field)
    }

    @Test
    fun ordinaryUseOfAPhoneWithA256MegabyteHeapCanBeRestored() {
        val budget = BackupMemoryBudget(256L * 1024 * 1024)
        val id = "a".repeat(36)
        val stroke = BackupStroke(id, id, 0, "PRESSURE_PEN", 0, 1f, 0.1f, byteArrayOf())
        repeat(120_000) { budget.record(stroke) }
        repeat(12) { budget.image("whiteboards", 2_000L * 1_500) }
    }

    @Test
    fun uuidStrokeIndexHitsThe128MiBHeapLimitBeforeTheRecordCap() {
        val budget = BackupMemoryBudget(128L * 1024 * 1024)
        val id = "a".repeat(36)
        val stroke = BackupStroke(id, id, 0, "PRESSURE_PEN", 0, 1f, 0.1f, byteArrayOf())
        repeat(63_550) { budget.record(stroke) } // 528 bytes each, with 32 bytes left.
        assertEquals(33_554_400L, budget.indexBytes)
        assertEquals("recordIndex", assertThrows(BackupFailure.LimitExceeded::class.java) {
            budget.record(stroke)
        }.field)
    }

    @Test
    fun manySmallRecordsCannotGrowTheIndexPastTheHeapBudget() {
        val budget = BackupMemoryBudget(64 * 1024)
        val stroke = BackupStroke("id", "page", 0, "PRESSURE_PEN", 0, 1f, 0.1f, byteArrayOf())
        repeat(41) { budget.record(stroke) }
        assertEquals("recordIndex", assertThrows(BackupFailure.LimitExceeded::class.java) {
            budget.record(stroke)
        }.field)
    }

    @Test
    fun longRelationshipIdsCountTowardIndexMemory() {
        val budget = BackupMemoryBudget(64 * 1024)
        val stroke = BackupStroke("a".repeat(1024), "b".repeat(1024), 0, "PRESSURE_PEN", 0, 1f, 0.1f, byteArrayOf())
        repeat(3) { budget.record(stroke) } // 4480 bytes each of the 16384 allowed.
        assertEquals("recordIndex", assertThrows(BackupFailure.LimitExceeded::class.java) {
            budget.record(stroke)
        }.field)
        assertEquals("recordIndex", assertThrows(BackupFailure.LimitExceeded::class.java) {
            budget.checkIndex(budget.indexBytes, budget.indexBytes)
        }.field)
    }

    @Test
    fun libraryBudgetIncludesExistingAndImportedTitles() {
        val budget = BackupMemoryBudget(64 * 1024)
        budget.checkLibrary(2048, 2048)
        assertEquals("libraryMetadata", assertThrows(BackupFailure.LimitExceeded::class.java) {
            budget.checkLibrary(2049, 2048)
        }.field)
    }

    @Test
    fun ordinaryLargeNotebookAndLongTitleRemainSupported() {
        val budget = BackupMemoryBudget(128L * 1024 * 1024)
        budget.record(BackupNotebook("book", "x".repeat(100_000), "PERIWINKLE", "SOLID", "GRID", "PORTRAIT", false, false, 1, 1, null))
        repeat(2000) { budget.record(BackupPage("page-$it", "book", it, "GRID", 595, 842)) }
        repeat(500) { budget.stroke("page-0", 1024, 100) }
        budget.image("page-0", 2048L * 2048)
        assertEquals(201_024L, budget.notebookBytes)
    }
}
