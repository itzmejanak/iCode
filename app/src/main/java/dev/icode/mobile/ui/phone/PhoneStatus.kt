package dev.icode.mobile.ui.phone

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ViewCarousel
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeBrandMark
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.McpQuestion
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.ui.screens.tools.McpQuestionCard

/**
 * State 11 (Needs your OK mid-work):
 * Dedicated compact floating card at the bottom of the screen with a 2-row action layout
 * (Deny | Allow in <App> on top, full-width 48 dp accent Allow once below).
 * Also handles pause hand-overs, clarifications, and MCP server questions while acting hands-off.
 */
@Composable
internal fun AskingCard(state: AssistantState, mcpQuestion: McpQuestion?, actions: PanelActions) {
    val approval = state.approval
    val pause = state.pause
    val clarification = state.clarification
    if (approval == null && pause == null && clarification == null && mcpQuestion == null) return

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 10.dp, end = 10.dp, bottom = 20.dp)
            .clip(PhonePanelTokens.CardShape)
            .background(IcodeColors.SurfaceElevated.copy(alpha = PhonePanelTokens.CARD_ALPHA))
            .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE), PhonePanelTokens.CardShape)
            .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when {
            approval != null -> ApprovalActionsContent(approval, state.workspace, actions)
            pause != null -> PauseActionsContent(pause, actions)
            clarification != null -> {
                AmberStatusBadge("Waiting for you")
                ClarificationChoicesBody(clarification, actions, titleSizeSp = 18f, onBackToChat = actions.open)
            }
            mcpQuestion != null -> {
                AmberStatusBadge("Needs your OK")
                McpQuestionCard(mcpQuestion, Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * State 13 (Done, the app is the result):
 * Compact centered pill: 36 dp iCode mark + "Done · <summary>" + "Chat" pill button.
 */
@Composable
internal fun DoneNote(note: String, onChat: () -> Unit) {
    val cleanNote = humanizePhoneText(note)
    val accent = IcodeColors.Accent
    val primary = IcodeColors.TextPrimary
    Row(
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp, bottom = 20.dp)
            .height(52.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(IcodeColors.SurfaceElevated.copy(alpha = PhonePanelTokens.CARD_ALPHA))
            .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE), RoundedCornerShape(26.dp))
            .padding(start = 8.dp, end = 6.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        IcodeBrandMark(Modifier.size(36.dp).clip(CircleShape))
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)) { append("Done") }
                if (cleanNote.isNotBlank()) withStyle(SpanStyle(color = primary)) { append(" · $cleanNote") }
            },
            style = floatingText(15f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 210.dp),
        )
        Box(
            modifier = Modifier
                .height(40.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_BUBBLE))
                .clickable(role = Role.Button, onClick = onChat)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = "Chat", style = floatingText(14f, FontWeight.SemiBold))
        }
    }
}

/**
 * Center icon inside the Acting Bubble (State 10): swaps smoothly to Android's navigation icon
 * when the agent presses Back, Home, Recents, Notifications, or Quick Settings instead of showing a toast.
 */
@Composable
internal fun ActingBubbleIcon(activeKey: PhoneKey?) {
    AnimatedContent(
        targetState = activeKey,
        transitionSpec = {
            (fadeIn(tween(KEY_SWAP_MILLIS)) + scaleIn(tween(KEY_SWAP_MILLIS), initialScale = 0.78f))
                .togetherWith(fadeOut(tween(KEY_SWAP_MILLIS)) + scaleOut(tween(KEY_SWAP_MILLIS), targetScale = 0.78f))
        },
        label = "actingKey",
    ) { key ->
        Icon(actingKeyIcon(key), contentDescription = null, tint = IcodeColors.Accent, modifier = Modifier.size(IcodeSizes.IconLg))
    }
}

internal fun actingKeyIcon(key: PhoneKey?): ImageVector = when (key) {
    PhoneKey.Back -> Icons.AutoMirrored.Outlined.ArrowBack
    PhoneKey.Home -> Icons.Outlined.Home
    PhoneKey.Recents -> Icons.Outlined.ViewCarousel
    PhoneKey.Notifications -> Icons.Outlined.Notifications
    PhoneKey.QuickSettings -> Icons.Outlined.Tune
    else -> Icons.Outlined.TouchApp
}

private const val KEY_SWAP_MILLIS = 150
