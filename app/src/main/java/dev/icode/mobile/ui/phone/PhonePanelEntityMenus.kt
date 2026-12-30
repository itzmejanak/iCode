package dev.icode.mobile.ui.phone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Difference
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.RelativeTime
import dev.icode.mobile.domain.WorkspaceRuntimePath
import dev.icode.mobile.domain.phone.FloatingPanelRoute
import dev.icode.mobile.domain.phone.PanelMenuTarget
import dev.icode.mobile.domain.word
import dev.icode.mobile.ui.copyText
import java.io.File

/** Role-badged long-press drawer for a single file, command, or tool step. */
@Composable
internal fun StepMenu(
    target: PanelMenuTarget.Step,
    state: AssistantState,
    snapshot: ICodeSnapshot,
    rows: List<AssistantEntry>,
    presence: PhonePresence,
    actions: PanelActions,
    onBack: () -> Unit,
) {
    val step = findFloatingStep(rows, target.entryKey, target.stepKey) ?: return
    val context = LocalContext.current
    val workspace = state.workspace
    val relFile = step.call.file?.takeIf { it != "." }
    val fileLocation = if (workspace != null && relFile != null) File(workspace, relFile).path else null
    val gitChange = fileLocation?.let { AssistantRules.gitChangeOf(it, snapshot.gitRepository, snapshot.gitChanges) }
    val isFile = relFile != null
    val roleLabel = when {
        isFile -> "File step"
        step.call.command != null -> "Command step"
        else -> AssistantToolName.canonical(step.call.known)?.title ?: "Step"
    }
    val badgeColor = if (isFile) IcodeColors.Blue else IcodeColors.Green

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        InlineSubHeader(roleLabel, onBack = onBack)
        IdentityCard(
            badge = roleLabel,
            badgeColor = badgeColor,
            excerpt = if (isFile) relFile.substringAfterLast('/') else humanizePhoneText(step.call.summary),
            meta = if (isFile) "$relFile · ${step.status.word}" else step.status.word,
            leading = { RoleIconTile(if (isFile) Icons.Outlined.Description else Icons.Outlined.Terminal, badgeColor) },
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            MenuActionRow(Icons.Outlined.Visibility, "Inspect step", chevron = true) {
                presence.replaceTopRoute(FloatingPanelRoute.StepDetail(target.entryKey, target.stepKey))
            }
            if (isFile && fileLocation != null && workspace != null) {
                MenuActionRow(Icons.Outlined.Description, "Open in Editor") { actions.openFileInEditor(fileLocation) }
                if (gitChange != null) {
                    MenuActionRow(Icons.Outlined.Difference, "Show Changes") { actions.openDiffInICode(gitChange) }
                }
                val runtimePath = WorkspaceRuntimePath.within(workspace, WorkspaceRuntimePath.of(AssistantPlace.name(workspace)), fileLocation)
                MenuActionRow(Icons.Outlined.ContentCopy, "Copy path") {
                    copyText(context, "Path", runtimePath, "Path copied", actions.dispatch)
                    presence.dismissSubView()
                }
            } else {
                step.call.command?.takeIf { it.isNotBlank() }?.let { command ->
                    MenuActionRow(Icons.Outlined.ContentCopy, "Copy command") {
                        copyText(context, "Command", command, "Command copied", actions.dispatch)
                        presence.dismissSubView()
                    }
                }
                step.output?.takeIf { it.isNotBlank() }?.let { output ->
                    MenuActionRow(Icons.Outlined.ContentCopy, "Copy output") {
                        copyText(context, "Output", output, "Output copied", actions.dispatch)
                        presence.dismissSubView()
                    }
                }
                if (step.call.command.isNullOrBlank() && step.output.isNullOrBlank()) {
                    MenuActionRow(Icons.Outlined.ContentCopy, "Copy summary") {
                        copyText(context, "Step", humanizePhoneText(step.call.summary), "Step copied", actions.dispatch)
                        presence.dismissSubView()
                    }
                }
            }
        }
    }
}

/** Role-badged action drawer for a chat session row (opened by `⋯` or long press in Chats). */
@Composable
internal fun ChatSessionMenu(
    target: PanelMenuTarget.ChatSession,
    state: AssistantState,
    presence: PhonePresence,
    actions: PanelActions,
    onBack: () -> Unit,
) {
    val session = state.sessions.firstOrNull { it.id == target.sessionId } ?: return
    val working = state.turn?.let { it.workspace == state.workspace && it.session == session.id } == true
    val confirmKey = "chat:${session.id}"
    val meta = if (working) "Working… · ${RelativeTime.since(session.updatedAt)}" else RelativeTime.since(session.updatedAt)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        InlineSubHeader("Chat options", onBack = onBack)
        IdentityCard(
            badge = "Chat",
            badgeColor = IcodeColors.TextSecondary,
            excerpt = session.title,
            meta = meta,
            leading = { RoleIconTile(Icons.AutoMirrored.Outlined.Chat, IcodeColors.TextSecondary) },
        )
        if (presence.confirmDeleteKey == confirmKey) {
            InlineConfirmCard(
                title = "Delete this chat?",
                body = "“${session.title}” is deleted from this phone. Every change the assistant made stays in the files.",
                confirmLabel = "Delete",
                onCancel = { presence.confirmDeleteKey = null },
                onConfirm = {
                    presence.confirmDeleteKey = null
                    actions.dispatch(ICodeIntent.DeleteAssistantSession(session.id))
                    presence.dismissSubView()
                },
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                MenuActionRow(Icons.Outlined.Edit, "Rename") { presence.startInlineRename(session.id, session.title) }
                MenuActionRow(Icons.Outlined.FileCopy, "Duplicate") {
                    actions.dispatch(ICodeIntent.DuplicateAssistantSession(session.id))
                    presence.resetToChat()
                }
                MenuActionRow(Icons.Outlined.Share, "Share", enabled = !working) {
                    actions.dispatch(ICodeIntent.ExportAssistantSession(session.id))
                    presence.dismissSubView()
                }
                MenuActionRow(Icons.Outlined.DeleteOutline, "Delete", tint = IcodeColors.Error, enabled = !working) {
                    presence.confirmDeleteKey = confirmKey
                }
            }
        }
    }
}
