package io.github.pintofi.beanbook.core.data

import java.net.URI
import java.util.Locale

/**
 * A dotted numeric release version such as `1.0.8.2`, parsed from either `BuildConfig.VERSION_NAME`
 * or a GitHub release tag (`cn-v1.0.8.2`, `v1.0.8.2`).
 */
data class AppVersion(
    val parts: List<Int>,
    val normalized: String,
) : Comparable<AppVersion> {

    override fun compareTo(other: AppVersion): Int {
        val length = maxOf(parts.size, other.parts.size)
        for (index in 0 until length) {
            val left = parts.getOrElse(index) { 0 }
            val right = other.parts.getOrElse(index) { 0 }
            if (left != right) return left.compareTo(right)
        }
        return 0
    }

    companion object {
        private val SEGMENT = Regex("[0-9]{1,9}")

        /** Parses a release version or tag, returning null for pre-releases or malformed strings. */
        fun parseOrNull(raw: String): AppVersion? {
            val cleaned = stripPrefix(raw.trim())
            if (cleaned.isEmpty()) return null
            val segments = cleaned.split('.')
            if (segments.size < 2) return null
            val numbers = segments.map { segment ->
                if (!SEGMENT.matches(segment)) return null
                segment.toIntOrNull() ?: return null
            }
            return AppVersion(numbers, numbers.joinToString("."))
        }

        private fun stripPrefix(value: String): String {
            val lower = value.lowercase(Locale.US)
            return when {
                lower.startsWith("cn-v") -> value.drop(4)
                lower.startsWith("cn-") -> value.drop(3)
                lower.startsWith("v") -> value.drop(1)
                else -> value
            }
        }
    }
}

/** One APK file attached to a GitHub release. */
data class AppReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val abiLabel: String,
    val apiSha256: String?,
)

/** A published GitHub release eligible for in-app update. */
data class AppRelease(
    val tagName: String,
    val version: String,
    val title: String,
    val notes: String,
    val releaseUrl: String,
    val publishedAt: String?,
    val apk: AppReleaseAsset,
    val checksumsUrl: String?,
)

/**
 * Pure-Kotlin rules for reading GitHub's latest release JSON, picking the matching ABI APK,
 * comparing versions and verifying published SHA-256 checksums.
 *
 * All network I/O and Android platform calls live in `app/src/expert`, keeping this logic
 * directly testable on the JVM and strictly free of Android install APIs.
 */
object AppReleaseUpdate {

    const val REPOSITORY = "ooobread/beanbook"
    const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/$REPOSITORY/releases/latest"
    const val RELEASES_PAGE_URL = "https://github.com/$REPOSITORY/releases"

    val API_HOSTS: Set<String> = setOf("api.github.com")
    val DOWNLOAD_HOSTS: Set<String> = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "raw.githubusercontent.com",
    )

    private val SHA256_HEX = Regex("[0-9a-f]{64}")
    private val CHECKSUM_LINE = Regex("""^([0-9a-fA-F]{64})[ \t]+\*?(?:\./)?([^\r\n/\\]+)$""")

    /** Whether [url] uses HTTPS, has no embedded credentials, and targets a host in [allowedHosts]. */
    fun isAllowedUrl(url: String, allowedHosts: Set<String>): Boolean = runCatching {
        val uri = URI(url)
        val scheme = uri.scheme?.lowercase(Locale.US)
        val host = uri.host?.lowercase(Locale.US)
        scheme == "https" && uri.userInfo == null && host != null && host in allowedHosts
    }.getOrDefault(false)

    /** True only when both versions parse cleanly and [candidateVersion] is strictly newer. */
    fun isNewer(currentVersion: String, candidateVersion: String): Boolean {
        val current = AppVersion.parseOrNull(currentVersion) ?: return false
        val candidate = AppVersion.parseOrNull(candidateVersion) ?: return false
        return candidate > current
    }

    /** Parses standard `sha256sum` output (`<hex>  <filename>`) into filename -> lowercase hex. */
    fun parseChecksums(text: String): Map<String, String> = buildMap {
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val match = CHECKSUM_LINE.matchEntire(line) ?: return@forEach
            put(match.groupValues[2], match.groupValues[1].lowercase(Locale.US))
        }
    }

    /**
     * Resolves the authoritative SHA-256 digest for [apk] from `checksums.txt` and/or GitHub's
     * asset metadata. If both are present and disagree, fails closed.
     */
    fun resolveExpectedSha256(apk: AppReleaseAsset, checksumsText: String?): Result<String> = runCatching {
        val fromChecksums = checksumsText?.let(::parseChecksums)?.get(apk.name)
            ?.lowercase(Locale.US)?.takeIf(SHA256_HEX::matches)
        val fromApi = apk.apiSha256?.lowercase(Locale.US)?.takeIf(SHA256_HEX::matches)
        if (fromChecksums != null && fromApi != null && fromChecksums != fromApi) {
            error("SHA-256 checksum mismatch between release metadata and checksums.txt")
        }
        fromChecksums ?: fromApi ?: error("Release published no SHA-256 checksum for ${apk.name}")
    }

    /**
     * Parses the JSON payload of `/repos/<owner>/<repo>/releases/latest` and picks the best
     * non-debug APK asset for [supportedAbis].
     */
    fun parseGitHubLatest(json: String, supportedAbis: List<String>): Result<AppRelease> = runCatching {
        val root = Json.parse(json) as? Json.Obj ?: error("Could not read GitHub release response")
        check((root.fields["draft"] as? Json.Bool)?.value != true) { "Latest release is a draft" }
        check((root.fields["prerelease"] as? Json.Bool)?.value != true) { "Latest release is a pre-release" }

        val tagName = root.string("tag_name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: error("Release response has no tag_name")
        val version = AppVersion.parseOrNull(tagName)
            ?: error("Release tag $tagName is not a stable numeric version")
        val title = root.string("name")?.trim()?.takeIf { it.isNotEmpty() } ?: tagName
        val notes = root.string("body")?.trim().orEmpty()
        val htmlUrl = root.string("html_url")?.trim()
            ?.takeIf { isAllowedUrl(it, setOf("github.com")) }
            ?: RELEASES_PAGE_URL
        val publishedAt = root.string("published_at")?.trim()?.takeIf { it.isNotEmpty() }

        val assetObjs = root.array("assets").orEmpty().mapNotNull { it as? Json.Obj }
        val apk = selectBestApk(assetObjs, supportedAbis)
            ?: error("No compatible release APK found for this device")
        val checksumsUrl = assetObjs
            .firstOrNull { it.string("name") == "checksums.txt" }
            ?.string("browser_download_url")
            ?.takeIf { isAllowedUrl(it, DOWNLOAD_HOSTS) }

        check(apk.apiSha256 != null || checksumsUrl != null) {
            "Release published no checksums for ${apk.name}"
        }

        AppRelease(
            tagName = tagName,
            version = version.normalized,
            title = title,
            notes = notes,
            releaseUrl = htmlUrl,
            publishedAt = publishedAt,
            apk = apk,
            checksumsUrl = checksumsUrl,
        )
    }

    /** Formats a byte count cleanly for progress labels (for example `84.9 MB`). */
    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        val mb = safe / (1024.0 * 1024.0)
        return if (mb >= 1.0) {
            String.format(Locale.US, "%.1f MB", mb)
        } else {
            val kb = safe / 1024.0
            String.format(Locale.US, "%.0f KB", kb)
        }
    }

    private fun selectBestApk(assets: List<Json.Obj>, supportedAbis: List<String>): AppReleaseAsset? {
        val candidates = assets.mapNotNull(::toReleaseApk)
        for (abi in supportedAbis) {
            val normalizedAbi = abi.trim().lowercase(Locale.US)
            if (normalizedAbi.isEmpty()) continue
            val match = candidates.firstOrNull { it.abiLabel.equals(normalizedAbi, ignoreCase = true) }
            if (match != null) return match
        }
        return candidates.firstOrNull { it.abiLabel == "universal" }
    }

    private fun toReleaseApk(asset: Json.Obj): AppReleaseAsset? {
        val name = asset.string("name")?.trim().orEmpty()
        if (!name.endsWith(".apk", ignoreCase = true)) return null
        if (name.contains("-debug", ignoreCase = true)) return null
        val url = asset.string("browser_download_url")?.trim().orEmpty()
        if (!isAllowedUrl(url, DOWNLOAD_HOSTS)) return null
        val size = asset.long("size") ?: 0L
        val abi = extractAbiLabel(name) ?: return null
        val digest = extractSha256Digest(asset.string("digest"))
        return AppReleaseAsset(
            name = name,
            downloadUrl = url,
            sizeBytes = size,
            abiLabel = abi,
            apiSha256 = digest,
        )
    }

    private fun extractAbiLabel(fileName: String): String? {
        val lower = fileName.lowercase(Locale.US)
        return when {
            lower.endsWith("-arm64-v8a.apk") -> "arm64-v8a"
            lower.endsWith("-x86_64.apk") -> "x86_64"
            lower.endsWith("-universal.apk") -> "universal"
            else -> null
        }
    }

    private fun extractSha256Digest(raw: String?): String? {
        val text = raw?.trim()?.lowercase(Locale.US) ?: return null
        if (!text.startsWith("sha256:")) return null
        val hex = text.removePrefix("sha256:")
        return hex.takeIf(SHA256_HEX::matches)
    }
}
