package dev.icode.mobile.domain.files

import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Properties' rows and the question's words (docs/workspaces-and-files.md). */
class FilePropertiesTest {
    private val changed = LocalDateTime.of(2026, 10, 28, 14, 5).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val now = changed + 2 * 60 * 60 * 1000L

    private fun rows(facts: FileFacts, path: String? = "/workspace/app/Main.kt", branch: String? = null) =
        FileProperties.rows(facts, path, branch, ZoneOffset.UTC).associate { it.label to it.value }

    @Test fun `a file says its kind by extension, its exact size, when it changed, whether it runs`() {
        val facts = FileFacts(listOf("/w/app/Main.kt"), FactKind.File, folders = 0, modifiedAt = changed, executable = false, measured = TreeFacts(1_234_567, 0, 0))
        val rows = rows(facts)
        assertEquals(listOf("Size", "May run", "Changed", "Place"), rows.keys.toList())
        assertEquals("Code, .kt", FileProperties.kind(facts, "Main.kt"))
        assertEquals("1.2 MB (1,234,567 bytes)", rows["Size"])
        assertEquals("28 Oct 2026, 14:05", rows["Changed"])
        assertEquals("No", rows["May run"])
        assertEquals(listOf("Place"), FileProperties.rows(facts, "/workspace/app/Main.kt", null).filter { it.path }.map { it.label })
    }

    @Test fun `a folder is measured as it is open, and a workspace says its branch`() {
        val folder = FileFacts(listOf("/w/app"), FactKind.Workspace, folders = 1, modifiedAt = changed)
        assertEquals("Measuring…", rows(folder, branch = "main")["Size"])
        assertEquals("main", rows(folder, branch = "main")["Branch"])
        assertEquals("Workspace", FileProperties.kind(folder, "app"))
        val measured = rows(folder.copy(measured = TreeFacts(340L * 1024 * 1024, 1234, 56)))
        assertEquals("340 MB", measured["Size"])
        assertEquals("1,234 files, 56 folders", measured["Inside"])
        val closed = rows(folder.copy(measured = TreeFacts(null, 3, 1)))
        assertEquals("A folder could not be read", closed["Size"])
        assertEquals("3 files, 1 folder", closed["Inside"])
        assertEquals("Link to ../lib", FileProperties.kind(FileFacts(listOf("/w/a"), FactKind.Link, 0, linkTarget = "../lib"), "a"))
        assertEquals("File", FileProperties.kind(FileFacts(listOf("/w/LICENSE"), FactKind.File, 0), "LICENSE"))
    }

    @Test fun `many say how many, their size, and the folder they are in, or none where a view gathered them`() {
        val facts = FileFacts(listOf("/w/a", "/w/b", "/w/c.txt"), kind = null, folders = 2, measured = TreeFacts(2048, 10, 3))
        assertEquals(FileSelection.counted(2, 1), FileProperties.kind(facts, "3 chosen"))
        assertEquals(mapOf("Size" to "2.0 KB", "Inside" to "10 files, 3 folders", "Place" to "/workspace/app"), rows(facts, "/workspace/app"))
        assertEquals(listOf("Size", "Inside"), rows(facts, path = null).keys.toList())
    }

    @Test fun `what Trash holds says when it went, until when it stays, and its size`() {
        val item = TrashedItem("t1", "app", "/w/app", "/workspace/app", "/trash/files/t1", StoragePlace.Private, deletedAt = changed, folder = true, bytes = 3 * 1024 * 1024, workspace = true)
        val rows = FileProperties.trashed(item, now, ZoneOffset.UTC)
        assertEquals(listOf("Deleted", "Stays until", "Size"), rows.map { it.label })
        assertEquals(listOf("Today, 14:05", "27 Nov 2026", "3.0 MB"), rows.map { it.value })
        assertEquals("A folder could not be read", FileProperties.trashed(item.copy(bytes = null), now, ZoneOffset.UTC)[2].value)
        assertEquals("12 B (12 bytes)", FileProperties.trashed(item.copy(folder = false, workspace = false, name = "a.txt", bytes = 12), now, ZoneOffset.UTC)[2].value)
    }

    @Test fun `the question says each side, and offers the rest while there are others`() {
        assertEquals("1.2 MB, 2 h ago", ConflictSide(folder = false, bytes = 1_234_567, changedAt = changed).said(now))
        assertEquals("Folder, 2 h ago", ConflictSide(folder = true, bytes = null, changedAt = changed).said(now))
        val conflict = FileConflict(1, "a.txt", "/workspace/app", ConflictSide(false, 1, changed), ConflictSide(false, 2, changed), others = 0)
        assertNull(conflict.forOthers)
        assertEquals("The same for the next one", conflict.copy(others = 1).forOthers)
        assertEquals("The same for the other 4", conflict.copy(others = 4).forOthers)
    }
}
