package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.domain.AgentModeOption
import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentRunningCommand
import dev.icode.mobile.domain.AgentSlashCommand
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantAttachmentKind
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantRetryPolicy
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ContextUsageSnapshot
import java.io.File
import java.util.Base64

/** Parameters for one native coding-agent turn. */
internal data class TurnRequest(
    val sessionId: String,
    val cwd: String,
    val prompt: String,
    val modelId: String? = null,
    val mode: String? = null,
    val effort: String? = null,
    val lastSeq: Long = 0L,
    val attachments: List<AssistantAttachment> = emptyList(),
    val textAttachments: List<AssistantAttachment> = emptyList(),
    val slashCommand: AgentSlashCommand? = null,
    val slashArgs: String = "",
    val permission: AssistantPermission = AssistantPermission.AskFirst,
    val workspaceGuestPath: String? = null,
    val onSeq: (Long) -> Unit = {},
    val toolLookup: (String) -> AssistantTool? = { null },
    /** An answer in text alone ([AgentSingleAnswer]). */
    val noTools: Boolean = false,
)

/** Streaming callbacks emitted by any native coding-agent driver during a turn. */
internal interface AgentTurnListener {
    fun onReasoningDelta(full: String)
    fun onTextDelta(full: String)
    fun onStep(summary: String)
    /** It waits to try again, as [step] says by the seconds left: for [millis], where the agent tells, else until the next thing comes. */
    fun onWaiting(millis: Long? = null, step: (seconds: Long) -> String) = onStep(step(AssistantRetryPolicy.seconds(millis ?: 0)))
    fun onToolCall(call: AssistantCall)
    fun onToolResult(result: AssistantResult)
    fun onApprovalNeeded(action: AgentPendingAction)
    fun onPermissionRequest(request: AgentPermissionRequest) = onApprovalNeeded(AgentPermissionBridge.toPendingAction(request))
    fun onQuestionNeeded(request: AgentQuestionRequest) = onApprovalNeeded(request.action)
    fun onApprovalResolved(actionId: String) = Unit
    fun onUsage(contextTokens: Long) = Unit
    fun onUsage(usage: ContextUsageSnapshot) { usage.contextTokens?.let(::onUsage) }
    fun onCompacted() = Unit
    fun onSlashCommandsUpdated(commands: List<AgentSlashCommand>) = Unit
    fun onRunningCommands(commands: List<AgentRunningCommand>)
    /** Cut off on the agent's own side: what it wrote stays, and it has not finished. */
    fun onStopped() = Unit
    fun onComplete(finalText: String, reasoning: String)
    fun onError(message: String)
}

/** The agent told of a new try in facts: said in the words iCode uses for its own. */
internal fun AgentTurnListener.retries(status: Int?, code: String?, attempt: Int?, of: Int?, millis: Long?) =
    onWaiting(millis) { AssistantRetryPolicy.stepText(AssistantRetryPolicy.kindOf(status, code), attempt ?: 1, it, cap = of) }

/**
 * First-party native protocol driver for one coding agent behind `icode-agentd`.
 *
 * Implementations speak each CLI's fastest official wire protocol (OpenCode HTTP+SSE,
 * Codex JSON-RPC app-server, Claude `stream-json`, DeepSeek Harness JSON-RPC).
 */
internal interface AgentSessionDriver {
    val kind: CodingAgentKind

    suspend fun listModels(endpoint: AgentdEndpoint, cwd: String): List<AgentModelOption>

    suspend fun listSlashCommands(endpoint: AgentdEndpoint, cwd: String, forceRefresh: Boolean = false): List<AgentSlashCommand> =
        emptyList()

    suspend fun listModes(endpoint: AgentdEndpoint, cwd: String): List<AgentModeOption> =
        emptyList()

    /** [existingId] while the agent still has that session, else a new one; [AgentHandover] tells by it what the agent has seen. */
    suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?): String

    suspend fun runTurn(endpoint: AgentdEndpoint, request: TurnRequest, listener: AgentTurnListener)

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
