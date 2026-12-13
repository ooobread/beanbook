package io.github.pintofi.beanbook.app.github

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

    fun findExtraDocumentRoots(
        entriesByLocalPath: Map<String, GitHubTreeEntry>,
        readBytes: (GitHubTreeEntry) -> ByteArray,
    ): Set<String> {
        val candidates = GitHubSyncScope.rankMainCandidates(entriesByLocalPath.keys)
        val top = candidates.firstOrNull() ?: return emptySet()
        val entry = entriesByLocalPath[top] ?: return emptySet()
        val text = runCatching { readBytes(entry).toString(Charsets.UTF_8) }.getOrDefault("")
        return GitHubSyncScope.documentRootsFromMain(text)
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
            message = "Beanbook: initialize ledger",
            bytes = mainBytes,
            token = token,
        )
        val rest = localHashes.keys.filter { it != mainRelativePath }.sorted()
        if (rest.isEmpty()) return firstCommitSha
        val firstCommit = api.getCommit(ref.owner, ref.repo, firstCommitSha, token)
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

    fun explainError(error: Throwable): String = when (error) {
        is GitHubApiException -> when (error.kind) {
            GitHubApiException.Kind.UNAUTHORIZED ->
                "GitHub authentication failed. Check your Personal Access Token."
            GitHubApiException.Kind.FORBIDDEN ->
                "GitHub refused access. Check repository permissions on your token."
            GitHubApiException.Kind.RATE_LIMITED ->
                "GitHub API rate limit reached. Try again later or add a token."
            GitHubApiException.Kind.NOT_FOUND ->
                "Repository or branch was not found on GitHub."
            GitHubApiException.Kind.EMPTY_REPOSITORY ->
                "The GitHub repository is empty."
            GitHubApiException.Kind.NON_FAST_FORWARD ->
                "GitHub received another commit while syncing. Please try again."
            GitHubApiException.Kind.TRUNCATED_TREE ->
                "The repository is too large for a single tree listing."
            GitHubApiException.Kind.TOO_LARGE ->
                "A file or archive on GitHub exceeds the size limit."
            GitHubApiException.Kind.UNTRUSTED_REDIRECT ->
                "GitHub redirected to an untrusted host."
            GitHubApiException.Kind.NETWORK ->
                "Could not reach GitHub. Check your network connection."
            GitHubApiException.Kind.INVALID_RESPONSE ->
                "GitHub returned an unexpected response."
            GitHubApiException.Kind.HTTP_ERROR ->
                "GitHub returned an error: ${error.message ?: "request failed"}."
        }
        is IOException -> error.message ?: "Network or storage I/O failed."
        else -> error.message ?: "Unexpected sync error."
    }

    fun mapImportSource(files: Map<String, ByteArray>): ImportSource = object : ImportSource {
        override fun entries(): List<SourceEntry> = files.entries.map { (path, bytes) ->
            SourceEntry(path = path, size = bytes.size.toLong())
        }

        override fun open(entry: SourceEntry): InputStream =
            ByteArrayInputStream(files[entry.sourcePath] ?: ByteArray(0))
    }
}
