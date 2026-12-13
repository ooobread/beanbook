package io.github.pintofi.beanbook.app.github

import android.content.Context
import io.github.pintofi.beanbook.app.R
import io.github.pintofi.beanbook.core.data.GitHubApiCodec
import io.github.pintofi.beanbook.core.data.GitHubRepoRef
import io.github.pintofi.beanbook.core.data.GitHubSyncScope
import io.github.pintofi.beanbook.core.data.GitHubTreeEntry
import io.github.pintofi.beanbook.core.data.GitHubTreeMutation
import io.github.pintofi.beanbook.core.data.GitObjectHash
import io.github.pintofi.beanbook.core.data.ImportSource
import io.github.pintofi.beanbook.core.data.SourceEntry
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * Pure helpers for GitHub sync & import: scanning local files, extracting zipballs,
 * downloading blobs, and translating [GitHubApiException] into clear user-facing text.
 */
internal object GitHubSyncOps {

    fun scanLocalFiles(projectDir: File, extraDocumentRoots: Set<String>): Map<String, String> {
        if (!projectDir.isDirectory) return emptyMap()
        return projectDir.walkTopDown()
            .filter { it.isFile }
            .map { it.relativeTo(projectDir).path.replace(File.separatorChar, '/') }
            .filter { GitHubSyncScope.isIncluded(it, extraDocumentRoots) }
            .associateWith { path -> GitObjectHash.blobSha1(File(projectDir, path)) }
    }

    fun readExtraDocumentRoots(mainFile: File): Set<String> {
        if (!mainFile.isFile) return emptySet()
        return runCatching { GitHubSyncScope.documentRootsFromMain(mainFile.readText()) }
            .getOrDefault(emptySet())
    }

    fun extractZipballEntries(
        zipFile: File,
        expectedByRepoPath: Map<String, GitHubTreeEntry>,
        subpath: String,
    ): Map<String, ByteArray>? {
        return runCatching {
            ZipFile(zipFile).use { zip ->
                val result = LinkedHashMap<String, ByteArray>(expectedByRepoPath.size)
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    // GitHub zipball entries have a single top-level `<owner>-<repo>-<sha>/` wrapper.
                    val idx = entry.name.indexOf('/')
                    if (idx <= 0 || idx >= entry.name.lastIndex) continue
                    val repoPath = entry.name.substring(idx + 1)
                    val treeEntry = expectedByRepoPath[repoPath] ?: continue
                    val localPath = GitHubSyncScope.toLocalPath(repoPath, subpath) ?: continue
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    if (GitObjectHash.blobSha1(bytes) != treeEntry.sha) return@use null
                    result[localPath] = bytes
                }
                if (result.size == expectedByRepoPath.size) result else null
            }
        }.getOrNull()
    }

    suspend fun downloadRemoteBlobs(
        api: GitHubApi,
        ref: GitHubRepoRef,
        token: CharArray?,
        entriesByLocalPath: Map<String, GitHubTreeEntry>,
        onProgress: (Int, Int) -> Unit,
    ): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>(entriesByLocalPath.size)
        val total = entriesByLocalPath.size
        var done = 0
        for ((localPath, entry) in entriesByLocalPath) {
            val bytes = api.getBlobBytes(ref.owner, ref.repo, entry.sha, token)
            if (GitObjectHash.blobSha1(bytes) != entry.sha) {
                throw GitHubApiException(
                    GitHubApiException.Kind.INVALID_RESPONSE,
                    "Downloaded checksum mismatch for $localPath",
                )
            }
            out[localPath] = bytes
            done += 1
            onProgress(done, total)
        }
        return out
    }

    suspend fun pushAtomicCommit(
        api: GitHubApi,
        ref: GitHubRepoRef,
        token: CharArray,
        parentCommitSha: String,
        baseTreeSha: String,
        projectDir: File,
        pushPaths: List<String>,
        deletePaths: List<String>,
        onProgress: (Int, Int) -> Unit,
    ): String {
        val total = pushPaths.size + deletePaths.size
        var done = 0
        val mutations = ArrayList<GitHubTreeMutation>(total)
        for (localPath in pushPaths) {
            val bytes = File(projectDir, localPath).readBytes()
            val blobSha = api.createBlob(ref.owner, ref.repo, bytes, token)
            mutations += GitHubTreeMutation(
                path = GitHubSyncScope.toRepoPath(localPath, ref.subpath),
                sha = blobSha,
            )
            done += 1
            onProgress(done, total)
        }
        for (localPath in deletePaths) {
            mutations += GitHubTreeMutation(
                path = GitHubSyncScope.toRepoPath(localPath, ref.subpath),
                sha = null,
            )
            done += 1
            onProgress(done, total)
        }
        val treeSha = api.createTree(ref.owner, ref.repo, baseTreeSha, mutations, token)
        val message = GitHubApiCodec.buildCommitMessage(pushPaths, deletePaths)
        val commitSha = api.createCommit(ref.owner, ref.repo, message, treeSha, parentCommitSha, token)
        api.updateBranchRef(ref.owner, ref.repo, ref.branch, commitSha, token)
        return commitSha
    }

    suspend fun bootstrapEmptyRepository(
        api: GitHubApi,
        ref: GitHubRepoRef,
        token: CharArray,
        projectDir: File,
        mainRelativePath: String,
        localHashes: Map<String, String>,
        onProgress: (Int, Int) -> Unit,
    ): String {
        val mainFile = File(projectDir, mainRelativePath)
        val mainBytes = mainFile.readBytes()
        val repoMainPath = GitHubSyncScope.toRepoPath(mainRelativePath, ref.subpath)
        val firstCommitSha = api.bootstrapFirstFile(
            owner = ref.owner,
            repo = ref.repo,
            branch = ref.branch,
            path = repoMainPath,
            commitMessage = "Beanbook: initialize ledger",
            bytes = mainBytes,
            token = token,
        )
        val rest = localHashes.keys.filter { it != mainRelativePath }.sorted()
        if (rest.isEmpty()) return firstCommitSha
        val firstCommit = api.getCommitTree(ref.owner, ref.repo, firstCommitSha, token).commit
        return pushAtomicCommit(
            api = api,
            ref = ref,
            token = token,
            parentCommitSha = firstCommitSha,
            baseTreeSha = firstCommit.treeSha,
            projectDir = projectDir,
            pushPaths = rest,
            deletePaths = emptyList(),
            onProgress = onProgress,
        )
    }

    suspend fun fetchRepositoryFiles(
        api: GitHubApi,
        preview: GitHubImportPreview,
        token: CharArray?,
        cacheDir: File,
        nowMs: Long,
        context: Context? = null,
        onStage: (String) -> Unit,
    ): Map<String, ByteArray> {
        val repoByPath = preview.entriesByLocalPath.values.associateBy { it.path }
        val tmpZip = File(cacheDir, "gh-import-$nowMs.zip")
        val extracted = runCatching {
            cacheDir.mkdirs()
            api.downloadZipball(preview.ref.owner, preview.ref.repo, preview.headCommitSha, token, tmpZip)
            extractZipballEntries(tmpZip, repoByPath, preview.ref.subpath)
        }.getOrNull()
        tmpZip.delete()
        if (extracted != null) return extracted
        return downloadRemoteBlobs(
            api = api,
            ref = preview.ref,
            token = token,
            entriesByLocalPath = preview.entriesByLocalPath,
        ) { done, total ->
            val msg = context?.getString(R.string.github_import_downloading_progress, done, total)
                ?: "Downloading $done of $total files…"
            onStage(msg)
        }
    }

    suspend fun inspectRepository(
        api: GitHubApi,
        owner: String,
        repo: String,
        requestedBranch: String,
        subpath: String,
        token: CharArray?,
    ): GitHubImportPreview {
        val repoInfo = api.getRepo(owner, repo, token)
        val branch = requestedBranch.ifEmpty { repoInfo.defaultBranch }
        val headSha = try {
            api.getBranchHeadSha(owner, repo, branch, token)
        } catch (err: GitHubApiException) {
            if (err.kind == GitHubApiException.Kind.EMPTY_REPOSITORY) {
                return GitHubImportPreview(
                    ref = GitHubRepoRef(owner, repo, branch, subpath),
                    repoFullName = repoInfo.fullName,
                    isPrivate = repoInfo.isPrivate,
                    headCommitSha = "",
                    mainCandidates = emptyList(),
                    suggestedTitle = repo,
                    entriesByLocalPath = emptyMap(),
                    canPush = repoInfo.canPush,
                )
            }
            throw err
        } ?: throw GitHubApiException(GitHubApiException.Kind.NOT_FOUND, "Branch $branch not found")

        val tree = api.getCommitTree(owner, repo, headSha, token).tree
        val scopedEntries = LinkedHashMap<String, GitHubTreeEntry>()
        tree.entries.forEach { entry ->
            val localPath = GitHubSyncScope.toLocalPath(entry.path, subpath) ?: return@forEach
            if (GitHubSyncScope.isIncluded(localPath)) {
                scopedEntries[localPath] = entry
            }
        }
        val candidates = GitHubSyncScope.rankMainCandidates(scopedEntries.keys)
        val mainEntry = candidates.firstOrNull()?.let { scopedEntries[it] }
        val extraRoots = mainEntry?.let { entry ->
            runCatching { api.getBlobBytes(owner, repo, entry.sha, token) }.getOrNull()
                ?.let { GitHubSyncScope.documentRootsFromMain(it.toString(Charsets.UTF_8)) }
        }.orEmpty()
        if (extraRoots.isNotEmpty()) {
            tree.entries.forEach { entry ->
                val localPath = GitHubSyncScope.toLocalPath(entry.path, subpath) ?: return@forEach
                if (localPath !in scopedEntries && GitHubSyncScope.isIncluded(localPath, extraRoots)) {
                    scopedEntries[localPath] = entry
                }
            }
        }
        return GitHubImportPreview(
            ref = GitHubRepoRef(owner, repo, branch, subpath),
            repoFullName = repoInfo.fullName,
            isPrivate = repoInfo.isPrivate,
            headCommitSha = headSha,
            mainCandidates = candidates,
            suggestedTitle = repo,
            entriesByLocalPath = scopedEntries,
            canPush = repoInfo.canPush,
        )
    }

    fun explainError(error: Throwable, context: Context? = null): String = when (error) {
        is GitHubApiException -> explainApiError(error, context)
        is IOException -> error.message ?: str(context, R.string.github_err_io, "Network or storage I/O failed.")
        else -> error.message ?: str(context, R.string.github_err_unexpected, "Unexpected sync error.")
    }

    private fun explainApiError(error: GitHubApiException, context: Context?): String = when (error.kind) {
        GitHubApiException.Kind.UNAUTHORIZED -> str(
            context,
            R.string.github_err_unauthorized,
            "GitHub authentication failed. Check your Personal Access Token.",
        )
        GitHubApiException.Kind.FORBIDDEN -> str(
            context,
            R.string.github_err_forbidden,
            "GitHub refused access. Check repository permissions on your token.",
        )
        GitHubApiException.Kind.RATE_LIMITED -> str(
            context,
            R.string.github_err_rate_limited,
            "GitHub API rate limit reached. Try again later or add a token.",
        )
        GitHubApiException.Kind.NOT_FOUND ->
            str(context, R.string.github_err_not_found, "Repository or branch was not found on GitHub.")
        GitHubApiException.Kind.EMPTY_REPOSITORY ->
            str(context, R.string.github_err_empty_repo, "The GitHub repository is empty.")
        GitHubApiException.Kind.NON_FAST_FORWARD ->
            str(context, R.string.github_err_non_ff, "GitHub received another commit while syncing. Please try again.")
        GitHubApiException.Kind.TRUNCATED_TREE ->
            str(context, R.string.github_err_truncated_tree, "The repository is too large for a single tree listing.")
        GitHubApiException.Kind.TOO_LARGE ->
            str(context, R.string.github_err_too_large, "A file or archive on GitHub exceeds the size limit.")
        GitHubApiException.Kind.UNTRUSTED_REDIRECT ->
            str(context, R.string.github_err_untrusted_redirect, "GitHub redirected to an untrusted host.")
        GitHubApiException.Kind.NETWORK ->
            str(context, R.string.github_err_network, "Could not reach GitHub. Check your network connection.")
        GitHubApiException.Kind.INVALID_RESPONSE ->
            str(context, R.string.github_err_invalid_response, "GitHub returned an unexpected response.")
        GitHubApiException.Kind.HTTP_ERROR -> {
            val detail = error.message ?: str(context, R.string.github_err_request_failed, "request failed")
            context?.getString(R.string.github_err_http, detail) ?: "GitHub returned an error: $detail."
        }
    }

    private fun str(context: Context?, resId: Int, fallback: String): String =
        context?.getString(resId) ?: fallback

    fun mapImportSource(files: Map<String, ByteArray>): ImportSource = object : ImportSource {
        override fun entries(): List<SourceEntry> = files.entries.map { (path, bytes) ->
            SourceEntry(path = path, size = bytes.size.toLong())
        }

        override fun open(entry: SourceEntry): InputStream =
            ByteArrayInputStream(files[entry.sourcePath] ?: ByteArray(0))
    }
}
