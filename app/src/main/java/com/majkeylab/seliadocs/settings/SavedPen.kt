package com.majkeylab.seliadocs.settings

/** A drawing tool with its width and color, offered as one shortcut while writing. */
internal data class SavedPen(val tool: DefaultTool, val width: Float, val colorArgb: Int)

internal const val MAX_SAVED_PENS = 8

internal fun AppSettings.currentPen(tool: DefaultTool): SavedPen =
    if (tool == DefaultTool.HIGHLIGHTER) {
        SavedPen(tool, highlighterWidth, highlighterColorArgb)
    } else {
        SavedPen(tool, penWidth, penColorArgb)
    }

internal fun AppSettings.withPen(pen: SavedPen): AppSettings =
    if (pen.tool == DefaultTool.HIGHLIGHTER) {
        copy(highlighterWidth = pen.width, highlighterColorArgb = pen.colorArgb)
    } else {
        copy(penWidth = pen.width, penColorArgb = pen.colorArgb)
    }

internal fun AppSettings.toggleSavedPen(pen: SavedPen): AppSettings =
    copy(savedPens = if (pen in savedPens) savedPens - pen else savedPens + pen)

/** Applies the same limits as the width and color controls. */
internal fun SavedPen.validated(): SavedPen = AppSettings().withPen(this).validated().currentPen(tool)

internal fun encodeSavedPens(pens: List<SavedPen>): String =
    pens.joinToString(";") { "${it.tool.name}:${it.width}:${it.colorArgb}" }

/** Skips entries this version cannot read, so one bad entry does not lose the others. */
internal fun decodeSavedPens(value: String?): List<SavedPen> =
    value.orEmpty().split(';').mapNotNull { entry ->
        val fields = entry.split(':')
        val tool = DefaultTool.entries.firstOrNull { it.name == fields[0] }
        val width = fields.getOrNull(1)?.toFloatOrNull()
        val color = fields.getOrNull(2)?.toIntOrNull()
        if (tool == null || width == null || color == null) null else SavedPen(tool, width, color)
    }
