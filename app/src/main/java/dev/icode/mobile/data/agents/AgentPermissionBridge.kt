package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.tools.CommandPaths
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AssistantCode
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.plainCommand
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Normalized permission request emitted by any external coding-agent harness. */
internal data class AgentPermissionRequest(
    val id: String,
    val agent: CodingAgentKind,
    val remoteSessionId: String,
    val kind: AssistantToolKind,
    val toolName: String,
    val summary: String,
    val detail: String,
    val paths: List<String> = emptyList(),
    val forceOutside: Boolean = false,
    val isIcodeMcpTool: Boolean = false,
    val always: Boolean = false,
    val code: List<AssistantCode> = emptyList(),
)

/**
 * Pure per-harness parsers that translate wire permission payloads into canonical
 * [AgentPermissionRequest]s evaluated by [AgentPermissionBroker].
 */
internal object AgentPermissionBridge {
    private val OPENCODE_READS = setOf("read", "glob", "grep", "list", "view")
    private val OPENCODE_CHANGES = setOf("edit", "write", "patch", "multiedit", "apply_patch")
    private val OPENCODE_SHELLS = setOf("shell", "bash")
    private val CLAUDE_READS = setOf("Read", "NotebookRead", "Glob", "Grep", "LS")
    private val CLAUDE_CHANGES = setOf("Edit", "MultiEdit", "Write", "NotebookEdit")
    private val DSH_READS = setOf("read", "read_image", "glob", "grep")
    private val DSH_CHANGES = setOf("write", "edit", "apply_patch", "str_replace_editor")
    private val AGY_READS = setOf("read", "view", "search", "grep", "glob")
    private val AGY_SHELLS = setOf("execute", "shell", "command")
    private val PATH_KEYS = listOf("file_path", "filePath", "filepath", "notebook_path", "path", "directory", "dir", "cwd", "workdir", "root", "AbsolutePath", "TargetFile", "DirectoryPath", "SearchPath")

    fun fromOpenCode(
        id: String,
        kind: CodingAgentKind,
        sessionId: String,
        payload: JsonObject,
        toolLookup: (String) -> AssistantTool? = { null },
    ): AgentPermissionRequest {
        val action = payload.str("action")?.trim().orEmpty().ifBlank { "permission" }
        val lower = action.lowercase()
        val meta = payload.obj("metadata")
        val resources = payload.arr("resources")?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }.orEmpty()
        val strippedResources = resources.map { it.removeSuffix("/*").removeSuffix("*") }.filter(String::isNotBlank)
        val isIcode = lower.startsWith("icode_") || lower.startsWith("mcp__icode__") || lower.startsWith("icode:") || lower.startsWith("icode.")
        val metaPaths = extractPathArgs(meta)
        return when {
            lower == "external_directory" -> {
                val targets = (strippedResources + metaPaths).distinct()
                req(id, kind, sessionId, AssistantToolKind.Read, action, "Access outside workspace", targets.joinToString("\n").ifBlank { OpenCodeWire.permissionDetail(payload) }, targets, forceOutside = true)
            }
            lower in OPENCODE_SHELLS -> {
                val cmd = meta?.str("command") ?: AgentEventParser.extractCommand(meta) ?: resources.joinToString(" && ")
                val paths = (CommandPaths.of(cmd) + listOfNotNull(meta?.str("cwd"), meta?.str("workdir"))).distinct()
                req(id, kind, sessionId, AssistantToolKind.Command, action, cmd.ifBlank { "Run command" }, cmd.ifBlank { OpenCodeWire.permissionDetail(payload) }, paths, isIcode = isIcode)
            }
            lower in OPENCODE_CHANGES -> {
                val targets = (strippedResources + metaPaths).distinct()
                req(id, kind, sessionId, AssistantToolKind.Change, action, AgentEventParser.humanToolStep(action, meta, toolLookup), targets.joinToString("\n").ifBlank { OpenCodeWire.permissionDetail(payload) }, targets, isIcode = isIcode)
            }
            lower in OPENCODE_READS -> {
                val targets = (strippedResources + metaPaths).distinct()
                req(id, kind, sessionId, AssistantToolKind.Read, action, AgentEventParser.humanToolStep(action, meta, toolLookup), targets.joinToString("\n").ifBlank { OpenCodeWire.permissionDetail(payload) }, targets, isIcode = isIcode)
            }
            else -> req(id, kind, sessionId, AssistantToolKind.Change, action, AgentEventParser.humanToolStep(action, meta, toolLookup), OpenCodeWire.permissionDetail(payload).ifBlank { action }, strippedResources.ifEmpty { metaPaths }, isIcode = isIcode)
        }
    }

    fun fromClaude(id: String, sessionId: String, toolName: String, input: JsonObject?, toolLookup: (String) -> AssistantTool? = { null }): AgentPermissionRequest {
        val isIcode = toolName.startsWith("mcp__icode__")
        return when {
            toolName == "Bash" -> {
                val cmd = input?.str("command") ?: AgentEventParser.extractCommand(input).orEmpty()
                req(id, CodingAgentKind.Claude, sessionId, AssistantToolKind.Command, toolName, cmd.ifBlank { "Run command" }, cmd.ifBlank { input?.toString().orEmpty() }, CommandPaths.of(cmd), isIcode = isIcode)
            }
            toolName in CLAUDE_CHANGES || toolName in CLAUDE_READS -> {
                val k = if (toolName in CLAUDE_CHANGES) AssistantToolKind.Change else AssistantToolKind.Read
                val target = listOfNotNull(input?.str("file_path") ?: input?.str("notebook_path") ?: input?.str("path"))
                req(id, CodingAgentKind.Claude, sessionId, k, toolName, AgentEventParser.humanToolStep(toolName, input, toolLookup), target.firstOrNull().orEmpty().ifBlank { input?.toString().orEmpty() }, target, isIcode = isIcode)
            }
            else -> req(id, CodingAgentKind.Claude, sessionId, AssistantToolKind.Change, toolName, AgentEventParser.humanToolStep(toolName, input, toolLookup), input?.toString().orEmpty(), isIcode = isIcode)
        }
    }

    fun fromDsh(id: String, sessionId: String, params: JsonObject?, toolLookup: (String) -> AssistantTool? = { null }): AgentPermissionRequest {
        val toolName = params?.str("toolName")?.takeIf { it.isNotBlank() } ?: params?.str("title")?.takeIf { it.isNotBlank() } ?: "tool"
        val input = params?.obj("input") ?: params?.obj("arguments")
            ?: params?.str("input")?.let { runCatching { AgentdJson.parseObject(it) }.getOrNull() }
            ?: params?.str("arguments")?.let { runCatching { AgentdJson.parseObject(it) }.getOrNull() }
        val isIcode = toolName.startsWith("mcp__icode__")
        return when {
            toolName == "bash" -> {
                val cmd = input?.str("command") ?: params?.str("command").orEmpty()
                val paths = (CommandPaths.of(cmd) + listOfNotNull(input?.str("cwd"))).distinct()
                req(id, CodingAgentKind.DeepSeekHarness, sessionId, AssistantToolKind.Command, toolName, cmd.ifBlank { "Run command" }, cmd.ifBlank { params?.str("detail").orEmpty() }, paths, isIcode = isIcode)
            }
            toolName in DSH_CHANGES -> {
                val paths = listOfNotNull(input?.str("file_path") ?: input?.str("path"))
                req(id, CodingAgentKind.DeepSeekHarness, sessionId, AssistantToolKind.Change, toolName, AgentEventParser.humanToolStep(toolName, input, toolLookup), paths.firstOrNull().orEmpty().ifBlank { input?.toString().orEmpty() }, paths, isIcode = isIcode)
            }
            toolName in DSH_READS -> {
                val paths = extractPathArgs(input)
                req(id, CodingAgentKind.DeepSeekHarness, sessionId, AssistantToolKind.Read, toolName, AgentEventParser.humanToolStep(toolName, input, toolLookup), paths.firstOrNull().orEmpty().ifBlank { input?.toString().orEmpty() }, paths, isIcode = isIcode)
            }
            else -> req(id, CodingAgentKind.DeepSeekHarness, sessionId, AssistantToolKind.Change, toolName, AgentEventParser.humanToolStep(toolName, input, toolLookup), params?.str("reason")?.ifBlank { null } ?: input?.toString().orEmpty(), isIcode = isIcode)
        }
    }

    fun fromCodex(method: String, id: String, sessionId: String, params: JsonObject, toolLookup: (String) -> AssistantTool? = { null }): AgentPermissionRequest = when (method) {
        "item/commandExecution/requestApproval", "execCommandApproval" -> {
            val cmd = extractCodexCommand(params["command"])
            req(id, CodingAgentKind.Codex, sessionId, AssistantToolKind.Command, "commandExecution", cmd.ifBlank { "Run command" }, cmd.ifBlank { params.str("reason").orEmpty() }, (CommandPaths.of(cmd) + listOfNotNull(params.str("cwd"))).distinct())
        }
        "item/fileChange/requestApproval", "applyPatchApproval" -> {
            val paths = (params.obj("fileChanges")?.keys.orEmpty() + params.arr("changes")?.mapNotNull { it.asObj()?.str("path") }.orEmpty() + listOfNotNull(params.str("path"))).filter(String::isNotBlank).distinct()
            req(id, CodingAgentKind.Codex, sessionId, AssistantToolKind.Change, "fileChange", AgentEventParser.humanToolStep("fileChange", params, toolLookup), paths.joinToString("\n").ifBlank { params.str("reason").orEmpty() }, paths)
        }
        "mcpServer/elicitation/request" -> {
            val server = params.str("serverName")?.takeIf(String::isNotBlank)
            req(id, CodingAgentKind.Codex, sessionId, AssistantToolKind.Change, server?.let { "mcp__${it}__tool" } ?: "mcp", server?.let { "Allow $it tool" } ?: "Allow MCP tool", params.str("message").orEmpty().ifBlank { server.orEmpty() }, isIcode = server.equals("icode", ignoreCase = true))
        }
        else -> {
            val fsObj = params.obj("permissions")?.obj("fileSystem")
            val paths = (fsObj?.arr("read")?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty() + fsObj?.arr("write")?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty() + listOfNotNull(params.str("path"))).filter(String::isNotBlank).distinct()
            req(id, CodingAgentKind.Codex, sessionId, AssistantToolKind.Change, method, params.str("reason")?.ifBlank { null } ?: "Approval needed", params.str("message") ?: params.str("reason") ?: paths.joinToString("\n"), paths)
        }
    }

    fun fromAgy(key: String, sessionId: String, params: JsonObject, toolLookup: (String) -> AssistantTool? = { null }): AgentPermissionRequest {
        val toolCall = params.obj("toolCall")
        val rawKind = toolCall?.str("kind")?.lowercase().orEmpty()
        val rawInput = toolCall?.obj("rawInput")
        val toolName = toolCall?.obj("_meta")?.obj("antigravity")?.str("toolName")?.takeIf(String::isNotBlank) ?: toolCall?.str("title")?.takeIf(String::isNotBlank) ?: rawKind.ifBlank { "tool" }
        val isIcode = toolName.startsWith("icode_") || toolName.startsWith("mcp__icode__") || toolName.contains("icode:")
        val argPaths = extractPathArgs(rawInput)
        return when {
            rawKind in AGY_SHELLS -> {
                val cmd = AgentEventParser.extractCommand(rawInput) ?: toolCall?.str("title").orEmpty()
                req(key, CodingAgentKind.Antigravity, sessionId, AssistantToolKind.Command, toolName, cmd.ifBlank { "Run command" }, cmd.ifBlank { rawInput?.toString().orEmpty() }, (CommandPaths.of(cmd) + argPaths).distinct(), isIcode = isIcode)
            }
            rawKind in AGY_READS -> req(key, CodingAgentKind.Antigravity, sessionId, AssistantToolKind.Read, toolName, AgentEventParser.humanToolStep(toolName, rawInput, toolLookup), argPaths.firstOrNull().orEmpty().ifBlank { rawInput?.toString().orEmpty() }, argPaths, isIcode = isIcode)
            else -> req(key, CodingAgentKind.Antigravity, sessionId, AssistantToolKind.Change, toolName, AgentEventParser.humanToolStep(toolName, rawInput, toolLookup), argPaths.firstOrNull().orEmpty().ifBlank { rawInput?.toString().orEmpty() }, argPaths, isIcode = isIcode)
        }
    }

    private fun req(
        id: String,
        agent: CodingAgentKind,
        sessionId: String,
        kind: AssistantToolKind,
        toolName: String,
        summary: String,
        detail: String,
        paths: List<String> = emptyList(),
        forceOutside: Boolean = false,
        isIcode: Boolean = false,
    ) = AgentPermissionRequest(id, agent, sessionId, kind, toolName, summary, detail, paths, forceOutside, isIcode)

    fun toPendingAction(req: AgentPermissionRequest): AgentPendingAction = AgentPendingAction(
        id = req.id,
        agent = req.agent,
        chatId = req.remoteSessionId,
        kind = "approval",
        title = req.summary.ifBlank { "Approval needed" },
        detail = req.detail,
    )

    private fun extractCodexCommand(el: JsonElement?): String = when (el) {
        is JsonPrimitive -> plainCommand(el.content)
        is kotlinx.serialization.json.JsonArray -> {
            val words = el.mapNotNull { (it as? JsonPrimitive)?.content }
            if (words.size == 3 && (words[1] == "-lc" || words[1] == "-c")) words[2] else words.joinToString(" ")
        }
        else -> ""
    }

    private fun extractPathArgs(obj: JsonObject?): List<String> {
        if (obj == null) return emptyList()
        return buildList {
            PATH_KEYS.forEach { k -> obj.str(k)?.takeIf(String::isNotBlank)?.let(::add) }
            obj.arr("paths")?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }?.let(::addAll)
        }.distinct()
    }
}
