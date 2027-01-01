package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.*
import dev.icode.mobile.data.assistant.tools.AssistantWorkspace
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.data.runtime.RuntimeLayout
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.*
import dev.icode.mobile.domain.notices.AssistantNotices
import dev.icode.mobile.domain.notices.NoticePlace
import java.io.File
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
    private val queue = AgentQueue(ledger, update)
    val handover = AgentHandover(chats, ledger, paths)

    /** Which of the queued messages may be sent once the turn in hand is over. */
    @Volatile private var mayFollow: (AgentQueuedMessage) -> Boolean = { true }
    val isRunning: Boolean get() = synchronized(runnerLock) { activeJob?.isActive == true }
    fun send(workspace: String?, session: String, input: String, attachmentLocations: List<String>, aloud: Boolean): Boolean {
        val kind = stateHolder.current.codingAgents.activeAgent ?: return false
        val driver = drivers[kind] ?: return false
        synchronized(runnerLock) {
            if (activeJob?.isActive == true) {
                val inv = SlashCommandRules.parseInvocation(input, stateHolder.current.codingAgents.slashCommands[kind].orEmpty())
                if (inv is SlashInvocation.Agent && inv.command.name.equals("stop", true)) { stop(); return true }
                queue.add(workspace, session, input, attachmentLocations, aloud); return true
            }
            mayFollow = { true }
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
            mayFollow = { true }
            activeJob = scope.launch { execute(kind, driver, workspace, session, previous.text, emptyList(), false, previous.attachments) }
        }
        return true
    }
    fun steer(workspace: String?, session: String, queuedId: String) {
        val kind = stateHolder.current.codingAgents.activeAgent ?: return
        val driver = drivers[kind] ?: return
        val next = queue.take(session, queuedId) ?: return
        scope.launch {
            val prev = synchronized(runnerLock) { mayFollow = { false }; activeJob to activeTurn }
            val ep = (host.state.value as? AgentdState.Running)?.endpoint
            if (ep != null && prev.second != null) runCatching { drivers[prev.second!!.kind]?.abortTurn(ep, prev.second!!.remoteId) }
            prev.first?.cancelAndJoin()
            synchronized(runnerLock) { mayFollow = { true }; activeJob = scope.launch { execute(kind, driver, next.workspace ?: workspace, session, next.text, next.attachments, next.aloud) } }
        }
    }
    fun cancelQueued(session: String, queuedId: String) { queue.take(session, queuedId) }
    fun compact(workspace: String?, session: String): Boolean {
        val kind = stateHolder.current.codingAgents.activeAgent ?: return false
        return if (kind.capabilities.supportsCompaction) send(workspace, session, "/compact", emptyList(), false) else true
    }
    fun stop() {
        val (job, turn) = synchronized(runnerLock) {
            val turn = activeTurn
            mayFollow = { it.session != turn?.session }
            activeJob to turn
        }
        if (turn != null) scope.launch {
            val ep = (host.state.value as? AgentdState.Running)?.endpoint ?: return@launch
            drivers[turn.kind]?.abortTurn(ep, turn.remoteId)
        }
        job?.cancel()
    }
    suspend fun stopIn(workspace: String) {
        val job = synchronized(runnerLock) { if (activeTurn?.workspace != workspace) return; mayFollow = { it.workspace != workspace }; activeJob }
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
        var activeRemoteId = ""; var answeredBy: String? = null; var latestText = ""; var latestReasoning = ""; var pollJob: Job? = null
        val questionJobs = ConcurrentHashMap<String, Job>()

        try {
            val resolved = if (prepared.isNotEmpty() || attachmentLocations.isEmpty() || attachments == null) prepared
            else {
                val ws = AssistantWorkspace(workspace?.let(::File), paths)
                val model = AssistantModel(id = kind.id, images = true, documents = true, known = true)
                attachments.read(ws, attachmentLocations, model) { bytes, ext -> chats.keep(workspace, session, bytes, ext) }
            }
            chats.append(workspace, session, AssistantMessage.User(input, resolved))
            page.listed(workspace)
            page.state {
                val shown = if (it.opened && it.workspace == workspace && it.session == null) session else it.session
                it.copy(turn = AssistantTurn(workspace, workspaceName, session, "Starting ${kind.displayName}…", aloud = aloud), session = shown, failure = null)
            }
            // After it: a new chat's page knows only now that it shows this one.
            page.refresh(workspace, session)
            val ep = host.ensureRunning()
            update { it.copy(hostRunning = true, hostError = null) }
            runCatching { management.createTurnCheckpoint(ep, cwd, "$session-$began", input) }
            val state = stateHolder.current.codingAgents
            val workspaceKey = workspace.orEmpty()
            val activeModel = state.modelOf(kind)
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

            val opened = handover.open(driver, ep, cwd, workspace, session)
            val remoteId = opened.remoteId
            activeRemoteId = remoteId
            if (opened.lost) page.tell(AssistantNotices.agentStartedAgain(kind.displayName, NoticePlace(workspaceName, workspace)))
            synchronized(runnerLock) { activeTurn = ActiveTurn(kind, workspace, session, remoteId) }

            val superpowers = if (mcpEnabled) AgentMcpBridge.filterSuperpowerTools(turnTools) else emptyList()
            val promptText = AgentExecutionPolicy.composePrompt(input, resolved, opened.isNew, policy(), superpowers, slash, opened.unseen)
            // A command goes alone: what the agent has not seen then comes with the next message.
            answeredBy = remoteId.takeIf { slash == null || opened.unseen == null }
            val effectivePerm = AssistantPermissions.effective(permissionSetting(), chats.allowedInWorkspace(workspace, session), workspace != null)
            val allowedReadPaths = resolved.mapNotNull { it.file?.let(paths::guestOf) }.toSet() + handover.fileOf(session)
            val approvalMutex = Mutex()
            val req = TurnRequest(
                sessionId = remoteId, cwd = cwd, prompt = promptText, modelId = state.selectedModel[kind],
                mode = state.selectedMode[kind], effort = state.selectedEffort[kind], lastSeq = opened.lastSeq,
                attachments = resolved.filter { it.kind == AssistantAttachmentKind.Image },
                textAttachments = resolved.filter { it.kind == AssistantAttachmentKind.Text },
                slashCommand = slash?.command, slashArgs = slash?.args.orEmpty(),
                permission = effectivePerm, workspaceGuestPath = workspace?.let { paths.guestOf(it) },
                onSeq = { seq -> ledger.updateSeq(kind, workspace, session, seq) },
                toolLookup = turnTools.associateBy { it.name }::get,
            )
            val thinking = "${kind.displayName} is thinking…"
            page.state { it.copy(turn = it.turn?.at(thinking)) }
            pollJob = scope.launch {
                while (true) {
                    delay(COMMAND_POLL_MS)
                    runCatching { driver.listRunningCommands(ep, remoteId) }.getOrNull()?.let { cmds -> update { it.copy(runningCommands = cmds) } }
                }
            }
            val listener = object : AgentTurnListener {
                override fun onReasoningDelta(full: String) { latestReasoning = full; page.live(workspace, session, latestReasoning, latestText, thinking) }
                override fun onTextDelta(full: String) { latestText = full; page.live(workspace, session, latestReasoning, latestText, thinking) }
                override fun onStep(summary: String) = page.state { it.copy(turn = it.turn?.at(summary)) }
                override fun onWaiting(millis: Long?, step: (Long) -> String) = page.waits(millis, thinking, step)
                override fun onToolCall(call: AssistantCall) {
                    val changes = call.kind == AssistantToolKind.Change && call.file != null
                    page.state { it.copy(turn = it.turn?.calling(call)?.copy(changedFiles = it.turn.changedFiles || changes)) }
                    chats.appendToolCall(workspace, session, latestText, latestReasoning, call)
                    latestText = ""; latestReasoning = ""; page.refresh(workspace, session, recorded = true)
                }
                override fun onToolResult(result: AssistantResult) {
                    chats.answer(workspace, session, result); page.refresh(workspace, session)
                    page.state { it.copy(turn = it.turn?.answered(result.callId, thinking)?.copy(changedFiles = it.turn.changedFiles || result.changes != null)) }
                }
                override fun onApprovalNeeded(action: AgentPendingAction) {
                    val tagged = action.copy(localSessionId = session, workspace = workspace)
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
                override fun onStopped() { stopped = true }
            }
            if (mcpBridge == null) driver.runTurn(ep, req, listener)
            else mcpBridge.withActiveTurn(mcpTools, step, onPhoneUsed = { page.state { it.copy(turn = it.turn?.copy(onPhone = true)) } }) { driver.runTurn(ep, req, listener) }
        } catch (_: CancellationException) {
            stopped = true
        } catch (failed: Throwable) {
            failure = failed.message ?: "${kind.displayName} stopped unexpectedly"
        } finally {
            withContext(NonCancellable) {
                pollJob?.cancel()
                questionJobs.keys.toList().forEach { id -> questionJobs.remove(id)?.cancel(); attention?.releaseQuestion(id) }
                questions?.clear(); assistantTools?.done()
                chats.close(workspace, session, page.current.turn?.calls?.keys, answeredBy); page.clearLive()
                synchronized(runnerLock) { activeJob = null; activeTurn = null }
                attention?.clearForChat(kind, activeRemoteId)
                update { it.copy(runningCommands = emptyList()) }
                page.listed(workspace); page.refresh(workspace, session)
                page.ended(workspace, session, failure, stopped, began)
            }
            if (stateHolder.current.codingAgents.activeAgent != null) queue.next(session, stopped, mayFollow)?.let { send(it.workspace, it.session, it.text, it.attachments, it.aloud) }
        }
    }

    companion object { private const val COMMAND_POLL_MS = 1_500L }
}
