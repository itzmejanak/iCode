package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantChats
import dev.icode.mobile.data.assistant.AssistantPage
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.data.runtime.RuntimeLayout
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AgentInstallJob
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentRunningCommand
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantTurn
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentsState
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates the persistent `icode-agentd` supervisor, all four first-party coding-agent drivers
 * (OpenCode, Codex, Claude Code, DeepSeek Harness), install polling, checkpoints, and the live
 * attention socket while reusing iCode's existing [AssistantChats] and Phase 1 [AssistantPage.live].
 */
internal class CodingAgentsCoordinator(
    private val host: AgentdHost,
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    private val chats: AssistantChats,
    private val page: AssistantPage,
    private val paths: GuestPaths,
    private val client: AgentdClient = AgentdClient(),
) {
    private val management = AgentdManagement(client)
    private val drivers: Map<CodingAgentKind, AgentSessionDriver> = listOf(
        OpenCodeDriver(client),
        CodexDriver(client),
        ClaudeDriver(client),
        DshDriver(client),
    ).associateBy { it.kind }

    /** Maps `(agent, iCodeSessionId)` to the remote daemon's session/thread id. */
    private val remoteSessions = ConcurrentHashMap<Pair<CodingAgentKind, String>, String>()
    private val pollJobs = ConcurrentHashMap<CodingAgentKind, Job>()
    private val turnLock = Any()
    private var activeTurnJob: Job? = null
    private var activeTurnTarget: Pair<CodingAgentKind, String>? = null
    private var attentionJob: Job? = null

    val isExternalSelected: Boolean
        get() = stateHolder.current.codingAgents.activeAgent != null

    fun handle(intent: CodingAgentIntent) {
        scope.launch {
            runCatching { apply(intent) }
                .onFailure { failed ->
                    if (failed is CancellationException) throw failed
                    BackendLog.w(TAG, "Coding agent action failed (${failed.javaClass.simpleName})")
                    update { it.copy(hostError = failed.message ?: "Coding agent action failed") }
                }
        }
    }

    private suspend fun apply(intent: CodingAgentIntent) {
        when (intent) {
            CodingAgentIntent.RefreshAgents -> refreshAll()
            is CodingAgentIntent.InstallAgent -> runInstallAction(intent.kind) { ep ->
                management.startInstall(ep, intent.kind, intent.update)
            }
            is CodingAgentIntent.UninstallAgent -> runInstallAction(intent.kind) { ep ->
                management.uninstall(ep, intent.kind, intent.purgeData)
            }
            is CodingAgentIntent.StartAgent -> {
                val ep = ensureReady()
                management.startOrRestart(ep, intent.kind, restart = false)
                refreshOne(ep, intent.kind)
            }
            is CodingAgentIntent.RestartAgent -> {
                val ep = ensureReady()
                management.startOrRestart(ep, intent.kind, restart = true)
                refreshOne(ep, intent.kind)
            }
            is CodingAgentIntent.ChooseAgent -> {
                update { it.copy(activeAgent = intent.kind) }
                intent.kind?.let { kind ->
                    val status = stateHolder.current.codingAgents.statusOf(kind)
                    if (status.installed && stateHolder.current.codingAgents.models[kind].isNullOrEmpty()) {
                        runCatching { refreshModels(ensureReady(), kind) }
                    }
                }
            }
            is CodingAgentIntent.ChooseAgentModel -> update {
                it.copy(selectedModel = it.selectedModel + (intent.kind to intent.modelId))
            }
            is CodingAgentIntent.AnswerAgentAction -> {
                val ep = ensureReady()
                management.answerAttention(ep, intent.action, intent.decision, intent.message)
                val waiting = management.fetchAttention(ep)
                update { it.copy(pendingActions = waiting) }
            }
            is CodingAgentIntent.KillAgentCommand -> {
                val ep = ensureReady()
                val remoteId = remoteSessions[intent.kind to intent.sessionId] ?: intent.sessionId
                drivers[intent.kind]?.killCommand(ep, remoteId, intent.commandId)
            }
            is CodingAgentIntent.LoadCheckpoints -> {
                val ep = ensureReady()
                val list = management.fetchCheckpoints(ep, guestDirOf(intent.workspace))
                update { it.copy(checkpoints = list) }
            }
            is CodingAgentIntent.RewindCheckpoint -> {
                val ep = ensureReady()
                management.restoreCheckpoint(ep, guestDirOf(intent.workspace), intent.checkpointId)
                val list = management.fetchCheckpoints(ep, guestDirOf(intent.workspace))
                update { it.copy(checkpoints = list) }
            }
        }
    }

    /**
     * Dispatches [input] to the selected external coding agent, streaming deltas into
     * [AssistantPage.live]. Returns false when iCode's built-in Koog assistant is selected.
     */
    fun sendTurn(
        workspace: String?,
        session: String,
        input: String,
        attachments: List<AssistantAttachment> = emptyList(),
        aloud: Boolean = false,
    ): Boolean {
        val kind = stateHolder.current.codingAgents.activeAgent ?: return false
        val driver = drivers[kind] ?: return false
        synchronized(turnLock) {
            if (activeTurnJob?.isActive == true) return true
            activeTurnJob = scope.launch { executeTurn(kind, driver, workspace, session, input, attachments, aloud) }
        }
        return true
    }

    fun stopActiveTurn() {
        val (job, target) = synchronized(turnLock) { activeTurnJob to activeTurnTarget }
        if (target != null) {
            scope.launch {
                val ep = (host.state.value as? AgentdState.Running)?.endpoint ?: return@launch
                drivers[target.first]?.abortTurn(ep, target.second)
            }
        }
        job?.cancel()
    }

    private suspend fun executeTurn(
        kind: CodingAgentKind,
        driver: AgentSessionDriver,
        workspace: String?,
        session: String,
        input: String,
        attachments: List<AssistantAttachment>,
        aloud: Boolean,
    ) {
        val began = System.currentTimeMillis()
        val workspaceName = workspace?.let { File(it).name } ?: AssistantPlace.name(workspace)
        val cwd = guestDirOf(workspace)
        var failure: String? = null
        var stopped = false
        var latestText = ""
        var latestReasoning = ""

        try {
            chats.append(workspace, session, AssistantMessage.User(input, attachments))
            page.listed(workspace)
            page.refresh(workspace, session)
            page.state {
                val shown = if (it.opened && it.workspace == workspace && it.session == null) session else it.session
                it.copy(turn = AssistantTurn(workspace, workspaceName, session, "Starting ${kind.displayName}…", aloud = aloud), session = shown, failure = null)
            }
            val ep = ensureReady()
            runCatching { management.createTurnCheckpoint(ep, cwd, "$session-$began", input) }
            val existingRemote = remoteSessions[kind to session]
            val remoteId = driver.ensureSession(ep, cwd, existingRemote)
            remoteSessions[kind to session] = remoteId
            synchronized(turnLock) { activeTurnTarget = kind to remoteId }
            val modelId = stateHolder.current.codingAgents.selectedModel[kind]
            page.state { it.copy(turn = it.turn?.copy(step = "${kind.displayName} is thinking…")) }

            driver.runTurn(ep, remoteId, cwd, input, modelId, attachments, object : AgentTurnListener {
                override fun onReasoningDelta(full: String) { latestReasoning = full; page.live(workspace, session, latestReasoning, latestText) }
                override fun onTextDelta(full: String) { latestText = full; page.live(workspace, session, latestReasoning, latestText) }
                override fun onStep(summary: String) = page.state { it.copy(turn = it.turn?.copy(step = summary)) }
                override fun onToolCall(call: AssistantCall) {
                    chats.append(workspace, session, AssistantMessage.Reply(latestText, listOf(call), latestReasoning))
                    latestText = ""; latestReasoning = ""
                    page.refresh(workspace, session, recorded = true)
                }
                override fun onToolResult(result: AssistantResult) { chats.answer(workspace, session, result); page.refresh(workspace, session) }
                override fun onApprovalNeeded(action: AgentPendingAction) = update { it.copy(pendingActions = it.pendingActions.filterNot { a -> a.id == action.id } + action) }
                override fun onRunningCommands(commands: List<AgentRunningCommand>) = update { it.copy(runningCommands = commands) }
                override fun onComplete(finalText: String, reasoning: String) {
                    val replyText = finalText.ifBlank { latestText }
                    val replyReasoning = reasoning.ifBlank { latestReasoning }
                    if (replyText.isNotBlank() || replyReasoning.isNotBlank()) {
                        chats.append(workspace, session, AssistantMessage.Reply(replyText, emptyList(), replyReasoning))
                        page.refresh(workspace, session, recorded = true)
                    }
                }
                override fun onError(message: String) { failure = message }
            })
        } catch (_: CancellationException) {
            stopped = true
        } catch (failed: Throwable) {
            failure = failed.message ?: "${kind.displayName} stopped unexpectedly"
        } finally {
            withContext(NonCancellable) {
                chats.close(workspace, session)
                page.clearLive()
                synchronized(turnLock) { activeTurnJob = null; activeTurnTarget = null }
                update { it.copy(runningCommands = emptyList()) }
                page.listed(workspace)
                page.refresh(workspace, session)
                val shown = page.current.let { it.opened && it.workspace == workspace && it.session == session }
                page.state { it.turnEnded().copy(failure = if (shown) failure else it.failure) }
                page.ended(workspace, session, failure, stopped, began, shown)
            }
        }
    }

    private suspend fun refreshAll() {
        update { it.copy(checking = true, hostError = null) }
        val ep = ensureReady()
        val statuses = management.fetchAllStatuses(ep)
        val attention = runCatching { management.fetchAttention(ep) }.getOrDefault(emptyList())
        update { it.copy(hostRunning = true, checking = false, statuses = statuses, pendingActions = attention) }
        ensureAttentionSocket(ep)
    }

    private suspend fun refreshOne(ep: AgentdEndpoint, kind: CodingAgentKind) {
        val status = management.fetchStatus(ep, kind)
        update { it.copy(statuses = it.statuses + (kind to status)) }
    }

    private suspend fun refreshModels(ep: AgentdEndpoint, kind: CodingAgentKind) {
        val list = drivers[kind]?.listModels(ep, guestDirOf(page.current.workspace)).orEmpty()
        update { it.copy(models = it.models + (kind to list)) }
    }

    private suspend fun runInstallAction(kind: CodingAgentKind, block: suspend (AgentdEndpoint) -> AgentInstallJob) {
        val ep = ensureReady()
        val job = block(ep)
        update { it.copy(statuses = it.statuses + (kind to it.statusOf(kind).copy(installJob = job))) }
        pollJobs.remove(kind)?.cancel()
        pollJobs[kind] = scope.launch {
            while (true) {
                delay(INSTALL_POLL_MS)
                val latest = runCatching { management.fetchInstallJob(ep, kind) }.getOrNull() ?: break
                update { it.copy(statuses = it.statuses + (kind to it.statusOf(kind).copy(installJob = latest))) }
                if (!latest.running) break
            }
            runCatching { refreshOne(ep, kind) }
        }
    }

    private fun ensureAttentionSocket(ep: AgentdEndpoint) {
        if (attentionJob?.isActive == true) return
        attentionJob = scope.launch {
            runCatching {
                client.collectWebSocket(ep, "/ws", onText = {
                    val waiting = runCatching { management.fetchAttention(ep) }.getOrNull() ?: return@collectWebSocket
                    update { it.copy(pendingActions = waiting) }
                })
            }
        }
    }

    private suspend fun ensureReady(): AgentdEndpoint {
        val ep = host.ensureRunning()
        update { it.copy(hostRunning = true, hostError = null) }
        return ep
    }

    private fun guestDirOf(workspace: String?): String =
        workspace?.let { paths.guestOf(it) } ?: RuntimeLayout.GUEST_HOME

    private fun update(change: (CodingAgentsState) -> CodingAgentsState) =
        stateHolder.update { it.copy(codingAgents = change(it.codingAgents)) }

    private companion object {
        const val TAG = "CodingAgents"
        const val INSTALL_POLL_MS = 800L
    }
}
