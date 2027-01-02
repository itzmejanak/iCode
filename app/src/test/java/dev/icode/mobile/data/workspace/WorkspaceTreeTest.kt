package dev.icode.mobile.data.workspace

import dev.icode.mobile.data.git.GitWorkspaceSnapshot
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.data.storage.WorkspacePaths
import dev.icode.mobile.domain.FileKind
import dev.icode.mobile.domain.GitChange
import dev.icode.mobile.domain.GitRepositoryState
import dev.icode.mobile.domain.GitStatusCodes
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkspaceTreeTest {
    @get:Rule val temp = TemporaryFolder()
    private val root = "/workspace"
    private val folder = DocumentNode("src", "$root/src", FileKind.Folder)
    private val child = DocumentNode("Main.kt", "$root/src/Main.kt", FileKind.File)

    @Test fun `folder tap expands and next tap collapses without gateway state`() = runBlocking {
        val stateHolder = ICodeStateHolder()
        stateHolder.update { it.copy(activeWorkspaceLocation = root) }
        val tree = WorkspaceTree(stateHolder, WorkspaceFileSource(GuestPaths(File("/rootfs"), WorkspacePaths(File("/workspaces"))))) { location ->
            if (location == folder.location) listOf(child) else emptyList()
        }
        tree.reset(root, listOf(folder))

        tree.toggle(root, folder.location)
        assertEquals(listOf(folder.location, child.location), stateHolder.current.files.map { it.path })
        assertTrue(stateHolder.current.files.first().expanded)

        tree.toggle(root, folder.location)
        assertEquals(listOf(folder.location), stateHolder.current.files.map { it.path })
        assertFalse(stateHolder.current.files.first().expanded)
    }

    @Test fun `late tap from previous workspace cannot replace current rows`() = runBlocking {
        val stateHolder = ICodeStateHolder()
        stateHolder.update { it.copy(activeWorkspaceLocation = "/new") }
        val tree = WorkspaceTree(stateHolder, WorkspaceFileSource(GuestPaths(File("/rootfs"), WorkspacePaths(File("/workspaces"))))) { listOf(child) }
        tree.reset("/new", emptyList())

        tree.toggle(root, folder.location)

        assertTrue(stateHolder.current.files.isEmpty())
    }

    @Test fun `single-child folder chains compact automatically and expand from leaf`() = runBlocking {
        val ws = temp.newFolder("ws")
        val a = File(ws, "a").apply { mkdirs() }
        val b = File(a, "b").apply { mkdirs() }
        val c = File(b, "c").apply { mkdirs() }
        val main = File(c, "Main.kt").apply { writeText("fun main() {}") }
        val readme = File(c, "README.md").apply { writeText("# hi") }
        val source = WorkspaceFileSource(GuestPaths(temp.newFolder("rootfs"), WorkspacePaths(ws.parentFile)))
        val stateHolder = ICodeStateHolder().apply { update { it.copy(activeWorkspaceLocation = ws.path) } }
        val tree = WorkspaceTree(stateHolder, source) { source.listChildren(it, showHidden = false) }
        tree.reset(ws.path, source.listChildren(ws.path, showHidden = false))

        val initial = tree.rows(ws.path, GitWorkspaceSnapshot(null, emptyList()))
        assertEquals(listOf("a/b/c"), initial.map { it.name })
        assertEquals(listOf(c.path), initial.map { it.path })

        tree.toggle(ws.path, c.path)
        assertEquals(listOf("a/b/c", main.name, readme.name), stateHolder.current.files.map { it.name })
    }

    @Test fun `persisted expanded folders restore, drop deleted ones, collapseAll and relocate`() = runBlocking {
        val ws = temp.newFolder("proj")
        val src = File(ws, "src").apply { mkdirs() }
        val docs = File(ws, "docs").apply { mkdirs() }
        val file = File(src, "app.kt").apply { writeText("") }
        val store = MemoryWorkspaceStore()
        store.saveExpandedFolders(ws.path, listOf(src.path, File(ws, "deleted").path))
        val source = WorkspaceFileSource(GuestPaths(temp.newFolder("rootfs2"), WorkspacePaths(ws.parentFile)))
        val stateHolder = ICodeStateHolder().apply { update { it.copy(activeWorkspaceLocation = ws.path) } }
        val tree = WorkspaceTree(stateHolder, source, store = store) { source.listChildren(it, false) }

        tree.reset(ws.path, source.listChildren(ws.path, false))
        assertEquals(listOf(src.path), store.loadExpandedFolders(ws.path))
        val rows = tree.rows(ws.path, GitWorkspaceSnapshot(null, emptyList()))
        assertTrue(rows.any { it.path == file.path })

        tree.toggle(ws.path, docs.path)
        assertTrue(docs.path in store.loadExpandedFolders(ws.path))

        tree.relocate(docs.path, File(ws, "guides").path)
        assertTrue(File(ws, "guides").path in store.loadExpandedFolders(ws.path))
        assertFalse(docs.path in store.loadExpandedFolders(ws.path))

        tree.collapseAll(ws.path)
        assertTrue(store.loadExpandedFolders(ws.path).isEmpty())
        assertTrue(stateHolder.current.files.none { it.expanded })
    }

    @Test fun `ignored entries are marked weak and keep null gitStatus`() = runBlocking {
        val ws = temp.newFolder("ign")
        val dist = File(ws, "dist").apply { mkdirs() }
        val src = File(ws, "src.kt").apply { writeText("") }
        val source = WorkspaceFileSource(GuestPaths(temp.newFolder("rootfs3"), WorkspacePaths(ws.parentFile)))
        val stateHolder = ICodeStateHolder().apply { update { it.copy(activeWorkspaceLocation = ws.path) } }
        val tree = WorkspaceTree(stateHolder, source) { source.listChildren(it, false) }
        tree.reset(ws.path, source.listChildren(ws.path, false))

        val repo = GitRepositoryState(ws.path, "main", true, "origin", null, null, listOf("main"), lastCommit = null)
        val gitState = GitWorkspaceSnapshot(repo, listOf(GitChange(GitStatusCodes.MODIFIED, "src.kt", "src.kt", staged = false), GitChange(GitStatusCodes.UNTRACKED, "out.js", "dist/out.js", staged = false)))
        val rows = tree.rows(ws.path, gitState, ignored = setOf(dist.path))

        val distRow = rows.first { it.path == dist.path }
        val srcRow = rows.first { it.path == src.path }
        assertTrue(distRow.ignored)
        assertNull(distRow.gitStatus)
        assertFalse(srcRow.ignored)
        assertEquals(GitStatusCodes.MODIFIED, srcRow.gitStatus)
    }

    @Test fun `expanding a multi-child folder immediately compacts its child chains`() = runBlocking {
        val ws = temp.newFolder("nested")
        val src = File(ws, "src").apply { mkdirs() }
        val components = File(src, "components").apply { mkdirs() }
        val buttons = File(components, "buttons").apply { mkdirs() }
        File(buttons, "Btn.kt").apply { writeText("") }
        val utils = File(src, "utils").apply { mkdirs() }
        File(utils, "a.kt").apply { writeText("") }
        val source = WorkspaceFileSource(GuestPaths(temp.newFolder("rootfs4"), WorkspacePaths(ws.parentFile)))
        val stateHolder = ICodeStateHolder().apply { update { it.copy(activeWorkspaceLocation = ws.path) } }
        val tree = WorkspaceTree(stateHolder, source) { source.listChildren(it, false) }

        tree.reset(ws.path, source.listChildren(ws.path, false))
        tree.toggle(ws.path, src.path)

        val children = stateHolder.current.files.filter { it.depth == 1 }.map { it.name }
        assertEquals(listOf("components/buttons", "utils"), children)
    }

    @Test fun `folder 201 expands in memory while persistence keeps the most recent 200`() = runBlocking {
        val ws = temp.newFolder("many")
        val folders = (1..201).map { File(ws, "d$it").apply { mkdirs() } }
        val store = MemoryWorkspaceStore()
        val source = WorkspaceFileSource(GuestPaths(temp.newFolder("rootfs5"), WorkspacePaths(ws.parentFile)))
        val stateHolder = ICodeStateHolder().apply { update { it.copy(activeWorkspaceLocation = ws.path) } }
        val tree = WorkspaceTree(stateHolder, source, store = store) { source.listChildren(it, false) }

        tree.reset(ws.path, source.listChildren(ws.path, false))
        folders.forEach { tree.toggle(ws.path, it.path) }

        assertTrue(stateHolder.current.files.first { it.path == folders.last().path }.expanded)
        val saved = store.loadExpandedFolders(ws.path)
        assertEquals(200, saved.size)
        assertTrue(folders.last().path in saved)
        assertFalse(folders.first().path in saved)
    }
}
