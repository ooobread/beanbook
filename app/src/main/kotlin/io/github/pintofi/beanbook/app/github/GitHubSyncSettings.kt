package io.github.pintofi.beanbook.app.github

import io.github.pintofi.beanbook.app.remote.KeystoreSecret
import io.github.pintofi.beanbook.core.data.GitHubRepoRef
import io.github.pintofi.beanbook.core.data.Json
import java.io.File

/**
 * Per-project encrypted storage for GitHub Personal Access Tokens.
 */
interface TokenStore {
    fun store(projectId: String, token: CharArray)
    fun read(projectId: String): CharArray?
    fun clear(projectId: String)
    fun hasToken(projectId: String): Boolean
}

class KeystoreTokenStore(private val stateDir: File) : TokenStore {
    private fun secret(projectId: String) =
        KeystoreSecret(File(stateDir, "github-token-$projectId"), alias = TOKEN_ALIAS)

    override fun store(projectId: String, token: CharArray) {
        secret(projectId).store(token)
    }

    override fun read(projectId: String): CharArray? = secret(projectId).read()

    override fun clear(projectId: String) {
        secret(projectId).clear()
    }

    override fun hasToken(projectId: String): Boolean =
        File(stateDir, "github-token-$projectId").isFile

    private companion object {
        const val TOKEN_ALIAS = "io.github.pintofi.beanbook.github.token"
    }
}

/**
 * Saved GitHub sync settings for one project, kept in `filesDir/state/` outside the ledger tree.
 */
data class GitHubSyncConfig(
    val owner: String,
    val repo: String,
    val branch: String,
    val subpath: String = "",
    val autoSync: Boolean = true,
    val syncOnResume: Boolean = true,
    val lastSyncAtEpochMs: Long? = null,
    val lastCommitSha: String? = null,
) {
    val ref: GitHubRepoRef get() = GitHubRepoRef(owner, repo, branch, subpath)
    val fullName: String get() = "$owner/$repo"
}

class GitHubSyncSettings(
    private val stateDir: File,
    private val tokenStore: TokenStore = KeystoreTokenStore(stateDir),
) {
    @Volatile
    var project: String? = null
        private set

    fun use(projectId: String) {
        project = projectId
    }

    private fun configFile(projectId: String): File = File(stateDir, "github-sync-$projectId.json")

    fun config(projectId: String? = project): GitHubSyncConfig? {
        val id = projectId ?: return null
        val file = configFile(id)
        if (!file.isFile) return null
        val obj = runCatching { Json.parse(file.readText()) as? Json.Obj }.getOrNull() ?: return null
        val owner = obj.string("owner")?.takeIf { it.isNotBlank() } ?: return null
        val repo = obj.string("repo")?.takeIf { it.isNotBlank() } ?: return null
        val branch = obj.string("branch")?.takeIf { it.isNotBlank() } ?: return null
        val subpath = obj.string("subpath").orEmpty()
        val autoSync = (obj["auto_sync"] as? Json.Bool)?.value ?: true
        val syncOnResume = (obj["sync_on_resume"] as? Json.Bool)?.value ?: true
        val lastSyncAt = obj.long("last_sync_at")
        val lastCommitSha = obj.string("last_commit_sha")?.takeIf { it.isNotBlank() }
        return GitHubSyncConfig(
            owner = owner,
            repo = repo,
            branch = branch,
            subpath = subpath,
            autoSync = autoSync,
            syncOnResume = syncOnResume,
            lastSyncAtEpochMs = lastSyncAt,
            lastCommitSha = lastCommitSha,
        )
    }

    fun saveConfig(projectId: String, config: GitHubSyncConfig) {
        stateDir.mkdirs()
        val file = configFile(projectId)
        val json = Json.obj(
            "owner" to Json.of(config.owner),
            "repo" to Json.of(config.repo),
            "branch" to Json.of(config.branch),
            "subpath" to Json.of(config.subpath),
            "auto_sync" to Json.of(config.autoSync),
            "sync_on_resume" to Json.of(config.syncOnResume),
            "last_sync_at" to (config.lastSyncAtEpochMs?.let { Json.of(it) } ?: Json.Null),
            "last_commit_sha" to (config.lastCommitSha?.let { Json.of(it) } ?: Json.Null),
        )
        val tmp = File(stateDir, "${file.name}.tmp")
        tmp.writeText(json.write() + "\n")
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    fun saveToken(projectId: String, token: CharArray) {
        tokenStore.store(projectId, token)
    }

    fun readToken(projectId: String): CharArray? = tokenStore.read(projectId)

    fun clearToken(projectId: String) {
        tokenStore.clear(projectId)
    }

    fun hasToken(projectId: String? = project): Boolean =
        projectId != null && tokenStore.hasToken(projectId)

    fun disconnect(projectId: String) {
        configFile(projectId).delete()
        tokenStore.clear(projectId)
    }
}
