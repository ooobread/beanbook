package io.github.pintofi.beanbook.core.data

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class ProjectWriterBatchTest {

    private val root: File = Files.createTempDirectory("writer-batch-test").toFile()
    private val workspace = ProjectWorkspace(root)
    private val journal = WriteJournal(workspace)
    private val projectId = "p"

    private fun newProject(): File {
        workspace.createProject(projectId, title = "Batch")
        return workspace.projectDir(projectId)
    }

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun `applyBatch commits multiple files atomically and notifies onCommitted`() = runBlocking {
        val dir = newProject()
        val main = workspace.mainFile(projectId)
        val mainBefore = main.readText()
        val monthFile = dir.resolve("files/2026-12.beancount")
        val committed = mutableListOf<Pair<String, String>>()
        val writer = ProjectWriter(
            workspace = workspace,
            journal = journal,
            validator = LedgerValidator { Result.success(emptyList()) },
            onCommitted = { id, op -> committed += id to op },
        )

        val result = writer.applyBatch(
            projectId = projectId,
            changes = listOf(
                FileChange(
                    file = monthFile,
                    expectedSha = "",
                    newContent = "2026-12-13 * \"Coffee\"\n  Expenses:Food:Groceries  15.00 USD\n  Assets:Cash\n"
                        .toByteArray(Charsets.UTF_8),
                ),
                FileChange(
                    file = main,
                    expectedSha = WriteJournal.sha256(main),
                    newContent = (mainBefore + "\ninclude \"files/2026-12.beancount\"\n").toByteArray(Charsets.UTF_8),
                ),
            ),
            operation = "github-pull",
            policy = ErrorPolicy.KEEP_AND_REPORT,
        )

        assertTrue(result is WriteResult.Committed, "unexpected: $result")
        assertTrue(monthFile.isFile)
        assertTrue(main.readText().contains("include \"files/2026-12.beancount\""))
        assertEquals(listOf(projectId to "github-pull"), committed)
    }

    @Test
    fun `applyBatch rolls back all files when validation fails under rollback policy`() = runBlocking {
        val dir = newProject()
        val main = workspace.mainFile(projectId)
        val mainBefore = main.readText()
        val extra = dir.resolve("files/extra.beancount")
        val committed = mutableListOf<String>()
        val writer = ProjectWriter(
            workspace = workspace,
            journal = journal,
            validator = LedgerValidator { Result.failure(IllegalStateException("broken")) },
            onCommitted = { _, op -> committed += op },
        )

        val result = writer.applyBatch(
            projectId = projectId,
            changes = listOf(
                FileChange(extra, "", "bad".toByteArray(Charsets.UTF_8)),
                FileChange(main, WriteJournal.sha256(main), (mainBefore + "\n; x\n").toByteArray(Charsets.UTF_8)),
            ),
            operation = "github-pull",
            policy = ErrorPolicy.ROLLBACK_ON_NEW_ERRORS,
        )

        assertTrue(result is WriteResult.RolledBack, "unexpected: $result")
        assertFalse(extra.exists())
        assertEquals(mainBefore, main.readText())
        assertTrue(committed.isEmpty())
    }

    @Test
    fun `applyBatch refuses stale sha without touching disk`() = runBlocking {
        val dir = newProject()
        val txns = dir.resolve("files/transactions.beancount")
        val before = txns.readText()
        val extra = dir.resolve("files/new.beancount")
        val writer = ProjectWriter(workspace, journal, LedgerValidator { Result.success(emptyList()) })

        val result = writer.applyBatch(
            projectId = projectId,
            changes = listOf(
                FileChange(extra, "", "content".toByteArray(Charsets.UTF_8)),
                FileChange(txns, "stale-sha", "overwritten".toByteArray(Charsets.UTF_8)),
            ),
        )

        assertTrue(result is WriteResult.Refused, "unexpected: $result")
        assertFalse(extra.exists())
        assertEquals(before, txns.readText())
    }

    @Test
    fun `applyBatch refuses escaping path and deleting main file`() = runBlocking {
        val dir = newProject()
        val main = workspace.mainFile(projectId)
        val writer = ProjectWriter(workspace, journal, LedgerValidator { Result.success(emptyList()) })

        val escape = writer.applyBatch(
            projectId = projectId,
            changes = listOf(FileChange(dir.resolve("../outside.bean"), "", "x".toByteArray())),
        )
        assertTrue(escape is WriteResult.Refused)

        val deleteMain = writer.applyBatch(
            projectId = projectId,
            changes = listOf(FileChange(main, WriteJournal.sha256(main), null)),
        )
        assertTrue(deleteMain is WriteResult.Refused)
        assertTrue(main.isFile)
    }

    @Test
    fun `undoLast reverts an entire committed batch`() = runBlocking {
        val dir = newProject()
        val main = workspace.mainFile(projectId)
        val mainBefore = main.readText()
        val extra = dir.resolve("files/added.beancount")
        val writer = ProjectWriter(workspace, journal, LedgerValidator { Result.success(emptyList()) })

        val committed = writer.applyBatch(
            projectId = projectId,
            changes = listOf(
                FileChange(extra, "", "; added\n".toByteArray(Charsets.UTF_8)),
                FileChange(main, WriteJournal.sha256(main), (mainBefore + "\n; edited\n").toByteArray(Charsets.UTF_8)),
            ),
            operation = "github-pull",
            policy = ErrorPolicy.KEEP_AND_REPORT,
        )
        assertTrue(committed is WriteResult.Committed)
        assertTrue(extra.isFile)

        val undone = writer.undoLast(projectId)
        assertTrue(undone is WriteResult.Committed, "unexpected: $undone")
        assertFalse(extra.exists())
        assertEquals(mainBefore, main.readText())
    }
}
