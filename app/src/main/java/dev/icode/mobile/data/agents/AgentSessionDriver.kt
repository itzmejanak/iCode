package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentRunningCommand
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantAttachmentKind
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.CodingAgentKind
import java.io.File
import java.util.Base64

/** Streaming callbacks emitted by any native coding-agent driver during a turn. */
internal interface AgentTurnListener {
    fun onReasoningDelta(full: String)
    fun onTextDelta(full: String)
    fun onStep(summary: String)
    fun onToolCall(call: AssistantCall)
    fun onToolResult(result: AssistantResult)
    fun onApprovalNeeded(action: AgentPendingAction)
    fun onRunningCommands(commands: List<AgentRunningCommand>)
    fun onComplete(finalText: String, reasoning: String)
    fun onError(message: String)
}

/**
 * First-party native protocol driver for one coding agent behind `icode-agentd`.
 *
 * Implementations speak each CLI's fastest official wire protocol (OpenCode HTTP+SSE,
 * Codex JSON-RPC app-server, Claude `stream-json`, DeepSeek Harness JSON-RPC).
 */
internal interface AgentSessionDriver {
    val kind: CodingAgentKind

    suspend fun listModels(endpoint: AgentdEndpoint, cwd: String): List<AgentModelOption>

    suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?): String

    suspend fun runTurn(
        endpoint: AgentdEndpoint,
        sessionId: String,
        cwd: String,
        prompt: String,
        modelId: String?,
        attachments: List<AssistantAttachment>,
        listener: AgentTurnListener,
    )

    suspend fun abortTurn(endpoint: AgentdEndpoint, sessionId: String)

    suspend fun listRunningCommands(endpoint: AgentdEndpoint, sessionId: String): List<AgentRunningCommand> =
        emptyList()

    suspend fun killCommand(endpoint: AgentdEndpoint, sessionId: String, commandId: String): Boolean =
        false

    suspend fun fetchToolDetail(endpoint: AgentdEndpoint, sessionId: String, callId: String): String? =
        null
}

/** Shared helper for reading image attachments as base64 without dragging Android APIs into drivers. */
internal object AgentAttachmentEncoder {
    fun readBase64Image(attachment: AssistantAttachment): String? {
        if (attachment.kind != AssistantAttachmentKind.Image) return null
        val path = attachment.file ?: return null
        val file = File(path)
        if (!file.isFile) return null
        return runCatching { Base64.getEncoder().encodeToString(file.readBytes()) }.getOrNull()
    }
}

/** Classifies an external coding agent's tool call into iCode's [AssistantCall] model. */
internal fun externalToolCall(
    id: String,
    tool: String,
    arguments: String,
    summary: String = tool,
    command: String? = null,
): AssistantCall {
    val lowered = tool.lowercase()
    val kind = when {
        command != null || lowered in COMMAND_TOOLS || "bash" in lowered || "shell" in lowered || "exec" in lowered -> AssistantToolKind.Command
        lowered in CHANGE_TOOLS || "edit" in lowered || "write" in lowered || "patch" in lowered || "delete" in lowered -> AssistantToolKind.Change
        else -> AssistantToolKind.Read
    }
    return AssistantCall(id = id, tool = tool, arguments = arguments, summary = summary, kind = kind, command = command)
}

private val COMMAND_TOOLS = setOf("bash", "shell", "commandexecution", "run_command", "exec", "terminal")
private val CHANGE_TOOLS = setOf("edit", "write", "multiedit", "apply_patch", "filechange", "create_file", "delete_file")
