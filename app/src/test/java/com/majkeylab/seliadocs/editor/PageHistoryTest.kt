package com.majkeylab.seliadocs.editor

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

class PageHistoryTest {
    @Test
    fun amendmentPreservesUndoAndRedoWithoutAddingAStep() {
        val history = PageHistory("empty")
        history.push("image")
        history.push("moved image")
        history.undo()

        history.amend { it.replace("image", "indexed image") }

        assertEquals("indexed image", history.current)
        assertEquals("empty", history.undo())
        assertNull(history.undo())
        assertEquals("indexed image", history.redo())
        assertEquals("moved indexed image", history.redo())
        assertNull(history.redo())
    }

    @Test
    fun amendmentLeavesUndoneContentAbsentAndEnrichesRedo() {
        val history = PageHistory(emptyList<String>())
        history.push(listOf("image"))
        history.undo()

        history.amend { snapshot -> snapshot.map { "indexed $it" } }

        assertEquals(emptyList<String>(), history.current)
        assertFalse(history.canUndo)
        assertEquals(listOf("indexed image"), history.redo())
    }

    @Test
    fun amendmentRecalculatesWeightAndRetainsNearestRedo() {
        val history = PageHistory("a", maxWeight = 6, weightOf = String::length)
        history.push("b")
        history.push("c")
        history.push("d")
        history.undo()
        history.undo()

        history.amend { it.repeat(3) }

        assertEquals("bbb", history.current)
        assertNull(history.undo())
        assertEquals("ccc", history.redo())
        assertNull(history.redo())
    }

    @Test
    fun historyDropsOldestStateAtOneHundred() {
        val history = PageHistory(0)
        repeat(101) { history.push(it + 1) }

        repeat(100) { history.undo() }

        assertEquals(1, history.current)
        assertNull(history.undo())
    }

    @Test
    fun newEditClearsRedo() {
        val history = PageHistory(0)
        history.push(1)
        history.undo()

        history.push(2)

        assertFalse(history.canRedo)
    }

    @Test
    fun historyDropsOldestStateAboveWeightBudget() {
        val history = PageHistory("", maxWeight = 8, weightOf = String::length)
        history.push("aaaa")
        history.push("bbbb")
        history.push("cccc")

        assertEquals("bbbb", history.undo())
        assertNull(history.undo())
    }

    @Test
    fun partsSharedBetweenStatesAreChargedOnce() {
        val shared = object : SharedWeight<List<String>> {
            override fun parts(value: List<String>): List<Any> = value
            override fun weight(part: Any): Int = (part as String).length
        }
        val history = PageHistory(emptyList<String>(), maxWeight = 100, shared = shared)
        // One hundred characters in total, although the states together list far more.
        val parts = List(50) { index -> "s$index".padEnd(2).take(2) + "" }.map { StringBuilder(it).toString() }
        parts.indices.forEach { history.push(parts.take(it + 1)) }

        repeat(50) { history.undo() }
        assertEquals(emptyList<String>(), history.current)
        repeat(50) { history.redo() }
        assertEquals(parts, history.current)

        history.push(parts + "new part over the budget")
        assertEquals(parts.size + 1, history.current.size)
        var steps = 0
        while (history.undo() != null) steps++
        assertEquals("Unshared parts must still count", true, steps < 50)
    }

    @Test
    fun undoAndRedoDoNotConsumeMoreWeight() {
        val history = PageHistory("", maxWeight = 8, weightOf = String::length)
        history.push("aaaa")
        history.push("bbbb")
        history.push("cccc")

        assertEquals("bbbb", history.undo())
        assertEquals("cccc", history.redo())
        history.push("dddd")

        assertEquals("cccc", history.undo())
        assertNull(history.undo())
    }

    @Test
    fun pushAfterUndoSubtractsClearedRedoWeight() {
        val history = PageHistory("aaaa", maxWeight = 12, weightOf = String::length)
        history.push("bbbb")
        history.push("cccc")
        history.undo()

        history.push("dddd")

        assertEquals("bbbb", history.undo())
        assertEquals("aaaa", history.undo())
        assertNull(history.undo())
    }

    @Test
    fun oversizedCurrentDropsUndoAndRedo() {
        val history = PageHistory("aaaa", maxWeight = 8, weightOf = String::length)
        history.push("bbbb")
        history.undo()

        history.push("oversized")

        assertEquals("oversized", history.current)
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
        assertNull(history.undo())
        assertNull(history.redo())
    }

    @Test
    fun failedUndoApplyRestoresHistoryPointerAndOriginalFailure() = runBlocking {
        val history = PageHistory("aaaa", maxWeight = 8, weightOf = String::length)
        history.push("bbbb")
        val expected = IllegalStateException("Room replace failed")

        val actual =
            try {
                history.undo { throw expected }
                fail("Expected undo apply failure")
            } catch (failure: IllegalStateException) {
                failure
            }

        assertSame(expected, actual)
        assertEquals("bbbb", history.current)
        history.push("cccc")
        assertEquals("bbbb", history.undo())
        assertNull(history.undo())
    }

    @Test
    fun failedRedoApplyRestoresHistoryPointerAndOriginalFailure() = runBlocking {
        val history = PageHistory("aaaa", maxWeight = 8, weightOf = String::length)
        history.push("bbbb")
        history.undo()
        val expected = IllegalStateException("Room replace failed")

        val actual =
            try {
                history.redo { throw expected }
                fail("Expected redo apply failure")
            } catch (failure: IllegalStateException) {
                failure
            }

        assertSame(expected, actual)
        assertEquals("aaaa", history.current)
        assertEquals("bbbb", history.redo())
        assertEquals("aaaa", history.undo())
        history.push("cccc")
        assertEquals("aaaa", history.undo())
        assertNull(history.undo())
    }
}
