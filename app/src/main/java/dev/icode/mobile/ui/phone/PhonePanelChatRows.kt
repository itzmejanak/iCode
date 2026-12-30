package dev.icode.mobile.ui.phone

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.LocalCodeTextScale
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.markdown.MarkdownPlace
import dev.icode.mobile.ui.copyText
import dev.icode.mobile.ui.markdown.MarkdownAnswer
import dev.icode.mobile.ui.screens.tools.AssistantThumbnail
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.sin

/** User message bubble with hold gesture and amber indicator when unanswered. */
@Composable
internal fun FloatingUserBubble(text: String, attachments: List<AssistantAttachment>, unanswered: Boolean, onHold: () -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Column(
            modifier = Modifier
                .widthIn(max = 296.dp)
                .clip(PhonePanelTokens.UserBubbleShape)
                .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_BUBBLE))
                .then(if (unanswered) Modifier.border(1.dp, IcodeColors.Amber.copy(alpha = 0.45f), PhonePanelTokens.UserBubbleShape) else Modifier)
                .floatingRowGesture(onHold = onHold, holdLabel = "Message options")
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (attachments.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                    attachments.forEach { file -> AssistantThumbnail(file.file.orEmpty(), file.kind, Modifier.size(IcodeSizes.TabTile)) }
                }
            }
            if (text.isNotBlank()) Text(text, style = floatingText(16f * LocalCodeTextScale.current))
            if (unanswered) Text("Unanswered · Hold for options", style = floatingText(11.5f, FontWeight.Medium, color = IcodeColors.Amber))
        }
    }
}

/** Markdown assistant reply with long-press menu on every answer plus quick actions on the latest. */
@Composable
internal fun FloatingAnswerBlock(
    key: String,
    text: String,
    workspace: String?,
    streaming: Boolean,
    showActions: Boolean,
    speaking: Boolean,
    onHold: (() -> Unit)?,
    actions: PanelActions,
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                .floatingRowGesture(enabled = onHold != null, onHold = onHold, holdLabel = "Answer options"),
        ) {
            CompositionLocalProvider(LocalCodeTextScale provides ANSWER_SCALE * LocalCodeTextScale.current) {
                MarkdownAnswer(text = text, streaming = streaming, place = MarkdownPlace.ofAnswer(workspace), selectable = false)
            }
        }
        if (showActions || speaking) {
            Row(
                modifier = Modifier.offset(x = if (showActions) (-10).dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (showActions) {
                    FloatingIconButton(Icons.Outlined.ContentCopy, "Copy", iconSize = 20.dp) {
                        copyText(context, "Answer", text, "Answer copied", actions.dispatch)
                    }
                }
                if (speaking) {
                    Row(
                        modifier = Modifier.height(36.dp).clip(RoundedCornerShape(18.dp))
                            .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_PILL))
                            .clickable(role = Role.Button, onClickLabel = "Reading aloud, tap to stop") { actions.dispatch(VoiceIntent.Silence) }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Waveform()
                        Text("Reading aloud", style = floatingText(13f, FontWeight.Medium, color = IcodeColors.Accent))
                    }
                } else if (showActions) {
                    FloatingIconButton(Icons.AutoMirrored.Outlined.VolumeUp, "Read aloud", iconSize = 20.dp) {
                        actions.dispatch(VoiceIntent.Read(key, text))
                    }
                }
                if (showActions) FloatingIconButton(Icons.Outlined.Refresh, "Try again", iconSize = 20.dp, onClick = actions.retry)
            }
        }
    }
}

/** Bars rising and falling while an answer is read; still where the system's animations are off. */
@Composable
private fun Waveform() {
    val moving = remember { ValueAnimator.areAnimatorsEnabled() }
    val phase by rememberInfiniteTransition(label = "wave").animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(WAVE_MILLIS, easing = LinearEasing)),
        label = "phase",
    )
    Row(horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro), verticalAlignment = Alignment.CenterVertically) {
        BARS.forEachIndexed { index, level ->
            val share = if (moving) level * (WAVE_FLOOR + (1 - WAVE_FLOOR) * sin(phase + index * WAVE_STEP).absoluteValue) else level
            Box(Modifier.width(3.dp).height(14.dp * share).background(IcodeColors.Accent, IcodeShapes.Pill))
        }
    }
}

private const val WAVE_MILLIS = 1_100
private const val WAVE_FLOOR = 0.35f
private const val WAVE_STEP = 1.3f
private val BARS = listOf(0.45f, 0.75f, 1f, 0.75f, 0.45f)
private const val ANSWER_SCALE = 16f / 14f
