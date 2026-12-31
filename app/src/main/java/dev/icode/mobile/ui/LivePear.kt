package dev.icode.mobile.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceState
import kotlinx.coroutines.flow.collectLatest

/**
 * The pear of live voice (docs/voice-and-phone-control.md), as everywhere else, with what startled it as [flash]. The
 * light behind it has the phase's colour and grows with the sound, to [reach] of its height at the loudest.
 */
@Composable
internal fun LivePear(live: LiveVoiceState, overlay: PhoneOverlay, flash: PearState?, pressed: Boolean, reach: Float, modifier: Modifier = Modifier) {
    val shown = PearState.shown(overlay.look, overlay.asking, finger = pressed, flash, moment = null, resting = null)
    val light = animateColorAsState(if (overlay.asking && !live.muted) IcodeColors.Amber else livePhaseColor(live.phase, light = true), tween(LIGHT_MILLIS), label = "live light")
    val quiet by rememberUpdatedState(live.phase == LiveVoicePhase.Muted)
    val loud = rememberLoudness()
    Pear(
        seen(shown, overlay.commands),
        modifier.drawBehind {
            val sound = if (quiet) 0f else loud.value
            val radius = size.minDimension * reach * (LEAST + (1 - LEAST) * sound)
            val middle = Offset(size.width / 2, size.height * LIGHT_AT)
            val strength = if (quiet) 0.25f else 0.55f + 0.45f * sound
            fun lit(share: Float) = light.value.copy(alpha = share * strength)
            drawCircle(Brush.radialGradient(0f to lit(0.62f), 0.69f to lit(0.22f), 1f to lit(0f), center = middle, radius = radius), radius, middle)
        },
    )
}

/** How loud it is, 0 to 1, for what is only drawn by it: no sound composes or lays out anything again. */
@Composable
internal fun rememberLoudness(): State<Float> {
    val gateway = LocalICodeGateway.current
    val loud = remember { Animatable(0f) }
    LaunchedEffect(gateway) { gateway.voiceLevel.collectLatest { loud.animateTo(it.coerceIn(0f, 1f), tween(LOUD_MILLIS)) } }
    return loud.asState()
}

/** The light in silence, as a share of the light at the loudest. */
private const val LEAST = 0.6f

/** The middle of the pear's body, from the top of its box. */
private const val LIGHT_AT = 0.52f
private const val LIGHT_MILLIS = 240
private const val LOUD_MILLIS = 60
