package io.github.pintofi.beanbook.core.data

import java.util.Base64

data class GitHubRepoInfo(
    val fullName: String,
    val defaultBranch: String,
    val isPrivate: Boolean,
    val canPush: Boolean,
)

data class GitHubTreeEntry(
    val path: String,
    val mode: String,
    val type: String,
    val sha: String,
    val size: Long,
)

data class GitHubTree(
    val sha: String,
    val truncated: Boolean,
    val entries: List<GitHubTreeEntry>,
)

data class GitHubCommitInfo(
    val sha: String,
    val treeSha: String,
)

/** One entry for `POST /repos/{owner}/{repo}/git/trees` (`sha = null` deletes [path]). */
data class GitHubTreeMutation(
    val path: String,
    val sha: String?,
    val mode: String = "100644",
)

/**
 * Pure JSON codec for GitHub REST API payloads, built on [Json] so `:core-data` stays
 * dependency-free and unit-testable on the JVM.
 */
object GitHubApiCodec {

    fun parseRepoInfo(body: String): GitHubRepoInfo? {
        val root = Json.parse(body) as? Json.Obj ?: return null
        val fullName = root.string("full_name") ?: return null
        val defaultBranch = root.string("default_branch") ?: "main"
        val isPrivate = (root["private"] as? Json.Bool)?.value ?: false
        val perms = root.obj("permissions")
        val canPush = (perms?.get("push") as? Json.Bool)?.value ?: false
        return GitHubRepoInfo(
            fullName = fullName,
            defaultBranch = defaultBranch,
            isPrivate = isPrivate,
            canPush = canPush,
        )
    }

    fun parseRefHeadSha(body: String): String? {
        val root = Json.parse(body) as? Json.Obj ?: return null
        return root.obj("object")?.string("sha")?.takeIf { it.isNotBlank() }
    }

    fun parseCommitInfo(body: String): GitHubCommitInfo? {
        val root = Json.parse(body) as? Json.Obj ?: return null
        val sha = root.string("sha")?.takeIf { it.isNotBlank() } ?: return null
        val treeSha = root.obj("tree")?.string("sha")?.takeIf { it.isNotBlank() } ?: return null
        return GitHubCommitInfo(sha = sha, treeSha = treeSha)
    }

    fun parseTree(body: String): GitHubTree? {
        val root = Json.parse(body) as? Json.Obj ?: return null
        val sha = root.string("sha")?.takeIf { it.isNotBlank() } ?: return null
        val truncated = (root["truncated"] as? Json.Bool)?.value ?: false
        val rawEntries = root.array("tree") ?: return null
        val entries = rawEntries.mapNotNull { item ->
            val obj = item as? Json.Obj ?: return@mapNotNull null
            val type = obj.string("type") ?: return@mapNotNull null
            val mode = obj.string("mode") ?: "100644"
            // Only regular blobs; skip trees, submodules, and symlinks (mode 120000).
            if (type != "blob" || mode == "120000") return@mapNotNull null
            val path = obj.string("path") ?: return@mapNotNull null
            val entrySha = obj.string("sha") ?: return@mapNotNull null
            val size = obj.long("size") ?: 0L
            GitHubTreeEntry(path = path, mode = mode, type = type, sha = entrySha, size = size)
        }
        return GitHubTree(sha = sha, truncated = truncated, entries = entries)
    }

    fun parseBlobSha(body: String): String? {
        val root = Json.parse(body) as? Json.Obj ?: return null
        return root.string("sha")?.takeIf { it.isNotBlank() }
    }

    fun parseCreatedTreeSha(body: String): String? = parseBlobSha(body)

    fun parseCreatedCommitSha(body: String): String? = parseBlobSha(body)

    fun parseContentsCommitSha(body: String): String? {
        val root = Json.parse(body) as? Json.Obj ?: return null
        return root.obj("commit")?.string("sha")?.takeIf { it.isNotBlank() }
    }

    fun parseErrorMessage(body: String): String? {
        val root = Json.parse(body) as? Json.Obj ?: return null
        return root.string("message")?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun encodeCreateBlobBody(bytes: ByteArray): String {
        val encoded = Base64.getEncoder().encodeToString(bytes)
        return Json.obj(
            "content" to Json.of(encoded),
            "encoding" to Json.of("base64"),
        ).write()
    }

    fun encodeCreateTreeBody(baseTreeSha: String?, mutations: List<GitHubTreeMutation>): String {
        val treeArray = Json.arr(
            mutations.map { mutation ->
                Json.obj(
                    "path" to Json.of(mutation.path),
                    "mode" to Json.of(mutation.mode),
                    "type" to Json.of("blob"),
                    "sha" to (mutation.sha?.let { Json.of(it) } ?: Json.Null),
                )
            },
        )
        return if (baseTreeSha != null) {
            Json.obj(
                "base_tree" to Json.of(baseTreeSha),
                "tree" to treeArray,
            ).write()
        } else {
            Json.obj("tree" to treeArray).write()
        }
    }

    fun encodeCreateCommitBody(message: String, treeSha: String, parentSha: String): String =
        Json.obj(
            "message" to Json.of(message),
            "tree" to Json.of(treeSha),
            "parents" to Json.arr(listOf(Json.of(parentSha))),
        ).write()

    fun encodeUpdateRefBody(commitSha: String): String =
        Json.obj(
            "sha" to Json.of(commitSha),
            "force" to Json.of(false),
        ).write()

    fun encodeCreateContentsBody(message: String, bytes: ByteArray, branch: String): String =
        Json.obj(
            "message" to Json.of(message),
            "content" to Json.of(Base64.getEncoder().encodeToString(bytes)),
            "branch" to Json.of(branch),
        ).write()

    fun buildCommitMessage(pushedPaths: List<String>, deletedPaths: List<String>): String {
        val changed = pushedPaths.size + deletedPaths.size
        val sample = (pushedPaths + deletedPaths).take(2).joinToString(", ")
        return when {
            changed == 0 -> "Beanbook: sync ledger"
            changed <= 2 -> "Beanbook: update $sample"
            else -> "Beanbook: sync $changed ledger files ($sample, …)"
        }
    }
}
