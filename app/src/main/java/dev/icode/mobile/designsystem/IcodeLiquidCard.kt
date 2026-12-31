package dev.icode.mobile.designsystem

import android.animation.ValueAnimator
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Semantic tone for [IcodeLiquidCard]'s Calm Glass Wash water-fill state. */
enum class LiquidTone { Accent, Done, Error }

/**
 * Calm Glass Wash (Option D) liquid progress card: replaces separate linear progress tracks across
 * iCode by filling the card's own interior smoothly left-to-right like calm water inside glass.
 *
 * - Determinate (`progress in 0f..1f`): low-amplitude gentle vertical meniscus ripple that naturally
 *   dampens flat at `0%` and `100%`, with a translucent gradient wash and crisp crest hairline.
 * - Indeterminate (`progress == null`): soft travelling translucent glass band sweeping left-to-right.
 * - [LiquidTone.Error] or disabled system animators: calm static fill with zero motion.
 */
@Composable
fun IcodeLiquidCard(
    progress: Float?,
    modifier: Modifier = Modifier,
    tone: LiquidTone = LiquidTone.Accent,
    elevated: Boolean = LocalIcodeCardRaised.current,
    padding: PaddingValues = PaddingValues(IcodeSpacing.CardPadding),
    onClick: (() -> Unit)? = null,
    footer: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalIcodePalette.current
    val isLight = palette.kind == PaletteKind.Light
    val fillColor = when (tone) {
        LiquidTone.Accent -> IcodeColors.AccentFill
        LiquidTone.Done -> IcodeColors.Green
        LiquidTone.Error -> IcodeColors.Error
    }
    val borderColor = when (tone) {
        LiquidTone.Error -> IcodeColors.Error.copy(alpha = BORDER_TONE_ALPHA)
        LiquidTone.Done -> IcodeColors.Green.copy(alpha = BORDER_TONE_ALPHA)
        LiquidTone.Accent -> edgeLine
    }
    val surfaceColor = if (elevated) IcodeColors.SurfaceElevated else IcodeColors.Surface
    val animatorsOn = remember { runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true) }
    val clamped = progress?.coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = clamped ?: 0f,
        animationSpec = tween(durationMillis = if (animatorsOn) PROGRESS_SMOOTH_MILLIS else 0, easing = FastOutSlowInEasing),
        label = "liquid-progress",
    )
    val isMoving = animatorsOn && tone != LiquidTone.Error && (clamped == null || (animatedProgress > 0.005f && animatedProgress < 0.995f))
    val phase = if (isMoving) {
        val transition = rememberInfiniteTransition(label = "liquid-wave")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = TWO_PI,
            animationSpec = infiniteRepeatable(tween(WAVE_CYCLE_MILLIS, easing = LinearEasing), RepeatMode.Restart),
            label = "liquid-phase",
        )
        value
    } else {
        0f
    }
    val indetSweep = if (animatorsOn && clamped == null && tone != LiquidTone.Error) {
        val transition = rememberInfiniteTransition(label = "liquid-indet")
        val value by transition.animateFloat(
            initialValue = -0.25f,
            targetValue = 1.25f,
            animationSpec = infiniteRepeatable(tween(INDET_CYCLE_MILLIS, easing = LinearEasing), RepeatMode.Restart),
            label = "liquid-indet-x",
        )
        value
    } else {
        0.5f
    }

    val fillPath = remember { Path() }
    val crestPath = remember { Path() }
    val semanticsModifier = Modifier.semantics {
        progressBarRangeInfo = if (clamped == null) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(clamped, 0f..1f)
    }

    Box(
        modifier = modifier
            .then(semanticsModifier)
            .clip(IcodeShapes.Small)
            .background(surfaceColor)
            .let { if (borderColor != null) it.border(1.dp, borderColor, IcodeShapes.Small) else it }
            .let { if (onClick != null) it.clickable(role = Role.Button, onClick = onClick) else it },
    ) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            if (w <= 1f || h <= 1f) return@Canvas

            val baseAlpha = if (isLight) LIGHT_BASE_ALPHA else DARK_BASE_ALPHA
            val edgeAlpha = if (isLight) LIGHT_EDGE_ALPHA else DARK_EDGE_ALPHA
            val crestAlpha = if (isLight) LIGHT_CREST_ALPHA else DARK_CREST_ALPHA

            if (clamped == null && tone != LiquidTone.Error) {
                val bandW = w * INDET_BAND_RATIO
                val centerX = indetSweep * w
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, fillColor.copy(alpha = edgeAlpha), Color.Transparent),
                        startX = centerX - bandW / 2f,
                        endX = centerX + bandW / 2f,
                    ),
                )
                return@Canvas
            }

            val fraction = if (clamped == null) 1f else animatedProgress
            if (fraction <= 0.002f) return@Canvas

            val xEdge = w * fraction
            val damp = if (tone == LiquidTone.Error || !animatorsOn) {
                0f
            } else {
                min(1f, fraction * DAMP_SLOPE) * min(1f, (1f - fraction) * DAMP_SLOPE)
            }
            val ampPx = WAVE_AMPLITUDE_DP.dp.toPx() * damp
            val freq = WAVE_FREQUENCY_RAD_PER_DP / 1.dp.toPx()
            val stepPx = max(3f, h / WAVE_SEGMENTS)

            fillPath.reset()
            crestPath.reset()
            fillPath.moveTo(0f, 0f)
            var y = 0f
            var first = true
            while (y <= h) {
                val x = (xEdge + sin(y * freq + phase) * ampPx).coerceIn(0f, w)
                fillPath.lineTo(x, y)
                if (first) {
                    crestPath.moveTo(x, y)
                    first = false
                } else {
                    crestPath.lineTo(x, y)
                }
                if (y == h) break
                y = min(h, y + stepPx)
            }
            fillPath.lineTo(0f, h)
            fillPath.close()

            val gradEnd = max(1f, xEdge + ampPx + 4.dp.toPx())
            drawPath(
                path = fillPath,
                brush = Brush.horizontalGradient(
                    colorStops = arrayOf(
                        0f to fillColor.copy(alpha = baseAlpha),
                        0.84f to fillColor.copy(alpha = edgeAlpha * 0.92f),
                        1f to fillColor.copy(alpha = edgeAlpha),
                    ),
                    startX = 0f,
                    endX = gradEnd,
                ),
            )
            if (damp > 0.02f) {
                drawPath(
                    path = crestPath,
                    color = fillColor.copy(alpha = crestAlpha),
                    style = Stroke(width = CREST_STROKE_DP.dp.toPx()),
                )
            }
        }
        Column(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(padding),
                content = content,
            )
            if (footer != null) {
                Divider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = IcodeSpacing.CardPadding - IcodeSpacing.Space2, vertical = IcodeSpacing.Space1),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
                    content = footer,
                )
            }
        }
    }
}

private const val TWO_PI = (PI * 2.0).toFloat()
private const val PROGRESS_SMOOTH_MILLIS = 240
private const val WAVE_CYCLE_MILLIS = 3400
private const val INDET_CYCLE_MILLIS = 1750
private const val INDET_BAND_RATIO = 0.44f
private const val WAVE_AMPLITUDE_DP = 2.6f
private const val WAVE_FREQUENCY_RAD_PER_DP = 0.042f
private const val WAVE_SEGMENTS = 24f
private const val CREST_STROKE_DP = 1.5f
private const val DAMP_SLOPE = 7f
private const val BORDER_TONE_ALPHA = 0.45f
private const val DARK_BASE_ALPHA = 0.09f
private const val DARK_EDGE_ALPHA = 0.19f
private const val DARK_CREST_ALPHA = 0.36f
private const val LIGHT_BASE_ALPHA = 0.075f
private const val LIGHT_EDGE_ALPHA = 0.16f
private const val LIGHT_CREST_ALPHA = 0.30f
