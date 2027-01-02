package dev.icode.mobile.domain

/** Origin and tap behavior of a `/` slash entry shown in the composer. */
enum class AgentSlashKind { Command, Skill, App }

/** Native `/` slash command, skill, or app action available in the composer. */
data class AgentSlashCommand(
    val name: String,
    val description: String = "",
    val argumentHint: String = "",
    val kind: AgentSlashKind = AgentSlashKind.Command,
    val path: String = "",
)

/** Dynamic agent/mode reported by a coding agent (for example OpenCode primary agents or CLI permission modes). */
data class AgentModeOption(
    val id: String,
    val name: String,
    val description: String = "",
)

/** What an agent offers to choose from: its models and its modes. */
data class AgentCatalog(val models: List<AgentModelOption> = emptyList(), val modes: List<AgentModeOption> = emptyList())

/** A follow-up message queued while an external agent turn is running, persisted across restarts. */
data class AgentQueuedMessage(
    val id: String,
    val workspace: String?,
    val session: String,
    val text: String,
    val attachments: List<String> = emptyList(),
    val aloud: Boolean = false,
)

/** Active or recently ended OAuth / browser sign-in flow for an external coding agent. */
data class AgentLoginFlow(
    val agent: CodingAgentKind,
    val loginId: String = "",
    val method: String = "",
    val state: String = "pending",
    val url: String? = null,
    val userCode: String? = null,
    val error: String? = null,
    val actionUrl: String? = null,
    val integrationId: String = "",
    val instructions: String? = null,
    val mode: String = "",
    val allowPaste: Boolean = false,
)

/** Outcome of syncing iCode's configured API providers into a coding agent. */
data class AgentProviderSyncResult(
    val agent: CodingAgentKind,
    val synced: Int,
    val message: String = "",
)

/** Coding-agent intents routed through [ICodeIntent.AssistantIntent] without growing `ICodeIntent.kt`. */
sealed interface CodingAgentIntent : ICodeIntent.AssistantIntent {
    data object RefreshAgents : CodingAgentIntent
    data object RestartSupervisor : CodingAgentIntent
    data class InstallAgent(val kind: CodingAgentKind, val update: Boolean = false) : CodingAgentIntent
    data class UninstallAgent(val kind: CodingAgentKind, val purgeData: Boolean = false) : CodingAgentIntent
    data class DismissInstallJob(val kind: CodingAgentKind) : CodingAgentIntent
    data class StartAgent(val kind: CodingAgentKind) : CodingAgentIntent
    data class RestartAgent(val kind: CodingAgentKind) : CodingAgentIntent
    data class ChooseAgent(val kind: CodingAgentKind?) : CodingAgentIntent
    data class ChooseAgentAndModel(val kind: CodingAgentKind, val modelId: String) : CodingAgentIntent
    data class RefreshAgentStatus(val kind: CodingAgentKind, val probeAccount: Boolean = false) : CodingAgentIntent
    data class RefreshAgentCatalog(val kind: CodingAgentKind, val force: Boolean = false) : CodingAgentIntent
    data class ChooseAgentModel(val kind: CodingAgentKind, val modelId: String) : CodingAgentIntent
    data class ChooseAgentMode(val kind: CodingAgentKind, val mode: String) : CodingAgentIntent
    data class ChooseAgentEffort(val kind: CodingAgentKind, val effort: String) : CodingAgentIntent
    data class SteerQueuedMessage(val workspace: String?, val session: String, val queuedId: String) : CodingAgentIntent
    data class CancelQueuedMessage(val session: String, val queuedId: String) : CodingAgentIntent
    data class FetchToolDetail(val kind: CodingAgentKind, val sessionId: String, val callId: String) : CodingAgentIntent
    data class SyncIcodeProviders(val kind: CodingAgentKind? = null) : CodingAgentIntent
    data class LoadAgentProviderSync(val kind: CodingAgentKind) : CodingAgentIntent
    data class SyncAgentProvider(val kind: CodingAgentKind, val providerId: String) : CodingAgentIntent
    data class UnsyncAgentProvider(val kind: CodingAgentKind, val slug: String) : CodingAgentIntent
    data class ReconcileAgentProviders(val kind: CodingAgentKind, val includeAvailable: Boolean = false) : CodingAgentIntent
    data class SetAgentMcpEnabled(val kind: CodingAgentKind, val enabled: Boolean) : CodingAgentIntent
    data class StartAgentLogin(val kind: CodingAgentKind, val method: String = "") : CodingAgentIntent
    data class SubmitAgentLoginCode(val kind: CodingAgentKind, val loginId: String, val code: String) : CodingAgentIntent
    data class CancelAgentLogin(val kind: CodingAgentKind, val loginId: String) : CodingAgentIntent
    data object ClearAgentLoginFlow : CodingAgentIntent
    data class LogoutAgent(val kind: CodingAgentKind) : CodingAgentIntent
    data class SetDshApiKey(val envVar: String, val apiKey: String) : CodingAgentIntent
    data class LoadOpenCodeIntegrations(val kind: CodingAgentKind = CodingAgentKind.OpenCode) : CodingAgentIntent
    data class StartOpenCodeOAuth(
        val integrationId: String,
        val methodId: String,
        val answers: Map<String, String> = emptyMap(),
        val label: String = "",
        val kind: CodingAgentKind = CodingAgentKind.OpenCode,
    ) : CodingAgentIntent
    data class ConnectOpenCodeKey(
        val integrationId: String,
        val apiKey: String,
        val answers: Map<String, String> = emptyMap(),
        val label: String = "",
        val kind: CodingAgentKind = CodingAgentKind.OpenCode,
    ) : CodingAgentIntent
    data class ConnectOpenCodeExternal(
        val integrationId: String,
        val methodId: String,
        val answers: Map<String, String> = emptyMap(),
        val label: String = "",
        val kind: CodingAgentKind = CodingAgentKind.OpenCode,
    ) : CodingAgentIntent
    data class DisconnectOpenCodeCredential(
        val credentialId: String,
        val kind: CodingAgentKind = CodingAgentKind.OpenCode,
    ) : CodingAgentIntent
    data class ActivateOpenCodeCredential(
        val credentialId: String,
        val kind: CodingAgentKind = CodingAgentKind.OpenCode,
    ) : CodingAgentIntent
    data class LoadLarpCodeNetwork(val pollOnly: Boolean = false) : CodingAgentIntent
    data class UpdateLarpCodeNetwork(
        val egress: LarpCodeEgressMode? = null,
        val warpProtocol: LarpCodeWarpProtocol? = null,
        val autoRotate: Boolean? = null,
        val resumeAfterRotation: Boolean? = null,
        val egressIdentity: Boolean? = null,
    ) : CodingAgentIntent
    data class RunLarpCodeEgressAction(val action: String) : CodingAgentIntent
    data class OpenAgentWeb(val kind: CodingAgentKind) : CodingAgentIntent
    data class SyncAgentMcp(val kind: CodingAgentKind? = null) : CodingAgentIntent
    data class AnswerAgentAction(
        val action: AgentPendingAction,
        val decision: String,
        val message: String = "",
        val answer: String = "",
    ) : CodingAgentIntent
    data class KillAgentCommand(
        val kind: CodingAgentKind,
        val sessionId: String,
        val commandId: String,
    ) : CodingAgentIntent
    data class LoadCheckpoints(val workspace: String) : CodingAgentIntent
    data class RewindCheckpoint(val workspace: String, val checkpointId: String) : CodingAgentIntent
}

/** Who works, by name: an agent, or iCode's own assistant. */
val CodingAgentsState.who: String get() = activeAgent?.displayName ?: "The assistant"
