package dev.icode.mobile.data.workspace

import android.content.Context
import com.termux.terminal.TerminalSession
import dev.icode.mobile.data.assistant.AgentPolicyCoordinator
import dev.icode.mobile.data.assistant.AssistantCoordinator
import dev.icode.mobile.data.assistant.tools.AssistantToolbox
import dev.icode.mobile.data.files.FileChangeLog
import dev.icode.mobile.data.files.FileOperationsCoordinator
import dev.icode.mobile.data.git.CliGitService
import dev.icode.mobile.data.git.GitAuthCoordinator
import dev.icode.mobile.data.git.GitAuthenticator
import dev.icode.mobile.data.git.GitConflictCoordinator
import dev.icode.mobile.data.git.GitCredentialStore
import dev.icode.mobile.data.git.GitHistoryCoordinator
import dev.icode.mobile.data.git.GitRepositoryClient
import dev.icode.mobile.data.git.GitTransferCoordinator
import dev.icode.mobile.data.git.GitTransferLedger
import dev.icode.mobile.data.git.GitIgnoreCache
import dev.icode.mobile.data.git.GitWorkspaceCoordinator
import dev.icode.mobile.data.language.LanguageServices
import dev.icode.mobile.data.notices.NoticeBoard
import dev.icode.mobile.data.phone.PhoneCoordinator
import dev.icode.mobile.data.run.RunCoordinator
import dev.icode.mobile.data.runtime.RuntimeCoordinator
import dev.icode.mobile.data.runtime.RuntimeExecution
import dev.icode.mobile.data.runtime.RuntimeLayout
import dev.icode.mobile.data.runtime.RuntimeToolsCoordinator
import dev.icode.mobile.data.runtime.TerminalCoordinator
import dev.icode.mobile.data.runtime.TerminalSessionManager
import dev.icode.mobile.data.search.RipgrepService
import dev.icode.mobile.data.search.SearchCoordinator
import dev.icode.mobile.data.settings.AndroidWorkspacePreferencesRepository
import dev.icode.mobile.data.setup.SetupCoordinator
import dev.icode.mobile.data.setup.SetupStore
import dev.icode.mobile.data.setup.phoneNetwork
import dev.icode.mobile.data.storage.PhoneStorage
import dev.icode.mobile.data.storage.WorkspaceStaging
import dev.icode.mobile.data.system.AndroidSystemAccess
import dev.icode.mobile.data.tasks.BackgroundWork
import dev.icode.mobile.data.tasks.TaskRunner
import dev.icode.mobile.data.voice.VoiceCoordinator
import dev.icode.mobile.data.voice.live.LiveAssistantBridge
import dev.icode.mobile.data.web.WebCoordinator
import dev.icode.mobile.domain.AgentPolicyIntent
import dev.icode.mobile.domain.BackgroundWorkRules
import dev.icode.mobile.domain.BusyAction
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.GitAuthWorkIntent
import dev.icode.mobile.domain.GitHistoryIntent
import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.GpgIntent
import dev.icode.mobile.domain.ICodeEffect
import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.LanguageIntent
import dev.icode.mobile.domain.NoticeIntent
import dev.icode.mobile.domain.PhoneIntent
import dev.icode.mobile.domain.RuntimeInstallReason
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.StageLineChange
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.WebIntent
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/** The iCode app's backend: one per process ([ICodeProcess]), so its work outlives every screen. */
class AndroidICodeGateway internal constructor(context: Context) : ICodeGateway {
    private val stateHolder = ICodeStateHolder()
    private val appContext = context.applicationContext
    private val store: WorkspaceStore = SharedPreferencesWorkspaceStore(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val actions = ActionTracker(stateHolder, scope)
    private val runtimeLayout = RuntimeLayout(appContext)
    internal val execution = RuntimeExecution(runtimeLayout, scope, stateHolder)
    private val source = WorkspaceFileSource(runtimeLayout.paths)
    private val settings = AndroidWorkspacePreferencesRepository(appContext)
    /** The runtime's tools, one apt run at a time: Git, the SSH client and search install through it. */
    private val runtimeTools = RuntimeToolsCoordinator(stateHolder, scope, runtimeLayout, appContext)
    private val gitCli = CliGitService(runtimeLayout, runtimeTools.installer)
    private val git = GitRepositoryClient(gitCli)
    private val authenticator = GitAuthenticator(runtimeLayout, gitCli, runtimeTools.installer, GitCredentialStore(appContext))
    private val terminals = TerminalSessionManager.get(appContext)
    private val terminal: TerminalCoordinator = TerminalCoordinator(
        stateHolder, terminals, runtimeInstalled = { runtimeLayout.isInstalled }, activeRoot = { session.activeRoot },
        openWorkspaceTerminal = { location -> session.open(location, persist = true, openTerminal = true) },
        workspaceChanged = { session.requestRefresh(rebuildIndex = true) }, rootfs = { runtimeLayout.rootfs },
    )
    /** The website: never on the editing path; offline it changes nothing (PRIVACY.md). */
    private val web = WebCoordinator(appContext, stateHolder, scope)
    private val notices = NoticeBoard(appContext, stateHolder, terminals.screenVisible)
    /** Something runs in the runtime that rebuilding it, or clearing the cache PRoot works in, would break. */
    private val runtimeBusy = { terminals.hasRunningSessions() || languages.hasActiveProcesses() || execution.processes.anyRunning() || execution.agentd.isRunning }
    private val languages: LanguageServices = LanguageServices.create(appContext, stateHolder, scope, runtimeLayout, source, settings, { session.activeRoot },
        editOpen = { location, text -> documents.updateText(ICodeIntent.UpdateDocumentText(location, text)) }, changed = { session.requestRefresh(rebuildIndex = true) }, typeInTerminal = terminal::type, openPlace = { loc, line, col -> dispatch(ICodeIntent.OpenFile(loc, line, col)) })
    private val runtime: RuntimeCoordinator = RuntimeCoordinator(appContext, stateHolder, scope, runtimeLayout, AndroidSystemAccess(appContext), sessionsRunning = runtimeBusy)
    /** Phone storage, the file explorer's Shared place (docs/workspaces-and-files.md). */
    private val phoneStorage = PhoneStorage.of()
    private val library: WorkspaceLibraryCoordinator = WorkspaceLibraryCoordinator(
        appContext, stateHolder, scope, source, store, runtimeLayout, phoneStorage,
        branchOf = git::branchOf,
        tasksRunning = { runtimeBusy() || runtime.installing || stateHolder.current.gitOperation is GitOperationState.Running },
    )
    private val ignoreCache = GitIgnoreCache(git)
    private val tree = WorkspaceTree(stateHolder, source, store = store, ignoredFor = ignoreCache::ignoredFor)
    private val gitWorkspace = GitWorkspaceCoordinator(stateHolder, scope, git, tree, { session.activeRoot }, library::workspaces, { gitAuth.refresh() }, ignoreCache)
    private val gitHistory = GitHistoryCoordinator(stateHolder, scope, git) { session.activeRoot }
    private val transferLedger = GitTransferLedger(appContext)
    private val interruptedTransfer = transferLedger.takeInterrupted() // before any transfer can start, or it would report that one
    private val gitConflicts: GitConflictCoordinator = GitConflictCoordinator(
        stateHolder,
        WorkspaceConflictFiles(stateHolder, source) { documents.reconcileWithDisk() },
        activeRoot = { session.activeRoot },
        act = gitWorkspace::act, stage = { workspace, path -> git.markResolved(workspace, path) }, refresh = { gitWorkspace.refreshActive() },
    )
    private val gitTransfers: GitTransferCoordinator = GitTransferCoordinator(
        stateHolder, scope, git, runtimeLayout.workspaces,
        activeRoot = { session.activeRoot },
        withCredentials = { block -> authenticator.withHttpsCredentials(block) },
        // A transfer runs outside the lock; what it changes afterwards takes it.
        refresh = { workspace -> stateHolder.mutations.withLock { gitWorkspace.refresh(workspace) } },
        cloned = { location -> stateHolder.mutations.withLock { follower.refresh(listOf(location)) } },
        commit = { message -> stateHolder.mutations.withLock { gitWorkspace.commit(message, quiet = true) } },
        ledger = transferLedger,
    )
    private val gitAuth: GitAuthCoordinator = GitAuthCoordinator(
        stateHolder, git, authenticator,
        activeRoot = { session.activeRoot }, actInRepository = gitWorkspace::act, refreshRepository = { root -> gitWorkspace.refresh(root) },
    )
    /** Long operations: their own jobs, off the mutation lock (docs/runtime-and-terminal.md). */
    private val tasks = TaskRunner(stateHolder, scope)
    /** One ripgrep, for Search and the assistant: one install, one cooldown after a failed one. */
    private val ripgrep = RipgrepService(runtimeLayout, runtimeTools.installer)
    private val search: SearchCoordinator = SearchCoordinator(stateHolder, scope, ripgrep) { session.activeRoot }
    private val recovery: DocumentRecoveryCoordinator =
        DocumentRecoveryCoordinator(stateHolder, scope, DocumentDraftStore(File(appContext.filesDir, "document-drafts"))) { location -> documents.sourceOf(location) }
    private val documents: DocumentSessionCoordinator = DocumentSessionCoordinator(
        stateHolder, source, recovery, library.shortcuts, runtimeLayout.paths, activeRoot = { session.activeRoot }, onSaved = { gitWorkspace.scheduleRefresh(); languages.documents.saved(it) },
    )
    private val session: WorkspaceSessionCoordinator = WorkspaceSessionCoordinator(
        stateHolder, scope, source, tree, library, documents, recovery, gitWorkspace, search, terminal, languages,
    )
    /** What may change now, asked the same way by the lifecycle and the Explorer's items. */
    private val usage = WorkspaceUsage(stateHolder, documents::blockingEdits)
    private val changes: FileChangeLog = FileChangeLog(stateHolder) { steps -> files.follow(steps) }
    private val lifecycle = WorkspaceLifecycleCoordinator(
        stateHolder, source, library, session, usage, changes, documents::open,
        moveSettings = { from, to -> settings.moveWorkspace(from, to).also { assistant.workspaceMoved(from, to); execution.processes.workspaceMoved(from, to); runs.workspaceMoved(from, to) } },
        forgetSettings = { location -> settings.forgetWorkspace(location).also { assistant.workspaceForgotten(location); execution.processes.workspaceForgotten(location); runs.workspaceForgotten(location) } },
    )
    private val follower = FileChangeFollower(
        stateHolder, source, documents, tree, library, lifecycle,
        activeRoot = { session.activeRoot }, refreshWorkspaceState = { root -> gitWorkspace.refresh(root) }, reindex = { root -> search.workspaceChanged(root) },
    )
    /** The explorers' operations (docs/workspaces-and-files.md): each a task, the question it asks answered off the lock. */
    private val files: FileOperationsCoordinator = FileOperationsCoordinator.create(appContext, stateHolder, scope, tasks, runtimeLayout, phoneStorage, git, usage, follower, changes, library.shortcuts)
    private val items = WorkspaceItemsCoordinator(stateHolder, source, documents, usage, lifecycle, files.places, runtimeLayout.paths, follower, changes) { session.activeRoot }
    /** The Terminal panel's Run tab (docs/runtime-and-terminal.md): Android apps and saved commands, for the tab and the assistant. */
    private val runs = RunCoordinator(stateHolder, scope, runtimeLayout, execution, appContext)
    /** Phone control and voice (docs/voice-and-phone-control.md): the accessibility service, Shizuku, the bubble; the microphone, spoken answers. */
    private val policy = AgentPolicyCoordinator(appContext, stateHolder)
    private val phone = PhoneCoordinator(appContext, stateHolder, scope) { policy.current.phoneBatch }
    private val voice: VoiceCoordinator = VoiceCoordinator(appContext, stateHolder, scope, LiveAssistantBridge(::sendLiveVoice, ::stopLiveVoice, ::dispatch, ::recordLiveVoice))
    /** iCode's assistant (docs/assistant-and-mcp.md): its turns are its own jobs, its tools iCode's owners. */
    private val assistant: AssistantCoordinator = AssistantCoordinator.create(
        appContext, stateHolder, scope,
        AssistantToolbox(source, ripgrep, gitCli, execution, runs, runtimeLayout::isInstalled, { documents.blockingEdits(it) != null },
            changed = { session.requestRefresh(rebuildIndex = true) }, phone = phone.control, terminals = terminals, voice = voice, languages = languages, runtimeTools = runtimeTools, policy = policy, trash = files),
        activeRoot = { session.activeRoot }, source = source, paths = runtimeLayout.paths, git = gitCli,
    )

    /** What was asked for while setting iCode up, brought in order by its owners (docs/first-start-and-setup.md). */
    private val setup: SetupCoordinator = SetupCoordinator(stateHolder, scope, SetupStore(appContext), appContext.phoneNetwork(), hearWith = { model -> voice.providers.hearWith(model) }, listenHere = { voice.providers.listenHere() }, dispatch = ::route)

    override val snapshot: StateFlow<ICodeSnapshot> = stateHolder.snapshot
    override val effects: SharedFlow<ICodeEffect> = stateHolder.effects
    override val languageCompletions get() = languages.completions
    override val languageHighlights get() = languages.highlights
    override val voiceLevel get() = voice.level; override val liveTranscript get() = stateHolder.liveTranscript
    override val assistantLive get() = stateHolder.assistantLive
    init {
        notices.start(scope) { listOfNotNull(terminals.ledger.takePrevious(), interruptedTransfer) }
        phone.start(); policy.start(); voice.start(); languages.start(); web.start()
        scope.launch { library.refresh(); WorkspaceStaging(runtimeLayout.workspaces.root).sweep(); session.start() }
        scope.launch { recovery.loadRecoverable() }
        terminal.follow(scope, settings.values(null).filter { it.loaded && it.loadError == null }.map { it.terminal })
        gitWorkspace.lineChanges.follow(settings.values(null).filter { it.loaded && it.loadError == null }.map { it.editor.changeMarkers })
        scope.launch { runtime.start() }
        runtimeTools.start(); runs.start()
        BackgroundWork.follow(appContext, scope, stateHolder.snapshot.map(BackgroundWorkRules::of), ::dispatch)
        library.followAccess(); assistant.start(); setup.start()
        files.start(settings.values(null).filter { it.loaded && it.loadError == null }.map { it.explorer })
    }

    fun terminalSession(id: String): TerminalSession? = terminals.session(id)
    fun observeTerminal(id: String, onScreenChanged: () -> Unit): AutoCloseable = terminals.observe(id, onScreenChanged)

    override fun dispatch(intent: ICodeIntent) = setup.heed(intent).also { route(intent) }
    private fun route(intent: ICodeIntent) {
        when (intent) {
            is SetupIntent -> setup.handle(intent)
            // What must not wait on the mutation lock. apt, ssh-keygen, gpg and the network do not change the workspace.
            is LanguageIntent -> actions.route(intent, instant = { languages.handle(intent) }) { languages.perform(intent) }
            ICodeIntent.ProvisionGit -> scope.launch { gitWorkspace.provision() }
            is GitAuthWorkIntent -> scope.launch { gitAuth.handle(intent) }
            is GitHistoryIntent -> gitHistory.handle(intent)
            is ICodeIntent.OpenDiff -> actions.replace(intent) { gitWorkspace.openDiff(intent.path, intent.staged) }
            ICodeIntent.CloseDiff -> actions.cancel(BusyAction.OpenDiff).also { gitWorkspace.closeDiff() }
            is ICodeIntent.CompareWithDisk -> actions.replace(intent) { session.compareWithDisk(intent.location) }
            is ICodeIntent.TaskIntent -> tasks.handle(intent)
            is FilesIntent -> files.handle(intent)
            is ICodeIntent.RuntimeToolsIntent -> runtimeTools.handle(intent)
            ICodeIntent.Refresh -> session.requestRefresh(rebuildIndex = true)
            is ICodeIntent.ScreenVisible -> session.screenVisible(intent.visible).also { web.onScreenVisible(intent.visible); if (intent.visible) assistant.onForeground() }
            is WebIntent -> web.handle(intent)
            is NoticeIntent -> scope.launch { notices.handle(intent) }
            is ICodeIntent.StorageIntent -> library.read(intent)
            // Reading the runtime's own files changes nothing: it never waits on the mutation lock.
            ICodeIntent.RefreshRuntimeDetails -> runtime.refreshDetails()
            is ICodeIntent.UpdateDocumentText -> documents.updateText(intent)
            // Folder reads and search own cancellable jobs off the workspace mutation lock.
            is ICodeIntent.ToggleFolder -> session.activeRoot?.let { root -> scope.launch { tree.toggle(root, intent.path) } }
            ICodeIntent.CollapseAllFolders -> session.activeRoot?.let { root -> scope.launch { tree.collapseAll(root) } }
            ICodeIntent.PrepareWorkspaceSearch -> session.activeRoot?.let(search::prepareIndex)
            is ICodeIntent.RunContentSearch -> search.runContentSearch(intent.query, intent.matchCase, intent.wholeWord, intent.regex, intent.ignored)
            ICodeIntent.ClearContentSearch -> search.clear()
            // A transfer is its own job: nothing waits behind a slow remote.
            is ICodeIntent.TransferIntent -> gitTransfers.handle(intent)
            is ICodeIntent.AssistantIntent -> assistant.handle(intent)
            is AgentPolicyIntent -> policy.handle(intent)
            is PhoneIntent -> phone.handle(intent)
            is VoiceIntent -> voice.handle(intent)
            is ICodeIntent.ProcessIntent -> execution.processes.handle(intent)
            is ICodeIntent.RunIntent -> if (intent is ICodeIntent.StartRun) actions.launch(intent) { runs.startRun(intent) } else runs.handle(intent)
            is GpgIntent -> execution.gpg.handle(intent)
            else -> actions.launch(intent) {
                stateHolder.mutations.withLock {
                    when (intent) {
                        is ICodeIntent.RequestSystemPermission -> stateHolder.emit(ICodeEffect.RequestSystemPermission(intent.permission))
                        is ICodeIntent.SystemPermissionAnswered -> onPermissionAnswered(intent.permission)
                        is ICodeIntent.DeclineSystemPermission -> runtime.declinePermission(intent.permission)
                        is ICodeIntent.OpenSystemSettings -> stateHolder.emit(ICodeEffect.OpenSystemSettings(intent.permission))
                        ICodeIntent.RefreshSystemAccess -> { runtime.refreshSystemAccess(); voice.handle(VoiceIntent.Refresh) }
                        is ICodeIntent.CreateWorkspace -> lifecycle.create(intent)
                        is ICodeIntent.OpenWorkspace -> session.open(intent.path, persist = true, tool = intent.tool)
                        is ICodeIntent.OpenWorkspaceTerminal -> session.open(intent.path, persist = true, openTerminal = true)
                        is ICodeIntent.ResolveWorkspaceSwitch -> session.resolveSwitch(intent)
                        is ICodeIntent.OpenFile -> lifecycle.reveal(intent.path, intent.lineNumber, intent.column)
                        is ICodeIntent.CreateFile -> items.createFile(intent)
                        is ICodeIntent.CreateWorkspaceFolder -> items.createFolder(intent)
                        is ICodeIntent.RenameWorkspaceItem -> items.rename(intent)
                        is ICodeIntent.SaveDocument -> documents.save(intent.location, intent.automatic, intent.expectedText, intent.expectedWorkspace)
                        is ICodeIntent.RestoreDraft -> recovery.restore(intent.location)
                        is ICodeIntent.OpenRecoverableDraft -> session.openRecoverableDraft(intent.location)
                        is ICodeIntent.DiscardDraft -> recovery.keepDiskVersion(intent.location)
                        is ICodeIntent.ConfirmRecoveredOverwrite -> documents.save(intent.location, allowRecoveredOverwrite = true)
                        is ICodeIntent.ReloadFromDisk -> documents.reloadFromDisk(intent.location)
                        is ICodeIntent.OverwriteDisk -> documents.overwriteDisk(intent.location)
                        is ICodeIntent.SelectDocument -> documents.select(intent.location)
                        is ICodeIntent.ReorderDocument -> documents.reorder(intent.movingLocation, intent.targetLocation)
                        is ICodeIntent.CloseDocument -> documents.close(intent.location, intent.saveChanges)
                        is ICodeIntent.CloseOtherDocuments -> documents.closeOthers(intent.keepLocation, intent.saveChanges)
                        ICodeIntent.CloseSavedDocuments -> documents.closeSaved()
                        ICodeIntent.InitializeGit -> gitWorkspace.initialize()
                        is ICodeIntent.StageFile -> gitWorkspace.stage(intent.path)
                        is ICodeIntent.UnstageFile -> gitWorkspace.unstage(intent.path)
                        ICodeIntent.StageAllFiles -> gitWorkspace.stageAll()
                        ICodeIntent.UnstageAllFiles -> gitWorkspace.unstageAll()
                        is ICodeIntent.CommitStaged -> gitWorkspace.commit(intent.message)
                        is ICodeIntent.ConfigureGitIdentity -> gitAuth.configureRepositoryIdentity(intent.name, intent.email)
                        is ICodeIntent.ConfigureGlobalGitIdentity -> gitAuth.configureGlobalIdentity(intent.name, intent.email)
                        ICodeIntent.ClearRepositoryGitIdentity -> gitAuth.clearRepositoryIdentity()
                        is ICodeIntent.SwitchBranch -> gitWorkspace.switchBranch(intent.branch)
                        is ICodeIntent.CreateBranch -> gitWorkspace.createBranch(intent.branch)
                        is ICodeIntent.DeleteBranch -> gitWorkspace.deleteBranch(intent.branch)
                        is ICodeIntent.CheckoutRemoteBranch -> gitWorkspace.checkoutRemote(intent.remoteBranch)
                        ICodeIntent.RefreshGit -> gitWorkspace.refreshActive()
                        is ICodeIntent.ChooseGitRepository -> gitWorkspace.choose(intent.location)
                        is StageLineChange -> gitWorkspace.stageLineChange(intent)
                        is ICodeIntent.RequestDiscardChanges -> gitWorkspace.requestDiscard(intent.path)
                        ICodeIntent.CancelDiscardChanges -> gitWorkspace.cancelDiscard()
                        ICodeIntent.ConfirmDiscardChanges -> gitWorkspace.confirmDiscard()
                        ICodeIntent.AbortInProgress -> gitWorkspace.abort()
                        is ICodeIntent.AddRemote -> gitWorkspace.addRemote(intent.name, intent.url)
                        is ICodeIntent.OpenConflict -> gitConflicts.open(intent.path)
                        ICodeIntent.CloseConflict -> gitConflicts.close()
                        is ICodeIntent.ResolveConflict -> gitConflicts.resolve(intent.path, intent.sectionStart, intent.choice)
                        is ICodeIntent.MarkConflictResolved -> gitConflicts.markResolved(intent.path)
                        is ICodeIntent.UpdateCloneForm -> stateHolder.update { it.copy(cloneUrl = intent.url, cloneName = intent.name, cloneBranch = intent.branch) }
                        is ICodeIntent.SelectGitProvider -> gitAuth.selectProvider(intent.provider)
                        is ICodeIntent.SelectGitAuthMethod -> gitAuth.selectMethod(intent.method)
                        is ICodeIntent.SaveGitToken -> { gitAuth.saveToken(intent.host, intent.username, intent.token); intent.retry?.let(gitTransfers::handle) }
                        ICodeIntent.ClearGitToken -> gitAuth.clearToken()
                        ICodeIntent.RefreshGitAuth -> gitAuth.refresh()
                        ICodeIntent.InstallRuntime -> runtime.install(RuntimeInstallReason.Initial)
                        ICodeIntent.ClearAppCache -> library.clearCache()
                        // Repair keeps home, reset does not; both go through the one installer.
                        ICodeIntent.RepairRuntime -> if (runtime.install(RuntimeInstallReason.Repair)) stateHolder.emit(ICodeEffect.RuntimeRebuildStarted)
                        ICodeIntent.ResetRuntime -> if (runtime.install(RuntimeInstallReason.Reset)) stateHolder.emit(ICodeEffect.RuntimeRebuildStarted)
                        is ICodeIntent.OpenTerminalSession -> terminal.open(intent.inWorkspace)
                        is ICodeIntent.EnsureTerminalSession -> terminal.ensure(intent.inWorkspace)
                        is ICodeIntent.SelectTerminalSession -> terminal.select(intent.id)
                        is ICodeIntent.ShowTerminalSession -> terminal.show(intent.id)
                        is ICodeIntent.ShowProcessOutput -> execution.processes.info(intent.id)?.let { terminal.showOutput(it, execution.processes.logOf(it.id)) }
                        is ICodeIntent.OpenOutputInTerminal -> terminal.openOutputTab(intent.key, intent.title, intent.lines)
                        is ICodeIntent.ReorderTerminalSession -> terminal.reorder(intent.movingId, intent.targetId)
                        is ICodeIntent.CloseTerminalSession -> terminal.close(intent.id)
                        is ICodeIntent.OpenExternalUrl -> stateHolder.emit(ICodeEffect.OpenExternalUrl(intent.url))
                    }
                }
            }
        }
    }

    private suspend fun onPermissionAnswered(permission: SystemPermission) {
        val granted = runtime.permissionAnswered(permission)
        if (permission == SystemPermission.Microphone) voice.handle(VoiceIntent.Refresh)
        assistant.permissionResolved(permission, granted)
        stateHolder.emit(ICodeEffect.SystemPermissionResolved(permission, granted))
    }
    private fun sendLiveVoice(text: String) { if (!stateHolder.current.assistant.opened) dispatch(ICodeIntent.OpenAssistant(inWorkspace = true)); dispatch(ICodeIntent.SendAssistantMessage(text, aloud = true)) }
    private fun stopLiveVoice() = dispatch(ICodeIntent.StopAssistant)
    private fun recordLiveVoice(user: String, reply: String): Unit = assistant.recordVoiceExchange(user, reply)
    /** No screen is left: what serves one stops, while the work the user started goes on. */
    internal fun screensGone() = session.stopWatching().also { languages.stopAll() }
}
