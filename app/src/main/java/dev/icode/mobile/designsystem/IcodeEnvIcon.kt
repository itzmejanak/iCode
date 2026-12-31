package dev.icode.mobile.designsystem

import android.animation.ValueAnimator
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseInOutSine
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import dev.icode.mobile.BuildConfig
import dev.icode.mobile.R
import dev.icode.mobile.domain.OnboardingIconSequence
import dev.icode.mobile.domain.OnboardingIconStage

/**
 * One-time environment-resolved iCode brand icon reveal.
 *
 * Resolves [environment] (`BuildConfig.ENVIRONMENT`) through [OnboardingIconSequence] and performs
 * a single continuous feathered diagonal sweep across the shared 3D ribbon geometry, settling
 * permanently on this build's own channel icon. Jumps directly to the final channel icon when
 * system animations are disabled or [animate] is false. [onSettled] is told once it rests there: how long
 * the way is depends on the build, so whoever waits for it waits for this, never for a time of its own.
 */
@Composable
fun IcodeEnvIcon(
    modifier: Modifier = Modifier,
    environment: String = BuildConfig.ENVIRONMENT,
    animate: Boolean = true,
    contentDescription: String? = null,
    onSettled: () -> Unit = {},
) {
    val settled by rememberUpdatedState(onSettled)
    val stages = remember(environment) { OnboardingIconSequence.stagesFor(environment) }
    val animatorsOn = remember { runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true) }
    val shouldAnimate = animate && animatorsOn && stages.size > 1
    val progress = remember(environment, shouldAnimate) { Animatable(if (shouldAnimate) 0f else 1f) }
    val monoFilter = remember {
        ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    }

    LaunchedEffect(environment, shouldAnimate) {
        if (!shouldAnimate) {
            progress.snapTo(1f)
            settled()
            return@LaunchedEffect
        }
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = OnboardingIconSequence.durationMillis(stages),
                easing = EaseInOutSine,
            ),
        )
        settled()
    }

    val t = progress.value
    val easeOut = 1f - (1f - t) * (1f - t) * (1f - t)
    val scale = 0.95f + 0.05f * easeOut
    val layers = OnboardingIconSequence.layersAt(stages, t)

    Box(
        modifier = modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
        },
    ) {
        layers.forEachIndexed { index, layer ->
            if (layer.occluded || layer.sweep <= 0.001f) return@forEachIndexed
            val isMono = layer.stage == OnboardingIconStage.Mono
            val needsSweepMask = index > 0 && layer.sweep < 0.999f
            val layerModifier = Modifier
                .fillMaxSize()
                .let { base ->
                    if (!needsSweepMask) {
                        base
                    } else {
                        base
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .drawWithContent {
                                drawContent()
                                val head = layer.sweep * (1f + SWEEP_FEATHER)
                                val tail = head - SWEEP_FEATHER
                                drawRect(
                                    brush = Brush.linearGradient(
                                        colors = listOf(Color.Black, Color.Transparent),
                                        start = Offset(tail * size.width, tail * size.height * DIAGONAL_Y_RATIO),
                                        end = Offset(head * size.width, head * size.height * DIAGONAL_Y_RATIO),
                                        tileMode = TileMode.Clamp,
                                    ),
                                    blendMode = BlendMode.DstIn,
                                )
                            }
                    }
                }
            Image(
                painter = painterResource(drawableFor(layer.stage)),
                contentDescription = if (index == layers.lastIndex) contentDescription else null,
                contentScale = ContentScale.Fit,
                alpha = if (isMono) MONO_ALPHA else 1f,
                colorFilter = if (isMono) monoFilter else null,
                modifier = layerModifier,
            )
        }
    }
}

@DrawableRes
private fun drawableFor(stage: OnboardingIconStage): Int = when (stage) {
    OnboardingIconStage.Mono, OnboardingIconStage.Development -> R.drawable.icode_channel_dev
    OnboardingIconStage.Staging -> R.drawable.icode_channel_staging
    OnboardingIconStage.Preview -> R.drawable.icode_channel_preview
    OnboardingIconStage.Beta -> R.drawable.icode_channel_beta
    OnboardingIconStage.Stable -> R.drawable.icode_channel_stable
}

private const val SWEEP_FEATHER = 0.48f
private const val DIAGONAL_Y_RATIO = 0.85f
private const val MONO_ALPHA = 0.36f
