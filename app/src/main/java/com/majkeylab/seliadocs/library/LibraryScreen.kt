package com.majkeylab.seliadocs.library

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.Collator
import java.time.ZonedDateTime
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.majkeylab.seliadocs.R
import com.majkeylab.seliadocs.data.CoverColor
import com.majkeylab.seliadocs.data.CoverPattern
import com.majkeylab.seliadocs.data.NotebookEntity
import com.majkeylab.seliadocs.data.SEARCH_QUERY_MAX_LENGTH
import com.majkeylab.seliadocs.settings.AppSettings
import com.majkeylab.seliadocs.ui.coverColorValue
import com.majkeylab.seliadocs.ui.NotebookPreview
import com.majkeylab.seliadocs.ui.templateLabel

private enum class LibraryOrder(val label: Int) {
    PINNED(R.string.sort_favorite),
    RECENT(R.string.sort_recent),
    TITLE(R.string.sort_name),
}

@Composable
internal fun LibraryScreen(
    viewModel: LibraryViewModel,
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onOpenNotebook: (String) -> Unit,
    onOpenPage: (notebookId: String, pageId: String) -> Unit,
    onSettings: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    var favorites by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(viewModel, settings.imageOcr, favorites) {
        viewModel.setSearchOptions(settings.imageOcr, favorites)
    }
    var order by rememberSaveable { mutableStateOf(LibraryOrder.PINNED) }
    val visible = remember(state.notebooks, favorites, order, state.trash) {
        val books = if (favorites && !state.trash) state.notebooks.filter { it.favorite } else state.notebooks
        when (order) {
            LibraryOrder.PINNED -> books
            LibraryOrder.RECENT -> books.sortedByDescending { it.updatedAt }
            LibraryOrder.TITLE -> {
                val collator = Collator.getInstance().apply { strength = Collator.SECONDARY }
                books.sortedWith { a, b -> collator.compare(a.title, b.title) }
            }
        }
    }
    val pageMatches = remember(state.pageMatches, favorites) {
        if (favorites) state.pageMatches.filter(LibraryPageMatch::favorite) else state.pageMatches
    }
    var createOpen by rememberSaveable { mutableStateOf(false) }
    var starterTemplate by rememberSaveable { mutableStateOf<NotebookTemplate?>(null) }
    var renameTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    val renameTarget = state.notebooks.firstOrNull { it.id == renameTargetId }
    var deleteTarget by remember { mutableStateOf<NotebookEntity?>(null) }
    var actionTarget by remember { mutableStateOf<NotebookEntity?>(null) }

    val createdId by viewModel.createdNotebook.collectAsStateWithLifecycle()
    LaunchedEffect(visible, createdId) {
        val id = createdId ?: return@LaunchedEffect
        val index = visible.indexOfFirst { it.id == id }
        if (index >= 0) {
            gridState.scrollToItem(index)
            viewModel.notebookShown(id)
        }
    }

    if (createOpen) {
        CreateNotebookDialog(
            defaults = starterTemplate?.let {
                settings.copy(
                    defaultCoverColor = it.coverColor,
                    defaultCoverPattern = it.coverPattern,
                    defaultPaper = it.paper,
                    defaultOrientation = it.orientation,
                )
            } ?: settings,
            onDismiss = { createOpen = false },
            onCreate = {
                favorites = false
                viewModel.createNotebook(it)
                createOpen = false
            },
        )
    }
    renameTarget?.let { notebook ->
        RenameNotebookDialog(
            notebook = notebook,
            onDismiss = { renameTargetId = null },
            onRename = { title ->
                viewModel.renameNotebook(notebook.id, title)
                renameTargetId = null
            },
        )
    }
    deleteTarget?.let { notebook ->
        DeleteNotebookDialog(
            onDismiss = { deleteTarget = null },
            onDelete = {
                viewModel.deleteNotebook(notebook)
                deleteTarget = null
            },
        )
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                LibraryTopBar(
                    state = state,
                    onQueryChange = { viewModel.setQuery(it); gridState.requestScrollToItem(0) },
                    onTrashChange = { viewModel.setTrash(it); gridState.requestScrollToItem(0) },
                    onPdfSearch = viewModel::togglePdfSearch,
                    onEnableRecognition = { onUpdateSettings { it.copy(imageOcr = true) } },
                    onCreate = { starterTemplate = null; createOpen = true },
                    onSettings = onSettings,
                    favorites = favorites,
                    onFilter = { favorites = it; gridState.requestScrollToItem(0) },
                    order = order,
                    onOrder = {
                        if (order != it) {
                            order = it
                            gridState.requestScrollToItem(0)
                        }
                    },
                    list = settings.libraryList,
                    onViewChange = { onUpdateSettings { it.copy(libraryList = !it.libraryList) } },
                )
            },
            floatingActionButton = {
                if (!state.trash && state.query.isBlank()) {
                    val description = stringResource(R.string.new_notebook)
                    FloatingActionButton(
                        onClick = { starterTemplate = null; createOpen = true },
                        modifier = Modifier.semantics { contentDescription = description },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(painterResource(R.drawable.ic_add), null)
                            Spacer(Modifier.width(6.dp))
                            Text(description, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            },
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                if (visible.isEmpty() && pageMatches.isEmpty()) {
                    if (state.loaded && !state.trash && state.query.isBlank() && !favorites && !state.failed) {
                        StarterShelf(modifier = Modifier.align(Alignment.TopCenter)) {
                            starterTemplate = it
                            createOpen = true
                        }
                    } else if (
                        state.loaded && !state.searchingPages && !state.pageSearchFailed &&
                        !state.pdf.pending && !state.pdf.failed && !state.pdf.more
                    ) {
                        EmptyLibrary(state, favorites, modifier = Modifier.align(Alignment.Center))
                    }
                } else {
                    val columns =
                        if (settings.libraryList || LocalDensity.current.fontScale * settings.interfaceTextScale >= 1.5f) {
                            GridCells.Fixed(1)
                        } else {
                            GridCells.Adaptive(148.dp)
                        }
                    LazyVerticalGrid(
                        columns = columns,
                        state = gridState,
                        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 96.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(visible, key = NotebookEntity::id) { notebook ->
                            NotebookCover(
                                notebook = notebook,
                                details = notebookDetails(notebook, state.pageCounts[notebook.id]),
                                list = settings.libraryList,
                                effects = settings.paperEffects,
                                onOpen = { onOpenNotebook(notebook.id) },
                                onActions = { actionTarget = notebook },
                            )
                        }
                        if (pageMatches.isNotEmpty()) {
                            item(key = "page-matches", span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    stringResource(R.string.inside_notebooks),
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.padding(top = 4.dp).semantics { heading() },
                                )
                            }
                            items(
                                pageMatches,
                                key = { "page-${it.pageId}" },
                                span = { GridItemSpan(maxLineSpan) },
                            ) { match ->
                                PageMatchRow(match) {
                                    scope.launch {
                                        if (viewModel.canOpen(match)) onOpenPage(match.notebookId, match.pageId)
                                    }
                                }
                            }
                            if (state.morePages) {
                                item(key = "more-pages", span = { GridItemSpan(maxLineSpan) }) {
                                    TextButton(onClick = viewModel::morePages, modifier = Modifier.fillMaxWidth()) {
                                        Text(stringResource(R.string.more_page_matches))
                                    }
                                }
                            }
                        }
                    }
                }
                if (state.failed || state.pageSearchFailed) {
                    Text(
                        text = stringResource(if (state.failed) R.string.library_error else R.string.search_failed),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(20.dp),
                    )
                }
            }
        }
        actionTarget?.let { notebook ->
            NotebookActionSheet(
                notebook = notebook,
                trash = state.trash,
                onDismiss = { actionTarget = null },
                onRename = {
                    actionTarget = null
                    renameTargetId = notebook.id
                },
                onFavorite = {
                    actionTarget = null
                    viewModel.setFavorite(notebook.id, !notebook.favorite)
                },
                onTrash = {
                    actionTarget = null
                    viewModel.setTrashed(notebook.id, true)
                },
                onRestore = {
                    actionTarget = null
                    viewModel.setTrashed(notebook.id, false)
                },
                onDelete = {
                    actionTarget = null
                    deleteTarget = notebook
                },
            )
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun LibraryTopBar(
    state: LibraryUiState,
    onQueryChange: (String) -> Unit,
    onTrashChange: (Boolean) -> Unit,
    onPdfSearch: () -> Unit,
    onEnableRecognition: () -> Unit,
    onCreate: () -> Unit,
    onSettings: () -> Unit,
    favorites: Boolean,
    onFilter: (Boolean) -> Unit,
    order: LibraryOrder,
    onOrder: (LibraryOrder) -> Unit,
    list: Boolean,
    onViewChange: () -> Unit,
) {
    var sortOpen by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        TopAppBar(
            modifier = Modifier.testTag("library-top-bar"),
            title = {
                Text(
                    text = stringResource(if (state.trash) R.string.trash else R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("library-top-bar-title"),
                )
            },
            actions = {
                TextButton(onClick = { onTrashChange(!state.trash) }) {
                    Text(stringResource(if (state.trash) R.string.active_notebooks else R.string.trash))
                }
                TextButton(onClick = onSettings) { Text(stringResource(R.string.settings)) }
            },
        )
        OutlinedTextField(
            value = state.query,
            onValueChange = onQueryChange,
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
            trailingIcon = if (state.query.isEmpty()) null else {
                {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.clear_query))
                    }
                }
            },
            shape = RoundedCornerShape(18.dp),
            placeholder = { Text(stringResource(if (state.trash) R.string.search_notebooks else R.string.search_library)) },
            supportingText = if (state.trash || state.query.isBlank()) null else {
                {
                    val hint = when {
                        state.query.trim().length < PAGE_SEARCH_MIN_LENGTH ->
                            stringResource(R.string.search_pages_minimum, PAGE_SEARCH_MIN_LENGTH)
                        state.query.trim().length > SEARCH_QUERY_MAX_LENGTH ->
                            stringResource(R.string.search_pages_maximum, SEARCH_QUERY_MAX_LENGTH)
                        state.pdf.limited && !state.pdf.present -> stringResource(R.string.search_no_images)
                        state.pdf.present -> stringResource(when (state.pdf.mode) {
                            PdfSearchMode.NEEDS_RECOGNITION -> R.string.pdf_search_needs_recognition
                            PdfSearchMode.TEXT_ONLY -> R.string.pdf_search_text_only
                            PdfSearchMode.TEXT_AND_SCANS -> R.string.search_pages_pdf_scope
                        })
                        else -> stringResource(R.string.search_pages_scope)
                    }
                    Text(hint)
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("library-search"),
        )
        if (state.pdf.present || state.pdf.limited || state.pdf.failed) {
            PdfSearchControl(state.pdf, onPdfSearch, onEnableRecognition)
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                if (!state.trash) FilterChip(
                    selected = favorites,
                    onClick = { onFilter(!favorites) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_star), null, Modifier.size(18.dp)) },
                    label = { Text(stringResource(R.string.only_favorites), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.testTag("favorites-filter"),
                )
            }
            if (!state.trash && state.query.isNotBlank()) {
                IconButton(onClick = onCreate) {
                    Icon(painterResource(R.drawable.ic_add), stringResource(R.string.new_notebook))
                }
            }
            Box {
                IconButton(onClick = { sortOpen = true }) {
                    Icon(painterResource(R.drawable.ic_sort), stringResource(R.string.sort_books))
                }
                DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                    LibraryOrder.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(stringResource(option.label)) },
                            modifier = Modifier.semantics { selected = option == order },
                            leadingIcon = { androidx.compose.material3.RadioButton(selected = option == order, onClick = null) },
                            onClick = { sortOpen = false; onOrder(option) },
                        )
                    }
                }
            }
            IconButton(onClick = onViewChange, modifier = Modifier.testTag("library-layout")) {
                Icon(
                    painterResource(if (list) R.drawable.ic_grid_view else R.drawable.ic_list_view),
                    stringResource(if (list) R.string.view_grid else R.string.view_list),
                )
            }
        }
    }
}

@Composable
private fun StarterShelf(modifier: Modifier, onChoose: (NotebookTemplate) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(144.dp),
        modifier = modifier.widthIn(max = 800.dp).fillMaxWidth(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 100.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                stringResource(R.string.start_with_template),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
        }
        items(NotebookTemplate.entries, key = { it.name }) { template ->
            val label = templateLabel(template)
            Column(
                Modifier.clip(MaterialTheme.shapes.medium)
                    .clickable(role = Role.Button) { onChoose(template) }.padding(vertical = 8.dp)
                    .testTag("start-${template.name}"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NotebookPreview(
                    coverColor = template.coverColor,
                    coverPattern = template.coverPattern,
                    paper = template.paper,
                    orientation = template.orientation,
                    title = null,
                    compact = true,
                    modifier = Modifier.fillMaxWidth().height(104.dp),
                )
                Text(label, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun EmptyLibrary(state: LibraryUiState, favorites: Boolean, modifier: Modifier = Modifier) {
    val titlesOnly = state.trash || state.query.trim().length !in PAGE_SEARCH_MIN_LENGTH..SEARCH_QUERY_MAX_LENGTH
    val title = when {
        state.pdf.limited -> R.string.no_matching_searchable_text
        state.query.isNotBlank() -> if (titlesOnly) R.string.no_matching_notebooks else R.string.no_matching_pages
        state.trash -> R.string.trash_empty
        favorites -> R.string.no_favorites
        else -> R.string.no_notebooks
    }
    val hint = when {
        state.query.isNotBlank() ->
            if (titlesOnly) R.string.no_matching_notebooks_hint else R.string.no_matching_pages_hint
        state.trash -> R.string.trash_empty_hint
        favorites -> R.string.no_favorites_hint
        else -> R.string.no_notebooks_hint
    }
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            painterResource(when {
                state.query.isNotBlank() -> R.drawable.ic_search
                state.trash -> R.drawable.ic_trash
                favorites -> R.drawable.ic_star
                else -> R.drawable.ic_notebook
            }),
            null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(hint),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun notebookDetails(notebook: NotebookEntity, pageCount: Int?): String {
    val date = lastEditedDate(notebook.updatedAt, ZonedDateTime.now()) ?: stringResource(R.string.edited_today)
    if (pageCount == null) return date
    val pages = pluralStringResource(R.plurals.backup_page_count, pageCount, pageCount)
    return stringResource(R.string.notebook_details, pages, date)
}

@Composable
private fun PdfSearchControl(pdf: PdfSearch, onSearch: () -> Unit, onEnableRecognition: () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (pdf.failed || pdf.pending || (pdf.more && pdf.mode != PdfSearchMode.NEEDS_RECOGNITION)) {
            TextButton(onClick = onSearch, modifier = Modifier.heightIn(min = 48.dp).testTag("library-pdf-search")) {
                Text(when {
                    pdf.pending -> stringResource(R.string.search_pdf_stop, pdf.checked)
                    pdf.failed && !pdf.more -> stringResource(R.string.retry)
                    pdf.checked > 0 -> stringResource(R.string.search_pdf_next, pdf.checked)
                    pdf.mode == PdfSearchMode.TEXT_ONLY -> stringResource(R.string.pdf_search_embedded)
                    else -> stringResource(R.string.search_pdf_start)
                })
            }
        } else if (pdf.checked > 0) {
            Text(stringResource(R.string.search_pdf_done, pdf.checked, pdf.hits.size), style = MaterialTheme.typography.bodySmall)
        }
        if (pdf.limited && !pdf.pending) {
            var confirm by remember(pdf.term) { mutableStateOf(false) }
            TextButton(onClick = { confirm = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.pdf_search_setup))
            }
            if (confirm) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    title = { Text(stringResource(R.string.pdf_enable_recognition_title)) },
                    text = {
                        Text(
                            stringResource(R.string.pdf_enable_recognition_body),
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = { confirm = false; onEnableRecognition() }) {
                            Text(stringResource(R.string.pdf_enable_recognition))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) }
                    },
                )
            }
        }
        if (pdf.failed) Text(
            stringResource(R.string.search_pdf_incomplete),
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun PageMatchRow(match: LibraryPageMatch, onOpen: () -> Unit) {
    val marked = SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
    val snippet = remember(match.snippet, marked) {
        buildAnnotatedString {
            append(match.snippet.text)
            match.snippet.match?.let { addStyle(marked, it.first, it.last + 1) }
        }
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onOpen)
            .testTag("library-page-match")
            .heightIn(min = 56.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            Modifier.size(6.dp, 40.dp),
            color = notebookCoverColor(match.coverColor),
            shape = RoundedCornerShape(3.dp),
        ) {}
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    match.notebookTitle, Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.page_number, match.pageIndex + 1),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Text(snippet, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun NotebookCover(
    notebook: NotebookEntity,
    details: String,
    list: Boolean,
    effects: Boolean,
    onOpen: () -> Unit,
    onActions: () -> Unit,
) {
    val openDescription = stringResource(R.string.open_notebook, notebook.title)
    val actionsDescription = stringResource(R.string.notebook_actions, notebook.title)
    val open = Modifier.clickable(role = Role.Button, onClick = onOpen).semantics {
        contentDescription = openDescription
        stateDescription = details
    }
    val menu: @Composable () -> Unit = {
        IconButton(onClick = onActions) {
            Icon(painterResource(R.drawable.ic_more_vert), actionsDescription)
        }
    }
    if (list) {
        Row(Modifier.fillMaxWidth().then(open).heightIn(min = 68.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(
                Modifier.size(42.dp, 56.dp),
                color = notebookCoverColor(notebook.coverColor),
                shape = RoundedCornerShape(5.dp),
            ) {
                CoverPatternOverlay(notebook.coverPattern, Modifier.fillMaxSize())
                Icon(painterResource(R.drawable.ic_notebook), null, Modifier.padding(9.dp), tint = Color(0xFF202124))
            }
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(
                    notebook.title,
                    style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    details,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (notebook.favorite) Icon(painterResource(R.drawable.ic_star), null, tint = MaterialTheme.colorScheme.primary)
            menu()
        }
        return
    }
    Surface(
        color = notebookCoverColor(notebook.coverColor),
        contentColor = Color(0xFF202124),
        shape = RoundedCornerShape(topStart = 5.dp, bottomStart = 5.dp, topEnd = 14.dp, bottomEnd = 14.dp),
        shadowElevation = if (effects) 3.dp else 0.dp,
        modifier = Modifier.fillMaxWidth().aspectRatio(0.78f),
    ) {
        Box(open) {
            CoverPatternOverlay(notebook.coverPattern, Modifier.fillMaxSize())
            if (effects) NotebookBinding(Modifier.align(Alignment.CenterStart).width(22.dp).fillMaxHeight())
            Column(modifier = Modifier.padding(start = if (effects) 25.dp else 12.dp, end = 4.dp, bottom = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (notebook.favorite) Icon(painterResource(R.drawable.ic_star), null, Modifier.size(22.dp))
                    Spacer(Modifier.weight(1f))
                    menu()
                }
                Spacer(Modifier.weight(1f))
                Surface(
                    color = Color(0xFFFDFBF7),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth().padding(end = 6.dp).heightIn(min = 66.dp),
                ) {
                    Column(Modifier.padding(horizontal = 9.dp, vertical = 9.dp)) {
                        Text(
                            text = notebook.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = details,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF5E5A54),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun NotebookActionSheet(
    notebook: NotebookEntity,
    trash: Boolean,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onFavorite: () -> Unit,
    onTrash: () -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag("notebook-actions-sheet"),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            Text(
                text = notebook.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
            if (trash) {
                ActionButton(R.string.restore, onRestore)
                ActionButton(R.string.delete_permanently, onDelete)
            } else {
                ActionButton(R.string.rename, onRename)
                ActionButton(
                    if (notebook.favorite) R.string.remove_favorite else R.string.favorite,
                    onFavorite,
                )
                ActionButton(R.string.move_to_trash, onTrash)
            }
            ActionButton(R.string.cancel, onDismiss)
        }
    }
}

@Composable
private fun ActionButton(label: Int, onClick: () -> Unit) {
    val icon = when (label) {
        R.string.restore -> R.drawable.ic_undo
        R.string.delete_permanently, R.string.move_to_trash -> R.drawable.ic_trash
        R.string.rename -> R.drawable.ic_pencil
        R.string.favorite, R.string.remove_favorite -> R.drawable.ic_star
        else -> R.drawable.ic_close
    }
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Icon(painterResource(icon), null)
        Spacer(Modifier.width(14.dp))
        Text(stringResource(label), Modifier.weight(1f))
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun RenameNotebookDialog(
    notebook: NotebookEntity,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    val title = rememberTextFieldState(notebook.title)
    val fallback = stringResource(R.string.untitled_notebook)
    val nameDescription = stringResource(R.string.notebook_name)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rename)) },
        text = {
            OutlinedTextField(
                state = title,
                inputTransformation = InputTransformation.maxLength(120),
                label = { Text(stringResource(R.string.notebook_name)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                modifier =
                    Modifier.fillMaxWidth().semantics {
                        contentDescription = nameDescription
                    },
            )
        },
        confirmButton = {
            TextButton(onClick = { onRename(normalizeTitle(title.text.toString(), fallback)) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun DeleteNotebookDialog(onDismiss: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_notebook_title)) },
        text = { Text(stringResource(R.string.delete_notebook_message)) },
        confirmButton = {
            TextButton(onClick = onDelete) { Text(stringResource(R.string.delete)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun NotebookBinding(modifier: Modifier) {
    Canvas(modifier) {
        drawRect(Color.Black.copy(alpha = 0.07f))
        val count = (size.height / 26.dp.toPx()).toInt().coerceIn(5, 14)
        repeat(count) { index ->
            val y = size.height * (index + 0.5f) / count
            val hole = androidx.compose.ui.geometry.Offset(13.dp.toPx(), y)
            drawCircle(Color(0x80212121), 4.dp.toPx(), hole)
            drawLine(Color(0xFFFDFBF7), androidx.compose.ui.geometry.Offset(0f, y), hole, 3.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
private fun CoverPatternOverlay(patternValue: String, modifier: Modifier) {
    val pattern = runCatching { CoverPattern.valueOf(patternValue) }.getOrDefault(CoverPattern.SOLID)
    Canvas(modifier) {
        when (pattern) {
            CoverPattern.SOLID -> Unit
            CoverPattern.BAND ->
                drawRect(
                    color = Color.White.copy(alpha = 0.16f),
                    topLeft = androidx.compose.ui.geometry.Offset(size.width * 0.58f, 0f),
                    size = androidx.compose.ui.geometry.Size(size.width * 0.16f, size.height),
                )
            CoverPattern.CORNERS -> {
                drawCircle(
                    color = Color(0xFFE9A092).copy(alpha = 0.55f),
                    radius = size.minDimension * 0.22f,
                    center = androidx.compose.ui.geometry.Offset(size.width, 0f),
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.16f),
                    radius = size.minDimension * 0.18f,
                    center = androidx.compose.ui.geometry.Offset(0f, size.height),
                )
            }
            CoverPattern.GRID -> {
                val spacing = 22.dp.toPx()
                var x = spacing
                while (x < size.width) {
                    drawLine(Color.White.copy(alpha = 0.14f), start = androidx.compose.ui.geometry.Offset(x, 0f), end = androidx.compose.ui.geometry.Offset(x, size.height))
                    x += spacing
                }
                var y = spacing
                while (y < size.height) {
                    drawLine(Color.White.copy(alpha = 0.14f), start = androidx.compose.ui.geometry.Offset(0f, y), end = androidx.compose.ui.geometry.Offset(size.width, y))
                    y += spacing
                }
            }
        }
    }
}

private fun notebookCoverColor(value: String): Color =
    coverColorValue(
        runCatching { CoverColor.valueOf(value) }.getOrDefault(CoverColor.PERIWINKLE),
    )
