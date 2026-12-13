package io.github.pintofi.beanbook.app.github

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class GitHubHistoryEntry(val atEpochMs: Long, val kind: Kind, val detail: String) {
    enum class Kind(val label: String) {
        PULLED("Pulled from GitHub"),
        PUSHED("Pushed to GitHub"),
        REMOVED("Removed from GitHub"),
        COMMIT("Committed to GitHub"),
        CONFLICT("Both versions kept"),
        FAILED("Sync failed"),
    }
}

/**
 * Keeps the last 20 GitHub sync events per project in `filesDir/state/`.
 */
class GitHubSyncHistory(private val stateDir: File) {

    private var project: String? = null
    private val _entries = MutableStateFlow<List<GitHubHistoryEntry>>(emptyList())
    val entries: StateFlow<List<GitHubHistoryEntry>> = _entries.asStateFlow()

    private fun file() = project?.let { File(stateDir, "github-history-$it") }

    fun use(id: String) {
        project = id
        _entries.value = runCatching {
            file()?.takeIf { it.isFile }?.readLines().orEmpty().mapNotNull(::parse)
        }.getOrDefault(emptyList()).take(LIMIT)
    }

    fun record(added: List<GitHubHistoryEntry>) {
        if (added.isEmpty()) return
        val recent = _entries.value.take(DUPLICATE_WINDOW).map { it.kind to it.detail }.toSet()
        val fresh = added.filter { it.kind in TRANSFERS || (it.kind to it.detail) !in recent }
        if (fresh.isEmpty()) return
        val all = (fresh.sortedByDescending { it.atEpochMs } + _entries.value).take(LIMIT)
        _entries.value = all
        runCatching {
            stateDir.mkdirs()
            file()?.writeText(
                all.joinToString("\n") {
                    "${it.atEpochMs}\t${it.kind.name}\t${it.detail.replace('\n', ' ')}"
                },
            )
        }
    }

    fun clear(projectId: String) {
        if (project == projectId) _entries.value = emptyList()
        File(stateDir, "github-history-$projectId").delete()
    }

    private fun parse(line: String): GitHubHistoryEntry? {
        val parts = line.split('\t', limit = 3)
        if (parts.size < 3) return null
        val kind = GitHubHistoryEntry.Kind.entries.firstOrNull { it.name == parts[1] } ?: return null
        return GitHubHistoryEntry(parts[0].toLongOrNull() ?: return null, kind, parts[2])
    }

    companion object {
        const val LIMIT = 20
        private const val DUPLICATE_WINDOW = 3
        private val TRANSFERS = setOf(
            GitHubHistoryEntry.Kind.PULLED,
            GitHubHistoryEntry.Kind.PUSHED,
            GitHubHistoryEntry.Kind.REMOVED,
            GitHubHistoryEntry.Kind.COMMIT,
        )
    }
}
