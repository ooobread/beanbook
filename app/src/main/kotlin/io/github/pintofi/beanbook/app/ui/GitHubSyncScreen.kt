package io.github.pintofi.beanbook.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.pintofi.beanbook.app.BeancountApplication
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.app.github.GitHubHistoryEntry
import io.github.pintofi.beanbook.app.github.GitHubSyncConfig
import io.github.pintofi.beanbook.app.github.GitHubSyncStatus
import io.github.pintofi.beanbook.app.ui.theme.BeancountTheme
import io.github.pintofi.beanbook.app.ui.theme.LedgerType
import io.github.pintofi.beanbook.app.ui.theme.Measure
import io.github.pintofi.beanbook.app.ui.theme.readableMeasureCentred
import io.github.pintofi.beanbook.core.data.GitHubTextDiff
import io.github.pintofi.beanbook.core.data.MirrorAction
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * GitHub bidirectional ledger sync screen under More.
 */
@Composable
fun GitHubSyncScreen(modifier: Modifier = Modifier) {
    val app = LocalContext.current.applicationContext as BeancountApplication
    val github = app.githubSync
    val activeId by app.projectsState.activeId.collectAsState()
    val projectId = activeId
    val config by github.config.collectAsState()
    val hasToken by github.hasToken.collectAsState()
    val status by github.status.collectAsState()
    val conflicts by github.conflicts.collectAsState()
    val message by github.message.collectAsState()
    val testing by github.testing.collectAsState()
    val testOutcome by github.testOutcome.collectAsState()
    val history by github.history.collectAsState()

    var editing by remember(projectId, config) { mutableStateOf(config == null) }
    var repoInput by remember(config) { mutableStateOf(config?.fullName.orEmpty()) }
    var branchInput by remember(config) { mutableStateOf(config?.branch ?: "main") }
    var subpathInput by remember(config) { mutableStateOf(config?.subpath.orEmpty()) }
    var tokenInput by remember(projectId) { mutableStateOf("") }
    var confirmingDisconnect by remember { mutableStateOf(false) }
    var diffTarget by remember { mutableStateOf<String?>(null) }

    Column(modifier = modifier.verticalScroll(rememberScrollState())) {
        FolioPage(modifier = Modifier.readableMeasureCentred()) {
            GitHubStatusCard(status)

            FolioHeading(stringResource(R.string.github_sync_repo_heading))
            FolioGroup {
                item {
                    if (editing || config == null) {
                        GitHubConfigForm(
                            repoInput = repoInput,
                            onRepoChange = { repoInput = it; github.clearTestOutcome() },
                            branchInput = branchInput,
                            onBranchChange = { branchInput = it; github.clearTestOutcome() },
                            subpathInput = subpathInput,
                            onSubpathChange = { subpathInput = it },
                            tokenInput = tokenInput,
                            onTokenChange = { tokenInput = it },
                            hasSavedToken = hasToken,
                            testing = testing,
                            testOutcome = testOutcome,
                            onTest = {
                                val chars = tokenInput.trim().takeIf { it.isNotEmpty() }?.toCharArray()
                                github.testConnection(repoInput, branchInput, chars)
                                chars?.fill('\u0000')
                            },
                            onSave = {
                                val id = projectId ?: return@GitHubConfigForm
                                val chars = tokenInput.trim().takeIf { it.isNotEmpty() }?.toCharArray()
                                val saved = github.saveConfiguration(
                                    projectId = id,
                                    repoInput = repoInput,
                                    branchInput = branchInput,
                                    subpathInput = subpathInput,
                                    tokenInput = chars,
                                    autoSync = config?.autoSync ?: true,
                                    syncOnResume = config?.syncOnResume ?: true,
                                )
                                chars?.fill('\u0000')
                                if (saved) {
                                    tokenInput = ""
                                    editing = false
                                }
                            },
                            onCancel = config?.let { { editing = false; tokenInput = "" } },
                        )
                    } else {
                        GitHubConnectedSummary(
                            config = config!!,
                            hasToken = hasToken,
                            onEdit = { editing = true },
                            onDisconnect = { confirmingDisconnect = true },
                        )
                    }
                }
            }

            if (config != null && projectId != null) {
                FolioHeading(stringResource(R.string.github_sync_options_heading))
                FolioGroup {
                    item {
                        FolioSwitchRow(
                            title = stringResource(R.string.github_sync_auto_title),
                            checked = config!!.autoSync,
                            onCheckedChange = { github.setAutoSync(projectId, it) },
                            detail = stringResource(R.string.github_sync_auto_detail),
                            icon = Icons.Outlined.Sync,
                        )
                    }
                    item {
                        FolioSwitchRow(
                            title = stringResource(R.string.github_sync_resume_title),
                            checked = config!!.syncOnResume,
                            onCheckedChange = { github.setSyncOnResume(projectId, it) },
                            detail = stringResource(R.string.github_sync_resume_detail),
                            icon = Icons.Outlined.CloudSync,
                        )
                    }
                }
                FolioNote(stringResource(R.string.github_sync_note))

                Button(
                    onClick = { github.sync(projectId, announce = true) },
                    enabled = !status.isRunning,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) {
                    Text(stringResource(R.string.github_sync_now_btn))
                }
            }

            message?.let {
                StatusLine(
                    it,
                    modifier = Modifier.padding(horizontal = Measure.indent),
                    onDismissError = rememberClear { a -> a.githubSync.clearMessage() },
                )
            }

            if (conflicts.isNotEmpty() && projectId != null) {
                FolioHeading(stringResource(R.string.github_sync_conflicts_heading))
                FolioGroup {
                    conflicts.forEach { conflict ->
                        item {
                            GitHubConflictRow(
                                conflict = conflict,
                                onViewDiff = { diffTarget = conflict.path },
                                onKeepMine = { github.keepMine(projectId, conflict.path) },
                                onKeepTheirs = { github.keepTheirs(projectId, conflict.path) },
                            )
                        }
                    }
                }
                FolioNote(stringResource(R.string.github_sync_conflict_note))
            }

            GitHubRecentActivity(history)
        }
    }

    if (confirmingDisconnect && projectId != null) {
        AlertDialog(
            onDismissRequest = { confirmingDisconnect = false },
            title = { Text(stringResource(R.string.github_sync_disconnect_title)) },
            text = { Text(stringResource(R.string.github_sync_disconnect_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmingDisconnect = false
                        github.disconnect(projectId)
                        repoInput = ""
                        branchInput = "main"
                        subpathInput = ""
                        tokenInput = ""
                        editing = true
                    },
                ) { Text(stringResource(R.string.github_sync_disconnect_btn)) }
            },
            dismissButton = {
                OutlinedButton(onClick = { confirmingDisconnect = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    diffTarget?.let { path ->
        if (projectId != null) {
            GitHubDiffDialog(
                projectId = projectId,
                path = path,
                onDismiss = { diffTarget = null },
            )
        }
    }
}

@Composable
private fun GitHubConfigForm(
    repoInput: String,
    onRepoChange: (String) -> Unit,
    branchInput: String,
    onBranchChange: (String) -> Unit,
    subpathInput: String,
    onSubpathChange: (String) -> Unit,
    tokenInput: String,
    onTokenChange: (String) -> Unit,
    hasSavedToken: Boolean,
    testing: Boolean,
    testOutcome: io.github.pintofi.beanbook.app.github.GitHubTestOutcome?,
    onTest: () -> Unit,
    onSave: () -> Unit,
    onCancel: (() -> Unit)?,
) {
    FolioBody {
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
            supportingText = stringResource(
                if (hasSavedToken) R.string.github_sync_token_saved_hint else R.string.github_sync_token_empty_hint,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        testOutcome?.let { outcome ->
            val msg = if (outcome.ok) {
                stringResource(
                    R.string.github_sync_test_ok,
                    outcome.repoFullName.orEmpty(),
                    outcome.defaultBranch.orEmpty(),
                )
            } else {
                outcome.errorMessage.orEmpty()
            }
            MessageBox(
                text = msg,
                kind = if (outcome.ok) NoticeKind.SUCCESS else NoticeKind.ERROR,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Measure.snug)) {
            OutlinedButton(
                onClick = onTest,
                enabled = repoInput.isNotBlank() && !testing,
            ) {
                Text(stringResource(if (testing) R.string.github_sync_testing else R.string.github_sync_test_btn))
            }
            Button(
                onClick = onSave,
                enabled = repoInput.isNotBlank(),
            ) {
                Text(stringResource(R.string.github_sync_save_btn))
            }
            if (onCancel != null) {
                OutlinedButton(onClick = onCancel) {
                    Text(stringResource(R.string.cancel))
                }
            }
        }
    }
}

@Composable
private fun GitHubConnectedSummary(
    config: GitHubSyncConfig,
    hasToken: Boolean,
    onEdit: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val detail = buildString {
        append(config.branch)
        if (config.subpath.isNotEmpty()) {
            append(" · ")
            append(config.subpath)
        }
        if (hasToken) {
            append(" · PAT")
        }
    }
    FolioBody {
        FolioRow(
            title = config.fullName,
            detail = detail,
            icon = Icons.Outlined.Key,
            tone = FolioTone.ACCENT,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Measure.snug)) {
            OutlinedButton(onClick = onEdit) {
                Text(stringResource(R.string.github_sync_edit_btn))
            }
            OutlinedButton(onClick = onDisconnect) {
                Text(stringResource(R.string.github_sync_disconnect_btn))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GitHubConflictRow(
    conflict: MirrorAction.Conflict,
    onViewDiff: () -> Unit,
    onKeepMine: () -> Unit,
    onKeepTheirs: () -> Unit,
) {
    FolioBody {
        Row(verticalAlignment = Alignment.Top) {
            StampMark(LedgerMark.ATTENTION, modifier = Modifier.padding(top = 2.dp, end = Measure.gap))
            Column(verticalArrangement = Arrangement.spacedBy(Measure.tight)) {
                Text(conflict.path, style = LedgerType.small)
                Text(
                    conflict.localizedGitHub(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Measure.snug),
            verticalArrangement = Arrangement.spacedBy(Measure.tight),
        ) {
            OutlinedButton(onClick = onViewDiff) {
                Text(stringResource(R.string.github_sync_view_diff))
            }
            OutlinedButton(onClick = onKeepMine) {
                Text(stringResource(R.string.github_sync_keep_mine))
            }
            OutlinedButton(onClick = onKeepTheirs) {
                Text(stringResource(R.string.github_sync_keep_theirs))
            }
        }
    }
}

@Composable
private fun GitHubDiffDialog(
    projectId: String,
    path: String,
    onDismiss: () -> Unit,
) {
    val app = LocalContext.current.applicationContext as BeancountApplication
    var loading by remember(path) { mutableStateOf(true) }
    var diffResult by remember(path) { mutableStateOf<GitHubTextDiff.DiffResult?>(null) }
    var errorText by remember(path) { mutableStateOf<String?>(null) }

    LaunchedEffect(projectId, path) {
        loading = true
        errorText = null
        app.githubSync.loadConflictDiff(projectId, path)
            .onSuccess { diffResult = it }
            .onFailure { errorText = it.message ?: "" }
        loading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.github_sync_diff_title, path)) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when {
                    loading -> Text(stringResource(R.string.github_sync_diff_loading))
                    errorText != null -> MessageBox(errorText.orEmpty(), kind = NoticeKind.ERROR)
                    else -> when (val diff = diffResult) {
                        is GitHubTextDiff.DiffResult.Binary ->
                            Text(stringResource(R.string.github_sync_diff_binary))
                        is GitHubTextDiff.DiffResult.Identical ->
                            Text(stringResource(R.string.github_sync_diff_identical))
                        is GitHubTextDiff.DiffResult.TooLarge ->
                            Text(
                                stringResource(
                                    R.string.github_sync_diff_too_large,
                                    diff.localLines,
                                    diff.remoteLines,
                                ),
                            )
                        is GitHubTextDiff.DiffResult.Lines -> {
                            if (diff.truncated) {
                                Text(
                                    stringResource(R.string.github_sync_diff_truncated),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            diff.lines.forEach { line ->
                                val prefix = when (line.kind) {
                                    GitHubTextDiff.LineKind.ADDED -> "+ "
                                    GitHubTextDiff.LineKind.REMOVED -> "- "
                                    GitHubTextDiff.LineKind.CONTEXT -> "  "
                                }
                                val color = when (line.kind) {
                                    GitHubTextDiff.LineKind.ADDED -> BeancountTheme.ledger.positive
                                    GitHubTextDiff.LineKind.REMOVED -> MaterialTheme.colorScheme.error
                                    GitHubTextDiff.LineKind.CONTEXT -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Text(
                                    text = prefix + line.text,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = color,
                                )
                            }
                        }
                        null -> Unit
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        },
    )
}

@Composable
private fun GitHubRecentActivity(history: List<GitHubHistoryEntry>) {
    FolioHeading(stringResource(R.string.github_sync_activity_heading))
    if (history.isEmpty()) {
        FolioNote(stringResource(R.string.github_sync_activity_empty))
        return
    }
    val format = remember { SimpleDateFormat("d MMM HH:mm", Locale.getDefault()) }
    FolioGroup {
        history.forEach { entry ->
            item {
                val kindLabel = stringResource(entry.kind.labelRes())
                FolioRow(
                    title = entry.detail,
                    detail = "$kindLabel · ${format.format(Date(entry.atEpochMs))}",
                    tone = if (entry.kind == GitHubHistoryEntry.Kind.FAILED) {
                        FolioTone.ATTENTION
                    } else {
                        FolioTone.PLAIN
                    },
                )
            }
        }
    }
}

@Composable
private fun MirrorAction.Conflict.localizedGitHub(): String = when (kind) {
    MirrorAction.Conflict.Kind.BOTH_CHANGED ->
        stringResource(R.string.github_conflict_both_changed, path)
    MirrorAction.Conflict.Kind.DELETED_HERE_CHANGED_THERE ->
        stringResource(R.string.github_conflict_deleted_here, path)
    MirrorAction.Conflict.Kind.CHANGED_HERE_DELETED_THERE ->
        stringResource(R.string.github_conflict_deleted_there_changed_here, path)
    MirrorAction.Conflict.Kind.DELETED_THERE ->
        stringResource(R.string.github_conflict_deleted_there, path)
}

private fun GitHubHistoryEntry.Kind.labelRes(): Int = when (this) {
    GitHubHistoryEntry.Kind.PULLED -> R.string.github_history_pulled
    GitHubHistoryEntry.Kind.PUSHED -> R.string.github_history_pushed
    GitHubHistoryEntry.Kind.REMOVED -> R.string.github_history_removed
    GitHubHistoryEntry.Kind.COMMIT -> R.string.github_history_committed
    GitHubHistoryEntry.Kind.CONFLICT -> R.string.github_history_conflict
    GitHubHistoryEntry.Kind.FAILED -> R.string.github_history_failed
}

@Composable
private fun GitHubStatusCard(status: GitHubSyncStatus) {
    val headline = when (status) {
        GitHubSyncStatus.NotConfigured -> stringResource(R.string.github_sync_status_off)
        is GitHubSyncStatus.Manual -> stringResource(R.string.github_sync_status_manual)
        is GitHubSyncStatus.Watching -> stringResource(R.string.github_sync_status_watching)
        GitHubSyncStatus.Checking -> stringResource(R.string.github_sync_status_checking)
        is GitHubSyncStatus.Downloading ->
            stringResource(R.string.github_sync_status_downloading, status.done, status.total)
        is GitHubSyncStatus.Uploading ->
            stringResource(R.string.github_sync_status_uploading, status.done, status.total)
        is GitHubSyncStatus.NeedsDecision ->
            if (status.count == 1) {
                stringResource(R.string.github_sync_status_conflicts_one)
            } else {
                stringResource(R.string.github_sync_status_conflicts_many, status.count)
            }
        is GitHubSyncStatus.Failed -> stringResource(R.string.github_sync_status_failed)
    }
    val detail = when (status) {
        GitHubSyncStatus.NotConfigured -> stringResource(R.string.github_sync_status_off_detail)
        is GitHubSyncStatus.Manual -> lastSyncedLabel(status.lastSyncAtEpochMs, status.lastCommitSha)
        is GitHubSyncStatus.Watching -> lastSyncedLabel(status.lastSyncAtEpochMs, status.lastCommitSha)
        GitHubSyncStatus.Checking, is GitHubSyncStatus.Downloading, is GitHubSyncStatus.Uploading ->
            stringResource(R.string.github_sync_status_checking)
        is GitHubSyncStatus.NeedsDecision -> stringResource(R.string.github_sync_status_conflicts_detail)
        is GitHubSyncStatus.Failed -> stringResource(R.string.github_sync_status_failed_detail, status.reason)
    }
    val tone = when (status) {
        is GitHubSyncStatus.NeedsDecision, is GitHubSyncStatus.Failed -> NoticeTone.PROBLEM
        else -> NoticeTone.QUIET
    }

    Notice(tone) {
        Column(verticalArrangement = Arrangement.spacedBy(Measure.snug)) {
            Text(headline, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodyMedium)
            when (status) {
                GitHubSyncStatus.Checking -> LedgerProgressRule()
                is GitHubSyncStatus.Downloading -> LedgerProgressRule(
                    progress = { if (status.total <= 0) 0f else status.done.toFloat() / status.total },
                )
                is GitHubSyncStatus.Uploading -> LedgerProgressRule(
                    progress = { if (status.total <= 0) 0f else status.done.toFloat() / status.total },
                )
                else -> Unit
            }
        }
    }
}

@Composable
private fun lastSyncedLabel(atEpochMs: Long?, commitSha: String?): String {
    val timeText = if (atEpochMs == null) {
        stringResource(R.string.github_sync_last_never)
    } else {
        val minutes = (System.currentTimeMillis() - atEpochMs) / 60_000
        when {
            minutes < 1L -> stringResource(R.string.github_sync_last_moment)
            minutes < 60L -> stringResource(R.string.github_sync_last_minutes, minutes)
            minutes < 24L * 60L -> stringResource(R.string.github_sync_last_hours, minutes / 60L)
            else -> stringResource(R.string.github_sync_last_days, minutes / (24L * 60L))
        }
    }
    return if (commitSha.isNullOrBlank()) timeText else "$timeText (${commitSha.take(7)})"
}
