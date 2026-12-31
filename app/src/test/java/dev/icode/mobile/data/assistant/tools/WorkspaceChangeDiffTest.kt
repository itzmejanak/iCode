package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.workspace.WorkspaceFileSource
import dev.icode.mobile.domain.GitDiffLineKind
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkspaceChangeDiffTest {
    @get:Rule val temp = TemporaryFolder()

    private val runtime by lazy { TestRuntime(temp.root) }
    private val root by lazy { runtime.root }
    private val source by lazy { WorkspaceFileSource(runtime.paths) }
    private val writer by lazy { WorkspaceWriter(runtime.workspace, source, { false }) {} }
    private fun args(vararg pairs: Pair<String, Any>) = JSONObject(pairs.toMap())

    @Test fun `write_file keeps the added lines of a new file and the changed lines of a replacement`() = runBlocking {
        val write = WriteFileTool(writer)
        write.run(args("path" to "a.kt", "content" to "one\ntwo\n"))
        val created = write.lastDiff!!
        assertEquals(listOf(GitDiffLineKind.Added, GitDiffLineKind.Added), created.hunks.single().lines.map { it.kind })
        assertEquals(listOf("one", "two"), created.hunks.single().lines.map { it.text })

        write.run(args("path" to "a.kt", "content" to "one\nchanged\nthree\n"))
        val replaced = write.lastDiff!!
        val kinds = replaced.hunks.single().lines.map { it.kind }
        assertEquals(listOf(GitDiffLineKind.Removed, GitDiffLineKind.Added, GitDiffLineKind.Added), kinds)
        assertEquals(listOf("two", "changed", "three"), replaced.hunks.single().lines.map { it.text })

        write.run(args("path" to "a.kt", "content" to "one\nchanged\nthree\n"))
        assertNull("no change yields no diff", write.lastDiff)
    }

    @Test fun `edit_file keeps its diff, including for a CRLF file, and clears it on a refusal`() = runBlocking {
        val edit = EditFileTool(writer)
        File(root, "a.kt").writeText("val a = 1\nval b = 2\n")
        File(root, "w.txt").writeText("one\r\ntwo\r\n")

        edit.run(args("path" to "a.kt", "old_text" to "val a = 1", "new_text" to "val a = 3"))
        val diff = edit.lastDiff!!
        assertEquals(listOf("val a = 1", "val a = 3"), diff.hunks.single().lines.map { it.text })
        assertEquals(listOf(1, 1), diff.hunks.single().lines.map { it.oldLine ?: it.newLine })

        edit.run(args("path" to "w.txt", "old_text" to "one\ntwo", "new_text" to "1\n2"))
        val crlf = edit.lastDiff!!
        assertEquals(0, crlf.hunks.count { hunk -> hunk.lines.any { it.kind == GitDiffLineKind.Context } })
        assertEquals(listOf("one", "two", "1", "2"), crlf.hunks.single().lines.map { it.text })

        assertThrows(AssistantToolException::class.java) {
            runBlocking { edit.run(args("path" to "a.kt", "old_text" to "missing", "new_text" to "x")) }
        }
        assertNull("a refusal leaves no stale diff", edit.lastDiff)
        assertNotNull(diff)
    }
}
