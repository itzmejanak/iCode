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
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.domain.Asked
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.domain.voice.VoiceTrouble
import dev.icode.mobile.domain.voice.phoneLanguage
import dev.icode.mobile.ui.phone.floatingText

/**
 * Live voice, small, over other apps and in the chat (docs/voice-and-phone-control.md): no box, only the pear in its
 * light between Mute and End, and over it what is said, [inChat] only what does not stand there yet. It is there once the floating pear has [come] to the middle:
 * it takes its place, and grows. A question ([asked]) stands where the words do, and there its [answer] is given.
 */
@Composable
internal fun LiveVoiceArcDome(voice: VoiceState, overlay: PhoneOverlay, flash: PearState?, onOpenChat: () -> Unit, modifier: Modifier = Modifier, come: Boolean = true, inChat: Boolean = false, asked: Asked? = null, onHelp: (VoiceTrouble) -> Unit = {}, answer: (Asked.Does) -> Unit = {}) {
    val gateway = LocalICodeGateway.current
    val live = voice.live
    val trouble = VoiceTrouble.live(voice, phoneLanguage())
    // While it asks, a tap is for the question: the chat has it whole.
    val interrupts = live.canInterrupt && !overlay.asking
    val onPear = { if (interrupts) gateway.dispatch(LiveVoiceIntent.Interrupt) else onOpenChat() }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val grown by animateFloatAsState(if (come) 1f else IcodeSizes.Bubble / IcodeSizes.PearLive, tween(GROW_MILLIS), label = "pear grows")
    val isLight = IcodeColors.Surface.luminance() > 0.5f
    val words by gateway.liveTranscript.collectAsState()
    val now = liveWords(live, words, rememberStep(overlay.doing.takeUnless { overlay.asking }), flash, inChat)
    // The words fade as they were, not empty.
    val said = remember { mutableStateOf(now) }.apply { if (now != null) value = now }

    val satBg = if (isLight) IcodeColors.Surface.copy(alpha = 0.88f) else IcodeColors.SurfaceElevated.copy(alpha = 0.84f)
    val satBorder = IcodeColors.TextPrimary.copy(alpha = if (isLight) 0.16f else 0.22f)
    val endBg = IcodeColors.Error.copy(alpha = if (isLight) 0.12f else 0.22f).compositeOver(satBg)
    val endBorder = IcodeColors.Error.copy(alpha = if (isLight) 0.34f else 0.45f)

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (asked != null) AskedBubble(asked, answer, listens = !live.muted, heard = if (live.phase == LiveVoicePhase.Listening) words.user else "", talks = true)
        else AnimatedVisibility(
            visible = now != null,
            enter = fadeIn(tween(180)) + expandVertically(tween(180), expandFrom = Alignment.Bottom),
            exit = fadeOut(tween(160)) + shrinkVertically(tween(160), shrinkTowards = Alignment.Bottom),
        ) {
            said.value?.let { LiveCaptionPill(it, live.phase == LiveVoicePhase.Error, onPear, trouble, onHelp) }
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
                    .clickable(source, indication = null, role = Role.Button, onClickLabel = if (interrupts) "Interrupt" else "Open chat", onClick = onPear),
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
private fun LiveCaptionPill(words: LiveWords, failed: Boolean, onClick: () -> Unit, trouble: VoiceTrouble?, onHelp: (VoiceTrouble) -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .widthIn(max = 300.dp)
            .shadow(6.dp, shape)
            .clip(shape)
            .background(IcodeColors.SurfaceElevated.copy(alpha = LIVE_BUBBLE_FILL))
            .border(1.dp, if (failed) IcodeColors.Error.copy(alpha = 0.45f) else IcodeColors.TextPrimary.copy(alpha = LIVE_BUBBLE_LINE), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 15.dp, top = 10.dp, end = if (trouble?.help == null) 15.dp else 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        words.act?.let { Icon(it.icon, contentDescription = null, tint = IcodeColors.Accent, modifier = Modifier.size(19.dp)) }
        LiveAutoScrollCaption(
            text = trouble?.line ?: words.text,
            style = floatingText(14f, FontWeight.Medium, if (failed) IcodeColors.Error else IcodeColors.TextPrimary, lineHeightRatio = 1.36f),
            maxHeight = 66.dp,
            modifier = Modifier.weight(1f, fill = false),
            align = if (words.act == null && trouble == null) TextAlign.Center else TextAlign.Start,
        )
        trouble?.help?.let { IcodeButton(it.label, { onHelp(trouble) }, mini = true) }
    }
}

/** Under the small pear of live voice, to the foot of its window: the floating one comes to where it stands. */
internal val LIVE_FOOT = 18.dp
private const val DOME_LIGHT = 0.66f
private const val GROW_MILLIS = 260
