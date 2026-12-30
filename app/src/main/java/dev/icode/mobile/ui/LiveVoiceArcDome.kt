package dev.icode.mobile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceState

/**
 * Live voice, small, over other apps and in the chat (docs/voice-and-phone-control.md): no box, only the pear in its
 * light between Mute and End, and over it what is said. It is there once the floating pear has [come] to the middle:
 * it takes its place, and grows.
 */
@Composable
internal fun LiveVoiceArcDome(live: LiveVoiceState, overlay: PhoneOverlay, flash: PearState?, onOpenChat: () -> Unit, modifier: Modifier = Modifier, come: Boolean = true) {
    val gateway = LocalICodeGateway.current
    val onPear = { if (live.canInterrupt) gateway.dispatch(LiveVoiceIntent.Interrupt) else onOpenChat() }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val grown by animateFloatAsState(if (come) 1f else IcodeSizes.Bubble / IcodeSizes.PearLive, tween(GROW_MILLIS), label = "pear grows")
    val isLight = IcodeColors.Surface.luminance() > 0.5f
    val words by gateway.liveTranscript.collectAsState()
    val whisper = liveWhisperText(live, words, flash)
    // The words fade as they were, not empty.
    val said = remember { mutableStateOf(whisper) }.apply { if (whisper.isNotBlank()) value = whisper }

    val satBg = if (isLight) IcodeColors.Surface.copy(alpha = 0.88f) else IcodeColors.SurfaceElevated.copy(alpha = 0.84f)
    val satBorder = IcodeColors.TextPrimary.copy(alpha = if (isLight) 0.16f else 0.22f)
    val endBg = IcodeColors.Error.copy(alpha = if (isLight) 0.12f else 0.22f).compositeOver(satBg)
    val endBorder = IcodeColors.Error.copy(alpha = if (isLight) 0.34f else 0.45f)

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedVisibility(
            visible = whisper.isNotBlank(),
            enter = fadeIn(tween(180)) + expandVertically(tween(180), expandFrom = Alignment.Bottom),
            exit = fadeOut(tween(160)) + shrinkVertically(tween(160), shrinkTowards = Alignment.Bottom),
        ) {
            LiveCaptionPill(
                text = said.value,
                phase = live.phase,
                fill = if (isLight) IcodeColors.Surface.copy(alpha = 0.94f) else IcodeColors.SurfaceElevated.copy(alpha = 0.92f),
                border = if (live.phase == LiveVoicePhase.Error) endBorder else satBorder,
                onClick = onPear,
            )
        }

        Row(
            // Room for its light, which a window would cut off.
            modifier = Modifier.padding(start = 12.dp, top = 16.dp, end = 12.dp, bottom = LIVE_FOOT),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LiveActionCircle(
                size = 42.dp,
                fill = if (live.muted) IcodeColors.TextPrimary else satBg,
                border = if (live.muted) Color.Transparent else satBorder,
                tint = if (live.muted) IcodeColors.Background else IcodeColors.TextPrimary,
                icon = if (live.muted) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                label = if (live.muted) "Unmute microphone" else "Mute microphone",
                iconSize = 19.dp,
                elevation = 6.dp,
            ) { gateway.dispatch(LiveVoiceIntent.ToggleMute) }

            Box(
                Modifier.size(IcodeSizes.PearLive)
                    .graphicsLayer {
                        alpha = if (come) 1f else 0f
                        scaleX = grown
                        scaleY = grown
                    }
                    .semantics { contentDescription = PearState.words(overlay.look, overlay.asking, moment = null) }
                    .clickable(source, indication = null, role = Role.Button, onClickLabel = if (live.canInterrupt) "Interrupt" else "Open chat", onClick = onPear),
            ) {
                LivePear(live, overlay, flash, pressed, reach = DOME_LIGHT, Modifier.fillMaxSize())
            }

            LiveActionCircle(42.dp, endBg, endBorder, IcodeColors.Error, Icons.Outlined.Close, "End live voice", 19.dp, 6.dp) {
                gateway.dispatch(LiveVoiceIntent.Stop)
            }
        }
    }
}

@Composable
private fun LiveCaptionPill(text: String, phase: LiveVoicePhase, fill: Color, border: Color, onClick: () -> Unit) {
    val dim = phase == LiveVoicePhase.Thinking || phase == LiveVoicePhase.Connecting
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .widthIn(max = 286.dp)
            .shadow(6.dp, shape)
            .clip(shape)
            .background(fill)
            .border(1.dp, border, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 9.dp),
    ) {
        LiveAutoScrollCaption(
            text = text,
            style = IcodeType.Body.copy(
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
                color = when {
                    phase == LiveVoicePhase.Error -> IcodeColors.Error
                    dim -> IcodeColors.TextSecondary
                    else -> IcodeColors.TextPrimary
                },
            ),
            maxHeight = 66.dp,
        )
    }
}

/** Under the small pear of live voice, to the foot of its window: the floating one comes to where it stands. */
internal val LIVE_FOOT = 18.dp
private const val DOME_LIGHT = 0.66f
private const val GROW_MILLIS = 260
