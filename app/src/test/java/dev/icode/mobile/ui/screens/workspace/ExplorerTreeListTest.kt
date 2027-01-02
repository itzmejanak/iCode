package dev.icode.mobile.ui.screens.workspace

import dev.icode.mobile.domain.FileEntry
import dev.icode.mobile.domain.FileKind
import dev.icode.mobile.domain.WorkspaceNameRules
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExplorerTreeListTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun `siblingNamesOf finds on-disk siblings for compacted chain leaf parent`() {
        val ws = temp.newFolder("compact-siblings")
        val a = File(ws, "a").apply { mkdirs() }
        val b = File(a, "b").apply { mkdirs() }
        val c = File(b, "c").apply { mkdirs() }
        File(b, "other").apply { mkdirs() }
        val visible = listOf(FileEntry(name = "a/b/c", path = c.path, kind = FileKind.Folder, depth = 0, expanded = false))

        assertTrue(siblingNamesOf(visible, b.path, ws.path).isEmpty())
        val siblings = siblingNamesOf(visible, b.path, ws.path) + readDiskSiblings(b.path)
        assertTrue("other" in siblings)
        assertEquals("other is there already", WorkspaceNameRules.inlineNameError("other", folder = true, siblingNames = siblings, currentName = "c"))
    }
}
