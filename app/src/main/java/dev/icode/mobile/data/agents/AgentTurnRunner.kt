package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.*
import dev.icode.mobile.data.assistant.tools.AssistantWorkspace
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.data.runtime.RuntimeLayout
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.*
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex

/**
 * Owns external coding-agent turn execution: attachment preparation, durable mid-turn queue
 * with auto-drain & steer, live running-command polling, pre-turn checkpoints, `AgentPolicy`
 * rule propagation, and loopback MCP tool binding.
 */
internal class AgentTurnRunner(
    private val host: AgentdHost,
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    private val chats: AssistantChats,
    private val page: AssistantPage,
    private val paths: GuestPaths,
    private val management: AgentdManagement,
    private val ledger: AgentSessionLedger,
    private val mcpBridge: AgentMcpBridge?,
    private val attachments: AssistantAttachments?,
    private val toolsForTurn: (workspace: String?, session: String, step: AssistantStep) -> List<AssistantTool>,
    private val handOver: suspend (String) -> Unit = {},
    private val policy: () -> AgentPolicy,
    private val drivers: Map<CodingAgentKind, AgentSessionDriver>,
    private val attention: AgentAttentionHub? = null,
    private val update: ((CodingAgentsState) -> CodingAgentsState) -> Unit,
    private val assistantTools: AssistantTools? = null,
    private val questions: AssistantQuestions? = null,
    private val onSlashCommandsUpdated: (CodingAgentKind, String, String, List<AgentSlashCommand>) -> Unit = { _, _, _, _ -> },
    private val storageAccess: () -> Boolean = { true },
) {
    private data class ActiveTurn(val kind: CodingAgentKind, val workspace: String?, val session: String, val remoteId: String)

    private val runnerLock = Any()
    private var activeJob: Job? = null
    private var activeTurn: ActiveTurn? = null
    @Volatile private var suppressDrain = false
    val isRunning: Boolean get() = synchronized(runnerLock) { activeJob?.isActive == true }
    fun send(workspace: String?, session: String, input: String, attachmentLocations: List<String>, aloud: Boolean): Boolean {
        val kind = stateHolder.current.codingAgents.activeAgent ?: return false
        val driver = drivers[kind] ?: return false
        synchronized(runnerLock) {
            if (activeJob?.isActive == true) {
                val inv = SlashCommandRules.parseInvocation(input, stateHolder.current.codingAgents.slashCommands[kind].orEmpty())
                if (inv is SlashInvocation.Agent && inv.command.name.equals("stop", true)) { stop(); return true }
                enqueueLocked(workspace, session, input, attachmentLocations, aloud); return true
            }
            suppressDrain = false
            activeJob = scope.launch { execute(kind, driver, workspace, session, input, attachmentLocations, aloud) }
        }
        return true
    }
    fun retry(workspace: String?, session: String): Boolean {
        val kind = stateHolder.current.codingAgents.activeAgent ?: return false
        val driver = drivers[kind] ?: return false
        val previous = chats.withdraw(workspace, session) ?: return false
        synchronized(runnerLock) {
            if (activeJob?.isActive == true) { chats.append(workspace, session, previous); return true }
            suppressDrain = false
            activeJob = scope.launch { execute(kind, driver, workspace, session, previous.text, emptyList(), false, previous.attachments) }
        }
        return true
    }
    fun steer(workspace: String?, session: String, queuedId: String) {
        val next = removeQueued(session, queuedId) ?: return
        val kind = stateHolder.current.codingAgents.activeAgent ?: return
        val driver = drivers[kind] ?: return
        scope.launch {
            val prev = synchronized(runnerLock) { suppressDrain = true; activeJob to activeTurn }
            val ep = (host.state.value as? AgentdState.Running)?.endpoint
            if (ep != null && prev.second != null) runCatching { drivers[prev.second!!.kind]?.abortTurn(ep, prev.second!!.remoteId) }
            prev.first?.cancelAndJoin()
            synchronized(runnerLock) { suppressDrain = false; activeJob = scope.launch { execute(kind, driver, next.workspace ?: workspace, session, next.text, next.attachments, next.aloud) } }
        }
    }
    fun cancelQueued(session: String, queuedId: String) { removeQueued(session, queuedId) }
    fun compact(workspace: String?, session: String): Boolean {
        val kind = stateHolder.current.codingAgents.activeAgent ?: return false
        return if (kind.capabilities.supportsCompaction) send(workspace, session, "/compact", emptyList(), false) else true
    }
    fun stop() {
        val (job, turn) = synchronized(runnerLock) { suppressDrain = true; activeJob to activeTurn }
        if (turn != null) scope.launch {
            val ep = (host.state.value as? AgentdState.Running)?.endpoint ?: return@launch
            drivers[turn.kind]?.abortTurn(ep, turn.remoteId)
        }
        job?.cancel()
    }
    suspend fun stopIn(workspace: String) {
        val job = synchronized(runnerLock) { if (activeTurn?.workspace != workspace) return; suppressDrain = true; activeJob }
        job?.cancelAndJoin()
    }

    private suspend fun execute(
        kind: CodingAgentKind,
        driver: AgentSessionDriver,
        workspace: String?,
        session: String,
        input: String,
        attachmentLocations: List<String>,
        aloud: Boolean,
        prepared: List<AssistantAttachment> = emptyList(),
    ) {
        val began = System.currentTimeMillis()
        val workspaceName = workspace?.let { File(it).name } ?: AssistantPlace.name(workspace)
        val cwd = workspace?.let { paths.guestOf(it) } ?: RuntimeLayout.GUEST_HOME
        var failure: String? = null
        var stopped = false
        var activeRemoteId = ""; var latestText = ""; var latestReasoning = ""; var pollJob: Job? = null
        val questionJobs = ConcurrentHashMap<String, Job>()

        try {
            val resolved = if (prepared.isNotEmpty() || attachmentLocations.isEmpty() || attachments == null) prepared
            else {
                val ws = AssistantWorkspace(workspace?.let(::File), paths)
                val model = AssistantModel(id = kind.id, images = true, documents = true, known = true)
                attachments.read(ws, attachmentLocations, model) { bytes, ext -> chats.keep(workspace, session, bytes, ext) }
            }
            chats.append(workspace, session, AssistantMessage.User(input, resolved))
            page.listed(workspace); page.refresh(workspace, session)
            page.state {
                val shown = if (it.opened && it.workspace == workspace && it.session == null) session else it.session
                it.copy(turn = AssistantTurn(workspace, workspaceName, session, "Starting ${kind.displayName}…", aloud = aloud), session = shown, failure = null)
            }
            val ep = host.ensureRunning()
            update { it.copy(hostRunning = true, hostError = null) }
            runCatching { management.createTurnCheckpoint(ep, cwd, "$session-$began", input) }
            val state = stateHolder.current.codingAgents
            val workspaceKey = workspace.orEmpty()
            val activeModel = state.models[kind]?.firstOrNull { it.id == state.selectedModel[kind] }
            val knownSlash = if (input.trimStart().startsWith("/") && (state.slashCommands[kind].isNullOrEmpty() || state.slashCommandsWorkspace[kind] != workspaceKey)) {
                runCatching { driver.listSlashCommands(ep, cwd) }.getOrNull()?.also { onSlashCommandsUpdated(kind, cwd, workspaceKey, it) } ?: state.slashCommands[kind].orEmpty()
            } else state.slashCommands[kind].orEmpty()
            val slash = SlashCommandRules.parseInvocation(input, knownSlash) as? SlashInvocation.Agent
            val assistantMode = if (AgentExecutionPolicy.isPlanMode(state.selectedMode[kind], slash?.command?.name)) AssistantMode.Plan else AssistantMode.Code
            val step = AssistantStep(
                progress = { text -> page.state { it.copy(turn = it.turn?.copy(step = text)) } },
                terminal = { callId, tab -> page.state { it.copy(turn = it.turn?.copy(terminal = AssistantTerminal(callId, tab))) } },
                clarify = questions?.let { it::clarify } ?: { _, _ -> AssistantReply.Skipped },
                handOver = handOver,
            ).apply { seesPictures = activeModel?.images != false }
            val wsObj = AssistantWorkspace(workspace?.let(::File), paths, storageAccess)
            val turnTools = assistantTools?.of(wsObj, session, step, assistantMode, aloud)?.tools ?: toolsForTurn(workspace, session, step)
            val permissionSetting = { stateHolder.current.assistant.settings.permission }
            val mcpTools = AgentPermissionBroker.wrapMcpTools(turnTools, wsObj, chats, page, questions, workspace, session, permissionSetting, policy) { step.current }
            val mcpEnabled = !ledger.isMcpDisabled(kind)
            if (mcpEnabled) {
                mcpBridge?.syncTools(mcpTools)
                val mcpOk = mcpBridge?.ensureRegistered(ep, kind, paths.hostOf(RuntimeLayout.GUEST_HOME)) == true
                if (mcpOk) update { it.copy(mcpBridgeActive = true, statuses = it.statuses + (kind to it.statusOf(kind).copy(mcpConnected = true, mcpEnabled = true))) }
            } else {
                update { it.copy(statuses = it.statuses + (kind to it.statusOf(kind).copy(mcpConnected = false, mcpEnabled = false))) }
            }

            val existing = ledger.sessionOf(kind, workspace, session)
            val remoteId = driver.ensureSession(ep, cwd, existing?.remoteSessionId)
            activeRemoteId = remoteId
            ledger.saveSession(kind, workspace, session, remoteId, existing?.lastSeq ?: 0L)
            synchronized(runnerLock) { activeTurn = ActiveTurn(kind, workspace, session, remoteId) }

            val superpowers = if (mcpEnabled) AgentMcpBridge.filterSuperpowerTools(turnTools) else emptyList()
            val promptText = AgentExecutionPolicy.composePrompt(input, resolved, existing == null, policy(), superpowers, slash)
            val effectivePerm = AssistantPermissions.effective(permissionSetting(), chats.allowedInWorkspace(workspace, session), workspace != null)
            val allowedReadPaths = resolved.mapNotNull { it.file?.let(paths::guestOf) }.toSet()
            val approvalMutex = Mutex()
            val req = TurnRequest(
                sessionId = remoteId, cwd = cwd, prompt = promptText, modelId = state.selectedModel[kind],
                mode = state.selectedMode[kind], effort = state.selectedEffort[kind], lastSeq = existing?.lastSeq ?: 0L,
                attachments = resolved.filter { it.kind == AssistantAttachmentKind.Image },
                textAttachments = resolved.filter { it.kind == AssistantAttachmentKind.Text },
                slashCommand = slash?.command, slashArgs = slash?.args.orEmpty(),
                permission = effectivePerm, workspaceGuestPath = workspace?.let { paths.guestOf(it) },
                onSeq = { seq -> ledger.updateSeq(kind, workspace, session, seq) },
                toolLookup = turnTools.associateBy { it.name }::get,
            )
            page.state { it.copy(turn = it.turn?.copy(step = "${kind.displayName} is thinking…")) }
            pollJob = scope.launch {
                while (true) {
                    delay(COMMAND_POLL_MS)
                    runCatching { driver.listRunningCommands(ep, remoteId) }.getOrNull()?.let { cmds -> update { it.copy(runningCommands = cmds) } }
                }
            }
            val listener = object : AgentTurnListener {
                override fun onReasoningDelta(full: String) { latestReasoning = full; page.live(workspace, session, latestReasoning, latestText) }
                override fun onTextDelta(full: String) { latestText = full; page.live(workspace, session, latestReasoning, latestText) }
                override fun onStep(summary: String) = page.state { it.copy(turn = it.turn?.copy(step = summary)) }
                override fun onToolCall(call: AssistantCall) {
                    if (call.kind == AssistantToolKind.Change && call.file != null) page.state { it.copy(turn = it.turn?.copy(changedFiles = true)) }
                    chats.appendToolCall(workspace, session, latestText, latestReasoning, call)
                    latestText = ""; latestReasoning = ""; page.refresh(workspace, session, recorded = true)
                }
                override fun onToolResult(result: AssistantResult) { chats.answer(workspace, session, result); page.refresh(workspace, session) }
                override fun onApprovalNeeded(action: AgentPendingAction) {
                    val tagged = action.copy(localSessionId = session)
                    attention?.add(tagged) ?: update { it.copy(pendingActions = it.pendingActions.filterNot { a -> a.id == tagged.id } + tagged) }
                }
                override fun onPermissionRequest(request: AgentPermissionRequest) {
                    if (questions == null) return onApprovalNeeded(AgentPermissionBridge.toPendingAction(request))
                    val id = request.id; attention?.claimItem(id); questionJobs.remove(id)?.cancel()
                    questionJobs[id] = scope.launch {
                        try {
                            val pending = AgentPermissionBridge.toPendingAction(request)
                            AgentPermissionBroker.resolve(request, wsObj, chats, page, questions, workspace, session, permissionSetting, assistantMode == AssistantMode.Plan, allowedReadPaths, approvalMutex) { dec, msg ->
                                runCatching { management.answerAttention(ep, pending, dec, message = msg) }
                            }
                        } finally { questionJobs.remove(id); attention?.releaseItem(id) }
                    }
                }
                override fun onQuestionNeeded(request: AgentQuestionRequest) {
                    if (questions == null) return onApprovalNeeded(request.action)
                    val id = request.action.id; attention?.claimQuestion(id); questionJobs.remove(id)?.cancel()
                    questionJobs[id] = scope.launch {
                        try {
                            val call = AssistantCall(id, "ask_user", "", request.action.title, AssistantToolKind.Read)
                            val payload = AgentQuestionBridge.toAttentionAnswer(request, questions.clarify(call, request.questions))
                            runCatching { management.answerAttention(ep, request.action, payload.decision, payload.message, payload.answer, payload.answers, payload.custom) }
                        } finally { questionJobs.remove(id); attention?.releaseQuestion(id) }
                    }
                }
                override fun onApprovalResolved(actionId: String) {
                    questionJobs.remove(actionId)?.cancel(); attention?.releaseQuestion(actionId)
                    attention?.resolve(actionId) ?: update { it.copy(pendingActions = it.pendingActions.filterNot { a -> a.id == actionId }) }
                }
                override fun onUsage(contextTokens: Long) = onUsage(ContextUsageSnapshot(contextTokens = contextTokens))
                override fun onUsage(usage: ContextUsageSnapshot) {
                    val key = ContextBudgetRules.usageKey(kind, session)
                    update { it.copy(sessionUsage = it.sessionUsage + (key to (it.sessionUsage[key]?.merge(usage) ?: usage))) }
                    usage.contextTokens?.takeIf { it > 0L }?.let { chats.used(workspace, session, it, kind.id); page.refresh(workspace, session) }
                }
                override fun onCompacted() {
                    val key = ContextBudgetRules.usageKey(kind, session)
                    update { s -> s.sessionUsage[key]?.let { prev -> s.copy(sessionUsage = s.sessionUsage + (key to prev.withoutContext())) } ?: s }
                    chats.used(workspace, session, null, kind.id); page.refresh(workspace, session)
                }
                override fun onSlashCommandsUpdated(commands: List<AgentSlashCommand>) = onSlashCommandsUpdated(kind, cwd, workspaceKey, commands)
                override fun onRunningCommands(commands: List<AgentRunningCommand>) = update { it.copy(runningCommands = commands) }
                override fun onComplete(finalText: String, reasoning: String) {
                    val replyText = finalText.ifBlank { latestText }; val replyReasoning = reasoning.ifBlank { latestReasoning }
                    if (replyText.isNotBlank() || replyReasoning.isNotBlank()) {
                        chats.append(workspace, session, AssistantMessage.Reply(replyText, emptyList(), replyReasoning))
                        page.refresh(workspace, session, recorded = true)
                    }
                }
                override fun onError(message: String) { failure = message }
            }
            if (mcpBridge != null) {
                mcpBridge.withActiveTurn(mcpTools, step, onPhoneUsed = { page.state { it.copy(turn = it.turn?.copy(onPhone = true)) } }) {
                    driver.runTurn(ep, req, listener)
                }
            } else {
                driver.runTurn(ep, req, listener)
            }
        } catch (_: CancellationException) {
            stopped = true
        } catch (failed: Throwable) {
            failure = failed.message ?: "${kind.displayName} stopped unexpectedly"
        } finally {
            withContext(NonCancellable) {
                pollJob?.cancel()
                questionJobs.keys.toList().forEach { id -> questionJobs.remove(id)?.cancel(); attention?.releaseQuestion(id) }
                questions?.clear(); assistantTools?.done()
                chats.close(workspace, session); page.clearLive()
                synchronized(runnerLock) { activeJob = null; activeTurn = null }
                attention?.clearForChat(kind, activeRemoteId)
                update { it.copy(runningCommands = emptyList()) }
                page.listed(workspace); page.refresh(workspace, session)
                val shown = page.current.let { it.opened && it.workspace == workspace && it.session == session }
                page.state { it.turnEnded().copy(failure = if (shown) failure else it.failure) }
                page.ended(workspace, session, failure, stopped, began, shown)
            }
            if (!stopped && !suppressDrain) drainNext(session)
        }
    }

    private fun drainNext(session: String) {
        val queued = ledger.snapshot().queued[session]?.firstOrNull() ?: return
        removeQueued(session, queued.id); send(queued.workspace, queued.session, queued.text, queued.attachments, queued.aloud)
    }
    private fun enqueueLocked(workspace: String?, session: String, input: String, files: List<String>, aloud: Boolean) {
        val item = AgentQueuedMessage(UUID.randomUUID().toString(), workspace, session, input, files, aloud)
        ledger.setQueued(session, ledger.snapshot().queued[session].orEmpty() + item); update { it.copy(queued = ledger.snapshot().queued) }
    }
    private fun removeQueued(session: String, queuedId: String): AgentQueuedMessage? {
        val list = ledger.snapshot().queued[session].orEmpty(); val found = list.firstOrNull { it.id == queuedId } ?: return null
        ledger.setQueued(session, list.filterNot { it.id == queuedId }); update { it.copy(queued = ledger.snapshot().queued) }; return found
    }
    companion object { private const val COMMAND_POLL_MS = 1_500L }
}
