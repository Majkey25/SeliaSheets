package com.majkeylab.seliadocs.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import com.majkeylab.seliadocs.R
import com.majkeylab.seliadocs.settings.AppSettings
import com.majkeylab.seliadocs.settings.withPen

internal val HIGHLIGHTER_COLORS = listOf(
    Triple("yellow", R.string.brush_color_yellow, 0x66FFD54F),
    Triple("pink", R.string.brush_color_pink, 0x66F48FB1),
    Triple("green", R.string.brush_color_green, 0x6681C784),
    Triple("blue", R.string.brush_color_blue, 0x6664B5F6),
)

internal fun AppSettings.withBrushRgb(highlighter: Boolean, rgb: Int): AppSettings {
    val old = if (highlighter) highlighterColorArgb else penColorArgb
    val argb = (old and 0xFF000000.toInt()) or (rgb and 0x00FFFFFF)
    return if (highlighter) copy(highlighterColorArgb = argb) else copy(penColorArgb = argb)
}

@Composable
internal fun WritingShortcuts(
    state: EditorUiState,
    settings: AppSettings,
    enabled: Boolean,
    onFingerDrawing: (Boolean) -> Unit,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onFit: () -> Unit,
    onFocus: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSelectTool: (EditorTool) -> Unit,
) {
    val dual = state.notebook?.fingerDrawing == true
    val useInk = state.tool == EditorTool.PEN || state.tool == EditorTool.PENCIL || state.tool == EditorTool.HIGHLIGHTER
    val scheme = MaterialTheme.colorScheme
    val inputLabel = stringResource(R.string.finger_mode)
    BoxWithConstraints(Modifier.fillMaxWidth().background(scheme.surfaceContainerLow).testTag("writing-shortcuts")) {
        val wide = maxWidth >= 600.dp
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Row(
                Modifier.heightIn(min = 48.dp).testTag("finger-mode")
                    .toggleable(value = dual, enabled = enabled, role = Role.Switch, onValueChange = onFingerDrawing)
                    .semantics { contentDescription = inputLabel }
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painterResource(if (dual) R.drawable.ic_hand else R.drawable.ic_stylus),
                    null, Modifier.size(20.dp), tint = scheme.primary,
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(if (dual) R.string.input_dual else R.string.input_pen),
                    style = MaterialTheme.typography.labelLarge, color = scheme.primary)
            }
            VerticalDivider(Modifier.height(20.dp))
            if (useInk) {
                val highlighter = state.tool == EditorTool.HIGHLIGHTER
                val active = if (highlighter) settings.highlighterColorArgb else settings.penColorArgb
                val colors = if (highlighter) HIGHLIGHTER_COLORS else PEN_COLOR_OPTIONS
                val width = if (highlighter) settings.highlighterWidth else settings.penWidth
                WidthPresets(width, highlighter, enabled) { points ->
                    onUpdate { if (highlighter) it.copy(highlighterWidth = points) else it.copy(penWidth = points) }
                }
                colors.forEach { (key, label, rgb) ->
                    val selected = (rgb and 0x00FFFFFF) == (active and 0x00FFFFFF)
                    val description = stringResource(R.string.quick_ink_color, stringResource(label))
                    Canvas(
                        Modifier.size(48.dp).testTag("quick-color-$key")
                            .selectable(selected, enabled, Role.RadioButton) { onUpdate { it.withBrushRgb(highlighter, rgb) } }
                            .semantics { contentDescription = description },
                    ) {
                        drawCircle(Color(rgb).copy(alpha = 1f), 10.dp.toPx())
                        drawCircle(scheme.outline.copy(alpha = 0.5f), 10.dp.toPx(), style = Stroke(1.dp.toPx()))
                        if (selected) drawCircle(scheme.primary, 14.dp.toPx(), style = Stroke(2.dp.toPx()))
                    }
                }
            }
            if (settings.savedPens.isNotEmpty()) {
                if (useInk) VerticalDivider(Modifier.height(20.dp))
                SavedPenButtons(state.tool, settings, enabled) { pen ->
                    if (state.tool != pen.tool.editorTool) onSelectTool(pen.tool.editorTool)
                    onUpdate { it.withPen(pen) }
                }
            }
            if (wide || !useInk) {
                val index = state.selectedPage?.pageIndex ?: 0
                IconButton(onClick = onPrevious, enabled = enabled && index > 0) {
                    Icon(painterResource(R.drawable.ic_expand_more), stringResource(R.string.previous_page), Modifier.rotate(90f))
                }
                Text(stringResource(R.string.quick_page_number, index + 1, state.pages.size), style = MaterialTheme.typography.labelMedium)
                IconButton(onClick = onNext, enabled = enabled && index < state.pages.lastIndex) {
                    Icon(painterResource(R.drawable.ic_expand_more), stringResource(R.string.next_page), Modifier.rotate(-90f))
                }
                IconButton(onClick = onFit, enabled = enabled, modifier = Modifier.testTag("fit-page")) {
                    Icon(painterResource(R.drawable.ic_fit), stringResource(R.string.fit_sheet))
                }
                IconButton(onClick = onFocus, enabled = enabled, modifier = Modifier.testTag("focus-mode")) {
                    Icon(painterResource(R.drawable.ic_focus), stringResource(R.string.focus_on))
                }
            }
        }
    }
}

@Composable
private fun WidthPresets(width: Float, highlighter: Boolean, enabled: Boolean, onSelect: (Float) -> Unit) {
    val previewScale = if (highlighter) 5f else 2f
    var open by remember(highlighter) { mutableStateOf(false) }
    val label = stringResource(if (highlighter) R.string.highlighter_width else R.string.pen_width)
    val description = stringResource(R.string.quick_width, label, width.toString())
    Box {
        IconButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.testTag("quick-width")) {
            val ink = MaterialTheme.colorScheme.onSurface
            Canvas(Modifier.size(24.dp).semantics { contentDescription = description }) {
                drawLine(ink, Offset(3.dp.toPx(), center.y), Offset(21.dp.toPx(), center.y),
                    (width / previewScale).coerceIn(1f, 14f).dp.toPx(), StrokeCap.Round)
            }
        }
        DropdownMenu(expanded = open && enabled, onDismissRequest = { open = false }) {
            Text(label, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val options = if (highlighter) listOf(10, 22, 38, 56) else listOf(1, 2, 4, 8, 16)
            options.forEach { points ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.width_preset, points.toString())) },
                    leadingIcon = {
                        val color = if (width == points.toFloat()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        Canvas(Modifier.size(32.dp)) {
                            drawLine(color, Offset(5.dp.toPx(), center.y), Offset(27.dp.toPx(), center.y),
                                (points / previewScale).coerceAtLeast(1f).dp.toPx(), StrokeCap.Round)
                        }
                    },
                    modifier = Modifier.testTag("quick-width-$points").semantics { selected = width == points.toFloat() },
                    onClick = { open = false; onSelect(points.toFloat()) },
                )
            }
        }
    }
}
