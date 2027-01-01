package dev.icode.mobile.domain

/** One sign-in action button exposed by an external coding agent. */
data class AgentAuthOption(
    val method: String,
    val label: String,
    val openSheetOnly: Boolean = false,
)

/** How a coding agent renders its sign-in surface inside the Agent Hub sheet. */
enum class AgentAuthStyle {
    OAuthBrowserOrCode,
    OAuthBrowserOrDevice,
    MultiIntegration,
    ApiKey,
}

/** How completely iCode's shared permission policy intercepts this coding agent's actions. */
enum class AgentPermissionEnforcement {
    Enforced,

    /** Its changes and iCode's tools follow the policy; it may read outside the workspace, as with ls or cat, without asking. */
    BestEffortMutations,
}

/** Declarative capability metadata owned by each [CodingAgentKind] so UI and coordinators scale O(1). */
data class AgentCapabilities(
    val authStyle: AgentAuthStyle,
    val authOptions: List<AgentAuthOption> = emptyList(),
    val supportsLogout: Boolean = false,
    val supportsWebUi: Boolean = false,
    val supportsProviderSync: Boolean = true,
    val probeAccountOnOpen: Boolean = false,
    val hasFreeTierWithoutAuth: Boolean = false,
    val isOpenCodeProtocol: Boolean = false,
    /** The words accented in the subtitle, as "Free to start". */
    val capTag: String? = null,
    val supportsNetworkSettings: Boolean = false,
    val supportsToolDetail: Boolean = false,
    val supportsCompaction: Boolean = true,
    val startTimeoutMs: Long = 60_000L, // the service itself gives an agent 45 s to start
    val permissionEnforcement: AgentPermissionEnforcement = AgentPermissionEnforcement.Enforced,
)

/**
 * First-party external coding agents managed by iCode's background agent service.
 *
 * Each kind speaks its native protocol (never a lowest-common-denominator ACP wrapper) while
 * sharing iCode's unified Assistant feed, checkpoints, approvals, and floating/voice surfaces.
 */
enum class CodingAgentKind(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val apiPrefix: String,
    val capabilities: AgentCapabilities,
    val hasSharedDaemon: Boolean = true,
) {
    OpenCode(
        id = "opencode",
        displayName = "OpenCode",
        subtitle = "200+ providers · Ready for fast multi-turn edits",
        apiPrefix = "/api/opencode",
        capabilities = AgentCapabilities(
            authStyle = AgentAuthStyle.MultiIntegration,
            authOptions = listOf(AgentAuthOption("opencode", "Connect Account", openSheetOnly = true)),
            supportsLogout = false,
            supportsWebUi = true,
            supportsProviderSync = true,
            probeAccountOnOpen = true,
            hasFreeTierWithoutAuth = true,
            isOpenCodeProtocol = true,
            supportsToolDetail = true,
        ),
    ),
    LarpCode(
        id = "larpcode",
        displayName = "LarpCode",
        subtitle = "OpenCode fork · Free to start",
        apiPrefix = "/api/larpcode",
        capabilities = AgentCapabilities(
            authStyle = AgentAuthStyle.MultiIntegration,
            authOptions = listOf(AgentAuthOption("opencode", "Connect Account", openSheetOnly = true)),
            supportsLogout = false,
            supportsWebUi = true,
            supportsProviderSync = true,
            probeAccountOnOpen = true,
            hasFreeTierWithoutAuth = true,
            isOpenCodeProtocol = true,
            capTag = "Free to start",
            supportsNetworkSettings = true,
            supportsToolDetail = true,
        ),
    ),
    Codex(
        id = "codex",
        displayName = "Codex",
        subtitle = "OpenAI Codex coding agent",
        apiPrefix = "/api/codex",
        capabilities = AgentCapabilities(
            authStyle = AgentAuthStyle.OAuthBrowserOrDevice,
            authOptions = listOf(
                AgentAuthOption("chatgpt", "Sign in with ChatGPT (Browser)"),
                AgentAuthOption("chatgptDeviceCode", "Device Code"),
            ),
            supportsLogout = true,
            supportsWebUi = false,
            supportsProviderSync = true,
            probeAccountOnOpen = true,
            permissionEnforcement = AgentPermissionEnforcement.BestEffortMutations,
        ),
    ),
    Claude(
        id = "claude",
        displayName = "Claude Code",
        subtitle = "Anthropic CLI with rewind",
        apiPrefix = "/api/claude",
        capabilities = AgentCapabilities(
            authStyle = AgentAuthStyle.OAuthBrowserOrCode,
            authOptions = listOf(
                AgentAuthOption("claudeai", "Sign in with Claude"),
                AgentAuthOption("console", "Console"),
            ),
            supportsLogout = true,
            supportsWebUi = false,
            supportsProviderSync = true,
            probeAccountOnOpen = false,
            supportsToolDetail = true,
        ),
        hasSharedDaemon = false,
    ),
    DeepSeekHarness(
        id = "dsh",
        displayName = "DeepSeek Harness",
        subtitle = "DeepSeek coding agent",
        apiPrefix = "/api/dsh",
        capabilities = AgentCapabilities(
            authStyle = AgentAuthStyle.ApiKey,
            authOptions = listOf(AgentAuthOption("api_key", "Add API Key", openSheetOnly = true)),
            supportsLogout = false,
            supportsWebUi = false,
            supportsProviderSync = true,
            probeAccountOnOpen = false,
            startTimeoutMs = 180_000L,
        ),
    ),
    Antigravity(
        id = "agy",
        displayName = "Antigravity",
        subtitle = "Google agentic CLI · Gemini & Claude models",
        apiPrefix = "/api/agy",
        capabilities = AgentCapabilities(
            authStyle = AgentAuthStyle.OAuthBrowserOrCode,
            authOptions = listOf(AgentAuthOption("google", "Sign in with Google")),
            supportsLogout = true,
            supportsWebUi = true,
            supportsProviderSync = true,
            probeAccountOnOpen = false,
            supportsCompaction = false,
            permissionEnforcement = AgentPermissionEnforcement.BestEffortMutations,
        ),
    );

    /** What iCode's access choices do not stop it from doing, said once under them; null when they hold for all it does. */
    val accessNote: String?
        get() = "$displayName may read files outside unasked.".takeIf { capabilities.permissionEnforcement == AgentPermissionEnforcement.BestEffortMutations }

    companion object {
        private val byId = entries.associateBy { it.id }

        fun of(id: String): CodingAgentKind? = byId[id.lowercase()]
    }
}

/** Progress and output lines of an install, update, or uninstall job for one coding agent. */
data class AgentInstallJob(
    val kind: String,
    val running: Boolean,
    val exitCode: Int? = null,
    val logLines: List<String> = emptyList(),
    val phase: String = "",
    val fraction: Float? = null,
) {
    val logTail: String get() = logLines.joinToString("\n")
}

/** Live installation, running, authentication, and bridge status of one coding agent. */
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
    val mcpConnected: Boolean = false,
    val mcpEnabled: Boolean = true,
    val providerCount: Int = 0,
    val updateAvailable: Boolean = false,
) {
    /** Formatted version with a single leading `v` and without trailing parenthetical CLI labels. */
    val versionLabel: String?
        get() = version?.substringBefore(" (")?.trim()?.takeIf { it.isNotEmpty() }?.let { if (it.startsWith("v", ignoreCase = true)) it else "v$it" }
}

/** A model option exposed by an external coding agent. */
data class AgentModelOption(
    val id: String,
    val name: String,
    val provider: String = "",
    val variants: List<String> = emptyList(),
    val images: Boolean = true,
    val reasoning: Boolean = false,
    val contextWindow: Long? = null,
    val maxOutput: Long? = null,
    val inputLimit: Long? = null,
    val isDefault: Boolean = false,
)

/** A running shell command inside an external coding agent session that the user can stop. */
data class AgentRunningCommand(
    val id: String,
    val command: String,
    val startedAt: Long = 0L,
    val canStop: Boolean = true,
)

/** An approval or question waiting across any coding agent chat. */
data class AgentPendingAction(
    val id: String,
    val agent: CodingAgentKind,
    val chatId: String,
    val kind: String,
    val title: String,
    val detail: String,
    val options: List<String> = emptyList(),
    val localSessionId: String? = null, val workspace: String? = null,
)

/** Summary of an automatic pre-turn workspace checkpoint. */
data class AgentCheckpointSummary(
    val id: String,
    val createdAt: Long,
    val message: String = "",
    val fileCount: Int = 0,
)

/** State of the coding agents and their active selections shown in UI surfaces. */
data class CodingAgentsState(
    val hostRunning: Boolean = false,
    val hostError: String? = null,
    val checking: Boolean = false,
    /** The agents were asked whether they are installed: until then [statuses] says none is. */
    val checked: Boolean = false,
    val statuses: Map<CodingAgentKind, CodingAgentStatus> = emptyMap(),
    /** Null means iCode's built-in assistant answers; otherwise the chosen external agent. */
    val activeAgent: CodingAgentKind? = null,
    val models: Map<CodingAgentKind, List<AgentModelOption>> = emptyMap(),
    val modes: Map<CodingAgentKind, List<AgentModeOption>> = emptyMap(),
    /** What each agent offered before iCode's last start: shown until it has answered in this one. */
    val known: Map<CodingAgentKind, AgentCatalog> = emptyMap(),
    val loadingCatalog: Set<CodingAgentKind> = emptySet(),
    val selectedModel: Map<CodingAgentKind, String> = emptyMap(),
    val selectedMode: Map<CodingAgentKind, String> = emptyMap(),
    val selectedEffort: Map<CodingAgentKind, String> = emptyMap(),
    val slashCommands: Map<CodingAgentKind, List<AgentSlashCommand>> = emptyMap(),
    val slashCommandsWorkspace: Map<CodingAgentKind, String> = emptyMap(),
    val queued: Map<String, List<AgentQueuedMessage>> = emptyMap(),
    val runningCommands: List<AgentRunningCommand> = emptyList(),
    val pendingActions: List<AgentPendingAction> = emptyList(),
    val checkpoints: List<AgentCheckpointSummary> = emptyList(),
    val loginFlow: AgentLoginFlow? = null,
    val toolDetails: Map<String, String> = emptyMap(),
    val mcpBridgeActive: Boolean = false,
    val lastProviderSync: AgentProviderSyncResult? = null,
    val providerSync: Map<CodingAgentKind, AgentProviderSyncSnapshot> = emptyMap(),
    val integrationCredentials: Map<CodingAgentKind, List<OpenCodeCredential>> = emptyMap(),
    val integrations: Map<CodingAgentKind, List<OpenCodeIntegration>> = emptyMap(),
    val loadingIntegrations: Set<CodingAgentKind> = emptySet(),
    val larpCodeNetwork: LarpCodeNetworkState = LarpCodeNetworkState(),
    val sessionUsage: Map<String, ContextUsageSnapshot> = emptyMap(),
) {
    val installedCount: Int get() = statuses.values.count { it.installed }

    /** [kind]'s model [id], the chosen one unless said; null while no list of it is known. */
    fun modelOf(kind: CodingAgentKind, id: String? = selectedModel[kind]): AgentModelOption? = (models[kind]?.ifEmpty { null } ?: known[kind]?.models)?.firstOrNull { it.id == id }
    fun modesOf(kind: CodingAgentKind): List<AgentModeOption> = modes[kind]?.ifEmpty { null } ?: known[kind]?.modes.orEmpty()
    /** What [kind]'s own mode, chosen now, means in iCode's. */
    fun modeOf(kind: CodingAgentKind): AssistantMode = if (isAgentPlan(selectedMode[kind])) AssistantMode.Plan else AssistantMode.Code
    fun statusOf(kind: CodingAgentKind): CodingAgentStatus = statuses[kind] ?: CodingAgentStatus(kind)
    fun credentialsOf(kind: CodingAgentKind): List<OpenCodeCredential> = integrationCredentials[kind].orEmpty()
    fun integrationsOf(kind: CodingAgentKind): List<OpenCodeIntegration> = integrations[kind].orEmpty()
    fun isLoadingIntegrations(kind: CodingAgentKind): Boolean = kind in loadingIntegrations
}

/** Every agent calls its planning mode, and its command for it, so. */
fun isAgentPlan(name: String?): Boolean = name.equals("plan", ignoreCase = true)
