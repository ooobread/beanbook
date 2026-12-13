package io.github.pintofi.beanbook.app.update

import io.github.pintofi.beanbook.core.data.AppRelease
import io.github.pintofi.beanbook.core.data.AppReleaseUpdate
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Typed failure reasons returned by [AppUpdateClient]. */
internal sealed class UpdateNetworkException(val kind: Kind, detail: String? = null) : IOException(detail) {
    enum class Kind {
        RATE_LIMITED,
        NO_RELEASE,
        HTTP_ERROR,
        NETWORK,
        TOO_LARGE,
        UNTRUSTED_REDIRECT,
        INVALID_RESPONSE,
    }
}

/**
 * HTTPS-only client for fetching GitHub release metadata, `checksums.txt`, and APK files.
 *
 * Redirects are followed manually one hop at a time so every redirect target is verified against
 * [AppReleaseUpdate.DOWNLOAD_HOSTS] and HTTPS before opening a socket.
 */
internal class AppUpdateClient {

    suspend fun fetchLatestRelease(
        supportedAbis: List<String>,
        appVersion: String,
    ): Result<AppRelease> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = getText(
                url = AppReleaseUpdate.LATEST_RELEASE_API_URL,
                allowedHosts = AppReleaseUpdate.API_HOSTS,
                maxBytes = MAX_API_BYTES,
                accept = "application/vnd.github+json",
                userAgent = "Beanbook-CN/$appVersion",
            )
            when (code) {
                200 -> AppReleaseUpdate.parseGitHubLatest(body, supportedAbis).recoverCatching { cause ->
                    throw UpdateNetworkException(UpdateNetworkException.Kind.INVALID_RESPONSE, cause.message)
                }
                403, 429 -> Result.failure(UpdateNetworkException(UpdateNetworkException.Kind.RATE_LIMITED))
                404 -> Result.failure(UpdateNetworkException(UpdateNetworkException.Kind.NO_RELEASE))
                else -> Result.failure(
                    UpdateNetworkException(UpdateNetworkException.Kind.HTTP_ERROR, "HTTP $code"),
                )
            }
        } catch (error: UpdateNetworkException) {
            Result.failure(error)
        } catch (error: IOException) {
            Result.failure(UpdateNetworkException(UpdateNetworkException.Kind.NETWORK, error.message))
        }
    }

    suspend fun fetchChecksums(url: String, appVersion: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = getText(
                url = url,
                allowedHosts = AppReleaseUpdate.DOWNLOAD_HOSTS,
                maxBytes = MAX_CHECKSUMS_BYTES,
                accept = "text/plain, */*",
                userAgent = "Beanbook-CN/$appVersion",
            )
            if (code in 200..299) {
                Result.success(body)
            } else {
                Result.failure(UpdateNetworkException(UpdateNetworkException.Kind.HTTP_ERROR, "HTTP $code"))
            }
        } catch (error: UpdateNetworkException) {
            Result.failure(error)
        } catch (error: IOException) {
            Result.failure(UpdateNetworkException(UpdateNetworkException.Kind.NETWORK, error.message))
        }
    }

    /**
     * Streams [url] into [destination] while reporting progress and returns the lowercase SHA-256
     * hex digest of the written bytes.
     */
    suspend fun downloadApk(
        url: String,
        destination: File,
        expectedSize: Long,
        appVersion: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        val connection = try {
            openCheckedConnection(
                startUrl = url,
                allowedHosts = AppReleaseUpdate.DOWNLOAD_HOSTS,
                accept = "application/octet-stream, */*",
                userAgent = "Beanbook-CN/$appVersion",
                readTimeoutMs = APK_READ_TIMEOUT_MS,
            )
        } catch (error: UpdateNetworkException) {
            return@withContext Result.failure(error)
        } catch (error: IOException) {
            return@withContext Result.failure(
                UpdateNetworkException(UpdateNetworkException.Kind.NETWORK, error.message),
            )
        }

        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                return@withContext Result.failure(
                    UpdateNetworkException(UpdateNetworkException.Kind.HTTP_ERROR, "HTTP $code"),
                )
            }
            val headerLength = connection.contentLengthLong
            val totalBytes = if (headerLength > 0L) headerLength else expectedSize
            if (totalBytes > MAX_APK_BYTES) {
                return@withContext Result.failure(UpdateNetworkException(UpdateNetworkException.Kind.TOO_LARGE))
            }
            val digest = streamToFile(connection.inputStream, destination, totalBytes, onProgress)
            Result.success(digest)
        } catch (error: UpdateNetworkException) {
            destination.delete()
            Result.failure(error)
        } catch (error: IOException) {
            destination.delete()
            Result.failure(UpdateNetworkException(UpdateNetworkException.Kind.NETWORK, error.message))
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun streamToFile(
        inputStream: InputStream,
        destination: File,
        totalBytes: Long,
        onProgress: (Long, Long) -> Unit,
    ): String {
        val sha256 = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_BYTES)
        var downloaded = 0L
        var lastReported = 0L
        onProgress(0L, totalBytes)

        inputStream.use { input ->
            destination.outputStream().use { output ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    downloaded += read
                    if (downloaded > MAX_APK_BYTES) {
                        throw UpdateNetworkException(UpdateNetworkException.Kind.TOO_LARGE)
                    }
                    output.write(buffer, 0, read)
                    sha256.update(buffer, 0, read)
                    if (downloaded - lastReported >= PROGRESS_STEP_BYTES) {
                        lastReported = downloaded
                        onProgress(downloaded, totalBytes)
                    }
                }
                output.flush()
            }
        }
        onProgress(downloaded, totalBytes)
        return sha256.digest().joinToString("") { "%02x".format(it) }
    }

    private fun getText(
        url: String,
        allowedHosts: Set<String>,
        maxBytes: Int,
        accept: String,
        userAgent: String,
    ): Pair<Int, String> {
        val connection = openCheckedConnection(
            startUrl = url,
            allowedHosts = allowedHosts,
            accept = accept,
            userAgent = userAgent,
            readTimeoutMs = TEXT_READ_TIMEOUT_MS,
        )
        return try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { input ->
                val bytes = readBytesUpTo(input, maxBytes + 1)
                if (bytes.size > maxBytes) {
                    throw UpdateNetworkException(UpdateNetworkException.Kind.TOO_LARGE)
                }
                String(bytes, Charsets.UTF_8)
            }.orEmpty()
            code to body
        } finally {
            connection.disconnect()
        }
    }

    private fun openCheckedConnection(
        startUrl: String,
        allowedHosts: Set<String>,
        accept: String,
        userAgent: String,
        readTimeoutMs: Int,
    ): HttpURLConnection {
        var currentUrl = startUrl
        for (hop in 0..MAX_REDIRECTS) {
            if (!AppReleaseUpdate.isAllowedUrl(currentUrl, allowedHosts)) {
                failRedirect(currentUrl)
            }
            val connection = URL(currentUrl).openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = readTimeoutMs
            connection.setRequestProperty("User-Agent", userAgent)
            if (hop == 0) {
                connection.setRequestProperty("Accept", accept)
            }
            val code = connection.responseCode
            if (code in REDIRECT_CODES) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) {
                    failRedirect(null)
                }
                currentUrl = URI(currentUrl).resolve(location).toString()
                continue
            }
            return connection
        }
        failRedirect("too many redirects")
    }

    private fun failRedirect(detail: String?): Nothing =
        throw UpdateNetworkException(UpdateNetworkException.Kind.UNTRUSTED_REDIRECT, detail)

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

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val TEXT_READ_TIMEOUT_MS = 30_000
        private const val APK_READ_TIMEOUT_MS = 60_000
        private const val MAX_REDIRECTS = 5
        private const val MAX_API_BYTES = 2 * 1024 * 1024
        private const val MAX_CHECKSUMS_BYTES = 256 * 1024
        private const val MAX_APK_BYTES = 260L * 1024 * 1024
        private const val BUFFER_BYTES = 64 * 1024
        private const val PROGRESS_STEP_BYTES = 128 * 1024L
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}
