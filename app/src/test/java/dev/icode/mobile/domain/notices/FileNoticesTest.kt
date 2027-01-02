package dev.icode.mobile.domain.notices

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.files.ExplorerState
import dev.icode.mobile.domain.files.FileStep
import dev.icode.mobile.domain.files.FileTask
import dev.icode.mobile.domain.files.StoragePlace
import dev.icode.mobile.domain.files.TrashedItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNoticesTest {
    private val open = ICodeStateHolder.emptySnapshot().copy(activeWorkspace = "phone", activeWorkspaceLocation = "/w/phone")

    @Test fun `a change is where its first step was, by the folder it was in`() {
        assertEquals("phone · src", FileNotices.placeOf(open, listOf(FileStep.Trashed("t1", "/w/phone/src/notes.md")))?.line)
        assertEquals("phone · app/src", FileNotices.placeOf(open, listOf(FileStep.Moved("/w/phone/app/src/a.kt", "/w/phone/lib/a.kt")))?.line)
        assertEquals(NoticePlace("phone", "/w/phone"), FileNotices.placeOf(open, listOf(FileStep.Made("/w/phone/a.md"))))
    }

    @Test fun `a change of nothing is nowhere`() {
        assertEquals("a workspace itself is where workspaces are", NoticePlace("Workspaces"), FileNotices.placeOf(open, listOf(FileStep.Restored("t1", "/w/phone"))))
        assertNull(FileNotices.placeOf(open, emptyList()))
    }

    @Test fun `a change is kept silently as done and rings no bell`() {
        val moved = FileNotices.changed("Moved notes.md to Trash", NoticePlace("phone", "/w/phone", subject = "src"))
        assertEquals(NoticeKeep.Done, moved.keep)
        assertTrue(moved.actions.isEmpty())
        assertFalse(NoticeRules.rings(moved))
    }

    @Test fun `what went to Trash can come back from its notice, while Trash has it`() {
        val deleted = FileNotices.changed("Moved 2 items to Trash", null, listOf(FileStep.Trashed("t1", "/w/a"), FileStep.Trashed("t2", "/w/b")))
        assertEquals(listOf(NoticeAction.Undo(listOf("t1", "t2"))), deleted.actions)
        assertTrue(NoticeRules.available(deleted, open).isEmpty())
        val held = TrashedItem("t2", "b", "/w/b", "/workspace/b", "/trash/t2", StoragePlace.Private, 0, folder = false, bytes = 1, workspace = false)
        assertEquals(deleted.actions, NoticeRules.available(deleted, open.copy(explorer = ExplorerState(trash = listOf(held)))))
        assertTrue(FileNotices.changed("Copied a", null, listOf(FileStep.Made("/w/a"))).actions.isEmpty())
    }

    @Test fun `what stopped short says what it could not do, and where to`() {
        assertEquals("Couldn't move notes.md to Trash", FileNotices.stopped(FileTask.Trash, "notes.md", null, null).title)
        assertEquals("Couldn't copy 2 items to assets", FileNotices.stopped(FileTask.Copy, "2 items", "assets", null).title)
        assertEquals(NoticeKeep.NeedsYou, FileNotices.stopped(FileTask.Trash, "notes.md", null, null).keep)
        assertEquals("Deleted 3 items for good", FileNotices.deletedForGood(listOf("a", "b", "c"), null).title)
    }
}
