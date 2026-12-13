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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.AssistantSession
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ICodeIntent
import java.util.Calendar

/**
 * State 6 (Inline Chats): lives inside the exact same floating bottom panel as Model (State 5)
 * and Add (State 4), wrapping tightly to content with an inline workspace switcher, Today/Earlier
 * chat groups, and a pinned bottom "+ New chat" pill.
 */
@Composable
internal fun InlineChatsPicker(
    state: AssistantState,
    activeWorkspaceLocation: String?,
    actions: PanelActions,
    maxListHeight: Dp,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
) {
    val todayStart = remember {
        Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    val (today, earlier) = remember(state.sessions, todayStart) { state.sessions.partition { it.updatedAt >= todayStart } }
    var pickingPlace by remember { mutableStateOf(false) }
    val placeLabel = state.workspace?.let(AssistantPlace::name) ?: HOME_LABEL

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FloatingIconButton(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Back", onClick = onBack)
            Text("Chats", style = floatingText(17f, FontWeight.SemiBold), textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            FloatingIconButton(Icons.Outlined.Settings, "Assistant settings", iconSize = 21.dp) {
                onBack()
                actions.settings()
            }
        }

        InlinePlaceRow(
            placeLabel = placeLabel,
            inWorkspace = state.workspace != null,
            activeWorkspaceLocation = activeWorkspaceLocation,
            chatCount = state.sessions.size,
            expanded = pickingPlace,
            onToggle = { pickingPlace = !pickingPlace },
            onChoose = { inWorkspace ->
                actions.dispatch(ICodeIntent.OpenAssistant(inWorkspace = inWorkspace))
                pickingPlace = false
            },
        )

        if (state.sessions.isEmpty()) {
            Text(
                text = "No chats in $placeLabel yet",
                style = floatingText(14f, color = IcodeColors.TextMuted),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 22.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = maxListHeight),
            ) {
                chatsSectionGroup("TODAY", today, state, actions, onBack)
                chatsSectionGroup("EARLIER", earlier, state, actions, onBack)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 4.dp, top = 2.dp)
                .height(48.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_BUBBLE))
                .clickable(role = Role.Button) {
                    actions.dispatch(ICodeIntent.NewAssistantChat)
                    onBack()
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            Icon(Icons.Outlined.Add, contentDescription = null, tint = IcodeColors.TextPrimary, modifier = Modifier.size(IcodeSizes.IconMd))
            Text("New chat", style = floatingText(15f, FontWeight.SemiBold))
        }
    }
}

@Composable
private fun InlinePlaceRow(
    placeLabel: String,
    inWorkspace: Boolean,
    activeWorkspaceLocation: String?,
    chatCount: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    onChoose: (inWorkspace: Boolean) -> Unit,
) {
    val canSwitch = activeWorkspaceLocation != null
    val softIcon = iconButtonTint()
    val borderColor = if (canSwitch && expanded) IcodeColors.Accent else IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_SUBTLE)
    val pillIcon = if (inWorkspace) Icons.Outlined.FolderOpen else Icons.Outlined.Home

    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .border(1.dp, borderColor, RoundedCornerShape(18.dp))
                        .then(if (canSwitch) Modifier.clickable(role = Role.Button, onClick = onToggle) else Modifier)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(pillIcon, contentDescription = null, tint = if (canSwitch && expanded) IcodeColors.Accent else softIcon, modifier = Modifier.size(IcodeSizes.IconSm))
                    Text(
                        text = placeLabel,
                        style = floatingText(13.5f, FontWeight.Medium, color = if (canSwitch && expanded) IcodeColors.TextPrimary else softIcon),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (canSwitch) {
                        Icon(if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(14.dp))
                    }
                }
            }
            if (chatCount > 0) {
                Text(if (chatCount == 1) "1 chat" else "$chatCount chats", style = floatingText(12f, color = IcodeColors.TextMuted), modifier = Modifier.padding(end = 8.dp))
            }
        }

        if (canSwitch && expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_SUBTLE))
                    .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE), RoundedCornerShape(14.dp))
                    .padding(4.dp),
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
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_PILL) else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconSm))
        Text(label, style = floatingText(14f, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (selected) Icon(Icons.Outlined.Check, contentDescription = "Chosen", tint = IcodeColors.Accent, modifier = Modifier.size(IcodeSizes.IconMd))
    }
}

private fun LazyListScope.chatsSectionGroup(
    label: String,
    sessions: List<AssistantSession>,
    state: AssistantState,
    actions: PanelActions,
    onBack: () -> Unit,
) {
    if (sessions.isEmpty()) return
    item(key = "section_$label") {
        Text(
            text = label,
            style = floatingText(11.5f, FontWeight.Medium, color = IcodeColors.TextSecondary).copy(letterSpacing = 0.06.em),
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 4.dp),
        )
    }
    items(sessions, key = { it.id }) { session ->
        val working = state.turn?.let { it.workspace == state.workspace && it.session == session.id } == true
        InlineChatRow(session, selected = session.id == state.session, working = working) {
            actions.dispatch(ICodeIntent.OpenAssistantSession(session.id))
            onBack()
        }
    }
}

@Composable
private fun InlineChatRow(session: AssistantSession, selected: Boolean, working: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_PILL) else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(session.title, style = floatingText(15f, if (selected) FontWeight.Medium else FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (working) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(IcodeColors.Accent))
                Text("Working", style = floatingText(12f, FontWeight.Medium, color = IcodeColors.Accent))
            }
        } else if (selected) {
            Icon(Icons.Outlined.Check, contentDescription = "Active", tint = IcodeColors.Accent, modifier = Modifier.size(IcodeSizes.IconMd))
        }
    }
}

private const val HOME_LABEL = "Home (~)"
