package io.github.pintofi.beanbook.app.github

import io.github.pintofi.beanbook.core.data.GitHubCommitInfo
import io.github.pintofi.beanbook.core.data.GitHubRepoInfo
import io.github.pintofi.beanbook.core.data.GitHubTree
import io.github.pintofi.beanbook.core.data.GitHubTreeEntry
import io.github.pintofi.beanbook.core.data.GitHubTreeMutation
import io.github.pintofi.beanbook.core.data.GitObjectHash
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal class InMemoryTokenStore : TokenStore {
    private val map = HashMap<String, CharArray>()
    override fun store(projectId: String, token: CharArray) {
        map[projectId] = token.copyOf()
    }
    override fun read(projectId: String): CharArray? = map[projectId]?.copyOf()
    override fun clear(projectId: String) {
        map.remove(projectId)?.fill('\u0000')
    }
    override fun hasToken(projectId: String): Boolean = projectId in map
}

internal class FakeGitHubApi : GitHubApi {
    private val blobs = HashMap<String, ByteArray>()
    private val trees = HashMap<String, Map<String, String>>()
    private val commits = HashMap<String, GitHubCommitInfo>()
    private val branches = HashMap<String, String>()
    private var seq = 1
    private var pendingConcurrent: Triple<String, String, String>? = null
    var blobReads = 0
    var commitReads = 0

    fun seedCommit(branch: String, files: Map<String, String>) {
        val treeMap = files.mapValues { (_, content) ->
            val bytes = content.toByteArray(Charsets.UTF_8)
            val sha = GitObjectHash.blobSha1(bytes)
            blobs[sha] = bytes
            sha
        }
        val treeSha = "tree-${seq++}"
        trees[treeSha] = treeMap
        val commitSha = "commit-${seq++}"
        commits[commitSha] = GitHubCommitInfo(commitSha, treeSha)
        branches[branch] = commitSha
    }

    fun commitRemoteEdit(branch: String, updates: Map<String, String>) {
        val head = branches[branch]!!
        val baseTree = trees[commits[head]!!.treeSha]!!.toMutableMap()
        updates.forEach { (path, content) ->
            val bytes = content.toByteArray(Charsets.UTF_8)
            val sha = GitObjectHash.blobSha1(bytes)
            blobs[sha] = bytes
            baseTree[path] = sha
        }
        val treeSha = "tree-${seq++}"
        trees[treeSha] = baseTree
        val commitSha = "commit-${seq++}"
        commits[commitSha] = GitHubCommitInfo(commitSha, treeSha)
        branches[branch] = commitSha
    }

    fun injectConcurrentUpdateOnce(branch: String, path: String, content: String) {
        pendingConcurrent = Triple(branch, path, content)
    }

    fun headFiles(branch: String): Map<String, String> {
        val head = branches[branch] ?: return emptyMap()
        val tree = trees[commits[head]!!.treeSha]!!
        return tree.mapValues { (_, sha) -> blobs[sha]!!.toString(Charsets.UTF_8) }
    }

    override suspend fun getRepo(owner: String, repo: String, token: CharArray?) =
        GitHubRepoInfo("$owner/$repo", "main", isPrivate = true, canPush = token != null)

    override suspend fun getBranchHeadSha(owner: String, repo: String, branch: String, token: CharArray?): String? =
        branches[branch]

    override suspend fun getCommitTree(
        owner: String,
        repo: String,
        commitSha: String,
        token: CharArray?,
    ): GitHubCommitTree {
        commitReads += 1
        val commit = commits[commitSha]!!
        val entries = trees[commit.treeSha]!!.map { (path, sha) ->
            GitHubTreeEntry(path, "100644", "blob", sha, blobs[sha]!!.size.toLong())
        }
        return GitHubCommitTree(commit, GitHubTree(commit.treeSha, truncated = false, entries = entries))
    }

    override suspend fun getBlobBytes(owner: String, repo: String, fileSha: String, token: CharArray?): ByteArray {
        blobReads += 1
        return blobs[fileSha]!!
    }

    override suspend fun downloadZipball(
        owner: String,
        repo: String,
        ref: String,
        token: CharArray?,
        destination: File,
    ) {
        val commitSha = branches[ref] ?: ref
        val tree = trees[commits[commitSha]!!.treeSha]!!
        ZipOutputStream(FileOutputStream(destination)).use { zip ->
            tree.forEach { (path, sha) ->
                zip.putNextEntry(ZipEntry("$owner-$repo-head/$path"))
                zip.write(blobs[sha]!!)
                zip.closeEntry()
            }
        }
    }

    override suspend fun createBlob(owner: String, repo: String, bytes: ByteArray, token: CharArray): String {
        val sha = GitObjectHash.blobSha1(bytes)
        blobs[sha] = bytes
        return sha
    }

    override suspend fun createTree(
        owner: String,
        repo: String,
        baseTreeSha: String?,
        mutations: List<GitHubTreeMutation>,
        token: CharArray,
    ): String {
        val next = (baseTreeSha?.let { trees[it] } ?: emptyMap()).toMutableMap()
        mutations.forEach { m ->
            if (m.sha == null) next.remove(m.path) else next[m.path] = m.sha!!
        }
        val sha = "tree-${seq++}"
        trees[sha] = next
        return sha
    }

    override suspend fun createCommit(
        owner: String,
        repo: String,
        message: String,
        treeSha: String,
        parentSha: String,
        token: CharArray,
    ): String {
        val sha = "commit-${seq++}"
        commits[sha] = GitHubCommitInfo(sha, treeSha)
        return sha
    }

    override suspend fun updateBranchRef(
        owner: String,
        repo: String,
        branch: String,
        commitSha: String,
        token: CharArray,
    ) {
        pendingConcurrent?.let { (b, path, content) ->
            if (b == branch) {
                pendingConcurrent = null
                commitRemoteEdit(b, mapOf(path to content))
                throw GitHubApiException(GitHubApiException.Kind.NON_FAST_FORWARD, "stale")
            }
        }
        branches[branch] = commitSha
    }

    override suspend fun bootstrapFirstFile(
        owner: String,
        repo: String,
        branch: String,
        path: String,
        commitMessage: String,
        bytes: ByteArray,
        token: CharArray,
    ): String {
        seedCommit(branch, mapOf(path to bytes.toString(Charsets.UTF_8)))
        return branches[branch]!!
    }
}
