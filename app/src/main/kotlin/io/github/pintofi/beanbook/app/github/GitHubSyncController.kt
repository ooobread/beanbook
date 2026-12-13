package io.github.pintofi.beanbook.app.github

import android.content.Context
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.app.github.GitHubHistoryEntry.Kind
import io.github.pintofi.beanbook.core.data.GitHubRepoRef
import io.github.pintofi.beanbook.core.data.GitHubSyncState
import io.github.pintofi.beanbook.core.data.GitHubTextDiff
import io.github.pintofi.beanbook.core.data.MirrorAction
import io.github.pintofi.beanbook.core.data.MirrorChoice
import io.github.pintofi.beanbook.core.data.ProjectWorkspace
import io.github.pintofi.beanbook.core.data.ProjectWriter
import io.github.pintofi.beanbook.core.data.WriteJournal
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface GitHubSyncStatus {
    data object NotConfigured : GitHubSyncStatus
    data class Manual(val lastSyncAtEpochMs: Long?, val lastCommitSha: String?) : GitHubSyncStatus
    data class Watching(val lastSyncAtEpochMs: Long?, val lastCommitSha: String?) : GitHubSyncStatus
    data object Checking : GitHubSyncStatus
    data class Downloading(val done: Int, val total: Int) : GitHubSyncStatus
    data class Uploading(val done: Int, val total: Int) : GitHubSyncStatus
    data class NeedsDecision(val count: Int) : GitHubSyncStatus
    data class Failed(val reason: String) : GitHubSyncStatus

    val isRunning: Boolean
        get() = this is Checking || this is Downloading || this is Uploading
}

data class GitHubTestOutcome(
    val ok: Boolean,
    val repoFullName: String? = null,
    val defaultBranch: String? = null,
    val isPrivate: Boolean = false,
    val canPush: Boolean = false,
    val branchExists: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * Coordinates GitHub sync settings, triggers, status, history, and repository import.
 */
class GitHubSyncController(
    workspace: ProjectWorkspace,
    private val journal: WriteJournal,
    writer: ProjectWriter,
    private val settings: GitHubSyncSettings,
    private val historyStore: GitHubSyncHistory,
    private val api: GitHubApi,
    private val scope: CoroutineScope,
    cacheDir: File,
    private val onLedgerUpdated: (projectId: String) -> Unit = {},
    onProjectImported: (projectId: String) -> Unit = {},
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val context: Context? = null,
) {
    private val state = GitHubSyncState(workspace)
    private val engine = GitHubSyncEngine(workspace, writer, settings, state, api, context)
    val importer = GitHubImportController(
        workspace = workspace,
        settings = settings,
        state = state,
        api = api,
        scope = scope,
        cacheDir = cacheDir,
        onProjectImported = onProjectImported,
        nowMs = nowMs,
        context = context,
    )

    private val passMutex = Mutex()
    private var autoSyncJob: Job? = null
    private val lastAttemptMs = HashMap<String, Long>()

    private val _config = MutableStateFlow<GitHubSyncConfig?>(null)
    val config: StateFlow<GitHubSyncConfig?> = _config.asStateFlow()

    private val _hasToken = MutableStateFlow(false)
    val hasToken: StateFlow<Boolean> = _hasToken.asStateFlow()

    private val _conflicts = MutableStateFlow<List<MirrorAction.Conflict>>(emptyList())
    val conflicts: StateFlow<List<MirrorAction.Conflict>> = _conflicts.asStateFlow()

    private val _status = MutableStateFlow<GitHubSyncStatus>(GitHubSyncStatus.NotConfigured)
    val status: StateFlow<GitHubSyncStatus> = _status.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _testing = MutableStateFlow(false)
    val testing: StateFlow<Boolean> = _testing.asStateFlow()

    private val _testOutcome = MutableStateFlow<GitHubTestOutcome?>(null)
    val testOutcome: StateFlow<GitHubTestOutcome?> = _testOutcome.asStateFlow()

    val history: StateFlow<List<GitHubHistoryEntry>> = historyStore.entries
    val autoSyncEnabled: Boolean get() = _config.value?.autoSync == true
    val syncOnResumeEnabled: Boolean get() = _config.value?.syncOnResume == true

    fun isConfiguredFor(projectId: String): Boolean = settings.config(projectId) != null

    fun useProject(projectId: String) {
        autoSyncJob?.cancel()
        settings.use(projectId)
        historyStore.use(projectId)
        _config.value = settings.config(projectId)
        _hasToken.value = settings.hasToken(projectId)
        _conflicts.value = emptyList()
        _message.value = null
        _testOutcome.value = null
        _status.value = restingStatus()
    }

    fun clearMessage() {
        _message.value = null
    }

    fun clearTestOutcome() {
        _testOutcome.value = null
    }

    fun testConnection(repoInput: String, branchInput: String, tokenInput: CharArray?) {
        val parsed = GitHubRepoRef.parseRepoInput(repoInput)
        if (parsed == null) {
            _testOutcome.value = GitHubTestOutcome(
                ok = false,
                errorMessage = str(
                    R.string.github_err_invalid_repo,
                    "Enter a valid GitHub repository such as owner/repo.",
                ),
            )
            return
        }
        val tokenCopy = tokenInput?.takeIf { it.isNotEmpty() }?.copyOf()
            ?: settings.project?.let { settings.readToken(it) }
        val branch = branchInput.trim()
        scope.launch {
            _testing.value = true
            try {
                _testOutcome.value = withContext(Dispatchers.IO) {
                    runCatching {
                        val repoInfo = api.getRepo(parsed.first, parsed.second, tokenCopy)
                        val targetBranch = branch.ifEmpty { repoInfo.defaultBranch }
                        if (!GitHubRepoRef.isValidBranch(targetBranch)) {
                            return@runCatching GitHubTestOutcome(
                                ok = false,
                                errorMessage = str(R.string.github_err_invalid_branch, "Invalid branch name."),
                            )
                        }
                        val head = runCatching {
                            api.getBranchHeadSha(parsed.first, parsed.second, targetBranch, tokenCopy)
                        }.getOrNull()
                        GitHubTestOutcome(
                            ok = true,
                            repoFullName = repoInfo.fullName,
                            defaultBranch = repoInfo.defaultBranch,
                            isPrivate = repoInfo.isPrivate,
                            canPush = repoInfo.canPush,
                            branchExists = head != null,
                        )
                    }.getOrElse { failure ->
                        GitHubTestOutcome(ok = false, errorMessage = GitHubSyncOps.explainError(failure, context))
                    }
                }
            } finally {
                tokenCopy?.fill('\u0000')
                _testing.value = false
            }
        }
    }

    fun saveConfiguration(
        projectId: String,
        repoInput: String,
        branchInput: String,
        subpathInput: String,
        tokenInput: CharArray?,
        clearExistingToken: Boolean = false,
        autoSync: Boolean = true,
        syncOnResume: Boolean = true,
    ): Boolean {
        val parsed = GitHubRepoRef.parseRepoInput(repoInput) ?: run {
            _message.value = str(
                R.string.github_save_invalid_repo,
                "Could not save: enter a valid GitHub repository (owner/repo).",
            )
            return false
        }
        val branch = branchInput.trim().ifEmpty { "main" }
        if (!GitHubRepoRef.isValidBranch(branch)) {
            _message.value = str(R.string.github_save_invalid_branch, "Could not save: invalid branch name.")
            return false
        }
        val subpath = GitHubRepoRef.normalizeSubpath(subpathInput) ?: run {
            _message.value = str(
                R.string.github_save_invalid_subpath,
                "Could not save: invalid repository subfolder.",
            )
            return false
        }
        val existing = settings.config(projectId)
        val sameTarget = existing != null &&
            existing.owner == parsed.first &&
            existing.repo == parsed.second &&
            existing.branch == branch &&
            existing.subpath == subpath
        val updated = GitHubSyncConfig(
            owner = parsed.first,
            repo = parsed.second,
            branch = branch,
            subpath = subpath,
            autoSync = autoSync,
            syncOnResume = syncOnResume,
            lastSyncAtEpochMs = if (sameTarget) existing?.lastSyncAtEpochMs else null,
            lastCommitSha = if (sameTarget) existing?.lastCommitSha else null,
        )
        settings.saveConfig(projectId, updated)
        applyTokenChange(projectId, tokenInput, clearExistingToken)
        if (!sameTarget) {
            state.clear(projectId)
            _conflicts.value = emptyList()
        }
        if (settings.project == projectId) {
            _config.value = updated
            _hasToken.value = settings.hasToken(projectId)
            _status.value = restingStatus()
        }
        _message.value = str(R.string.github_saved_settings, "Saved GitHub sync settings.")
        return true
    }

    private fun applyTokenChange(projectId: String, tokenInput: CharArray?, clearExistingToken: Boolean) {
        if (clearExistingToken) {
            settings.clearToken(projectId)
        } else if (tokenInput != null && tokenInput.isNotEmpty()) {
            val copy = tokenInput.copyOf()
            try {
                settings.saveToken(projectId, copy)
            } finally {
                copy.fill('\u0000')
            }
        }
    }

    fun setAutoSync(projectId: String, enabled: Boolean) {
        val current = settings.config(projectId) ?: return
        val next = current.copy(autoSync = enabled)
        settings.saveConfig(projectId, next)
        if (settings.project == projectId) {
            _config.value = next
            _status.value = restingStatus()
        }
    }

    fun setSyncOnResume(projectId: String, enabled: Boolean) {
        val current = settings.config(projectId) ?: return
        val next = current.copy(syncOnResume = enabled)
        settings.saveConfig(projectId, next)
        if (settings.project == projectId) _config.value = next
    }

    fun disconnect(projectId: String) {
        autoSyncJob?.cancel()
        settings.disconnect(projectId)
        state.clear(projectId)
        historyStore.clear(projectId)
        if (settings.project == projectId) {
            _config.value = null
            _hasToken.value = false
            _conflicts.value = emptyList()
            _testOutcome.value = null
            _status.value = GitHubSyncStatus.NotConfigured
            _message.value = str(
                R.string.github_disconnected,
                "Disconnected from GitHub. Local ledger files are unchanged.",
            )
        }
    }

    fun syncAfterCommit(projectId: String, operation: String) {
        if (operation.startsWith("github-") || operation.startsWith("mirror-")) return
        val cfg = settings.config(projectId) ?: return
        if (!cfg.autoSync) return
        autoSyncJob?.cancel()
        autoSyncJob = scope.launch {
            delay(AUTO_SYNC_DEBOUNCE_MS)
            syncBlocking(projectId, announce = false)
        }
    }

    fun syncOnResume(projectId: String) {
        val cfg = settings.config(projectId) ?: return
        if (!cfg.syncOnResume) return
        val last = lastAttemptMs[projectId] ?: 0L
        if (nowMs() - last < RESUME_COOLDOWN_MS) return
        sync(projectId, announce = false)
    }

    fun sync(projectId: String, announce: Boolean = true) {
        if (settings.project != projectId) return
        if (settings.config(projectId) == null) {
            if (announce) _message.value = str(R.string.github_connect_first, "Connect a GitHub repository first.")
            return
        }
        scope.launch { syncBlocking(projectId, announce) }
    }

    internal suspend fun syncBlocking(projectId: String, announce: Boolean = true) {
        passMutex.withLock {
            if (settings.project != projectId) return@withLock
            val cfg = settings.config(projectId) ?: return@withLock
            if (journal.pending(projectId).isNotEmpty()) return@withLock

            lastAttemptMs[projectId] = nowMs()
            _status.value = GitHubSyncStatus.Checking

            val outcome = withContext(Dispatchers.IO) {
                runCatching { engine.runPassWithRetries(projectId, cfg) { _status.value = it } }
            }
            outcome
                .onSuccess { result ->
                    recordHistory(result)
                    _conflicts.value = result.conflicts
                    val updatedCfg = settings.config(projectId)?.copy(
                        lastSyncAtEpochMs = nowMs(),
                        lastCommitSha = result.syncedCommitSha ?: cfg.lastCommitSha,
                    )
                    if (updatedCfg != null) {
                        settings.saveConfig(projectId, updatedCfg)
                        _config.value = updatedCfg
                    }
                    if (result.pulled.isNotEmpty()) onLedgerUpdated(projectId)
                    if (announce || hasChanges(result)) _message.value = describeOutcome(result)
                    _status.value = restingStatus()
                }
                .onFailure { failure ->
                    val reason = GitHubSyncOps.explainError(failure, context)
                    historyStore.record(listOf(GitHubHistoryEntry(nowMs(), Kind.FAILED, reason)))
                    _message.value = context?.getString(R.string.github_sync_failed_reason, reason)
                        ?: "Could not sync with GitHub: $reason"
                    _status.value = GitHubSyncStatus.Failed(reason)
                }
        }
    }

    private fun hasChanges(result: SyncPassOutcome): Boolean =
        result.pulled.isNotEmpty() ||
            result.pushed.isNotEmpty() ||
            result.deletedRemote.isNotEmpty() ||
            result.conflicts.isNotEmpty() ||
            result.refused.isNotEmpty()

    fun keepMine(projectId: String, path: String) = resolveConflict(projectId, path, MirrorChoice.KEEP_MINE)

    fun keepTheirs(projectId: String, path: String) = resolveConflict(projectId, path, MirrorChoice.KEEP_THEIRS)

    private fun resolveConflict(projectId: String, path: String, choice: MirrorChoice) {
        scope.launch { resolveConflictBlocking(projectId, path, choice) }
    }

    internal suspend fun resolveConflictBlocking(projectId: String, path: String, choice: MirrorChoice) {
        val seen = _conflicts.value.firstOrNull { it.path == path }?.kind ?: run {
            _message.value = context?.getString(R.string.mirror_not_in_conflict, path)
                ?: "\"$path\" is no longer in conflict."
            return
        }
        val cfg = settings.config(projectId) ?: run {
            _message.value = str(R.string.github_connect_first, "Connect a GitHub repository first.")
            return
        }
        var shouldSyncAfter = false
        passMutex.withLock {
            _status.value = GitHubSyncStatus.Checking
            val outcome = withContext(Dispatchers.IO) {
                runCatching { engine.applyResolution(projectId, cfg, path, seen, choice) }
            }
            outcome
                .onSuccess { pulled ->
                    _conflicts.value = _conflicts.value.filterNot { it.path == path }
                    if (pulled) onLedgerUpdated(projectId)
                    _message.value = context?.getString(R.string.github_resolved, path)
                        ?: "Done: resolved \"$path\"."
                    _status.value = restingStatus()
                    shouldSyncAfter = true
                }
                .onFailure { failure ->
                    val reason = GitHubSyncOps.explainError(failure, context)
                    _message.value = context?.getString(R.string.github_resolve_failed, path, reason)
                        ?: "Could not resolve \"$path\": $reason"
                    _status.value = GitHubSyncStatus.Failed(reason)
                }
        }
        if (shouldSyncAfter) syncBlocking(projectId, announce = false)
    }

    suspend fun loadConflictDiff(projectId: String, path: String): Result<GitHubTextDiff.DiffResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cfg = settings.config(projectId)
                    ?: error(str(R.string.github_not_configured, "GitHub sync is not configured."))
                engine.loadConflictDiff(projectId, cfg, path)
            }
        }

    private fun restingStatus(): GitHubSyncStatus {
        val cfg = _config.value
        val conflictCount = _conflicts.value.size
        return when {
            conflictCount > 0 -> GitHubSyncStatus.NeedsDecision(conflictCount)
            cfg == null -> GitHubSyncStatus.NotConfigured
            cfg.autoSync -> GitHubSyncStatus.Watching(cfg.lastSyncAtEpochMs, cfg.lastCommitSha)
            else -> GitHubSyncStatus.Manual(cfg.lastSyncAtEpochMs, cfg.lastCommitSha)
        }
    }

    private fun recordHistory(result: SyncPassOutcome) {
        val now = nowMs()
        val entries = buildList {
            result.pulled.forEach { add(GitHubHistoryEntry(now, Kind.PULLED, it)) }
            result.pushed.forEach { add(GitHubHistoryEntry(now, Kind.PUSHED, it)) }
            result.deletedRemote.forEach { add(GitHubHistoryEntry(now, Kind.REMOVED, it)) }
            result.conflicts.forEach { add(GitHubHistoryEntry(now, Kind.CONFLICT, it.path)) }
            result.refused.forEach { add(GitHubHistoryEntry(now, Kind.FAILED, it)) }
            if ((result.pushed.isNotEmpty() || result.deletedRemote.isNotEmpty()) && result.syncedCommitSha != null) {
                add(GitHubHistoryEntry(now, Kind.COMMIT, result.syncedCommitSha.take(7)))
            }
        }
        historyStore.record(entries)
    }

    private fun describeOutcome(result: SyncPassOutcome): String {
        val totalChanged = result.pulled.size + result.pushed.size + result.deletedRemote.size
        val pushedTotal = result.pushed.size + result.deletedRemote.size
        return when {
            result.refused.isNotEmpty() ->
                context?.getString(R.string.github_sync_unfinished, result.refused.first())
                    ?: "Could not finish sync: ${result.refused.first()}"
            result.conflicts.isNotEmpty() ->
                context?.getString(R.string.github_sync_with_conflicts, totalChanged, result.conflicts.size)
                    ?: "Synced $totalChanged file(s); ${result.conflicts.size} conflict(s) need your decision."
            totalChanged == 0 ->
                str(R.string.github_already_up_to_date, "Already up to date with GitHub.")
            else ->
                context?.getString(R.string.github_sync_done_counts, result.pulled.size, pushedTotal)
                    ?: "Done: pulled ${result.pulled.size}, pushed $pushedTotal."
        }
    }

    private fun str(resId: Int, fallback: String): String = context?.getString(resId) ?: fallback

    private companion object {
        const val AUTO_SYNC_DEBOUNCE_MS = 1_500L
        const val RESUME_COOLDOWN_MS = 30_000L
    }
}
