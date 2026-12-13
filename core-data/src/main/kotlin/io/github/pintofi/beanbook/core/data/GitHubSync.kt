package io.github.pintofi.beanbook.core.data

import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

/**
 * Target GitHub repository coordinate for one ledger project.
 */
data class GitHubRepoRef(
    val owner: String,
    val repo: String,
    val branch: String,
    val subpath: String = "",
) {
    val fullName: String get() = "$owner/$repo"

    companion object {
        val API_HOSTS: Set<String> = setOf("api.github.com")
        val DOWNLOAD_HOSTS: Set<String> = setOf("api.github.com", "codeload.github.com", "github.com")

        private val OWNER_REGEX = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?$")
        private val REPO_REGEX = Regex("^[A-Za-z0-9._-]{1,100}$")
        private val HTTPS_URL_REGEX = Regex(
            "^https://github\\.com/([^/]+)/([^/?#]+?)(?:\\.git)?(?:/(?:tree|blob)/[^?#]+)?/?(?:[?#].*)?$",
            RegexOption.IGNORE_CASE,
        )
        private val SSH_URL_REGEX = Regex("^git@github\\.com:([^/]+)/([^/]+?)(?:\\.git)?$")

        /**
         * Parses `owner/repo`, `https://github.com/owner/repo[.git]`, or `git@github.com:owner/repo.git`.
         */
        fun parseRepoInput(raw: String): Pair<String, String>? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val pair = when {
                trimmed.startsWith("https://", ignoreCase = true) -> {
                    val m = HTTPS_URL_REGEX.matchEntire(trimmed) ?: return null
                    m.groupValues[1] to m.groupValues[2]
                }
                trimmed.startsWith("git@github.com:", ignoreCase = false) -> {
                    val m = SSH_URL_REGEX.matchEntire(trimmed) ?: return null
                    m.groupValues[1] to m.groupValues[2]
                }
                '/' in trimmed && "://" !in trimmed && '@' !in trimmed -> {
                    val parts = trimmed.trim('/').split('/')
                    if (parts.size != 2) return null
                    parts[0] to parts[1].removeSuffix(".git")
                }
                else -> return null
            }
            val (owner, repo) = pair
            if (!OWNER_REGEX.matches(owner)) return null
            if (!REPO_REGEX.matches(repo) || repo == "." || repo == "..") return null
            return owner to repo
        }

        /** Normalises an optional repository subpath, returning `""` for root or `null` when unsafe. */
        fun normalizeSubpath(raw: String): String? {
            val trimmed = raw.trim().replace('\\', '/').trim('/')
            if (trimmed.isEmpty()) return ""
            val segments = trimmed.split('/')
            val bad = segments.any {
                it.isEmpty() || it == "." || it == ".." || it.startsWith(".") || '\u0000' in it
            }
            return if (bad) null else segments.joinToString("/")
        }

        fun isValidBranch(branch: String): Boolean {
            val b = branch.trim()
            if (b.isEmpty() || b.length > 200) return false
            if (b.startsWith('/') || b.endsWith('/') || b.endsWith(".lock")) return false
            if (".." in b || "//" in b || "@{" in b || '\\' in b) return false
            return b.none { it.isWhitespace() || it.code < 0x20 || it.code == 0x7f || it in "~^:?*[" }
        }

        /** Ensures [url] is HTTPS, has no embedded userinfo, and targets [allowedHosts]. */
        fun isAllowedUrl(url: String, allowedHosts: Set<String>): Boolean {
            val uri = runCatching { URI(url) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
            val host = uri.host?.lowercase(Locale.ROOT) ?: return false
            return scheme == "https" && uri.rawUserInfo == null && host in allowedHosts
        }
    }
}

/**
 * Standard Git blob SHA-1 (`SHA-1("blob <size>\0" + bytes)`), matching GitHub Git Trees API.
 */
object GitObjectHash {
    private const val BUFFER_BYTES = 64 * 1024

    fun blobSha1(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-1")
        val header = "blob ${bytes.size}\u0000".toByteArray(Charsets.US_ASCII)
        digest.update(header)
        digest.update(bytes)
        return digest.digest().toHex()
    }

    fun blobSha1(file: File): String {
        val size = file.length()
        val digest = MessageDigest.getInstance("SHA-1")
        val header = "blob $size\u0000".toByteArray(Charsets.US_ASCII)
        digest.update(header)
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}

/**
 * Path mapping, safety validation, and ledger-scope filtering for GitHub sync.
 *
 * Non-ledger repository files (`.github/`, `scripts/`, `tests/`, `reports/`, `README.md`)
 * stay out of the phone workspace and untouched on GitHub when Beanbook pushes commits.
 */
object GitHubSyncScope {
    private const val MAX_SEGMENTS = 16
    private const val MAX_SEGMENT_LENGTH = 255
    private val RESERVED_NAMES = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    )
    private val LEDGER_EXTENSIONS = setOf("bean", "beancount")
    private val BLOCKED_EXTENSIONS = setOf("py", "pyc", "pyo", "pyd", "so", "sh", "bat", "cmd", "exe", "dll")
    private val SYNCED_ROOT_DIRS = setOf("documents", "prices", "files")
    private val DOCUMENTS_OPTION_REGEX = Regex("""^\s*option\s+"documents"\s+"([^"\\]*(?:\\.[^"\\]*)*)"""")

    /** Maps a repository-relative [repoPath] into a project-relative path under [subpath], or null if outside. */
    fun toLocalPath(repoPath: String, subpath: String): String? {
        val clean = repoPath.replace('\\', '/').trimStart('/')
        val local = if (subpath.isEmpty()) {
            clean
        } else {
            val prefix = "$subpath/"
            if (!clean.startsWith(prefix)) return null
            clean.removePrefix(prefix)
        }
        return local.takeIf { isSafeRelativePath(it) }
    }

    /** Maps a project-relative [localPath] back to a repository-relative path under [subpath]. */
    fun toRepoPath(localPath: String, subpath: String): String =
        if (subpath.isEmpty()) localPath else "$subpath/$localPath"

    /** Rejects traversal, backslashes, NUL bytes, hidden segments, reserved names, or excessive depth. */
    fun isSafeRelativePath(path: String): Boolean {
        if (path.isBlank() || '\u0000' in path || '\\' in path || path.startsWith('/')) return false
        val segments = path.split('/')
        if (segments.size > MAX_SEGMENTS) return false
        return segments.all { seg ->
            seg.isNotEmpty() &&
                seg.length <= MAX_SEGMENT_LENGTH &&
                seg != "." &&
                seg != ".." &&
                !seg.startsWith('.') &&
                seg.uppercase(Locale.ROOT).substringBefore('.') !in RESERVED_NAMES
        }
    }

    /** Extracts relative directory names declared via `option "documents" "..."` in [mainContent]. */
    fun documentRootsFromMain(mainContent: String): Set<String> = buildSet {
        mainContent.lineSequence().forEach { line ->
            val match = DOCUMENTS_OPTION_REGEX.find(line) ?: return@forEach
            val raw = match.groupValues[1].replace('\\', '/').trim('/')
            if (raw.isNotEmpty() && isSafeRelativePath(raw)) {
                add(raw)
            }
        }
    }

    /** Whether [localPath] belongs in the synced Beancount ledger scope. */
    fun isIncluded(localPath: String, extraDocumentRoots: Set<String> = emptySet()): Boolean {
        if (!isSafeRelativePath(localPath)) return false
        if (BackupArchive.isExcluded(localPath) || ".conflict-" in localPath) return false
        val fileName = localPath.substringAfterLast('/')
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext in BLOCKED_EXTENSIONS) return false
        if (ext in LEDGER_EXTENSIONS) return true
        val topDir = localPath.substringBefore('/')
        if ('/' in localPath && topDir in SYNCED_ROOT_DIRS) return true
        return extraDocumentRoots.any { root ->
            localPath == root || localPath.startsWith("$root/")
        }
    }

    /** Orders candidate main Beancount files so `main.bean` / `main.beancount` at root comes first. */
    fun rankMainCandidates(localPaths: Collection<String>): List<String> =
        localPaths
            .filter { path ->
                val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
                ext in LEDGER_EXTENSIONS && isSafeRelativePath(path)
            }
            .sortedWith(
                compareBy<String>(
                    { candidatePriority(it) },
                    { it.count { ch -> ch == '/' } },
                    { it.lowercase(Locale.ROOT) },
                ),
            )

    private fun candidatePriority(path: String): Int {
        val isRoot = '/' !in path
        val name = path.substringAfterLast('/').lowercase(Locale.ROOT)
        val isMainNamed = name == "main.bean" || ProjectWorkspace.isDefaultRoot(name)
        return when {
            isRoot && isMainNamed -> 0
            isRoot && !name.startsWith("accounts.") && !name.startsWith("prices.") -> 1
            isRoot -> 2
            isMainNamed -> 3
            else -> 4
        }
    }

    /**
     * Validates and normalizes a new main file name entered during GitHub import.
     * Appends `.bean` if no `.bean` / `.beancount` extension is supplied and checks for collisions.
     */
    fun normalizeNewMainFile(raw: String, existingLocalPaths: Collection<String>): Result<String> {
        val trimmed = raw.trim().replace('\\', '/').trimStart('/')
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Enter a file name for the new main ledger."))
        }
        if (trimmed.any { it.isISOControl() || it in "\"\\*?[]" }) {
            return Result.failure(
                IllegalArgumentException("Leave out quotes, backslashes and the characters * ? [ ]."),
            )
        }
        val fileName = trimmed.substringAfterLast('/')
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val normalized = if (ext in LEDGER_EXTENSIONS) trimmed else "$trimmed.bean"
        if (!isSafeRelativePath(normalized)) {
            return Result.failure(IllegalArgumentException("Enter a valid relative file path."))
        }
        if (existingLocalPaths.any { it.equals(normalized, ignoreCase = true) }) {
            return Result.failure(IllegalArgumentException("\"$normalized\" already exists in this repository."))
        }
        return Result.success(normalized)
    }

    /** Suggests a non-conflicting default name for a newly created main file during GitHub import. */
    fun suggestNewMainFile(existingLocalPaths: Collection<String>): String {
        val candidates = if (rankMainCandidates(existingLocalPaths).isEmpty()) {
            listOf("main.bean", "ledger.bean", "android.bean")
        } else {
            listOf("android.bean", "beanbook.bean", "mobile.bean")
        }
        val taken = existingLocalPaths.map { it.lowercase(Locale.ROOT) }.toSet()
        return candidates.firstOrNull { it.lowercase(Locale.ROOT) !in taken } ?: "beanbook-main.bean"
    }

    /** Generates Beancount content for a new main file, optionally including an existing root file. */
    fun buildNewMainContent(
        title: String,
        newMainPath: String,
        includeBasePath: String?,
        defaultCurrency: String = "USD",
    ): String {
        val safeTitle = title.ifBlank { "Beanbook Ledger" }
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        val safeCurrency = defaultCurrency.trim().ifEmpty { "USD" }
        return buildString {
            appendLine("option \"title\" \"$safeTitle\"")
            if (includeBasePath != null) {
                val includeTarget = relativeIncludePath(newMainPath, includeBasePath)
                appendLine()
                appendLine("include \"$includeTarget\"")
            } else {
                appendLine("option \"operating_currency\" \"$safeCurrency\"")
            }
        }
    }

    private fun relativeIncludePath(fromFile: String, toFile: String): String {
        val fromDirs = fromFile.split('/').dropLast(1)
        val toParts = toFile.split('/')
        var common = 0
        while (common < fromDirs.size && common < toParts.size - 1 && fromDirs[common] == toParts[common]) {
            common += 1
        }
        val ups = List(fromDirs.size - common) { ".." }
        val rest = toParts.drop(common)
        return (ups + rest).joinToString("/")
    }
}

/** Persisted baseline of the last completed GitHub sync for one project. */
data class GitHubSyncSnapshot(
    val commitSha: String?,
    val hashes: Map<String, String>,
)

/**
 * Stores the last known agreed blob SHA-1 per file and last synced commit SHA in `cache/<projectId>/`.
 */
class GitHubSyncState(private val workspace: ProjectWorkspace) {

    private fun stateFile(projectId: String): File =
        workspace.cacheDir.resolve(projectId).resolve("github-sync-state.json")

    fun read(projectId: String): GitHubSyncSnapshot {
        val file = stateFile(projectId)
        if (!file.isFile) return GitHubSyncSnapshot(commitSha = null, hashes = emptyMap())
        val obj = runCatching { Json.parse(file.readText()) as? Json.Obj }.getOrNull()
            ?: return GitHubSyncSnapshot(commitSha = null, hashes = emptyMap())
        val commitSha = obj.string("commit_sha")?.takeIf { it.isNotBlank() }
        val hashesObj = obj.obj("hashes")
        val hashes = hashesObj?.fields?.mapNotNull { (path, value) ->
            val sha = (value as? Json.Str)?.value
            if (sha.isNullOrBlank()) null else path to sha
        }?.toMap().orEmpty()
        return GitHubSyncSnapshot(commitSha = commitSha, hashes = hashes)
    }

    fun write(projectId: String, snapshot: GitHubSyncSnapshot) {
        val file = stateFile(projectId)
        file.parentFile?.mkdirs()
        val json = Json.obj(
            "commit_sha" to (snapshot.commitSha?.let { Json.of(it) } ?: Json.Null),
            "hashes" to Json.Obj(snapshot.hashes.entries.sortedBy { it.key }.associate { it.key to Json.of(it.value) }),
        )
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(json.write() + "\n")
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    fun clear(projectId: String) {
        stateFile(projectId).delete()
    }
}
