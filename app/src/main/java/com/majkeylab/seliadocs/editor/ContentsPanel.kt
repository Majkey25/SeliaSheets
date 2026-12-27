package com.majkeylab.seliadocs.editor

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.ink.strokes.StrokeInput
import com.majkeylab.seliadocs.R
import com.majkeylab.seliadocs.data.ChapterEntity
import com.majkeylab.seliadocs.data.ElementKind
import com.majkeylab.seliadocs.data.PageEntity
import com.majkeylab.seliadocs.data.PaperTemplate
import com.majkeylab.seliadocs.data.StrokeEntity
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val MINIATURE_WIDTH = 50.dp
private val MINIATURE_HEIGHT = 66.dp
private val TILE_WIDTH = 96.dp
private val TILE_HEIGHT = 128.dp
private val TILE_MIN_CELL = 104.dp
private const val MAX_THUMBNAILS = 96
// Large previews hold about five times as many pixels.
private const val MAX_LARGE_THUMBNAILS = 32
private const val THUMBNAIL_REFRESH_DELAY_MS = 400L

/** What a page in the contents can do. The list row and the overview tile share it. */
private class ContentsPageActions(
    val select: (String) -> Unit,
    val bookmark: (String, Boolean) -> Unit,
    val rename: (PageEntity) -> Unit,
    val assign: (PageEntity) -> Unit,
    val move: (pageId: String, offset: Int) -> Unit,
    val duplicate: (String) -> Unit,
    val delete: (PageEntity) -> Unit,
)

private fun recentThumbnails(limit: Int): MutableMap<Pair<String, Long>, PageThumbnail> =
    object : LinkedHashMap<Pair<String, Long>, PageThumbnail>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, Long>, PageThumbnail>): Boolean =
            size > limit
    }

@Composable
internal fun PageLocationBar(
    state: EditorUiState,
    onOpenContents: () -> Unit,
    onBookmarkPage: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val page = state.selectedPage ?: return
    Surface(color = MaterialTheme.colorScheme.surface, modifier = modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onOpenContents, enabled = enabled) { Text(stringResource(R.string.contents)) }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(
                    page.title ?: stringResource(R.string.page_number, page.pageIndex + 1),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(R.string.page_of_pages, page.pageIndex + 1, state.pages.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            BookmarkButton(page, enabled, onBookmarkPage)
        }
    }
}

@Composable
private fun BookmarkButton(
    page: PageEntity,
    enabled: Boolean,
    onBookmark: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val description =
        stringResource(if (page.bookmarked) R.string.remove_page_bookmark else R.string.bookmark_page)
    val state = stringResource(if (page.bookmarked) R.string.bookmarked else R.string.not_bookmarked)
    IconButton(
        onClick = { onBookmark(page.id, !page.bookmarked) },
        enabled = enabled,
        modifier = modifier.semantics {
            contentDescription = description
            stateDescription = state
        },
    ) {
        Icon(
            painterResource(if (page.bookmarked) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark),
            contentDescription = null,
            tint = if (page.bookmarked && enabled) MaterialTheme.colorScheme.primary else LocalContentColor.current,
        )
    }
}

@Composable
internal fun ContentsPanel(
    state: EditorUiState,
    onSelectPage: (String) -> Unit,
    onCreateChapter: (String) -> Unit,
    onDeleteChapter: (String) -> Unit,
    onRenamePage: (String, String?) -> Unit,
    onBookmarkPage: (String, Boolean) -> Unit,
    onAssignPage: (String, String?) -> Unit,
    onMovePage: (pageId: String, offset: Int) -> Unit,
    onDuplicatePage: (String) -> Unit,
    onDeletePage: (String) -> Unit,
    loadPagePreview: suspend (String) -> PagePreviewData,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    grid: Boolean = false,
    onGridChange: ((Boolean) -> Unit)? = null,
    onAddPage: (() -> Unit)? = null,
) {
    var createChapter by rememberSaveable { mutableStateOf(false) }
    var renamePage by remember { mutableStateOf<PageEntity?>(null) }
    var movePage by remember { mutableStateOf<PageEntity?>(null) }
    var deleteChapter by remember { mutableStateOf<ChapterEntity?>(null) }
    var deletePage by remember { mutableStateOf<PageEntity?>(null) }
    var bookmarksOnly by rememberSaveable { mutableStateOf(false) }
    var jumpOpen by rememberSaveable { mutableStateOf(false) }
    val pageCount = state.pages.size
    var previewPage by remember(state.selectedPage?.id, state.selectedPage?.pageIndex, pageCount) {
        mutableFloatStateOf(((state.selectedPage?.pageIndex ?: 0) + 1).toFloat())
    }
    val thumbnails = remember(grid) { recentThumbnails(if (grid) MAX_LARGE_THUMBNAILS else MAX_THUMBNAILS) }
    val previewNumber = previewPage.roundToInt().coerceIn(1, maxOf(1, pageCount))
    val visiblePages = if (bookmarksOnly) state.pages.filter(PageEntity::bookmarked) else state.pages
    if (jumpOpen) {
        PageJumpDialog(state.pages, previewNumber, onSelectPage, enabled) { jumpOpen = false }
    }

    if (createChapter) {
        NameDialog(
            title = stringResource(R.string.add_chapter),
            initial = "",
            allowEmpty = false,
            maxLength = 120,
            enabled = enabled,
            onDismiss = { createChapter = false },
            onSave = {
                if (enabled) {
                    onCreateChapter(it)
                    createChapter = false
                }
            },
        )
    }
    renamePage?.let { page ->
        NameDialog(
            title = stringResource(R.string.rename_page),
            enabled = enabled,
            initial = page.title.orEmpty(),
            allowEmpty = true,
            onDismiss = { renamePage = null },
            onSave = {
                if (enabled) {
                    onRenamePage(page.id, it.ifBlank { null })
                    renamePage = null
                }
            },
        )
    }
    movePage?.let { page ->
        MovePageDialog(
            chapters = state.chapters,
            enabled = enabled,
            onDismiss = { movePage = null },
            onSelect = {
                onAssignPage(page.id, it)
                movePage = null
            },
        )
    }
    deleteChapter?.let { chapter ->
        AlertDialog(
            onDismissRequest = { deleteChapter = null },
            title = { Text(stringResource(R.string.delete_chapter)) },
            text = { Text(stringResource(R.string.delete_chapter_message, chapter.title)) },
            confirmButton = {
                TextButton(
                    enabled = enabled,
                    onClick = {
                        onDeleteChapter(chapter.id)
                        deleteChapter = null
                    },
                ) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteChapter = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    deletePage?.let { page ->
        AlertDialog(
            onDismissRequest = { deletePage = null },
            title = { Text(stringResource(R.string.delete_page_title)) },
            text = { Text(stringResource(R.string.delete_page_message)) },
            confirmButton = {
                TextButton(
                    enabled = enabled,
                    onClick = {
                        onDeletePage(page.id)
                        deletePage = null
                    },
                ) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deletePage = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    val actions = ContentsPageActions(
        select = onSelectPage,
        bookmark = onBookmarkPage,
        rename = { renamePage = it },
        assign = { movePage = it },
        move = onMovePage,
        duplicate = onDuplicatePage,
        delete = { deletePage = it },
    )
    val cell = TILE_MIN_CELL * LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    val groups = remember(visiblePages) { visiblePages.groupBy(PageEntity::chapterId) }
    val scroll = rememberLazyGridState()
    BoxWithConstraints(modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        // Leave the controls scrollable when the keyboard or large type limits the viewport.
        val pinned = maxHeight >= 428.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        LaunchedEffect(state.selectedPage?.id, grid, bookmarksOnly, pinned) {
            val current = state.selectedPage ?: return@LaunchedEffect
            if (bookmarksOnly && !current.bookmarked) {
                scroll.scrollToItem(0)
                return@LaunchedEffect
            }
            if (scroll.layoutInfo.visibleItemsInfo.any { it.key == current.id }) return@LaunchedEffect
            var offset = if (pinned) 0 else 1
            for (chapter in listOf(null) + state.chapters) {
                val pages = groups[chapter?.id].orEmpty()
                if (pages.isEmpty() && (chapter == null || bookmarksOnly)) continue
                val position = pages.indexOfFirst { it.id == current.id }
                if (position >= 0) {
                    // Include the chapter title when opening near its first page.
                    scroll.scrollToItem(if (position == 0) offset else offset + 1 + position)
                    break
                }
                offset += 1 + pages.size
            }
        }
        val controls: @Composable () -> Unit = {
            Column {
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        stringResource(R.string.contents),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        onAddPage?.let { add ->
                            IconButton(onClick = add, enabled = enabled, modifier = Modifier.testTag("contents-add-page")) {
                                Icon(painterResource(R.drawable.ic_page_add), stringResource(R.string.insert_pages_title))
                            }
                        }
                        onGridChange?.let { change ->
                            IconButton(
                                onClick = { change(!grid) },
                                enabled = enabled,
                                modifier = Modifier.testTag("contents-layout"),
                            ) {
                                Icon(
                                    painterResource(if (grid) R.drawable.ic_list_view else R.drawable.ic_grid_view),
                                    stringResource(if (grid) R.string.contents_view_list else R.string.contents_view_grid),
                                )
                            }
                        }
                        TextButton(onClick = { createChapter = true }, enabled = enabled) {
                            Text(stringResource(R.string.add_chapter))
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        enabled = enabled,
                        selected = bookmarksOnly,
                        onClick = { bookmarksOnly = !bookmarksOnly },
                        label = { Text(stringResource(R.string.contents_bookmarks_filter)) },
                        modifier = Modifier.testTag("contents-bookmarks-filter"),
                    )
                    val jumpDescription = stringResource(R.string.contents_go_to_page)
                    val currentPosition = stringResource(R.string.page_of_pages, previewNumber, pageCount)
                    TextButton(onClick = { jumpOpen = true }, enabled = enabled && pageCount > 0,
                        modifier = Modifier.weight(1f).testTag("contents-jump-page").semantics {
                            contentDescription = jumpDescription
                            stateDescription = currentPosition
                        }) {
                        Text(if (pageCount > 0) stringResource(R.string.contents_page_counter, previewNumber, pageCount)
                            else stringResource(R.string.contents_go_to_page), maxLines = 1)
                    }
                }
                if (pageCount > 1) {
                    val sliderDescription = stringResource(R.string.contents_page_slider)
                    val positionDescription = stringResource(R.string.page_of_pages, previewNumber, pageCount)
                    Slider(
                        enabled = enabled,
                        value = previewPage.coerceIn(1f, pageCount.toFloat()),
                        onValueChange = { if (enabled && it.isFinite()) previewPage = it.coerceIn(1f, pageCount.toFloat()) },
                        onValueChangeFinished = {
                            val number = previewPage.roundToInt().coerceIn(1, pageCount)
                            if (enabled) state.pages.firstOrNull { it.pageIndex == number - 1 }?.let { onSelectPage(it.id) }
                        },
                        valueRange = 1f..pageCount.toFloat(),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("contents-page-slider").semantics {
                            contentDescription = sliderDescription
                            stateDescription = positionDescription
                        },
                    )
                }
                HorizontalDivider()
            }
        }
        Column(Modifier.fillMaxSize()) {
            if (pinned) controls()
            LazyVerticalGrid(
                columns = if (grid) GridCells.Adaptive(cell) else GridCells.Fixed(1),
                state = scroll,
                modifier = Modifier.fillMaxSize(),
            ) {
                fun pageItems(pages: List<PageEntity>) = items(pages, key = PageEntity::id) { page ->
                    if (grid) {
                        PageTile(page, state, actions, thumbnails, loadPagePreview, enabled)
                    } else {
                        ContentsPageRow(page, state, actions, thumbnails, loadPagePreview, enabled)
                    }
                }
                if (!pinned) item(span = { GridItemSpan(maxLineSpan) }) { controls() }
                if (bookmarksOnly && visiblePages.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { Text(stringResource(R.string.contents_no_bookmarks), modifier = Modifier.padding(16.dp).testTag("contents-no-bookmarks")) }
                }
                val unfiled = groups[null].orEmpty()
                if (unfiled.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { SectionHeader(stringResource(R.string.unfiled), null) }
                    pageItems(unfiled)
                }
                state.chapters.forEach { chapter ->
                    val chapterPages = groups[chapter.id].orEmpty()
                    if (bookmarksOnly && chapterPages.isEmpty()) return@forEach
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        SectionHeader(chapter.title, Color(chapter.colorArgb), onDelete = { deleteChapter = chapter }, enabled = enabled)
                    }
                    pageItems(chapterPages)
                }
            }
        }
    }
}

@Composable
private fun PageJumpDialog(pages: List<PageEntity>, initialPage: Int, onSelectPage: (String) -> Unit, enabled: Boolean, onDismiss: () -> Unit) {
    var input by rememberSaveable { mutableStateOf(initialPage.toString()) }
    val number = input.toIntOrNull()?.takeIf { it in 1..pages.size }
    val target = number?.let { value -> pages.firstOrNull { it.pageIndex == value - 1 } }
    val focus = remember { FocusRequester() }
    val go: () -> Unit = {
        val latestNumber = input.toIntOrNull()?.takeIf { it in 1..pages.size }
        pages.firstOrNull { enabled && latestNumber != null && it.pageIndex == latestNumber - 1 }?.let { page ->
            onDismiss()
            onSelectPage(page.id)
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.contents_go_to_page)) },
        text = {
            OutlinedTextField(
                enabled = enabled,
                value = input,
                onValueChange = { input = it.take(10) },
                label = { Text(stringResource(R.string.contents_page_number)) },
                supportingText = { Text(stringResource(R.string.contents_page_range, pages.size)) },
                isError = input.isNotEmpty() && target == null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { go() }),
                modifier = Modifier.fillMaxWidth().testTag("contents-page-number").focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = go, enabled = enabled && target != null, modifier = Modifier.testTag("contents-go-page")) {
                Text(stringResource(R.string.contents_go))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun SectionHeader(title: String, color: Color?, onDelete: (() -> Unit)? = null, enabled: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, top = 14.dp, end = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (color != null) Box(Modifier.padding(end = 8.dp).size(10.dp).background(color, RoundedCornerShape(5.dp)))
        Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        if (onDelete != null) TextButton(onClick = onDelete, enabled = enabled) { Text(stringResource(R.string.remove)) }
    }
}

/** A page preview whose ink is already an image, so scrolling the list does not read or trace strokes. */
private class PageThumbnail(val content: PagePreviewData, val ink: ImageBitmap?)

private fun thumbnailInk(page: PageEntity, strokes: List<StrokeEntity>, size: IntSize, minimumWidth: Float): ImageBitmap? {
    if (strokes.isEmpty() || size.width <= 0 || size.height <= 0) return null
    val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val scaleX = size.width.toFloat() / page.widthPoints
    val scaleY = size.height.toFloat() / page.heightPoints
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val path = android.graphics.Path()
    val input = StrokeInput()
    strokes.forEach { stroke ->
        val inputs = runCatching { InkCodec.decodeInputs(stroke.inputs) }.getOrNull() ?: return@forEach
        paint.color = stroke.colorArgb
        paint.strokeWidth = maxOf(stroke.size * scaleX, minimumWidth)
        path.rewind()
        repeat(inputs.size) { index ->
            inputs.populate(index, input)
            if (index == 0) path.moveTo(input.x * scaleX, input.y * scaleY) else path.lineTo(input.x * scaleX, input.y * scaleY)
        }
        canvas.drawPath(path, paint)
    }
    return bitmap.asImageBitmap()
}

/** The largest size inside [width] by [height] that keeps the page's proportions. */
private fun miniatureSize(page: PageEntity, width: Dp, height: Dp): DpSize {
    val point = minOf(width / page.widthPoints, height / page.heightPoints)
    return DpSize(point * page.widthPoints, point * page.heightPoints)
}

@Composable
private fun PageMiniature(
    page: PageEntity,
    paperSize: DpSize,
    revision: Long,
    thumbnails: MutableMap<Pair<String, Long>, PageThumbnail>,
    loadPreview: suspend (String) -> PagePreviewData,
) {
    val density = LocalDensity.current
    val pixels = with(density) { IntSize(paperSize.width.roundToPx(), paperSize.height.roundToPx()) }
    val textScale = paperSize.width / MINIATURE_WIDTH
    val strokeWidth = with(density) { 0.8.dp.toPx() }
    val key = page.id to revision
    val thumbnail by
        produceState(thumbnails[key], key, pixels) {
            thumbnails[key]?.let {
                value = it
                return@produceState
            }
            // The page being written on changes with every stroke; wait for a pause before drawing it again.
            if (value != null) delay(THUMBNAIL_REFRESH_DELAY_MS)
            val loaded = runCatching {
                val content = loadPreview(page.id)
                val ink = withContext(Dispatchers.Default) { thumbnailInk(page, content.strokes, pixels, strokeWidth) }
                PageThumbnail(content.copy(strokes = emptyList()), ink)
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            loaded?.let { thumbnails[key] = it }
            value = loaded
        }
    val preview = thumbnail?.content
    val description = stringResource(R.string.page_preview_description, page.pageIndex + 1)
    Surface(
        color = Color(0xFFFFFEFA),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFD5D7DC)),
        modifier =
            Modifier.size(paperSize).semantics {
                contentDescription = description
            },
    ) {
        Box {
            Canvas(Modifier.fillMaxSize()) {
                val scaleX = size.width / page.widthPoints
                val scaleY = size.height / page.heightPoints
                val paper = runCatching { PaperTemplate.valueOf(page.paper) }.getOrDefault(PaperTemplate.BLANK)
                val spacingX = 28f * scaleX
                val spacingY = 28f * scaleY
                val paperColor = Color(0xFFD9DBE0)
                when (paper) {
                    PaperTemplate.BLANK -> Unit
                    PaperTemplate.RULED -> {
                        var y = spacingY
                        while (y < size.height) {
                            drawLine(paperColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 0.5.dp.toPx())
                            y += spacingY
                        }
                    }
                    PaperTemplate.GRID -> {
                        var x = spacingX
                        while (x < size.width) {
                            drawLine(paperColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 0.4.dp.toPx())
                            x += spacingX
                        }
                        var y = spacingY
                        while (y < size.height) {
                            drawLine(paperColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 0.4.dp.toPx())
                            y += spacingY
                        }
                    }
                    PaperTemplate.DOT -> {
                        var y = spacingY
                        while (y < size.height) {
                            var x = spacingX
                            while (x < size.width) {
                                drawCircle(paperColor, radius = 0.7.dp.toPx(), center = Offset(x, y))
                                x += spacingX
                            }
                            y += spacingY
                        }
                    }
                }
                preview?.pdfBackground?.let { image ->
                    drawImage(
                        image = image,
                        dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                    )
                }
                preview?.elements.orEmpty().forEach { element ->
                    val kind = runCatching { ElementKind.valueOf(element.kind) }.getOrNull()
                    val color = if (kind == ElementKind.IMAGE) Color(0xFF9EACD1) else Color(0xFF707680)
                    drawRect(
                        color = color,
                        topLeft = Offset(element.x * scaleX, element.y * scaleY),
                        size = Size(element.width * scaleX, element.height * scaleY),
                        alpha = if (kind == ElementKind.IMAGE) 0.45f else 0.75f,
                        style = if (kind == ElementKind.IMAGE) androidx.compose.ui.graphics.drawscope.Fill else Stroke(0.7.dp.toPx()),
                    )
                }
                thumbnail?.ink?.let { drawImage(it) }
            }
            val text = preview?.blocks.orEmpty().joinToString("\n") { it.text.orEmpty() }.take(160)
            if (text.isNotEmpty()) {
                Text(
                    text = text,
                    color = Color(0xFF34363A),
                    fontSize = 3.5.sp * textScale,
                    lineHeight = 4.5.sp * textScale,
                    maxLines = 8,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier.fillMaxSize().padding(start = 4.dp, top = 5.dp, end = 4.dp, bottom = 5.dp),
                )
            }
            Text(
                "${page.pageIndex + 1}",
                fontSize = 7.sp,
                color = Color(0xFF696760),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 1.dp),
            )
        }
    }
}

@Composable
private fun ContentsPageRow(
    page: PageEntity,
    state: EditorUiState,
    actions: ContentsPageActions,
    thumbnails: MutableMap<Pair<String, Long>, PageThumbnail>,
    loadPagePreview: suspend (String) -> PagePreviewData,
    enabled: Boolean,
) {
    val current = state.selectedPage?.id == page.id
    Surface(
        onClick = { actions.select(page.id) },
        enabled = enabled,
        color = if (current) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp).testTag("page-thumbnail")
            .semantics { selected = current },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, top = 6.dp, end = 4.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(MINIATURE_WIDTH, MINIATURE_HEIGHT), contentAlignment = Alignment.Center) {
                PageMiniature(
                    page = page,
                    paperSize = miniatureSize(page, MINIATURE_WIDTH, MINIATURE_HEIGHT),
                    revision = page.updatedAt,
                    thumbnails = thumbnails,
                    loadPreview = loadPagePreview,
                )
            }
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(
                    page.title ?: stringResource(R.string.page_number, page.pageIndex + 1),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                )
                if (!page.title.isNullOrBlank()) {
                    Text(
                        stringResource(R.string.page_position, page.pageIndex + 1),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            BookmarkButton(page, enabled, actions.bookmark, Modifier.testTag("contents-bookmark"))
            PageActionsMenu(page, state, actions, enabled)
        }
    }
}

/** A large preview, for finding a page by its look instead of its title. */
@Composable
private fun PageTile(
    page: PageEntity,
    state: EditorUiState,
    actions: ContentsPageActions,
    thumbnails: MutableMap<Pair<String, Long>, PageThumbnail>,
    loadPagePreview: suspend (String) -> PagePreviewData,
    enabled: Boolean,
) {
    val current = state.selectedPage?.id == page.id
    Surface(
        onClick = { actions.select(page.id) },
        enabled = enabled,
        color = if (current) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(4.dp).testTag("page-thumbnail").semantics { selected = current },
    ) {
        Column(Modifier.padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // Every tile reserves the same height, so rows with landscape pages stay aligned.
            Box(Modifier.size(TILE_WIDTH, TILE_HEIGHT), contentAlignment = Alignment.Center) {
                PageMiniature(
                    page = page,
                    paperSize = miniatureSize(page, TILE_WIDTH, TILE_HEIGHT),
                    revision = page.updatedAt,
                    thumbnails = thumbnails,
                    loadPreview = loadPagePreview,
                )
            }
            Text(
                page.title ?: stringResource(R.string.page_number, page.pageIndex + 1),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 6.dp, top = 6.dp, end = 6.dp),
            )
            Row {
                BookmarkButton(page, enabled, actions.bookmark, Modifier.testTag("contents-bookmark"))
                PageActionsMenu(page, state, actions, enabled)
            }
        }
    }
}

@Composable
private fun PageActionsMenu(page: PageEntity, state: EditorUiState, actions: ContentsPageActions, enabled: Boolean) {
    val pageIndex = state.pages.indexOfFirst { it.id == page.id }
    var menu by remember { mutableStateOf(false) }
    val description = stringResource(R.string.page_actions, page.pageIndex + 1)

    @Composable
    fun Action(label: Int, available: Boolean, onClick: () -> Unit) {
        DropdownMenuItem(
            enabled = enabled && available,
            text = { Text(stringResource(label)) },
            onClick = {
                menu = false
                onClick()
            },
        )
    }

    Box {
        IconButton(onClick = { menu = true }, enabled = enabled) {
            Icon(painterResource(R.drawable.ic_more_vert), description)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            Action(R.string.rename_page, true) { actions.rename(page) }
            Action(R.string.move_to_chapter, true) { actions.assign(page) }
            Action(R.string.move_page_earlier, pageIndex > 0) { actions.move(page.id, -1) }
            Action(R.string.move_page_later, pageIndex in 0 until state.pages.lastIndex) { actions.move(page.id, 1) }
            Action(R.string.duplicate_page, true) { actions.duplicate(page.id) }
            if (state.pages.size > 1) Action(R.string.delete_page, true) { actions.delete(page) }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun NameDialog(
    title: String,
    initial: String,
    allowEmpty: Boolean,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    maxLength: Int = 160,
    enabled: Boolean = true,
) {
    val value = rememberTextFieldState(initial)
    val focusRequester = remember { FocusRequester() }
    val canSave = enabled && (allowEmpty || value.text.isNotBlank())
    LaunchedEffect(enabled) { if (enabled) focusRequester.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                state = value,
                enabled = enabled,
                inputTransformation = InputTransformation.maxLength(maxLength),
                label = { Text(title) },
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
                onKeyboardAction = { if (canSave) onSave(value.text.toString()) },
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).testTag("name-dialog-input"),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(value.text.toString()) }, enabled = canSave) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun MovePageDialog(
    chapters: List<ChapterEntity>,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit,
    enabled: Boolean = true,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.move_to_chapter)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                item {
                    TextButton(onClick = { onSelect(null) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.unfiled))
                    }
                }
                items(chapters, key = ChapterEntity::id) { chapter ->
                    TextButton(
                        onClick = { onSelect(chapter.id) },
                        enabled = enabled,
                        modifier = Modifier.fillMaxWidth().testTag("move-chapter-option"),
                    ) {
                        Text(chapter.title)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
