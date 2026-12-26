package com.majkeylab.seliadocs.backup

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.majkeylab.seliadocs.R

@Composable
internal fun BackupRoute(
    viewModel: BackupViewModel,
    onClose: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) { viewModel.refreshCounts() }
    BackupScreen(
        state = state,
        onClose = onClose,
        onExport = viewModel::export,
        onRestore = viewModel::restore,
    )
}

@Composable
internal fun LibraryReplacementReporter(
    replacementGeneration: Long,
    claimReplacement: () -> Long?,
    acknowledgeReplacement: suspend (Long) -> Unit,
    releaseReplacementClaim: (Long) -> Unit,
    onLibraryReplaced: () -> Unit,
) {
    LaunchedEffect(replacementGeneration) {
        val generation = claimReplacement() ?: return@LaunchedEffect
        try {
            onLibraryReplaced()
            acknowledgeReplacement(generation)
        } catch (failure: Throwable) {
            releaseReplacementClaim(generation)
            throw failure
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun BackupScreen(
    state: BackupUiState,
    onClose: () -> Unit,
    onExport: (android.net.Uri, BackupScope) -> Unit,
    onRestore: (android.net.Uri, RestoreMode) -> Unit,
) {
    BackHandler(enabled = state.running) {}
    var replaceConfirmation by rememberSaveable { mutableStateOf(false) }
    var choosingNotebook by rememberSaveable { mutableStateOf(false) }
    var pendingNotebookId by rememberSaveable { mutableStateOf<String?>(null) }
    val exportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME_TYPE)) { uri ->
            uri?.let { onExport(it, BackupScope.Library) }
        }
    val notebookLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME_TYPE)) { uri ->
            val id = pendingNotebookId
            pendingNotebookId = null
            if (uri != null && id != null) onExport(uri, BackupScope.Notebook(id))
        }
    val mergeLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { onRestore(it, RestoreMode.MERGE) }
        }
    val replaceLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { onRestore(it, RestoreMode.REPLACE) }
        }

    if (choosingNotebook) {
        AlertDialog(
            onDismissRequest = { choosingNotebook = false },
            title = { Text(stringResource(R.string.export_one_notebook)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(state.choices, key = { it.id }) { notebook ->
                        TextButton(
                            onClick = {
                                choosingNotebook = false
                                pendingNotebookId = notebook.id
                                notebookLauncher.launch(backupFileName(notebookTitle = notebook.title))
                            },
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(
                                    notebook.title.ifBlank { stringResource(R.string.untitled_notebook) },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val count = pluralStringResource(R.plurals.backup_page_count, notebook.pages, notebook.pages)
                                Text(
                                    if (notebook.trashed) {
                                        stringResource(R.string.backup_library_count, stringResource(R.string.trash), count)
                                    } else {
                                        count
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosingNotebook = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (replaceConfirmation) {
        AlertDialog(
            onDismissRequest = { replaceConfirmation = false },
            title = { Text(stringResource(R.string.replace_library_title)) },
            text = { Text(stringResource(R.string.replace_library_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        replaceConfirmation = false
                        replaceLauncher.launch(BACKUP_OPEN_MIME_TYPES)
                    },
                ) {
                    Text(
                        stringResource(R.string.replace_library),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { replaceConfirmation = false }) {
                    Text(stringResource(R.string.keep_existing_library))
                }
            },
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                modifier = Modifier.testTag("backup-top-bar"),
                title = {
                    Text(
                        stringResource(R.string.backup_restore),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("backup-top-bar-title"),
                    )
                },
                navigationIcon = {
                    TextButton(onClick = onClose, enabled = !state.running) {
                        Text(stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            LazyColumn(
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .widthIn(max = 720.dp)
                        .fillMaxWidth()
                        .fillMaxHeight(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                item {
                    Text(
                        stringResource(R.string.backup_intro),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                item {
                    BackupSection(
                        title = stringResource(R.string.backup_entire_library),
                        detail =
                            stringResource(
                                R.string.backup_library_count,
                                pluralStringResource(R.plurals.backup_notebook_count, state.notebooks, state.notebooks),
                                pluralStringResource(R.plurals.backup_page_count, state.pages, state.pages),
                            ),
                    ) {
                        Text(
                            stringResource(R.string.backup_export_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = { exportLauncher.launch(backupFileName()) },
                            enabled = !state.running,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.export_library))
                        }
                        state.exportLimitMessage?.let { message ->
                            Text(
                                stringResource(message),
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                        if (state.notebooks > 1) {
                            TextButton(
                                onClick = { choosingNotebook = true },
                                enabled = !state.running,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.export_one_notebook))
                            }
                        }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(
                            stringResource(R.string.restore_backup),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            stringResource(R.string.restore_intro),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = { mergeLauncher.launch(BACKUP_OPEN_MIME_TYPES) },
                            enabled = !state.running,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.merge_backup))
                        }
                        Text(
                            stringResource(R.string.merge_backup_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        HorizontalDivider()
                        TextButton(
                            onClick = { replaceConfirmation = true },
                            enabled = !state.running,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                stringResource(R.string.replace_library),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Text(
                            stringResource(R.string.replace_library_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                state.status?.let { status ->
                    item {
                        Surface(
                            color =
                                if (state.failed) {
                                    MaterialTheme.colorScheme.errorContainer
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer
                                },
                            shape = RoundedCornerShape(10.dp),
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .semantics { liveRegion = LiveRegionMode.Polite },
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (state.running) LinearProgressIndicator(Modifier.fillMaxWidth())
                                Text(status, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BackupSection(
    title: String,
    detail: String,
    content: @Composable () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            content()
        }
    }
}

private val BACKUP_OPEN_MIME_TYPES =
    arrayOf(BACKUP_MIME_TYPE, "application/octet-stream", "application/x-zip-compressed")
