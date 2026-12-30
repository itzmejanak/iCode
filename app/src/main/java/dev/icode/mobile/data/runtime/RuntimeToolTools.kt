package dev.icode.mobile.data.runtime

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.capabilities.BackendCapability
import dev.icode.mobile.data.capabilities.SetupCall
import dev.icode.mobile.data.capabilities.capability
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.RuntimeTools
import org.json.JSONArray
import org.json.JSONObject

// The agent's equal hold on curated runtime tools (Issue #62): lists and installs/removes
// iCode's curated runtime tools through RuntimeToolsCoordinator and the single dpkg lock.
// Tools that carry a third-party licence remain gated on user licence acceptance in UI.

/** Shared backend capability for Linux runtime tools (Python, Node.js, uv, Git, SDKs, etc.). */
internal fun runtimeToolsCapability(coordinator: RuntimeToolsCoordinator): BackendCapability = capability(
    id = "runtime_tools",
    label = "Linux runtime tools",
    userOnlyBoundaries = setOf("accept_tool_licence"),
) { _, _, _ -> runtimeToolsTools(coordinator) }

internal fun runtimeToolsTools(coordinator: RuntimeToolsCoordinator): List<AssistantTool> = listOf(
    ListRuntimeToolsTool(coordinator),
    ManageRuntimeToolsTool(coordinator),
)

internal class ListRuntimeToolsTool(private val coordinator: RuntimeToolsCoordinator) : AssistantTool {
    override val name = AssistantToolName.ListRuntimeTools.id
    override val description = "Lists iCode's curated Linux runtime tools (Settings › Runtime Environment › Runtime Tools): " +
        "each tool's id, name, installed state, purpose, dependencies, measured download size, and whether installing it " +
        "requires accepting a licence in UI. ${SetupCall.RuntimeChange} installs or removes them cleanly through " +
        "iCode's package installer instead of manual package commands."
    override val parameters = emptyList<AssistantParameter>()
    override val kind = AssistantToolKind.Read

    override fun summary(arguments: JSONObject): String = "List the runtime tools"

    override suspend fun run(arguments: JSONObject): String {
        val state = coordinator.status()
        val active = state.work?.takeIf { it.failure == null }?.let { work ->
            "Active operation: ${work.action.name} (${work.tools.joinToString { it.name }})\n\n"
        }.orEmpty()
        val rows = RuntimeTools.all.joinToString("\n") { tool ->
            val installed = if (state.installed == null) "unknown" else if (state.isInstalled(tool)) "installed" else "not installed"
            val details = listOfNotNull(
                tool.summary,
                tool.usedBy?.let { "used by: $it" },
                tool.requires.takeIf { it.isNotEmpty() }?.let { "requires: ${it.joinToString()}" },
                state.downloads[tool.id]?.archives?.values?.sum()?.let { "download: ${ByteSize.format(it)}" },
                tool.licence?.let { "licence required in UI" },
            )
            "- ${tool.id} · ${tool.name} · $installed (${details.joinToString(" · ")})"
        }
        return "$active$rows"
    }
}

internal class ManageRuntimeToolsTool(private val coordinator: RuntimeToolsCoordinator) : AssistantTool {
    override val name = AssistantToolName.ManageRuntimeTools.id
    override val description = "Installs or removes iCode's curated Linux runtime tools (by id from ${SetupCall.RuntimeList}) " +
        "through iCode's single RuntimePackageInstaller lock (including pinned Node.js and uv setups). The user is asked " +
        "first, every time. Tools with third-party licences (Android SDK, CMake, NDK) must have their licence accepted " +
        "in Settings › Runtime Environment › Runtime Tools before installing."
    override val parameters = listOf(
        AssistantParameter("install", "Runtime tool IDs to install (e.g. [\"nodejs\", \"python\"])", AssistantParameterType.Items(AssistantParameterType.Text), required = false),
        AssistantParameter("remove", "Runtime tool IDs to remove", AssistantParameterType.Items(AssistantParameterType.Text), required = false),
    )
    override val kind = AssistantToolKind.Change
    override val asksAlways = true

    override fun summary(arguments: JSONObject): String {
        val install = ids(arguments, "install")
        val remove = ids(arguments, "remove")
        return listOfNotNull(
            install.takeIf { it.isNotEmpty() }?.let { "Install ${names(it)}" },
            remove.takeIf { it.isNotEmpty() }?.let { "Remove ${names(it)}" },
        ).joinToString(" and ").ifEmpty { "Update runtime tools" }
    }

    override fun detail(arguments: JSONObject): String {
        val install = ids(arguments, "install")
        val remove = ids(arguments, "remove")
        return listOfNotNull(
            "Runtime tools",
            install.takeIf { it.isNotEmpty() }?.let { "install: ${names(it)}" },
            remove.takeIf { it.isNotEmpty() }?.let { "remove: ${names(it)}" },
        ).joinToString("\n")
    }

    override suspend fun run(arguments: JSONObject): String {
        val install = ids(arguments, "install")
        val remove = ids(arguments, "remove")
        if (install.isEmpty() && remove.isEmpty()) {
            throw AssistantToolException("Give install and/or remove tool IDs (${SetupCall.RuntimeList} lists them)")
        }
        return coordinator.applyTools(install, remove).getOrElse {
            throw AssistantToolException(it.message ?: "Could not update runtime tools")
        }
    }

    private fun ids(arguments: JSONObject, field: String): List<String> =
        (arguments.opt(field) as? JSONArray)?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf(String::isNotEmpty) }
        }.orEmpty()

    private fun names(ids: List<String>): String = ids.joinToString { RuntimeTools.byId(it)?.name ?: it }
}
