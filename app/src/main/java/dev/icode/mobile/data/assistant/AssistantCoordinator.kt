package dev.icode.mobile.data.assistant

import android.content.Context
import android.os.Environment
import dev.icode.mobile.data.agents.AgentSessionLedger
import dev.icode.mobile.data.agents.CodingAgentsCoordinator
import dev.icode.mobile.data.assistant.engine.NativeAssistantEngine
import dev.icode.mobile.data.assistant.mcp.McpServers
import dev.icode.mobile.data.assistant.mcp.mcpServerCapability
import dev.icode.mobile.data.assistant.tools.AssistantToolbox
import dev.icode.mobile.data.assistant.tools.AssistantWorkspace
import dev.icode.mobile.data.capabilities.BackendCapabilities
import dev.icode.mobile.data.git.CliGitService
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.data.workspace.WorkspaceFileSource
import dev.icode.mobile.data.workspace.WorkspaceRoot
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AssistantChoice
import dev.icode.mobile.domain.AssistantExports
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantPause
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantSession
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CommitMessageIntent
import dev.icode.mobile.domain.ICodeEffect
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.McpIntent
import dev.icode.mobile.domain.ModelChoices
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.notices.AssistantNotices
import dev.icode.mobile.domain.notices.NoticePlace
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * The assistant (docs/assistant-and-mcp.md): its intents, its settings, and its workspaces'
 * lifecycle. The page shows ([AssistantPage]), the turns work ([AssistantTurns]); settings and
 * [AssistantChats] are its stores, and [AssistantEngine] answers.
 */
internal class AssistantCoordinator(
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    private val engine: AssistantEngine,
    private val providers: AssistantProviderStore,
    private val chats: AssistantChats,
    tools: (AssistantWorkspace, chat: String, step: AssistantStep) -> List<AssistantTool>,
    private val activeRoot: () -> String?,
    describe: (String) -> WorkspaceRoot,
    paths: GuestPaths,
    attachments: (openText: (String) -> String?) -> AssistantAttachments,
    git: suspend (workspace: String, arguments: List<String>) -> CliGitService.CommandResult,
    storageAccess: () -> Boolean,
    private val mcp: McpServers? = null,
    private val forget: suspend (workspace: String?, chat: String) -> Unit = { _, _ -> },
    private val openTab: suspend (workspace: String?, chat: String) -> String = { _, _ -> error("No terminal") },
    private val phoneSnapshot: suspend () -> String = { "" },
    capabilities: (AssistantProviders) -> BackendCapabilities = { BackendCapabilities.Empty },
    policy: () -> AgentPolicy = { AgentPolicy() },
    private val codingAgents: CodingAgentsCoordinator? = null,
    private val page: AssistantPage = AssistantPage(stateHolder, scope, chats),
    private val questions: AssistantQuestions = AssistantQuestions(page),
    private val settings: AssistantProviders = AssistantProviders(stateHolder, scope, engine, providers, page),
    private val sharedTools: AssistantTools = AssistantTools.of(tools, mcp, phoneSnapshot, capabilities(settings)),
) {
    private val commitMessages = AssistantCommitMessages(
        scope, engine, providers, { ModelChoices.commitWriter(settings.settings(), stateHolder.current.codingAgents) },
        { kind, model, prompt -> checkNotNull(codingAgents).single.ask(kind, model, prompt) }, page, git,
    )
    private val turns = AssistantTurns(
        page, scope, engine, providers, settings::settings, chats, sharedTools, describe, paths,
        attachments { location -> stateHolder.current.openDocuments.firstOrNull { it.location == location }?.text },
        storageAccess, questions, policy,
    )

    /**
     * The intents in the order they were made: "New chat" then Send is never sent in the chat before.
     * Nothing here waits on a turn — a turn is its own job — so Stop and an answer are never held up.
     */
    private val intents = Channel<ICodeIntent.AssistantIntent>(Channel.UNLIMITED)

    /** The settings and the engine's catalogue, read once the backend starts; then the intents, in order. */
    fun start() {
        scope.launch {
            val catalogue = engine.catalogue
            settings.shown()
            page.state { it.copy(catalogue = catalogue) }
            mcp?.start()
            for (intent in intents) apply(intent)
        }
    }

    /** In its turn; but the provider a page is opened for at once, as the page is drawn at once. MCP keeps an order of its own. */
    fun handle(intent: ICodeIntent.AssistantIntent) {
        if (page.handlePrefill(intent)) return else if (intent is McpIntent) mcp?.handle(intent) else if (intent is ICodeIntent.EditAssistantProvider) settings.edit(intent) else intents.trySend(intent)
    }
    fun onForeground() { codingAgents?.onForeground() }
    fun permissionResolved(permission: SystemPermission, granted: Boolean) = questions.resolvePermission(permission, granted)

    private suspend fun apply(intent: ICodeIntent.AssistantIntent) {
        when (intent) {
            is ICodeIntent.OpenAssistant -> { page.show(if (intent.inWorkspace) activeRoot() ?: page.current.workspace else null, turns.running); codingAgents?.onWorkspaceOpened(page.current.workspace); mcp?.handle(McpIntent.Connect) }
            is ICodeIntent.OpenAssistantPlace -> { page.show(intent.workspace, turns.running); codingAgents?.onWorkspaceOpened(page.current.workspace); mcp?.handle(McpIntent.Connect) }
            is ICodeIntent.OpenAssistantSession -> if (page.current.opened) page.display(page.current.workspace, intent.id)
            is ICodeIntent.DeleteAssistantSession -> delete(intent.id)
            is ICodeIntent.RenameAssistantSession -> rename(intent.id, intent.title)
            is ICodeIntent.DuplicateAssistantSession -> duplicate(intent.id)
            is ICodeIntent.ExportAssistantSession -> export(intent.id)
            ICodeIntent.NewAssistantChat -> page.display(here(), null)
            is ICodeIntent.SendAssistantMessage -> send(intent.text, intent.attachments, intent.aloud)
            ICodeIntent.StopAssistant -> { turns.stop(); codingAgents?.stopActiveTurn() }
            is CodingAgentIntent -> codingAgents?.handle(intent)
            is ICodeIntent.AnswerAssistant -> questions.answer(intent.callId, intent.answer)
            is ICodeIntent.ReplyAssistant -> questions.reply(intent.callId, intent.reply)
            ICodeIntent.ContinueAssistant -> questions.resume()
            ICodeIntent.DeclineAssistantPause -> questions.declinePause()
            ICodeIntent.CompactAssistantChat -> compact()
            ICodeIntent.OpenAssistantTerminal -> openTerminal()
            ICodeIntent.RetryAssistantMessage -> retry()
            ICodeIntent.TakeBackAssistantMessage -> takeBack()
            is ICodeIntent.DeleteAssistantMessage -> deleteMessage(intent.entryKey)
            is ICodeIntent.ChooseAssistantModel -> settings.choose(AssistantChoice(intent.provider, intent.model))
            is ICodeIntent.ChooseAssistantEffort -> settings.remember { providers.chooseEffort(intent.effort) }
            is ICodeIntent.ChooseAssistantMode -> settings.remember { providers.chooseMode(intent.mode) }
            is ICodeIntent.SetAssistantPermission -> setPermission(intent)
            is ICodeIntent.SaveAssistantProvider -> settings.save(intent)
            is ICodeIntent.RemoveAssistantProvider -> settings.remove(intent.id)
            is ICodeIntent.ListAssistantModels -> settings.list(intent)
            is CommitMessageIntent -> commitMessages.handle(intent, activeRoot())
            is ICodeIntent.ChooseCommitModel -> settings.remember { providers.chooseCommitModel(intent.choice) }
            is ICodeIntent.EditAssistantProvider, is ICodeIntent.PrefillAssistant, ICodeIntent.AssistantPrefillTaken, is McpIntent -> Unit // Never in the queue: see [handle].
        }
    }

    /**
     * A workspace was renamed or moved: its chats follow it (the lifecycle's hook). The lifecycle
     * refuses while the assistant works there ([dev.icode.mobile.data.workspace.WorkspaceUsage]); a
     * turn started since that check is stopped, and its chat saved, before the chats move.
     */
    suspend fun workspaceMoved(from: String, to: String) {
        turns.stopIn(from); codingAgents?.stopIn(from)
        chats.moved(from, to); codingAgents?.workspaceMoved(from, to)
        if (page.current.workspace == from) page.display(to, page.current.session)
    }
    suspend fun workspaceForgotten(location: String) {
        turns.stopIn(location); codingAgents?.stopIn(location)
        chats.forgotten(location); codingAgents?.workspaceForgotten(location)
        page.forgotten(location)
    }

    private fun send(text: String, attachments: List<String>, aloud: Boolean) {
        // A photo alone is a message, as it is in any chat; nothing at all is not.
        val input = text.trim()
        if (input.isEmpty() && attachments.isEmpty()) return
        val shown = page.current
        val workspace = here()
        val session = shown.session?.takeIf { shown.opened && shown.workspace == workspace } ?: chats.newSession()
        // Sent while the turn there asks its questions: the reply, not a new turn refused as working.
        if (attachments.isEmpty() && questions.replyWith(workspace, session, input)) return
        val aloudTurn = stateHolder.current.voice.live.active || stateHolder.current.voice.spoken.speaks(aloud)
        if (codingAgents?.sendTurn(workspace, session, input, attachments, aloudTurn) == true) return
        turns.send(workspace, session, input, attachments, aloudTurn)
    }

    /** Records a completed native Realtime voice exchange into the active chat history (#67). */
    fun recordVoiceExchange(userText: String, assistantText: String) { scope.launch {
        val ws = here(); val s = page.current.let { it.session?.takeIf { _ -> it.opened && it.workspace == ws } } ?: chats.newSession()
        if (userText.isNotBlank()) chats.append(ws, s, AssistantMessage.User(userText.trim()))
        if (assistantText.isNotBlank()) chats.append(ws, s, AssistantMessage.Reply(assistantText.trim()))
        page.display(ws, s)
    } }

    private fun here(): String? = if (page.current.opened) page.current.workspace else activeRoot()
    private fun openTerminal() {
        val workspace = here()
        val session = page.current.session?.takeIf { page.current.opened && page.current.workspace == workspace } ?: chats.newSession().also { page.display(workspace, it) }
        scope.launch {
            runCatching { openTab(workspace, session) }
                .onSuccess { id -> page.state { if (it.opened && it.workspace == workspace && it.session == session) it.copy(tab = id) else it } }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    page.tell(AssistantNotices.terminalNotOpened(error.message ?: error.javaClass.simpleName))
                }
        }
    }

    /** The mode chosen in the chip: the setting, and the chat shown's, whose own answers it replaces. */
    private fun setPermission(intent: ICodeIntent.SetAssistantPermission) {
        settings.remember { providers.setPermission(intent.permission) }
        val shown = page.current
        if (shown.opened && shown.session != null) {
            chats.forgetAnswers(shown.workspace, shown.session)
            page.refresh(shown.workspace, shown.session)
        }
    }

    private fun retry() {
        if (!page.current.opened) return
        val ws = page.current.workspace; val s = page.current.session ?: return
        if (chats.of(ws, s).messages.lastOrNull() !is AssistantMessage.User) return page.tell(AssistantNotices.nothingToSendAgain())
        if (codingAgents?.retry(ws, s) == true) return
        turns.retry(ws, s)
    }
    private fun takeBack() {
        val s = page.current.session?.takeIf { page.current.opened && turns.running == null } ?: return
        val ws = page.current.workspace
        chats.takeBack(ws, s) ?: return
        page.state { it.withoutFailure() }
        if (chats.of(ws, s).messages.isEmpty()) page.display(ws, null) else page.refresh(ws, s)
        page.listed(ws)
    }
    private fun compact() {
        if (!page.current.opened) return
        val ws = page.current.workspace; val s = page.current.session ?: return
        if (codingAgents?.compact(ws, s) == true) return
        if (AssistantRules.forModel(chats.of(ws, s).messages).messages.isEmpty()) return page.tell(AssistantNotices.nothingToCompact())
        turns.compact(ws, s)
    }

    private fun delete(session: String) {
        if (!page.current.opened) return
        val workspace = page.current.workspace
        if (turns.running == (workspace to session)) return page.tell(AssistantNotices.stopFirst(NoticePlace(AssistantPlace.name(workspace), workspace)))
        chats.delete(workspace, session); codingAgents?.sessionDeleted(workspace, session)
        scope.launch { forget(workspace, session) }
        if (page.current.session == session) page.display(workspace, null) else page.listed(workspace)
    }
    private fun rename(session: String, title: String) { if (page.current.opened && chats.rename(page.current.workspace, session, title) != null) page.listed(page.current.workspace) }
    private fun duplicate(session: String) { if (page.current.opened) chats.duplicate(page.current.workspace, session)?.let { page.display(page.current.workspace, it.id) } }

    private fun deleteMessage(entryKey: String) {
        val session = page.current.session?.takeIf { page.current.opened && turns.running == null } ?: return
        val workspace = page.current.workspace
        if (!chats.deleteMessage(workspace, session, entryKey)) return
        page.state { it.withoutFailure() }
        if (chats.of(workspace, session).messages.isEmpty()) page.display(workspace, null) else page.refresh(workspace, session)
        page.listed(workspace)
    }

    /** One chat, shared as its transcript: the user's words, the answers, the steps and their output. */
    private fun export(session: String) {
        if (!page.current.opened) return
        val workspace = page.current.workspace
        val chat = chats.of(workspace, session)
        if (chat.messages.isEmpty()) return page.tell(AssistantNotices.nothingToShare())
        val listed = page.current.sessions.firstOrNull { it.id == session }
        val title = listed?.title ?: AssistantRules.sessionTitle(chat.messages.firstNotNullOfOrNull { it as? AssistantMessage.User }?.text.orEmpty())
        scope.launch { stateHolder.emit(ICodeEffect.ShareChat(title, AssistantExports.transcript(AssistantSession(session, title, listed?.updatedAt ?: 0L), AssistantPlace.name(workspace), chat.messages))) }
    }

    companion object {
        fun create(
            context: Context,
            icode: ICodeStateHolder,
            scope: CoroutineScope,
            toolbox: AssistantToolbox,
            activeRoot: () -> String?,
            source: WorkspaceFileSource,
            paths: GuestPaths,
            git: CliGitService,
        ): AssistantCoordinator {
            val dir = File(context.applicationContext.filesDir, "assistant")
            val chats = AssistantChats(AssistantChatStore(File(dir, "chats")))
            val page = AssistantPage(icode, scope, chats, context.applicationContext::offline)
            val providerStore = SharedPreferencesAssistantProviderStore(context)
            val attach = { openText: (String) -> String? ->
                AssistantAttachments(ContentResolverPhoneFiles(context.applicationContext.contentResolver), AssistantImages::prepare, openText) { source.readDocument(it).text }
            }
            val openText: (String) -> String? = { loc -> icode.current.openDocuments.firstOrNull { it.location == loc }?.text }
            val questions = AssistantQuestions(page)
            val engine = NativeAssistantEngine.create()
            var agentsRef: CodingAgentsCoordinator? = null
            val settings = AssistantProviders(icode, scope, engine, providerStore, page) { saved, removed -> agentsRef?.onIcodeProvidersChanged(saved, removed) }
            val mcp = McpServers.create(context, icode, scope, toolbox.execution, toolbox.runtimeInstalled, activeRoot)
            val baseCaps = toolbox.capabilities + assistantProviderCapability(settings)
            val allCaps = baseCaps + mcpServerCapability(mcp)
            val assistantTools = AssistantTools.of(toolbox::forWorkspace, mcp, toolbox::initialPhoneContext, baseCaps)
            val turnTools: (String?, String, AssistantStep) -> List<AssistantTool> = { ws, s, st ->
                val w = AssistantWorkspace(ws?.let(::File), paths); toolbox.forWorkspace(w, s, st) + allCaps.toolsFor(w, s, st)
            }
            val agents = CodingAgentsCoordinator(
                toolbox.execution.agentd, icode, scope, chats, page, paths, AgentSessionLedger(File(dir, "agent-sessions.json")),
                providerStore, attach(openText), turnTools, { why -> questions.pause(AssistantPause(AssistantPause.Kind.HandOver, why), "Working…") },
                toolbox.policy::current, assistantTools = assistantTools, questions = questions, storageAccess = Environment::isExternalStorageManager,
            ).also { agentsRef = it }
            return AssistantCoordinator(
                icode, scope, engine, providerStore, chats, toolbox::forWorkspace, activeRoot, source::describeRoot, paths,
                attachments = attach, git = { ws, args -> git.run(ws, args) }, storageAccess = Environment::isExternalStorageManager,
                mcp = mcp, forget = toolbox::forget, openTab = toolbox::openTab, phoneSnapshot = toolbox::initialPhoneContext,
                capabilities = { baseCaps }, policy = toolbox.policy::current, codingAgents = agents, page = page, questions = questions,
                settings = settings, sharedTools = assistantTools,
            )
        }
    }
}
