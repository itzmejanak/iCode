package dev.icode.mobile.domain

/**
 * First-party external coding agents managed by iCode's persistent `icode-agentd` supervisor.
 *
 * Each kind speaks its native protocol (never a lowest-common-denominator ACP wrapper) while
 * sharing iCode's unified Assistant feed, checkpoints, approvals, and floating/voice surfaces.
 */
enum class CodingAgentKind(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val apiPrefix: String,
    val hasSharedDaemon: Boolean = true,
) {
    OpenCode("opencode", "OpenCode", "Warm shared server · 200+ providers", "/api/opencode"),
    Codex("codex", "Codex", "OpenAI Codex app-server (static Rust)", "/api/codex"),
    Claude("claude", "Claude Code", "Anthropic CLI · stream-json & rewind", "/api/claude", hasSharedDaemon = false),
    DeepSeekHarness("dsh", "DeepSeek Harness", "DeepSeek coding harness", "/api/dsh");

    companion object {
        private val byId = entries.associateBy { it.id }

        fun of(id: String): CodingAgentKind? = byId[id.lowercase()]
    }
}

/** Progress and tail log of an install, update, or uninstall job inside `icode-agentd`. */
data class AgentInstallJob(
    val kind: String,
    val running: Boolean,
    val exitCode: Int? = null,
    val logTail: String = "",
)

/** Live installation, daemon, and authentication status of one coding agent. */
data class CodingAgentStatus(
    val kind: CodingAgentKind,
    val installed: Boolean = false,
    val running: Boolean = false,
    val starting: Boolean = false,
    val version: String? = null,
    val binary: String? = null,
    val signedIn: Boolean? = null,
    val accountLabel: String? = null,
    val error: String? = null,
    val installJob: AgentInstallJob? = null,
)

/** A model option exposed by an external coding agent. */
data class AgentModelOption(
    val id: String,
    val name: String,
    val provider: String = "",
    val variants: List<String> = emptyList(),
    val images: Boolean = true,
    val reasoning: Boolean = false,
    val contextWindow: Long? = null,
)

/** A running shell command inside an external coding agent session that the user can stop. */
data class AgentRunningCommand(
    val id: String,
    val command: String,
    val startedAt: Long = 0L,
    val canStop: Boolean = true,
)

/** An approval or question waiting across any coding agent chat, routed through `/api/attention`. */
data class AgentPendingAction(
    val id: String,
    val agent: CodingAgentKind,
    val chatId: String,
    val kind: String,
    val title: String,
    val detail: String,
    val options: List<String> = emptyList(),
)

/** Summary of a pre-turn workspace checkpoint stored by `icode-agentd`. */
data class AgentCheckpointSummary(
    val id: String,
    val createdAt: Long,
    val message: String = "",
    val fileCount: Int = 0,
)

/** State of the `icode-agentd` supervisor and all external coding agents shown in UI surfaces. */
data class CodingAgentsState(
    val hostRunning: Boolean = false,
    val hostError: String? = null,
    val checking: Boolean = false,
    val statuses: Map<CodingAgentKind, CodingAgentStatus> = emptyMap(),
    /** Null means iCode's built-in Koog assistant answers; otherwise the chosen external agent. */
    val activeAgent: CodingAgentKind? = null,
    val models: Map<CodingAgentKind, List<AgentModelOption>> = emptyMap(),
    val selectedModel: Map<CodingAgentKind, String> = emptyMap(),
    val runningCommands: List<AgentRunningCommand> = emptyList(),
    val pendingActions: List<AgentPendingAction> = emptyList(),
    val checkpoints: List<AgentCheckpointSummary> = emptyList(),
) {
    val installedCount: Int get() = statuses.values.count { it.installed }

    fun statusOf(kind: CodingAgentKind): CodingAgentStatus = statuses[kind] ?: CodingAgentStatus(kind)
}

/** Coding-agent intents routed through [ICodeIntent.AssistantIntent] without growing `ICodeIntent.kt`. */
sealed interface CodingAgentIntent : ICodeIntent.AssistantIntent {
    data object RefreshAgents : CodingAgentIntent
    data class InstallAgent(val kind: CodingAgentKind, val update: Boolean = false) : CodingAgentIntent
    data class UninstallAgent(val kind: CodingAgentKind, val purgeData: Boolean = false) : CodingAgentIntent
    data class StartAgent(val kind: CodingAgentKind) : CodingAgentIntent
    data class RestartAgent(val kind: CodingAgentKind) : CodingAgentIntent
    data class ChooseAgent(val kind: CodingAgentKind?) : CodingAgentIntent
    data class ChooseAgentModel(val kind: CodingAgentKind, val modelId: String) : CodingAgentIntent
    data class AnswerAgentAction(
        val action: AgentPendingAction,
        val decision: String,
        val message: String = "",
    ) : CodingAgentIntent
    data class KillAgentCommand(
        val kind: CodingAgentKind,
        val sessionId: String,
        val commandId: String,
    ) : CodingAgentIntent
    data class LoadCheckpoints(val workspace: String) : CodingAgentIntent
    data class RewindCheckpoint(val workspace: String, val checkpointId: String) : CodingAgentIntent
}
