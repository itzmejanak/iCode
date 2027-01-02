package dev.icode.mobile.ui

import android.content.ContextWrapper
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.designsystem.IcodeMenuAction
import dev.icode.mobile.domain.AssistantTurn
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.LineEnding
import dev.icode.mobile.domain.OpenDocument
import dev.icode.mobile.domain.TextEncoding
import dev.icode.mobile.domain.files.CarryWork
import dev.icode.mobile.domain.files.ExplorerState
import dev.icode.mobile.domain.files.FavoriteFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every explorer's actions are four tiles and one ordered list of lines, gated by ItemInUse. */
class FileItemActionsTest {
    private val empty = ICodeStateHolder.emptySnapshot()
    private val sent = mutableListOf<ICodeIntent>()
    private val opened = mutableListOf<String>()
    private val selected = mutableListOf<List<String>>()
    private var carriedCount = 0
    private val pages = SheetPageActions(compress = { opened += "Pack" }, properties = { opened += "Details" })

    private val src = ActionTarget("/w/app/src", "src", folder = true, runtimePath = "/workspace/app/src")
    private val notes = ActionTarget("/w/app/notes.txt", "notes.txt", folder = false, runtimePath = "/workspace/app/notes.txt")
    private val app = ActionTarget("/w/app", "app", folder = true, runtimePath = "/workspace/app", workspace = true)

    private fun actions(
        target: ActionTarget = src,
        snapshot: ICodeSnapshot = empty,
        openable: Boolean = true,
        listed: Boolean = false,
        onSelect: ((List<String>) -> Unit)? = null,
    ) = FileItemActions.of(
        context = ContextWrapper(null),
        dispatch = { sent += it },
        targets = listOf(target),
        snapshot = snapshot,
        onRename = { opened += "Rename" },
        pages = pages,
        open = IcodeMenuAction("Open", Icons.Outlined.FolderOpen, {}).takeIf { openable },
        openTerminal = if (target.workspace) ({}) else null,
        showInList = if (listed) ({}) else null,
        onSelect = onSelect,
        onCarried = { carriedCount++ },
    )

    private fun many(
        vararg targets: ActionTarget,
        onRename: (() -> Unit)? = { opened += "Rename" },
        pages: SheetPageActions = this.pages,
        onSelect: ((List<String>) -> Unit)? = { selected += it },
    ) = FileItemActions.of(
        context = ContextWrapper(null),
        dispatch = { sent += it },
        targets = targets.toList(),
        snapshot = empty,
        onRename = onRename,
        pages = pages,
        onSelect = onSelect,
    )

    @Test fun `four tiles always lead in order and Copy Move Delete dispatch Carry and Trash`() {
        val model = actions()
        assertEquals(listOf("Copy", "Move", "Rename", "Delete"), model.tiles.map { it.label })
        assertTrue(model.tiles.all { it.enabled })
        assertTrue(model.tiles.last().destructive)
        assertTrue(model.tiles[2].opensPage)
        assertNull(model.held)
        model.tiles[0].onClick()
        model.tiles[1].onClick()
        model.tiles[2].onClick()
        model.tiles[3].onClick()
        assertEquals(
            listOf<ICodeIntent>(
                FilesIntent.Carry(CarryWork.Copy, listOf(src.location)),
                FilesIntent.Carry(CarryWork.Move, listOf(src.location)),
                FilesIntent.Trash(listOf(src.location)),
            ),
            sent,
        )
        assertEquals(2, carriedCount)
        assertEquals(listOf("Rename"), opened)
    }

    @Test fun `ItemInUse disables Move Rename and Delete before the tap while Copy stays enabled`() {
        val busy = empty.copy(assistant = empty.assistant.copy(turn = AssistantTurn(app.location, "app", "s1", "Working…")))
        val model = actions(target = app, snapshot = busy)
        assertNotNull(model.held)
        assertEquals(listOf(true, false, false, false), model.tiles.map { it.enabled })
        assertEquals(ICodeIntent.StopAssistant, (model.held?.helps?.way as? dev.icode.mobile.domain.news.NewsWay.Ask)?.intent)

        val dirty = OpenDocument("notes.txt", notes.location, "", TextEncoding.entries.first(), LineEnding.entries.first(), dirty = true, readOnly = false)
        val unsaved = actions(target = notes, snapshot = empty.copy(openDocuments = listOf(dirty)))
        assertEquals("notes.txt is not saved", unsaved.held?.title)
        assertEquals(listOf(true, false, false, false), unsaved.tiles.map { it.enabled })
    }

    @Test fun `a folder's lines follow v2 order and Favorites toggles between Pin and Unpin`() {
        val unpinned = actions(onSelect = { selected += it })
        assertEquals(
            listOf("Open", "Duplicate", "Pack into one file", "Pin", "Copy the path", "Details", "Choose several"),
            unpinned.lines.map { it.label },
        )
        assertEquals(listOf("Pack into one file", "Details"), unpinned.lines.filter { it.opensPage }.map { it.label })

        val pinned = actions(snapshot = empty.copy(explorer = ExplorerState(favorites = listOf(FavoriteFolder("src", src.location, src.runtimePath)))))
        pinned.lines.single { it.label == "Unpin" }.onClick()
        assertEquals(listOf<ICodeIntent>(FilesIntent.Favorite(src.location, pinned = false)), sent)
    }

    @Test fun `a workspace exposes Open in the terminal, Show its files, and Pack into one file`() {
        val model = actions(target = app, listed = true)
        assertEquals(
            listOf("Open", "Open in the terminal", "Show its files", "Duplicate", "Pack into one file", "Pin in Files", "Copy the path", "Details"),
            model.lines.map { it.label },
        )
    }

    @Test fun `a file offers Open in another app and Share, and archives offer Unpack here or elsewhere`() {
        val file = actions(target = notes, listed = true)
        assertEquals(
            listOf("Open", "Show in its folder", "Open in another app", "Share", "Duplicate", "Pack into one file", "Copy the path", "Details"),
            file.lines.map { it.label },
        )
        val archive = actions(target = ActionTarget("/w/app/site.tar.gz", "site.tar.gz", folder = false, runtimePath = "/workspace/app/site.tar.gz"))
        assertTrue(archive.lines.none { it.label == "Pack into one file" })
        archive.lines.single { it.label == "Unpack here" }.onClick()
        archive.lines.single { it.label == "Unpack elsewhere" }.onClick()
        assertEquals(
            listOf<ICodeIntent>(
                FilesIntent.Extract(listOf("/w/app/site.tar.gz")),
                FilesIntent.Carry(CarryWork.Unpack, listOf("/w/app/site.tar.gz")),
            ),
            sent,
        )
        val rar = actions(target = ActionTarget("/w/app/old.rar", "old.rar", folder = false, runtimePath = "/workspace/app/old.rar"))
            .lines.single { it.label == "Unpack" }
        assertFalse(rar.enabled)
        assertTrue(rar.detail!!.contains(".rar"))
    }

    @Test fun `multi-folder selections disable Rename, omit Pack, keep Move and Delete, and explain why`() {
        val model = many(
            notes,
            notes.copy(location = "/phone/Download/b.txt", name = "b.txt"),
            onRename = null,
            pages = SheetPageActions(compress = null, properties = {}),
        )
        assertEquals(listOf(true, true, false, true), model.tiles.map { it.enabled })
        assertEquals("They are in several folders", model.held?.title)
        assertEquals(
            listOf("Share the files", "Duplicate", "Copy the paths", "Details", "Choose several"),
            model.lines.map { it.label },
        )
        model.lines.single { it.label == "Choose several" }.onClick()
        assertEquals(listOf(listOf(notes.location, "/phone/Download/b.txt")), selected)
    }

    @Test fun `a file with nothing to open it in omits Open`() {
        assertEquals("Duplicate", actions(openable = false).lines.first().label)
    }

    @Test fun `+ makes a folder, and a file where one can go`() {
        assertEquals(listOf("New folder", "New file"), FileItemActions.creation({}, {}).map { it.label })
        assertEquals(listOf("New folder"), FileItemActions.creation(null, {}).map { it.label })
    }

    @Test fun `multi-selection sheet includes Choose the others when onInvert is supplied`() {
        var inverted = false
        val model = FileItemActions.of(
            context = ContextWrapper(null),
            dispatch = { sent += it },
            targets = listOf(src, notes),
            snapshot = empty,
            onRename = { opened += "Rename" },
            pages = pages,
            onInvert = { inverted = true },
        )
        val invert = model.lines.single { it.label == FileItemActions.INVERT_LABEL }
        assertFalse(invert.opensPage)
        invert.onClick()
        assertTrue(inverted)
    }

    @Test fun `phone folder exposes Make it a workspace when onMakeWorkspace is provided`() {
        var imported = false
        val model = FileItemActions.of(
            context = ContextWrapper(null),
            dispatch = { sent += it },
            targets = listOf(src),
            snapshot = empty,
            onRename = { opened += "Rename" },
            pages = pages,
            onMakeWorkspace = { imported = true },
        )
        model.lines.single { it.label == "Make it a workspace" }.onClick()
        assertTrue(imported)
    }
}
