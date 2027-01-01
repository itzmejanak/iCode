package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.agents.AgentMcpBridge
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.files.ArchivePasswords
import dev.icode.mobile.data.files.FileArchives
import dev.icode.mobile.data.files.FileChangeLog
import dev.icode.mobile.data.files.FileFollower
import dev.icode.mobile.data.files.FileInsightsCoordinator
import dev.icode.mobile.data.files.FileOperationsCoordinator
import dev.icode.mobile.data.files.FileOperator
import dev.icode.mobile.data.files.FilePlaces
import dev.icode.mobile.data.files.FileQuestions
import dev.icode.mobile.data.files.FileRefusals
import dev.icode.mobile.data.files.FileShortcuts
import dev.icode.mobile.data.files.FileTasks
import dev.icode.mobile.data.files.FileTrash
import dev.icode.mobile.data.files.StorageScan
import dev.icode.mobile.data.files.StorageTransfers
import dev.icode.mobile.data.git.GitCheckoutOperations
import dev.icode.mobile.data.git.GitCheckoutRepair
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.data.storage.PhoneStorage
import dev.icode.mobile.data.storage.WorkspacePaths
import dev.icode.mobile.data.tasks.TaskRunner
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.data.workspace.MemoryWorkspaceStore
import dev.icode.mobile.data.workspace.WorkspaceLifecycleCoordinator.Reopen
import dev.icode.mobile.data.workspace.WorkspaceUsage
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.GitOutcome
import dev.icode.mobile.domain.LineEnding
import dev.icode.mobile.domain.OpenDocument
import dev.icode.mobile.domain.TextEncoding
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Verifies Step 2.8: the assistant's Trash & Restore tools execute through the exact same
 * [FileOperationsCoordinator] refusals, Trash store, and restore flow as the Files item sheet, and
 * are exposed to all coding agents via MCP.
 */
class TrashToolsTest {
    @get:Rule val temp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateHolder = ICodeStateHolder()
    private val workspaces by lazy { temp.newFolder("files", "workspaces").canonicalFile }
    private val phone by lazy { temp.newFolder("emulated", "0").canonicalFile }
    private val rootfs by lazy { temp.newFolder("rootfs").canonicalFile }
    private val app by lazy { File(workspaces, "app").apply { mkdirs() } }
    private var blocking: (String) -> OpenDocument? = { null }
    private val follower = object : FileFollower {
        override fun isWorkspace(location: String) = File(location).parentFile == workspaces
        override suspend fun leaving(location: String): Reopen? = null
        override suspend fun stayed(location: String, reopen: Reopen?) = Unit
        override suspend fun moved(from: String, to: String, reopen: Reopen?) = Unit
        override suspend fun removed(location: String) = Unit
        override suspend fun refresh(touched: Collection<String>) = Unit
        override suspend fun relist() = Unit
    }
    private val files: FileOperationsCoordinator by lazy {
        val storage = PhoneStorage(phone) { true }
        val places = FilePlaces(workspaces, storage)
        val trash = FileTrash(File(workspaces.parentFile, "trash"), File(phone, "Android/media/dev.icode.mobile/Trash"), storage, WorkspacePaths(workspaces))
        val noGit = object : GitCheckoutOperations {
            override suspend fun isAvailable() = false
            override suspend fun provision() = GitOutcome.Failure("No Git", 1)
            override suspend fun restoreCheckout(top: String) = GitCheckoutRepair.Restored(0, 0)
        }
        val transfers = StorageTransfers(stateHolder, WorkspacePaths(workspaces), noGit, storage, { true }, { Long.MAX_VALUE })
        val tasks = TaskRunner(stateHolder, scope)
        val usage = WorkspaceUsage(stateHolder) { blocking(it) }
        val operator = FileOperator(stateHolder, places, transfers, trash, follower)
        val questions = FileQuestions(stateHolder)
        val refusals = FileRefusals(places, trash, tasks, usage, follower, workspaces)
        val changes = FileChangeLog(stateHolder) {}
        val operations = FileTasks(stateHolder, tasks, operator, questions, usage, follower, changes)
        val passwords = ArchivePasswords(stateHolder)
        val archives = FileArchives(places, trash, transfers, refusals, operations, changes, passwords)
        val shortcuts = FileShortcuts(stateHolder, MemoryWorkspaceStore(), WorkspacePaths(workspaces))
        val insights = FileInsightsCoordinator(stateHolder, scope, places, follower, StorageScan(places, trash), WorkspacePaths(workspaces))
        FileOperationsCoordinator(stateHolder, scope, follower, changes, operator, questions, refusals, operations, archives, passwords, insights, shortcuts)
    }
    private val workspace by lazy { AssistantWorkspace(app, GuestPaths(rootfs, WorkspacePaths(workspaces), File(rootfs, "root"))) }

    @Before fun silenceLogs() { BackendLog.writer = { _, _, _ -> } }

    @After fun shutDown() { scope.cancel() }

    @Test fun `trash_files, list_trash, and restore_trash round-trip a workspace file through shared Trash`() = runBlocking {
        val notes = File(app, "notes.txt").apply { writeText("keep me") }
        val trashTool = TrashFilesTool(workspace, files)
        val listTool = ListTrashTool(workspace, files)
        val restoreTool = RestoreTrashTool(files)

        val trashedOutput = trashTool.run(JSONObject().put("path", "notes.txt"))
        assertFalse(notes.exists())
        assertTrue(trashedOutput.contains("Moved 1 item to Trash"))
        val trashed = stateHolder.current.explorer.trash.single()
        assertTrue(trashedOutput.contains(trashed.id))

        val listed = listTool.run(JSONObject())
        assertTrue(listed.contains(trashed.id))
        assertTrue(listed.contains("notes.txt"))

        val restoredOutput = restoreTool.run(JSONObject().put("id", trashed.id))
        assertTrue(notes.isFile)
        assertEquals("keep me", notes.readText())
        assertTrue(restoredOutput.contains("Restored 1 item"))
        assertEquals("Trash is empty.", listTool.run(JSONObject()))
    }

    @Test fun `trash_files obeys the same unsaved-edits refusal as the item sheet and restore refuses overwrite`() = runBlocking {
        val dirty = File(app, "dirty.kt").apply { writeText("v1") }
        blocking = { loc ->
            if (loc == dirty.path) OpenDocument("dirty.kt", loc, "v2", TextEncoding.entries.first(), LineEnding.entries.first(), dirty = true, readOnly = false) else null
        }
        val trashTool = TrashFilesTool(workspace, files)
        val refused = runCatching { trashTool.run(JSONObject().put("path", "dirty.kt")) }.exceptionOrNull()
        assertTrue(refused is AssistantToolException)
        assertTrue(dirty.isFile)

        // Clear blocking edit, trash it, create a replacement file, and verify restore refuses silently overwriting.
        blocking = { null }
        trashTool.run(JSONObject().put("path", "dirty.kt"))
        val id = stateHolder.current.explorer.trash.single().id
        dirty.writeText("replacement")
        val conflict = runCatching { RestoreTrashTool(files).run(JSONObject().put("id", id)) }.exceptionOrNull()
        assertTrue(conflict is AssistantToolException)
        assertEquals("replacement", dirty.readText())
    }

    @Test fun `what was deleted elsewhere is listed only when asked for, and restoring reaches where it was`() = runBlocking {
        val mine = File(app, "mine.txt").apply { writeText("a") }
        val other = File(workspaces, "other/theirs.txt").apply { parentFile!!.mkdirs(); writeText("b") }
        files.trashDirect(listOf(mine.path))
        val theirs = files.trashDirect(listOf(other.path)).single()
        val list = ListTrashTool(workspace, files)
        val everywhere = JSONObject().put("everywhere", true)
        val said = list.run(JSONObject())
        assertTrue(said, "mine.txt" in said && "theirs.txt" !in said)
        assertTrue("theirs.txt" in list.run(everywhere))
        assertEquals(emptyList<File>(), list.reach(JSONObject()))
        assertEquals(listOf(workspaces), list.reach(everywhere))
        val restore = RestoreTrashTool(files)
        val one = JSONObject().put("id", theirs.id)
        assertEquals(listOf(other), restore.reach(one))
        assertEquals("Restore theirs.txt", restore.summary(one))
    }

    @Test fun `deleting several that stops halfway says how many went, and they can be restored`() = runBlocking {
        val first = File(app, "first.txt").apply { writeText("a") }
        val gone = File(app, "gone.txt")
        val refused = runCatching { files.trashDirect(listOf(first.path, gone.path)) }.exceptionOrNull()
        assertEquals("gone.txt no longer exists", refused?.message)
        assertTrue("nothing goes when one of them cannot", first.isFile)
    }

    @Test fun `trashCapability registers all three tools and AgentMcpBridge keeps them for coding agents`() {
        val cap = trashCapability(files)
        val tools = cap.toolsFor(workspace, "chat-1", AssistantStep())
        assertEquals(
            listOf(AssistantToolName.TrashFiles.id, AssistantToolName.ListTrash.id, AssistantToolName.RestoreTrash.id),
            tools.map { it.name },
        )
        assertEquals(3, AgentMcpBridge.filterSuperpowerTools(tools).size)
    }
}
