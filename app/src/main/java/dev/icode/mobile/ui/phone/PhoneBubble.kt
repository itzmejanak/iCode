package dev.icode.mobile.ui.phone

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeResting
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhoneOverlay
import kotlinx.coroutines.delay

/** What the bubble does: tapped, and dragged — it follows the finger on the screen. */
internal class BubbleActions(val tap: () -> Unit, val drag: () -> Unit, val dragEnd: () -> Unit)

/**
 * What the bubble shows now: [open] gives way to the panel; [flash] and [moment] are what just happened. Where it stands says
 * whether it is [tucked] at its edge and [resting] there, which way it looks, how it [lean]s while [dragging], and how
 * often it has been let go ([landings]).
 */
internal class BubbleView(
    val overlay: PhoneOverlay,
    val open: Boolean,
    val flash: PearState? = null,
    val moment: PearState? = null,
    val tucked: Boolean = false,
    val resting: PearState? = null,
    val looksRight: Boolean = false,
    val dragging: Boolean = false,
    val lean: Float = 0f,
    val landings: Int = 0,
    val activeKey: PhoneKey? = null,
)

/** The assistant over other apps: the pear, docked on the screen's edge (docs/voice-and-phone-control.md). */
@Composable
internal fun PhoneBubble(view: BubbleView, actions: BubbleActions) {
    val overlay = view.overlay
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val state = seen(PearState.shown(overlay.look, overlay.asking, finger = pressed && !view.dragging, view.flash, view.moment, view.resting), overlay.commands)
    val fade by animateFloatAsState(
        if (view.tucked) IcodeResting.ALPHA else 1f,
        tween(if (view.tucked) IcodeResting.SETTLE_MILLIS else IcodeResting.WAKE_MILLIS),
        label = "tucked",
    )
    val shown by animateFloatAsState(if (view.open) 0f else 1f, tween(MORPH_MILLIS), label = "shown")
    val lean by animateFloatAsState(view.lean, tween(LEAN_MILLIS), label = "lean")
    Box(
        Modifier.size(IcodeSizes.Bubble)
            .graphicsLayer {
                val gone = MORPH_SCALE + (1 - MORPH_SCALE) * shown
                scaleX = gone
                scaleY = gone
                alpha = fade * shown
                rotationZ = lean
                transformOrigin = FEET
            }
            .then(
                if (view.open) Modifier.clearAndSetSemantics {}
                else Modifier.semantics { contentDescription = PearState.words(overlay.look, overlay.asking, view.moment) },
            )
            // At a side it stands where a swipe is Android's Back, which would take the drag away.
            .systemGestureExclusion()
            .bubbleDrag(actions)
            .clickable(interactionSource = source, indication = null) { actions.tap() },
    ) {
        Pear(
            state, Modifier.fillMaxSize(), key = view.activeKey.takeIf { state == PearState.Acting },
            mirrored = view.looksRight, moving = !view.open, landings = view.landings,
        )
    }
}

/** [wanted], but the state before it stays long enough to be seen ([PearState.wait]), and so does each of the [commands]. */
@Composable
private fun seen(wanted: PearState, commands: Int): PearState {
    var state by remember { mutableStateOf(wanted) }
    var since by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    var told by remember { mutableIntStateOf(commands) }
    LaunchedEffect(wanted, commands) {
        suspend fun to(next: PearState) {
            if (next == state) return
            delay(PearState.wait(state, SystemClock.uptimeMillis() - since, next))
            state = next
            since = SystemClock.uptimeMillis()
        }
        if (PearState.missed(commands, told, wanted)) to(PearState.Working)
        to(wanted)
        told = commands
    }
    return state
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

/**
 * What the turn does on the phone, in its own words, beside the bubble or over it. They stand in a strip as wide as the
 * screen, a window of its own that takes no touch: what is under them stays the app's. [left] says where, by their width.
 */
@Composable
internal fun BubbleWords(step: String, dockedBottom: Boolean, left: (Int) -> Int) {
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val maxWidth = if (dockedBottom) (screenWidth - 32.dp).coerceIn(140.dp, 280.dp) else (screenWidth - IcodeSizes.Bubble - 44.dp).coerceIn(120.dp, 220.dp)
    Box(Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .layout { measurable, constraints ->
                    val words = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                    val top = constraints.maxHeight - words.height
                    // By the screen's left, whichever way the language runs.
                    layout(constraints.maxWidth, constraints.maxHeight) { words.place(left(words.width), if (dockedBottom) top else top / 2) }
                }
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
}

/** The target dragging shows at the top of the screen: dropped on it, the bubble is put away with the glow. */
@Composable
internal fun PhoneBubbleTarget(working: Boolean, over: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
        Box(
            Modifier.size(IcodeSizes.BubbleTarget).background(if (over) IcodeColors.Error else IcodeColors.SurfaceElevated, IcodeShapes.Pill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Close, contentDescription = null, tint = if (over) IcodeColors.OnAccent else IcodeColors.TextPrimary, modifier = Modifier.size(IcodeSizes.IconLg))
        }
        Text(if (working) "Stop and hide" else "Hide", style = IcodeType.Caption.copy(color = IcodeColors.TextPrimary))
    }
}

/** It leans round its feet. */
private val FEET = TransformOrigin(0.5f, 0.9f)
private const val LEAN_MILLIS = 160
internal const val MORPH_MILLIS = 220
internal const val MORPH_SCALE = 0.88f
