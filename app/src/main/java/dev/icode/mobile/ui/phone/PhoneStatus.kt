package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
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
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.pear.PearHead
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.phone.StepWords
import kotlin.math.abs

internal fun hasActivePhoneWork(snapshot: ICodeSnapshot?): Boolean =
    snapshot != null && (
        snapshot.assistant.turn != null ||
            snapshot.codingAgents.runningCommands.isNotEmpty() ||
            snapshot.codingAgents.pendingActions.isNotEmpty()
        )

/**
 * State 13 (Done, the app is the result):
 * Top-anchored compact banner clear of bottom host controls and keyboards. Uses a flexible weighted
 * summary (up to 2 lines) so the trailing "Chat" action and dismiss button can never be pushed off
 * screen or clipped at any summary length, screen width, or font scale; swipe up/sideways to dismiss.
 */
@Composable
internal fun DoneNote(note: String, onChat: () -> Unit, onDismiss: () -> Unit) {
    val cleanNote = StepWords.plain(note)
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
        PearHead(32.dp)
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

private val DISMISS_DRAG_DP = 28.dp
private val DONE_OUTER_MARGIN = 24.dp
private val MIN_DONE_WIDTH = 220.dp
