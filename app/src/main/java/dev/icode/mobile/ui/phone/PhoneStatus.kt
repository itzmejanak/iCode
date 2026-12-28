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
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VerticalAlignBottom
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material.icons.outlined.ViewCarousel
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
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
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.McpQuestion
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.ui.screens.tools.AgentPendingActionCards
import dev.icode.mobile.ui.screens.tools.McpQuestionCard
import kotlin.math.abs

/**
 * State 11 (Needs your OK mid-work):
 * Bounded scrollable card with a top/bottom dock toggle so the user can always view or reach the
 * host app's bottom controls underneath and action buttons are never clipped at any font scale.
 */
internal fun hasActivePhoneWork(snapshot: ICodeSnapshot?): Boolean =
    snapshot != null && (
        snapshot.assistant.turn != null ||
            snapshot.codingAgents.runningCommands.isNotEmpty() ||
            snapshot.codingAgents.pendingActions.isNotEmpty()
        )

internal fun hasAskingOverlayCard(snapshot: ICodeSnapshot): Boolean =
    snapshot.assistant.approval != null ||
        snapshot.assistant.pause != null ||
        snapshot.assistant.clarification != null ||
        (snapshot.mcp.question != null && (snapshot.assistant.turn != null || snapshot.codingAgents.runningCommands.isNotEmpty())) ||
        snapshot.codingAgents.pendingActions.isNotEmpty()

internal fun askingCardNeedsIme(snapshot: ICodeSnapshot?): Boolean {
    if (snapshot == null) return false
    if (snapshot.assistant.clarification != null) return true
    if (snapshot.assistant.approval != null || snapshot.assistant.pause != null || snapshot.mcp.question != null) return false
    return snapshot.codingAgents.pendingActions.any {
        it.kind == "question" &&
            it.options.isEmpty() &&
            (snapshot.assistant.session == null || it.localSessionId == null || it.localSessionId == snapshot.assistant.session)
    }
}

@Composable
internal fun AskingCard(
    state: AssistantState,
    mcpQuestion: McpQuestion?,
    atTop: Boolean,
    onToggleEdge: () -> Unit,
    actions: PanelActions,
    pendingActions: List<AgentPendingAction> = emptyList(),
) {
    val approval = state.approval
    val pause = state.pause
    val clarification = state.clarification
    if (approval == null && pause == null && clarification == null && mcpQuestion == null && pendingActions.isEmpty()) return
    val maxCardHeight = (LocalConfiguration.current.screenHeightDp * ASKING_MAX_SHARE).dp

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = 10.dp,
                end = 10.dp,
                top = if (atTop) 8.dp else 0.dp,
                bottom = if (atTop) 0.dp else 16.dp,
            )
            .heightIn(max = maxCardHeight)
            .clip(PhonePanelTokens.CardShape)
            .background(IcodeColors.SurfaceElevated.copy(alpha = PhonePanelTokens.CARD_ALPHA))
            .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE), PhonePanelTokens.CardShape)
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            AmberStatusBadge(
                when {
                    clarification != null -> "Waiting for you"
                    pause?.permission != null -> "Permission needed"
                    approval == null && mcpQuestion == null && pendingActions.any { it.kind == "question" } -> "Waiting for you"
                    else -> "Needs your OK"
                },
            )
            val moveIcon = if (atTop) Icons.Outlined.VerticalAlignBottom else Icons.Outlined.VerticalAlignTop
            val moveLabel = if (atTop) "Move card to bottom" else "Move card to top"
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_SUBTLE))
                    .clickable(role = Role.Button, onClickLabel = moveLabel, onClick = onToggleEdge)
                    .semantics { contentDescription = moveLabel },
                contentAlignment = Alignment.Center,
            ) {
                Icon(moveIcon, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(16.dp))
            }
        }
        when {
            approval != null -> ApprovalActionsContent(approval, state.workspace, actions, showBadge = false)
            pause != null -> PauseActionsContent(pause, actions, showBadge = false)
            clarification != null -> ClarificationChoicesBody(clarification, actions, titleSizeSp = 17f, onBackToChat = actions.open)
            mcpQuestion != null -> McpQuestionCard(mcpQuestion, Modifier.fillMaxWidth())
            pendingActions.isNotEmpty() -> AgentPendingActionCards(pendingActions, Modifier.fillMaxWidth(), sessionId = state.session)
        }
    }
}

/**
 * State 13 (Done, the app is the result):
 * Top-anchored compact banner clear of bottom host controls and keyboards. Uses a flexible weighted
 * summary (up to 2 lines) so the trailing "Chat" action and dismiss button can never be pushed off
 * screen or clipped at any summary length, screen width, or font scale; swipe up/sideways to dismiss.
 */
@Composable
internal fun DoneNote(note: String, onChat: () -> Unit, onDismiss: () -> Unit) {
    val cleanNote = humanizePhoneText(note)
    val accent = IcodeColors.Accent
    val primary = IcodeColors.TextPrimary
    val maxPillWidth = (LocalConfiguration.current.screenWidthDp.dp - DONE_OUTER_MARGIN).coerceAtLeast(MIN_DONE_WIDTH)
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }

    Row(
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .widthIn(max = maxPillWidth)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(IcodeColors.SurfaceElevated.copy(alpha = PhonePanelTokens.CARD_ALPHA))
            .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE), RoundedCornerShape(24.dp))
            .pointerInput(onDismiss) {
                val threshold = DISMISS_DRAG_DP.toPx()
                detectDragGestures(
                    onDragStart = { dragX = 0f; dragY = 0f },
                    onDragEnd = {
                        if (dragY < -threshold || abs(dragX) > threshold) onDismiss()
                    },
                ) { change, amount ->
                    change.consume()
                    dragX += amount.x
                    dragY += amount.y
                }
            }
            .padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IcodeBrandMark(Modifier.size(32.dp).clip(CircleShape))
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)) { append("Done") }
                if (cleanNote.isNotBlank()) withStyle(SpanStyle(color = primary)) { append(" · $cleanNote") }
            },
            style = floatingText(14f, lineHeightRatio = 1.3f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Box(
            modifier = Modifier
                .heightIn(min = 36.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_BUBBLE))
                .clickable(role = Role.Button, onClick = onChat)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = "Chat", style = floatingText(13.5f, FontWeight.SemiBold), maxLines = 1, softWrap = false)
        }
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = "Dismiss", onClick = onDismiss)
                .semantics { contentDescription = "Dismiss" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Close, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(16.dp))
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
private const val ASKING_MAX_SHARE = 0.56f
private val DISMISS_DRAG_DP = 28.dp
private val DONE_OUTER_MARGIN = 24.dp
private val MIN_DONE_WIDTH = 220.dp
