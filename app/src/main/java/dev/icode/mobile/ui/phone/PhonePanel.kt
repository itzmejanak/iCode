package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSheetOverlay
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantStepRules
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.ui.screens.tools.AssistantAttachSheet
import dev.icode.mobile.ui.screens.tools.AssistantChatView
import dev.icode.mobile.ui.screens.tools.AssistantChatsSheet
import dev.icode.mobile.ui.screens.tools.AssistantModelsSheet
import dev.icode.mobile.ui.screens.tools.AssistantPickers
import dev.icode.mobile.ui.screens.tools.AttachedFile
import dev.icode.mobile.ui.screens.tools.modelLabel

/** What the panel's window shows now. */
internal class PanelView(val surface: PanelSurface, val overlay: PhoneOverlay, val snapshot: ICodeSnapshot, val presence: PhonePresence)

/** What the panel does, as its controller ([PhoneOverlays]) answers it. */
internal class PanelActions(
    val dispatch: (ICodeIntent) -> Unit,
    /** What is typed — or a suggestion — sent to the chat shown, with the files going with it. */
    val send: (String) -> Unit,
    /** The microphone: it listens for the panel. */
    val listen: () -> Unit,
    /** The keyboard, while it listens: what was heard goes to the field, to type on. */
    val type: () -> Unit,
    /** Talk, on or off: the conversation goes on by voice. */
    val talk: () -> Unit,
    val stop: () -> Unit,
    val close: () -> Unit,
    /** The panel opened again: the Done note's Chat. */
    val open: () -> Unit,
    /** The chat in iCode itself, at the turn in hand or the chat shown. */
    val openInICode: () -> Unit,
    /** Manage Providers: iCode's page of them. */
    val providers: () -> Unit,
    /** Photos, files and the camera, picked over the panel; and the screen under it. */
    val pickers: AssistantPickers,
)

/** The sheets the panel opens over itself: iCode's own, as its chat page opens them. */
private enum class PanelSheet { Chats, Models, Attach }

/**
 * The panel's window (docs/voice-and-phone-control.md; owner's design, 2026-12-03): the panel, the
 * card of what a hands-off turn waits on, its step, or its Done note — each at the bottom, by the
 * keyboard. The window wraps what it shows, and covers the screen only while a sheet is open over it.
 */
@Composable
internal fun PhonePanelWindow(view: PanelView, actions: PanelActions) {
    Box(contentAlignment = Alignment.BottomCenter) {
        when (view.surface) {
            PanelSurface.Open -> Panel(view, actions)
            PanelSurface.Asking -> AskingCard(view.snapshot.assistant)
            PanelSurface.Working -> WorkingLine(view.overlay.step)
            PanelSurface.Done -> DoneNote(view.presence.note.orEmpty(), actions.open)
            PanelSurface.Closed -> Unit
        }
    }
}

/**
 * The panel itself, as the owner chose after a phone maker's assistant: above it, what to ask when the
 * chat is new; in it, the handle, the chats, the model and a new chat, the chat shown — the chat page's
 * own view of it — and what to send. The handle draws the chat up the screen, or, pulled down, closes it.
 */
@Composable
private fun Panel(view: PanelView, actions: PanelActions) {
    val state = view.snapshot.assistant
    val presence = view.presence
    val rows = remember(state) { AssistantStepRules.rows(AssistantRules.entries(state)) }
    var sheet by remember { mutableStateOf<PanelSheet?>(null) }
    var tall by remember { mutableStateOf(false) }
    val chat = rows.isNotEmpty() || state.failure != null
    val reach = LocalConfiguration.current.screenHeightDp * if (tall) TALL else SHORT
    Column(
        Modifier.widthIn(max = IcodeSizes.ContentMaxWidth).fillMaxWidth().padding(IcodeSpacing.Space2),
        verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
    ) {
        if (!chat && presence.draft.isEmpty()) Suggestions(state, actions)
        Column(Modifier.fillMaxWidth().clip(IcodeShapes.Panel).background(IcodeColors.SurfaceElevated.copy(alpha = GLASS))) {
            Handle(onUp = { tall = true }, onDown = { if (tall) tall = false else actions.close() })
            Header(state, view.overlay.working, actions, onChats = { sheet = PanelSheet.Chats }, onModels = { sheet = PanelSheet.Models })
            if (chat) {
                AssistantChatView(state, rows, Modifier.fillMaxWidth().height(reach.dp), onSuggestion = {}, onOpen = { _, _ -> actions.openInICode() }, onHold = {})
            }
            if (presence.attached.isNotEmpty()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = IcodeSpacing.Space3),
                    horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
                ) { presence.attached.forEach { file -> AttachedFile(file) { presence.attached -= file } } }
            }
            PhonePanelInput(view, actions, onAttach = { sheet = PanelSheet.Attach })
        }
    }
    sheet?.let { open ->
        val close = { sheet = null }
        IcodeSheetOverlay(onClose = close) {
            val modifier = Modifier.align(Alignment.BottomCenter)
            when (open) {
                PanelSheet.Chats -> AssistantChatsSheet(state, modifier, close, shares = false)
                PanelSheet.Models -> AssistantModelsSheet(state, modifier, close, onProviders = actions.providers)
                PanelSheet.Attach -> AssistantAttachSheet(view.snapshot, presence.attached, actions.pickers, modifier, close, onAttached = { presence.attached = it })
            }
        }
    }
}

/** The handle: tapped or pulled up, the chat reaches higher; pulled down, lower, then the panel closes. */
@Composable
private fun Handle(onUp: () -> Unit, onDown: () -> Unit) {
    var pulled by remember { mutableStateOf(0f) }
    Box(
        Modifier.fillMaxWidth().height(IcodeSpacing.Space4)
            .clickable(onClickLabel = "Show more of the chat", onClick = onUp)
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { pulled = 0f },
                    onDragEnd = { if (pulled < 0) onUp() else if (pulled > 0) onDown() },
                ) { change, amount ->
                    change.consume()
                    pulled += amount
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(HANDLE_WIDTH).height(IcodeSizes.ListeningLine).background(IcodeColors.TextMuted, IcodeShapes.Pill))
    }
}

/** The chats, the model — its name, opening the models — and a new chat, and the chat in iCode itself. */
@Composable
private fun Header(state: AssistantState, working: Boolean, actions: PanelActions, onChats: () -> Unit, onModels: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = IcodeSpacing.Space1)) {
        PanelIcon(Icons.Outlined.Menu, "Chats", Modifier.align(Alignment.CenterStart), onClick = onChats)
        Row(
            Modifier.align(Alignment.Center).widthIn(max = MODEL_WIDTH).clip(IcodeShapes.Pill).background(IcodeColors.Background.copy(alpha = GLASS / 2))
                .clickable(onClickLabel = "Choose the model", onClick = onModels).padding(horizontal = IcodeSpacing.Space3, vertical = IcodeSpacing.Space1),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
        ) {
            Text(modelLabel(state).ifEmpty { "Choose model" }, style = IcodeType.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = IcodeColors.TextMuted, modifier = Modifier.size(IcodeSizes.IconSm))
        }
        Row(Modifier.align(Alignment.CenterEnd)) {
            PanelIcon(Icons.Outlined.EditNote, "New chat", enabled = state.session != null && !working) { actions.dispatch(ICodeIntent.NewAssistantChat) }
            PanelIcon(Icons.AutoMirrored.Outlined.OpenInNew, "Open in iCode", onClick = actions.openInICode)
        }
    }
}

/**
 * What to ask a new chat, over the panel: what the screen shows — read only once asked — and the
 * latest chats, to go on with. Nothing is read or sent to show them.
 */
@Composable
private fun Suggestions(state: AssistantState, actions: PanelActions) {
    Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
        Suggestion(Icons.Outlined.Visibility, SCREEN) { actions.send(SCREEN) }
        state.sessions.filter { it.id != state.session }.take(CHATS).forEach { session ->
            Suggestion(Icons.AutoMirrored.Outlined.Chat, session.title) { actions.dispatch(ICodeIntent.OpenAssistantSession(session.id)) }
        }
    }
}

@Composable
private fun Suggestion(icon: ImageVector, text: String, onClick: () -> Unit) {
    Row(
        Modifier.clip(IcodeShapes.Pill).background(IcodeColors.SurfaceElevated.copy(alpha = GLASS)).clickable(onClick = onClick)
            .padding(horizontal = IcodeSpacing.Space3, vertical = IcodeSpacing.Space2),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
    ) {
        Icon(icon, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
        Text(text, style = IcodeType.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** One of the panel's icon buttons, at the touch target a thumb needs. */
@Composable
internal fun PanelIcon(icon: ImageVector, description: String, modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color = IcodeColors.TextSecondary, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = modifier, enabled = enabled) {
        Icon(icon, contentDescription = description, tint = if (enabled) tint else IcodeColors.TextMuted, modifier = Modifier.size(IcodeSizes.IconLg))
    }
}

/** How opaque the panel is: the app under it shows faintly through. */
internal const val GLASS = 0.96f

/** How far up the screen the chat reaches, as a share of it: at first, and drawn up by the handle. */
private const val SHORT = 0.42f
private const val TALL = 0.72f
private const val CHATS = 2
private const val SCREEN = "What's on this screen?"
private val HANDLE_WIDTH = 40.dp
private val MODEL_WIDTH = 220.dp
