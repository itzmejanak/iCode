package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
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
import dev.icode.mobile.domain.ChatPlace
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.RelativeTime
import dev.icode.mobile.domain.WorkspaceSummary
import dev.icode.mobile.domain.phone.PanelMenuTarget
import java.util.Calendar

/** Inline Chats view: Option C horizontal workspace chip rail (#72), search filter, timestamps, inline rename, and `⋯`/long-press menus. */
@Composable
internal fun InlineChatsPicker(
    state: AssistantState,
    workspaces: List<WorkspaceSummary>,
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
    val places = remember(workspaces, activeWorkspaceLocation, state.workspace) {
        AssistantPlace.places(workspaces, activeWorkspaceLocation, state.workspace)
    }
    val query = presence.chatsQuery.trim()
    val filtered = remember(state.sessions, query) {
        if (query.isEmpty()) state.sessions else state.sessions.filter { it.title.contains(query, ignoreCase = true) }
    }
    val (today, earlier) = remember(filtered, todayStart) { filtered.partition { it.updatedAt >= todayStart } }
    val placeLabel = state.workspace?.let(AssistantPlace::name) ?: AssistantPlace.HOME_LABEL

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        InlineSubHeader("Chats", onBack = onBack, trailing = {
            FloatingIconButton(Icons.Outlined.Settings, "Assistant settings", iconSize = 21.dp) { onBack(); actions.settings() }
        })

        PlaceChipRail(places, selectedLocation = state.workspace) { place ->
            actions.dispatch(ICodeIntent.OpenAssistantPlace(place.location))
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

/** Option C (#72): 1-tap horizontal scrollable place chips covering every workspace + Home (~). */
@Composable
private fun PlaceChipRail(places: List<ChatPlace>, selectedLocation: String?, onSelect: (ChatPlace) -> Unit) {
    val listState = rememberLazyListState()
    val selectedIndex = places.indexOfFirst { it.location == selectedLocation }
    LaunchedEffect(selectedIndex) {
        if (selectedIndex >= 0) listState.animateScrollToItem(selectedIndex)
    }
    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(places, key = { it.location ?: "__home__" }) { place ->
            val selected = place.location == selectedLocation
            val fill = if (selected) IcodeColors.AccentFill.copy(alpha = 0.16f) else IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_SUBTLE)
            val border = if (selected) IcodeColors.Accent else IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE)
            Row(
                modifier = Modifier
                    .height(34.dp)
                    .clip(IcodeShapes.Pill)
                    .background(fill)
                    .border(1.dp, border, IcodeShapes.Pill)
                    .clickable(role = Role.Button, onClickLabel = "Show chats in ${place.label}") { onSelect(place) }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    if (place.isHome) Icons.Outlined.Home else Icons.Outlined.FolderOpen,
                    contentDescription = null,
                    tint = if (selected) IcodeColors.Accent else IcodeColors.TextSecondary,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = place.label,
                    style = floatingText(13f, if (selected) FontWeight.SemiBold else FontWeight.Medium, color = if (selected) IcodeColors.TextPrimary else IcodeColors.TextSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (place.active) {
                    Box(Modifier.size(5.dp).clip(CircleShape).background(if (selected) IcodeColors.Accent else IcodeColors.Green))
                }
            }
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
            .background(IcodeColors.AccentFill.copy(alpha = 0.08f))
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
