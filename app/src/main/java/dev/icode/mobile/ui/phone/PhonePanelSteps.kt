package dev.icode.mobile.ui.phone

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Pause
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeBrandMark
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpinner
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantStepRules
import dev.icode.mobile.domain.AssistantStepStatus

/** Assistant header row: 24 dp circular iCode mark + "iCode" + optional right-aligned waiting badge. */
@Composable
internal fun AssistantHeader(waiting: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IcodeBrandMark(Modifier.size(24.dp).clip(CircleShape))
        Text("iCode", style = floatingText(15f, FontWeight.Medium), modifier = Modifier.weight(1f))
        if (waiting) AmberStatusBadge("Waiting for you", spacing = 6.dp)
    }
}

/** State 12 & 15: Single human-readable step line with accurate green/accent/muted/error state icons. */
@Composable
internal fun FloatingStepRow(step: AssistantEntry.Step) {
    val label = humanizePhoneText(step.call.summary)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        when (step.status) {
            AssistantStepStatus.Running, AssistantStepStatus.Asking -> Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                IcodeSpinner(Modifier.size(12.dp), size = null, color = IcodeColors.Accent, strokeWidth = 2.dp)
            }
            AssistantStepStatus.Failed -> Icon(Icons.Outlined.Close, null, tint = IcodeColors.Error, modifier = Modifier.size(16.dp))
            AssistantStepStatus.Queued -> Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(IcodeColors.TextMuted))
            }
            AssistantStepStatus.Done -> Icon(Icons.Outlined.Check, null, tint = IcodeColors.Green, modifier = Modifier.size(16.dp))
        }
        Text(
            text = label,
            style = floatingText(
                sizeSp = 15f,
                color = when (step.status) {
                    AssistantStepStatus.Failed -> IcodeColors.Error
                    AssistantStepStatus.Running, AssistantStepStatus.Asking -> IcodeColors.TextPrimary
                    AssistantStepStatus.Queued -> IcodeColors.TextMuted
                    AssistantStepStatus.Done -> IcodeColors.TextSecondary
                },
            ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** State 7: Animated shimmer gradient on "Thinking…"; static when system animations are off. */
@Composable
internal fun ThinkingShimmerText() {
    val moving = remember { ValueAnimator.areAnimatorsEnabled() }
    val shift by rememberInfiniteTransition(label = "thinking_shimmer").animateFloat(
        initialValue = -150f,
        targetValue = 350f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing)),
        label = "shift",
    )
    val style = if (moving) {
        val brush = Brush.linearGradient(listOf(IcodeColors.TextMuted, IcodeColors.TextPrimary, IcodeColors.TextMuted), Offset(shift, 0f), Offset(shift + 160f, 0f))
        floatingText(15f).copy(brush = brush)
    } else {
        floatingText(15f, color = IcodeColors.TextSecondary)
    }
    Text("Thinking…", style = style)
}

/** State 12 fallback line when looking in before the first step entry is recorded. */
@Composable
internal fun ActiveStepLine(step: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            IcodeSpinner(Modifier.size(12.dp), size = null, color = IcodeColors.Accent, strokeWidth = 2.dp)
        }
        Text(text = humanizePhoneText(step), style = floatingText(15f), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** State 12: Amber pause banner shown while looking in on hands-off phone work. */
@Composable
internal fun LookingBanner() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .clip(PhonePanelTokens.BannerShape)
            .background(IcodeColors.Amber.copy(alpha = PhonePanelTokens.BANNER_ALPHA))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Outlined.Pause, contentDescription = null, tint = IcodeColors.Amber, modifier = Modifier.size(IcodeSizes.IconSm))
        Text(text = "Waits while you look. Close to let it go on.", style = floatingText(14f, color = IcodeColors.Amber))
    }
}

/** State 14: Compact collapsible pill summarizing completed tool steps cleanly. */
@Composable
internal fun CollapsibleStepsPill(steps: List<AssistantEntry.Step>) {
    var expanded by remember { mutableStateOf(false) }
    val summary = remember(steps) { humanizeStepsSummary(steps) }
    if (summary.isEmpty()) return
    val status = remember(steps) { AssistantStepRules.status(steps) }
    val failed = status == AssistantStepStatus.Failed
    val running = status == AssistantStepStatus.Running || status == AssistantStepStatus.Asking

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .height(32.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_SUBTLE))
                .clickable(role = Role.Button) { expanded = !expanded }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                running -> IcodeSpinner(Modifier.size(12.dp), size = null, color = IcodeColors.Accent, strokeWidth = 2.dp)
                failed -> Icon(Icons.Outlined.Close, null, tint = IcodeColors.Error, modifier = Modifier.size(14.dp))
                else -> Icon(Icons.Outlined.Check, null, tint = IcodeColors.Green, modifier = Modifier.size(14.dp))
            }
            Text(
                text = summary,
                style = floatingText(13f, FontWeight.Medium, color = IcodeColors.TextSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                if (expanded) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = IcodeColors.TextSecondary,
                modifier = Modifier.size(14.dp),
            )
        }
        if (expanded) {
            Column(Modifier.padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                steps.forEach { step -> FloatingStepRow(step) }
            }
        }
    }
}

/** State 15: Couldn't finish explanation + Show me the app / Try again pill buttons. */
@Composable
internal fun CouldntFinishBlock(message: String, actions: PanelActions) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text = humanizePhoneText(message), style = floatingText(16f, lineHeightRatio = 1.5f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedPillButton("Show me the app", Modifier.weight(1f), height = 46.dp, fontSizeSp = 15f, onClick = actions.close)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
                    .clip(IcodeShapes.Pill)
                    .background(IcodeColors.Accent)
                    .clickable(role = Role.Button, onClick = actions.retry),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = "Try again", style = floatingText(15f, FontWeight.SemiBold, color = IcodeColors.OnAccent), maxLines = 1)
            }
        }
    }
}
