package dev.icode.mobile.ui

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.Asked
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.domain.voice.LiveTranscript
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceState
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.domain.voice.VoiceTrouble
import dev.icode.mobile.domain.voice.phoneLanguage

/**
 * Live voice as a whole page of iCode's chat (docs/voice-and-phone-control.md): the pear in its light over what is said,
 * the horizon that glows with the sound, and at the thumb the way back to the chat, Mute and End. A tap anywhere in the
 * middle interrupts. A question ([asked]) stands in place of the words, and there its [answer] is given.
 */
@Composable
internal fun LiveVoiceStage(voice: VoiceState, overlay: PhoneOverlay, flash: PearState?, onMinimize: () -> Unit, modifier: Modifier = Modifier, asked: Asked? = null, onHelp: (VoiceTrouble) -> Unit = {}, answer: (Asked.Does) -> Unit = {}) {
    val gateway = LocalICodeGateway.current
    val live = voice.live
    val trouble = VoiceTrouble.live(voice, phoneLanguage())
    val loud = rememberLoudness()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val words by gateway.liveTranscript.collectAsState()
    var captionsOn by rememberSaveable { mutableStateOf(true) }
    val doing = rememberStep(overlay.doing.takeUnless { overlay.asking })
    val accent by animateColorAsState(livePhaseColor(live.phase), tween(320), label = "live-accent")
    val glow by animateColorAsState(livePhaseColor(live.phase, light = true), tween(320), label = "live-glow")
    val subtleBg = IcodeColors.TextPrimary.copy(alpha = 0.08f)
    val hairline = IcodeColors.TextPrimary.copy(alpha = 0.12f)

    BackHandler(onBack = onMinimize)

    Box(modifier.fillMaxSize().background(IcodeColors.Background)) {
        HorizonGlow(glow, live.phase, loud, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(290.dp))

        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(
                    Modifier.clip(IcodeShapes.Pill).background(subtleBg).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
                    Text("Live", style = IcodeType.Caption.copy(fontWeight = FontWeight.SemiBold, color = IcodeColors.TextPrimary))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StageTopCircle(active = captionsOn, label = "Toggle captions", onClick = { captionsOn = !captionsOn }) {
                        Text("CC", style = IcodeType.MonoSmall.copy(fontWeight = FontWeight.SemiBold, color = if (captionsOn) IcodeColors.TextPrimary else IcodeColors.TextMuted))
                    }
                    StageTopCircle(active = false, label = "View chat", onClick = onMinimize) {
                        Icon(Icons.AutoMirrored.Outlined.Chat, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(16.dp))
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = source,
                        indication = null,
                        enabled = live.canInterrupt && asked == null,
                        onClickLabel = "Interrupt",
                    ) { gateway.dispatch(LiveVoiceIntent.Interrupt) }
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // As large as the words leave it.
                LivePear(
                    live, overlay, flash, pressed, reach = 1f,
                    Modifier.weight(1f, fill = false).heightIn(max = IcodeSizes.PearStage).aspectRatio(1f, matchHeightConstraintsFirst = true)
                        .semantics { contentDescription = PearState.words(overlay.look, overlay.asking, moment = null) },
                )
                Spacer(Modifier.height(22.dp))
                if (asked != null) AskedBubble(asked, answer, listens = !live.muted, heard = if (live.phase == LiveVoicePhase.Listening) words.user else "", talks = true)
                else StageWords(live, if (captionsOn || live.phase == LiveVoicePhase.Error) trouble?.line ?: stageCaption(live, words, doing, flash) else "", stageHint(live, flash), accent)
                trouble?.help?.let { IcodeButton(it.label, { onHelp(trouble) }) }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                LiveActionCircle(48.dp, subtleBg, Color.Transparent, IcodeColors.TextPrimary, Icons.Outlined.Keyboard, "Return to chat", onClick = onMinimize)
                LiveActionCircle(
                    size = 60.dp,
                    fill = if (live.muted) IcodeColors.TextPrimary else IcodeColors.SurfaceElevated,
                    border = if (live.muted) Color.Transparent else hairline,
                    tint = if (live.muted) IcodeColors.Background else IcodeColors.TextPrimary,
                    icon = if (live.muted) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                    label = if (live.muted) "Unmute microphone" else "Mute microphone",
                ) { gateway.dispatch(LiveVoiceIntent.ToggleMute) }
                LiveActionCircle(60.dp, IcodeColors.Error, Color.Transparent, Color.White, Icons.Outlined.Close, "End live voice") {
                    gateway.dispatch(LiveVoiceIntent.Stop)
                }
            }
        }
    }
}

/** The phase in a word, what is said or done, and what a tap does. */
@Composable
private fun ColumnScope.StageWords(live: LiveVoiceState, caption: String, hint: String, accent: Color) {
    Text(
        livePhaseWord(live.phase).uppercase(),
        style = IcodeType.Caption.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, color = accent),
    )
    Spacer(Modifier.height(12.dp))
    val quiet = live.phase == LiveVoicePhase.Muted || live.phase == LiveVoicePhase.Thinking || live.phase == LiveVoicePhase.Connecting
    val ended = live.phase == LiveVoicePhase.Error
    // Room for three lines from the start: a new one does not move the pear. After the end there is none, and what helps follows.
    Box(Modifier.heightIn(min = if (ended) 0.dp else 90.dp), contentAlignment = Alignment.TopCenter) {
        LiveAutoScrollCaption(
            text = caption,
            style = IcodeType.Title.copy(
                fontSize = if (quiet) 18.sp else 22.sp,
                lineHeight = if (quiet) 26.sp else 30.sp,
                fontWeight = FontWeight.Medium,
                color = when {
                    ended -> IcodeColors.Error
                    quiet -> IcodeColors.TextSecondary
                    else -> IcodeColors.TextPrimary
                },
            ),
            maxHeight = 176.dp,
        )
    }
    Spacer(Modifier.height(14.dp))
    if (!ended) Text(hint, style = IcodeType.Caption.copy(color = IcodeColors.TextMuted), textAlign = TextAlign.Center)
}

@Composable
private fun HorizonGlow(accent: Color, phase: LiveVoicePhase, loud: State<Float>, modifier: Modifier) {
    val moving = remember { ValueAnimator.areAnimatorsEnabled() }
    val breath by rememberInfiniteTransition(label = "horizon").animateFloat(
        initialValue = 0.88f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breath",
    )
    Canvas(modifier) {
        val energy = loud.value
        val alpha = when (phase) {
            LiveVoicePhase.Muted -> 0.14f
            LiveVoicePhase.Error -> 0.32f
            LiveVoicePhase.Speaking -> 0.44f + energy * 0.22f
            LiveVoicePhase.Listening -> 0.34f + energy * 0.24f
            else -> 0.28f
        }
        val scale = (if (moving && phase != LiveVoicePhase.Muted) breath else 1f) + energy * 0.18f
        val radius = size.width * 0.72f * scale
        val center = Offset(size.width / 2f, size.height * 1.08f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(accent.copy(alpha = alpha), accent.copy(alpha = alpha * 0.38f), Color.Transparent),
                center = center,
                radius = radius,
            ),
            radius = radius,
            center = center,
        )
    }
}

@Composable
private fun StageTopCircle(active: Boolean, label: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    val fill = IcodeColors.TextPrimary.copy(alpha = 0.08f)
    val border = if (active) IcodeColors.TextPrimary.copy(alpha = 0.22f) else Color.Transparent
    Box(
        Modifier.size(36.dp).clip(CircleShape).background(fill).border(1.dp, border, CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

private fun stageCaption(live: LiveVoiceState, words: LiveTranscript, doing: String?, flash: PearState?): String =
    liveWords(live, words, doing, flash)?.text ?: if (live.phase == LiveVoicePhase.Muted) "Microphone is paused" else ""

private fun stageHint(live: LiveVoiceState, flash: PearState?): String = when (live.phase) {
    LiveVoicePhase.Speaking -> if (live.bargeInReady) "Just talk or tap to interrupt" else "Tap anywhere to interrupt"
    LiveVoicePhase.Thinking -> "Tap anywhere to cancel"
    LiveVoicePhase.Muted -> "Tap the mic to resume"
    LiveVoicePhase.Awaiting, LiveVoicePhase.Listening -> if (flash == PearState.Confused) "Say it again" else ""
    else -> ""
}
