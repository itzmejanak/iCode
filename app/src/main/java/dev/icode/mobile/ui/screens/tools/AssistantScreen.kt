package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeMenuAction
import dev.icode.mobile.designsystem.IcodeOverflowMenu
import dev.icode.mobile.designsystem.IcodeSheetOverlay
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.IcodeWatermark
import dev.icode.mobile.designsystem.behindSheet
import dev.icode.mobile.domain.AssistantAttachmentKind
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.ChatFeedRules
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.GitChange
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.McpIntent
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.LiveVoiceArcDome
import dev.icode.mobile.ui.LiveVoiceStage
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.phone.rehydrateAttachments
import dev.icode.mobile.ui.screens.settings.CodingAgentHubSheet

/**
 * What is drawn over the chat: its history, the model picker, what to attach, the processes it
 * started, what a row of it holds (docs/assistant-and-mcp.md), or what a row offers, from a
 * long press (docs/workspaces-and-files.md).
 */
internal enum class AssistantSheet { Chats, Models, AgentHub, Attach, Processes, Entry, Actions, Terminal, Checkpoints }

/**
 * The assistant (docs/assistant-and-mcp.md): a chat of the open workspace — VS Code's
 * Chat view on a phone. The top bar names the chat and opens its history; the composer holds the
 * message, its files, the mode, the model, the effort and the permissions. Without a provider it
 * explains itself and offers its settings; nothing else in iCode asks for one.
 */
@Composable
fun AssistantScreen(actions: NavigationActions) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val gateway = LocalICodeGateway.current
    val snapshot = LocalICodeSnapshot.current
    val state = snapshot.assistant
    // Inside the workspace its chats, again when the workspace changes under the page; outside it, the chats in none.
    LaunchedEffect(snapshot.activeWorkspaceLocation, actions.inWorkspace) { gateway.dispatch(ICodeIntent.OpenAssistant(actions.inWorkspace)) }
    var sheet by rememberSaveable { mutableStateOf<AssistantSheet?>(null) }
    var hubAgentId by rememberSaveable { mutableStateOf<String?>(null) }
    // The chat's rows, each run of steps one: opened in a sheet by key, at a step of a run. The same cached rows
    // the list draws (without the reply being written, which streams separately and opens nothing).
    val rows = remember(state) { ChatFeedRules.rows(state) }
    var entryKey by rememberSaveable(state.workspace, state.session) { mutableStateOf<String?>(null) }
    var stepKey by rememberSaveable(state.workspace, state.session) { mutableStateOf<String?>(null) }
    val entry = rows.firstOrNull { it.key == entryKey }
    // What a sheet showed has gone — another chat, a compaction — and its sheet with it.
    LaunchedEffect(sheet, entry == null) { if ((sheet == AssistantSheet.Entry || sheet == AssistantSheet.Actions) && entry == null) sheet = null }
    LaunchedEffect(sheet) { if (sheet != null && sheet != AssistantSheet.Terminal) focusManager.clearFocus(force = true) }
    // As Source Control opens a change: its diff, a step forward from the chat.
    val onDiff = { change: GitChange ->
        gateway.dispatch(ICodeIntent.OpenDiff(change.path, change.staged))
        actions.navigate(Route.DiffView)
    }
    // The message being written and the files going with it: this page's own until sent.
    var draft by rememberSaveable(state.workspace) { mutableStateOf("") }
    var attached by rememberSaveable(state.workspace, stateSaver = DRAFT_SAVER) { mutableStateOf(emptyList<DraftFile>()) }
    // An MCP server's prompt or resource, taken into the message for the user to read before sending.
    LaunchedEffect(snapshot.mcp.draft) {
        val taken = snapshot.mcp.draft ?: return@LaunchedEffect
        draft = listOf(draft, taken).filter(String::isNotBlank).joinToString("\n\n")
        gateway.dispatch(McpIntent.DraftTaken)
    }
    // Up to five, each once, in the order chosen; any past five are said to stay behind.
    val attach = { files: List<DraftFile> -> attached = attachedWith(attached, files, gateway::dispatch) }
    val pickers = rememberAssistantPickers(onPicked = attach)
    val agents = snapshot.codingAgents
    LaunchedEffect(agents.activeAgent, state.workspace) {
        val active = agents.activeAgent
        val wsKey = state.workspace.orEmpty()
        if (active != null && (agents.models[active].isNullOrEmpty() || agents.modes[active].isNullOrEmpty() || agents.slashCommandsWorkspace[active] != wsKey) && active !in agents.loadingCatalog) {
            gateway.dispatch(CodingAgentIntent.RefreshAgentCatalog(active))
        }
    }
    val ready = (state.settings.ready || agents.activeAgent != null) && state.opened
    val title = state.sessions.firstOrNull { it.id == state.session }?.title ?: "New chat"
    val live = snapshot.voice.live
    var liveMinimized by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(live.active) { if (live.active) liveMinimized = false }
    val runAppSlashCommand: (String) -> Unit = { cmd ->
        when (cmd) {
            "model" -> sheet = AssistantSheet.Models
            "new" -> gateway.dispatch(ICodeIntent.NewAssistantChat)
            "chats" -> sheet = AssistantSheet.Chats
            "compact" -> gateway.dispatch(ICodeIntent.CompactAssistantChat)
            "rewind" -> if (state.workspace != null) sheet = AssistantSheet.Checkpoints
            "terminal" -> {
                gateway.dispatch(ICodeIntent.OpenAssistantTerminal)
                sheet = AssistantSheet.Terminal
            }
            "agents" -> actions.navigate(Route.CodingAgents)
            "settings" -> actions.navigate(Route.AssistantSettings)
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().behindSheet(sheet != null)) {
            IcodeTopBar(
                if (ready) title else "Assistant",
                subtitle = if (state.opened) AssistantPlace.name(state.workspace) else null,
                onBack = actions.back,
                actions = {
                    if (ready) {
                        if (agents.activeAgent != null && state.workspace != null) {
                            IconButton(onClick = { sheet = AssistantSheet.Checkpoints }) {
                                Icon(Icons.Outlined.Restore, contentDescription = "Rewind workspace", tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
                            }
                        }
                        IconButton(onClick = { sheet = AssistantSheet.Chats }) {
                            Icon(Icons.Outlined.History, contentDescription = "Chats", tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
                        }
                        IconButton(onClick = { gateway.dispatch(ICodeIntent.NewAssistantChat) }, enabled = state.session != null) {
                            Icon(
                                Icons.Outlined.EditNote,
                                contentDescription = "New chat",
                                tint = if (state.session != null) IcodeColors.TextSecondary else IcodeColors.TextMuted,
                                modifier = Modifier.size(IcodeSizes.IconMd),
                            )
                        }
                    }
                    IcodeOverflowMenu(
                        contentDescription = "More options for the assistant",
                        actions = listOf(
                            IcodeMenuAction("Terminal", Icons.Outlined.Terminal, {
                                gateway.dispatch(ICodeIntent.OpenAssistantTerminal)
                                sheet = AssistantSheet.Terminal
                            }),
                            IcodeMenuAction("Coding Agents", Icons.Outlined.SmartToy, { actions.navigate(Route.CodingAgents) }),
                            IcodeMenuAction("Assistant Settings", Icons.Outlined.Settings, { actions.navigate(Route.AssistantSettings) }),
                        ),
                    )
                },
            )
            when {
                !state.settings.ready && agents.activeAgent == null -> AssistantSetUp(Modifier.weight(1f), onSetUp = { actions.navigate(Route.AssistantProviders) }, onAgents = { actions.navigate(Route.CodingAgents) })
                // Its chats are shown once the page has opened.
                !state.opened -> Box(Modifier.weight(1f)) { IcodeWatermark(Modifier.align(Alignment.Center)) }
                else -> AssistantChatView(
                    state,
                    Modifier.weight(1f),
                    onSuggestion = { draft = it },
                    onOpen = { row, step ->
                        entryKey = row
                        stepKey = step
                        sheet = AssistantSheet.Entry
                    },
                    onHold = { row ->
                        entryKey = row
                        sheet = AssistantSheet.Actions
                    },
                )
            }
            // Above the composer on every state of the page: a process outlives the chat that started it.
            if (snapshot.processes.isNotEmpty()) AssistantProcessesRow(snapshot.processes) { sheet = AssistantSheet.Processes }
            if (live.active && liveMinimized) {
                Box(Modifier.fillMaxWidth().padding(bottom = IcodeSpacing.Space2), contentAlignment = Alignment.Center) {
                    LiveVoiceArcDome(live = live, onOpenChat = { liveMinimized = false })
                }
            } else if (ready) {
                AgentQueueStrip(agents, state.workspace, state.session, Modifier.padding(horizontal = IcodeSpacing.Gutter))
                AssistantSlashPopup(
                    agents = agents,
                    workspace = state.workspace,
                    draft = draft,
                    modifier = Modifier.padding(horizontal = IcodeSpacing.Gutter),
                    onPickInsert = { draft = it },
                    onRunAppCommand = { cmd ->
                        draft = ""
                        runAppSlashCommand(cmd)
                    },
                )
                AssistantComposer(
                    state = state,
                    draft = draft,
                    onDraft = { draft = it },
                    attached = attached,
                    onDetach = { file -> attached = attached - file },
                    onAttach = { sheet = AssistantSheet.Attach },
                    onModels = { sheet = AssistantSheet.Models },
                    onSend = {
                        if (tryRunAppSlashCommand(draft, attached.isNotEmpty(), agents, state.workspace != null) { cmd ->
                                draft = ""
                                runAppSlashCommand(cmd)
                            }
                        ) {
                            return@AssistantComposer
                        }
                        gateway.dispatch(ICodeIntent.SendAssistantMessage(draft, attached.map { it.location }))
                        draft = ""
                        attached = emptyList()
                    },
                    // The open workspace's tree, a step forward: Back is the chat again.
                    onWorkspace = { actions.navigate(Route.WorkspaceExplorer) },
                )
            }
        }
        if (live.active && !liveMinimized) {
            LiveVoiceStage(live, onMinimize = { liveMinimized = true })
        }
        sheet?.let { open ->
            val close = { sheet = null }
            IcodeSheetOverlay(onClose = close) {
                val modifier = Modifier.align(Alignment.BottomCenter)
                when (open) {
                    AssistantSheet.Chats -> AssistantChatsSheet(state, modifier, close)
                    AssistantSheet.Models -> AssistantModelsSheet(
                        state, modifier, close,
                        onProviders = { actions.navigate(Route.AssistantProviders) },
                        onAgents = { actions.navigate(Route.CodingAgents) },
                        onOpenAgentHub = { kind -> hubAgentId = kind.id; sheet = AssistantSheet.AgentHub },
                    )
                    AssistantSheet.AgentHub -> hubAgentId?.let(CodingAgentKind::of)?.let { kind ->
                        CodingAgentHubSheet(
                            kind, agents.statusOf(kind), agents, modifier, close,
                            onManageProviders = { close(); actions.navigate(Route.AssistantProviders) },
                        )
                    }
                    AssistantSheet.Checkpoints -> state.workspace?.let { AgentCheckpointsSheet(it, agents.checkpoints, modifier, close) }
                    AssistantSheet.Attach -> AssistantAttachSheet(snapshot, attached, pickers, modifier, close, onAttached = { attached = it })
                    AssistantSheet.Processes -> AssistantProcessesSheet(snapshot.processes, state.workspace, modifier, close)
                    AssistantSheet.Terminal -> AssistantTerminalSheet(state.tab, modifier, close)
                    AssistantSheet.Entry -> entry?.let {
                        val approval = state.approval?.takeIf { state.runningHere }
                        AssistantEntrySheet(it, stepKey, approval, state.workspace?.let(AssistantPlace::name), modifier, close, onDiff)
                    }
                    AssistantSheet.Actions -> entry?.let {
                        AssistantActionsSheet(it, modifier, close, onDiff) { said ->
                            val restored = rehydrateAttachments(context, state.workspace, said.attachments)
                            draft = said.text
                            attached = restored
                            if (AssistantRules.unanswered(state) == said.key) {
                                gateway.dispatch(ICodeIntent.TakeBackAssistantMessage)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The files going with a draft, through a configuration change: three strings each. */
private val DRAFT_SAVER = listSaver<List<DraftFile>, String>(
    save = { files -> files.flatMap { listOf(it.location, it.name, it.kind.name) } },
    restore = { saved -> saved.chunked(3).map { (location, name, kind) -> DraftFile(location, name, AssistantAttachmentKind.valueOf(kind)) } },
)
