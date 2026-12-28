package dev.icode.mobile.ui.phone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeBrandMark
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.phone.FloatingPanelRoute
import dev.icode.mobile.domain.phone.PanelMenuTarget
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.ui.copyText

/** Renders any non-Chat inline sub-route inside the floating bottom panel. */
@Composable
internal fun InlineSubRouteContent(
    route: FloatingPanelRoute,
    view: PanelView,
    rows: List<AssistantEntry>,
    maxListHeight: Dp,
    actions: PanelActions,
    modifier: Modifier = Modifier,
) {
    val state = view.snapshot.assistant
    val presence = view.presence
    val back = { presence.dismissSubView(); Unit }
    when (route) {
        FloatingPanelRoute.Model -> InlineModelPicker(state, view.snapshot.codingAgents, actions, maxListHeight, modifier, back)
        FloatingPanelRoute.Chats -> InlineChatsPicker(state, view.snapshot.workspaces, view.snapshot.activeWorkspaceLocation, presence, actions, maxListHeight, modifier, back)
        is FloatingPanelRoute.StepsRun -> {
            val steps = rows.firstOrNull { it.key == route.entryKey } as? AssistantEntry.Steps
            if (steps != null) InlineStepsRunView(steps, state, view.snapshot, presence, maxListHeight, back)
            else LaunchedEffect(route) { presence.resetToChat() }
        }
        is FloatingPanelRoute.StepDetail -> {
            val step = findFloatingStep(rows, route.entryKey, route.stepKey)
            if (step != null) InlineStepDetailView(step, state, view.snapshot, maxListHeight, actions, back)
            else LaunchedEffect(route) { presence.resetToChat() }
        }
        is FloatingPanelRoute.RowMenu -> InlineRowMenuView(route.target, state, view.snapshot.voice, view.snapshot, rows, presence, actions, back)
        is FloatingPanelRoute.SelectText -> InlineSelectTextView(route.title, route.subtitle, route.text, maxListHeight, actions, back)
        FloatingPanelRoute.Chat -> Unit
    }
}

/**
 * Dispatcher and message/answer menus for every long-press target inside the floating panel.
 * Step and Chat session menus live in `PhonePanelEntityMenus.kt`.
 */
@Composable
internal fun InlineRowMenuView(
    target: PanelMenuTarget,
    state: AssistantState,
    voice: VoiceState,
    snapshot: ICodeSnapshot,
    rows: List<AssistantEntry>,
    presence: PhonePresence,
    actions: PanelActions,
    onBack: () -> Unit,
) {
    when (target) {
        is PanelMenuTarget.UserMessage -> UserMessageMenu(target, state, rows, presence, actions, onBack)
        is PanelMenuTarget.Answer -> AnswerMenu(target, state, voice, rows, presence, actions, onBack)
        is PanelMenuTarget.Step -> StepMenu(target, state, snapshot, rows, presence, actions, onBack)
        is PanelMenuTarget.ChatSession -> ChatSessionMenu(target, state, presence, actions, onBack)
    }
}

@Composable
private fun UserMessageMenu(
    target: PanelMenuTarget.UserMessage,
    state: AssistantState,
    rows: List<AssistantEntry>,
    presence: PhonePresence,
    actions: PanelActions,
    onBack: () -> Unit,
) {
    val entry = rows.firstOrNull { it.key == target.entryKey } as? AssistantEntry.Said ?: return
    val context = LocalContext.current
    val unanswered = AssistantRules.unanswered(state) == entry.key
    val confirmKey = "msg:${entry.key}"
    val meta = buildList {
        if (entry.text.isNotBlank()) add(floatingWordCount(entry.text))
        if (entry.attachments.isNotEmpty()) add(if (entry.attachments.size == 1) "1 file" else "${entry.attachments.size} files")
        if (unanswered) add("Unanswered")
    }.joinToString(" · ")

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        InlineSubHeader("Your message", onBack = onBack)
        IdentityCard(
            badge = "Your message",
            badgeColor = IcodeColors.Accent,
            excerpt = entry.text.ifBlank { "Attachment only" },
            meta = meta.ifBlank { null },
            leading = { RoleIconTile(Icons.Outlined.ChatBubbleOutline, IcodeColors.Accent) },
        )
        if (presence.confirmDeleteKey == confirmKey) {
            InlineConfirmCard(
                title = "Delete this message?",
                body = if (unanswered) "Removes this unanswered message from the chat." else "Removes this message and its turn from this chat.",
                confirmLabel = "Delete",
                onCancel = { presence.confirmDeleteKey = null },
                onConfirm = {
                    presence.confirmDeleteKey = null
                    actions.dispatch(ICodeIntent.DeleteAssistantMessage(entry.key))
                    presence.resetToChat()
                },
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (unanswered && !state.running) {
                    MenuActionRow(Icons.Outlined.Refresh, "Retry", tint = IcodeColors.Accent) {
                        presence.resetToChat()
                        actions.retry()
                    }
                }
                MenuActionRow(
                    icon = Icons.Outlined.Edit,
                    label = "Edit",
                    detail = if (unanswered) "Take back into field" else "Load into field",
                ) { actions.editMessage(entry) }
                if (entry.text.isNotBlank()) {
                    MenuActionRow(Icons.Outlined.ContentCopy, "Copy") {
                        copyText(context, "Message", entry.text, "Message copied", actions.dispatch)
                        presence.resetToChat()
                    }
                    MenuActionRow(Icons.Outlined.SelectAll, "Select text", chevron = true) {
                        presence.openSelectText("Select text", "Your message", entry.text)
                    }
                }
                MenuActionRow(
                    icon = Icons.Outlined.DeleteOutline,
                    label = "Delete",
                    tint = IcodeColors.Error,
                    enabled = !state.running,
                ) { presence.confirmDeleteKey = confirmKey }
            }
        }
    }
}

@Composable
private fun AnswerMenu(
    target: PanelMenuTarget.Answer,
    state: AssistantState,
    voice: VoiceState,
    rows: List<AssistantEntry>,
    presence: PhonePresence,
    actions: PanelActions,
    onBack: () -> Unit,
) {
    val entry = rows.firstOrNull { it.key == target.entryKey } as? AssistantEntry.Answer ?: return
    val context = LocalContext.current
    val isLatest = rows.lastOrNull { it is AssistantEntry.Answer }?.key == entry.key
    val speaking = voice.speaking && (voice.reading == null || voice.reading == entry.key)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        InlineSubHeader("Assistant reply", onBack = onBack)
        IdentityCard(
            badge = "Assistant reply",
            badgeColor = IcodeColors.Green,
            excerpt = entry.text,
            meta = floatingWordCount(entry.text),
            leading = { IcodeBrandMark(Modifier.size(32.dp).clip(CircleShape)) },
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            MenuActionRow(Icons.Outlined.ContentCopy, "Copy") {
                copyText(context, "Answer", entry.text, "Answer copied", actions.dispatch)
                presence.resetToChat()
            }
            MenuActionRow(Icons.Outlined.SelectAll, "Select text", chevron = true) {
                presence.openSelectText("Select text", "Assistant reply", entry.text)
            }
            if (speaking) {
                MenuActionRow(Icons.Outlined.Stop, "Stop reading", tint = IcodeColors.Accent) {
                    actions.dispatch(VoiceIntent.Silence)
                    presence.resetToChat()
                }
            } else {
                MenuActionRow(Icons.AutoMirrored.Outlined.VolumeUp, "Read aloud") {
                    actions.dispatch(VoiceIntent.Read(entry.key, entry.text))
                    presence.resetToChat()
                }
            }
            if (isLatest && !state.runningHere) {
                MenuActionRow(Icons.Outlined.Refresh, "Try again") {
                    presence.resetToChat()
                    actions.retry()
                }
            }
        }
    }
}
