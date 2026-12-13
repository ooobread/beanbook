package io.github.pintofi.beanbook.app.github

import io.github.pintofi.beanbook.core.data.GitHubCommitInfo
import io.github.pintofi.beanbook.core.data.GitHubRepoInfo
import io.github.pintofi.beanbook.core.data.GitHubTree
import io.github.pintofi.beanbook.core.data.GitHubTreeMutation
import java.io.File
import java.io.IOException

/** Typed failure reasons returned by [GitHubApi]. */
class GitHubApiException(
    val kind: Kind,
    detail: String? = null,
    cause: Throwable? = null,
) : IOException(detail ?: kind.name, cause) {
    enum class Kind {
        UNAUTHORIZED,
        FORBIDDEN,
        RATE_LIMITED,
        NOT_FOUND,
        EMPTY_REPOSITORY,
        NON_FAST_FORWARD,
        TRUNCATED_TREE,
        TOO_LARGE,
        UNTRUSTED_REDIRECT,
        HTTP_ERROR,
        NETWORK,
        INVALID_RESPONSE,
    }
}

data class GitHubCommitTree(
    val commit: GitHubCommitInfo,
    val tree: GitHubTree,
)

/**
 * Abstraction over GitHub REST API calls so [GitHubSyncController] can be unit-tested
 * with an in-memory fake repository.
 */
interface GitHubApi {
    suspend fun getRepo(owner: String, repo: String, token: CharArray?): GitHubRepoInfo

    suspend fun getBranchHeadSha(owner: String, repo: String, branch: String, token: CharArray?): String?

    suspend fun getCommitTree(owner: String, repo: String, commitSha: String, token: CharArray?): GitHubCommitTree

    suspend fun getBlobBytes(owner: String, repo: String, fileSha: String, token: CharArray?): ByteArray

    suspend fun downloadZipball(
        owner: String,
        repo: String,
        ref: String,
        token: CharArray?,
        destination: File,
    )

    suspend fun createBlob(owner: String, repo: String, bytes: ByteArray, token: CharArray): String

    suspend fun createTree(
        owner: String,
        repo: String,
        baseTreeSha: String?,
        mutations: List<GitHubTreeMutation>,
        token: CharArray,
    ): String

    suspend fun createCommit(
        owner: String,
        repo: String,
        message: String,
        treeSha: String,
        parentSha: String,
        token: CharArray,
    ): String

    suspend fun updateBranchRef(
        owner: String,
        repo: String,
        branch: String,
        commitSha: String,
        token: CharArray,
    )

    suspend fun bootstrapFirstFile(
        owner: String,
        repo: String,
        branch: String,
        path: String,
        commitMessage: String,
        bytes: ByteArray,
        token: CharArray,
    ): String
}
