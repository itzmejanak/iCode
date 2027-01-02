package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantAttachments
import dev.icode.mobile.data.assistant.AssistantChats
import dev.icode.mobile.data.assistant.AssistantPage
import dev.icode.mobile.data.assistant.AssistantProviderStore
import dev.icode.mobile.data.assistant.AssistantQuestions
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantTools
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.data.runtime.RuntimeLayout
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AgentInstallJob
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.ICodeEffect
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Facade over `icode-agentd`: the drivers, [AgentTurnRunner], [AgentCatalogLoader], [AgentAuthAndProviders] and [AgentMcpBridge]. */
internal class CodingAgentsCoordinator(
    private val host: AgentdHost,
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    chats: AssistantChats,
    private val page: AssistantPage,
    private val paths: GuestPaths,
    private val ledger: AgentSessionLedger,
    providerStore: AssistantProviderStore? = null,
    attachments: AssistantAttachments? = null,
    toolsForTurn: (workspace: String?, session: String, step: AssistantStep) -> List<AssistantTool> = { _, _, _ -> emptyList() },
    handOver: suspend (String) -> Unit = {},
    policy: () -> AgentPolicy = { AgentPolicy() },
    private val client: AgentdClient = AgentdClient(),
    assistantTools: AssistantTools? = null,
    questions: AssistantQuestions? = null,
    storageAccess: () -> Boolean = { true },
) {
    private val management = AgentdManagement(client)
    private val attention = AgentAttentionHub(host.state, client, management, ledger, scope, { stateHolder.current.codingAgents }, ::update)
    private val auth = providerStore?.let { AgentAuthAndProviders(client, it) }
    private val mcpBridge = AgentMcpBridge(client, { toolsForTurn(page.current.workspace, page.current.session.orEmpty(), AssistantStep()) })
    private val larpNet = LarpCodeNetworkCoordinator(LarpCodeNetworkClient(client), scope, ::ensureReady, { stateHolder.current.codingAgents }, ::update)
    private val drivers: Map<CodingAgentKind, AgentSessionDriver> = listOf(
        OpenCodeDriver(client), OpenCodeDriver(client, CodingAgentKind.LarpCode, onEgressUpdated = larpNet::onLiveEgressUpdate),
        CodexDriver(client), ClaudeDriver(client), DshDriver(client), AntigravityDriver(client),
    ).associateBy { it.kind }
    private val pollJobs = ConcurrentHashMap<CodingAgentKind, Job>()
    private val dismissedJobs = ConcurrentHashMap<CodingAgentKind, AgentInstallJob>()
    @Volatile private var lastForegroundRefreshAt = 0L
    private val runner: AgentTurnRunner
    val single: AgentSingleAnswer
    private val catalog = AgentCatalogLoader(drivers, ledger, { stateHolder.current.codingAgents }, { ep, kind -> management.startOrRestart(ep, kind, restart = false) }, ::update)
    private val authCoord = AgentAuthCoordinator(
        auth, catalog, scope, ::ensureReady, { (host.state.value as? AgentdState.Running)?.endpoint },
        ::cwdNow, { stateHolder.current.codingAgents }, ::update, ::refreshOne,
        openExternalUrl = { url -> stateHolder.emit(ICodeEffect.OpenExternalUrl(url)) },
    )

    init {
        runner = AgentTurnRunner(
            host, stateHolder, scope, chats, page, paths, management, ledger, mcpBridge,
            attachments, toolsForTurn, handOver, policy, drivers, attention, ::update, assistantTools, questions,
            onSlashCommandsUpdated = { k, c, wsKey, cmds -> catalog.updateSlashCommands(k, c, wsKey, cmds) { page.current.workspace.orEmpty() } },
            storageAccess = storageAccess,
        )
        single = AgentSingleAnswer(client, drivers, paths, ::ensureReady, ::isInstalled, { runner.isRunning }, attention)
        val s = ledger.snapshot()
        val initialStatuses = CodingAgentKind.entries.associateWith { CodingAgentStatus(it, mcpEnabled = !ledger.isMcpDisabled(it)) }
        update { it.copy(activeAgent = s.activeAgent, selectedModel = s.selectedModel, selectedMode = s.selectedMode, selectedEffort = s.selectedEffort, queued = s.queued, statuses = initialStatuses) }
        attention.start()
        scope.launch { catalog.recall() }
        scope.launch { followLinux(stateHolder, s.choiceMade, ::update, ::refreshAll) }
    }

    fun compact(workspace: String?, session: String): Boolean = runner.compact(workspace, session)

    fun onForeground() {
        val ep = (host.state.value as? AgentdState.Running)?.endpoint ?: return
        val now = System.currentTimeMillis()
        if (now - lastForegroundRefreshAt < AGENT_FOREGROUND_REFRESH_MS) return
        lastForegroundRefreshAt = now
        scope.launch { runCatching { refreshAll(ep) }.onFailure { if (it is CancellationException) throw it } }
    }

    fun onWorkspaceOpened(workspace: String?) {
        val kind = stateHolder.current.codingAgents.activeAgent ?: return
        val cwd = guestDirOf(workspace)
        val wsKey = workspace.orEmpty()
        catalog.onWorkspaceChanged(kind, cwd, wsKey)
        if (catalog.needsWorkspaceReload(kind, cwd, wsKey)) {
            scope.launch { catalog.ensureLoaded(kind, cwd, false, ::ensureReady, ::refreshOne, workspaceKey = wsKey) }
        }
    }

    fun handle(intent: CodingAgentIntent) {
        scope.launch {
            runCatching { apply(intent) }.onFailure { failed ->
                if (failed is CancellationException) throw failed
                BackendLog.w(TAG, "Coding agent action failed (${failed.javaClass.simpleName})")
                update { it.copy(hostError = failed.message ?: "Coding agent action failed") }
            }
        }
    }

    fun onIcodeProvidersChanged(savedId: String?, removedId: String?) {
        scope.launch { runCatching { authCoord.onIcodeProvidersChanged(savedId, removedId) }.onFailure { if (it is CancellationException) throw it } }
    }

    fun sendTurn(workspace: String?, session: String, input: String, attachments: List<String>, aloud: Boolean): Boolean =
        runner.send(workspace, session, input, attachments, aloud)

    fun retry(workspace: String?, session: String): Boolean = runner.retry(workspace, session)
    fun stopActiveTurn() = runner.stop()
    suspend fun stopIn(workspace: String) = runner.stopIn(workspace)
    fun workspaceMoved(from: String, to: String) = ledger.workspaceMoved(from, to)
    fun workspaceForgotten(location: String) = runner.handover.workspaceForgotten(location)
    fun sessionDeleted(workspace: String?, session: String) = runner.handover.chatDeleted(workspace, session)

    private suspend fun apply(intent: CodingAgentIntent) {
        when (intent) {
            CodingAgentIntent.RefreshAgents -> refreshAll()
            CodingAgentIntent.RestartSupervisor -> {
                val ep = host.restart()
                update { it.copy(hostRunning = true, hostError = null) }
                refreshAll(ep)
            }
            is CodingAgentIntent.InstallAgent -> runInstallAction(intent.kind, if (intent.update) "update" else "install") { management.startInstall(it, intent.kind, intent.update) }
            is CodingAgentIntent.UninstallAgent -> runInstallAction(intent.kind, "uninstall") { management.uninstall(it, intent.kind, intent.purgeData) }
            is CodingAgentIntent.DismissInstallJob -> dismissInstallJob(intent.kind)
            is CodingAgentIntent.StartAgent -> { val ep = ensureReady(); management.startOrRestart(ep, intent.kind, false); refreshOne(ep, intent.kind); if (intent.kind == CodingAgentKind.LarpCode) larpNet.load() }
            is CodingAgentIntent.RestartAgent -> { val ep = ensureReady(); management.startOrRestart(ep, intent.kind, true); refreshOne(ep, intent.kind); if (intent.kind == CodingAgentKind.LarpCode) larpNet.load() }
            is CodingAgentIntent.ChooseAgent -> activateAgent(intent.kind, explicit = true)
            is CodingAgentIntent.ChooseAgentAndModel -> {
                catalog.chooseAgentAndModel(intent.kind, intent.modelId)
                catalog.onWorkspaceChanged(intent.kind, cwdNow(), wsKeyNow())
                catalog.ensureLoaded(intent.kind, cwdNow(), false, ::ensureReady, ::refreshOne, ::maybeProbeStatus, wsKeyNow())
            }
            is CodingAgentIntent.RefreshAgentStatus -> refreshOne(ensureReady(), intent.kind, intent.probeAccount)
            is CodingAgentIntent.RefreshAgentCatalog ->
                catalog.ensureLoaded(intent.kind, cwdNow(), intent.force, ::ensureReady, ::refreshOne, ::maybeProbeStatus, wsKeyNow())
            is CodingAgentIntent.ChooseAgentModel -> catalog.chooseModel(intent.kind, intent.modelId)
            is CodingAgentIntent.ChooseAgentMode -> { ledger.setMode(intent.kind, intent.mode); update { it.copy(selectedMode = it.selectedMode + (intent.kind to intent.mode)) } }
            is CodingAgentIntent.ChooseAgentEffort -> { ledger.setEffort(intent.kind, intent.effort); update { it.copy(selectedEffort = it.selectedEffort + (intent.kind to intent.effort)) } }
            is CodingAgentIntent.SteerQueuedMessage -> runner.steer(intent.workspace, intent.session, intent.queuedId)
            is CodingAgentIntent.CancelQueuedMessage -> runner.cancelQueued(intent.session, intent.queuedId)
            is CodingAgentIntent.FetchToolDetail -> {
                val ep = ensureReady()
                val owner = ledger.findSessionOwner(page.current.workspace, intent.sessionId, intent.kind)
                val ownerKind = owner?.first ?: intent.kind
                val remoteId = owner?.second?.remoteSessionId ?: intent.sessionId
                val detail = drivers[ownerKind]?.fetchToolDetail(ep, remoteId, intent.callId).orEmpty()
                update { it.copy(toolDetails = it.toolDetails + (intent.callId to detail)) }
            }
            is CodingAgentIntent.SyncIcodeProviders -> authCoord.syncProviders(intent.kind)
            is CodingAgentIntent.LoadAgentProviderSync -> authCoord.loadProviderSync(intent.kind)
            is CodingAgentIntent.SyncAgentProvider -> authCoord.syncProvider(intent.kind, intent.providerId)
            is CodingAgentIntent.UnsyncAgentProvider -> authCoord.unsyncProvider(intent.kind, intent.slug)
            is CodingAgentIntent.ReconcileAgentProviders -> authCoord.reconcileProviders(intent.kind, intent.includeAvailable)
            is CodingAgentIntent.SetAgentMcpEnabled -> setMcpEnabled(intent.kind, intent.enabled)
            is CodingAgentIntent.StartAgentLogin -> authCoord.startLogin(intent)
            is CodingAgentIntent.SubmitAgentLoginCode -> authCoord.submitLoginCode(intent)
            is CodingAgentIntent.CancelAgentLogin -> authCoord.cancelLogin(intent)
            CodingAgentIntent.ClearAgentLoginFlow -> authCoord.clearLoginFlow()
            is CodingAgentIntent.LogoutAgent -> authCoord.logout(intent.kind)
            is CodingAgentIntent.SetDshApiKey -> authCoord.setDshApiKey(intent.envVar, intent.apiKey)
            is CodingAgentIntent.LoadOpenCodeIntegrations -> authCoord.loadOpenCodeIntegrations(intent.kind)
            is CodingAgentIntent.StartOpenCodeOAuth -> authCoord.startOpenCodeOAuth(intent)
            is CodingAgentIntent.ConnectOpenCodeKey -> authCoord.connectOpenCodeKey(intent)
            is CodingAgentIntent.ConnectOpenCodeExternal -> authCoord.connectOpenCodeExternal(intent)
            is CodingAgentIntent.DisconnectOpenCodeCredential -> authCoord.disconnectOpenCodeCredential(intent.credentialId, intent.kind)
            is CodingAgentIntent.ActivateOpenCodeCredential -> authCoord.activateOpenCodeCredential(intent.credentialId, intent.kind)
            is CodingAgentIntent.LoadLarpCodeNetwork -> larpNet.load(intent.pollOnly)
            is CodingAgentIntent.UpdateLarpCodeNetwork -> larpNet.updateSettings(intent)
            is CodingAgentIntent.RunLarpCodeEgressAction -> larpNet.runAction(intent.action)
            is CodingAgentIntent.OpenAgentWeb -> authCoord.openAgentWeb(intent.kind)
            is CodingAgentIntent.SyncAgentMcp -> syncMcp(intent.kind)
            is CodingAgentIntent.AnswerAgentAction -> attention.answer(ensureReady(), intent.action, intent.decision, intent.message, intent.answer)
            is CodingAgentIntent.KillAgentCommand -> { val ep = ensureReady(); drivers[intent.kind]?.killCommand(ep, ledger.sessionOf(intent.kind, page.current.workspace, intent.sessionId)?.remoteSessionId ?: intent.sessionId, intent.commandId) }
            is CodingAgentIntent.LoadCheckpoints -> { val list = management.fetchCheckpoints(ensureReady(), guestDirOf(intent.workspace)); update { it.copy(checkpoints = list) } }
            is CodingAgentIntent.RewindCheckpoint -> { val ep = ensureReady(); management.restoreCheckpoint(ep, guestDirOf(intent.workspace), intent.checkpointId); val list = management.fetchCheckpoints(ep, guestDirOf(intent.workspace)); update { it.copy(checkpoints = list) } }
        }
    }

    private suspend fun setMcpEnabled(kind: CodingAgentKind, enabled: Boolean) {
        ledger.setMcpEnabled(kind, enabled)
        update { it.copy(statuses = it.statuses + (kind to it.statusOf(kind).copy(mcpEnabled = enabled, mcpConnected = if (enabled) it.statusOf(kind).mcpConnected else false))) }
        val home = paths.hostOf(RuntimeLayout.GUEST_HOME)
        if (enabled) {
            val ep = ensureReady()
            val ok = mcpBridge.ensureRegistered(ep, kind, home, force = true)
            update { it.copy(mcpBridgeActive = mcpBridge.isRunning, statuses = it.statuses + (kind to it.statusOf(kind).copy(mcpConnected = ok, mcpEnabled = true))) }
        } else {
            val ep = (host.state.value as? AgentdState.Running)?.endpoint ?: return
            mcpBridge.unregister(ep, kind, home)
        }
    }

    private suspend fun syncMcp(target: CodingAgentKind?) {
        val ep = ensureReady()
        val home = paths.hostOf(RuntimeLayout.GUEST_HOME)
        val kinds = target?.let(::listOf) ?: CodingAgentKind.entries.filter { stateHolder.current.codingAgents.statusOf(it).installed && !ledger.isMcpDisabled(it) }
        kinds.forEach { kind ->
            if (ledger.isMcpDisabled(kind)) {
                mcpBridge.unregister(ep, kind, home)
                update { it.copy(statuses = it.statuses + (kind to it.statusOf(kind).copy(mcpConnected = false, mcpEnabled = false))) }
            } else {
                val ok = mcpBridge.ensureRegistered(ep, kind, home, force = true)
                update { it.copy(mcpBridgeActive = mcpBridge.isRunning, statuses = it.statuses + (kind to it.statusOf(kind).copy(mcpConnected = ok, mcpEnabled = true))) }
            }
        }
    }

    private suspend fun activateAgent(kind: CodingAgentKind?, explicit: Boolean) {
        ledger.setActiveAgent(kind, explicit); update { it.copy(activeAgent = kind) }; kind?.let { catalog.onWorkspaceChanged(it, cwdNow(), wsKeyNow()); catalog.ensureLoaded(it, cwdNow(), false, ::ensureReady, ::refreshOne, ::maybeProbeStatus, wsKeyNow()) } }
    /** Setup completion activates its agent when the user has never chosen one — never overriding an explicit toggle-off. */
    private suspend fun maybeAutoActivate(candidates: List<CodingAgentKind> = CodingAgentKind.entries.filter { stateHolder.current.codingAgents.statusOf(it).installed }) {
        if (stateHolder.current.codingAgents.activeAgent != null || ledger.hasExplicitChoice()) return; candidates.singleOrNull()?.let { activateAgent(it, explicit = false) } }

    private suspend fun refreshAll(existing: AgentdEndpoint? = null) {
        update { it.copy(checking = true, hostError = null) }
        val (ep, statuses) = runCatching { (existing ?: ensureReady()).let { it to management.fetchAllStatuses(it) } }
            .onFailure { update { state -> state.copy(checking = false) } }.getOrThrow()
        val merged = statuses.mapValues { (k, fresh) ->
            val prev = stateHolder.current.codingAgents.statusOf(k)
            fresh.copy(installJob = hideDismissed(k, fresh.installJob), mcpConnected = prev.mcpConnected && !ledger.isMcpDisabled(k), mcpEnabled = !ledger.isMcpDisabled(k), providerCount = if (fresh.providerCount == 0 && k == CodingAgentKind.DeepSeekHarness) prev.providerCount else fresh.providerCount)
        }
        update { it.copy(hostRunning = true, checking = false, checked = true, statuses = merged) }
        attention.sync(ep)
        val active = stateHolder.current.codingAgents.activeAgent
        if (active != null && statuses[active]?.installed == true) {
            scope.launch { runCatching { catalog.load(ep, active, cwdNow(), false, workspaceKey = wsKeyNow()) }.onFailure { if (it is CancellationException) throw it } }
        }
        maybeAutoActivate()
    }

    private suspend fun maybeProbeStatus(ep: AgentdEndpoint, kind: CodingAgentKind) {
        if (stateHolder.current.codingAgents.statusOf(kind).signedIn == null) refreshOne(ep, kind, probeAccount = kind.capabilities.probeAccountOnOpen)
    }
    private suspend fun isInstalled(ep: AgentdEndpoint, kind: CodingAgentKind): Boolean =
        stateHolder.current.codingAgents.statusOf(kind).installed || run { refreshOne(ep, kind); stateHolder.current.codingAgents.statusOf(kind).installed }
    private suspend fun refreshOne(ep: AgentdEndpoint, kind: CodingAgentKind, probeAccount: Boolean = false) {
        val prev = stateHolder.current.codingAgents.statusOf(kind); val enabled = !ledger.isMcpDisabled(kind)
        val fresh = management.fetchStatus(ep, kind, probeAccount, prev.providerCount).let { it.copy(installJob = hideDismissed(kind, it.installJob), mcpConnected = prev.mcpConnected && enabled, mcpEnabled = enabled) }
        update { it.copy(statuses = it.statuses + (kind to fresh)) }
        maybeAutoActivate()
    }

    private fun hideDismissed(kind: CodingAgentKind, job: AgentInstallJob?): AgentInstallJob? =
        if (job != null && dismissedJobs[kind] == job) null else job.also { if (job != null) dismissedJobs.remove(kind) }
    private fun dismissInstallJob(kind: CodingAgentKind) {
        val job = stateHolder.current.codingAgents.statusOf(kind).installJob?.takeIf { !it.running && (it.exitCode ?: 0) != 0 } ?: return
        dismissedJobs[kind] = job; update { it.copy(statuses = it.statuses + (kind to it.statusOf(kind).copy(installJob = null))) }
    }
    private suspend fun runInstallAction(kind: CodingAgentKind, action: String, block: suspend (AgentdEndpoint) -> AgentInstallJob) {
        dismissedJobs.remove(kind)
        update { it.copy(statuses = it.statuses + (kind to it.statusOf(kind).copy(installJob = AgentInstallJob(kind = action, running = true, phase = "Starting…")))) }
        val (ep, job) = runCatching { ensureReady().let { it to block(it) } }.getOrElse { failed ->
            if (failed is CancellationException) throw failed
            val msg = failed.message?.takeIf { it.isNotBlank() } ?: "Could not start $action"
            update { it.copy(statuses = it.statuses + (kind to it.statusOf(kind).copy(installJob = AgentInstallJob(kind = action, running = false, exitCode = 1, logLines = listOf(msg), phase = msg)))) }
            return
        }
        update { it.copy(statuses = it.statuses + (kind to it.statusOf(kind).copy(installJob = job))) }
        pollJobs.remove(kind)?.cancel()
        pollJobs[kind] = scope.launch {
            var done: AgentInstallJob? = null
            while (true) {
                delay(INSTALL_POLL_MS)
                val latest = runCatching { management.fetchInstallJob(ep, kind) }.getOrNull() ?: break
                done = latest
                update { it.copy(statuses = it.statuses + (kind to it.statusOf(kind).copy(installJob = latest))) }
                if (!latest.running) break
            }
            runCatching { refreshOne(ep, kind) }
            if (action != "uninstall" && done?.exitCode == 0) maybeAutoActivate(listOf(kind))
        }
    }

    private suspend fun ensureReady(): AgentdEndpoint = host.ensureRunning().also { update { s -> s.copy(hostRunning = true, hostError = null) } }
    private fun cwdNow(): String = guestDirOf(page.current.workspace)
    private fun wsKeyNow(): String = page.current.workspace.orEmpty()
    private fun guestDirOf(workspace: String?): String = workspace?.let { paths.guestOf(it) } ?: RuntimeLayout.GUEST_HOME
    private fun update(change: (CodingAgentsState) -> CodingAgentsState) = stateHolder.update { it.copy(codingAgents = change(it.codingAgents)) }

    private companion object {
        const val TAG = "CodingAgents"
        const val INSTALL_POLL_MS = 800L
        const val AGENT_FOREGROUND_REFRESH_MS = 5 * 60_000L
    }
}
