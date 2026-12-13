package io.github.pintofi.beanbook.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.pintofi.beanbook.app.BeancountApplication
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.app.github.GitHubImportPreview
import io.github.pintofi.beanbook.app.github.GitHubImportState
import io.github.pintofi.beanbook.app.ui.theme.Measure
import io.github.pintofi.beanbook.core.data.GitHubSyncScope

/**
 * Modal wizard for cloning a Beancount repository from GitHub and binding it to GitHub sync.
 */
@Composable
fun GitHubImportHost(onImported: (String) -> Unit) {
    val app = LocalContext.current.applicationContext as BeancountApplication
    val importer = app.githubSync.importer
    val state by importer.importState.collectAsState()
    val importedProject by importer.importedProject.collectAsState()
    LaunchedEffect(importedProject) {
        val id = importedProject ?: return@LaunchedEffect
        importer.consumeImportedProject()
        onImported(id)
    }
    if (state is GitHubImportState.Closed) return

    var repoInput by remember { mutableStateOf("") }
    var branchInput by remember { mutableStateOf("") }
    var subpathInput by remember { mutableStateOf("") }
    var tokenInput by remember { mutableStateOf("") }
    var chosenMain by remember { mutableStateOf("") }
    var createNewMain by remember { mutableStateOf(false) }
    var newMainName by remember { mutableStateOf("") }
    var includeExistingMain by remember { mutableStateOf(true) }
    var titleInput by remember { mutableStateOf("") }
    var enableAutoSync by remember { mutableStateOf(true) }

    val currentPreview = (state as? GitHubImportState.Preview)?.preview
        ?: (state as? GitHubImportState.Error)?.backToPreview
    LaunchedEffect(currentPreview?.repoFullName, currentPreview?.headCommitSha) {
        if (currentPreview != null) {
            val hasCandidates = currentPreview.mainCandidates.isNotEmpty()
            chosenMain = currentPreview.mainCandidates.firstOrNull().orEmpty()
            createNewMain = !hasCandidates
            newMainName = GitHubSyncScope.suggestNewMainFile(currentPreview.entriesByLocalPath.keys)
            includeExistingMain = hasCandidates
            titleInput = currentPreview.suggestedTitle
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (state !is GitHubImportState.Inspecting && state !is GitHubImportState.Importing) {
                tokenInput = ""
                importer.closeImportDialog()
            }
        },
        title = { Text(stringResource(R.string.github_import_title)) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Measure.snug),
            ) {
                when (val current = state) {
                    GitHubImportState.Closed -> Unit
                    GitHubImportState.Form -> ImportFormFields(
                        repoInput = repoInput,
                        onRepoChange = { repoInput = it },
                        branchInput = branchInput,
                        onBranchChange = { branchInput = it },
                        subpathInput = subpathInput,
                        onSubpathChange = { subpathInput = it },
                        tokenInput = tokenInput,
                        onTokenChange = { tokenInput = it },
                    )
                    GitHubImportState.Inspecting -> {
                        Text(stringResource(R.string.github_import_inspecting))
                        LedgerProgressRule()
                    }
                    is GitHubImportState.Preview -> ImportPreviewFields(
                        preview = current.preview,
                        chosenMain = chosenMain,
                        onChooseMain = {
                            chosenMain = it
                            createNewMain = false
                        },
                        createNewMain = createNewMain,
                        onSelectCreateNew = { createNewMain = true },
                        newMainName = newMainName,
                        onNewMainNameChange = { newMainName = it },
                        includeExistingMain = includeExistingMain,
                        onIncludeExistingChange = { includeExistingMain = it },
                        titleInput = titleInput,
                        onTitleChange = { titleInput = it },
                        enableAutoSync = enableAutoSync,
                        onAutoSyncChange = { enableAutoSync = it },
                    )
                    is GitHubImportState.Importing -> {
                        Text(current.stage)
                        LedgerProgressRule()
                    }
                    is GitHubImportState.Error -> {
                        MessageBox(current.message, kind = NoticeKind.ERROR)
                        if (current.backToPreview == null) {
                            ImportFormFields(
                                repoInput = repoInput,
                                onRepoChange = { repoInput = it },
                                branchInput = branchInput,
                                onBranchChange = { branchInput = it },
                                subpathInput = subpathInput,
                                onSubpathChange = { subpathInput = it },
                                tokenInput = tokenInput,
                                onTokenChange = { tokenInput = it },
                            )
                        } else {
                            ImportPreviewFields(
                                preview = current.backToPreview,
                                chosenMain = chosenMain,
                                onChooseMain = {
                                    chosenMain = it
                                    createNewMain = false
                                },
                                createNewMain = createNewMain,
                                onSelectCreateNew = { createNewMain = true },
                                newMainName = newMainName,
                                onNewMainNameChange = { newMainName = it },
                                includeExistingMain = includeExistingMain,
                                onIncludeExistingChange = { includeExistingMain = it },
                                titleInput = titleInput,
                                onTitleChange = { titleInput = it },
                                enableAutoSync = enableAutoSync,
                                onAutoSyncChange = { enableAutoSync = it },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            when (val current = state) {
                GitHubImportState.Form -> Button(
                    onClick = {
                        val chars = tokenInput.trim().takeIf { it.isNotEmpty() }?.toCharArray()
                        importer.inspectRepositoryForImport(repoInput, branchInput, subpathInput, chars)
                        chars?.fill('\u0000')
                    },
                    enabled = repoInput.isNotBlank(),
                ) { Text(stringResource(R.string.github_import_inspect_btn)) }

                is GitHubImportState.Preview -> Button(
                    onClick = {
                        importer.importFromPreview(
                            preview = current.preview,
                            chosenMainPath = chosenMain,
                            projectTitle = titleInput,
                            enableAutoSync = enableAutoSync,
                            createNewMain = createNewMain,
                            newMainPath = newMainName,
                            includeExistingMain = includeExistingMain,
                        )
                    },
                    enabled = if (createNewMain) newMainName.isNotBlank() else chosenMain.isNotBlank(),
                ) { Text(stringResource(R.string.github_import_start_btn)) }

                is GitHubImportState.Error -> {
                    val preview = current.backToPreview
                    if (preview != null) {
                        Button(
                            onClick = {
                                importer.importFromPreview(
                                    preview = preview,
                                    chosenMainPath = chosenMain,
                                    projectTitle = titleInput,
                                    enableAutoSync = enableAutoSync,
                                    createNewMain = createNewMain,
                                    newMainPath = newMainName,
                                    includeExistingMain = includeExistingMain,
                                )
                            },
                            enabled = if (createNewMain) newMainName.isNotBlank() else chosenMain.isNotBlank(),
                        ) { Text(stringResource(R.string.github_import_start_btn)) }
                    } else {
                        Button(
                            onClick = {
                                val chars = tokenInput.trim().takeIf { it.isNotEmpty() }?.toCharArray()
                                importer.inspectRepositoryForImport(repoInput, branchInput, subpathInput, chars)
                                chars?.fill('\u0000')
                            },
                            enabled = repoInput.isNotBlank(),
                        ) { Text(stringResource(R.string.github_import_inspect_btn)) }
                    }
                }
                else -> Unit
            }
        },
        dismissButton = {
            if (state !is GitHubImportState.Inspecting && state !is GitHubImportState.Importing) {
                OutlinedButton(
                    onClick = {
                        tokenInput = ""
                        importer.closeImportDialog()
                    },
                ) { Text(stringResource(R.string.cancel)) }
            }
        },
    )

    // Clear token field once import closes cleanly
    LaunchedEffect(state) {
        if (state is GitHubImportState.Closed) {
            tokenInput = ""
        }
    }
}

@Composable
private fun ImportFormFields(
    repoInput: String,
    onRepoChange: (String) -> Unit,
    branchInput: String,
    onBranchChange: (String) -> Unit,
    subpathInput: String,
    onSubpathChange: (String) -> Unit,
    tokenInput: String,
    onTokenChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = repoInput,
        onValueChange = onRepoChange,
        label = { Text(stringResource(R.string.github_sync_repo_label)) },
        placeholder = { Text(stringResource(R.string.github_sync_repo_hint)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = branchInput,
        onValueChange = onBranchChange,
        label = { Text(stringResource(R.string.github_sync_branch_label)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = subpathInput,
        onValueChange = onSubpathChange,
        label = { Text(stringResource(R.string.github_sync_subpath_label)) },
        placeholder = { Text(stringResource(R.string.github_sync_subpath_hint)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    PasswordField(
        value = tokenInput,
        onValueChange = onTokenChange,
        label = stringResource(R.string.github_sync_token_label),
        supportingText = stringResource(R.string.github_sync_token_empty_hint),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ImportPreviewFields(
    preview: GitHubImportPreview,
    chosenMain: String,
    onChooseMain: (String) -> Unit,
    createNewMain: Boolean,
    onSelectCreateNew: () -> Unit,
    newMainName: String,
    onNewMainNameChange: (String) -> Unit,
    includeExistingMain: Boolean,
    onIncludeExistingChange: (Boolean) -> Unit,
    titleInput: String,
    onTitleChange: (String) -> Unit,
    enableAutoSync: Boolean,
    onAutoSyncChange: (Boolean) -> Unit,
) {
    Text(
        stringResource(R.string.github_import_found_files, preview.entriesByLocalPath.size, preview.repoFullName),
        style = MaterialTheme.typography.bodyMedium,
    )
    OutlinedTextField(
        value = titleInput,
        onValueChange = onTitleChange,
        label = { Text(stringResource(R.string.github_import_ledger_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Text(
        stringResource(R.string.github_import_choose_main),
        style = MaterialTheme.typography.titleSmall,
    )
    Column {
        preview.mainCandidates.take(8).forEach { candidate ->
            val selected = !createNewMain && candidate == chosenMain
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = { onChooseMain(candidate) },
                    )
                    .padding(vertical = 4.dp),
            ) {
                RadioButton(selected = selected, onClick = null)
                Text(
                    candidate,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .selectable(
                    selected = createNewMain,
                    role = Role.RadioButton,
                    onClick = onSelectCreateNew,
                )
                .padding(vertical = 4.dp),
        ) {
            RadioButton(selected = createNewMain, onClick = null)
            Text(
                stringResource(R.string.github_import_create_new_main),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
    if (createNewMain) {
        OutlinedTextField(
            value = newMainName,
            onValueChange = onNewMainNameChange,
            label = { Text(stringResource(R.string.github_import_new_main_label)) },
            placeholder = { Text(stringResource(R.string.github_import_new_main_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        preview.mainCandidates.firstOrNull()?.let { baseMain ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    stringResource(R.string.github_import_include_existing, baseMain),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = includeExistingMain, onCheckedChange = onIncludeExistingChange)
            }
        }
        Text(
            stringResource(R.string.github_import_new_main_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            stringResource(R.string.github_import_auto_sync),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = enableAutoSync, onCheckedChange = onAutoSyncChange)
    }
}
