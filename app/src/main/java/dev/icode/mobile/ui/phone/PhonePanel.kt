package dev.icode.mobile.ui.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MobileOff
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.domain.Asked
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantPause
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ChatFeedRules
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.ComposerRules
import dev.icode.mobile.domain.GitChange
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.phone.FloatingPanelRoute
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceTrouble
import dev.icode.mobile.domain.voice.phoneLanguage
import dev.icode.mobile.ui.AskedBubble
import dev.icode.mobile.ui.LiveVoiceArcDome
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.screens.tools.AssistantPickers
import dev.icode.mobile.ui.screens.tools.AttachedFile

/** What the panel's window shows now, over iCode ([inICode]) or another app; the bubble has [come] to the middle, to be live voice's pear. */
internal class PanelView(val surface: PanelSurface, val overlay: PhoneOverlay, val snapshot: ICodeSnapshot, val presence: PhonePresence, val come: Boolean, val inICode: Boolean)

/** What the panel does, as its controller ([PanelControl]) answers it. */
internal class PanelActions(
    val dispatch: (ICodeIntent) -> Unit,
    val send: (String) -> Unit,
    val retry: () -> Unit,
    val editMessage: (AssistantEntry.Said) -> Unit,
    val listen: () -> Unit,
    val type: () -> Unit,
    val talk: () -> Unit,
    val stop: () -> Unit,
    val close: () -> Unit,
    val showApp: () -> Unit,
    val open: () -> Unit,
    val toggleAdd: () -> Unit,
    val openModel: () -> Unit,
    val openChats: () -> Unit,
    val openInICode: () -> Unit,
    val openFileInEditor: (String) -> Unit,
    val openDiffInICode: (GitChange) -> Unit,
    val openTerminalSession: (String) -> Unit,
    val providers: () -> Unit,
    val agents: () -> Unit,
    val settings: () -> Unit,
    val persistDraft: () -> Unit,
    val allow: (SystemPermission) -> Unit,
    val dismissPermission: () -> Unit,
    val turnOnPhone: () -> Unit,
    val answer: (Asked.Does) -> Unit,
    val helpVoice: (VoiceTrouble, live: Boolean) -> Unit,
    val pickers: AssistantPickers,
)

/** Root composable for the floating panel's overlay window. */
@Composable
internal fun PhonePanelWindow(
    view: PanelView,
    actions: PanelActions,
    onDismissDone: () -> Unit = {},
) {
    when (view.surface) {
        PanelSurface.Open -> if (view.asksFirst()) SetUpPanel(view, actions) else Panel(view, actions)
        PanelSurface.Asking -> Asked.of(view.snapshot)?.let { AskedBubble(it, actions.answer, Modifier.padding(vertical = ASKED_GAP)) }
        PanelSurface.Done -> DoneNote(view.presence.note.orEmpty(), actions.open, onDismissDone)
        // At its end the pear is the bubble again at once, and the rest fades before the window closes on it.
        PanelSurface.LiveVoice, PanelSurface.Closed -> AnimatedVisibility(view.surface == PanelSurface.LiveVoice, enter = EnterTransition.None, exit = fadeOut(tween(MORPH_MILLIS))) {
            LiveVoiceArcDome(view.snapshot.voice, view.overlay, view.presence.moments.flash, onOpenChat = actions.open, onHelp = { actions.helpVoice(it, true) }, come = view.come, asked = Asked.of(view.snapshot), answer = actions.answer)
        }
        PanelSurface.Working -> Unit
    }
}

@Composable
private fun Panel(view: PanelView, actions: PanelActions) {
    val state = view.snapshot.assistant
    val voice = view.snapshot.voice
    val presence = view.presence
    // The reply being written streams beside the snapshot (the gateway's own flow), so a token never rebuilds app state.
    val liveState by LocalICodeGateway.current.assistantLive.collectAsStateWithLifecycle()
    val live = liveState.forChat(state.workspace, state.session)
    val rows = remember(state.messages, live, state.runningHere, state.approval?.call?.id, state.clarification?.call?.id) { ChatFeedRules.rows(state, live) }
    val route = presence.route
    val inSubRoute = route != FloatingPanelRoute.Chat
    val hasChat = rows.isNotEmpty() || state.failure != null || state.runningHere
    val lookingWhileWorking = presence.looking && view.overlay.working
    val expandable = hasChat || inSubRoute
    val maxChatHeight = (LocalConfiguration.current.screenHeightDp * if (presence.tall) TALL else SHORT).dp
    val showSuggestions = !hasChat && !inSubRoute && !presence.addOpen &&
        !presence.typing && presence.draft.isEmpty() && presence.attached.isEmpty()

    val sheetAlpha = when {
        inSubRoute || lookingWhileWorking || state.failure != null -> PhonePanelTokens.PANEL_DENSE_ALPHA
        hasChat || presence.addOpen -> PhonePanelTokens.PANEL_CONTENT_ALPHA
        else -> PhonePanelTokens.PANEL_ALPHA
    }
    val horizontalPad = if (inSubRoute) 12.dp else 16.dp
    val verticalGap = if (inSubRoute) 12.dp else 14.dp
    val trouble = VoiceTrouble.of(voice, phoneLanguage(), VoiceFrom.Bubble)?.takeUnless { presence.typing || (voice.heard?.id ?: 0L) <= presence.voiceProblemSeenId }
    val attachmentProblem = ComposerRules.problem(state, view.snapshot.codingAgents, presence.attached.map { it.kind })
    val setTall = { value: Boolean -> presence.tall = value; actions.persistDraft() }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (showSuggestions) Suggestions(state, view.snapshot.phone.service, actions)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(PhonePanelTokens.PanelShape)
                .background(IcodeColors.SurfaceElevated.copy(alpha = sheetAlpha))
                .panelTopHairline(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE))
                .padding(start = horizontalPad, end = horizontalPad, top = 8.dp, bottom = if (presence.typing) 14.dp else 24.dp),
            verticalArrangement = Arrangement.spacedBy(verticalGap),
        ) {
            Handle(
                expandable = expandable,
                onToggle = { setTall(!presence.tall) },
                onUp = { if (expandable) setTall(true) },
                onDown = { if (expandable && presence.tall) setTall(false) else actions.close() },
            )

            if (inSubRoute) {
                InlineSubRouteContent(route, view, rows, maxChatHeight, actions, Modifier.weight(1f, fill = false))
            } else {
                Header(state, view.snapshot.codingAgents, canNewChat = (state.session != null || hasChat) && !view.overlay.working, actions.openChats, actions.openModel) {
                    presence.addOpen = false
                    actions.dispatch(ICodeIntent.NewAssistantChat)
                }

                if (hasChat) {
                    FloatingChatBody(
                        state = state, voice = voice, mcpQuestion = view.snapshot.mcp.question,
                        agents = view.snapshot.codingAgents,
                        lastAppLabel = view.snapshot.phone.lastAppLabel, rows = rows,
                        lookingWhileWorking = lookingWhileWorking, presence = presence, actions = actions,
                        modifier = Modifier.weight(1f, fill = false).heightIn(max = maxChatHeight),
                    )
                }

                presence.editingLabel?.let { label ->
                    EditingBanner(label) {
                        presence.clearEditBanner()
                        presence.draft = ""
                        presence.attached = emptyList()
                        actions.persistDraft()
                    }
                }

                if (presence.attached.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                        presence.attached.forEach { file ->
                            AttachedFile(file) {
                                presence.attached -= file
                                actions.persistDraft()
                            }
                        }
                    }
                }

                if (!lookingWhileWorking) {
                    FloatingComposerNotice(presence.permissionPrompt, presence.phonePrompt, attachmentProblem, trouble, actions)
                }

                PhonePanelInput(view, actions)

                if (presence.addOpen) InlineAddTray(state, view.inICode, actions, onScreenOff = presence::askForPhone) { presence.addOpen = false }
            }
        }
    }
}

@Composable
private fun Handle(expandable: Boolean, onToggle: () -> Unit, onUp: () -> Unit, onDown: () -> Unit) {
    var pulled by remember { mutableFloatStateOf(0f) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (expandable) Modifier.clickable(onClickLabel = "Resize chat", onClick = onToggle) else Modifier)
            .pointerInput(expandable) {
                detectVerticalDragGestures(
                    onDragStart = { pulled = 0f },
                    onDragEnd = { if (pulled < -DRAG_THRESHOLD) onUp() else if (pulled > DRAG_THRESHOLD) onDown() },
                ) { change, amount ->
                    change.consume()
                    pulled += amount
                }
            }
            .padding(vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(PhonePanelTokens.HandleWidth).height(PhonePanelTokens.HandleHeight).clip(IcodeShapes.Pill).background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.HANDLE_ALPHA)))
    }
}

@Composable
private fun Header(state: AssistantState, agents: CodingAgentsState, canNewChat: Boolean, onChats: () -> Unit, onModels: () -> Unit, onNewChat: () -> Unit) {
    Box(Modifier.fillMaxWidth()) {
        FloatingIconButton(Icons.Outlined.Menu, "Chats", Modifier.align(Alignment.CenterStart), onClick = onChats)
        FloatingHeaderModelPill(state, agents, Modifier.align(Alignment.Center), onModels)
        FloatingIconButton(Icons.Outlined.EditNote, "New chat", Modifier.align(Alignment.CenterEnd), enabled = canNewChat, onClick = onNewChat)
    }
}

@Composable
private fun Suggestions(state: AssistantState, phoneOn: Boolean, actions: PanelActions) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (phoneOn) {
            SuggestionChip(Icons.Outlined.Visibility, SCREEN_PROMPT) { actions.send(SCREEN_PROMPT) }
        } else {
            val off = AssistantPause.Kind.PhoneControl
            SuggestionChip(Icons.Outlined.MobileOff, off.question, off.proceed, actions.turnOnPhone)
        }
        state.sessions.filter { it.id != state.session }.take(RECENT_CHATS).forEachIndexed { idx, session ->
            val icon = if (idx == 0) Icons.AutoMirrored.Outlined.Chat else Icons.Outlined.Schedule
            val label = if (idx == 0) "Continue: ${session.title}" else session.title
            SuggestionChip(icon, label) { actions.dispatch(ICodeIntent.OpenAssistantSession(session.id)) }
        }
    }
}

/** Solid: the page behind it does not show through its words. [proceed]: what a tap does, where [text] does not say it. */
@Composable
private fun SuggestionChip(icon: ImageVector, text: String, proceed: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .height(PhonePanelTokens.ChipHeight)
            .clip(IcodeShapes.Pill)
            .background(IcodeColors.SurfaceElevated)
            .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_SUBTLE), IcodeShapes.Pill)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
        Text(text, Modifier.weight(1f, fill = false), style = floatingText(14f, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (proceed != null) Text(proceed, style = floatingText(14f, FontWeight.SemiBold, color = IcodeColors.Accent), maxLines = 1)
    }
}

private val ASKED_GAP = 10.dp
private const val SHORT = 0.42f
private const val TALL = 0.72f
private const val RECENT_CHATS = 2
private const val DRAG_THRESHOLD = 16f
private const val SCREEN_PROMPT = "What's on this screen?"
