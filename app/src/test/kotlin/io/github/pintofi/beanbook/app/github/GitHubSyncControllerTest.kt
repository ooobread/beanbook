package io.github.pintofi.beanbook.app.github

import io.github.pintofi.beanbook.core.data.GitHubTextDiff
import io.github.pintofi.beanbook.core.data.LedgerValidator
import io.github.pintofi.beanbook.core.data.MirrorChoice
import io.github.pintofi.beanbook.core.data.ProjectWorkspace
import io.github.pintofi.beanbook.core.data.ProjectWriter
import io.github.pintofi.beanbook.core.data.WriteJournal
import java.io.File
import java.nio.file.Files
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
        ctrl.importer.inspectRepositoryForImport("alice/my-ledger", "main", "", "ghp_test".toCharArray())
        ctrl.importer.inspectRepositoryBlocking("alice", "my-ledger", "main", "")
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
        assertEquals("alice/my-ledger", settings.config(projectId)?.fullName)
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
                "txns/2026/2026-12_mobile.bean" to
                    "2026-12-13 * \"Tea\"\n  Expenses:Food  12.00 CNY\n  Assets:Cash\n",
            ),
        )
        // Local edits main.bean to include a local file
        val localNote = workspace.projectDir(projectId).resolve("txns/2026/2026-12.bean")
        localNote.appendText("\n2026-12-13 * \"Lunch\"\n  Expenses:Food  25.00 CNY\n  Assets:Cash\n")

        ctrl.syncBlocking(projectId)

        val dir = workspace.projectDir(projectId)
        assertTrue(dir.resolve("txns/2026/2026-12_mobile.bean").isFile)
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
        settings.saveConfig(projectId, GitHubSyncConfig("alice", "new-ledger", "main"))
        tokenStore.store(projectId, "ghp_secret".toCharArray())
        val ctrl = controller()
        ctrl.useProject(projectId)

        ctrl.syncBlocking(projectId)

        val headFiles = fakeApi.headFiles("main")
        assertTrue(headFiles.containsKey("main.beancount"))
        assertTrue(headFiles.containsKey("files/transactions.beancount"))
    }

    @Test
    fun `import with new main file creates wrapper including existing ledger and pushes on sync`() = runBlocking {
        fakeApi.seedCommit(
            "main",
            mapOf(
                "main.bean" to "option \"title\" \"Main Ledger\"\n",
                "scripts/update.py" to "# keep\n",
            ),
        )
        val ctrl = controller()
        pendingTokenHelper(ctrl)
        ctrl.importer.inspectRepositoryBlocking("alice", "my-ledger", "main", "")
        val preview = (ctrl.importer.importState.value as GitHubImportState.Preview).preview

        val projectId = ctrl.importer.importFromPreviewBlocking(
            preview = preview,
            chosenMainPath = "main.bean",
            projectTitle = "Android Ledger",
            enableAutoSync = true,
            createNewMain = true,
            newMainPath = "android",
            includeExistingMain = true,
        )!!
        val mainFile = workspace.mainFile(projectId)
        assertEquals("android.bean", mainFile.name)
        assertTrue(mainFile.readText().contains("include \"main.bean\""))

        ctrl.useProject(projectId)
        ctrl.syncBlocking(projectId)
        val headFiles = fakeApi.headFiles("main")
        assertTrue(headFiles.containsKey("android.bean"))
        assertTrue(headFiles.containsKey("main.bean"))
        assertTrue(headFiles.containsKey("scripts/update.py"))
    }

    @Test
    fun `import on repository without beancount files allows creating a new main file`() = runBlocking {
        fakeApi.seedCommit("main", mapOf("README.md" to "# Empty\n"))
        val ctrl = controller()
        pendingTokenHelper(ctrl)
        ctrl.importer.inspectRepositoryBlocking("alice", "my-ledger", "main", "")
        val preview = (ctrl.importer.importState.value as GitHubImportState.Preview).preview
        assertTrue(preview.mainCandidates.isEmpty())

        val projectId = ctrl.importer.importFromPreviewBlocking(
            preview = preview,
            chosenMainPath = "",
            projectTitle = "Fresh Ledger",
            enableAutoSync = true,
            createNewMain = true,
            newMainPath = "main.bean",
            includeExistingMain = false,
        )!!
        assertEquals("main.bean", workspace.mainFile(projectId).name)
        assertTrue(workspace.mainFile(projectId).readText().contains("option \"title\" \"Fresh Ledger\""))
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
        ctrl.importer.inspectRepositoryBlocking("alice", "my-ledger", "main", "")
        val preview = (ctrl.importer.importState.value as GitHubImportState.Preview).preview
        return ctrl.importer.importFromPreviewBlocking(preview, "main.bean", "Ledger", enableAutoSync = true)!!
    }

    private fun pendingTokenHelper(ctrl: GitHubSyncController) {
        ctrl.importer.inspectRepositoryForImport("alice/my-ledger", "main", "", "ghp_test".toCharArray())
    }
}
