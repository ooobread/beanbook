package io.github.pintofi.beanbook.app.github

import io.github.pintofi.beanbook.core.data.GitHubApiCodec
import io.github.pintofi.beanbook.core.data.GitHubCommitInfo
import io.github.pintofi.beanbook.core.data.GitHubRepoInfo
import io.github.pintofi.beanbook.core.data.GitHubRepoRef
import io.github.pintofi.beanbook.core.data.GitHubTree
import io.github.pintofi.beanbook.core.data.GitHubTreeMutation
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Typed failure reasons returned by [GitHubApi]. */
class GitHubApiException(
    val kind: Kind,
    detail: String? = null,
) : IOException(detail ?: kind.name) {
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

/**
 * Abstraction over GitHub REST API calls so [GitHubSyncController] can be unit-tested
 * with an in-memory fake repository.
 */
interface GitHubApi {
    suspend fun getRepo(owner: String, repo: String, token: CharArray?): GitHubRepoInfo

    suspend fun getBranchHeadSha(owner: String, repo: String, branch: String, token: CharArray?): String?

    suspend fun getCommit(owner: String, repo: String, commitSha: String, token: CharArray?): GitHubCommitInfo

    suspend fun getTree(owner: String, repo: String, treeSha: String, token: CharArray?): GitHubTree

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
        message: String,
        bytes: ByteArray,
        token: CharArray,
    ): String
}

/**
 * HTTPS-only GitHub REST API client using [HttpURLConnection].
 *
 * Redirects are followed manually one hop at a time against [GitHubRepoRef.DOWNLOAD_HOSTS],
 * and `Authorization` headers are sent exclusively to `api.github.com`.
 */
class HttpGitHubApiClient(private val appVersion: String) : GitHubApi {

    override suspend fun getRepo(owner: String, repo: String, token: CharArray?): GitHubRepoInfo =
        withContext(Dispatchers.IO) {
            val url = "$API_BASE/repos/${encodeSegment(owner)}/${encodeSegment(repo)}"
            val body = requestText("GET", url, null, token, "application/vnd.github+json")
            GitHubApiCodec.parseRepoInfo(body)
                ?: throw GitHubApiException(GitHubApiException.Kind.INVALID_RESPONSE, "Invalid repository metadata")
        }

    override suspend fun getBranchHeadSha(
        owner: String,
        repo: String,
        branch: String,
        token: CharArray?,
    ): String? = withContext(Dispatchers.IO) {
        val url = "$API_BASE/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/git/ref/heads/${encodePath(branch)}"
        val (code, body, remaining) = executeText("GET", url, null, token, "application/vnd.github+json")
        when (code) {
            200 -> GitHubApiCodec.parseRefHeadSha(body)
                ?: throw GitHubApiException(GitHubApiException.Kind.INVALID_RESPONSE, "Missing branch head SHA")
            404 -> null
            409 -> throw GitHubApiException(GitHubApiException.Kind.EMPTY_REPOSITORY, "Repository is empty")
            else -> throw mapHttpError(code, body, remaining)
        }
    }

    override suspend fun getCommit(
        owner: String,
        repo: String,
        commitSha: String,
        token: CharArray?,
    ): GitHubCommitInfo = withContext(Dispatchers.IO) {
        val url = "$API_BASE/repos/${encodeSegment(owner)}/${encodeSegment(repo)}" +
            "/git/commits/${encodeSegment(commitSha)}"
        val body = requestText("GET", url, null, token, "application/vnd.github+json")
        GitHubApiCodec.parseCommitInfo(body)
            ?: throw GitHubApiException(GitHubApiException.Kind.INVALID_RESPONSE, "Invalid commit payload")
    }

    override suspend fun getTree(
        owner: String,
        repo: String,
        treeSha: String,
        token: CharArray?,
    ): GitHubTree = withContext(Dispatchers.IO) {
        val url = "$API_BASE/repos/${encodeSegment(owner)}/${encodeSegment(repo)}" +
            "/git/trees/${encodeSegment(treeSha)}?recursive=1"
        val body = requestText("GET", url, null, token, "application/vnd.github+json", maxBytes = MAX_TREE_BYTES)
        val tree = GitHubApiCodec.parseTree(body)
            ?: throw GitHubApiException(GitHubApiException.Kind.INVALID_RESPONSE, "Invalid tree payload")
        if (tree.truncated) {
            throw GitHubApiException(GitHubApiException.Kind.TRUNCATED_TREE, "Repository tree exceeds API limit")
        }
        tree
    }

    override suspend fun getBlobBytes(
        owner: String,
        repo: String,
        fileSha: String,
        token: CharArray?,
    ): ByteArray = withContext(Dispatchers.IO) {
        val url = "$API_BASE/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/git/blobs/${encodeSegment(fileSha)}"
        val connection = openCheckedConnection(
            method = "GET",
            startUrl = url,
            body = null,
            token = token,
            accept = "application/vnd.github.raw+json",
            allowedHosts = GitHubRepoRef.API_HOSTS,
            readTimeoutMs = TRANSFER_READ_TIMEOUT_MS,
        )
        try {
            val code = connection.responseCode
            val remaining = connection.getHeaderField("X-RateLimit-Remaining")
            if (code !in 200..299) {
                val errBody = connection.errorStream?.use { readBytesUpTo(it, MAX_ERROR_BYTES) }
                    ?.toString(Charsets.UTF_8).orEmpty()
                throw mapHttpError(code, errBody, remaining)
            }
            connection.inputStream.use { input ->
                val bytes = readBytesUpTo(input, MAX_BLOB_BYTES + 1)
                if (bytes.size > MAX_BLOB_BYTES) {
                    throw GitHubApiException(GitHubApiException.Kind.TOO_LARGE, "File exceeds 50 MB limit")
                }
                bytes
            }
        } catch (error: GitHubApiException) {
            throw error
        } catch (error: IOException) {
            throw GitHubApiException(GitHubApiException.Kind.NETWORK, error.message)
        } finally {
            connection.disconnect()
        }
    }

    override suspend fun downloadZipball(
        owner: String,
        repo: String,
        ref: String,
        token: CharArray?,
        destination: File,
    ) {
        withContext(Dispatchers.IO) {
            val url = "$API_BASE/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/zipball/${encodePath(ref)}"
            val connection = openCheckedConnection(
                method = "GET",
                startUrl = url,
                body = null,
                token = token,
                accept = "application/vnd.github+json",
                allowedHosts = GitHubRepoRef.DOWNLOAD_HOSTS,
                readTimeoutMs = TRANSFER_READ_TIMEOUT_MS,
            )
            try {
                val code = connection.responseCode
                val remaining = connection.getHeaderField("X-RateLimit-Remaining")
                if (code !in 200..299) {
                    val errBody = connection.errorStream?.use { readBytesUpTo(it, MAX_ERROR_BYTES) }
                        ?.toString(Charsets.UTF_8).orEmpty()
                    throw mapHttpError(code, errBody, remaining)
                }
                streamZipToFile(connection.inputStream, destination)
            } catch (error: GitHubApiException) {
                destination.delete()
                throw error
            } catch (error: IOException) {
                destination.delete()
                throw GitHubApiException(GitHubApiException.Kind.NETWORK, error.message)
            } finally {
                connection.disconnect()
            }
        }
    }

    override suspend fun createBlob(owner: String, repo: String, bytes: ByteArray, token: CharArray): String =
        withContext(Dispatchers.IO) {
            val url = "$API_BASE/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/git/blobs"
            val payload = GitHubApiCodec.encodeCreateBlobBody(bytes)
            val body = requestText("POST", url, payload, token, "application/vnd.github+json")
            GitHubApiCodec.parseBlobSha(body)
                ?: throw GitHubApiException(GitHubApiException.Kind.INVALID_RESPONSE, "Missing created blob SHA")
        }

    override suspend fun createTree(
        owner: String,
        repo: String,
        baseTreeSha: String?,
        mutations: List<GitHubTreeMutation>,
        token: CharArray,
    ): String = withContext(Dispatchers.IO) {
        val url = "$API_BASE/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/git/trees"
        val payload = GitHubApiCodec.encodeCreateTreeBody(baseTreeSha, mutations)
        val body = requestText("POST", url, payload, token, "application/vnd.github+json")
        GitHubApiCodec.parseCreatedTreeSha(body)
            ?: throw GitHubApiException(GitHubApiException.Kind.INVALID_RESPONSE, "Missing created tree SHA")
    }

    override suspend fun createCommit(
        owner: String,
        repo: String,
        message: String,
        treeSha: String,
        parentSha: String,
        token: CharArray,
    ): String = withContext(Dispatchers.IO) {
        val url = "$API_BASE/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/git/commits"
        val payload = GitHubApiCodec.encodeCreateCommitBody(message, treeSha, parentSha)
        val body = requestText("POST", url, payload, token, "application/vnd.github+json")
        GitHubApiCodec.parseCreatedCommitSha(body)
            ?: throw GitHubApiException(GitHubApiException.Kind.INVALID_RESPONSE, "Missing created commit SHA")
    }

    override suspend fun updateBranchRef(
        owner: String,
        repo: String,
        branch: String,
        commitSha: String,
        token: CharArray,
    ) {
        withContext(Dispatchers.IO) {
            val url = "$API_BASE/repos/${encodeSegment(owner)}/${encodeSegment(repo)}" +
                "/git/refs/heads/${encodePath(branch)}"
            val payload = GitHubApiCodec.encodeUpdateRefBody(commitSha)
            val (code, body, remaining) = executeText("PATCH", url, payload, token, "application/vnd.github+json")
            when (code) {
                in 200..299 -> Unit
                422, 409 -> throw GitHubApiException(
                    GitHubApiException.Kind.NON_FAST_FORWARD,
                    GitHubApiCodec.parseErrorMessage(body) ?: "Remote branch advanced",
                )
                else -> throw mapHttpError(code, body, remaining)
            }
        }
    }

    override suspend fun bootstrapFirstFile(
        owner: String,
        repo: String,
        branch: String,
        path: String,
        message: String,
        bytes: ByteArray,
        token: CharArray,
    ): String = withContext(Dispatchers.IO) {
        val url = "$API_BASE/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/contents/${encodePath(path)}"
        val payload = GitHubApiCodec.encodeCreateContentsBody(message, bytes, branch)
        val body = requestText("PUT", url, payload, token, "application/vnd.github+json")
        GitHubApiCodec.parseContentsCommitSha(body)
            ?: throw GitHubApiException(GitHubApiException.Kind.INVALID_RESPONSE, "Missing initial commit SHA")
    }

    private suspend fun streamZipToFile(input: InputStream, destination: File) {
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        input.use { stream ->
            destination.outputStream().use { out ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_ZIP_BYTES) {
                        throw GitHubApiException(GitHubApiException.Kind.TOO_LARGE, "Repository archive exceeds 512 MB")
                    }
                    out.write(buffer, 0, read)
                }
                out.flush()
            }
        }
    }

    private fun requestText(
        method: String,
        url: String,
        body: String?,
        token: CharArray?,
        accept: String,
        maxBytes: Int = MAX_JSON_BYTES,
    ): String {
        val (code, responseBody, remaining) = executeText(method, url, body, token, accept, maxBytes)
        if (code in 200..299) return responseBody
        throw mapHttpError(code, responseBody, remaining)
    }

    private fun executeText(
        method: String,
        url: String,
        body: String?,
        token: CharArray?,
        accept: String,
        maxBytes: Int = MAX_JSON_BYTES,
    ): Triple<Int, String, String?> {
        val connection = openCheckedConnection(
            method = method,
            startUrl = url,
            body = body,
            token = token,
            accept = accept,
            allowedHosts = GitHubRepoRef.API_HOSTS,
            readTimeoutMs = TEXT_READ_TIMEOUT_MS,
        )
        return try {
            val code = connection.responseCode
            val remaining = connection.getHeaderField("X-RateLimit-Remaining")
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { input ->
                val bytes = readBytesUpTo(input, maxBytes + 1)
                if (bytes.size > maxBytes) {
                    throw GitHubApiException(GitHubApiException.Kind.TOO_LARGE, "Response exceeds size limit")
                }
                String(bytes, Charsets.UTF_8)
            }.orEmpty()
            Triple(code, text, remaining)
        } catch (error: GitHubApiException) {
            throw error
        } catch (error: IOException) {
            throw GitHubApiException(GitHubApiException.Kind.NETWORK, error.message)
        } finally {
            connection.disconnect()
        }
    }

    private fun openCheckedConnection(
        method: String,
        startUrl: String,
        body: String?,
        token: CharArray?,
        accept: String,
        allowedHosts: Set<String>,
        readTimeoutMs: Int,
    ): HttpURLConnection {
        var currentUrl = startUrl
        for (hop in 0..MAX_REDIRECTS) {
            if (!GitHubRepoRef.isAllowedUrl(currentUrl, allowedHosts)) {
                throw GitHubApiException(GitHubApiException.Kind.UNTRUSTED_REDIRECT, "Untrusted host")
            }
            val parsed = URL(currentUrl)
            val connection = parsed.openConnection() as HttpURLConnection
            connection.requestMethod = method
            connection.instanceFollowRedirects = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = readTimeoutMs
            connection.setRequestProperty("User-Agent", "Beanbook-CN/$appVersion")
            connection.setRequestProperty("Accept", accept)
            connection.setRequestProperty("X-GitHub-Api-Version", API_VERSION)
            // Never forward Authorization headers to non-api.github.com hosts (e.g. codeload signed URLs).
            if (token != null && token.isNotEmpty() && parsed.host.equals("api.github.com", ignoreCase = true)) {
                connection.setRequestProperty("Authorization", "Bearer ${String(token)}")
            }
            if (body != null && hop == 0) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            if (code in REDIRECT_CODES) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) {
                    throw GitHubApiException(GitHubApiException.Kind.UNTRUSTED_REDIRECT, "Empty redirect target")
                }
                currentUrl = URI(currentUrl).resolve(location).toString()
                continue
            }
            return connection
        }
        throw GitHubApiException(GitHubApiException.Kind.UNTRUSTED_REDIRECT, "Too many redirects")
    }

    private fun mapHttpError(code: Int, body: String, rateRemaining: String?): GitHubApiException {
        val apiMessage = GitHubApiCodec.parseErrorMessage(body)
        return when (code) {
            401 -> GitHubApiException(GitHubApiException.Kind.UNAUTHORIZED, apiMessage ?: "Authentication failed")
            403 -> {
                val isRate = rateRemaining == "0" || apiMessage?.contains("rate limit", ignoreCase = true) == true
                GitHubApiException(
                    if (isRate) GitHubApiException.Kind.RATE_LIMITED else GitHubApiException.Kind.FORBIDDEN,
                    apiMessage ?: "Access denied",
                )
            }
            404 -> GitHubApiException(GitHubApiException.Kind.NOT_FOUND, apiMessage ?: "Not found")
            429 -> GitHubApiException(GitHubApiException.Kind.RATE_LIMITED, apiMessage ?: "Rate limit exceeded")
            else -> GitHubApiException(GitHubApiException.Kind.HTTP_ERROR, apiMessage ?: "HTTP $code")
        }
    }

    private fun readBytesUpTo(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (out.size() < limit) {
            val read = input.read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun encodeSegment(segment: String): String =
        URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

    private fun encodePath(path: String): String =
        path.split('/').joinToString("/") { encodeSegment(it) }

    private companion object {
        const val API_BASE = "https://api.github.com"
        const val API_VERSION = "2022-11-28"
        const val CONNECT_TIMEOUT_MS = 15_000
        const val TEXT_READ_TIMEOUT_MS = 30_000
        const val TRANSFER_READ_TIMEOUT_MS = 60_000
        const val MAX_REDIRECTS = 5
        const val MAX_JSON_BYTES = 4 * 1024 * 1024
        const val MAX_TREE_BYTES = 24 * 1024 * 1024
        const val MAX_ERROR_BYTES = 64 * 1024
        const val MAX_BLOB_BYTES = 50 * 1024 * 1024
        const val MAX_ZIP_BYTES = 512L * 1024 * 1024
        const val BUFFER_BYTES = 64 * 1024
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}
