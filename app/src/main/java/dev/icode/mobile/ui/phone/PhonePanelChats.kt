package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.AssistantSession
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.RelativeTime
import dev.icode.mobile.domain.phone.PanelMenuTarget
import java.util.Calendar

/** Inline Chats view: search filter, workspace switcher, relative timestamps, inline rename, and `⋯`/long-press menus. */
@Composable
internal fun InlineChatsPicker(
    state: AssistantState,
    activeWorkspaceLocation: String?,
    presence: PhonePresence,
    actions: PanelActions,
    maxListHeight: Dp,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
) {
    val todayStart = remember {
        Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    val query = presence.chatsQuery.trim()
    val filtered = remember(state.sessions, query) {
        if (query.isEmpty()) state.sessions else state.sessions.filter { it.title.contains(query, ignoreCase = true) }
    }
    val (today, earlier) = remember(filtered, todayStart) { filtered.partition { it.updatedAt >= todayStart } }
    var pickingPlace by remember { mutableStateOf(false) }
    val placeLabel = state.workspace?.let(AssistantPlace::name) ?: HOME_LABEL

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        InlineSubHeader("Chats", onBack = onBack, trailing = {
            FloatingIconButton(Icons.Outlined.Settings, "Assistant settings", iconSize = 21.dp) { onBack(); actions.settings() }
        })

        InlinePlaceRow(placeLabel, state.workspace != null, activeWorkspaceLocation, state.sessions.size, pickingPlace, { pickingPlace = !pickingPlace }) {
            actions.dispatch(ICodeIntent.OpenAssistant(it))
            pickingPlace = false
        }
        if (state.sessions.isNotEmpty()) ChatsSearchBar(presence.chatsQuery) { presence.chatsQuery = it }

        when {
            state.sessions.isEmpty() -> Text("No chats in $placeLabel yet", style = floatingText(14f, color = IcodeColors.TextMuted), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 20.dp))
            filtered.isEmpty() -> Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("No chats match “$query”", style = floatingText(14f, color = IcodeColors.TextMuted))
                OutlinedPillButton("Clear search", height = 34.dp, fontSizeSp = 13f) { presence.chatsQuery = "" }
            }
            else -> LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = maxListHeight)) {
                chatsSectionGroup("TODAY", today, state, presence, actions, onBack)
                chatsSectionGroup("EARLIER", earlier, state, presence, actions, onBack)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(46.dp).clip(RoundedCornerShape(23.dp))
                .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_BUBBLE))
                .clickable(role = Role.Button) { actions.dispatch(ICodeIntent.NewAssistantChat); onBack() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            Icon(Icons.Outlined.Add, contentDescription = null, tint = IcodeColors.TextPrimary, modifier = Modifier.size(IcodeSizes.IconMd))
            Text("New chat", style = floatingText(15f, FontWeight.SemiBold))
        }
    }
}

@Composable
private fun ChatsSearchBar(query: String, onQuery: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(40.dp).clip(IcodeShapes.Pill)
            .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_SUBTLE))
            .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE), IcodeShapes.Pill)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Outlined.Search, contentDescription = null, tint = IcodeColors.TextMuted, modifier = Modifier.size(18.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) Text("Search chats…", style = floatingText(14f, color = IcodeColors.TextMuted), maxLines = 1)
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = floatingText(14f),
                cursorBrush = SolidColor(IcodeColors.Accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Box(Modifier.size(28.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Clear search") { onQuery("") }, contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Close, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun InlinePlaceRow(placeLabel: String, inWorkspace: Boolean, activeWorkspaceLocation: String?, chatCount: Int, expanded: Boolean, onToggle: () -> Unit, onChoose: (Boolean) -> Unit) {
    val canSwitch = activeWorkspaceLocation != null
    val softIcon = iconButtonTint()
    val borderColor = if (canSwitch && expanded) IcodeColors.Accent else IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_SUBTLE)
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                Row(
                    modifier = Modifier.height(34.dp).clip(RoundedCornerShape(17.dp)).border(1.dp, borderColor, RoundedCornerShape(17.dp))
                        .then(if (canSwitch) Modifier.clickable(role = Role.Button, onClick = onToggle) else Modifier).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(if (inWorkspace) Icons.Outlined.FolderOpen else Icons.Outlined.Home, null, tint = if (canSwitch && expanded) IcodeColors.Accent else softIcon, modifier = Modifier.size(IcodeSizes.IconSm))
                    Text(placeLabel, style = floatingText(13.5f, FontWeight.Medium, color = if (canSwitch && expanded) IcodeColors.TextPrimary else softIcon), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (canSwitch) Icon(if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown, null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(14.dp))
                }
            }
            if (chatCount > 0) Text(if (chatCount == 1) "1 chat" else "$chatCount chats", style = floatingText(12f, color = IcodeColors.TextMuted), modifier = Modifier.padding(end = 6.dp))
        }
        if (canSwitch && expanded) {
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_SUBTLE))
                    .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE), RoundedCornerShape(14.dp)).padding(4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                PlaceOptionRow(Icons.Outlined.FolderOpen, AssistantPlace.name(activeWorkspaceLocation), selected = inWorkspace) { onChoose(true) }
                PlaceOptionRow(Icons.Outlined.Home, HOME_LABEL, selected = !inWorkspace) { onChoose(false) }
            }
        }
    }
}

@Composable
private fun PlaceOptionRow(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(10.dp))
            .background(if (selected) IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_PILL) else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconSm))
        Text(label, style = floatingText(14f, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (selected) Icon(Icons.Outlined.Check, contentDescription = "Chosen", tint = IcodeColors.Accent, modifier = Modifier.size(IcodeSizes.IconMd))
    }
}

private fun LazyListScope.chatsSectionGroup(label: String, sessions: List<AssistantSession>, state: AssistantState, presence: PhonePresence, actions: PanelActions, onBack: () -> Unit) {
    if (sessions.isEmpty()) return
    item(key = "section_$label") {
        Text(label, style = floatingText(11.5f, FontWeight.Medium, color = IcodeColors.TextSecondary).copy(letterSpacing = 0.06.em), modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp))
    }
    items(sessions, key = { it.id }) { session ->
        if (presence.renamingSessionId == session.id) {
            InlineRenameChatRow(
                draft = presence.renameDraft,
                onChange = { presence.renameDraft = it },
                onSave = {
                    val trimmed = presence.renameDraft.trim()
                    if (trimmed.isNotEmpty()) actions.dispatch(ICodeIntent.RenameAssistantSession(session.id, trimmed))
                    presence.cancelInlineRename()
                },
                onCancel = presence::cancelInlineRename,
            )
        } else {
            val working = state.turn?.let { it.workspace == state.workspace && it.session == session.id } == true
            InlineChatRow(session, session.id == state.session, working, { actions.dispatch(ICodeIntent.OpenAssistantSession(session.id)); onBack() }) {
                presence.openMenu(PanelMenuTarget.ChatSession(session.id))
            }
        }
    }
}

@Composable
private fun InlineChatRow(session: AssistantSession, selected: Boolean, working: Boolean, onOpen: () -> Unit, onMenu: () -> Unit) {
    val whenText = remember(session.updatedAt) { RelativeTime.since(session.updatedAt) }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(14.dp))
            .background(if (selected) IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_PILL) else Color.Transparent)
            .floatingRowGesture(onTap = onOpen, onHold = onMenu, tapLabel = "Open ${session.title}", holdLabel = "Options for ${session.title}")
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(session.title, style = floatingText(15f, if (selected) FontWeight.Medium else FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (working) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(IcodeColors.Accent))
                    Text("Working · $whenText", style = floatingText(12f, FontWeight.Medium, color = IcodeColors.Accent), maxLines = 1)
                } else {
                    Text(whenText, style = floatingText(12f, color = IcodeColors.TextMuted), maxLines = 1)
                }
            }
        }
        if (selected && !working) Icon(Icons.Outlined.Check, contentDescription = "Active", tint = IcodeColors.Accent, modifier = Modifier.size(18.dp))
        FloatingIconButton(Icons.Outlined.MoreHoriz, "Chat options", iconSize = 20.dp, onClick = onMenu)
    }
}

@Composable
private fun InlineRenameChatRow(draft: String, onChange: (String) -> Unit, onSave: () -> Unit, onCancel: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp))
            .background(IcodeColors.Accent.copy(alpha = 0.08f))
            .border(1.dp, IcodeColors.Accent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BasicTextField(
            value = draft,
            onValueChange = onChange,
            singleLine = true,
            textStyle = floatingText(15f, FontWeight.Medium),
            cursorBrush = SolidColor(IcodeColors.Accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onSave() }),
            modifier = Modifier.weight(1f).focusRequester(focus),
        )
        FloatingIconButton(Icons.Outlined.Check, "Save name", tint = IcodeColors.Accent, iconSize = 20.dp, enabled = draft.isNotBlank(), onClick = onSave)
        FloatingIconButton(Icons.Outlined.Close, "Cancel rename", iconSize = 18.dp, onClick = onCancel)
    }
}

private const val HOME_LABEL = "Home (~)"
