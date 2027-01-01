package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantDiffTest {
    private fun hunk(oldStart: Int, oldCount: Int, newStart: Int, newCount: Int, lines: List<GitDiffLine>) =
        GitDiffHunk(oldStart, oldCount, newStart, newCount, "@@ -$oldStart,$oldCount +$newStart,$newCount @@", lines)

    private fun line(kind: GitDiffLineKind, oldLine: Int? = null, newLine: Int? = null, text: String) =
        GitDiffLine(kind, oldLine, newLine, text)

    @Test fun `a diff from text keeps only changed lines and normalises line endings`() {
        val diff = AssistantDiff.between("one\r\ntwo\r\nthree\r\n", "one\nchanged\nthree\n")!!
        assertEquals(1, diff.hunks.size)
        val hunk = diff.hunks.single()
        assertEquals(2, hunk.oldStart)
        assertEquals(1, hunk.oldCount)
        assertEquals(2, hunk.newStart)
        assertEquals(1, hunk.newCount)
        assertEquals("@@ -2 +2 @@", hunk.header)
        assertEquals(listOf(GitDiffLineKind.Removed, GitDiffLineKind.Added), hunk.lines.map { it.kind })
        assertEquals(listOf("two", "changed"), hunk.lines.map { it.text })
        assertFalse(diff.truncated)
        assertTrue(diff.numbered)
        assertFalse(AssistantDiff.of(diff.hunks, numbered = false)!!.numbered)

        assertNull(AssistantDiff.between("a\r\nb\r\n", "a\nb\n"))
        assertEquals(LineChanges(0, 0), LineChanges.between("a\r\nb\r\n", "a\nb\n"))
        assertEquals(LineChanges(1, 1), LineChanges.of(LineChanges.hunks("a\r\nb\r\n", "a\r\nc\r\n")))
    }

    @Test fun `bounded hunks preserve context counts, recompute headers and keep their section names`() {
        val diff = AssistantDiff.of(
            listOf(
                GitDiffHunk(
                    10, 99, 20, 99, "@@ -10,99 +20,99 @@ fun demo()",
                    listOf(
                        line(GitDiffLineKind.Context, 10, 20, "a"),
                        line(GitDiffLineKind.Removed, 11, null, "b"),
                        line(GitDiffLineKind.Added, null, 21, "c"),
                        line(GitDiffLineKind.Added, null, 22, "d"),
                        line(GitDiffLineKind.Context, 12, 23, "e"),
                    ),
                ),
            ),
        )!!
        val hunk = diff.hunks.single()
        assertEquals(3, hunk.oldCount)
        assertEquals(4, hunk.newCount)
        assertEquals("@@ -10,3 +20,4 @@ fun demo()", hunk.header)
        // Context lines count in the hunk ranges but never as added or removed lines.
        assertEquals(LineChanges(2, 1), LineChanges.of(diff.hunks))
        assertEquals(LineChanges(2, 1), LineChanges.of(LineChanges.hunks("a\nb\ne\n", "a\nc\nd\ne\n")))
        assertFalse(diff.truncated)
        assertEquals(diff, AssistantDiff.of(diff.hunks))
    }

    @Test fun `a diff is clipped at line, hunk and character limits and says when it was shortened`() {
        val manyLines = (0 until 305).map { line(GitDiffLineKind.Added, null, it + 1, "line $it") }
        val linesDiff = AssistantDiff.of(listOf(hunk(0, 0, 1, 305, manyLines)))!!
        assertTrue(linesDiff.truncated)
        assertEquals(AssistantDiff.MAX_LINES, linesDiff.hunks.single().lines.size)
        assertEquals(300, linesDiff.hunks.single().newCount)
        assertEquals("@@ -0,0 +1,300 @@", linesDiff.hunks.single().header)
        assertEquals(300, LineChanges.of(linesDiff.hunks).added)

        val manyHunks = (1..81).map { index ->
            hunk(index, 0, index, 1, listOf(line(GitDiffLineKind.Added, null, index, "line $index")))
        }
        val hunksDiff = AssistantDiff.of(manyHunks)!!
        assertTrue(hunksDiff.truncated)
        assertEquals(AssistantDiff.MAX_HUNKS, hunksDiff.hunks.size)

        val wide = (0 until 130).map { line(GitDiffLineKind.Added, null, it + 1, "x".repeat(200)) }
        val charsDiff = AssistantDiff.of(listOf(hunk(0, 0, 1, 130, wide)))!!
        assertTrue(charsDiff.truncated)
        assertEquals(120, charsDiff.hunks.single().lines.size)
        assertEquals(AssistantDiff.MAX_CHARS, charsDiff.hunks.single().lines.sumOf { it.text.length })
        assertEquals(charsDiff.hunks, AssistantDiff.of(charsDiff.hunks)!!.hunks)
    }

    @Test fun `an overlong line is clipped and empty hunks yield no diff`() {
        assertNull(AssistantDiff.of(emptyList()))
        assertNull(AssistantDiff.of(listOf(hunk(1, 0, 1, 0, emptyList()))))

        val diff = AssistantDiff.of(
            listOf(hunk(1, 0, 1, 1, listOf(line(GitDiffLineKind.Added, null, 1, "a".repeat(300))))),
        )!!
        val text = diff.hunks.single().lines.single().text
        assertEquals("a".repeat(AssistantDiff.MAX_LINE_CHARS) + "…", text)
        assertTrue(diff.truncated)
        assertEquals(diff.hunks, AssistantDiff.of(diff.hunks)!!.hunks)
    }
}
