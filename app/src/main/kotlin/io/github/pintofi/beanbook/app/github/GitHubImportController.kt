package io.github.pintofi.beanbook.app.github

import android.content.Context
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.app.localized
import io.github.pintofi.beanbook.core.data.GitHubRepoRef
import io.github.pintofi.beanbook.core.data.GitHubSyncSnapshot
import io.github.pintofi.beanbook.core.data.GitHubSyncState
import io.github.pintofi.beanbook.core.data.GitHubTreeEntry
import io.github.pintofi.beanbook.core.data.GitObjectHash
import io.github.pintofi.beanbook.core.data.ImportResult
import io.github.pintofi.beanbook.core.data.ProjectImporter
import io.github.pintofi.beanbook.core.data.ProjectRegistry
import io.github.pintofi.beanbook.core.data.ProjectWorkspace
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
 * Coordinates the GitHub repository clone/import wizard and initial sync binding.
 */
class GitHubImportController(
    private val workspace: ProjectWorkspace,
    private val settings: GitHubSyncSettings,
    private val state: GitHubSyncState,
    private val api: GitHubApi,
    private val scope: CoroutineScope,
    private val cacheDir: File,
    private val onProjectImported: (projectId: String) -> Unit = {},
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val context: Context? = null,
) {
    private var pendingImportToken: CharArray? = null

    private val _importState = MutableStateFlow<GitHubImportState>(GitHubImportState.Closed)
    val importState: StateFlow<GitHubImportState> = _importState.asStateFlow()

    private val _importedProject = MutableStateFlow<String?>(null)
    val importedProject: StateFlow<String?> = _importedProject.asStateFlow()

    fun consumeImportedProject() {
        _importedProject.value = null
    }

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
            val msg = context?.getString(R.string.github_err_invalid_repo)
                ?: "Enter a valid GitHub repository such as owner/repo."
            _importState.value = GitHubImportState.Error(msg)
            return
        }
        val subpath = GitHubRepoRef.normalizeSubpath(subpathInput) ?: run {
            val msg = context?.getString(R.string.github_err_invalid_subpath)
                ?: "Invalid repository subfolder path."
            _importState.value = GitHubImportState.Error(msg)
            return
        }
        val requestedBranch = branchInput.trim()
        if (requestedBranch.isNotEmpty() && !GitHubRepoRef.isValidBranch(requestedBranch)) {
            val msg = context?.getString(R.string.github_err_invalid_branch) ?: "Invalid branch name."
            _importState.value = GitHubImportState.Error(msg)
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
                GitHubSyncOps.inspectRepository(
                    api, owner, repo, requestedBranch, subpath, pendingImportToken, context,
                )
            }
        }
        _importState.value = outcome.fold(
            onSuccess = { GitHubImportState.Preview(it) },
            onFailure = { GitHubImportState.Error(GitHubSyncOps.explainError(it, context)) },
        )
    }

    fun importFromPreview(
        preview: GitHubImportPreview,
        chosenMainPath: String,
        projectTitle: String,
        enableAutoSync: Boolean,
    ) {
        scope.launch { importFromPreviewBlocking(preview, chosenMainPath, projectTitle, enableAutoSync) }
    }

    internal suspend fun importFromPreviewBlocking(
        preview: GitHubImportPreview,
        chosenMainPath: String,
        projectTitle: String,
        enableAutoSync: Boolean,
    ): String? {
        val downloadingMsg = context?.getString(R.string.github_import_downloading)
            ?: "Downloading ledger files from GitHub…"
        _importState.value = GitHubImportState.Importing(downloadingMsg)
        val tokenCopy = pendingImportToken?.copyOf()
        val outcome = withContext(Dispatchers.IO) {
            runCatching {
                val filesBytes = GitHubSyncOps.fetchRepositoryFiles(
                    api, preview, tokenCopy, cacheDir, nowMs(), context,
                ) {
                    _importState.value = GitHubImportState.Importing(it)
                }
                val validatingMsg = context?.getString(R.string.github_import_validating)
                    ?: "Validating and importing files…"
                _importState.value = GitHubImportState.Importing(validatingMsg)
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
                        if (tokenCopy != null && tokenCopy.isNotEmpty()) settings.saveToken(id, tokenCopy)
                        state.write(id, GitHubSyncSnapshot(preview.headCommitSha, hashes))
                        id
                    }
                    is ImportResult.Rejected -> {
                        val problem = result.problems.first()
                        error(context?.let { problem.localized(it) } ?: problem.describe())
                    }
                    is ImportResult.NoLedgerFound -> error(
                        context?.getString(R.string.github_import_main_not_found, chosenMainPath)
                            ?: "Main file $chosenMainPath was not found.",
                    )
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
                    GitHubSyncOps.explainError(failure, context),
                    backToPreview = preview,
                )
                null
            },
        )
    }

    private fun clearPendingImportToken() {
        pendingImportToken?.fill('\u0000')
        pendingImportToken = null
    }
}
