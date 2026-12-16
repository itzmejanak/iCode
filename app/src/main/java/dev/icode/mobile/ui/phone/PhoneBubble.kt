package dev.icode.mobile.ui.phone

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeBrandMark
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeResting
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeSpinner
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.domain.phone.PhoneOverlay.Look
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.sin

/** What the bubble does: tapped, and dragged — it follows the finger on the screen. */
internal class BubbleActions(val tap: () -> Unit, val drag: () -> Unit, val dragEnd: () -> Unit)

/**
 * What the bubble shows now: [open] gives way to the panel; [tucked] half behind its edge (State 1);
 * [handsOffStep] shows the compact status pill beside the bubble while acting on the phone (State 10),
 * hidden while [dragging] so drag math stays centered on the bubble itself.
 */
internal class BubbleView(
    val overlay: PhoneOverlay,
    val open: Boolean,
    val tucked: Boolean,
    val handsOffStep: String? = null,
    val dockedEdge: BubbleEdge = BubbleEdge.Right,
    val dragging: Boolean = false,
    val activeKey: PhoneKey? = null,
)

/**
 * State 1 (Resting bubble) & State 10 (Working hands-off):
 * One small bubble docked on the screen's edge, with an optional compact step pill beside it
 * (or above it when docked on the bottom edge) while the assistant acts hands-off on the phone.
 */
@Composable
internal fun PhoneBubble(view: BubbleView, actions: BubbleActions) {
    val step = view.handsOffStep?.takeIf { !view.open && !view.dragging }
    if (step == null) {
        Mark(view, actions)
        return
    }
    when (view.dockedEdge) {
        BubbleEdge.Bottom -> Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HandsOffStepPill(step, dockedBottom = true)
            Mark(view, actions)
        }
        BubbleEdge.Left -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Mark(view, actions)
            HandsOffStepPill(step, dockedBottom = false)
        }
        BubbleEdge.Right -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HandsOffStepPill(step, dockedBottom = false)
            Mark(view, actions)
        }
    }
}

/** State 10: Compact responsive step pill beside the active bubble; wraps cleanly without clipping. */
@Composable
private fun HandsOffStepPill(step: String, dockedBottom: Boolean) {
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val maxWidth = if (dockedBottom) {
        (screenWidth - 32.dp).coerceIn(140.dp, 280.dp)
    } else {
        (screenWidth - IcodeSizes.Bubble - 44.dp).coerceIn(120.dp, 220.dp)
    }
    Box(
        modifier = Modifier
            .widthIn(max = maxWidth)
            .clip(RoundedCornerShape(14.dp))
            .background(IcodeColors.Surface.copy(alpha = PhonePanelTokens.STEP_PILL_ALPHA))
            .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(
            text = humanizePhoneText(step),
            style = floatingText(13.5f, lineHeightRatio = 1.3f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun Modifier.bubbleDrag(actions: BubbleActions): Modifier = pointerInput(Unit) {
    try {
        detectDragGestures(onDragEnd = actions.dragEnd, onDragCancel = actions.dragEnd) { change, _ ->
            change.consume()
            actions.drag()
        }
    } finally {
        actions.dragEnd()
    }
}

@Composable
private fun Mark(view: BubbleView, actions: BubbleActions) {
    val look = view.overlay.look
    val open = view.open
    val scale by animateFloatAsState(if (look == Look.Listening) LISTENING_SCALE else 1f, label = "listening")
    val fade by animateFloatAsState(
        if (view.tucked) IcodeResting.ALPHA else 1f,
        tween(if (view.tucked) IcodeResting.SETTLE_MILLIS else IcodeResting.WAKE_MILLIS),
        label = "tucked",
    )
    val shown by animateFloatAsState(if (open) 0f else 1f, tween(MORPH_MILLIS), label = "shown")
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) PRESSED_SCALE else 1f, label = "pressed")
    Box(
        Modifier.size(IcodeSizes.Bubble)
            .graphicsLayer {
                val gone = MORPH_SCALE + (1 - MORPH_SCALE) * shown
                scaleX = scale * press * gone
                scaleY = scale * press * gone
                alpha = fade * shown
            }
            .then(
                if (open) Modifier.clearAndSetSemantics {}
                else Modifier.semantics { contentDescription = describe(look) + if (view.overlay.asking) ", a question waits" else "" },
            )
            .bubbleDrag(actions)
            .clickable(interactionSource = source, indication = null) { actions.tap() },
        contentAlignment = Alignment.Center,
    ) {
        if (look == Look.Idle) {
            IcodeBrandMark(Modifier.fillMaxSize().clip(IcodeShapes.Pill))
        } else {
            Box(Modifier.fillMaxSize().clip(IcodeShapes.Pill).background(IcodeColors.SurfaceElevated))
        }
        when (look) {
            Look.Idle -> Unit
            Look.Listening -> {
                Ring(IcodeColors.Accent)
                Waveform(IcodeColors.Accent)
            }
            Look.Thinking -> {
                Spinner(IcodeColors.Accent)
                IcodeBrandMark(Modifier.padding(IcodeSizes.BubbleRing + IcodeSpacing.Space1).fillMaxSize().clip(IcodeShapes.Pill))
            }
            Look.Acting -> {
                Spinner(IcodeColors.Accent)
                ActingBubbleIcon(view.activeKey)
            }
            Look.Speaking -> Waveform(IcodeColors.Accent)
        }
        if (view.overlay.asking) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(ASKING_DOT_SIZE)
                    .clip(CircleShape)
                    .background(IcodeColors.Amber)
                    .border(2.dp, IcodeColors.Background, CircleShape),
            )
        }
    }
}

@Composable
internal fun Ring(color: Color) {
    Box(Modifier.fillMaxSize().border(IcodeSizes.BubbleRing, color, IcodeShapes.Pill))
}

@Composable
internal fun Spinner(color: Color) {
    IcodeSpinner(Modifier.fillMaxSize(), size = null, color = color, strokeWidth = IcodeSizes.BubbleRing)
}

/** Bars rising and falling while it listens or speaks; still where the system's animations are off. */
@Composable
internal fun Waveform(
    color: Color,
    height: Dp = IcodeSizes.Waveform,
    barWidth: Dp = IcodeSizes.WaveformBar,
    bars: List<Float> = BARS,
) {
    val moving = remember { ValueAnimator.areAnimatorsEnabled() }
    val phase by rememberInfiniteTransition(label = "wave").animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(WAVE_MILLIS, easing = LinearEasing)),
        label = "phase",
    )
    Row(horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro), verticalAlignment = Alignment.CenterVertically) {
        bars.forEachIndexed { index, level ->
            val share = if (moving) level * (WAVE_FLOOR + (1 - WAVE_FLOOR) * sin(phase + index * WAVE_STEP).absoluteValue) else level
            Box(Modifier.width(barWidth).height(height * share).background(color, IcodeShapes.Pill))
        }
    }
}

/** The target dragging shows at the top of the screen: dropped on it, the bubble is put away with the glow. */
@Composable
internal fun PhoneBubbleTarget(working: Boolean, over: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
        Box(
            Modifier.size(IcodeSizes.Bubble).background(if (over) IcodeColors.Error else IcodeColors.SurfaceElevated, IcodeShapes.Pill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Close, contentDescription = null, tint = if (over) IcodeColors.OnAccent else IcodeColors.TextPrimary, modifier = Modifier.size(IcodeSizes.IconLg))
        }
        Text(if (working) "Stop and hide" else "Hide", style = IcodeType.Caption.copy(color = IcodeColors.TextPrimary))
    }
}

internal fun describe(look: Look): String = when (look) {
    Look.Idle -> "iCode assistant"
    Look.Listening -> "Listening, tap to open"
    Look.Thinking -> "Assistant thinking"
    Look.Acting -> "Assistant acting on the phone, tap to look in"
    Look.Speaking -> "Reading aloud, tap to stop"
}

private val ASKING_DOT_SIZE = 12.dp
private const val LISTENING_SCALE = 1.1f
private const val PRESSED_SCALE = 0.94f
internal const val MORPH_MILLIS = 220
internal const val MORPH_SCALE = 0.88f

private const val WAVE_MILLIS = 1_100
private const val WAVE_FLOOR = 0.35f
private const val WAVE_STEP = 1.3f

private val BARS = listOf(0.45f, 0.75f, 1f, 0.75f, 0.45f)
