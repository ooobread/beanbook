package io.github.pintofi.beanbook.core.data

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitHubSyncTest {

    private val root: File = Files.createTempDirectory("github-sync-test").toFile()

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun `parseRepoInput accepts owner-repo, https urls, and ssh urls`() {
        assertEquals("alice" to "my-ledger", GitHubRepoRef.parseRepoInput("alice/my-ledger"))
        assertEquals(
            "alice" to "my-ledger",
            GitHubRepoRef.parseRepoInput("https://github.com/alice/my-ledger.git"),
        )
        assertEquals(
            "alice" to "my-ledger",
            GitHubRepoRef.parseRepoInput("https://github.com/alice/my-ledger/tree/main"),
        )
        assertEquals(
            "alice" to "my-ledger",
            GitHubRepoRef.parseRepoInput("git@github.com:alice/my-ledger.git"),
        )
        assertNull(GitHubRepoRef.parseRepoInput("https://evil.com/alice/my-ledger"))
        assertNull(GitHubRepoRef.parseRepoInput("invalid"))
        assertNull(GitHubRepoRef.parseRepoInput("../evil/repo"))
    }

    @Test
    fun `normalizeSubpath and isValidBranch reject unsafe inputs`() {
        assertEquals("", GitHubRepoRef.normalizeSubpath(" / "))
        assertEquals("ledgers/personal", GitHubRepoRef.normalizeSubpath("/ledgers\\personal/"))
        assertNull(GitHubRepoRef.normalizeSubpath("../secret"))
        assertNull(GitHubRepoRef.normalizeSubpath(".hidden/dir"))

        assertTrue(GitHubRepoRef.isValidBranch("main"))
        assertTrue(GitHubRepoRef.isValidBranch("feat/cn-ledger"))
        assertFalse(GitHubRepoRef.isValidBranch(""))
        assertFalse(GitHubRepoRef.isValidBranch("a..b"))
        assertFalse(GitHubRepoRef.isValidBranch("has space"))
    }

    @Test
    fun `isAllowedUrl enforces https, no userinfo, and allowlisted hosts`() {
        assertTrue(GitHubRepoRef.isAllowedUrl("https://api.github.com/repos/a/b", GitHubRepoRef.API_HOSTS))
        assertFalse(GitHubRepoRef.isAllowedUrl("http://api.github.com/repos/a/b", GitHubRepoRef.API_HOSTS))
        assertFalse(GitHubRepoRef.isAllowedUrl("https://user@api.github.com/repos/a/b", GitHubRepoRef.API_HOSTS))
        assertFalse(GitHubRepoRef.isAllowedUrl("https://evil.example/repos/a/b", GitHubRepoRef.API_HOSTS))
    }

    @Test
    fun `blobSha1 matches git hash-object format`() {
        // Known git hash-object output for "hello\n": ce013625030ba8dba906f756967f9e9ca394464a
        val bytes = "hello\n".toByteArray(Charsets.UTF_8)
        assertEquals("ce013625030ba8dba906f756967f9e9ca394464a", GitObjectHash.blobSha1(bytes))

        val file = File(root, "hello.txt").apply { writeBytes(bytes) }
        assertEquals("ce013625030ba8dba906f756967f9e9ca394464a", GitObjectHash.blobSha1(file))
    }

    @Test
    fun `scope excludes non-ledger repo files and scripts while keeping custom document roots`() {
        val mainContent = """
            option "title" "Personal"
            option "documents" "receipts"
            include "txns/2026/2026-12.bean"
        """.trimIndent()
        val extraRoots = GitHubSyncScope.documentRootsFromMain(mainContent)
        assertEquals(setOf("receipts"), extraRoots)

        assertTrue(GitHubSyncScope.isIncluded("main.bean", extraRoots))
        assertTrue(GitHubSyncScope.isIncluded("txns/2026/2026-12_mobile.bean", extraRoots))
        assertTrue(GitHubSyncScope.isIncluded("documents/Assets/Cash/2026-12-01.pdf", extraRoots))
        assertTrue(GitHubSyncScope.isIncluded("receipts/2026/inv.jpg", extraRoots))
        assertTrue(GitHubSyncScope.isIncluded("prices/2026.bean", extraRoots))

        assertFalse(GitHubSyncScope.isIncluded(".github/workflows/beancount_sync.yml", extraRoots))
        assertFalse(GitHubSyncScope.isIncluded("scripts/update_fx_prices.py", extraRoots))
        assertFalse(GitHubSyncScope.isIncluded("tests/test_official_validation.py", extraRoots))
        assertFalse(GitHubSyncScope.isIncluded("reports/account_balances.csv", extraRoots))
        assertFalse(GitHubSyncScope.isIncluded("README.md", extraRoots))
        assertFalse(GitHubSyncScope.isIncluded("txns/2026/2026-12.bean.conflict-123", extraRoots))
        assertFalse(GitHubSyncScope.isIncluded("plugins/evil.py", extraRoots))
    }

    @Test
    fun `rankMainCandidates prefers root main bean over other files`() {
        val ranked = GitHubSyncScope.rankMainCandidates(
            listOf(
                "txns/2026/2026-12.bean",
                "accounts.bean",
                "mobile.bean",
                "main.bean",
                "prices.bean",
            ),
        )
        assertEquals("main.bean", ranked.first())
        assertEquals("mobile.bean", ranked[1])
    }

    @Test
    fun `codec parses repo, commit, tree and encodes mutations with null sha for deletions`() {
        val treeJson = """
            {
              "sha": "tree123",
              "truncated": false,
              "tree": [
                {"path": "main.bean", "mode": "100644", "type": "blob", "sha": "aaa", "size": 10},
                {"path": "txns", "mode": "040000", "type": "tree", "sha": "bbb"},
                {"path": "link", "mode": "120000", "type": "blob", "sha": "ccc", "size": 4}
              ]
            }
        """.trimIndent()
        val tree = GitHubApiCodec.parseTree(treeJson)!!
        assertEquals("tree123", tree.sha)
        assertFalse(tree.truncated)
        assertEquals(1, tree.entries.size)
        assertEquals("main.bean", tree.entries.single().path)

        val encodedTree = GitHubApiCodec.encodeCreateTreeBody(
            baseTreeSha = "tree123",
            mutations = listOf(
                GitHubTreeMutation("main.bean", "newsha"),
                GitHubTreeMutation("old.bean", null),
            ),
        )
        assertTrue("\"base_tree\": \"tree123\"" in encodedTree)
        assertTrue("\"sha\": null" in encodedTree)
    }

    @Test
    fun `syncState persists and reloads snapshot atomically`() {
        val workspace = ProjectWorkspace(root)
        val state = GitHubSyncState(workspace)
        val snapshot = GitHubSyncSnapshot(
            commitSha = "deadbeef",
            hashes = mapOf("main.bean" to "111", "txns/2026.bean" to "222"),
        )
        state.write("p", snapshot)
        assertEquals(snapshot, state.read("p"))
        state.clear("p")
        assertEquals(GitHubSyncSnapshot(null, emptyMap()), state.read("p"))
    }

    @Test
    fun `textDiff computes additions, removals, and detects binary files`() {
        val diff = GitHubTextDiff.compute(
            "line 1\nline 2\nline 3\n".toByteArray(),
            "line 1\nline 2 edited\nline 3\n".toByteArray(),
        )
        assertTrue(diff is GitHubTextDiff.DiffResult.Lines)
        val lines = (diff as GitHubTextDiff.DiffResult.Lines).lines
        assertTrue(lines.any { it.kind == GitHubTextDiff.LineKind.REMOVED && it.text == "line 2" })
        assertTrue(lines.any { it.kind == GitHubTextDiff.LineKind.ADDED && it.text == "line 2 edited" })

        val bin = GitHubTextDiff.compute(byteArrayOf(0, 1, 2), "text".toByteArray())
        assertTrue(bin is GitHubTextDiff.DiffResult.Binary)
    }

    @Test
    fun `new main file helpers validate names, suggest defaults, and generate content`() {
        assertEquals("android.bean", GitHubSyncScope.normalizeNewMainFile("android", listOf("main.bean")).getOrThrow())
        assertEquals(
            "devices/pixel.bean",
            GitHubSyncScope.normalizeNewMainFile("devices\\pixel", listOf("main.bean")).getOrThrow(),
        )
        assertTrue(GitHubSyncScope.normalizeNewMainFile("main.bean", listOf("main.bean")).isFailure)
        assertTrue(GitHubSyncScope.normalizeNewMainFile("../evil", emptyList()).isFailure)

        assertEquals("main.bean", GitHubSyncScope.suggestNewMainFile(emptyList()))
        assertEquals("android.bean", GitHubSyncScope.suggestNewMainFile(listOf("main.bean")))
        assertEquals("beanbook.bean", GitHubSyncScope.suggestNewMainFile(listOf("main.bean", "android.bean")))

        val wrapped = GitHubSyncScope.buildNewMainContent("My \"Ledger\"", "devices/android.bean", "main.bean", "CNY")
        assertTrue("option \"title\" \"My \\\"Ledger\\\"\"" in wrapped)
        assertTrue("include \"../main.bean\"" in wrapped)

        val standalone = GitHubSyncScope.buildNewMainContent("Fresh", "main.bean", null, "CNY")
        assertTrue("option \"operating_currency\" \"CNY\"" in standalone)
        assertFalse("include " in standalone)
    }
}
