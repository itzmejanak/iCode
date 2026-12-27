package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentSlashCommand
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentsState
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * Concurrently loads dynamic models, modes/agents, and slash commands/skills for a coding agent,
 * manages smart defaults, and tracks workspace `cwd` so slash commands stay in sync.
 */
internal class AgentCatalogLoader(
    private val drivers: Map<CodingAgentKind, AgentSessionDriver>,
    private val ledger: AgentSessionLedger,
    private val currentState: () -> CodingAgentsState,
    private val update: ((CodingAgentsState) -> CodingAgentsState) -> Unit,
) {
    private val lastLoadedCwd = ConcurrentHashMap<CodingAgentKind, String>()
    private val slashCache = ConcurrentHashMap<Pair<CodingAgentKind, String>, List<AgentSlashCommand>>()

    fun needsWorkspaceReload(kind: CodingAgentKind, cwd: String, workspaceKey: String = cwd): Boolean {
        val state = currentState()
        return lastLoadedCwd[kind] != cwd ||
            state.models[kind].isNullOrEmpty() ||
            state.modes[kind].isNullOrEmpty() ||
            state.slashCommandsWorkspace[kind] != workspaceKey
    }

    /** Applies cached commands for [cwd] immediately, or clears stale previous-workspace commands while reloading. */
    fun onWorkspaceChanged(kind: CodingAgentKind, cwd: String, workspaceKey: String) {
        val cached = slashCache[kind to cwd]
        if (cached != null) {
            update {
                it.copy(
                    slashCommands = it.slashCommands + (kind to cached),
                    slashCommandsWorkspace = it.slashCommandsWorkspace + (kind to workspaceKey),
                )
            }
        } else if (currentState().slashCommandsWorkspace[kind] != workspaceKey) {
            update {
                it.copy(
                    slashCommands = it.slashCommands - kind,
                    slashCommandsWorkspace = it.slashCommandsWorkspace - kind,
                )
            }
        }
    }

    /** Updates the per-(agent, cwd) cache and pushes live commands straight to state when [workspaceKey] is active. */
    fun updateSlashCommands(
        kind: CodingAgentKind,
        cwd: String,
        workspaceKey: String,
        commands: List<AgentSlashCommand>,
        activeWorkspaceKey: () -> String,
    ) {
        slashCache[kind to cwd] = commands
        if (workspaceKey == activeWorkspaceKey()) {
            update {
                it.copy(
                    slashCommands = it.slashCommands + (kind to commands),
                    slashCommandsWorkspace = it.slashCommandsWorkspace + (kind to workspaceKey),
                )
            }
        }
    }

    /** Saves the chosen model and clears any stored reasoning effort that the new model does not support. */
    fun chooseModel(kind: CodingAgentKind, modelId: String) {
        ledger.setModel(kind, modelId)
        val cur = currentState()
        val model = cur.models[kind]?.firstOrNull { it.id == modelId }
        val effort = cur.selectedEffort[kind]
        val clearEffort = !effort.isNullOrBlank() && model != null && model.variants.none { it.equals(effort, ignoreCase = true) }
        if (clearEffort) ledger.setEffort(kind, "")
        update {
            it.copy(
                selectedModel = it.selectedModel + (kind to modelId),
                selectedEffort = if (clearEffort) it.selectedEffort + (kind to "") else it.selectedEffort,
            )
        }
    }

    /** Atomically selects an agent and its model, clearing any incompatible effort in one update. */
    fun chooseAgentAndModel(kind: CodingAgentKind, modelId: String) {
        ledger.setActiveAgent(kind)
        ledger.setModel(kind, modelId)
        val cur = currentState()
        val model = cur.models[kind]?.firstOrNull { it.id == modelId }
        val effort = cur.selectedEffort[kind]
        val clearEffort = !effort.isNullOrBlank() && model != null && model.variants.none { it.equals(effort, ignoreCase = true) }
        if (clearEffort) ledger.setEffort(kind, "")
        update {
            it.copy(
                activeAgent = kind,
                selectedModel = it.selectedModel + (kind to modelId),
                selectedEffort = if (clearEffort) it.selectedEffort + (kind to "") else it.selectedEffort,
            )
        }
    }

    /** Safely loads [kind]'s catalog when [ensureReady] returns a live endpoint and it is installed. */
    suspend fun ensureLoaded(
        kind: CodingAgentKind,
        cwd: String,
        force: Boolean,
        ensureReady: suspend () -> AgentdEndpoint,
        refreshStatus: suspend (AgentdEndpoint, CodingAgentKind) -> Unit,
        onAfterLoad: (suspend (AgentdEndpoint, CodingAgentKind) -> Unit)? = null,
        workspaceKey: String = cwd,
    ) {
        runCatching {
            val ep = ensureReady()
            if (!currentState().statusOf(kind).installed) refreshStatus(ep, kind)
            if (currentState().statusOf(kind).installed) load(ep, kind, cwd, force, onAfterLoad, workspaceKey)
        }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun load(
        endpoint: AgentdEndpoint,
        kind: CodingAgentKind,
        cwd: String,
        force: Boolean = false,
        onAfterLoad: (suspend (AgentdEndpoint, CodingAgentKind) -> Unit)? = null,
        workspaceKey: String = cwd,
    ) {
        val driver = drivers[kind] ?: return
        val snapshot = currentState()
        if (!force && lastLoadedCwd[kind] == cwd && snapshot.slashCommandsWorkspace[kind] == workspaceKey && !snapshot.models[kind].isNullOrEmpty() && !snapshot.modes[kind].isNullOrEmpty()) return
        update { it.copy(loadingCatalog = it.loadingCatalog + kind) }
        try {
            val (models, modes, commands) = coroutineScope {
                if (kind.hasSharedDaemon && !snapshot.statusOf(kind).running) {
                    val warmedModels = runCatching { driver.listModels(endpoint, cwd) }.getOrNull()
                    val modesJob = async { runCatching { driver.listModes(endpoint, cwd) }.getOrNull() }
                    val cmdsJob = async { runCatching { driver.listSlashCommands(endpoint, cwd, forceRefresh = force) }.getOrNull() }
                    Triple(warmedModels, modesJob.await(), cmdsJob.await())
                } else {
                    val modelsJob = async { runCatching { driver.listModels(endpoint, cwd) }.getOrNull() }
                    val modesJob = async { runCatching { driver.listModes(endpoint, cwd) }.getOrNull() }
                    val cmdsJob = async { runCatching { driver.listSlashCommands(endpoint, cwd, forceRefresh = force) }.getOrNull() }
                    Triple(modelsJob.await(), modesJob.await(), cmdsJob.await())
                }
            }
            if (!models.isNullOrEmpty() && !modes.isNullOrEmpty()) lastLoadedCwd[kind] = cwd
            if (commands != null) slashCache[kind to cwd] = commands
            val prev = currentState()
            val chosenModelId = models?.let { list ->
                val cur = prev.selectedModel[kind]
                if (!cur.isNullOrBlank() && list.any { it.id == cur }) cur
                else (list.firstOrNull { it.id.startsWith("icode-") } ?: list.firstOrNull { it.isDefault } ?: list.firstOrNull())
                    ?.id?.also { ledger.setModel(kind, it) }
            } ?: prev.selectedModel[kind]
            val chosenModeId = modes?.let { list ->
                val cur = prev.selectedMode[kind]
                if (!cur.isNullOrBlank() && list.any { it.id.equals(cur, true) }) list.first { it.id.equals(cur, true) }.id
                else (list.firstOrNull { it.id.equals("build", true) || it.id.equals("default", true) } ?: list.firstOrNull())
                    ?.id?.also { ledger.setMode(kind, it) }
            } ?: prev.selectedMode[kind]
            val activeModel = (models ?: prev.models[kind].orEmpty()).firstOrNull { it.id == chosenModelId }
            val prevEffort = prev.selectedEffort[kind]
            val clearEffort = !prevEffort.isNullOrBlank() && activeModel != null && activeModel.variants.none { it.equals(prevEffort, true) }
            if (clearEffort) ledger.setEffort(kind, "")
            update { state ->
                state.copy(
                    models = if (!models.isNullOrEmpty() || state.models[kind] == null) models?.let { state.models + (kind to it) } ?: state.models else state.models,
                    modes = if (!modes.isNullOrEmpty() || state.modes[kind] == null) modes?.let { state.modes + (kind to it) } ?: state.modes else state.modes,
                    slashCommands = if (commands != null) state.slashCommands + (kind to commands) else state.slashCommands,
                    slashCommandsWorkspace = if (commands != null) state.slashCommandsWorkspace + (kind to workspaceKey) else state.slashCommandsWorkspace,
                    selectedModel = if (!chosenModelId.isNullOrBlank()) state.selectedModel + (kind to chosenModelId) else state.selectedModel,
                    selectedMode = if (!chosenModeId.isNullOrBlank()) state.selectedMode + (kind to chosenModeId) else state.selectedMode,
                    selectedEffort = if (clearEffort) state.selectedEffort + (kind to "") else state.selectedEffort,
                )
            }
            if (onAfterLoad != null) runCatching { onAfterLoad(endpoint, kind) }.onFailure { if (it is CancellationException) throw it }
        } finally {
            update { it.copy(loadingCatalog = it.loadingCatalog - kind) }
        }
    }
}
