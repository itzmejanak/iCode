package dev.icode.mobile.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceState

/**
 * Shared voice-first live conversation control bar (Issue #67): rendered both as the
 * floating voice-first shell over other apps and inside the in-app Assistant screen.
 * Shows live audio reactivity, phase, rolling user/assistant captions, Mute, Interrupt,
 * optional Expand-to-Chat, and End controls.
 */
@Composable
internal fun LiveVoiceBar(
    live: LiveVoiceState,
    modifier: Modifier = Modifier,
    onOpenChat: (() -> Unit)? = null,
) {
    val gateway = LocalICodeGateway.current
    val level by gateway.voiceLevel.collectAsState()
    val pulse by animateFloatAsState(
        targetValue = when (live.phase) {
            LiveVoicePhase.Listening, LiveVoicePhase.Speaking -> 1f + (level.coerceIn(0f, 1f) * 0.24f)
            LiveVoicePhase.Connecting, LiveVoicePhase.Thinking -> 1.06f
            else -> 1f
        },
        animationSpec = tween(durationMillis = 80),
        label = "live-orb-pulse",
    )

    val accent = phaseColor(live.phase)
    val phaseLabel = phaseTitle(live)
    val caption = liveCaption(live)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(IcodeColors.SurfaceElevated.copy(alpha = 0.96f))
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Reactive audio orb: tap while Speaking/Thinking to interrupt immediately.
        Box(
            modifier = Modifier
                .size(42.dp)
                .graphicsLayer { scaleX = pulse; scaleY = pulse }
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.18f))
                .border(1.5.dp, accent, CircleShape)
                .then(
                    if (live.canInterrupt) {
                        Modifier.clickable(role = Role.Button, onClickLabel = "Interrupt") {
                            gateway.dispatch(LiveVoiceIntent.Interrupt)
                        }
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = when (live.phase) {
                    LiveVoicePhase.Speaking -> Icons.Outlined.RecordVoiceOver
                    LiveVoicePhase.Muted -> Icons.Outlined.MicOff
                    LiveVoicePhase.Error -> Icons.Outlined.ErrorOutline
                    else -> Icons.Outlined.GraphicEq
                },
                contentDescription = phaseLabel,
                tint = accent,
                modifier = Modifier.size(20.dp),
            )
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = phaseLabel,
                    style = IcodeType.Caption.copy(fontWeight = FontWeight.SemiBold, color = accent),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                live.transport?.let { transport ->
                    Text(
                        text = transport.label,
                        style = IcodeType.MonoSmall.copy(color = IcodeColors.TextMuted),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = caption,
                style = IcodeType.Body.copy(color = if (live.phase == LiveVoicePhase.Error) IcodeColors.Error else IcodeColors.TextPrimary),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (live.canInterrupt) {
            IconButton(onClick = { gateway.dispatch(LiveVoiceIntent.Interrupt) }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Outlined.Stop, contentDescription = "Interrupt", tint = IcodeColors.Accent, modifier = Modifier.size(IcodeSizes.IconMd))
            }
        }

        IconButton(onClick = { gateway.dispatch(LiveVoiceIntent.ToggleMute) }, modifier = Modifier.size(36.dp)) {
            Icon(
                imageVector = if (live.muted) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                contentDescription = if (live.muted) "Unmute microphone" else "Mute microphone",
                tint = if (live.muted) IcodeColors.Amber else IcodeColors.TextSecondary,
                modifier = Modifier.size(IcodeSizes.IconMd),
            )
        }

        if (onOpenChat != null) {
            IconButton(onClick = onOpenChat, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Outlined.OpenInFull, contentDescription = "Open chat", tint = IcodeColors.TextSecondary, modifier = Modifier.size(18.dp))
            }
        }

        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(IcodeShapes.Pill)
                .background(IcodeColors.Error.copy(alpha = 0.16f))
                .clickable(role = Role.Button, onClickLabel = "End live voice") {
                    gateway.dispatch(LiveVoiceIntent.Stop)
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Close, contentDescription = "End live voice", tint = IcodeColors.Error, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun phaseColor(phase: LiveVoicePhase): Color = when (phase) {
    LiveVoicePhase.Listening, LiveVoicePhase.Connecting -> IcodeColors.Accent
    LiveVoicePhase.Speaking -> IcodeColors.Green
    LiveVoicePhase.Thinking, LiveVoicePhase.Interrupted, LiveVoicePhase.Muted -> IcodeColors.Amber
    LiveVoicePhase.Error -> IcodeColors.Error
    LiveVoicePhase.Idle -> IcodeColors.TextSecondary
}

private fun phaseTitle(live: LiveVoiceState): String = when (live.phase) {
    LiveVoicePhase.Connecting -> "Connecting…"
    LiveVoicePhase.Listening -> "Listening"
    LiveVoicePhase.Thinking -> "Thinking…"
    LiveVoicePhase.Speaking -> if (live.bargeInReady) "Speaking · Speak to interrupt" else "Speaking · Tap to interrupt"
    LiveVoicePhase.Interrupted -> "Interrupted"
    LiveVoicePhase.Muted -> "Muted"
    LiveVoicePhase.Error -> "Voice error"
    LiveVoicePhase.Idle -> "Live Voice"
}

private fun liveCaption(live: LiveVoiceState): String = when (live.phase) {
    LiveVoicePhase.Error -> live.error ?: "Unable to connect live voice"
    LiveVoicePhase.Muted -> "Microphone muted — tap mic to resume"
    LiveVoicePhase.Speaking -> live.assistantTranscript.ifBlank { "Speaking…" }
    LiveVoicePhase.Thinking -> live.userTranscript.ifBlank { "Thinking…" }
    LiveVoicePhase.Interrupted -> "Listening to you…"
    LiveVoicePhase.Connecting -> "Opening real-time voice…"
    LiveVoicePhase.Listening -> live.userTranscript.ifBlank { "Speak anytime — hands free" }
    LiveVoicePhase.Idle -> ""
}
