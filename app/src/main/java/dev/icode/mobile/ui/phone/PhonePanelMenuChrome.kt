package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.LocalCodeTextScale
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantStepStatus
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.LineChanges
import dev.icode.mobile.ui.copyText

/** Shared inline header bar (`←` back, centered title/subtitle, optional trailing action). */
@Composable
internal fun InlineSubHeader(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        FloatingIconButton(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Back", onClick = onBack)
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = floatingText(16f, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = floatingText(12f, color = IcodeColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
        if (trailing != null) trailing() else Spacer(Modifier.width(PhonePanelTokens.IconButtonSize))
    }
}

/** Role-badged identity preview shown at the top of every long-press action menu. */
@Composable
internal fun IdentityCard(badge: String, badgeColor: Color, excerpt: String, meta: String?, leading: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_SUBTLE))
            .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE), RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(badge.uppercase(), style = floatingText(11f, FontWeight.SemiBold, color = badgeColor), maxLines = 1)
            Text(excerpt.trim(), style = floatingText(14.5f, FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!meta.isNullOrBlank()) Text(meta, style = floatingText(12f, color = IcodeColors.TextMuted), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun RoleIconTile(icon: ImageVector, tint: Color) {
    Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
internal fun MenuActionRow(
    icon: ImageVector,
    label: String,
    detail: String? = null,
    tint: Color = IcodeColors.TextPrimary,
    chevron: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val fg = if (enabled) tint else IcodeColors.TextMuted
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = floatingText(15f, FontWeight.Medium, color = fg), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!detail.isNullOrBlank()) Text(detail, style = floatingText(12f, color = IcodeColors.TextMuted), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (chevron) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = IcodeColors.TextMuted, modifier = Modifier.size(18.dp))
    }
}

@Composable
internal fun InlineConfirmCard(title: String, body: String, confirmLabel: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(IcodeColors.Error.copy(alpha = 0.10f))
            .border(1.dp, IcodeColors.Error.copy(alpha = 0.28f), RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = floatingText(15f, FontWeight.SemiBold, color = IcodeColors.Error))
        Text(body, style = floatingText(13.5f, color = IcodeColors.TextSecondary, lineHeightRatio = 1.4f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedPillButton("Cancel", Modifier.weight(1f), height = 42.dp, onClick = onCancel)
            Box(
                modifier = Modifier.weight(1f).height(42.dp).clip(IcodeShapes.Pill).background(IcodeColors.Error)
                    .clickable(role = Role.Button, onClick = onConfirm),
                contentAlignment = Alignment.Center,
            ) {
                Text(confirmLabel, style = floatingText(14f, FontWeight.SemiBold, color = IcodeColors.OnAccent))
            }
        }
    }
}

/**
 * Inline selectable text page (`FloatingPanelRoute.SelectText`). Inherits the overlay
 * `ProvideOverlayTextContextMenu` so selection handles + Copy/Select All work natively.
 */
@Composable
internal fun InlineSelectTextView(
    title: String,
    subtitle: String,
    text: String,
    maxListHeight: Dp,
    actions: PanelActions,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        InlineSubHeader(title, subtitle, onBack = onBack)
        FloatingPinchSurface(Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxListHeight)
                    .clip(RoundedCornerShape(16.dp))
                    .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_SUBTLE))
                    .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE), RoundedCornerShape(16.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
            ) {
                SelectionContainer { Text(text, style = floatingText(15.5f * LocalCodeTextScale.current, lineHeightRatio = 1.55f)) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedPillButton("Copy all", Modifier.weight(1f), height = 44.dp) {
                copyText(context, title, text, "Copied", actions.dispatch)
            }
            Box(
                modifier = Modifier.weight(1f).height(44.dp).clip(IcodeShapes.Pill).background(IcodeColors.AccentFill)
                    .clickable(role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Text("Done", style = floatingText(14f, FontWeight.SemiBold, color = IcodeColors.OnAccent))
            }
        }
    }
}

@Composable
internal fun FloatingLineChanges(changes: LineChanges) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (changes.added > 0) Text("+${changes.added}", style = IcodeType.MonoSmall.copy(color = IcodeColors.Green))
        if (changes.removed > 0) Text("−${changes.removed}", style = IcodeType.MonoSmall.copy(color = IcodeColors.Error))
    }
}

internal fun findFloatingStep(rows: List<AssistantEntry>, entryKey: String, stepKey: String): AssistantEntry.Step? =
    when (val entry = rows.firstOrNull { it.key == entryKey }) {
        is AssistantEntry.Step -> entry.takeIf { it.key == stepKey }
        is AssistantEntry.Steps -> entry.steps.firstOrNull { it.key == stepKey }
        else -> null
    }

internal fun liveStepTerminalId(state: AssistantState, snapshot: ICodeSnapshot, step: AssistantEntry.Step): String? =
    state.turn?.terminal?.takeIf { it.callId == step.call.id && step.status == AssistantStepStatus.Running }
        ?.session?.takeIf { id -> snapshot.terminal.sessions.any { it.id == id && it.isRunning } }

internal fun floatingWordCount(text: String): String {
    val count = text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
    return if (count == 1) "1 word" else "$count words"
}
