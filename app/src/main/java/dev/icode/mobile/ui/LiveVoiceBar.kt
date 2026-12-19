package dev.icode.mobile.ui

import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceState
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.sin

/**
 * Option C ("Micro-Pill"): ultra-compact centered live capsule for floating over other apps and
 * for minimized in-app view — reactive 3-bar wave (tap to interrupt), crisp phase label (tap to
 * expand chat/stage), Mute, and End.
 */
@Composable
internal fun LiveVoicePill(live: LiveVoiceState, modifier: Modifier = Modifier, onExpand: (() -> Unit)? = null) {
    val gateway = LocalICodeGateway.current
    val level by gateway.voiceLevel.collectAsState()
    val accent by animateColorAsState(livePhaseColor(live.phase), tween(260), label = "pill-accent")
    val subtleBg = IcodeColors.TextPrimary.copy(alpha = 0.08f)

    Row(
        modifier = modifier
            .clip(IcodeShapes.Pill)
            .background(IcodeColors.SurfaceElevated.copy(alpha = 0.95f))
            .border(1.dp, accent.copy(alpha = 0.42f), IcodeShapes.Pill)
            .padding(start = 8.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.16f))
                .then(
                    if (live.canInterrupt) Modifier.clickable(role = Role.Button, onClickLabel = "Interrupt") { gateway.dispatch(LiveVoiceIntent.Interrupt) }
                    else if (onExpand != null) Modifier.clickable(role = Role.Button, onClickLabel = "Open live view", onClick = onExpand)
                    else Modifier,
                ),
            contentAlignment = Alignment.Center,
        ) {
            LiveWaveBars(accent, live.phase, level, count = 3, maxHeight = 16.dp, barWidth = 2.5.dp, gap = 2.5.dp)
        }

        Text(
            text = if (live.phase == LiveVoicePhase.Error) "Voice error" else livePhaseWord(live.phase),
            style = IcodeType.Body.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (live.phase == LiveVoicePhase.Error) IcodeColors.Error else IcodeColors.TextPrimary,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(end = 2.dp)
                .then(if (onExpand != null) Modifier.clickable(role = Role.Button, onClickLabel = "Open chat", onClick = onExpand) else Modifier),
        )

        LiveActionCircle(
            size = 34.dp,
            fill = if (live.muted) IcodeColors.TextPrimary else subtleBg,
            border = Color.Transparent,
            tint = if (live.muted) IcodeColors.Background else IcodeColors.TextPrimary,
            icon = if (live.muted) Icons.Outlined.MicOff else Icons.Outlined.Mic,
            label = if (live.muted) "Unmute microphone" else "Mute microphone",
            iconSize = 17.dp,
        ) { gateway.dispatch(LiveVoiceIntent.ToggleMute) }

        LiveActionCircle(
            size = 34.dp,
            fill = IcodeColors.Error.copy(alpha = 0.18f),
            border = Color.Transparent,
            tint = IcodeColors.Error,
            icon = Icons.Outlined.Close,
            label = "End live voice",
            iconSize = 17.dp,
        ) { gateway.dispatch(LiveVoiceIntent.Stop) }
    }
}

@Composable
internal fun LiveWaveBars(accent: Color, phase: LiveVoicePhase, level: Float, count: Int, maxHeight: Dp, barWidth: Dp, gap: Dp) {
    val moving = remember { ValueAnimator.areAnimatorsEnabled() }
    val tick by rememberInfiniteTransition(label = "live-bars").animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(if (phase == LiveVoicePhase.Speaking) 680 else 1150)),
        label = "bar-phase",
    )
    val smoothLevel by animateFloatAsState(level.coerceIn(0f, 1f), tween(75), label = "bar-level")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
        for (i in 0 until count) {
            val weight = 1f - ((i - (count - 1) / 2f).absoluteValue / ((count + 1) / 2f)) * 0.45f
            val fraction = when (phase) {
                LiveVoicePhase.Muted, LiveVoicePhase.Error -> 0.14f
                LiveVoicePhase.Thinking, LiveVoicePhase.Connecting -> if (moving) 0.22f + 0.18f * sin(tick + i * 0.9f).absoluteValue else 0.28f
                else -> {
                    val osc = if (moving) sin(tick + i * 1.15f).absoluteValue else 0.5f
                    (0.24f + (0.36f * osc + 0.40f * smoothLevel) * weight).coerceIn(0.18f, 1f)
                }
            }
            Box(Modifier.width(barWidth).height(maxHeight * fraction).clip(IcodeShapes.Pill).background(accent.copy(alpha = if (phase == LiveVoicePhase.Muted) 0.4f else 1f)))
        }
    }
}

@Composable
internal fun LiveActionCircle(
    size: Dp,
    fill: Color,
    border: Color,
    tint: Color,
    icon: ImageVector,
    label: String,
    iconSize: Dp = IcodeSizes.IconLg,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(size).clip(CircleShape).background(fill).border(1.dp, border, CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(iconSize)) }
}

@Composable
internal fun livePhaseColor(phase: LiveVoicePhase): Color = when (phase) {
    LiveVoicePhase.Listening, LiveVoicePhase.Connecting, LiveVoicePhase.Interrupted -> IcodeColors.Accent
    LiveVoicePhase.Speaking -> IcodeColors.Green
    LiveVoicePhase.Thinking -> IcodeColors.Amber
    LiveVoicePhase.Muted, LiveVoicePhase.Idle -> IcodeColors.TextSecondary
    LiveVoicePhase.Error -> IcodeColors.Error
}

internal fun livePhaseWord(phase: LiveVoicePhase): String = when (phase) {
    LiveVoicePhase.Connecting -> "Connecting"
    LiveVoicePhase.Listening -> "Listening"
    LiveVoicePhase.Thinking -> "Thinking"
    LiveVoicePhase.Speaking -> "Speaking"
    LiveVoicePhase.Interrupted -> "Listening"
    LiveVoicePhase.Muted -> "Muted"
    LiveVoicePhase.Error -> "Voice issue"
    LiveVoicePhase.Idle -> "Live"
}
