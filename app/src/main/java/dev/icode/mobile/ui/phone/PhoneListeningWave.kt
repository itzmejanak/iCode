package dev.icode.mobile.ui.phone

import android.animation.ValueAnimator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.ui.LocalICodeGateway
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * Sound-reactive luminous wave resting along the top edge of the listening composer pill (State 2).
 *
 * At rest (quiet room) it stays as the crisp 3 dp glowing accent hairline; as voice/sound reaches
 * the microphone, twin harmonic ribbons rise smoothly upward into the open gap above the input box
 * with a soft vertical aura glow and gleaming center highlight. Respects system animation settings.
 */
@Composable
internal fun ListeningWaveLine(
    partialText: String?,
    modifier: Modifier = Modifier,
) {
    val accent = IcodeColors.Accent
    val highlight = IcodeColors.TextPrimary
    val moving = remember { ValueAnimator.areAnimatorsEnabled() }
    if (!moving) {
        StaticListeningLine(accent, modifier)
        return
    }

    val liveLevel by LocalICodeGateway.current.voiceLevel.collectAsState()
    val latestLevel by rememberUpdatedState(liveLevel)
    var speechPulse by remember { mutableFloatStateOf(0f) }
    var phase by remember { mutableFloatStateOf(0f) }
    var smoothAmp by remember { mutableFloatStateOf(IDLE_FLOOR) }

    // Fallback soft nudge whenever new partial words arrive, in case an OEM recognizer skips RMS.
    LaunchedEffect(partialText) {
        if (!partialText.isNullOrBlank()) {
            speechPulse = maxOf(speechPulse, PARTIAL_NUDGE)
        }
    }

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (lastNanos == 0L) 1f / 60f else ((now - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                lastNanos = now
                if (speechPulse > 0.001f) {
                    speechPulse *= exp(-PULSE_DECAY * dt)
                } else {
                    speechPulse = 0f
                }
                val target = maxOf(latestLevel, speechPulse, IDLE_FLOOR)
                val rate = if (target > smoothAmp) ATTACK_RATE else RELEASE_RATE
                smoothAmp += (target - smoothAmp) * (1f - exp(-rate * dt))
                phase += dt * (BASE_SPEED + smoothAmp * ACTIVE_SPEED)
            }
        }
    }

    val primaryPath = remember { Path() }
    val secondaryPath = remember { Path() }
    val auraPath = remember { Path() }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .height(WAVE_CANVAS_HEIGHT)
            .offset(y = (-WAVE_UPWARD_OFFSET)),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val baselineY = h - 2.dp.toPx()
        val maxLift = (h - 5.dp.toPx()).coerceAtLeast(1f)
        val amp = smoothAmp.coerceIn(0f, 1f)
        val energy = ((amp - IDLE_FLOOR) / (1f - IDLE_FLOOR)).coerceIn(0f, 1f)
        val coreBright = lerp(accent, highlight, 0.42f * energy)

        primaryPath.reset()
        secondaryPath.reset()
        auraPath.reset()
        auraPath.moveTo(0f, baselineY)

        for (step in 0..SEGMENTS) {
            val t = step.toFloat() / SEGMENTS
            val x = t * w
            val env = sin(PI * t).toFloat().coerceAtLeast(0f).pow(1.45f)

            val h1 = 0.62f * unitWave(TWO_PI * 2.2f * t + phase) +
                0.38f * unitWave(TWO_PI * 3.9f * t - phase * 1.45f)
            val y1 = baselineY - maxLift * energy * env * (0.20f + 0.80f * h1)

            val h2 = 0.58f * unitWave(TWO_PI * 1.6f * t - phase * 0.85f + 1.3f) +
                0.42f * unitWave(TWO_PI * 3.1f * t + phase * 1.15f)
            val y2 = baselineY - maxLift * 0.78f * energy * env * (0.14f + 0.86f * h2)

            if (step == 0) {
                primaryPath.moveTo(x, y1)
                secondaryPath.moveTo(x, y2)
            } else {
                primaryPath.lineTo(x, y1)
                secondaryPath.lineTo(x, y2)
            }
            auraPath.lineTo(x, minOf(y1, y2))
        }
        auraPath.lineTo(w, baselineY)
        auraPath.close()

        // 1. Soft upward luminous aura under the crests when sound reaches the mic.
        if (energy > 0.02f) {
            drawPath(
                path = auraPath,
                brush = Brush.verticalGradient(
                    colors = listOf(accent.copy(alpha = 0.28f * energy), Color.Transparent),
                    startY = (baselineY - maxLift * energy).coerceAtLeast(0f),
                    endY = baselineY,
                ),
            )
        }

        // 2. Baseline glow anchoring the wave seamlessly to the top edge of the composer pill.
        val breathe = 0.72f + 0.28f * unitWave(phase * 0.65f)
        val baseGlow = (0.35f + 0.35f * energy) * breathe
        drawLine(
            brush = Brush.horizontalGradient(
                listOf(Color.Transparent, accent.copy(alpha = baseGlow), Color.Transparent),
            ),
            start = Offset(0f, baselineY),
            end = Offset(w, baselineY),
            strokeWidth = 7.dp.toPx(),
            cap = StrokeCap.Round,
        )

        // 3. Secondary harmonic ribbon for depth and fluid motion.
        if (energy > 0.03f) {
            drawPath(
                path = secondaryPath,
                brush = Brush.horizontalGradient(
                    listOf(Color.Transparent, accent.copy(alpha = 0.48f * energy), Color.Transparent),
                ),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }

        // 4. Primary wave outer soft glow + gleaming core ribbon.
        drawPath(
            path = primaryPath,
            brush = Brush.horizontalGradient(
                listOf(Color.Transparent, accent.copy(alpha = 0.30f + 0.25f * energy), Color.Transparent),
            ),
            style = Stroke(width = (5.5f + 2.5f * energy).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            path = primaryPath,
            brush = Brush.horizontalGradient(
                0.0f to Color.Transparent,
                0.22f to accent.copy(alpha = 0.85f * breathe),
                0.50f to coreBright.copy(alpha = (0.90f + 0.10f * energy) * breathe),
                0.78f to accent.copy(alpha = 0.85f * breathe),
                1.0f to Color.Transparent,
            ),
            style = Stroke(width = (2.4f + 0.8f * energy).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun StaticListeningLine(accent: Color, modifier: Modifier) {
    Box(modifier.fillMaxWidth().padding(horizontal = 24.dp).offset(y = (-2).dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxWidth().height(9.dp).background(
                Brush.horizontalGradient(listOf(Color.Transparent, accent.copy(alpha = 0.35f), Color.Transparent)),
                IcodeShapes.Pill,
            ),
        )
        Box(
            Modifier.fillMaxWidth().height(IcodeSizes.ListeningLine).background(
                Brush.horizontalGradient(listOf(Color.Transparent, accent, Color.Transparent)),
                IcodeShapes.Pill,
            ),
        )
    }
}

private fun unitWave(radians: Float): Float = 0.5f + 0.5f * sin(radians)

private const val SEGMENTS = 56
private const val TWO_PI = (2.0 * PI).toFloat()
private const val IDLE_FLOOR = 0.04f
private const val PARTIAL_NUDGE = 0.42f
private const val ATTACK_RATE = 18f
private const val RELEASE_RATE = 6.5f
private const val PULSE_DECAY = 6.5f
private const val BASE_SPEED = 2.6f
private const val ACTIVE_SPEED = 6.8f
private val WAVE_CANVAS_HEIGHT = 24.dp
private val WAVE_UPWARD_OFFSET = 22.dp
