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
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.LocalCodeTextScale
import dev.icode.mobile.designsystem.scaledBy
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantStepRules
import dev.icode.mobile.domain.AssistantStepStatus
import dev.icode.mobile.domain.AssistantToolKind

/** Assistant header row: 24 dp circular iCode mark + "iCode" + optional right-aligned waiting badge. */
@Composable
internal fun AssistantHeader(waiting: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IcodeBrandMark(Modifier.size(24.dp).clip(CircleShape))
        Text("iCode", style = floatingText(15f, FontWeight.Medium), modifier = Modifier.weight(1f))
        if (waiting) AmberStatusBadge("Waiting for you", spacing = 6.dp)
    }
}

/** Interactive step line: tap inspects its detail, hold opens file/command step actions. */
@Composable
internal fun FloatingStepRow(
    step: AssistantEntry.Step,
    onTap: (() -> Unit)? = null,
    onHold: (() -> Unit)? = null,
) {
    val label = humanizePhoneText(step.call.summary)
    val mono = step.call.kind == AssistantToolKind.Command
    val changes = remember(step) { AssistantStepRules.changes(listOf(step)) }
    val textColor = when (step.status) {
        AssistantStepStatus.Failed -> IcodeColors.Error
        AssistantStepStatus.Running, AssistantStepStatus.Asking -> IcodeColors.TextPrimary
        AssistantStepStatus.Queued -> IcodeColors.TextMuted
        AssistantStepStatus.Done -> IcodeColors.TextSecondary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .floatingRowGesture(
                enabled = onTap != null || onHold != null,
                onTap = onTap,
                onHold = onHold,
                tapLabel = "Inspect step",
                holdLabel = "Step options",
            )
            .padding(horizontal = 4.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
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
        val textScale = LocalCodeTextScale.current
        Text(
            text = label,
            style = if (mono) IcodeType.MonoSmall.scaledBy(textScale).copy(color = textColor) else floatingText(14.5f * textScale, color = textColor),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        changes?.let { FloatingLineChanges(it) }
        if (onTap != null) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = IcodeColors.TextMuted, modifier = Modifier.size(15.dp))
        }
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

/**
 * Interactive pill summarizing a step run: tapping opens the inline rail page (`StepsRun`)
 * or single-step detail (`StepDetail`); holding opens step options.
 */
@Composable
internal fun CollapsibleStepsPill(
    steps: List<AssistantEntry.Step>,
    onOpenRun: () -> Unit,
    onHold: () -> Unit,
) {
    val summary = remember(steps) { humanizeStepsSummary(steps) }
    if (summary.isEmpty()) return
    val status = remember(steps) { AssistantStepRules.status(steps) }
    val changes = remember(steps) { AssistantStepRules.changes(steps) }
    val failed = status == AssistantStepStatus.Failed
    val running = status == AssistantStepStatus.Running || status == AssistantStepStatus.Asking

    Row(
        modifier = Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_SUBTLE))
            .floatingRowGesture(onTap = onOpenRun, onHold = onHold, tapLabel = "Inspect steps", holdLabel = "Step options")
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
        changes?.let { FloatingLineChanges(it) }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(15.dp))
    }
}

/** State 15: Couldn't finish explanation + Show target app (or Open in iCode) / Try again pill buttons. */
@Composable
internal fun CouldntFinishBlock(message: String, lastAppLabel: String?, actions: PanelActions) {
    val openLabel = if (lastAppLabel.isNullOrBlank()) "Open in iCode" else "Show $lastAppLabel"
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text = humanizePhoneText(message), style = floatingText(16f, lineHeightRatio = 1.5f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedPillButton(openLabel, Modifier.weight(1f), height = 46.dp, fontSizeSp = 15f, onClick = actions.showApp)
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
