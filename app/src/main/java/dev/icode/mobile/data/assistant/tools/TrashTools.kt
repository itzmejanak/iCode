package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.capabilities.BackendCapability
import dev.icode.mobile.data.capabilities.capability
import dev.icode.mobile.data.files.AssistantFileTrash
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.WorkspaceRuntimePath
import dev.icode.mobile.domain.countOf
import dev.icode.mobile.domain.files.TrashRules
import java.io.File
import java.io.IOException
import org.json.JSONObject

/**
 * Exposes iCode's shared Trash and Restore operations to the native assistant and all coding agents
 * over MCP, using the exact same [AssistantFileTrash] owner and refusals as the Files item sheet.
 */
internal fun trashCapability(trash: AssistantFileTrash): BackendCapability =
    capability(
        "file_trash", "Move files to Trash, inspect Trash, and restore deleted items",
        userOnlyBoundaries = setOf("delete_for_good", "empty_trash"),
    ) { workspace, _, _ ->
        listOf(TrashFilesTool(workspace, trash), ListTrashTool(workspace, trash), RestoreTrashTool(trash))
    }

internal class TrashFilesTool(
    private val workspace: AssistantWorkspace,
    private val trash: AssistantFileTrash,
) : AssistantTool {
    override val name = AssistantToolName.TrashFiles.id
    override val description = "Moves one or more files or folders to iCode's Trash (recoverable for ${TrashRules.KEEP_DAYS} days). " +
        "Prefer this over rm so deletions can be undone."
    override val parameters = listOf(
        AssistantParameter("path", "Single file or folder path to move to Trash", required = false),
        AssistantParameter("paths", "List of file or folder paths to move to Trash", AssistantParameterType.Items(AssistantParameterType.Text), required = false),
    )
    override val kind = AssistantToolKind.Change

    override fun summary(arguments: JSONObject): String {
        val raw = rawPaths(arguments)
        return when (raw.size) {
            0 -> "Move to Trash"
            1 -> "Move ${raw.single()} to Trash"
            else -> "Move ${countOf(raw.size, "item")} to Trash"
        }
    }

    override fun reach(arguments: JSONObject): List<File> = rawPaths(arguments).flatMap(workspace::reach)

    override suspend fun run(arguments: JSONObject): String {
        val raw = rawPaths(arguments)
        if (raw.isEmpty()) throw AssistantToolException("Provide path or paths to move to Trash")
        val resolved = raw.map { workspace.resolve(it).path }
        val trashed = try {
            trash.trashDirect(resolved)
        } catch (error: IOException) {
            throw AssistantToolException(error.message ?: "Unable to move to Trash")
        }
        return buildString {
            appendLine("Moved ${countOf(trashed.size, "item")} to Trash (kept for ${TrashRules.KEEP_DAYS} days):")
            trashed.forEach { item -> appendLine("- ${item.path} (id: ${item.id})") }
        }.trimEnd()
    }
}

internal class ListTrashTool(private val workspace: AssistantWorkspace, private val trash: AssistantFileTrash) : AssistantTool {
    override val name = AssistantToolName.ListTrash.id
    override val description = "Lists what was deleted from this workspace and is still in iCode's Trash, with restore IDs, original paths, sizes, and remaining days."
    override val parameters = listOf(
        AssistantParameter("everywhere", "Also what was deleted from other workspaces and from phone storage", AssistantParameterType.Boolean, required = false),
    )
    override val kind = AssistantToolKind.Read

    override fun summary(arguments: JSONObject): String = "List Trash"

    /** Names from elsewhere are outside this workspace, as its files are: the folder that holds every workspace stands for them. */
    override fun reach(arguments: JSONObject): List<File> = if (arguments.flag("everywhere")) workspace.reach(WorkspaceRuntimePath.ROOT) else emptyList()

    override suspend fun run(arguments: JSONObject): String {
        val all = trash.listTrash()
        if (all.isEmpty()) return "Trash is empty."
        val everywhere = workspace.workspace == null || arguments.flag("everywhere")
        val items = if (everywhere) all else all.filter { workspace.relative(File(it.from)) != null }
        if (items.isEmpty()) return "Nothing in Trash is from this workspace."
        val now = System.currentTimeMillis()
        return buildString {
            appendLine("${countOf(items.size, "item")} in Trash:")
            items.forEach { item ->
                val size = item.bytes?.let { ", ${ByteSize.format(it)}" }.orEmpty()
                val days = TrashRules.daysLeft(item, now).coerceAtLeast(1L).toInt()
                appendLine("- id=${item.id} · ${item.path}$size · ${countOf(days, "day")} left")
            }
        }.trimEnd()
    }
}

internal class RestoreTrashTool(private val trash: AssistantFileTrash) : AssistantTool {
    override val name = AssistantToolName.RestoreTrash.id
    override val description = "Restores one or more items from iCode's Trash back to their original paths using IDs from trash_files or list_trash."
    override val parameters = listOf(
        AssistantParameter("id", "Single Trash item ID to restore", required = false),
        AssistantParameter("ids", "List of Trash item IDs to restore", AssistantParameterType.Items(AssistantParameterType.Text), required = false),
    )
    override val kind = AssistantToolKind.Change

    override fun summary(arguments: JSONObject): String {
        val ids = rawIds(arguments)
        return if (ids.size <= 1) "Restore ${ids.singleOrNull()?.let(trash::inTrash)?.name ?: "from Trash"}" else "Restore ${countOf(ids.size, "item")} from Trash"
    }

    /** Bringing something back writes where it was. */
    override fun reach(arguments: JSONObject): List<File> = rawIds(arguments).mapNotNull { trash.inTrash(it)?.from?.let(::File) }

    override suspend fun run(arguments: JSONObject): String {
        val ids = rawIds(arguments)
        if (ids.isEmpty()) throw AssistantToolException("Provide id or ids from list_trash to restore")
        val restored = try {
            trash.restoreDirect(ids)
        } catch (error: IOException) {
            throw AssistantToolException(error.message ?: "Unable to restore from Trash")
        }
        return buildString {
            appendLine("Restored ${countOf(restored.size, "item")}:")
            restored.forEach { item -> appendLine("- ${item.path}") }
        }.trimEnd()
    }
}

private fun rawPaths(arguments: JSONObject): List<String> = rawList(arguments, "path", "paths")

private fun rawIds(arguments: JSONObject): List<String> = rawList(arguments, "id", "ids")

private fun rawList(arguments: JSONObject, one: String, many: String): List<String> = buildList {
    arguments.textOrNull(one)?.let(::add)
    val array = arguments.optJSONArray(many)
    if (array != null) {
        for (index in 0 until array.length()) {
            array.optString(index).trim().takeIf { it.isNotEmpty() }?.let(::add)
        }
    }
}.distinct()
