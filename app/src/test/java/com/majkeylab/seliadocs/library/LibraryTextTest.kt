package com.majkeylab.seliadocs.library

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTextTest {
    private fun SearchSnippet.marked(): String? = match?.let { text.substring(it) }

    @Test
    fun pdfShowsTheMatchedSentenceAndKeepsTheRightHighlight() {
        val snippet = pdfSnippet("Before Alpha\nBeta after", "beta")
        assertEquals("PDF · Before Alpha Beta after", snippet.text)
        assertEquals("Beta", snippet.marked())
        assertEquals("Beta", pdfSnippet(null, "Beta").marked())
        assertEquals("PDF · Beta", pdfSnippet("Other page text", "Beta").text)
    }

    @Test
    fun shortTextStaysWholeOnOneLine() {
        val snippet = searchSnippet("Cells\n and   Osmosis", "osmosis")
        assertEquals("Cells and Osmosis", snippet.text)
        assertEquals("Osmosis", snippet.marked())
    }

    @Test
    fun aMatchDeepInThePageIsShownFromTheStartOfAWord() {
        val snippet = searchSnippet("lecture ".repeat(60) + "Žluťoučký kůň " + "summary ".repeat(60), "žluťoučký")
        assertTrue(snippet.text, snippet.text.startsWith("…lecture "))
        assertTrue(snippet.text, snippet.text.endsWith("…"))
        assertEquals("Žluťoučký", snippet.marked())
    }

    @Test
    fun aMatchLongerThanTheSnippetIsNotCut() {
        val term = "x".repeat(200)
        assertEquals(term, searchSnippet("intro $term outro", term).marked())
    }

    @Test
    fun textWithoutAVisibleMatchHasNoMark() {
        assertNull(searchSnippet("Lecture notes", "osmosis").match)
        assertEquals("", searchSnippet("", "osmosis").text)
    }

    @Test
    fun emojiAtTheEdgesStayComplete() {
        // The single letter shifts both cuts into the middle of a surrogate pair.
        val snippet = searchSnippet("😀".repeat(90) + "a" + "😀".repeat(10) + "term" + "😀".repeat(100), "term")
        val shown = snippet.text.removeSurrounding("…")
        assertTrue(shown.first().isHighSurrogate())
        assertTrue(shown.last().isLowSurrogate())
        assertEquals("term", snippet.marked())
    }

    @Test
    fun editDatesUseTheLocalDayAndDropTheYearOnlyWithinIt() {
        val now = ZonedDateTime.of(2026, 3, 2, 0, 30, 0, 0, ZoneId.of("Europe/Prague"))
        fun edited(value: ZonedDateTime) = lastEditedDate(value.toInstant().toEpochMilli(), now)
        assertNull(edited(now.minusMinutes(10)))
        assertEquals("Mar 1", edited(now.minusHours(1)))
        assertEquals("Dec 2025", edited(now.withYear(2025).withMonth(12)))
    }
}
