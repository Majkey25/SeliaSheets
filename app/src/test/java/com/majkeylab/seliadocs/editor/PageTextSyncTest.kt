package com.majkeylab.seliadocs.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageTextSyncTest {
    @Test
    fun delayedSaveCannotRestoreTextTheUserJustDeleted() {
        val sync = PageTextSync("")
        val writes = mutableListOf<String>()
        sync.saveIfChanged("Mistake", writes::add)
        val cleared = TextFieldValue("")

        assertNull(sync.refresh("Mistake", cleared))
        sync.saveIfChanged(cleared.text, writes::add)
        assertEquals(listOf("Mistake", ""), writes)
    }

    @Test
    fun leavingBeforeTheFirstSaveArrivesStillWritesTheRevertedDraft() {
        val sync = PageTextSync("Note")
        val writes = mutableListOf<String>()
        sync.saveIfChanged("Note!", writes::add)
        val reverted = TextFieldValue("Note", TextRange(4))
        sync.saveIfChanged(reverted.text, writes::add)

        assertEquals(listOf("Note!", "Note"), writes)
        assertNull(sync.refresh("Note!", reverted))
        assertNull(sync.refresh("Note", reverted))
        assertEquals(TextFieldValue("N", TextRange(1)), sync.refresh("N", reverted))
    }

    @Test
    fun coalescedSaveAndReversalAllowTheNextExternalEdit() {
        val sync = PageTextSync("One")
        val writes = mutableListOf<String>()
        val draft = TextFieldValue("One")
        sync.saveIfChanged("Two", writes::add)
        sync.saveIfChanged(draft.text, writes::add)

        assertNull(sync.refresh("One", draft))
        sync.saveIfChanged(draft.text, writes::add)
        assertEquals(listOf("Two", "One"), writes)
        assertEquals(TextFieldValue("Other pane"), sync.refresh("Other pane", draft))
    }

    @Test
    fun anUnconfirmedSaveCanBeRetriedWithoutLosingFurtherTyping() {
        val sync = PageTextSync("")
        val writes = mutableListOf<String>()
        sync.saveIfChanged("A", writes::add)
        sync.saveIfChanged("A", writes::add)
        assertNull(sync.refresh("A", TextFieldValue("AB")))
        sync.saveIfChanged("AB", writes::add)
        assertEquals(listOf("A", "A", "AB"), writes)
    }
}
