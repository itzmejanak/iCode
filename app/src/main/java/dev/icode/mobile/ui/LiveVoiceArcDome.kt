package dev.icode.mobile.ui

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceState
import dev.icode.mobile.domain.voice.LiveVoiceTransport
import dev.icode.mobile.domain.voice.VoiceFrom
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.cos
import kotlin.math.sin

/**
 * F1 ("Living Light Orb + Satellites"): zero rectangular box — one organic breathing liquid-light
 * orb locked directly to the phone's real listening state and audio amplitude, flanked by two airy
 * frosted glass satellites (Mute & End) with a fixed-height auto-scrolling live caption pill above.
 */
@Composable
internal fun LiveVoiceArcDome(live: LiveVoiceState, onOpenChat: () -> Unit, modifier: Modifier = Modifier) {
    val gateway = LocalICodeGateway.current
    val voice = LocalICodeSnapshot.current.voice
    val level by gateway.voiceLevel.collectAsState()
    val micLive = voice.listening(VoiceFrom.Live) || live.transport == LiveVoiceTransport.OpenAiRealtime
    val accent by animateColorAsState(livePhaseColor(live.phase), tween(240), label = "orb-accent")
    val smoothLevel = animateFloatAsState(if (live.muted) 0f else level.coerceIn(0f, 1f), tween(60), label = "orb-level")
    val moving = remember { ValueAnimator.areAnimatorsEnabled() }
    val clock = rememberInfiniteTransition(label = "orb-clock").animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(3400, easing = LinearEasing)),
        label = "orb-phase",
    )
    val isLight = IcodeColors.Surface.luminance() > 0.5f
    val whisper = liveWhisperText(live)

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
                text = whisper,
                phase = live.phase,
                fill = if (isLight) IcodeColors.Surface.copy(alpha = 0.94f) else IcodeColors.SurfaceElevated.copy(alpha = 0.92f),
                border = if (live.phase == LiveVoicePhase.Error) endBorder else satBorder,
                onClick = { if (live.canInterrupt) gateway.dispatch(LiveVoiceIntent.Interrupt) else onOpenChat() },
            )
        }

        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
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
                modifier = Modifier.size(92.dp).clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClickLabel = if (live.canInterrupt) "Interrupt" else "Open chat",
                ) { if (live.canInterrupt) gateway.dispatch(LiveVoiceIntent.Interrupt) else onOpenChat() },
                contentAlignment = Alignment.Center,
            ) {
                LivingLightOrbCanvas(accent, live.phase, micLive, isLight, moving, clock, smoothLevel, Modifier.size(92.dp))
            }

            LiveActionCircle(42.dp, endBg, endBorder, IcodeColors.Error, Icons.Outlined.Close, "End live voice", 19.dp, 6.dp) {
                gateway.dispatch(LiveVoiceIntent.Stop)
            }
        }
    }
}

@Composable
private fun LiveCaptionPill(text: String, phase: LiveVoicePhase, fill: Color, border: Color, onClick: () -> Unit) {
    val dim = phase == LiveVoicePhase.Thinking || phase == LiveVoicePhase.Connecting || phase == LiveVoicePhase.Interrupted
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp, bottom = 6.dp)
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

@Composable
private fun LivingLightOrbCanvas(
    accent: Color,
    phase: LiveVoicePhase,
    micLive: Boolean,
    isLight: Boolean,
    moving: Boolean,
    clock: State<Float>,
    smoothLevel: State<Float>,
    modifier: Modifier,
) {
    val orbPath = remember { Path() }
    val coreHighlight = if (isLight) IcodeColors.Surface else IcodeColors.TextPrimary
    val mutedRim = IcodeColors.TextPrimary.copy(alpha = 0.26f)
    val deepShadow = IcodeColors.Background

    Canvas(modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val t = if (moving) clock.value else 0f
        val lvl = smoothLevel.value
        val muted = phase == LiveVoicePhase.Muted
        val activeListen = phase == LiveVoicePhase.Listening && micLive

        val energy = when (phase) {
            LiveVoicePhase.Muted, LiveVoicePhase.Idle -> 0f
            LiveVoicePhase.Error -> 0.06f
            LiveVoicePhase.Connecting -> 0.14f
            LiveVoicePhase.Thinking -> 0.28f + 0.14f * sin(t * 2f).absoluteValue
            LiveVoicePhase.Speaking -> (0.52f + 0.30f * (sin(t * 3f) * cos(t)).absoluteValue + 0.18f * lvl).coerceAtMost(1f)
            LiveVoicePhase.Interrupted -> 0.90f
            LiveVoicePhase.Listening -> if (activeListen) (0.08f + 0.92f * lvl).coerceIn(0.08f, 1f) else 0.04f
        }
        val idleBreath = if (muted || !moving) 0f else sin(t * 2f) * if (activeListen) 1.4.dp.toPx() else 0.9.dp.toPx()
        val baseR = 23.dp.toPx() + 6.5.dp.toPx() * energy + idleBreath
        val wobbleAmp = when {
            muted || !moving -> 0f
            phase == LiveVoicePhase.Listening && !activeListen -> 0.3.dp.toPx()
            phase == LiveVoicePhase.Listening -> 0.5.dp.toPx() + 3.4.dp.toPx() * lvl
            phase == LiveVoicePhase.Speaking -> 1.4.dp.toPx() + 2.2.dp.toPx() * energy
            phase == LiveVoicePhase.Thinking -> 1.1.dp.toPx()
            phase == LiveVoicePhase.Interrupted -> 2.8.dp.toPx()
            else -> 0.4.dp.toPx()
        }

        val haloR = (baseR + 10.dp.toPx() + 8.dp.toPx() * energy).coerceAtMost(size.minDimension * 0.49f)
        val haloAlpha = if (muted) 0.14f else (0.28f + 0.38f * energy).coerceAtMost(0.68f)
        drawCircle(
            brush = Brush.radialGradient(
                0f to accent.copy(alpha = haloAlpha),
                0.55f to accent.copy(alpha = haloAlpha * 0.34f),
                0.92f to Color.Transparent,
                1f to Color.Transparent,
                center = Offset(cx, cy),
                radius = haloR,
            ),
            radius = haloR,
            center = Offset(cx, cy),
        )

        orbPath.reset()
        for (i in 0..ORB_POINTS) {
            val a = (i.toFloat() / ORB_POINTS) * (2f * PI.toFloat())
            val r = baseR + wobbleAmp * (0.62f * sin(a * 3f + t * 2f) + 0.38f * cos(a * 2f - t))
            val x = cx + cos(a) * r
            val y = cy + sin(a) * r
            if (i == 0) orbPath.moveTo(x, y) else orbPath.lineTo(x, y)
        }
        orbPath.close()

        drawPath(
            orbPath,
            brush = Brush.radialGradient(
                0f to if (muted) accent.copy(alpha = 0.65f) else coreHighlight.copy(alpha = 0.96f),
                0.34f to accent.copy(alpha = if (muted) 0.48f else 0.96f),
                0.82f to accent.copy(alpha = if (muted) 0.32f else 0.82f),
                1f to deepShadow.copy(alpha = if (isLight) 0.22f else 0.68f),
                center = Offset(cx - 4.dp.toPx(), cy - 5.dp.toPx()),
                radius = baseR + 4.dp.toPx(),
            ),
        )

        clipPath(orbPath) {
            val drift = if (muted || !moving) 0f else (5.dp.toPx() + 5.dp.toPx() * energy)
            val l1 = Offset(cx + cos(t * 2f) * drift, cy + sin(t) * drift)
            drawCircle(
                brush = Brush.radialGradient(
                    0f to Color.White.copy(alpha = if (muted) 0.22f else (0.48f + 0.30f * energy)),
                    0.5f to accent.copy(alpha = if (muted) 0.08f else 0.32f),
                    1f to Color.Transparent,
                    center = l1,
                    radius = baseR * 0.85f,
                ),
                radius = baseR * 0.85f,
                center = l1,
            )
            val l2 = Offset(cx + sin(t + 2f) * drift, cy + cos(t * 2f) * drift)
            drawCircle(
                brush = Brush.radialGradient(
                    0f to accent.copy(alpha = if (muted) 0.20f else 0.88f),
                    1f to Color.Transparent,
                    center = l2,
                    radius = baseR * 0.72f,
                ),
                radius = baseR * 0.72f,
                center = l2,
            )
        }

        val rimColor = if (muted) mutedRim else Color.White.copy(alpha = (0.52f + 0.32f * energy).coerceAtMost(0.86f))
        drawPath(orbPath, color = rimColor, style = Stroke(width = 1.3.dp.toPx()))
    }
}

private const val ORB_POINTS = 48
