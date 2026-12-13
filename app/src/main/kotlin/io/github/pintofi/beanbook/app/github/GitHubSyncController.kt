package io.github.pintofi.beanbook.app.github

import io.github.pintofi.beanbook.app.github.GitHubHistoryEntry.Kind
import io.github.pintofi.beanbook.core.data.ErrorPolicy
import io.github.pintofi.beanbook.core.data.FileChange
import io.github.pintofi.beanbook.core.data.GitHubRepoRef
import io.github.pintofi.beanbook.core.data.GitHubSyncScope
import io.github.pintofi.beanbook.core.data.GitHubSyncSnapshot
import io.github.pintofi.beanbook.core.data.GitHubSyncState
import io.github.pintofi.beanbook.core.data.GitHubTextDiff
import io.github.pintofi.beanbook.core.data.GitHubTreeEntry
import io.github.pintofi.beanbook.core.data.GitObjectHash
import io.github.pintofi.beanbook.core.data.MirrorAction
import io.github.pintofi.beanbook.core.data.MirrorChoice
import io.github.pintofi.beanbook.core.data.MirrorPlan
import io.github.pintofi.beanbook.core.data.MirrorResolution
import io.github.pintofi.beanbook.core.data.ProjectImporter
import io.github.pintofi.beanbook.core.data.ProjectRegistry
import io.github.pintofi.beanbook.core.data.ProjectWorkspace
import io.github.pintofi.beanbook.core.data.ProjectWriter
import io.github.pintofi.beanbook.core.data.WriteJournal
import io.github.pintofi.beanbook.core.data.WriteResult
import io.github.pintofi.beanbook.core.data.ImportResult
import java.io.File
import java.time.Instant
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

data class GitHubImportPreview(
    val ref: GitHubRepoRef,
    val repoFullName: String,
    val isPrivate: Boolean,
    val headCommitSha: String,
    val mainCandidates: List<String>,
    val suggestedTitle: String,
    internal val entriesByLocalPath: Map<String, GitHubTreeEntry>,
)

sealed interface GitHubImportState {
    data object Closed : GitHubImportState
    data object Form : GitHubImportState
    data object Inspecting : GitHubImportState
    data class Preview(val preview: GitHubImportPreview) : GitHubImportState
    data class Importing(val stage: String) : GitHubImportState
    data class Error(val message: String, val backToPreview: GitHubImportPreview? = null) : GitHubImportState
}

/**
 * Coordinates bidirectional GitHub sync and initial GitHub repository import.
 */
class GitHubSyncController(
    private val workspace: ProjectWorkspace,
    private val journal: WriteJournal,
    private val writer: ProjectWriter,
    private val settings: GitHubSyncSettings,
    private val historyStore: GitHubSyncHistory,
    private val api: GitHubApi,
    private val scope: CoroutineScope,
    private val cacheDir: File,
    private val onLedgerUpdated: (projectId: String) -> Unit = {},
    private val onProjectImported: (projectId: String) -> Unit = {},
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val state = GitHubSyncState(workspace)
    private val passMutex = Mutex()
    private var autoSyncJob: Job? = null
    private val lastAttemptMs = HashMap<String, Long>()
    private var pendingImportToken: CharArray? = null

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

    private val _importState = MutableStateFlow<GitHubImportState>(GitHubImportState.Closed)
    val importState: StateFlow<GitHubImportState> = _importState.asStateFlow()

    private val _importedProject = MutableStateFlow<String?>(null)
    val importedProject: StateFlow<String?> = _importedProject.asStateFlow()

    fun consumeImportedProject() {
        _importedProject.value = null
    }

    val history: StateFlow<List<GitHubHistoryEntry>> = historyStore.entries

    val autoSyncEnabled: Boolean
        get() = _config.value?.autoSync == true

    val syncOnResumeEnabled: Boolean
        get() = _config.value?.syncOnResume == true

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
                errorMessage = "Enter a valid GitHub repository such as owner/repo.",
            )
            return
        }
        val tokenCopy = tokenInput?.takeIf { it.isNotEmpty() }?.copyOf()
        val branch = branchInput.trim()
        scope.launch {
            _testing.value = true
            try {
                val outcome = withContext(Dispatchers.IO) {
                    runCatching {
                        val repoInfo = api.getRepo(parsed.first, parsed.second, tokenCopy)
                        val targetBranch = branch.ifEmpty { repoInfo.defaultBranch }
                        if (!GitHubRepoRef.isValidBranch(targetBranch)) {
                            return@runCatching GitHubTestOutcome(ok = false, errorMessage = "Invalid branch name.")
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
                        GitHubTestOutcome(ok = false, errorMessage = GitHubSyncOps.explainError(failure))
                    }
                }
                _testOutcome.value = outcome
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
            _message.value = "Could not save: enter a valid GitHub repository (owner/repo)."
            return false
        }
        val branch = branchInput.trim().ifEmpty { "main" }
        if (!GitHubRepoRef.isValidBranch(branch)) {
            _message.value = "Could not save: invalid branch name."
            return false
        }
        val subpath = GitHubRepoRef.normalizeSubpath(subpathInput) ?: run {
            _message.value = "Could not save: invalid repository subfolder."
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
        if (!sameTarget) {
            state.clear(projectId)
            _conflicts.value = emptyList()
        }
        if (settings.project == projectId) {
            _config.value = updated
            _hasToken.value = settings.hasToken(projectId)
            _status.value = restingStatus()
        }
        _message.value = "Saved GitHub sync settings."
        return true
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
        if (settings.project == projectId) {
            _config.value = next
        }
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
            _message.value = "Disconnected from GitHub. Local ledger files are unchanged."
        }
    }

    fun syncAfterCommit(projectId: String, operation: String) {
        if (operation.startsWith("github-") || operation.startsWith("mirror-")) return
        val cfg = settings.config(projectId) ?: return
        if (!cfg.autoSync) return
        autoSyncJob?.cancel()
        autoSyncJob = scope.launch {
            delay(AUTO_SYNC_DEBOUNCE_MS)
            syncInternal(projectId, announce = false)
        }
    }

    fun syncOnResume(projectId: String) {
        val cfg = settings.config(projectId) ?: return
        if (!cfg.syncOnResume) return
        val last = lastAttemptMs[projectId] ?: 0L
        if (nowMs() - last < RESUME_COOLDOWN_MS) return
        syncInternal(projectId, announce = false)
    }

    fun sync(projectId: String, announce: Boolean = true) {
        syncInternal(projectId, announce = announce)
    }

    private fun syncInternal(projectId: String, announce: Boolean) {
        if (settings.project != projectId) return
        if (settings.config(projectId) == null) {
            if (announce) _message.value = "Connect a GitHub repository first."
            return
        }
        scope.launch {
            syncBlocking(projectId, announce)
        }
    }

    internal suspend fun syncBlocking(projectId: String, announce: Boolean = true) {
        passMutex.withLock {
            if (settings.project != projectId) return@withLock
            val cfg = settings.config(projectId) ?: return@withLock
            if (journal.pending(projectId).isNotEmpty()) return@withLock

            lastAttemptMs[projectId] = nowMs()
            _status.value = GitHubSyncStatus.Checking

            val outcome = withContext(Dispatchers.IO) {
                runCatching { runPassWithRetries(projectId, cfg) }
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
                    if (result.pulled.isNotEmpty()) {
                        onLedgerUpdated(projectId)
                    }
                    if (announce || result.pulled.isNotEmpty() || result.pushed.isNotEmpty() ||
                        result.conflicts.isNotEmpty() || result.refused.isNotEmpty()
                    ) {
                        _message.value = describeOutcome(result)
                    }
                    _status.value = restingStatus()
                }
                .onFailure { failure ->
                    val reason = GitHubSyncOps.explainError(failure)
                    historyStore.record(
                        listOf(GitHubHistoryEntry(nowMs(), Kind.FAILED, reason)),
                    )
                    _message.value = "Could not sync with GitHub: $reason"
                    _status.value = GitHubSyncStatus.Failed(reason)
                }
        }
    }

    fun keepMine(projectId: String, path: String) = resolveConflict(projectId, path, MirrorChoice.KEEP_MINE)

    fun keepTheirs(projectId: String, path: String) = resolveConflict(projectId, path, MirrorChoice.KEEP_THEIRS)

    private fun resolveConflict(projectId: String, path: String, choice: MirrorChoice) {
        scope.launch {
            resolveConflictBlocking(projectId, path, choice)
        }
    }

    internal suspend fun resolveConflictBlocking(projectId: String, path: String, choice: MirrorChoice) {
        val seen = _conflicts.value.firstOrNull { it.path == path }?.kind ?: run {
            _message.value = "\"$path\" is no longer in conflict."
            return
        }
        val cfg = settings.config(projectId) ?: run {
            _message.value = "Connect a GitHub repository first."
            return
        }
        var shouldSyncAfter = false
        passMutex.withLock {
            _status.value = GitHubSyncStatus.Checking
            val outcome = withContext(Dispatchers.IO) {
                runCatching { applyResolution(projectId, cfg, path, seen, choice) }
            }
            outcome
                .onSuccess { pulled ->
                    _conflicts.value = _conflicts.value.filterNot { it.path == path }
                    if (pulled) onLedgerUpdated(projectId)
                    _message.value = "Done: resolved \"$path\"."
                    _status.value = restingStatus()
                    shouldSyncAfter = true
                }
                .onFailure { failure ->
                    val reason = GitHubSyncOps.explainError(failure)
                    _message.value = "Could not resolve \"$path\": $reason"
                    _status.value = GitHubSyncStatus.Failed(reason)
                }
        }
        if (shouldSyncAfter) syncBlocking(projectId, announce = false)
    }

    suspend fun loadConflictDiff(projectId: String, path: String): Result<GitHubTextDiff.DiffResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cfg = settings.config(projectId) ?: error("GitHub sync is not configured.")
                val token = settings.readToken(projectId)
                try {
                    val projectDir = workspace.projectDir(projectId)
                    val localFile = File(projectDir, path)
                    val localBytes = if (localFile.isFile) localFile.readBytes() else null
                    val headSha = api.getBranchHeadSha(cfg.owner, cfg.repo, cfg.branch, token)
                    val remoteBytes = if (headSha != null) {
                        val commit = api.getCommit(cfg.owner, cfg.repo, headSha, token)
                        val tree = api.getTree(cfg.owner, cfg.repo, commit.treeSha, token)
                        val repoPath = GitHubSyncScope.toRepoPath(path, cfg.subpath)
                        val entry = tree.entries.firstOrNull { it.path == repoPath }
                        entry?.let { api.getBlobBytes(cfg.owner, cfg.repo, it.sha, token) }
                    } else {
                        null
                    }
                    GitHubTextDiff.compute(localBytes, remoteBytes)
                } finally {
                    token?.fill('\u0000')
                }
            }
        }

    // -- GitHub Import Wizard -----------------------------------------------------------------------

    fun openImportDialog() {
        clearPendingImportToken()
        _importState.value = GitHubImportState.Form
    }

    fun closeImportDialog() {
        clearPendingImportToken()
        _importState.value = GitHubImportState.Closed
    }

    fun inspectRepositoryForImport(
        repoInput: String,
        branchInput: String,
        subpathInput: String,
        tokenInput: CharArray?,
    ) {
        val parsed = GitHubRepoRef.parseRepoInput(repoInput) ?: run {
            _importState.value = GitHubImportState.Error("Enter a valid GitHub repository such as owner/repo.")
            return
        }
        val subpath = GitHubRepoRef.normalizeSubpath(subpathInput) ?: run {
            _importState.value = GitHubImportState.Error("Invalid repository subfolder path.")
            return
        }
        val requestedBranch = branchInput.trim()
        if (requestedBranch.isNotEmpty() && !GitHubRepoRef.isValidBranch(requestedBranch)) {
            _importState.value = GitHubImportState.Error("Invalid branch name.")
            return
        }
        clearPendingImportToken()
        pendingImportToken = tokenInput?.takeIf { it.isNotEmpty() }?.copyOf()
        _importState.value = GitHubImportState.Inspecting
        scope.launch {
            inspectRepositoryBlocking(parsed.first, parsed.second, requestedBranch, subpath)
        }
    }

    internal suspend fun inspectRepositoryBlocking(
        owner: String,
        repo: String,
        requestedBranch: String,
        subpath: String,
    ) {
        val outcome = withContext(Dispatchers.IO) {
            runCatching {
                val token = pendingImportToken
                val repoInfo = api.getRepo(owner, repo, token)
                val branch = requestedBranch.ifEmpty { repoInfo.defaultBranch }
                val headSha = api.getBranchHeadSha(owner, repo, branch, token)
                    ?: throw GitHubApiException(GitHubApiException.Kind.NOT_FOUND, "Branch $branch not found")
                val commit = api.getCommit(owner, repo, headSha, token)
                val tree = api.getTree(owner, repo, commit.treeSha, token)
                val scopedEntries = LinkedHashMap<String, GitHubTreeEntry>()
                tree.entries.forEach { entry ->
                    val localPath = GitHubSyncScope.toLocalPath(entry.path, subpath) ?: return@forEach
                    if (GitHubSyncScope.isIncluded(localPath)) {
                        scopedEntries[localPath] = entry
                    }
                }
                val candidates = GitHubSyncScope.rankMainCandidates(scopedEntries.keys)
                if (candidates.isEmpty()) {
                    error("No Beancount (.bean or .beancount) files were found in that repository.")
                }
                val extraRoots = findExtraRoots(owner, repo, token, candidates.first(), scopedEntries)
                if (extraRoots.isNotEmpty()) {
                    tree.entries.forEach { entry ->
                        val localPath = GitHubSyncScope.toLocalPath(entry.path, subpath) ?: return@forEach
                        if (localPath !in scopedEntries && GitHubSyncScope.isIncluded(localPath, extraRoots)) {
                            scopedEntries[localPath] = entry
                        }
                    }
                }
                GitHubImportPreview(
                    ref = GitHubRepoRef(owner, repo, branch, subpath),
                    repoFullName = repoInfo.fullName,
                    isPrivate = repoInfo.isPrivate,
                    headCommitSha = headSha,
                    mainCandidates = candidates,
                    suggestedTitle = repo,
                    entriesByLocalPath = scopedEntries,
                )
            }
        }
        _importState.value = outcome.fold(
            onSuccess = { GitHubImportState.Preview(it) },
            onFailure = { GitHubImportState.Error(GitHubSyncOps.explainError(it)) },
        )
    }

    private suspend fun findExtraRoots(
        owner: String,
        repo: String,
        token: CharArray?,
        mainPath: String,
        scopedEntries: Map<String, GitHubTreeEntry>,
    ): Set<String> {
        val entry = scopedEntries[mainPath] ?: return emptySet()
        val bytes = runCatching { api.getBlobBytes(owner, repo, entry.sha, token) }.getOrNull() ?: return emptySet()
        return GitHubSyncScope.documentRootsFromMain(bytes.toString(Charsets.UTF_8))
    }

    fun importFromPreview(
        preview: GitHubImportPreview,
        chosenMainPath: String,
        projectTitle: String,
        enableAutoSync: Boolean,
    ) {
        scope.launch {
            importFromPreviewBlocking(preview, chosenMainPath, projectTitle, enableAutoSync)
        }
    }

    internal suspend fun importFromPreviewBlocking(
        preview: GitHubImportPreview,
        chosenMainPath: String,
        projectTitle: String,
        enableAutoSync: Boolean,
    ): String? {
        _importState.value = GitHubImportState.Importing("Downloading ledger files from GitHub…")
        val tokenCopy = pendingImportToken?.copyOf()
        val outcome = withContext(Dispatchers.IO) {
            runCatching {
                val filesBytes = fetchRepositoryFiles(preview, tokenCopy)
                _importState.value = GitHubImportState.Importing("Validating and importing files…")
                val id = ProjectRegistry.idFor(projectTitle.ifBlank { preview.suggestedTitle }, workspace.takenIds())
                val source = GitHubSyncOps.mapImportSource(filesBytes)
                when (val result = ProjectImporter(workspace).import(source, id, chosenMainPath)) {
                    is ImportResult.Imported -> {
                        val hashes = filesBytes.mapValues { (_, bytes) -> GitObjectHash.blobSha1(bytes) }
                        val cfg = GitHubSyncConfig(
                            owner = preview.ref.owner,
                            repo = preview.ref.repo,
                            branch = preview.ref.branch,
                            subpath = preview.ref.subpath,
                            autoSync = enableAutoSync,
                            syncOnResume = enableAutoSync,
                            lastSyncAtEpochMs = nowMs(),
                            lastCommitSha = preview.headCommitSha,
                        )
                        settings.saveConfig(id, cfg)
                        if (tokenCopy != null && tokenCopy.isNotEmpty()) {
                            settings.saveToken(id, tokenCopy)
                        }
                        state.write(id, GitHubSyncSnapshot(preview.headCommitSha, hashes))
                        id
                    }
                    is ImportResult.Rejected -> error(result.problems.first().describe())
                    is ImportResult.NoLedgerFound -> error("Main file $chosenMainPath was not found.")
                }
            }
        }
        tokenCopy?.fill('\u0000')
        clearPendingImportToken()

        return outcome.fold(
            onSuccess = { projectId ->
                _importState.value = GitHubImportState.Closed
                _importedProject.value = projectId
                onProjectImported(projectId)
                projectId
            },
            onFailure = { failure ->
                _importState.value = GitHubImportState.Error(
                    GitHubSyncOps.explainError(failure),
                    backToPreview = preview,
                )
                null
            },
        )
    }

    private suspend fun fetchRepositoryFiles(
        preview: GitHubImportPreview,
        token: CharArray?,
    ): Map<String, ByteArray> {
        val repoByPath = preview.entriesByLocalPath.values.associateBy { it.path }
        val tmpZip = File(cacheDir, "gh-import-${nowMs()}.zip")
        val extracted = runCatching {
            cacheDir.mkdirs()
            api.downloadZipball(preview.ref.owner, preview.ref.repo, preview.headCommitSha, token, tmpZip)
            GitHubSyncOps.extractZipballEntries(tmpZip, repoByPath, preview.ref.subpath)
        }.getOrNull()
        tmpZip.delete()
        if (extracted != null) return extracted
        return GitHubSyncOps.downloadRemoteBlobs(
            api = api,
            ref = preview.ref,
            token = token,
            entriesByLocalPath = preview.entriesByLocalPath,
        ) { done, total ->
            _importState.value = GitHubImportState.Importing("Downloading $done of $total files…")
        }
    }

    // -- Sync Execution Internals -------------------------------------------------------------------

    private suspend fun runPassWithRetries(projectId: String, cfg: GitHubSyncConfig): PassOutcome {
        var lastNonFastForward: GitHubApiException? = null
        for (attempt in 0..MAX_PUSH_RETRIES) {
            try {
                return runSinglePass(projectId, cfg)
            } catch (err: GitHubApiException) {
                if (err.kind == GitHubApiException.Kind.NON_FAST_FORWARD && attempt < MAX_PUSH_RETRIES) {
                    lastNonFastForward = err
                    continue
                }
                throw err
            }
        }
        throw lastNonFastForward ?: error("Sync retry exhausted")
    }

    private suspend fun runSinglePass(projectId: String, cfg: GitHubSyncConfig): PassOutcome {
        val token = settings.readToken(projectId)
        try {
            val projectDir = workspace.projectDir(projectId)
            val mainFile = workspace.mainFile(projectId)
            val extraRoots = GitHubSyncOps.readExtraDocumentRoots(mainFile)
            val localHashes = GitHubSyncOps.scanLocalFiles(projectDir, extraRoots)
            val snapshot = state.read(projectId)
            val remoteHeadSha = api.getBranchHeadSha(cfg.owner, cfg.repo, cfg.branch, token)

            if (remoteHeadSha == null) {
                return handleMissingRemoteBranch(projectId, cfg, token, projectDir, mainFile, localHashes)
            }

            if (snapshot.commitSha == remoteHeadSha && localHashes == snapshot.hashes) {
                return PassOutcome(
                    pulled = emptyList(),
                    pushed = emptyList(),
                    deletedRemote = emptyList(),
                    conflicts = emptyList(),
                    refused = emptyList(),
                    syncedCommitSha = remoteHeadSha,
                )
            }

            val commit = api.getCommit(cfg.owner, cfg.repo, remoteHeadSha, token)
            val tree = api.getTree(cfg.owner, cfg.repo, commit.treeSha, token)
            val remoteEntries = LinkedHashMap<String, GitHubTreeEntry>()
            tree.entries.forEach { entry ->
                val localPath = GitHubSyncScope.toLocalPath(entry.path, cfg.subpath) ?: return@forEach
                if (GitHubSyncScope.isIncluded(localPath, extraRoots)) {
                    remoteEntries[localPath] = entry
                }
            }
            val remoteHashes = remoteEntries.mapValues { it.value.sha }
            val plan = MirrorPlan.plan(localHashes, remoteHashes, snapshot.hashes)

            val nextAgreed = MirrorPlan.agreed(localHashes, remoteHashes, snapshot.hashes).toMutableMap()
            val pulled = mutableListOf<String>()
            val refused = mutableListOf<String>()

            if (plan.pulls.isNotEmpty()) {
                val pullEntries = plan.pulls.associate { it.path to remoteEntries.getValue(it.path) }
                _status.value = GitHubSyncStatus.Downloading(0, pullEntries.size)
                val downloaded = GitHubSyncOps.downloadRemoteBlobs(api, cfg.ref, token, pullEntries) { done, total ->
                    _status.value = GitHubSyncStatus.Downloading(done, total)
                }
                val batchChanges = downloaded.entries.map { (path, bytes) ->
                    val target = File(projectDir, path)
                    FileChange(
                        file = target,
                        expectedSha = if (target.isFile) WriteJournal.sha256(target) else "",
                        newContent = bytes,
                    )
                }
                val writeResult = writer.applyBatch(
                    projectId = projectId,
                    changes = batchChanges,
                    operation = "github-pull",
                    policy = ErrorPolicy.KEEP_AND_REPORT,
                )
                if (writeResult is WriteResult.Committed) {
                    downloaded.forEach { (path, bytes) ->
                        nextAgreed[path] = GitObjectHash.blobSha1(bytes)
                        pulled += path
                    }
                } else {
                    val reason = when (writeResult) {
                        is WriteResult.Refused -> writeResult.reason
                        is WriteResult.RolledBack -> writeResult.reason
                        is WriteResult.Committed -> ""
                    }
                    refused += "pull refused: $reason"
                }
            }

            for (conflict in plan.conflicts) {
                val entry = remoteEntries[conflict.path] ?: continue
                val remoteBytes = api.getBlobBytes(cfg.owner, cfg.repo, entry.sha, token)
                val copy = File(projectDir, "${conflict.path}.conflict-${Instant.now().epochSecond}")
                if (!copy.exists()) {
                    writer.replaceBytes(
                        projectId = projectId,
                        file = copy,
                        expectedSha = "",
                        newContent = remoteBytes,
                        operation = "github-conflict-copy",
                        policy = ErrorPolicy.KEEP_AND_REPORT,
                    )
                }
            }

            val pushPaths = plan.pushes.map { it.path }.sorted()
            val deletePaths = plan.deletions.map { it.path }.sorted()
            val pushed = mutableListOf<String>()
            val deletedRemote = mutableListOf<String>()
            var finalCommitSha: String? = remoteHeadSha

            if (pushPaths.isNotEmpty() || deletePaths.isNotEmpty()) {
                if (token == null || token.isEmpty()) {
                    refused += "a Personal Access Token is required to push changes"
                } else {
                    _status.value = GitHubSyncStatus.Uploading(0, pushPaths.size + deletePaths.size)
                    finalCommitSha = GitHubSyncOps.pushAtomicCommit(
                        api = api,
                        ref = cfg.ref,
                        token = token,
                        parentCommitSha = remoteHeadSha,
                        baseTreeSha = commit.treeSha,
                        projectDir = projectDir,
                        pushPaths = pushPaths,
                        deletePaths = deletePaths,
                    ) { done, total ->
                        _status.value = GitHubSyncStatus.Uploading(done, total)
                    }
                    pushPaths.forEach { path ->
                        nextAgreed[path] = localHashes.getValue(path)
                        pushed += path
                    }
                    deletePaths.forEach { path ->
                        nextAgreed.remove(path)
                        deletedRemote += path
                    }
                }
            }

            val recordedCommit = if (plan.conflicts.isEmpty() && refused.isEmpty()) finalCommitSha else null
            state.write(projectId, GitHubSyncSnapshot(recordedCommit, nextAgreed))
            return PassOutcome(
                pulled = pulled,
                pushed = pushed,
                deletedRemote = deletedRemote,
                conflicts = plan.conflicts,
                refused = refused,
                syncedCommitSha = recordedCommit,
            )
        } finally {
            token?.fill('\u0000')
        }
    }

    private suspend fun handleMissingRemoteBranch(
        projectId: String,
        cfg: GitHubSyncConfig,
        token: CharArray?,
        projectDir: File,
        mainFile: File,
        localHashes: Map<String, String>,
    ): PassOutcome {
        if (localHashes.isEmpty()) {
            return PassOutcome(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), null)
        }
        if (token == null || token.isEmpty()) {
            throw GitHubApiException(
                GitHubApiException.Kind.NOT_FOUND,
                "Branch ${cfg.branch} does not exist and no token is saved to initialize it.",
            )
        }
        val mainRelative = mainFile.relativeTo(projectDir).path.replace(File.separatorChar, '/')
        _status.value = GitHubSyncStatus.Uploading(0, localHashes.size)
        val commitSha = GitHubSyncOps.bootstrapEmptyRepository(
            api = api,
            ref = cfg.ref,
            token = token,
            projectDir = projectDir,
            mainRelativePath = mainRelative,
            localHashes = localHashes,
        ) { done, total ->
            _status.value = GitHubSyncStatus.Uploading(done, total)
        }
        state.write(projectId, GitHubSyncSnapshot(commitSha, localHashes))
        return PassOutcome(
            pulled = emptyList(),
            pushed = localHashes.keys.sorted(),
            deletedRemote = emptyList(),
            conflicts = emptyList(),
            refused = emptyList(),
            syncedCommitSha = commitSha,
        )
    }

    private suspend fun applyResolution(
        projectId: String,
        cfg: GitHubSyncConfig,
        path: String,
        seen: MirrorAction.Conflict.Kind,
        choice: MirrorChoice,
    ): Boolean {
        val token = settings.readToken(projectId)
        try {
            val projectDir = workspace.projectDir(projectId)
            val localFile = File(projectDir, path)
            val here = localFile.takeIf { it.isFile }?.let { GitObjectHash.blobSha1(it) }
            val remoteHeadSha = api.getBranchHeadSha(cfg.owner, cfg.repo, cfg.branch, token)
            val commit = remoteHeadSha?.let { api.getCommit(cfg.owner, cfg.repo, it, token) }
            val tree = commit?.let { api.getTree(cfg.owner, cfg.repo, it.treeSha, token) }
            val repoPath = GitHubSyncScope.toRepoPath(path, cfg.subpath)
            val remoteEntry = tree?.entries?.firstOrNull { it.path == repoPath }
            val synced = state.read(projectId).hashes[path]

            return when (MirrorPlan.resolve(here, remoteEntry?.sha, synced, seen, choice)) {
                MirrorResolution.PushOut -> {
                    val pushToken = token?.takeIf { it.isNotEmpty() }
                        ?: error("a Personal Access Token is required to push")
                    val head = remoteHeadSha ?: error("remote branch is missing")
                    val baseTree = commit?.treeSha ?: error("remote tree is missing")
                    GitHubSyncOps.pushAtomicCommit(
                        api, cfg.ref, pushToken, head, baseTree, projectDir, listOf(path), emptyList(),
                    ) { _, _ -> }
                    false
                }
                MirrorResolution.DeleteThere -> {
                    val pushToken = token?.takeIf { it.isNotEmpty() }
                        ?: error("a Personal Access Token is required to delete on GitHub")
                    val head = remoteHeadSha ?: error("remote branch is missing")
                    val baseTree = commit?.treeSha ?: error("remote tree is missing")
                    GitHubSyncOps.pushAtomicCommit(
                        api, cfg.ref, pushToken, head, baseTree, projectDir, emptyList(), listOf(path),
                    ) { _, _ -> }
                    false
                }
                MirrorResolution.PullIn -> {
                    val entry = requireNotNull(remoteEntry)
                    val remoteBytes = api.getBlobBytes(cfg.owner, cfg.repo, entry.sha, token)
                    val expectedSha = if (localFile.isFile) WriteJournal.sha256(localFile) else ""
                    val result = writer.replaceBytes(
                        projectId, localFile, expectedSha, remoteBytes,
                        operation = "github-keep-theirs", policy = ErrorPolicy.KEEP_AND_REPORT,
                    )
                    check(result is WriteResult.Committed) { "could not update $path" }
                    true
                }
                MirrorResolution.DeleteHere -> {
                    val expectedSha = if (localFile.isFile) WriteJournal.sha256(localFile) else ""
                    val result = writer.delete(
                        projectId, localFile, expectedSha,
                        operation = "github-accept-delete", policy = ErrorPolicy.KEEP_AND_REPORT,
                    )
                    check(result is WriteResult.Committed) { "could not delete $path" }
                    true
                }
                MirrorResolution.AlreadyAgreed -> false
                MirrorResolution.Stale -> error("the file changed again since it was shown. Sync and try again")
            }
        } finally {
            token?.fill('\u0000')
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

    private fun recordHistory(result: PassOutcome) {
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

    private fun describeOutcome(result: PassOutcome): String {
        val totalChanged = result.pulled.size + result.pushed.size + result.deletedRemote.size
        return when {
            result.refused.isNotEmpty() -> "Could not finish sync: ${result.refused.first()}"
            result.conflicts.isNotEmpty() ->
                "Synced $totalChanged file(s); ${result.conflicts.size} conflict(s) need your decision."
            totalChanged == 0 -> "Already up to date with GitHub."
            else -> "Done: pulled ${result.pulled.size}, pushed ${result.pushed.size + result.deletedRemote.size}."
        }
    }

    private fun clearPendingImportToken() {
        pendingImportToken?.fill('\u0000')
        pendingImportToken = null
    }

    private data class PassOutcome(
        val pulled: List<String>,
        val pushed: List<String>,
        val deletedRemote: List<String>,
        val conflicts: List<MirrorAction.Conflict>,
        val refused: List<String>,
        val syncedCommitSha: String?,
    )

    private companion object {
        const val AUTO_SYNC_DEBOUNCE_MS = 1_500L
        const val RESUME_COOLDOWN_MS = 30_000L
        const val MAX_PUSH_RETRIES = 2
    }
}
