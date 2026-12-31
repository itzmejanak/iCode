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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.voice.LiveTranscript
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceState
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.sin

/** Compact live voice footer inside the open floating chat panel, matching the dome's tonal controls. */
@Composable
internal fun LiveVoicePanelStrip(live: LiveVoiceState, onCollapse: () -> Unit, modifier: Modifier = Modifier) {
    val gateway = LocalICodeGateway.current
    val level by gateway.voiceLevel.collectAsState()
    val words by gateway.liveTranscript.collectAsState()
    val accent by animateColorAsState(livePhaseColor(live.phase), tween(260), label = "strip-accent")
    val subtleBg = IcodeColors.TextPrimary.copy(alpha = 0.09f)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(IcodeShapes.Pill)
            .background(IcodeColors.Surface.copy(alpha = 0.90f))
            .border(1.dp, accent.copy(alpha = 0.36f), IcodeShapes.Pill)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(IcodeShapes.Pill)
                .clickable(role = Role.Button, onClickLabel = if (live.canInterrupt) "Interrupt" else "Minimize to live dome") {
                    if (live.canInterrupt) gateway.dispatch(LiveVoiceIntent.Interrupt) else onCollapse()
                }
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LiveWaveBars(accent, live.phase, level, count = 4, maxHeight = 18.dp, barWidth = 2.5.dp, gap = 3.dp)
            Text(
                text = liveWhisperText(live, words).ifBlank { livePhaseWord(live.phase) },
                style = IcodeType.Body.copy(
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (live.phase == LiveVoicePhase.Error) IcodeColors.Error else IcodeColors.TextPrimary,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        LiveActionCircle(
            size = 40.dp,
            fill = if (live.muted) IcodeColors.TextPrimary else subtleBg,
            border = Color.Transparent,
            tint = if (live.muted) IcodeColors.Background else IcodeColors.TextPrimary,
            icon = if (live.muted) Icons.Outlined.MicOff else Icons.Outlined.Mic,
            label = if (live.muted) "Unmute microphone" else "Mute microphone",
            iconSize = 18.dp,
        ) { gateway.dispatch(LiveVoiceIntent.ToggleMute) }
        LiveActionCircle(
            size = 40.dp,
            fill = IcodeColors.Error.copy(alpha = 0.16f),
            border = Color.Transparent,
            tint = IcodeColors.Error,
            icon = Icons.Outlined.Close,
            label = "End live voice",
            iconSize = 18.dp,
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
    elevation: Dp = 0.dp,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(size)
            .then(if (elevation > 0.dp) Modifier.shadow(elevation, CircleShape) else Modifier)
            .clip(CircleShape).background(fill).border(1.dp, border, CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(iconSize)) }
}

/** What goes on, as a colour: for its word and lines, or, as [light], for what only shines. */
@Composable
internal fun livePhaseColor(phase: LiveVoicePhase, light: Boolean = false): Color = when (phase) {
    LiveVoicePhase.Listening, LiveVoicePhase.Connecting -> if (light) IcodeColors.AccentFill else IcodeColors.Accent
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
    LiveVoicePhase.Muted -> "Muted"
    LiveVoicePhase.Error -> "Voice issue"
    LiveVoicePhase.Idle -> "Live"
}

/**
 * Fixed-max-height auto-scrolling caption container with no ellipsis truncation so every spoken
 * word and line remains readable, smoothly scrolling to the newest words with a soft top fade.
 */
@Composable
internal fun LiveAutoScrollCaption(text: String, style: TextStyle, maxHeight: Dp, modifier: Modifier = Modifier) {
    val scroll = rememberScrollState()
    LaunchedEffect(text, scroll.maxValue) {
        if (scroll.maxValue > 0) scroll.animateScrollTo(scroll.maxValue)
    }
    Box(
        modifier = modifier
            .heightIn(max = maxHeight)
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithContent {
                drawContent()
                if (scroll.value > 0) {
                    val fadePx = 14.dp.toPx()
                    drawRect(
                        brush = Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = fadePx),
                        size = Size(size.width, fadePx),
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
            .verticalScroll(scroll),
        contentAlignment = Alignment.Center,
    ) { Text(text = text, style = style, textAlign = TextAlign.Center) }
}

/** What is said, or why nothing is: it [flash]es confused when it listened and no word came. */
internal fun liveWhisperText(live: LiveVoiceState, words: LiveTranscript, flash: PearState? = null): String = when (live.phase) {
    LiveVoicePhase.Error -> live.error ?: "Voice issue"
    LiveVoicePhase.Muted, LiveVoicePhase.Idle -> ""
    LiveVoicePhase.Speaking -> words.assistant.ifBlank { "Speaking…" }
    LiveVoicePhase.Thinking -> words.user.ifBlank { "Thinking…" }
    LiveVoicePhase.Connecting -> "Starting live voice…"
    LiveVoicePhase.Listening -> words.user.ifBlank { if (flash == PearState.Confused) "I did not catch that" else "" }
}
