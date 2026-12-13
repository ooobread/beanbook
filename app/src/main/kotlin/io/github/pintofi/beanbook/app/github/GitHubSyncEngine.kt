package io.github.pintofi.beanbook.app.github

import android.content.Context
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.core.data.ErrorPolicy
import io.github.pintofi.beanbook.core.data.FileChange
import io.github.pintofi.beanbook.core.data.GitHubSyncScope
import io.github.pintofi.beanbook.core.data.GitHubSyncSnapshot
import io.github.pintofi.beanbook.core.data.GitHubSyncState
import io.github.pintofi.beanbook.core.data.GitHubTextDiff
import io.github.pintofi.beanbook.core.data.GitHubTreeEntry
import io.github.pintofi.beanbook.core.data.GitObjectHash
import io.github.pintofi.beanbook.core.data.MirrorAction
import io.github.pintofi.beanbook.core.data.MirrorChoice
import io.github.pintofi.beanbook.core.data.MirrorPlan
import io.github.pintofi.beanbook.core.data.MirrorPlanResult
import io.github.pintofi.beanbook.core.data.MirrorResolution
import io.github.pintofi.beanbook.core.data.ProjectWorkspace
import io.github.pintofi.beanbook.core.data.ProjectWriter
import io.github.pintofi.beanbook.core.data.WriteJournal
import io.github.pintofi.beanbook.core.data.WriteResult
import java.io.File
import java.time.Instant

internal data class SyncPassOutcome(
    val pulled: List<String>,
    val pushed: List<String>,
    val deletedRemote: List<String>,
    val conflicts: List<MirrorAction.Conflict>,
    val refused: List<String>,
    val syncedCommitSha: String?,
)

/**
 * Executes 3-way GitHub sync passes, conflict resolution, and conflict diffs.
 */
internal class GitHubSyncEngine(
    private val workspace: ProjectWorkspace,
    private val writer: ProjectWriter,
    private val settings: GitHubSyncSettings,
    private val state: GitHubSyncState,
    private val api: GitHubApi,
    private val context: Context? = null,
) {
    suspend fun runPassWithRetries(
        projectId: String,
        cfg: GitHubSyncConfig,
        onStatus: (GitHubSyncStatus) -> Unit,
    ): SyncPassOutcome {
        var lastNonFastForward: GitHubApiException? = null
        for (attempt in 0..MAX_PUSH_RETRIES) {
            try {
                return runSinglePass(projectId, cfg, onStatus)
            } catch (err: GitHubApiException) {
                if (err.kind == GitHubApiException.Kind.NON_FAST_FORWARD && attempt < MAX_PUSH_RETRIES) {
                    lastNonFastForward = err
                    continue
                }
                throw err
            }
        }
        throw lastNonFastForward ?: error(
            context?.getString(R.string.github_err_retry_exhausted) ?: "Sync retry exhausted",
        )
    }

    private suspend fun runSinglePass(
        projectId: String,
        cfg: GitHubSyncConfig,
        onStatus: (GitHubSyncStatus) -> Unit,
    ): SyncPassOutcome {
        val token = settings.readToken(projectId)
        try {
            val projectDir = workspace.projectDir(projectId)
            val mainFile = workspace.mainFile(projectId)
            val extraRoots = GitHubSyncOps.readExtraDocumentRoots(mainFile)
            val localHashes = GitHubSyncOps.scanLocalFiles(projectDir, extraRoots)
            val snapshot = state.read(projectId)
            val remoteHeadSha = api.getBranchHeadSha(cfg.owner, cfg.repo, cfg.branch, token)
                ?: return handleMissingRemoteBranch(
                    projectId,
                    cfg,
                    token,
                    projectDir,
                    mainFile,
                    localHashes,
                    onStatus,
                )

            if (snapshot.commitSha == remoteHeadSha && localHashes == snapshot.hashes) {
                return SyncPassOutcome(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), remoteHeadSha)
            }

            val commitTree = api.getCommitTree(cfg.owner, cfg.repo, remoteHeadSha, token)
            val remoteEntries = collectScopedEntries(commitTree.tree.entries, cfg.subpath, extraRoots)
            val remoteHashes = remoteEntries.mapValues { it.value.sha }
            val plan = MirrorPlan.plan(localHashes, remoteHashes, snapshot.hashes)
            val nextAgreed = MirrorPlan.agreed(localHashes, remoteHashes, snapshot.hashes).toMutableMap()
            val refused = mutableListOf<String>()

            val pulled = applyRemotePulls(
                projectId,
                projectDir,
                cfg,
                token,
                plan,
                remoteEntries,
                nextAgreed,
                refused,
                onStatus,
            )
            preserveConflicts(projectId, projectDir, cfg, token, plan.conflicts, remoteEntries)
            val (pushed, deletedRemote, finalCommitSha) = pushLocalChanges(
                cfg,
                token,
                remoteHeadSha,
                commitTree.commit.treeSha,
                projectDir,
                plan,
                localHashes,
                nextAgreed,
                refused,
                onStatus,
            )
            val recordedCommit = if (plan.conflicts.isEmpty() && refused.isEmpty()) finalCommitSha else null
            state.write(projectId, GitHubSyncSnapshot(recordedCommit, nextAgreed))
            return SyncPassOutcome(pulled, pushed, deletedRemote, plan.conflicts, refused, recordedCommit)
        } finally {
            token?.fill('\u0000')
        }
    }

    private fun collectScopedEntries(
        entries: List<GitHubTreeEntry>,
        subpath: String,
        extraRoots: Set<String>,
    ): Map<String, GitHubTreeEntry> = buildMap {
        entries.forEach { entry ->
            val localPath = GitHubSyncScope.toLocalPath(entry.path, subpath) ?: return@forEach
            if (GitHubSyncScope.isIncluded(localPath, extraRoots)) put(localPath, entry)
        }
    }

    private suspend fun applyRemotePulls(
        projectId: String,
        projectDir: File,
        cfg: GitHubSyncConfig,
        token: CharArray?,
        plan: MirrorPlanResult,
        remoteEntries: Map<String, GitHubTreeEntry>,
        nextAgreed: MutableMap<String, String>,
        refused: MutableList<String>,
        onStatus: (GitHubSyncStatus) -> Unit,
    ): List<String> {
        if (plan.pulls.isEmpty()) return emptyList()
        val pullEntries = plan.pulls.associate { it.path to remoteEntries.getValue(it.path) }
        onStatus(GitHubSyncStatus.Downloading(0, pullEntries.size))
        val downloaded = GitHubSyncOps.downloadRemoteBlobs(api, cfg.ref, token, pullEntries) { done, total ->
            onStatus(GitHubSyncStatus.Downloading(done, total))
        }
        val batchChanges = downloaded.entries.map { (path, bytes) ->
            val target = File(projectDir, path)
            FileChange(target, if (target.isFile) WriteJournal.sha256(target) else "", bytes)
        }
        val writeResult = writer.applyBatch(projectId, batchChanges, "github-pull", ErrorPolicy.KEEP_AND_REPORT)
        if (writeResult is WriteResult.Committed) {
            downloaded.forEach { (path, bytes) -> nextAgreed[path] = GitObjectHash.blobSha1(bytes) }
            return downloaded.keys.toList()
        }
        val reason = (writeResult as? WriteResult.Refused)?.reason
            ?: (writeResult as? WriteResult.RolledBack)?.reason.orEmpty()
        refused += context?.getString(R.string.github_err_pull_refused, reason) ?: "pull refused: $reason"
        return emptyList()
    }

    private suspend fun preserveConflicts(
        projectId: String,
        projectDir: File,
        cfg: GitHubSyncConfig,
        token: CharArray?,
        conflicts: List<MirrorAction.Conflict>,
        remoteEntries: Map<String, GitHubTreeEntry>,
    ) {
        for (conflict in conflicts) {
            val entry = remoteEntries[conflict.path] ?: continue
            val remoteBytes = api.getBlobBytes(cfg.owner, cfg.repo, entry.sha, token)
            val copy = File(projectDir, "${conflict.path}.conflict-${Instant.now().epochSecond}")
            if (!copy.exists()) {
                writer.replaceBytes(
                    projectId,
                    copy,
                    "",
                    remoteBytes,
                    operation = "github-conflict-copy",
                    policy = ErrorPolicy.KEEP_AND_REPORT,
                )
            }
        }
    }

    private suspend fun pushLocalChanges(
        cfg: GitHubSyncConfig,
        token: CharArray?,
        remoteHeadSha: String,
        baseTreeSha: String,
        projectDir: File,
        plan: MirrorPlanResult,
        localHashes: Map<String, String>,
        nextAgreed: MutableMap<String, String>,
        refused: MutableList<String>,
        onStatus: (GitHubSyncStatus) -> Unit,
    ): Triple<List<String>, List<String>, String> {
        val pushPaths = plan.pushes.map { it.path }.sorted()
        val deletePaths = plan.deletions.map { it.path }.sorted()
        if (pushPaths.isEmpty() && deletePaths.isEmpty()) {
            return Triple(emptyList(), emptyList(), remoteHeadSha)
        }
        if (token == null || token.isEmpty()) {
            refused += context?.getString(R.string.github_err_pat_required_push)
                ?: "a Personal Access Token is required to push changes"
            return Triple(emptyList(), emptyList(), remoteHeadSha)
        }
        onStatus(GitHubSyncStatus.Uploading(0, pushPaths.size + deletePaths.size))
        val newCommitSha = GitHubSyncOps.pushAtomicCommit(
            api,
            cfg.ref,
            token,
            remoteHeadSha,
            baseTreeSha,
            projectDir,
            pushPaths,
            deletePaths,
        ) { done, total -> onStatus(GitHubSyncStatus.Uploading(done, total)) }
        pushPaths.forEach { path -> nextAgreed[path] = localHashes.getValue(path) }
        deletePaths.forEach { path -> nextAgreed.remove(path) }
        return Triple(pushPaths, deletePaths, newCommitSha)
    }

    private suspend fun handleMissingRemoteBranch(
        projectId: String,
        cfg: GitHubSyncConfig,
        token: CharArray?,
        projectDir: File,
        mainFile: File,
        localHashes: Map<String, String>,
        onStatus: (GitHubSyncStatus) -> Unit,
    ): SyncPassOutcome {
        if (localHashes.isEmpty()) {
            return SyncPassOutcome(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), null)
        }
        if (token == null || token.isEmpty()) {
            throw GitHubApiException(
                GitHubApiException.Kind.NOT_FOUND,
                context?.getString(R.string.github_err_branch_missing_no_token, cfg.branch)
                    ?: "Branch ${cfg.branch} does not exist and no token is saved to initialize it.",
            )
        }
        val mainRelative = mainFile.relativeTo(projectDir).path.replace(File.separatorChar, '/')
        onStatus(GitHubSyncStatus.Uploading(0, localHashes.size))
        val commitSha = GitHubSyncOps.bootstrapEmptyRepository(
            api,
            cfg.ref,
            token,
            projectDir,
            mainRelative,
            localHashes,
        ) { done, total -> onStatus(GitHubSyncStatus.Uploading(done, total)) }
        state.write(projectId, GitHubSyncSnapshot(commitSha, localHashes))
        return SyncPassOutcome(emptyList(), localHashes.keys.sorted(), emptyList(), emptyList(), emptyList(), commitSha)
    }

    suspend fun applyResolution(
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
            val commitTree = remoteHeadSha?.let { api.getCommitTree(cfg.owner, cfg.repo, it, token) }
            val repoPath = GitHubSyncScope.toRepoPath(path, cfg.subpath)
            val remoteEntry = commitTree?.tree?.entries?.firstOrNull { it.path == repoPath }
            val synced = state.read(projectId).hashes[path]

            return when (MirrorPlan.resolve(here, remoteEntry?.sha, synced, seen, choice)) {
                MirrorResolution.PushOut -> {
                    val pushToken = token?.takeIf { it.isNotEmpty() } ?: error(
                        context?.getString(R.string.github_err_pat_required_push) ?: "a PAT is required to push",
                    )
                    val ct = commitTree ?: error(
                        context?.getString(R.string.github_err_remote_branch_missing) ?: "remote branch is missing",
                    )
                    GitHubSyncOps.pushAtomicCommit(
                        api,
                        cfg.ref,
                        pushToken,
                        remoteHeadSha,
                        ct.commit.treeSha,
                        projectDir,
                        listOf(path),
                        emptyList(),
                    ) { _, _ -> }
                    false
                }
                MirrorResolution.DeleteThere -> {
                    val pushToken = token?.takeIf { it.isNotEmpty() }
                        ?: error(
                            context?.getString(R.string.github_err_pat_required_delete)
                                ?: "a PAT is required to delete on GitHub",
                        )
                    val ct = commitTree ?: error(
                        context?.getString(R.string.github_err_remote_branch_missing) ?: "remote branch is missing",
                    )
                    GitHubSyncOps.pushAtomicCommit(
                        api,
                        cfg.ref,
                        pushToken,
                        remoteHeadSha,
                        ct.commit.treeSha,
                        projectDir,
                        emptyList(),
                        listOf(path),
                    ) { _, _ -> }
                    false
                }
                MirrorResolution.PullIn -> {
                    val entry = requireNotNull(remoteEntry)
                    val remoteBytes = api.getBlobBytes(cfg.owner, cfg.repo, entry.sha, token)
                    val expectedSha = if (localFile.isFile) WriteJournal.sha256(localFile) else ""
                    val res = writer.replaceBytes(
                        projectId,
                        localFile,
                        expectedSha,
                        remoteBytes,
                        operation = "github-keep-theirs",
                        policy = ErrorPolicy.KEEP_AND_REPORT,
                    )
                    check(res is WriteResult.Committed) {
                        context?.getString(R.string.github_err_could_not_update, path) ?: "could not update $path"
                    }
                    true
                }
                MirrorResolution.DeleteHere -> {
                    val expectedSha = if (localFile.isFile) WriteJournal.sha256(localFile) else ""
                    val res = writer.delete(
                        projectId,
                        localFile,
                        expectedSha,
                        operation = "github-accept-delete",
                        policy = ErrorPolicy.KEEP_AND_REPORT,
                    )
                    check(res is WriteResult.Committed) {
                        context?.getString(R.string.github_err_could_not_delete, path) ?: "could not delete $path"
                    }
                    true
                }
                MirrorResolution.AlreadyAgreed -> false
                MirrorResolution.Stale -> error(
                    context?.getString(R.string.github_err_conflict_stale)
                        ?: "the file changed again since it was shown. Sync and try again",
                )
            }
        } finally {
            token?.fill('\u0000')
        }
    }

    suspend fun loadConflictDiff(projectId: String, cfg: GitHubSyncConfig, path: String): GitHubTextDiff.DiffResult {
        val token = settings.readToken(projectId)
        try {
            val localFile = File(workspace.projectDir(projectId), path)
            val localBytes = if (localFile.isFile) localFile.readBytes() else null
            val headSha = api.getBranchHeadSha(cfg.owner, cfg.repo, cfg.branch, token)
            val remoteBytes = headSha?.let { sha ->
                val tree = api.getCommitTree(cfg.owner, cfg.repo, sha, token).tree
                val repoPath = GitHubSyncScope.toRepoPath(path, cfg.subpath)
                tree.entries.firstOrNull { it.path == repoPath }
                    ?.let { api.getBlobBytes(cfg.owner, cfg.repo, it.sha, token) }
            }
            return GitHubTextDiff.compute(localBytes, remoteBytes)
        } finally {
            token?.fill('\u0000')
        }
    }

    private companion object {
        const val MAX_PUSH_RETRIES = 2
    }
}
