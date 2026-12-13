package io.github.pintofi.beanbook.app.github

import io.github.pintofi.beanbook.core.data.GitHubCommitInfo
import io.github.pintofi.beanbook.core.data.GitHubRepoInfo
import io.github.pintofi.beanbook.core.data.GitHubTextDiff
import io.github.pintofi.beanbook.core.data.GitHubTree
import io.github.pintofi.beanbook.core.data.GitHubTreeEntry
import io.github.pintofi.beanbook.core.data.GitHubTreeMutation
import io.github.pintofi.beanbook.core.data.GitObjectHash
import io.github.pintofi.beanbook.core.data.LedgerValidator
import io.github.pintofi.beanbook.core.data.MirrorChoice
import io.github.pintofi.beanbook.core.data.ProjectWorkspace
import io.github.pintofi.beanbook.core.data.ProjectWriter
import io.github.pintofi.beanbook.core.data.WriteJournal
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubSyncControllerTest {

    private val root: File = Files.createTempDirectory("gh-sync-ctrl-test").toFile()
    private val workspace = ProjectWorkspace(root)
    private val journal = WriteJournal(workspace)
    private val stateDir = root.resolve("state")
    private val cacheDir = root.resolve("cache")
    private val scope = CoroutineScope(SupervisorJob())
    private val tokenStore = InMemoryTokenStore()
    private val settings = GitHubSyncSettings(stateDir, tokenStore)
    private val history = GitHubSyncHistory(stateDir)
    private val writer = ProjectWriter(workspace, journal, LedgerValidator { Result.success(emptyList()) })
    private val fakeApi = FakeGitHubApi()
    private val ledgerUpdates = mutableListOf<String>()
    private val importedProjects = mutableListOf<String>()

    private fun controller() = GitHubSyncController(
        workspace = workspace,
        journal = journal,
        writer = writer,
        settings = settings,
        historyStore = history,
        api = fakeApi,
        scope = scope,
        cacheDir = cacheDir,
        onLedgerUpdated = { ledgerUpdates += it },
        onProjectImported = { importedProjects += it },
    )

    @After
    fun cleanUp() {
        scope.cancel()
        root.deleteRecursively()
    }

    @Test
    fun `import from GitHub clones ledger files, skips scripts, and enables sync`() = runBlocking {
        fakeApi.seedCommit(
            "main",
            mapOf(
                "main.bean" to "option \"title\" \"My Ledger\"\ninclude \"txns/2026/2026-12.bean\"\n",
                "txns/2026/2026-12.bean" to "2026-12-13 * \"Coffee\"\n  Expenses:Food  10.00 CNY\n  Assets:Cash\n",
                ".github/workflows/sync.yml" to "name: ci\n",
                "scripts/update.py" to "print('hi')\n",
            ),
        )
        val ctrl = controller()
        ctrl.importer.inspectRepositoryForImport("ooobread/beancount-ledger", "main", "", "ghp_test".toCharArray())
        ctrl.importer.inspectRepositoryBlocking("ooobread", "beancount-ledger", "main", "")
        val state = ctrl.importer.importState.value
        assertTrue(state is GitHubImportState.Preview)
        val preview = (state as GitHubImportState.Preview).preview
        assertEquals("main.bean", preview.mainCandidates.first())

        val projectId = ctrl.importer.importFromPreviewBlocking(
            preview,
            "main.bean",
            "My Ledger",
            enableAutoSync = true,
        )
        assertNotNull(projectId)
        assertTrue(workspace.mainFile(projectId!!).isFile)
        assertTrue(workspace.projectDir(projectId).resolve("txns/2026/2026-12.bean").isFile)
        assertFalse(workspace.projectDir(projectId).resolve("scripts/update.py").exists())
        assertFalse(workspace.projectDir(projectId).resolve(".github/workflows/sync.yml").exists())
        assertEquals("ooobread/beancount-ledger", settings.config(projectId)?.fullName)
        assertTrue(tokenStore.hasToken(projectId))
        assertEquals(listOf(projectId), importedProjects)
    }

    @Test
    fun `sync skips when remote head and local files are unchanged`() = runBlocking {
        val projectId = setupSeededProject()
        val ctrl = controller()
        ctrl.useProject(projectId)
        ctrl.syncBlocking(projectId)

        val callsBefore = fakeApi.blobReads + fakeApi.commitReads
        ctrl.syncBlocking(projectId)
        assertEquals(callsBefore, fakeApi.blobReads + fakeApi.commitReads)
        assertTrue(ctrl.status.value is GitHubSyncStatus.Watching)
    }

    @Test
    fun `sync pulls remote changes atomically and pushes local edits while preserving repo scripts`() = runBlocking {
        val projectId = setupSeededProject()
        val ctrl = controller()
        ctrl.useProject(projectId)

        // Remote adds a new monthly file (like iPhone Working Copy push)
        fakeApi.commitRemoteEdit(
            "main",
            mapOf(
                "txns/2026/2026-12_wei-iphone.bean" to
                    "2026-12-13 * \"Tea\"\n  Expenses:Food  12.00 CNY\n  Assets:Cash\n",
            ),
        )
        // Local edits main.bean to include a local file
        val localNote = workspace.projectDir(projectId).resolve("txns/2026/2026-12.bean")
        localNote.appendText("\n2026-12-13 * \"Lunch\"\n  Expenses:Food  25.00 CNY\n  Assets:Cash\n")

        ctrl.syncBlocking(projectId)

        val dir = workspace.projectDir(projectId)
        assertTrue(dir.resolve("txns/2026/2026-12_wei-iphone.bean").isFile)
        assertTrue(ledgerUpdates.contains(projectId))
        // Remote now contains both the pushed local edit AND the untouched scripts/ci files
        val headFiles = fakeApi.headFiles("main")
        assertTrue(headFiles["txns/2026/2026-12.bean"]?.contains("Lunch") == true)
        assertTrue(headFiles.containsKey("scripts/update.py"))
        assertTrue(headFiles.containsKey(".github/workflows/sync.yml"))
    }

    @Test
    fun `sync retries automatically on non-fast-forward 422 when edits are on different files`() = runBlocking {
        val projectId = setupSeededProject()
        val ctrl = controller()
        ctrl.useProject(projectId)

        // Local edits 2026-12.bean
        workspace.projectDir(projectId).resolve("txns/2026/2026-12.bean")
            .appendText("\n2026-12-13 * \"Local\"\n  Expenses:Food  5.00 CNY\n  Assets:Cash\n")

        // Simulate concurrent remote push arriving right before updateBranchRef
        fakeApi.injectConcurrentUpdateOnce("main", "txns/2026/2026-11.bean", "; concurrent\n")

        ctrl.syncBlocking(projectId)

        assertTrue(ctrl.conflicts.value.isEmpty())
        assertTrue(workspace.projectDir(projectId).resolve("txns/2026/2026-11.bean").isFile)
        assertTrue(fakeApi.headFiles("main")["txns/2026/2026-12.bean"]?.contains("Local") == true)
    }

    @Test
    fun `conflicts preserve both versions, expose diff, and resolve cleanly`() = runBlocking {
        val projectId = setupSeededProject()
        val ctrl = controller()
        ctrl.useProject(projectId)

        val rel = "txns/2026/2026-12.bean"
        workspace.projectDir(projectId).resolve(rel).writeText("2026-12-13 * \"Mine\"\n")
        fakeApi.commitRemoteEdit("main", mapOf(rel to "2026-12-13 * \"Theirs\"\n"))

        ctrl.syncBlocking(projectId)

        assertEquals(1, ctrl.conflicts.value.size)
        assertEquals(rel, ctrl.conflicts.value.single().path)
        assertTrue(ctrl.status.value is GitHubSyncStatus.NeedsDecision)
        val conflictCopies = workspace.projectDir(projectId).resolve("txns/2026")
            .listFiles { f -> f.name.contains(".conflict-") }.orEmpty()
        assertEquals(1, conflictCopies.size)

        val diff = ctrl.loadConflictDiff(projectId, rel).getOrThrow()
        assertTrue(diff is GitHubTextDiff.DiffResult.Lines)

        ctrl.resolveConflictBlocking(projectId, rel, MirrorChoice.KEEP_MINE)
        assertTrue(ctrl.conflicts.value.isEmpty())
        assertEquals("2026-12-13 * \"Mine\"\n", fakeApi.headFiles("main")[rel])
    }

    @Test
    fun `empty repository is initialized with main file and remaining files`() = runBlocking {
        val projectId = "empty-repo"
        workspace.createProject(projectId, title = "Empty Repo")
        settings.saveConfig(projectId, GitHubSyncConfig("ooobread", "new-ledger", "main"))
        tokenStore.store(projectId, "ghp_secret".toCharArray())
        val ctrl = controller()
        ctrl.useProject(projectId)

        ctrl.syncBlocking(projectId)

        val headFiles = fakeApi.headFiles("main")
        assertTrue(headFiles.containsKey("main.beancount"))
        assertTrue(headFiles.containsKey("files/transactions.beancount"))
    }

    private suspend fun setupSeededProject(): String {
        fakeApi.seedCommit(
            "main",
            mapOf(
                "main.bean" to "option \"title\" \"Ledger\"\ninclude \"txns/2026/2026-12.bean\"\n",
                "txns/2026/2026-12.bean" to "2026-12-01 * \"Init\"\n  Expenses:Food  10.00 CNY\n  Assets:Cash\n",
                "scripts/update.py" to "# keep\n",
                ".github/workflows/sync.yml" to "name: ci\n",
            ),
        )
        val ctrl = controller()
        pendingTokenHelper(ctrl)
        ctrl.importer.inspectRepositoryBlocking("ooobread", "beancount-ledger", "main", "")
        val preview = (ctrl.importer.importState.value as GitHubImportState.Preview).preview
        return ctrl.importer.importFromPreviewBlocking(preview, "main.bean", "Ledger", enableAutoSync = true)!!
    }

    private fun pendingTokenHelper(ctrl: GitHubSyncController) {
        ctrl.importer.inspectRepositoryForImport("ooobread/beancount-ledger", "main", "", "ghp_test".toCharArray())
    }
}

private class InMemoryTokenStore : TokenStore {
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

private class FakeGitHubApi : GitHubApi {
    private val blobs = HashMap<String, ByteArray>()
    private val trees = HashMap<String, Map<String, String>>() // treeSha -> (path -> blobSha)
    private val commits = HashMap<String, GitHubCommitInfo>()
    private val branches = HashMap<String, String>() // branch -> commitSha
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
