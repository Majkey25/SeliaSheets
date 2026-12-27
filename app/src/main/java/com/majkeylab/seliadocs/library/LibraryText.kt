package com.majkeylab.seliadocs.library

import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val SNIPPET_LENGTH = 120
private const val SNIPPET_LEAD = 32
private val WHITESPACE = Regex("\\s+")

// The interface is English, so dates must not follow the device language.
private val DAY = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
private val MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)

/** One line around a search match. [match] is the matching range in [text], or null when it cannot be marked. */
internal data class SearchSnippet(val text: String, val match: IntRange?)

internal fun searchSnippet(text: String, term: String): SearchSnippet {
    val line = text.replace(WHITESPACE, " ").trim()
    val needle = term.replace(WHITESPACE, " ").trim()
    val found = if (needle.isEmpty()) -1 else line.indexOf(needle, ignoreCase = true)
    val matchStart = found.coerceAtLeast(0)
    val matchEnd = if (found < 0) 0 else found + needle.length
    var start = (matchStart - SNIPPET_LEAD).coerceAtLeast(0)
    if (start > 0) {
        // Begin at a word instead of cutting one.
        val space = line.indexOf(' ', start)
        if (space in start until matchStart) start = space + 1
        if (line[start].isLowSurrogate()) start++
    }
    var end = maxOf(start + SNIPPET_LENGTH, matchEnd).coerceAtMost(line.length)
    if (end < line.length && line[end].isLowSurrogate()) end++
    val before = if (start > 0) "…" else ""
    val after = if (end < line.length) "…" else ""
    val shift = before.length - start
    return SearchSnippet(
        text = before + line.substring(start, end) + after,
        match = if (found < 0) null else matchStart + shift until matchEnd + shift,
    )
}

// Native PDF search returns rectangles. OCR can also show words around the match.
internal fun pdfSnippet(ocrText: String?, term: String): SearchSnippet {
    val context = ocrText?.let { searchSnippet(it, term) }?.takeIf { it.match != null }
    val prefix = "PDF · "
    val range = context?.match ?: term.indices
    return SearchSnippet(prefix + (context?.text ?: term), range.first + prefix.length..range.last + prefix.length)
}

/** Null means today. */
internal fun lastEditedDate(updatedAt: Long, now: ZonedDateTime): String? {
    val edited = Instant.ofEpochMilli(updatedAt).atZone(now.zone).toLocalDate()
    return when {
        edited == now.toLocalDate() -> null
        edited.year == now.year -> edited.format(DAY)
        else -> edited.format(MONTH)
    }
}
