package com.majkeylab.seliadocs.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt
import com.majkeylab.seliadocs.R
import com.majkeylab.seliadocs.settings.AppSettings
import com.majkeylab.seliadocs.settings.DefaultTool
import com.majkeylab.seliadocs.settings.MAX_SAVED_PENS
import com.majkeylab.seliadocs.settings.SavedPen
import com.majkeylab.seliadocs.settings.currentPen
import com.majkeylab.seliadocs.settings.toggleSavedPen

internal val DefaultTool.editorTool: EditorTool
    get() = when (this) {
        DefaultTool.PEN -> EditorTool.PEN
        DefaultTool.PENCIL -> EditorTool.PENCIL
        DefaultTool.HIGHLIGHTER -> EditorTool.HIGHLIGHTER
    }

/** One tap on a saved pen restores its tool, width and color together. */
@Composable
internal fun SavedPenButtons(
    tool: EditorTool,
    settings: AppSettings,
    enabled: Boolean,
    onSelect: (SavedPen) -> Unit,
) {
    settings.savedPens.forEachIndexed { index, pen ->
        val selected = tool == pen.tool.editorTool && settings.currentPen(pen.tool) == pen
        val description = stringResource(
            R.string.saved_pen,
            toolLabel(pen.tool.editorTool), inkColorName(pen), pen.width.toString().removeSuffix(".0"),
            ((pen.colorArgb ushr 24) * 100f / 255f).roundToInt(),
        )
        val scheme = MaterialTheme.colorScheme
        Column(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (selected) scheme.primaryContainer else Color.Transparent)
                .testTag("saved-pen-$index")
                .selectable(selected, enabled, Role.RadioButton) { onSelect(pen) }
                .semantics { contentDescription = description },
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                painterResource(toolIcon(pen.tool.editorTool)),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
            )
            Canvas(Modifier.size(28.dp, 9.dp)) {
                val thickness = pen.sampleThickness().dp.toPx()
                val top = Offset(0f, (size.height - thickness) / 2f)
                val sample = Size(size.width, thickness)
                val corner = CornerRadius(thickness / 2f)
                drawRoundRect(Color(pen.colorArgb), top, sample, corner)
                // Light inks need an edge to stay visible on a light toolbar.
                drawRoundRect(scheme.outline.copy(alpha = 0.5f), top, sample, corner, Stroke(1.dp.toPx()))
            }
        }
    }
}

/** Keeps the current tool, width and color as a shortcut, or removes it when it is already one. */
@Composable
internal fun SavePenButton(
    tool: EditorTool,
    settings: AppSettings,
    enabled: Boolean,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
) {
    val savedTool = DefaultTool.entries.firstOrNull { it.editorTool == tool } ?: return
    val pen = settings.currentPen(savedTool)
    val saved = pen in settings.savedPens
    IconButton(
        onClick = { onUpdate { it.toggleSavedPen(pen) } },
        enabled = enabled && (saved || settings.savedPens.size < MAX_SAVED_PENS),
        modifier = Modifier.size(48.dp).testTag("brush-save-pen"),
    ) {
        Icon(
            painterResource(if (saved) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark),
            stringResource(if (saved) R.string.remove_pen else R.string.save_pen),
            tint = if (saved) MaterialTheme.colorScheme.primary else LocalContentColor.current,
        )
    }
}

/** Pen widths reach 32 points and highlighter widths 64, so both fit the same small sample. */
private fun SavedPen.sampleThickness(): Float =
    (width / if (tool == DefaultTool.HIGHLIGHTER) 6f else 3f).coerceIn(1.5f, 9f)

@Composable
private fun inkColorName(pen: SavedPen): String {
    val rgb = pen.colorArgb and 0x00FFFFFF
    val named = (if (pen.tool == DefaultTool.HIGHLIGHTER) HIGHLIGHTER_COLORS else PEN_COLOR_OPTIONS)
        .firstOrNull { (_, _, color) -> (color and 0x00FFFFFF) == rgb }
    return if (named != null) stringResource(named.second) else "#%06X".format(Locale.ROOT, rgb)
}
