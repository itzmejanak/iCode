package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeBottomSheet
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeConfirmSheet
import dev.icode.mobile.designsystem.IcodeListRow
import dev.icode.mobile.designsystem.IcodeMenuAction
import dev.icode.mobile.designsystem.IcodeOverflowMenu
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTextField
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.domain.AssistantSession
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.RelativeTime
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.ui.LocalICodeGateway

/**
 * The workspace's chats, newest first: open one, delete one, share one, or start another. Over other
 * apps a chat is not shared: Android's share sheet is iCode's to show (docs/voice-and-phone-control.md).
 */
@Composable
internal fun AssistantChatsSheet(state: AssistantState, modifier: Modifier, onClose: () -> Unit, shares: Boolean = true) {
    val gateway = LocalICodeGateway.current
    var query by rememberSaveable { mutableStateOf("") }
    var renaming by remember { mutableStateOf<AssistantSession?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<AssistantSession?>(null) }
    val shown = state.sessions.filter { query.isBlank() || it.title.contains(query.trim(), ignoreCase = true) }
    IcodeBottomSheet(
        title = "Chats",
        onClose = onClose,
        modifier = modifier,
        footer = {
            PrimaryButton(
                "New Chat",
                {
                    gateway.dispatch(ICodeIntent.NewAssistantChat)
                    onClose()
                },
                Modifier.fillMaxWidth(),
            )
        },
    ) {
        if (state.sessions.size > SEARCH_FROM) Search(query, "Search chats") { query = it }
        if (shown.isEmpty()) Hint(if (state.sessions.isEmpty()) "No chats in ${AssistantPlace.name(state.workspace)} yet" else "No chat matches")
        shown.forEach { session ->
            val working = state.turn?.let { it.workspace == state.workspace && it.session == session.id } == true
            IcodeListRow(
                title = session.title,
                subtitle = if (working) "Working…" else RelativeTime.since(session.updatedAt),
                subtitleStyle = IcodeType.Caption,
                selected = session.id == state.session,
                onClick = {
                    gateway.dispatch(ICodeIntent.OpenAssistantSession(session.id))
                    onClose()
                },
                trailing = {
                    IcodeOverflowMenu(
                        contentDescription = "Options for ${session.title}",
                        actions = listOfNotNull(
                            IcodeMenuAction("Rename", Icons.Outlined.Edit, { renaming = session; renameDraft = session.title }),
                            IcodeMenuAction("Duplicate", Icons.Outlined.FileCopy, { gateway.dispatch(ICodeIntent.DuplicateAssistantSession(session.id)); onClose() }),
                            IcodeMenuAction("Share", Icons.Outlined.Share, { gateway.dispatch(ICodeIntent.ExportAssistantSession(session.id)) }, enabled = !working).takeIf { shares },
                            IcodeMenuAction("Delete", Icons.Outlined.DeleteOutline, { deleting = session }, enabled = !working, destructive = true, beginsGroup = true),
                        ),
                    )
                },
            )
        }
    }
    renaming?.let { session ->
        IcodeConfirmSheet(
            title = "Rename chat",
            confirmLabel = "Save",
            confirmEnabled = renameDraft.isNotBlank(),
            onConfirm = {
                gateway.dispatch(ICodeIntent.RenameAssistantSession(session.id, renameDraft.trim()))
                renaming = null
            },
            onDismiss = { renaming = null },
        ) {
            IcodeTextField(renameDraft, { renameDraft = it }, Modifier.fillMaxWidth(), placeholder = "Chat name")
        }
    }
    deleting?.let { session ->
        IcodeConfirmSheet(
            title = "Delete this chat?",
            message = "“${session.title}” is deleted from this phone. Every change the assistant made stays in the files.",
            confirmLabel = "Delete",
            onConfirm = {
                gateway.dispatch(ICodeIntent.DeleteAssistantSession(session.id))
                deleting = null
            },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
internal fun Search(query: String, placeholder: String, literal: Boolean = false, onQuery: (String) -> Unit) {
    IcodeTextField(query, onQuery, Modifier.fillMaxWidth(), placeholder = placeholder, leadingIcon = Icons.Outlined.Search, literal = literal)
}

@Composable
internal fun Hint(text: String) {
    Text(text, style = IcodeType.Caption.copy(color = IcodeColors.TextMuted), modifier = Modifier.padding(vertical = IcodeSpacing.Space2))
}

/** Chats are searched once there are more than fit a sheet. */
private const val SEARCH_FROM = 8
