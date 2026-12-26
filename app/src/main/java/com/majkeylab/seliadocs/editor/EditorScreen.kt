package com.majkeylab.seliadocs.editor

import android.app.Application
import android.net.Uri
import android.os.Bundle
import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.majkeylab.seliadocs.R
import com.majkeylab.seliadocs.data.ElementKind
import com.majkeylab.seliadocs.data.TEXT_ELEMENT_MAX_LENGTH
import com.majkeylab.seliadocs.documents.WORD_DOCUMENT_MIME
import com.majkeylab.seliadocs.documents.POWERPOINT_MIME
import com.majkeylab.seliadocs.recognition.InkMathCandidate
import com.majkeylab.seliadocs.recognition.InkTextRecognizer
import com.majkeylab.seliadocs.recognition.RecognitionLanguage
import com.majkeylab.seliadocs.recognition.RecognitionModelManager
import com.majkeylab.seliadocs.settings.AppSettings
import com.majkeylab.seliadocs.settings.ToolDock
import com.majkeylab.seliadocs.settings.DefaultTool
import com.majkeylab.seliadocs.settings.HIGHLIGHTER_WIDTH_RANGE
import com.majkeylab.seliadocs.settings.PEN_WIDTH_RANGE
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.asStateFlow

internal enum class SeliaWindowClass { COMPACT, MEDIUM, EXPANDED }

internal fun seliaWindowClass(widthDp: Int): SeliaWindowClass =
    when {
        widthDp >= 840 -> SeliaWindowClass.EXPANDED
        widthDp >= 600 -> SeliaWindowClass.MEDIUM
        else -> SeliaWindowClass.COMPACT
    }

internal data class PageTextDraft(val pageId: String, val value: TextFieldValue)

internal data class InlineTextDraft(
    val pageId: String,
    val elementId: String?,
    val origin: CanvasPoint?,
    val text: String,
)

private fun InlineTextDraft.isValid(): Boolean =
    pageId.isNotBlank() && (elementId == null || elementId.isNotBlank()) &&
        text.length <= TEXT_ELEMENT_MAX_LENGTH &&
        (origin == null || (origin.x.isFinite() && origin.y.isFinite()))

internal enum class EditorCloseIntent { BACK, SETTINGS }

internal sealed interface EditorAction {
    sealed interface NotebookExport : EditorAction
    data class WorkspaceSave(val requestId: Long) : EditorAction
    data class OpenSearchResult(val result: NotebookSearchResult) : EditorAction
    data class Close(val intent: EditorCloseIntent) : EditorAction
    data class SelectTool(val tool: EditorTool) : EditorAction
    data class EditText(val draft: InlineTextDraft) : EditorAction
    data class SelectPage(val pageId: String) : EditorAction
    data class OpenSource(val elementId: String) : EditorAction
    data class DuplicatePage(val pageId: String) : EditorAction
    data class DeletePage(val pageId: String) : EditorAction
    data class MovePage(val pageId: String, val offset: Int) : EditorAction
    data class ImportPdf(val uri: Uri) : EditorAction
    data class ExportPdf(val uri: Uri) : NotebookExport
    data class ImportWordText(val uri: Uri) : EditorAction
    data class ImportPowerPoint(val uri: Uri) : EditorAction
    data class ImportPlainText(val uri: Uri) : EditorAction
    data class ExportWordText(val uri: Uri) : NotebookExport
    data class ImportImage(val pageId: String, val uri: Uri, val ocr: Boolean) : EditorAction
    data object AddText : EditorAction
    data object FinishText : EditorAction
    data object Search : EditorAction
    data object AddPage : EditorAction
    data object PreviousPage : EditorAction
    data object NextPage : EditorAction
    data object Undo : EditorAction
    data object Redo : EditorAction
}

internal data class EditorActionState(
    val pending: EditorAction? = null,
    val deferredClose: EditorAction.Close? = null,
    val deferredWorkspace: EditorAction.WorkspaceSave? = null,
    val saving: Boolean = false,
    val ready: Boolean = false,
    val executing: EditorAction? = null,
) {
    val busy: Boolean
        get() = pending != null || executing != null
}

internal data class EditorCloseState(
    val intent: EditorCloseIntent? = null,
    val completed: Boolean = false,
) {
    val closing: Boolean
        get() = intent != null
}

internal class EditorSessionHolder(savedStateHandle: SavedStateHandle = SavedStateHandle()) : ViewModel(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    private var sessionKey: String? = null
    var sessionEpoch = 0L
        private set
    private var draft: PageTextDraft? = null
    private val mutableActionState = MutableStateFlow(EditorActionState())
    val actionState = mutableActionState.asStateFlow()
    private val mutableInlineTextDraft = MutableStateFlow<InlineTextDraft?>(null)
    val inlineTextDraft = mutableInlineTextDraft.asStateFlow()
    var inlineInsertionId: String? = null
        private set
    private val mutableCloseState = MutableStateFlow(EditorCloseState())
    val closeState = mutableCloseState.asStateFlow()
    val workspaceSaveResult = MutableStateFlow<Pair<Long, Boolean>?>(null)
    val selectedPage = MutableStateFlow<String?>(null)
    private val viewports = LinkedHashMap<String, PageViewport>()

    init {
        runCatching {
            val saved = savedStateHandle.get<Bundle>("editor-session") ?: return@runCatching
            val key = requireNotNull(saved.getString("sessionKey")).also { require(it.isNotBlank()) }
            val restoredPage = if (saved.containsKey("selectedPageId")) {
                requireNotNull(saved.getString("selectedPageId")).also { require(it.isNotBlank()) }
            } else null
            val restored = if (listOf("pageId", "elementId", "origin", "text", "insertionId").any(saved::containsKey)) {
                InlineTextDraft(
                    pageId = requireNotNull(saved.getString("pageId")),
                    elementId = if (saved.containsKey("elementId")) requireNotNull(saved.getString("elementId")) else null,
                    origin = if (saved.containsKey("origin")) {
                        val coordinates = requireNotNull(saved.getFloatArray("origin"))
                        require(coordinates.size == 2)
                        CanvasPoint(coordinates[0], coordinates[1])
                    } else null,
                    text = requireNotNull(saved.getString("text")),
                ).also { require(it.isValid()) }
            } else null
            val insertionId = if (restored != null && restored.elementId == null) {
                if (saved.containsKey("insertionId")) {
                    requireNotNull(saved.getString("insertionId")).also { require(it.isNotBlank()) }
                } else UUID.randomUUID().toString()
            } else null
            sessionKey = key
            selectedPage.value = restoredPage
            inlineInsertionId = insertionId
            mutableInlineTextDraft.value = restored
        }
        savedStateHandle.setSavedStateProvider("editor-session") {
            Bundle().apply {
                putString("sessionKey", sessionKey)
                selectedPage.value?.let { putString("selectedPageId", it) }
                mutableInlineTextDraft.value?.let { inline ->
                    putString("pageId", inline.pageId)
                    inline.elementId?.let { putString("elementId", it) }
                    inlineInsertionId?.let { putString("insertionId", it) }
                    inline.origin?.let { putFloatArray("origin", floatArrayOf(it.x, it.y)) }
                    putString("text", inline.text)
                }
            }
        }
    }

    fun viewportFor(pageId: String?): PageViewport = viewports[pageId] ?: PageViewport()

    fun rememberViewport(pageId: String, viewport: PageViewport) {
        viewports.remove(pageId)
        viewports[pageId] = viewport
        while (viewports.size > 16) viewports.remove(viewports.keys.first())
    }

    @Synchronized
    fun prepare(key: String) {
        if (sessionKey == null) {
            sessionKey = key
            return
        }
        if (sessionKey == key) return
        sessionEpoch++
        viewModelStore.clear()
        sessionKey = key
        draft = null
        mutableActionState.value = EditorActionState()
        clearInlineText()
        mutableCloseState.value = EditorCloseState()
        workspaceSaveResult.value = null
        selectedPage.value = null
        viewports.clear()
    }

    @Synchronized
    fun acceptDraft(pageId: String, value: TextFieldValue): Boolean {
        if (mutableCloseState.value.closing || mutableActionState.value.busy) return false
        draft = PageTextDraft(pageId, value)
        return true
    }

    @Synchronized
    fun beginClose(intent: EditorCloseIntent): Boolean {
        if (mutableCloseState.value.closing) return false
        mutableCloseState.value = EditorCloseState(intent = intent)
        return true
    }

    @Synchronized
    fun latestDraft(validPageIds: Set<String>): PageTextDraft? {
        val current = draft ?: return null
        if (current.pageId in validPageIds) return current
        draft = null
        return null
    }

    @Synchronized
    fun draftFor(pageId: String?): TextFieldValue? = draft?.takeIf { it.pageId == pageId }?.value

    @Synchronized
    fun beginInlineText(draft: InlineTextDraft): Boolean {
        if (mutableCloseState.value.closing || mutableActionState.value.busy || !draft.isValid()) return false
        val previous = mutableInlineTextDraft.value
        inlineInsertionId = if (draft.elementId == null) {
            inlineInsertionId.takeIf { previous?.pageId == draft.pageId && previous.elementId == null }
                ?: UUID.randomUUID().toString()
        } else null
        mutableInlineTextDraft.value = draft
        return true
    }

    @Synchronized
    fun clearInlineText(epoch: Long = sessionEpoch): Boolean {
        if (epoch != sessionEpoch) return false
        inlineInsertionId = null
        mutableInlineTextDraft.value = null
        return true
    }

    @Synchronized
    fun requestAction(action: EditorAction) {
        if (mutableCloseState.value.closing) return
        val current = mutableActionState.value
        if (action is EditorAction.WorkspaceSave &&
            (current.executing == action || workspaceSaveResult.value?.first == action.requestId)) return
        if (current.pending is EditorAction.WorkspaceSave || current.deferredWorkspace != null) return
        if (current.pending is EditorAction.Close || current.deferredClose != null) return
        if (action is EditorAction.WorkspaceSave && current.pending != null) {
            mutableActionState.value = current.copy(deferredWorkspace = action)
            return
        }
        // Back must not discard a history edit waiting for native ink handoff.
        if (action is EditorAction.Close && (current.pending == EditorAction.Undo || current.pending == EditorAction.Redo)) {
            mutableActionState.value = current.copy(deferredClose = action)
            return
        }
        if (action == EditorAction.FinishText && current.busy) return
        mutableActionState.value = current.copy(pending = action)
    }

    @Synchronized
    fun beginActionSave(): Long? {
        val current = mutableActionState.value
        if (current.pending == null || current.saving || current.ready || current.executing != null) return null
        mutableActionState.value = current.copy(saving = true)
        return sessionEpoch
    }

    @Synchronized
    fun dispatchSavedExport(action: EditorAction.NotebookExport): Boolean {
        if (mutableCloseState.value.closing || mutableActionState.value.busy) return false
        mutableActionState.value = EditorActionState(pending = action, ready = true)
        return true
    }

    @Synchronized
    fun completeActionSave(epoch: Long, saved: Boolean, savedDraft: PageTextDraft? = null) {
        if (epoch != sessionEpoch) return
        if (saved && draft === savedDraft) draft = null
        if (!saved) ((mutableActionState.value.pending as? EditorAction.WorkspaceSave) ?: mutableActionState.value.deferredWorkspace)?.let {
            workspaceSaveResult.value = it.requestId to false
        }
        mutableActionState.value =
            if (saved) mutableActionState.value.copy(saving = false, ready = true) else EditorActionState()
    }

    @Synchronized
    fun takeReadyAction(): EditorAction? {
        val current = mutableActionState.value
        if (!current.ready) return null
        val action = current.pending
        mutableActionState.value = EditorActionState(
            pending = current.deferredClose ?: current.deferredWorkspace,
            executing = action?.takeIf { it is EditorAction.ImportPdf || it is EditorAction.ImportWordText || it is EditorAction.ImportPowerPoint || it is EditorAction.ImportPlainText || it is EditorAction.NotebookExport || it is EditorAction.ImportImage || it is EditorAction.OpenSource || it is EditorAction.WorkspaceSave },
        )
        return action
    }

    @Synchronized
    fun completeExecutingAction(epoch: Long, action: EditorAction) {
        val current = mutableActionState.value
        if (epoch != sessionEpoch || current.executing != action) return
        mutableActionState.value = current.copy(executing = null)
    }

    @Synchronized
    fun mutationsAllowed(): Boolean = !mutableCloseState.value.closing

    fun finishWorkspaceSave(requestId: Long, saved: Boolean = true) {
        workspaceSaveResult.value = requestId to saved
    }

    @Synchronized
    fun completeClose(saved: Boolean, epoch: Long = sessionEpoch) {
        if (epoch != sessionEpoch) return
        val current = mutableCloseState.value
        if (!current.closing) return
        mutableCloseState.value = if (saved) current.copy(completed = true) else EditorCloseState()
    }

    @Synchronized
    fun consumeCompletedClose() {
        val completed = mutableCloseState.value
        check(completed.completed)
        sessionEpoch++
        if (completed.intent == EditorCloseIntent.BACK) {
            viewModelStore.clear()
            selectedPage.value = null
            workspaceSaveResult.value = null
        }
        draft = null
        mutableActionState.value = EditorActionState()
        clearInlineText()
        mutableCloseState.value = EditorCloseState()
    }

    override fun onCleared() {
        sessionEpoch++
        viewModelStore.clear()
    }
}

@Composable
internal fun EditorRoute(
    notebookId: String,
    libraryGeneration: Long,
    recognitionModelManager: RecognitionModelManager,
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    initialPageId: String? = null,
    onInitialPageOpened: () -> Unit = {},
    onOpenPage: (String, String) -> Unit = { _, _ -> },
    holderKey: String = "editor-session-holder",
    editable: Boolean = true,
    ownsTextFocus: Boolean = true,
    handleSystemBack: Boolean = true,
    onWorkspaceClose: ((EditorCloseIntent) -> Unit)? = null,
    onWorkspaceExport: ((EditorAction.NotebookExport) -> Unit)? = null,
    onWorkspaceExportComplete: ((Boolean) -> Unit)? = null,
    onOpenBeside: (() -> Unit)? = null,
    workspaceBusy: Boolean = false,
    readOnlyPageId: String? = null,
) {
    val application = LocalContext.current.applicationContext as Application
    val initialTool =
        when (settings.defaultTool) {
            DefaultTool.PEN -> EditorTool.PEN
            DefaultTool.PENCIL -> EditorTool.PENCIL
            DefaultTool.HIGHLIGHTER -> EditorTool.HIGHLIGHTER
        }
    val holderFactory = remember { viewModelFactory { initializer { EditorSessionHolder(createSavedStateHandle()) } } }
    val recognizerProvider: suspend (RecognitionLanguage) -> InkTextRecognizer =
        remember(recognitionModelManager) {
            { language -> recognitionModelManager.createRecognizer(language) }
        }
    val sessionHolder: EditorSessionHolder =
        viewModel(key = holderKey, factory = holderFactory)
    sessionHolder.prepare("$libraryGeneration:$notebookId")
    val factory =
        remember(application, notebookId, initialTool, sessionHolder, recognizerProvider) {
            viewModelFactory {
                initializer {
                    EditorViewModel(
                        application,
                        notebookId,
                        initialTool,
                        sessionHolder::mutationsAllowed,
                        recognizerProvider,
                    ).also { editor ->
                        (sessionHolder.inlineTextDraft.value?.pageId ?: sessionHolder.selectedPage.value)?.let(editor::selectPage)
                    }
                }
            }
        }
    CompositionLocalProvider(LocalViewModelStoreOwner provides sessionHolder) {
        val editorViewModel: EditorViewModel = viewModel(key = "editor", factory = factory)
        val editorState by editorViewModel.state.collectAsStateWithLifecycle()
        val currentPageId = editorState.selectedPage?.id
        SideEffect {
            editorState.selectedPageId?.let { sessionHolder.selectedPage.value = it }
        }
        LaunchedEffect(editorViewModel, initialPageId) {
            if (initialPageId != null) {
                editorViewModel.state.first { it.pages.isNotEmpty() }
                editorViewModel.selectPage(initialPageId)
                onInitialPageOpened()
            }
        }
        EditorScreen(
            viewModel = editorViewModel,
            sessionHolder = sessionHolder,
            settings = settings,
            onUpdateSettings = onUpdateSettings,
            onBack = onBack,
            onSettings = onSettings,
            onOpenPage = onOpenPage,
            editable = editable && (readOnlyPageId == null || currentPageId != readOnlyPageId),
            ownsTextFocus = ownsTextFocus,
            handleSystemBack = handleSystemBack,
            onWorkspaceClose = onWorkspaceClose,
            onWorkspaceExport = onWorkspaceExport,
            onWorkspaceExportComplete = onWorkspaceExportComplete,
            onOpenBeside = onOpenBeside,
            workspaceBusy = workspaceBusy,
        )
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun EditorScreen(
    viewModel: EditorViewModel,
    sessionHolder: EditorSessionHolder,
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onOpenPage: (String, String) -> Unit,
    editable: Boolean,
    ownsTextFocus: Boolean,
    handleSystemBack: Boolean,
    onWorkspaceClose: ((EditorCloseIntent) -> Unit)?,
    onWorkspaceExport: ((EditorAction.NotebookExport) -> Unit)?,
    onWorkspaceExportComplete: ((Boolean) -> Unit)?,
    onOpenBeside: (() -> Unit)?,
    workspaceBusy: Boolean,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val closeState by sessionHolder.closeState.collectAsStateWithLifecycle()
    val inlineTextDraft by sessionHolder.inlineTextDraft.collectAsStateWithLifecycle()
    val textPlacementPageId = inlineTextDraft?.pageId
    val editingTextElementId = inlineTextDraft?.elementId
    val textEditingElement = state.elements.firstOrNull {
        it.id == editingTextElementId && it.pageId == textPlacementPageId && it.kind == ElementKind.TEXT.name
    }
    val inlineInsertionCompleted = inlineTextDraft != null && editingTextElementId == null && state.elements.any {
        it.id == sessionHolder.inlineInsertionId && it.pageId == textPlacementPageId && it.kind == ElementKind.TEXT.name
    }
    val inlineTextTargetReady = inlineTextDraft == null || (
        state.pageContentReady && textPlacementPageId == state.selectedPage?.id &&
            !inlineInsertionCompleted && (editingTextElementId == null || textEditingElement != null))
    val actionState by sessionHolder.actionState.collectAsStateWithLifecycle()
    val inputEnabled = editable && state.pageContentReady && inlineTextTargetReady && !workspaceBusy && !actionState.busy && !closeState.closing
    val contextActionsEnabled = inputEnabled && inlineTextDraft == null
    val toolbarState =
        if (state.tool == EditorTool.TYPE || inlineTextDraft != null || !inputEnabled) {
            state.copy(canUndo = false, canRedo = false)
        } else {
            state
        }
    val focusManager = LocalFocusManager.current
    val currentOwnsTextFocus by rememberUpdatedState(ownsTextFocus)
    val keyboard = LocalSoftwareKeyboardController.current
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    val renderHost = LocalView.current.rootView as android.view.ViewGroup
    val inkCanvases = remember { mutableSetOf<InkCanvasView>() }
    val onStrokeFinished: (String, androidx.ink.strokes.Stroke) -> Unit = { pageId, stroke ->
        inkCanvases.forEach { it.beginStrokeSave(stroke) }
        viewModel.addStroke(
            pageId, stroke, settings.shapeAssist, settings.handwritingRecognition, settings.recognitionLanguage,
            onCommitted = { revision -> inkCanvases.forEach { it.finishStrokeSave(stroke, revision) } },
        )
    }
    var imagePageId by rememberSaveable { mutableStateOf<String?>(null) }
    var shapeDialogOpen by remember { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var addPagesOpen by rememberSaveable { mutableStateOf(false) }
    var exportWordOpen by rememberSaveable { mutableStateOf(false) }
    var contentsOpen by rememberSaveable { mutableStateOf(false) }
    var excerptDestinationOpen by remember { mutableStateOf(false) }
    var excerptAsImage by remember { mutableStateOf(false) }
    if (excerptDestinationOpen && (state.pdfSelection != null || state.pdfRegion != null)) {
        ExcerptDestinationDialog(viewModel, excerptAsImage) { excerptDestinationOpen = false }
    }
    LaunchedEffect(actionState, state.selectedPage?.id, state.pageContentReady, inlineTextTargetReady) {
        val savingOrClosing = actionState.pending is EditorAction.Close || actionState.pending is EditorAction.WorkspaceSave
        if (state.selectedPage == null || (!state.pageContentReady && !savingOrClosing)) return@LaunchedEffect
        if (!inlineTextTargetReady) return@LaunchedEffect
        if (actionState.pending != null && !actionState.saving && !actionState.ready && actionState.executing == null) {
            inkCanvases.toList().forEach { it.awaitPendingCommits() }
        }
        val saveEpoch = sessionHolder.beginActionSave()
        if (saveEpoch != null) {
            val inline = sessionHolder.inlineTextDraft.value
            val draft = sessionHolder.latestDraft(state.pages.mapTo(mutableSetOf()) { it.id })
            val afterInlineSave: (Boolean) -> Unit = afterSave@{ saved ->
                if (saved) {
                    if (!sessionHolder.clearInlineText(saveEpoch)) return@afterSave
                    viewModel.flushPageTextBeforeAction(
                        draft?.pageId,
                        draft?.value?.text,
                    ) { pageSaved -> sessionHolder.completeActionSave(saveEpoch, pageSaved, draft) }
                } else {
                    sessionHolder.completeActionSave(saveEpoch, false)
                }
            }
            if (inline == null || (inline.elementId == null && inline.text.isBlank())) {
                afterInlineSave(true)
            } else if (inline.elementId == null) {
                viewModel.addText(
                    inline.pageId, inline.text, inline.origin,
                    insertionId = sessionHolder.inlineInsertionId, onComplete = afterInlineSave,
                )
            } else {
                viewModel.updateTextElement(inline.elementId, inline.text, afterInlineSave)
            }
        }
        if (!sessionHolder.actionState.value.ready) return@LaunchedEffect
        if (currentOwnsTextFocus) {
            keyboard?.hide()
            focusManager.clearFocus()
        }
        val action = sessionHolder.takeReadyAction() ?: return@LaunchedEffect
        val actionEpoch = sessionHolder.sessionEpoch
        when (action) {
            is EditorAction.WorkspaceSave -> viewModel.flushPageTextBeforeClose(null, null) { saved ->
                if (sessionHolder.sessionEpoch == actionEpoch) {
                    sessionHolder.finishWorkspaceSave(action.requestId, saved)
                    sessionHolder.completeExecutingAction(actionEpoch, action)
                }
            }
            is EditorAction.Close -> {
                if (sessionHolder.beginClose(action.intent)) {
                    val closeEpoch = sessionHolder.sessionEpoch
                    viewModel.flushPageTextBeforeClose(null, null) { saved ->
                        sessionHolder.completeClose(saved, closeEpoch)
                    }
                }
            }
            is EditorAction.SelectTool -> viewModel.selectTool(action.tool)
            is EditorAction.EditText -> sessionHolder.beginInlineText(action.draft)
            is EditorAction.SelectPage -> viewModel.selectPage(action.pageId)
            is EditorAction.OpenSearchResult -> viewModel.openSearchResult(action.result)
            is EditorAction.OpenSource -> viewModel.openExcerptSource(
                action.elementId,
                onOpen = open@{ page ->
                    if (sessionHolder.actionState.value.pending is EditorAction.Close) return@open
                    if (page.notebookId == state.notebook?.id) viewModel.selectPage(page.id)
                    else onOpenPage(page.notebookId, page.id)
                },
                onComplete = { sessionHolder.completeExecutingAction(actionEpoch, action) },
            )
            is EditorAction.DuplicatePage -> viewModel.duplicatePage(action.pageId)
            is EditorAction.DeletePage -> viewModel.deletePage(action.pageId)
            is EditorAction.MovePage -> viewModel.movePage(action.pageId, action.offset)
            is EditorAction.ImportPdf -> viewModel.importPdf(action.uri) {
                sessionHolder.completeExecutingAction(actionEpoch, action)
            }
            is EditorAction.ExportPdf -> viewModel.exportPdf(action.uri) { saved ->
                sessionHolder.completeExecutingAction(actionEpoch, action)
                if (sessionHolder.sessionEpoch == actionEpoch) onWorkspaceExportComplete?.invoke(saved)
            }
            is EditorAction.ImportWordText -> viewModel.importWordText(action.uri) {
                sessionHolder.completeExecutingAction(actionEpoch, action)
            }
            is EditorAction.ImportPowerPoint -> viewModel.importPowerPoint(action.uri, renderHost) {
                sessionHolder.completeExecutingAction(actionEpoch, action)
            }
            is EditorAction.ImportPlainText -> viewModel.importPlainText(action.uri) {
                sessionHolder.completeExecutingAction(actionEpoch, action)
            }
            is EditorAction.ExportWordText -> viewModel.exportWordText(action.uri) { saved ->
                sessionHolder.completeExecutingAction(actionEpoch, action)
                if (sessionHolder.sessionEpoch == actionEpoch) onWorkspaceExportComplete?.invoke(saved)
            }
            is EditorAction.ImportImage -> viewModel.importImage(action.pageId, action.uri, action.ocr) {
                sessionHolder.completeExecutingAction(actionEpoch, action)
            }
            EditorAction.AddText -> state.selectedPage?.id?.let { pageId ->
                viewModel.selectTool(EditorTool.LASSO)
                viewModel.selectElement(null)
                sessionHolder.beginInlineText(InlineTextDraft(pageId, null, null, ""))
            }
            EditorAction.Search -> searchOpen = true
            EditorAction.AddPage -> viewModel.addPage()
            EditorAction.PreviousPage -> viewModel.selectPreviousPage()
            EditorAction.NextPage -> viewModel.selectNextPage()
            EditorAction.Undo -> viewModel.undo()
            EditorAction.Redo -> viewModel.redo()
            EditorAction.FinishText -> Unit
        }
    }
    val beginTextPlacement: () -> Unit = { sessionHolder.requestAction(EditorAction.AddText) }
    val finishInlineText: () -> Unit = { sessionHolder.requestAction(EditorAction.FinishText) }
    val requestClose: (EditorCloseIntent) -> Unit = { intent ->
        if (onWorkspaceClose != null) onWorkspaceClose(intent)
        else sessionHolder.requestAction(EditorAction.Close(intent))
    }
    val selectTool: (EditorTool) -> Unit = { tool ->
        sessionHolder.requestAction(EditorAction.SelectTool(tool))
    }
    val requestSearch: () -> Unit = { sessionHolder.requestAction(EditorAction.Search) }
    val addPage: () -> Unit = { if (inputEnabled) addPagesOpen = true }
    val selectPreviousPage: () -> Unit = { sessionHolder.requestAction(EditorAction.PreviousPage) }
    val selectNextPage: () -> Unit = { sessionHolder.requestAction(EditorAction.NextPage) }
    val selectPage: (String) -> Unit = { pageId ->
        sessionHolder.requestAction(EditorAction.SelectPage(pageId))
    }
    val duplicatePage: (String) -> Unit = { pageId ->
        sessionHolder.requestAction(EditorAction.DuplicatePage(pageId))
    }
    val deletePage: (String) -> Unit = { pageId ->
        sessionHolder.requestAction(EditorAction.DeletePage(pageId))
    }
    val movePage: (String, Int) -> Unit = { pageId, offset ->
        sessionHolder.requestAction(EditorAction.MovePage(pageId, offset))
    }
    LaunchedEffect(closeState.intent, closeState.completed) {
        val intent = closeState.intent
        if (intent == null || !closeState.completed) return@LaunchedEffect
        when (intent) {
            EditorCloseIntent.BACK -> onBack()
            EditorCloseIntent.SETTINGS -> onSettings()
        }
        sessionHolder.consumeCompletedClose()
    }
    val hasPdfSelection = state.pdfSelecting || state.pdfSelection != null || state.pdfSelectionMessage != null
    BackHandler(enabled = handleSystemBack || (ownsTextFocus && hasPdfSelection)) {
        if (hasPdfSelection) viewModel.dismissPdfSelection()
        else requestClose(EditorCloseIntent.BACK)
    }
    val imagePicker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            val pageId = imagePageId
            imagePageId = null
            if (uri != null && pageId != null) {
                sessionHolder.requestAction(EditorAction.ImportImage(pageId, uri, settings.imageOcr))
            }
        }
    val pdfPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) sessionHolder.requestAction(EditorAction.ImportPdf(uri))
        }
    val pdfExporter =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
            if (uri != null) {
                val action = EditorAction.ExportPdf(uri)
                if (onWorkspaceExport != null) onWorkspaceExport(action) else sessionHolder.requestAction(action)
            }
        }
    val wordPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) sessionHolder.requestAction(EditorAction.ImportWordText(uri))
        }
    val powerPointPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) sessionHolder.requestAction(EditorAction.ImportPowerPoint(uri))
        }
    val textPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) sessionHolder.requestAction(EditorAction.ImportPlainText(uri))
        }
    val wordExporter =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(WORD_DOCUMENT_MIME)) { uri ->
            if (uri != null) {
                val action = EditorAction.ExportWordText(uri)
                if (onWorkspaceExport != null) onWorkspaceExport(action) else sessionHolder.requestAction(action)
            }
        }
    if (exportWordOpen) {
        AlertDialog(
            onDismissRequest = { exportWordOpen = false },
            title = { Text(stringResource(R.string.export_word_text)) },
            text = { Text(stringResource(R.string.word_export_detail)) },
            confirmButton = {
                TextButton(enabled = inputEnabled, onClick = {
                    exportWordOpen = false
                    val title = state.notebook?.title.orEmpty().ifBlank { "SeliaSheets notebook" }
                    wordExporter.launch("${safeFileName(title)}-text.docx")
                }) { Text(stringResource(R.string.export_word_text)) }
            },
            dismissButton = {
                TextButton(onClick = { exportWordOpen = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    state.wordDocumentMessage?.let { message ->
        AlertDialog(
            onDismissRequest = viewModel::dismissWordDocumentMessage,
            title = { Text(stringResource(R.string.word_text_copy)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissWordDocumentMessage) { Text(stringResource(R.string.close)) }
            },
        )
    }
    if (addPagesOpen) {
        AlertDialog(
            modifier = Modifier.testTag("insert-pages-dialog"),
            onDismissRequest = { addPagesOpen = false },
            title = { Text(stringResource(R.string.insert_pages_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.insert_pages_position, (state.selectedPage?.pageIndex ?: 0) + 1))
                    TextButton(
                        modifier = Modifier.fillMaxWidth().testTag("insert-note-page"),
                        enabled = inputEnabled,
                        onClick = {
                            addPagesOpen = false
                            sessionHolder.requestAction(EditorAction.AddPage)
                        },
                    ) {
                        Icon(painterResource(R.drawable.ic_pencil), contentDescription = null)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(stringResource(R.string.insert_note_page), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(R.string.insert_note_page_detail), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    TextButton(
                        modifier = Modifier.fillMaxWidth().testTag("insert-pdf-slides"),
                        enabled = inputEnabled,
                        onClick = {
                            addPagesOpen = false
                            pdfPicker.launch(arrayOf("application/pdf"))
                        },
                    ) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = null)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(stringResource(R.string.insert_pdf_slides), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(R.string.insert_pdf_slides_detail), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    TextButton(
                        modifier = Modifier.fillMaxWidth().testTag("insert-powerpoint-slides"),
                        enabled = inputEnabled,
                        onClick = {
                            addPagesOpen = false
                            powerPointPicker.launch(arrayOf(POWERPOINT_MIME))
                        },
                    ) {
                        Icon(painterResource(R.drawable.ic_notebook), contentDescription = null)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(stringResource(R.string.import_powerpoint), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(R.string.powerpoint_import_detail), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    TextButton(
                        modifier = Modifier.fillMaxWidth().testTag("insert-word-text"),
                        enabled = inputEnabled,
                        onClick = {
                            addPagesOpen = false
                            wordPicker.launch(arrayOf(WORD_DOCUMENT_MIME))
                        },
                    ) {
                        Icon(painterResource(R.drawable.ic_text_fields), contentDescription = null)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(stringResource(R.string.import_word_text), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(R.string.word_import_detail), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    TextButton(
                        modifier = Modifier.fillMaxWidth().testTag("insert-plain-text"),
                        enabled = inputEnabled,
                        onClick = {
                            addPagesOpen = false
                            textPicker.launch(arrayOf("text/plain", "text/markdown", "text/x-markdown"))
                        },
                    ) {
                        Icon(painterResource(R.drawable.ic_text_fields), contentDescription = null)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(stringResource(R.string.import_plain_text), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(R.string.plain_text_import_detail), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { addPagesOpen = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    if (state.importingPresentation) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.import_powerpoint)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(R.string.presentation_import_progress))
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = viewModel::cancelPresentationImport) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    state.importMessage?.let { message ->
        AlertDialog(
            onDismissRequest = viewModel::dismissImportMessage,
            title = { Text(stringResource(R.string.import_document)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissImportMessage) { Text(stringResource(R.string.close)) }
            },
        )
    }
    LaunchedEffect(state.selectedPage?.id, state.pageContentReady, inlineTextTargetReady) {
        val selectedPageId = state.selectedPage?.id ?: return@LaunchedEffect
        if (textPlacementPageId != null && (
                textPlacementPageId != selectedPageId || (state.pageContentReady && !inlineTextTargetReady))) {
            sessionHolder.clearInlineText()
        }
    }
    if (shapeDialogOpen) {
        ShapeDialog(
            onDismiss = { shapeDialogOpen = false },
            onSelect = { kind ->
                viewModel.cleanSelectedShape(kind)
                shapeDialogOpen = false
            },
        )
    }
    if (state.ambiguousMathCandidates.isNotEmpty()) {
        MathCandidatesDialog(
            candidates = state.ambiguousMathCandidates,
            onSelect = viewModel::chooseMathCandidate,
            onDismiss = viewModel::dismissMathCandidates,
        )
    }
    if (state.handwritingCandidates.isNotEmpty()) {
        HandwritingCandidatesDialog(
            candidates = state.handwritingCandidates,
            onSelect = viewModel::addHandwritingCandidateToPage,
            onDismiss = viewModel::dismissHandwritingCandidates,
        )
    }
    if (searchOpen) {
        SearchDialog(
            state = state,
            onQuery = { query -> viewModel.searchPageText(query, settings.imageOcr) },
            onSelect = { result ->
                sessionHolder.requestAction(EditorAction.OpenSearchResult(result))
                searchOpen = false
            },
            onDismiss = {
                viewModel.clearSearch()
                searchOpen = false
            },
        )
    }
    if (contentsOpen) {
        ModalBottomSheet(
            onDismissRequest = { contentsOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            ContentsPanel(
                enabled = inputEnabled,
                state = state,
                onSelectPage = {
                    selectPage(it)
                    contentsOpen = false
                },
                onCreateChapter = viewModel::createChapter,
                onDeleteChapter = viewModel::deleteChapter,
                onRenamePage = viewModel::renamePage,
                onBookmarkPage = viewModel::setPageBookmarked,
                onAssignPage = viewModel::assignPageToChapter,
                onMovePage = movePage,
                onDuplicatePage = duplicatePage,
                onDeletePage = deletePage,
                loadPagePreview = viewModel::loadPagePreview,
                modifier = Modifier.fillMaxWidth().heightIn(min = 420.dp, max = 720.dp),
            )
        }
    }
    val onAddImage = {
        imagePageId = state.selectedPage?.id
        if (imagePageId != null) {
            imagePicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        }
    }
    val onExport = {
        val title = state.notebook?.title.orEmpty().ifBlank { "SeliaSheets notebook" }
        pdfExporter.launch("${safeFileName(title)}.pdf")
    }
    var focused by rememberSaveable { mutableStateOf(false) }
    var fitRequest by remember { mutableStateOf(0) }
    BackHandler(
        enabled = focused && editable && ownsTextFocus && !hasPdfSelection &&
            !contentsOpen && !searchOpen && inlineTextDraft == null,
    ) {
        focused = false
    }
    val display = PaperDisplay(settings.paperEffects, settings.paperGuides, settings.paperNumbers, settings.swipePages)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val windowClass = seliaWindowClass(maxWidth.value.toInt())
        val compact = windowClass == SeliaWindowClass.COMPACT
        val bottomDock = when (settings.toolDock) {
            ToolDock.AUTO -> compact
            ToolDock.TOP -> false
            ToolDock.BOTTOM -> true
        }
        val showShortcuts = settings.quickTools && maxHeight >= 460.dp
        val shortcuts: @Composable () -> Unit = {
            if (showShortcuts && state.notebook != null) {
                WritingShortcuts(
                    toolbarState, settings, inputEnabled, viewModel::setFingerDrawing,
                    onUpdateSettings, { fitRequest++ }, { focused = true }, selectPreviousPage, selectNextPage,
                )
            }
        }
        val tools: @Composable () -> Unit = {
            if (compact) {
                CompactEditorPalette(
                    contentInsets = WindowInsets(0, 0, 0, 0),
                    shortcuts = shortcuts,
                    bottomDock = bottomDock,
                    enabled = !workspaceBusy,
                    state = state,
                    onSelectTool = selectTool,
                    onEraserMode = viewModel::setEraserMode,
                    onAddText = beginTextPlacement,
                    onAddImage = onAddImage,
                    onImportPdf = { pdfPicker.launch(arrayOf("application/pdf")) },
                    onCleanShape = { shapeDialogOpen = true },
                    onConvertHandwriting = {
                        viewModel.recognizeSelectedHandwriting(settings.recognitionLanguage)
                    },
                    settings = settings,
                    onUpdateSettings = onUpdateSettings,
                )
            } else {
                EditorToolBar(
                    enabled = !workspaceBusy,
                    state = toolbarState,
                    onSelectTool = selectTool,
                    onEraserMode = viewModel::setEraserMode,
                    onUndo = { sessionHolder.requestAction(EditorAction.Undo) },
                    onRedo = { sessionHolder.requestAction(EditorAction.Redo) },
                    onSearch = requestSearch,
                    onAddText = beginTextPlacement,
                    onAddImage = onAddImage,
                    onImportPdf = { pdfPicker.launch(arrayOf("application/pdf")) },
                    onCleanShape = { shapeDialogOpen = true },
                    onConvertHandwriting = {
                        viewModel.recognizeSelectedHandwriting(settings.recognitionLanguage)
                    },
                    settings = settings,
                    onUpdateSettings = onUpdateSettings,
                )
            }
        }
        Scaffold(
            modifier =
                Modifier.fillMaxSize().onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (
                        !inputEnabled ||
                        state.tool == EditorTool.TYPE ||
                        textPlacementPageId != null ||
                        editingTextElementId != null
                    ) {
                        return@onPreviewKeyEvent false
                    }
                    when {
                        event.isCtrlPressed && event.key == Key.F -> {
                            requestSearch()
                            true
                        }
                        event.isCtrlPressed && event.key == Key.Y -> {
                            sessionHolder.requestAction(EditorAction.Redo)
                            true
                        }
                        event.isCtrlPressed && event.key == Key.N -> {
                            addPage()
                            true
                        }
                        event.isCtrlPressed && event.key == Key.Z && event.isShiftPressed -> {
                            sessionHolder.requestAction(EditorAction.Redo)
                            true
                        }
                        event.isCtrlPressed && event.key == Key.Z -> {
                            sessionHolder.requestAction(EditorAction.Undo)
                            true
                        }
                        event.key == Key.PageUp -> {
                            selectPreviousPage()
                            true
                        }
                        event.key == Key.PageDown -> {
                            selectNextPage()
                            true
                        }
                        else -> false
                    }
                },
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                Column {
                    if (!editable) {
                        Text(stringResource(if (workspaceBusy) R.string.please_wait else R.string.workspace_read_only),
                            modifier = Modifier.padding(12.dp).testTag("workspace-read-only"))
                        Row {
                            TextButton(onClick = selectPreviousPage, enabled = !workspaceBusy && state.pages.indexOf(state.selectedPage) > 0) {
                                Text(stringResource(R.string.previous_page))
                            }
                            TextButton(onClick = selectNextPage, enabled = !workspaceBusy && state.pages.indexOf(state.selectedPage) < state.pages.lastIndex) {
                                Text(stringResource(R.string.next_page))
                            }
                        }
                    } else if (focused) {
                        Row(
                            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.weight(1f)) {
                                TextButton(onClick = { focused = false }, modifier = Modifier.testTag("show-tools")) {
                                    Icon(painterResource(R.drawable.ic_workspace), null)
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.focus_off), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            ToolbarIconAction(R.drawable.ic_fit, R.string.fit_sheet, "focus-fit", inputEnabled) { fitRequest++ }
                            ToolbarIconAction(R.drawable.ic_undo, R.string.undo, "focus-undo", toolbarState.canUndo) {
                                sessionHolder.requestAction(EditorAction.Undo)
                            }
                            ToolbarIconAction(R.drawable.ic_redo, R.string.redo, "focus-redo", toolbarState.canRedo) {
                                sessionHolder.requestAction(EditorAction.Redo)
                            }
                        }
                        if (state.failed) Text(stringResource(R.string.editor_error), color = MaterialTheme.colorScheme.error)
                    } else if (compact) {
                        CompactEditorTopBar(
                            controlsEnabled = !workspaceBusy,
                            state = toolbarState,
                            interfaceTextScale = settings.interfaceTextScale,
                            onBack = { requestClose(EditorCloseIntent.BACK) },
                            onOpenContents = { contentsOpen = true },
                            onUndo = { sessionHolder.requestAction(EditorAction.Undo) },
                            onRedo = { sessionHolder.requestAction(EditorAction.Redo) },
                            onAddPage = addPage,
                            onSearch = requestSearch,
                            onFingerDrawing = viewModel::setFingerDrawing,
                            onFocus = { focused = true },
                            onFit = { fitRequest++ },
                            onExport = onExport,
                            onExportWord = { if (inputEnabled) exportWordOpen = true },
                            onSettings = { requestClose(EditorCloseIntent.SETTINGS) },
                            onOpenBeside = onOpenBeside,
                        )
                    } else {
                        EditorTopBar(
                            controlsEnabled = !workspaceBusy,
                            title = state.notebook?.title.orEmpty(),
                            fingerDrawing = state.notebook?.fingerDrawing == true,
                            onFingerDrawing = viewModel::setFingerDrawing,
                            onFocus = { focused = true },
                            onFit = { fitRequest++ },
                            failed = state.failed,
                            onBack = { requestClose(EditorCloseIntent.BACK) },
                            onAddPage = addPage,
                            onSettings = { requestClose(EditorCloseIntent.SETTINGS) },
                            onExport = onExport,
                            onExportWord = { if (inputEnabled) exportWordOpen = true },
                            onOpenBeside = onOpenBeside,
                        )
                    }
                    if (editable && !focused && !bottomDock) {
                        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                            tools()
                            if (!compact) shortcuts()
                        }
                    }
                    if (contextActionsEnabled && (state.pdfSelecting || state.pdfSelection != null || state.pdfSelectionMessage != null)) {
                        HorizontalDivider()
                        PdfSelectionBar(
                            state.pdfSelection, state.pdfSelecting, state.pdfSelectionMessage,
                            onCopy = { clipboard.setPrimaryClip(ClipData.newPlainText("PDF text", it)) },
                            onMarkup = { viewModel.markSelectedPdfText(it, settings.highlighterColorArgb) },
                            onDismiss = viewModel::dismissPdfSelection,
                            onExcerpt = { excerptAsImage = false; excerptDestinationOpen = true },
                            onCapture = state.pdfRegion?.let { { excerptAsImage = true; excerptDestinationOpen = true } },
                        )
                    } else if (contextActionsEnabled && state.selectedElement != null) {
                        HorizontalDivider()
                        ElementContextBar(
                            onCapture = state.pdfRegion?.let { { excerptAsImage = true; excerptDestinationOpen = true } },
                            onOpenSource = state.selectedElement?.takeIf { it.sourcePageId != null }?.let { element ->
                                { sessionHolder.requestAction(EditorAction.OpenSource(element.id)) }
                            },
                            onCopy = state.selectedElement?.text?.takeIf { it.isNotBlank() }?.let { text ->
                                { clipboard.setPrimaryClip(ClipData.newPlainText("Selected text", text)) }
                            },
                            onColorChange = if (state.selectedElement?.let { isTextMarkup(it.kind) } == true) viewModel::recolorSelectedMarkup else null,
                            onRecognizeText =
                                if (state.selectedElement?.kind == ElementKind.IMAGE.name) {
                                    viewModel::recognizeSelectedImage
                                } else {
                                    null
                                },
                            onEdit =
                                state.selectedElement
                                    ?.takeIf { it.kind == ElementKind.TEXT.name }
                                    ?.let { element ->
                                        {
                                            if (editingTextElementId != element.id) {
                                                sessionHolder.requestAction(
                                                    EditorAction.EditText(
                                                        InlineTextDraft(
                                                            element.pageId,
                                                            element.id,
                                                            CanvasPoint(element.x, element.y),
                                                            element.text.orEmpty(),
                                                        ),
                                                    ),
                                                )
                                            }
                                        }
                                    },
                            onDuplicate = viewModel::duplicateSelectedElement,
                            onBringForward = viewModel::bringSelectedElementForward,
                            onDelete = viewModel::deleteSelectedElement,
                        )
                    } else if (contextActionsEnabled && state.selectedStrokeIds.isNotEmpty()) {
                        HorizontalDivider()
                        InkContextBar(
                            onCapture = state.pdfRegion?.let { { excerptAsImage = true; excerptDestinationOpen = true } },
                            count = state.selectedStrokeIds.size,
                            onDuplicate = viewModel::duplicateSelectedStrokes,
                            onColorChange = viewModel::recolorSelectedStrokes,
                            onTransform = viewModel::transformSelectedStrokes,
                            onDelete = viewModel::deleteSelectedStrokes,
                        )
                    } else if (contextActionsEnabled && state.tool == EditorTool.LASSO && state.selectedPdfSource != null) {
                        Text(
                            stringResource(R.string.pdf_selection_hint),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    state.recognitionMessage?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier =
                                Modifier
                                    .padding(horizontal = 16.dp, vertical = 4.dp)
                                    .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            },
            bottomBar = {
                if (editable && !focused && bottomDock) {
                    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))) {
                        if (!compact) shortcuts()
                        tools()
                    }
                }
            },
        ) { padding ->
            when {
                state.notebook == null || state.pages.isEmpty() -> {
                    Box(
                        Modifier.fillMaxSize().padding(padding),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(stringResource(R.string.editor_loading))
                    }
                }
                windowClass == SeliaWindowClass.EXPANDED && editable -> {
                    Row(Modifier.fillMaxSize().padding(padding)) {
                        if (!focused) ContentsPanel(
                            enabled = inputEnabled,
                            state = state,
                            onSelectPage = selectPage,
                            onCreateChapter = viewModel::createChapter,
                            onDeleteChapter = viewModel::deleteChapter,
                            onRenamePage = viewModel::renamePage,
                            onBookmarkPage = viewModel::setPageBookmarked,
                            onAssignPage = viewModel::assignPageToChapter,
                            onMovePage = movePage,
                            onDuplicatePage = duplicatePage,
                            onDeletePage = deletePage,
                            loadPagePreview = viewModel::loadPagePreview,
                            modifier = Modifier.width(320.dp).fillMaxHeight(),
                        )
                        if (!focused) VerticalDivider()
                        PageCanvas(
                            display = display,
                            fitRequest = fitRequest,
                            inkCanvases = inkCanvases,
                            inkCache = viewModel.inkCache,
                            page = state.selectedPage,
                            pageNumber = state.pages.indexOf(state.selectedPage) + 1,
                            pageCount = state.pages.size,
                            strokes = state.selectedStrokes,
                            elements = state.selectedElements,
                            blocks = state.selectedBlocks,
                            selectedStrokeIds = if (inputEnabled) state.selectedStrokeIds else emptySet(),
                            selectedElementId = if (inputEnabled) state.selectedElementId else null,
                            smartShapePreviewId = state.smartShapePreviewId,
                            ocrSearchHighlight = state.ocrSearchHighlight,
                            pdfSearchHighlight = state.pdfSearchHighlight,
                            pdfSelection = state.pdfSelection,
                            pdfRegion = state.pdfRegion,
                            fingerDrawing = editable && state.notebook?.fingerDrawing == true,
                            tool = state.tool,
                            penWidth = settings.penWidth,
                            highlighterWidth = settings.highlighterWidth,
                            penColorArgb = settings.penColorArgb,
                            highlighterColorArgb = settings.highlighterColorArgb,
                            pageTransitionEnabled = settings.pageTransition,
                            onPreviousPage = { if (!workspaceBusy) selectPreviousPage() },
                            onNextPage = { if (!workspaceBusy) selectNextPage() },
                            onStrokeFinished = onStrokeFinished,
                            onEraseFinished = viewModel::eraseStrokes,
                            onSelectContent = { pageId, points -> viewModel.selectContent(pageId, points, settings.imageOcr) },
                            onMoveSelection = viewModel::moveSelectedStrokes,
                            onPageTextChanged = viewModel::updatePageText,
                            onCommitElementTransform = viewModel::updateSelectedElement,
                            onSelectElement = viewModel::selectElement,
                            assetFile = viewModel::assetFile,
                            onPageTextDraftChanged = { pageId, value ->
                                state.pageContentReady && pageId == state.selectedPage?.id && (!editable || sessionHolder.acceptDraft(pageId, value))
                            },
                            initialPageTextDraft = sessionHolder.draftFor(state.selectedPage?.id),
                            pageContentReady = state.pageContentReady,
                            pageContentRevision = state.selectedPageContentRevision,
                            pageTextInputEnabled = inputEnabled,
                            pageTextFocusEnabled = ownsTextFocus && editable,
                            initialViewport = sessionHolder.viewportFor(state.selectedPage?.id),
                            onViewportChanged = sessionHolder::rememberViewport,
                            textPlacementEnabled = inlineTextDraft != null && inlineTextTargetReady,
                            textPlacementInputEnabled = inputEnabled && ownsTextFocus,
                            textEditingElement = textEditingElement,
                            initialInlineTextDraft = inlineTextDraft,
                            onTextPlacementDraftChanged = { pageId, elementId, point, text ->
                                inputEnabled && ownsTextFocus &&
                                    sessionHolder.beginInlineText(InlineTextDraft(pageId, elementId, point, text))
                            },
                            onTextPlacementFinished = finishInlineText,
                            loadPdfPage = viewModel::renderPdfPage,
                            loadPdfArea = viewModel::renderPdfArea,
                            onCommitInkTransform = { transform ->
                                viewModel.transformSelectedStrokes(
                                    transform.scale,
                                    transform.rotationDegrees,
                                )
                            },
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                }
                else -> {
                    Column(Modifier.fillMaxSize().padding(padding)) {
                        if (windowClass == SeliaWindowClass.MEDIUM && editable && !focused) {
                            PageLocationBar(
                                enabled = inputEnabled,
                                state = state,
                                onOpenContents = { contentsOpen = true },
                                onBookmarkPage = viewModel::setPageBookmarked,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                            )
                            HorizontalDivider()
                        }
                        PageCanvas(
                            display = display,
                            fitRequest = fitRequest,
                            inkCanvases = inkCanvases,
                            inkCache = viewModel.inkCache,
                            page = state.selectedPage,
                            pageNumber = state.pages.indexOf(state.selectedPage) + 1,
                            pageCount = state.pages.size,
                            strokes = state.selectedStrokes,
                            elements = state.selectedElements,
                            blocks = state.selectedBlocks,
                            selectedStrokeIds = if (inputEnabled) state.selectedStrokeIds else emptySet(),
                            selectedElementId = if (inputEnabled) state.selectedElementId else null,
                            smartShapePreviewId = state.smartShapePreviewId,
                            ocrSearchHighlight = state.ocrSearchHighlight,
                            pdfSearchHighlight = state.pdfSearchHighlight,
                            pdfSelection = state.pdfSelection,
                            pdfRegion = state.pdfRegion,
                            fingerDrawing = editable && state.notebook?.fingerDrawing == true,
                            tool = if (!editable && !workspaceBusy) EditorTool.LASSO else state.tool,
                            penWidth = settings.penWidth,
                            highlighterWidth = settings.highlighterWidth,
                            penColorArgb = settings.penColorArgb,
                            highlighterColorArgb = settings.highlighterColorArgb,
                            pageTransitionEnabled = settings.pageTransition,
                            onPreviousPage = { if (!workspaceBusy) selectPreviousPage() },
                            onNextPage = { if (!workspaceBusy) selectNextPage() },
                            onStrokeFinished = onStrokeFinished,
                            onEraseFinished = viewModel::eraseStrokes,
                            onSelectContent = { pageId, points -> viewModel.selectContent(pageId, points, settings.imageOcr) },
                            onMoveSelection = viewModel::moveSelectedStrokes,
                            onPageTextChanged = { pageId, text -> if (editable) viewModel.updatePageText(pageId, text) },
                            onCommitElementTransform = viewModel::updateSelectedElement,
                            onSelectElement = viewModel::selectElement,
                            assetFile = viewModel::assetFile,
                            onPageTextDraftChanged = { pageId, value ->
                                state.pageContentReady && pageId == state.selectedPage?.id && (!editable || sessionHolder.acceptDraft(pageId, value))
                            },
                            initialPageTextDraft = sessionHolder.draftFor(state.selectedPage?.id),
                            pageContentReady = state.pageContentReady,
                            pageContentRevision = state.selectedPageContentRevision,
                            pageTextInputEnabled = inputEnabled,
                            pageTextFocusEnabled = ownsTextFocus && editable,
                            initialViewport = sessionHolder.viewportFor(state.selectedPage?.id),
                            onViewportChanged = sessionHolder::rememberViewport,
                            textPlacementEnabled = editable && inlineTextDraft != null && inlineTextTargetReady,
                            textPlacementInputEnabled = inputEnabled && ownsTextFocus,
                            textEditingElement = textEditingElement,
                            initialInlineTextDraft = inlineTextDraft,
                            onTextPlacementDraftChanged = { pageId, elementId, point, text ->
                                inputEnabled && ownsTextFocus &&
                                    sessionHolder.beginInlineText(InlineTextDraft(pageId, elementId, point, text))
                            },
                            onTextPlacementFinished = finishInlineText,
                            loadPdfPage = viewModel::renderPdfPage,
                            loadPdfArea = viewModel::renderPdfArea,
                            onCommitInkTransform = { transform ->
                                viewModel.transformSelectedStrokes(
                                    transform.scale,
                                    transform.rotationDegrees,
                                )
                            },
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun CompactEditorTopBar(
    state: EditorUiState,
    interfaceTextScale: Float,
    onBack: () -> Unit,
    onOpenContents: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onAddPage: () -> Unit,
    onSearch: () -> Unit,
    onFingerDrawing: (Boolean) -> Unit,
    onFocus: () -> Unit,
    onFit: () -> Unit,
    onExport: () -> Unit,
    onExportWord: () -> Unit,
    onSettings: () -> Unit,
    onOpenBeside: (() -> Unit)? = null,
    controlsEnabled: Boolean = true,
) {
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    val largeFont = LocalDensity.current.fontScale * interfaceTextScale >= 1.5f
    val page = state.selectedPage
    val title = state.notebook?.title.orEmpty()
    val position =
        page?.let { stringResource(R.string.page_of_pages, it.pageIndex + 1, state.pages.size) }.orEmpty()
    val locationDescription = if (position.isEmpty()) title else "$title, $position"
    val backDescription = stringResource(R.string.back)
    val undoDescription = stringResource(R.string.undo)
    val redoDescription = stringResource(R.string.redo)
    val moreDescription = stringResource(R.string.more_options)
    Column {
        TopAppBar(
            modifier = Modifier.testTag("editor-top-bar"),
            title = {
                TextButton(
                    onClick = onOpenContents,
                    enabled = controlsEnabled,
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("compact-page-location")
                            .semantics { contentDescription = locationDescription },
                ) {
                    if (largeFont) {
                        Text(
                            text = position.ifEmpty { title },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().testTag("editor-top-bar-title"),
                        )
                    } else {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("editor-top-bar-title"),
                            )
                            Text(
                                text = position,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            },
            navigationIcon = {
                IconButton(
                    onClick = onBack,
                    enabled = controlsEnabled,
                    modifier = Modifier.size(48.dp).testTag("compact-back"),
                ) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = backDescription)
                }
            },
            actions = {
                if (!largeFont) {
                    IconButton(
                        onClick = onUndo,
                        enabled = controlsEnabled && state.canUndo,
                        modifier = Modifier.size(48.dp).testTag("compact-undo"),
                    ) {
                        Icon(painterResource(R.drawable.ic_undo), contentDescription = undoDescription)
                    }
                    IconButton(
                        onClick = onRedo,
                        enabled = controlsEnabled && state.canRedo,
                        modifier = Modifier.size(48.dp).testTag("compact-redo"),
                    ) {
                        Icon(painterResource(R.drawable.ic_redo), contentDescription = redoDescription)
                    }
                }
                Box {
                    IconButton(
                        onClick = { menuOpen = true },
                        modifier = Modifier.size(48.dp).testTag("compact-more"),
                    ) {
                        Icon(painterResource(R.drawable.ic_more_vert), contentDescription = moreDescription)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (largeFont) {
                            CompactMenuItem(
                                R.string.undo,
                                "compact-more-undo",
                                enabled = controlsEnabled && state.canUndo,
                            ) {
                                menuOpen = false
                                onUndo()
                            }
                            CompactMenuItem(
                                R.string.redo,
                                "compact-more-redo",
                                enabled = controlsEnabled && state.canRedo,
                            ) {
                                menuOpen = false
                                onRedo()
                            }
                        }
                        CompactMenuItem(R.string.add_page, "compact-more-add-page", controlsEnabled) {
                            menuOpen = false
                            onAddPage()
                        }
                        CompactMenuItem(R.string.search, "compact-more-search", controlsEnabled) {
                            menuOpen = false
                            onSearch()
                        }
                        CompactMenuItem(R.string.focus_on, "hide-tools", controlsEnabled) {
                            menuOpen = false
                            onFocus()
                        }
                        CompactMenuItem(R.string.fit_sheet, "menu-fit", controlsEnabled) {
                            menuOpen = false
                            onFit()
                        }
                        FingerDrawingMenuItem(
                            checked = state.notebook?.fingerDrawing == true,
                            enabled = controlsEnabled,
                            onCheckedChange = {
                                menuOpen = false
                                onFingerDrawing(it)
                            },
                            modifier = Modifier.testTag("compact-more-finger-drawing"),
                        )
                        CompactMenuItem(R.string.export_pdf, "compact-more-export", controlsEnabled) {
                            menuOpen = false
                            onExport()
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.export_word_text)) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_text_fields), contentDescription = null) },
                            enabled = controlsEnabled,
                            modifier = Modifier.testTag("export-word-text"),
                            onClick = { menuOpen = false; onExportWord() },
                        )
                        CompactMenuItem(R.string.settings, "compact-more-settings", controlsEnabled) {
                            menuOpen = false
                            onSettings()
                        }
                        if (onOpenBeside != null) CompactMenuItem(R.string.open_beside, "open-beside", controlsEnabled) {
                            menuOpen = false
                            onOpenBeside()
                        }
                    }
                }
            },
        )
        if (state.failed) {
            Text(
                text = stringResource(R.string.editor_error),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier =
                    Modifier
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

@Composable
private fun FingerDrawingMenuItem(
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    DropdownMenuItem(
        text = {
            Column {
                Text(stringResource(R.string.draw_with_finger))
                Text(
                    stringResource(if (checked) R.string.input_dual_hint else R.string.input_pen_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        enabled = enabled,
        trailingIcon = { Switch(checked = checked, onCheckedChange = null) },
        onClick = { onCheckedChange(!checked) },
        modifier = modifier.semantics {
            role = Role.Switch
            toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
        },
    )
}

@Composable
internal fun CompactEditorPalette(
    state: EditorUiState,
    onSelectTool: (EditorTool) -> Unit,
    onEraserMode: (EraserMode) -> Unit,
    onAddText: () -> Unit,
    onAddImage: () -> Unit,
    onImportPdf: () -> Unit,
    onCleanShape: () -> Unit,
    onConvertHandwriting: () -> Unit = {},
    settings: AppSettings = AppSettings(),
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit = {},
    enabled: Boolean = true,
    contentInsets: WindowInsets =
        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
    shortcuts: @Composable () -> Unit = {},
    bottomDock: Boolean = true,
) {
    var insertOpen by rememberSaveable { mutableStateOf(false) }
    var eraserMenuOpen by rememberSaveable { mutableStateOf(false) }
    var optionsTool by remember(state.tool) { mutableStateOf<EditorTool?>(null) }
    val selectedState = stringResource(R.string.selection_state_selected)
    val notSelectedState = stringResource(R.string.selection_state_not_selected)
    val tools =
        listOf(
            EditorTool.TYPE to "type",
            EditorTool.PEN to "pen",
            EditorTool.PENCIL to "pencil",
            EditorTool.HIGHLIGHTER to "highlighter",
            EditorTool.ERASER to "eraser",
            EditorTool.LASSO to "lasso",
        )
    val controls: @Composable () -> Unit = {
        val expandedTool = optionsTool
        if (expandedTool == null) {
            shortcuts()
        } else {
            BrushOptions(
                tool = expandedTool,
                enabled = enabled,
                settings = settings,
                onUpdate = onUpdateSettings,
                modifier = Modifier.fillMaxWidth().windowInsetsPadding(contentInsets.only(WindowInsetsSides.Horizontal))
                    .horizontalScroll(rememberScrollState()),
            )
        }
    }
    Surface(Modifier.testTag("compact-palette")) {
        Column {
            if (bottomDock) controls()
            HorizontalDivider()
            FlowRow(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(contentInsets),
            ) {
                tools.forEach { (tool, tag) ->
                    val selectedTool = state.tool == tool
                    val configurable = tool in CONFIGURABLE_EDITOR_TOOLS
                    val eraserState =
                        if (tool == EditorTool.ERASER) eraserModeLabel(state.eraserMode) else null
                    Box(Modifier.weight(1f).widthIn(min = 48.dp)) {
                        Surface(
                            enabled = enabled,
                            onClick = {
                                if (tool == EditorTool.ERASER && selectedTool) {
                                    eraserMenuOpen = true
                                } else if (selectedTool && configurable) {
                                    optionsTool = if (optionsTool == tool) null else tool
                                } else {
                                    optionsTool = null
                                    onSelectTool(tool)
                                }
                            },
                            color =
                                if (selectedTool) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    Color.Transparent
                                },
                            shape = RoundedCornerShape(10.dp),
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("compact-tool-$tag")
                                    .semantics {
                                        selected = selectedTool
                                        eraserState?.let { stateDescription = it }
                                    },
                        ) {
                            Box(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(toolIcon(tool)),
                                    contentDescription = toolLabel(tool),
                                    tint =
                                        toolbarToolTint(tool, selectedTool, settings),
                                )
                            }
                        }
                        if (tool == EditorTool.ERASER) {
                            DropdownMenu(
                                expanded = eraserMenuOpen && enabled,
                                onDismissRequest = { eraserMenuOpen = false },
                            ) {
                                EraserMode.entries.forEach { mode ->
                                    val modeSelected = state.eraserMode == mode
                                    val modeTag = if (mode == EraserMode.SEGMENT) "segment" else "stroke"
                                    DropdownMenuItem(
                                        text = { Text(eraserModeLabel(mode)) },
                                        onClick = {
                                            eraserMenuOpen = false
                                            onSelectTool(EditorTool.ERASER)
                                            onEraserMode(mode)
                                        },
                                        modifier =
                                            Modifier
                                                .testTag("compact-eraser-$modeTag")
                                                .semantics {
                                                    selected = modeSelected
                                                    stateDescription =
                                                        if (modeSelected) selectedState else notSelectedState
                                                },
                                    )
                                }
                            }
                        }
                    }
                }
                Box(Modifier.weight(1f).widthIn(min = 48.dp)) {
                    Surface(
                        onClick = { insertOpen = true },
                        enabled = enabled,
                        color = Color.Transparent,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("compact-insert"),
                    ) {
                        Box(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_add),
                                contentDescription = stringResource(R.string.insert),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    DropdownMenu(expanded = insertOpen && enabled, onDismissRequest = { insertOpen = false }) {
                        CompactMenuItem(R.string.text_object, "compact-insert-text") {
                            insertOpen = false
                            onAddText()
                        }
                        CompactMenuItem(R.string.tool_image, "compact-insert-image") {
                            insertOpen = false
                            onAddImage()
                        }
                        CompactMenuItem(R.string.import_pdf, "compact-insert-pdf") {
                            insertOpen = false
                            onImportPdf()
                        }
                        if (state.selectedStrokeIds.isNotEmpty()) {
                            CompactMenuItem(
                                R.string.convert_handwriting,
                                "compact-insert-convert",
                            ) {
                                insertOpen = false
                                onConvertHandwriting()
                            }
                            CompactMenuItem(R.string.tool_shape, "compact-insert-shape") {
                                insertOpen = false
                                onCleanShape()
                            }
                        }
                    }
                }
            }
            if (!bottomDock) controls()
        }
    }
}

@Composable
private fun CompactMenuItem(
    label: Int,
    tag: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val icon = when (label) {
        R.string.text_object, R.string.tool_text_box -> R.drawable.ic_text_fields
        R.string.tool_image -> R.drawable.ic_photo
        R.string.import_pdf -> R.drawable.ic_notebook
        R.string.undo -> R.drawable.ic_undo
        R.string.redo -> R.drawable.ic_redo
        R.string.settings -> R.drawable.ic_tune
        R.string.add_page -> R.drawable.ic_page_add
        R.string.search -> R.drawable.ic_search
        R.string.export_pdf -> R.drawable.ic_share
        R.string.open_beside -> R.drawable.ic_workspace
        R.string.focus_on -> R.drawable.ic_focus
        R.string.fit_sheet -> R.drawable.ic_fit
        else -> R.drawable.ic_stylus
    }
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        leadingIcon = { Icon(painterResource(icon), null) },
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.testTag(tag),
    )
}

@Composable
private fun BrushOptions(
    tool: EditorTool,
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val highlighter = tool == EditorTool.HIGHLIGHTER
    val currentWidth = if (highlighter) settings.highlighterWidth else settings.penWidth
    val currentColor = if (highlighter) settings.highlighterColorArgb else settings.penColorArgb
    val widthRange = if (highlighter) HIGHLIGHTER_WIDTH_RANGE else PEN_WIDTH_RANGE
    val widthLabel = stringResource(if (highlighter) R.string.highlighter_width else R.string.pen_width)
    var customColorOpen by rememberSaveable(tool) { mutableStateOf(false) }
    val colors = if (highlighter) HIGHLIGHTER_COLORS else PEN_COLOR_OPTIONS
    Row(
        modifier = modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BrushWidthControl(
            enabled = enabled,
            label = widthLabel,
            value = currentWidth,
            range = widthRange,
            color = Color(currentColor),
        ) { width ->
            onUpdate { current ->
                if (highlighter) {
                    current.copy(highlighterWidth = width)
                } else {
                    current.copy(penWidth = width)
                }
            }
        }
        colors.forEach { (tag, labelResource, colorArgb) ->
            val selectedColor =
                (currentColor and 0x00FFFFFF) == (colorArgb and 0x00FFFFFF)
            val swatchColor = Color(colorArgb).copy(alpha = (currentColor ushr 24) / 255f)
            val label = stringResource(labelResource)
            Surface(
                enabled = enabled,
                onClick = { onUpdate { it.withBrushRgb(highlighter, colorArgb) } },
                color = Color.Transparent,
                border = BorderStroke(if (selectedColor) 2.dp else 1.dp, if (selectedColor) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                shape = CircleShape,
                modifier =
                    Modifier
                        .size(48.dp)
                        .testTag("brush-color-$tag")
                        .semantics {
                            selected = selectedColor
                            contentDescription = label
                        },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Surface(color = swatchColor, shape = CircleShape, modifier = Modifier.size(24.dp)) {}
                }
            }
        }
        TextButton(
            onClick = { customColorOpen = true },
            enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp).testTag("brush-custom-color"),
        ) {
            Text(stringResource(R.string.brush_custom_color))
        }
        BrushOpacityControl(currentColor, highlighter, enabled) { alpha ->
            onUpdate { current ->
                if (highlighter) {
                    current.copy(highlighterColorArgb = (alpha shl 24) or (current.highlighterColorArgb and 0x00FFFFFF))
                } else {
                    current.copy(penColorArgb = (alpha shl 24) or (current.penColorArgb and 0x00FFFFFF))
                }
            }
        }
        if (!highlighter) {
            val smartShapesLabel = stringResource(R.string.smart_shapes)
            Surface(
                onClick = { onUpdate { current -> current.copy(shapeAssist = !current.shapeAssist) } },
                enabled = enabled,
                color = if (settings.shapeAssist) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = RoundedCornerShape(12.dp),
                modifier =
                    Modifier
                        .heightIn(min = 48.dp)
                        .testTag("brush-shape-assist")
                        .semantics {
                            role = Role.Switch
                            toggleableState = if (settings.shapeAssist) ToggleableState.On else ToggleableState.Off
                            contentDescription = smartShapesLabel
                        },
            ) {
                Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                    Text(smartShapesLabel, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
    if (customColorOpen) {
        BrushColorDialog(
            colorArgb = currentColor,
            enabled = enabled,
            onDismiss = { customColorOpen = false },
            onApply = { rgb ->
                onUpdate { current ->
                    if (highlighter) {
                        current.copy(highlighterColorArgb = (current.highlighterColorArgb and 0xFF000000.toInt()) or rgb)
                    } else {
                        current.copy(penColorArgb = (current.penColorArgb and 0xFF000000.toInt()) or rgb)
                    }
                }
                customColorOpen = false
            },
        )
    }
}

@Composable
private fun BrushOpacityControl(colorArgb: Int, highlighter: Boolean, enabled: Boolean, onChange: (Int) -> Unit) {
    val alpha = colorArgb ushr 24
    val range = if (highlighter) 10f..80f else 1f..100f
    var opacity by remember(alpha, highlighter) { mutableFloatStateOf((alpha * 100f / 255f).coerceIn(range)) }
    val label = stringResource(if (highlighter) R.string.highlighter_opacity else R.string.brush_opacity)
    val description = stringResource(R.string.highlighter_opacity_value, opacity.roundToInt())
    Column(
        Modifier.width(160.dp).padding(horizontal = 8.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(description, style = MaterialTheme.typography.labelMedium)
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            drawLine(
                color = Color(colorArgb).copy(alpha = opacity / 100f),
                start = androidx.compose.ui.geometry.Offset(8.dp.toPx(), size.height / 2f),
                end = androidx.compose.ui.geometry.Offset(size.width - 8.dp.toPx(), size.height / 2f),
                strokeWidth = 12.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
        }
        Slider(
            value = opacity,
            enabled = enabled,
            onValueChange = { if (it.isFinite()) opacity = it.coerceIn(range) },
            onValueChangeFinished = { onChange((opacity * 255f / 100f).roundToInt()) },
            valueRange = range,
            modifier = Modifier.fillMaxWidth().testTag(if (highlighter) "highlighter-opacity-slider" else "pen-opacity-slider").semantics {
                contentDescription = label
                stateDescription = description
            },
        )
    }
}

@Composable
private fun BrushColorDialog(colorArgb: Int, enabled: Boolean, onDismiss: () -> Unit, onApply: (Int) -> Unit) {
    var rgb by rememberSaveable { mutableStateOf(colorArgb and 0x00FFFFFF) }
    var hex by rememberSaveable { mutableStateOf(rgb.toString(16).padStart(6, '0').uppercase()) }
    val digits = hex.removePrefix("#")
    val valid = digits.length == 6 && digits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    val previewLabel = stringResource(R.string.brush_color_preview)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.brush_custom_color)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Canvas(Modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = previewLabel }) {
                    drawRect(Color.White)
                    drawRect(
                        Color(0xFF303030),
                        topLeft = androidx.compose.ui.geometry.Offset(size.width / 2f, 0f),
                        size = androidx.compose.ui.geometry.Size(size.width / 2f, size.height),
                    )
                    drawLine(
                        color = Color((colorArgb and 0xFF000000.toInt()) or rgb),
                        start = androidx.compose.ui.geometry.Offset(16.dp.toPx(), size.height / 2f),
                        end = androidx.compose.ui.geometry.Offset(size.width - 16.dp.toPx(), size.height / 2f),
                        strokeWidth = 20.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    )
                }
                OutlinedTextField(
                    value = hex,
                    onValueChange = { value ->
                        if (value.length <= 7) {
                            hex = value
                            val updated = value.removePrefix("#")
                            if (updated.length == 6 && updated.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                                rgb = updated.toInt(16)
                            }
                        }
                    },
                    label = { Text(stringResource(R.string.brush_color_hex)) },
                    supportingText = { Text(stringResource(R.string.brush_color_hex_hint)) },
                    isError = !valid,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("brush-color-hex"),
                )
                listOf(
                    Triple(16, "red", R.string.brush_color_red),
                    Triple(8, "green", R.string.brush_color_green),
                    Triple(0, "blue", R.string.brush_color_blue),
                ).forEach { (shift, tag, labelResource) ->
                    val channel = (rgb ushr shift) and 255
                    val label = stringResource(labelResource)
                    Text(stringResource(R.string.setting_value, label, channel), style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = channel.toFloat(),
                        onValueChange = { value ->
                            if (value.isFinite()) {
                                rgb = (rgb and (255 shl shift).inv()) or (value.roundToInt().coerceIn(0, 255) shl shift)
                                hex = rgb.toString(16).padStart(6, '0').uppercase()
                            }
                        },
                        valueRange = 0f..255f,
                        steps = 254,
                        modifier = Modifier.fillMaxWidth().testTag("brush-color-$tag-slider").semantics {
                            contentDescription = label
                        },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(rgb) }, enabled = valid && enabled, modifier = Modifier.testTag("brush-color-apply")) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("brush-color-cancel")) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun BrushWidthControl(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    color: Color,
    enabled: Boolean = true,
    onChange: (Float) -> Unit,
) {
    var sliderValue by remember(value) { mutableFloatStateOf(value) }
    val description = stringResource(R.string.setting_value, label, sliderValue.roundToInt())
    Column(
        Modifier.width(196.dp).padding(horizontal = 8.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(description, style = MaterialTheme.typography.labelMedium)
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(28.dp)
                .testTag("brush-width-preview")
                .semantics { contentDescription = description },
        ) {
            val progress = (sliderValue - range.start) / (range.endInclusive - range.start)
            val strokeWidth = 2.dp.toPx() + progress * (size.height - 4.dp.toPx())
            drawLine(
                color = color,
                start = androidx.compose.ui.geometry.Offset(8.dp.toPx(), size.height / 2f),
                end = androidx.compose.ui.geometry.Offset(size.width - 8.dp.toPx(), size.height / 2f),
                strokeWidth = strokeWidth,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
        }
        Slider(
            value = sliderValue,
            enabled = enabled,
            onValueChange = { if (it.isFinite()) sliderValue = it.coerceIn(range) },
            onValueChangeFinished = { onChange(sliderValue) },
            valueRange = range,
            modifier = Modifier.fillMaxWidth().testTag("brush-width-slider"),
        )
    }
}

@Composable
internal fun EditorToolBar(
    state: EditorUiState,
    onSelectTool: (EditorTool) -> Unit,
    onEraserMode: (EraserMode) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSearch: () -> Unit,
    onAddText: () -> Unit,
    onAddImage: () -> Unit,
    onImportPdf: () -> Unit,
    onCleanShape: () -> Unit,
    onConvertHandwriting: () -> Unit = {},
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    enabled: Boolean = true,
) {
    var optionsTool by remember { mutableStateOf<EditorTool?>(null) }
    var insertOpen by rememberSaveable { mutableStateOf(false) }
    Surface(modifier = Modifier.fillMaxWidth().testTag("editor-tool-bar")) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolbarIconAction(R.drawable.ic_undo, R.string.undo, "toolbar-undo", enabled && state.canUndo, onUndo)
            ToolbarIconAction(R.drawable.ic_redo, R.string.redo, "toolbar-redo", enabled && state.canRedo, onRedo)
            ToolbarIconAction(R.drawable.ic_search, R.string.search, "toolbar-search", enabled, onClick = onSearch)
            VerticalDivider(Modifier.height(32.dp).padding(horizontal = 4.dp))
            EditorTool.entries.forEach { tool ->
                val selected = state.tool == tool
                val configurable = tool in CONFIGURABLE_EDITOR_TOOLS
                val label = toolLabel(tool)
                Box {
                    Surface(
                        color =
                            if (selected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                Color.Transparent
                            },
                        shape = RoundedCornerShape(10.dp),
                        modifier =
                            Modifier
                                .size(48.dp)
                                .testTag("toolbar-tool-${tool.name.lowercase()}")
                                .selectable(
                                    selected = selected,
                                    enabled = enabled,
                                    onClick = {
                                        if (selected && configurable) {
                                            optionsTool = if (optionsTool == tool) null else tool
                                        } else {
                                            optionsTool = null
                                            onSelectTool(tool)
                                        }
                                    },
                                    role = Role.RadioButton,
                                ),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(toolIcon(tool)),
                                contentDescription = label,
                                tint = toolbarToolTint(tool, selected, settings),
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = optionsTool == tool && enabled,
                        onDismissRequest = { optionsTool = null },
                    ) {
                        when (tool) {
                            EditorTool.PEN,
                            EditorTool.PENCIL,
                            EditorTool.HIGHLIGHTER,
                            -> BrushOptions(
                                tool,
                                settings,
                                onUpdateSettings,
                                Modifier.width(520.dp).horizontalScroll(rememberScrollState()),
                                enabled = enabled,
                            )
                            EditorTool.ERASER ->
                                EraserMode.entries.forEach { mode ->
                                    val selectedMode = state.eraserMode == mode
                                    DropdownMenuItem(
                                        text = { Text(eraserModeLabel(mode)) },
                                        onClick = {
                                            optionsTool = null
                                            onEraserMode(mode)
                                        },
                                        modifier =
                                            Modifier
                                                .testTag(
                                                    if (mode == EraserMode.SEGMENT) {
                                                        "toolbar-eraser-segment"
                                                    } else {
                                                        "toolbar-eraser-stroke"
                                                    },
                                                )
                                                .semantics { this.selected = selectedMode },
                                    )
                                }
                            else -> Unit
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Box {
                ToolbarIconAction(
                    R.drawable.ic_add,
                    R.string.insert,
                    "toolbar-insert",
                    enabled = enabled,
                    onClick = { insertOpen = true },
                )
                DropdownMenu(expanded = insertOpen && enabled, onDismissRequest = { insertOpen = false }) {
                    CompactMenuItem(R.string.tool_text_box, "toolbar-insert-text") {
                        insertOpen = false
                        onAddText()
                    }
                    CompactMenuItem(R.string.tool_image, "toolbar-insert-image") {
                        insertOpen = false
                        onAddImage()
                    }
                    CompactMenuItem(R.string.import_pdf, "toolbar-insert-pdf") {
                        insertOpen = false
                        onImportPdf()
                    }
                    if (state.selectedStrokeIds.isNotEmpty()) {
                        CompactMenuItem(R.string.tool_shape, "toolbar-insert-shape") {
                            insertOpen = false
                            onCleanShape()
                        }
                        CompactMenuItem(
                            R.string.convert_handwriting,
                            "toolbar-insert-convert",
                        ) {
                            insertOpen = false
                            onConvertHandwriting()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolbarIconAction(
    icon: Int,
    label: Int,
    tag: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp).testTag(tag),
    ) {
        Icon(painterResource(icon), stringResource(label))
    }
}

@Composable
private fun toolbarToolTint(tool: EditorTool, selected: Boolean, settings: AppSettings): Color {
    if (selected) return MaterialTheme.colorScheme.onPrimaryContainer
    val color = when (tool) {
        EditorTool.HIGHLIGHTER -> Color(settings.highlighterColorArgb).copy(alpha = 1f)
        EditorTool.PEN, EditorTool.PENCIL -> Color(settings.penColorArgb).copy(alpha = 1f)
        else -> return MaterialTheme.colorScheme.onSurfaceVariant
    }
    val inkLuminance = color.luminance()
    val backgroundLuminance = MaterialTheme.colorScheme.surface.luminance()
    val contrast = (maxOf(inkLuminance, backgroundLuminance) + 0.05f) /
        (minOf(inkLuminance, backgroundLuminance) + 0.05f)
    return if (contrast >= 3f) color else MaterialTheme.colorScheme.onSurfaceVariant
}

private val CONFIGURABLE_EDITOR_TOOLS =
    setOf(EditorTool.PEN, EditorTool.PENCIL, EditorTool.HIGHLIGHTER, EditorTool.ERASER)

internal val PEN_COLOR_OPTIONS =
    listOf(
        Triple("black", R.string.brush_color_black, 0xFF202124.toInt()),
        Triple("blue", R.string.brush_color_blue, 0xFF3156D9.toInt()),
        Triple("red", R.string.brush_color_red, 0xFFD93F3F.toInt()),
        Triple("green", R.string.brush_color_green, 0xFF2E7D32.toInt()),
    )

@Composable
private fun SearchDialog(
    state: EditorUiState,
    onQuery: (String) -> Unit,
    onSelect: (NotebookSearchResult) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf(state.searchQuery) }
    var closing by remember { mutableStateOf(false) }
    val visibleResults = if (state.searchQuery == query) state.searchResults else emptyList()
    LaunchedEffect(query) {
        delay(250)
        if (!closing) onQuery(query)
    }
    AlertDialog(
        onDismissRequest = {
            closing = true
            onDismiss()
        },
        title = { Text(stringResource(R.string.search_notebook)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(256) },
                    label = { Text(stringResource(R.string.search_page_text)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("search-query"),
                )
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                    itemsIndexed(visibleResults) { _, result ->
                        TextButton(
                            onClick = {
                                closing = true
                                onSelect(result)
                            },
                            modifier = Modifier.fillMaxWidth().testTag("search-result-${result.page.pageIndex}"),
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(
                                    stringResource(if (result.pdfMatch == null) R.string.search_page_result else R.string.search_pdf_page_result, result.page.pageIndex + 1),
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    result.page.text.replace('\n', ' ').take(120),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                )
                            }
                        }
                    }
                }
                if (query.isNotBlank() && state.searchQuery == query) {
                    when {
                        state.searching -> Text(stringResource(R.string.searching_pdf_pages), style = MaterialTheme.typography.bodyMedium)
                        state.searchFailed ->
                            Text(stringResource(R.string.search_failed), style = MaterialTheme.typography.bodyMedium)
                        visibleResults.isEmpty() && state.searchMessage == null ->
                            Text(
                                stringResource(R.string.no_search_results),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                    }
                    state.searchMessage?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    closing = true
                    onDismiss()
                },
            ) { Text(stringResource(R.string.close)) }
        },
    )
}

@Composable
private fun ShapeDialog(onDismiss: () -> Unit, onSelect: (ShapeKind) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.clean_shape)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ShapeKind.entries.forEach { kind ->
                    TextButton(onClick = { onSelect(kind) }, modifier = Modifier.fillMaxWidth()) {
                        Text(shapeLabel(kind), modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
internal fun MathCandidatesDialog(
    candidates: List<InkMathCandidate>,
    onSelect: (InkMathCandidate) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.choose_math_result)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                candidates.forEachIndexed { index, candidate ->
                    TextButton(
                        onClick = { onSelect(candidate) },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("math-candidate-$index"),
                    ) {
                        Text(
                            "${candidate.expression.dropLast(1).trim()} = ${candidate.result}",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp).testTag("math-candidates-dismiss"),
            ) {
                Text(stringResource(R.string.dismiss))
            }
        },
    )
}

@Composable
internal fun HandwritingCandidatesDialog(
    candidates: List<String>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.convert_handwriting)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(stringResource(R.string.convert_handwriting_hint))
                candidates.forEachIndexed { index, candidate ->
                    TextButton(
                        onClick = { onSelect(candidate) },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("handwriting-candidate-$index"),
                    ) {
                        Text(candidate, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun shapeLabel(kind: ShapeKind): String =
    stringResource(
        when (kind) {
            ShapeKind.LINE -> R.string.shape_line
            ShapeKind.ARROW -> R.string.shape_arrow
            ShapeKind.ELLIPSE -> R.string.shape_ellipse
            ShapeKind.RECTANGLE -> R.string.shape_rectangle
            ShapeKind.TRIANGLE -> R.string.shape_triangle
        },
    )

@Composable
private fun toolLabel(tool: EditorTool): String =
    stringResource(
        when (tool) {
            EditorTool.TYPE -> R.string.tool_type
            EditorTool.PEN -> R.string.tool_pen
            EditorTool.PENCIL -> R.string.tool_pencil
            EditorTool.HIGHLIGHTER -> R.string.tool_highlighter
            EditorTool.ERASER -> R.string.tool_eraser
            EditorTool.LASSO -> R.string.tool_lasso
        },
    )

private fun toolIcon(tool: EditorTool): Int =
    when (tool) {
        EditorTool.TYPE -> R.drawable.ic_text_fields
        EditorTool.PEN -> R.drawable.ic_stylus
        EditorTool.PENCIL -> R.drawable.ic_pencil
        EditorTool.HIGHLIGHTER -> R.drawable.ic_highlighter
        EditorTool.ERASER -> R.drawable.ic_eraser
        EditorTool.LASSO -> R.drawable.ic_lasso_select
    }

@Composable
private fun eraserModeLabel(mode: EraserMode): String =
    stringResource(
        when (mode) {
            EraserMode.SEGMENT -> R.string.eraser_segment
            EraserMode.STROKE -> R.string.eraser_stroke
        },
    )

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun EditorTopBar(
    title: String,
    fingerDrawing: Boolean,
    onFingerDrawing: (Boolean) -> Unit,
    onFocus: () -> Unit,
    onFit: () -> Unit,
    failed: Boolean,
    onBack: () -> Unit,
    onAddPage: () -> Unit,
    onSettings: () -> Unit,
    onExport: () -> Unit,
    onExportWord: () -> Unit,
    onOpenBeside: (() -> Unit)? = null,
    controlsEnabled: Boolean = true,
) {
    val backDescription = stringResource(R.string.back)
    val addDescription = stringResource(R.string.add_page)
    val moreDescription = stringResource(R.string.more_options)
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    Column {
        TopAppBar(
            modifier = Modifier.testTag("editor-top-bar"),
            title = {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("editor-top-bar-title"),
                )
            },
            navigationIcon = {
                IconButton(onClick = onBack, enabled = controlsEnabled) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = backDescription)
                }
            },
            actions = {
                IconButton(
                    onClick = onAddPage,
                    enabled = controlsEnabled,
                ) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = addDescription)
                }
                Box {
                    IconButton(
                        onClick = { menuOpen = true },
                    ) {
                        Icon(painterResource(R.drawable.ic_more_vert), contentDescription = moreDescription)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        CompactMenuItem(R.string.focus_on, "hide-tools", controlsEnabled) {
                            menuOpen = false
                            onFocus()
                        }
                        CompactMenuItem(R.string.fit_sheet, "menu-fit", controlsEnabled) {
                            menuOpen = false
                            onFit()
                        }
                        FingerDrawingMenuItem(
                            checked = fingerDrawing,
                            enabled = controlsEnabled,
                            onCheckedChange = {
                                menuOpen = false
                                onFingerDrawing(it)
                            },
                        )
                        if (onOpenBeside != null) DropdownMenuItem(
                            text = { Text(stringResource(R.string.open_beside)) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_workspace), null) },
                            enabled = controlsEnabled,
                            modifier = Modifier.testTag("open-beside"),
                            onClick = { menuOpen = false; onOpenBeside() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.settings)) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_tune), null) },
                            enabled = controlsEnabled,
                            onClick = {
                                menuOpen = false
                                onSettings()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.export_pdf)) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_share), null) },
                            enabled = controlsEnabled,
                            onClick = {
                                menuOpen = false
                                onExport()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.export_word_text)) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_text_fields), contentDescription = null) },
                            enabled = controlsEnabled,
                            modifier = Modifier.testTag("export-word-text"),
                            onClick = { menuOpen = false; onExportWord() },
                        )
                    }
                }
            },
        )
        if (failed) {
            Text(
                text = stringResource(R.string.editor_error),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier =
                    Modifier
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

private fun safeFileName(value: String): String =
    value.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(100).ifBlank { "SeliaSheets notebook" }
