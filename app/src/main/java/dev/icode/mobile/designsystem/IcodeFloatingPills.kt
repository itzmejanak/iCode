package dev.icode.mobile.designsystem

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import dev.icode.mobile.domain.PillPlace
import dev.icode.mobile.domain.PillPlaces
import dev.icode.mobile.domain.ScreenEdge
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The edge the hub drawn here is docked on: it grows inward from that edge. */
val LocalPillEdge = staticCompositionLocalOf { ScreenEdge.End }

/** Whether the hub anchors toward the end edge of the screen ([PillPlaces.iconAtEnd]). */
val LocalPillIconAtEnd = staticCompositionLocalOf { true }

/** TalkBack's ways to move the hub to each other edge and along its own edge. */
val LocalPillMoves = compositionLocalOf<(String) -> List<CustomAccessibilityAction>> { { emptyList() } }

/**
 * The floating hub is hidden ([IcodeFloors.hidesStack]): it stays composed, keeping its state,
 * but is not placed, so it is neither drawn nor touchable, says nothing to TalkBack, keeps nothing
 * from the back gesture ([keptFromBackGesture]), and its Back handler is off.
 */
val LocalPillsHidden = compositionLocalOf { false }

/** True while the hub is actively being dragged or gliding to an edge; pauses gesture-exclusion IPC. */
internal val LocalPillMoving = compositionLocalOf { false }

/** Whether the hub drawn here is hidden ([LocalPillsHidden]), as it changes: what [shownFor] waits on. */
@Composable
internal fun rememberPillsHidden(): Flow<Boolean> {
    val hidden = rememberUpdatedState(LocalPillsHidden.current)
    return remember { snapshotFlow { hidden.value } }
}

/**
 * Returns once the hub has been shown, not hidden, for [millis] in all. Hidden, time pauses, and
 * resumes with the remaining duration once shown again.
 */
internal suspend fun Flow<Boolean>.shownFor(millis: Long) {
    var left = millis
    while (true) {
        first { hidden -> !hidden }
        val shownAt = TimeSource.Monotonic.markNow()
        withTimeoutOrNull(left) { first { hidden -> hidden } } ?: return
        left -= shownAt.elapsedNow().inWholeMilliseconds
        if (left <= 0) return
    }
}

/** Kept from Android's back gesture on the edge where the resting notch sits; paused while hidden or moving. */
@Composable
internal fun Modifier.keptFromBackGesture(): Modifier =
    if (LocalPillsHidden.current || LocalPillMoving.current) this else systemGestureExclusion()

/** Last laid-out footing and placed corner of the unified hub, for spring gliding and TalkBack moves. */
private class HubFooting {
    var at: IntOffset? = null
    var placedAt: IntOffset? = null
    var glide = false
    var spot = PillPlaces.Spot(0f, 0f)
    var size = 0f
    var areaWidth = 0f
    var areaHeight = 0f
}

/**
 * Lays out the single unified floating hub flush on its docked edge ([place]; default: end edge
 * above [floor]). When closed (`!open`), dragging past touch slop directly on the notch lifts a
 * floating tile under the finger on a GPU translation layer and snaps it to the nearest edge.
 */
@Composable
internal fun AnimatedVisibilityScope.FloatingHubSlot(
    place: PillPlace?,
    onPlaced: (PillPlace) -> Unit,
    open: Boolean,
    floor: Dp,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val floorPx = with(density) { floor.toPx() }
    val footPx = with(density) { IcodeSizes.DockedPill.toPx() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val hidden = LocalPillsHidden.current
    val footing = remember { HubFooting() }
    val lastPlace = remember { arrayOfNulls<PillPlace?>(1) }
    val hadPlace = remember { BooleanArray(1) }

    Layout(
        modifier = Modifier.fillMaxSize().then(if (hidden) Modifier.clearAndSetSemantics { } else Modifier),
        content = { HubDraggableBox(place, onPlaced, open, footing, content) },
    ) { measurables, constraints ->
        val placeable = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val areaWidth = width.toFloat()
        val areaHeight = height.toFloat()
        val spot = PillPlaces.spot(footPx, footPx, areaWidth, areaHeight, place, floorPx, rtl)
        val moved = hadPlace[0] && lastPlace[0] != place
        hadPlace[0] = true
        lastPlace[0] = place
        val edge = place?.edge ?: ScreenEdge.End
        val onRight = (edge == ScreenEdge.End) != rtl
        val x = when {
            edge.across -> (spot.x + (footPx - placeable.width) / 2f).coerceIn(0f, max(0f, areaWidth - placeable.width))
            onRight -> max(0f, areaWidth - placeable.width)
            else -> 0f
        }
        val y = when (edge) {
            ScreenEdge.Top -> 0f
            ScreenEdge.Bottom -> max(0f, areaHeight - placeable.height)
            ScreenEdge.Start, ScreenEdge.End -> {
                // Always anchor the bottom edge to the footing's foot so opening and closing
                // grow/shrink smoothly from one fixed anchor without a vertical jump.
                (spot.y + footPx - placeable.height).coerceIn(0f, max(0f, areaHeight - placeable.height))
            }
        }
        layout(width, height) {
            if (hidden) return@layout
            val placedOffset = IntOffset(x.roundToInt(), y.roundToInt())
            footing.apply {
                at = IntOffset(spot.x.roundToInt(), spot.y.roundToInt())
                placedAt = placedOffset
                glide = moved
                this.spot = spot
                size = footPx
                this.areaWidth = areaWidth
                this.areaHeight = areaHeight
            }
            placeable.place(placedOffset.x, placedOffset.y)
        }
    }
}

@Composable
private fun AnimatedVisibilityScope.HubDraggableBox(
    place: PillPlace?,
    onPlaced: (PillPlace) -> Unit,
    open: Boolean,
    footing: HubFooting,
    content: @Composable () -> Unit,
) {
    val edge = place?.edge ?: ScreenEdge.End
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val placed by rememberUpdatedState(onPlaced)
    val rtl by rememberUpdatedState(LocalLayoutDirection.current == LayoutDirection.Rtl)
    val motion = remember { Animatable(IntOffset.Zero, IntOffset.VectorConverter) }
    var drag by remember { mutableStateOf(Offset.Zero) }
    var grab by remember { mutableStateOf<Offset?>(null) }
    var settling by remember { mutableStateOf(false) }
    val lift by animateFloatAsState(if (grab != null) 1f else 0f, spring(stiffness = Spring.StiffnessMedium), label = "hub-lift")
    val lastPlaced = remember { arrayOfNulls<IntOffset>(1) }
    val hidden = LocalPillsHidden.current
    val moving = grab != null || settling || motion.isRunning

    val floors = LocalIcodeFloors.current
    // Never leave the notch stuck invisible if a sheet, Back press, or open flip cancels an active drag.
    LaunchedEffect(open, hidden) {
        if (open || hidden) {
            grab = null
            drag = Offset.Zero
            settling = false
        }
    }

    fun movedTo(onto: ScreenEdge, step: Float = 0f): PillPlace? {
        if (footing.at == null) return null
        val along = PillPlaces.alongOf(edge, footing.spot, footing.size, footing.size, footing.areaWidth, footing.areaHeight, rtl)
        return PillPlace(onto, (along + step).coerceIn(0f, 1f))
    }
    val moves: (String) -> List<CustomAccessibilityAction> = remember(edge) {
        { name ->
            val other = ScreenEdge.entries.filter { it != edge }.map { onto ->
                CustomAccessibilityAction("Move $name to the ${edgeName(onto, rtl)} edge") { movedTo(onto)?.let(placed) != null }
            }
            val (back, forth) = if (edge.across) {
                if (rtl) "right" to "left" else "left" to "right"
            } else {
                "down" to "up"
            }
            other + listOf(
                CustomAccessibilityAction("Move $name $forth") { movedTo(edge, MOVE_STEP)?.let(placed) != null },
                CustomAccessibilityAction("Move $name $back") { movedTo(edge, -MOVE_STEP)?.let(placed) != null },
            )
        }
    }

    // Pointer input stays on the untranslated outer box so touch deltas never oscillate with visual translation.
    val dragModifier = if (open) {
        Modifier
    } else {
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                awaitPointerEvent()
                var over = Offset.Zero
                val start = awaitTouchSlopOrCancellation(down.id) { change, slop ->
                    change.consume()
                    over = slop
                } ?: return@awaitEachGesture
                val initialGrab = start.position - over
                grab = initialGrab
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                drag += over
                var completed = false
                try {
                    drag(start.id) { change ->
                        drag += change.positionChange()
                        change.consume()
                    }
                    completed = true
                } finally {
                    val baseOffset = motion.value
                    val totalOffset = Offset(baseOffset.x + drag.x, baseOffset.y + drag.y)
                    val dropped = if (completed) {
                        footing.placedAt?.let { origin ->
                            val fingerX = origin.x + initialGrab.x + totalOffset.x
                            val fingerY = origin.y + initialGrab.y + totalOffset.y
                            PillPlaces.placeAt(fingerX, fingerY, footing.areaWidth, footing.areaHeight, footing.size, footing.size, rtl)
                        }
                    } else null
                    grab = null
                    drag = Offset.Zero
                    if (completed) {
                        scope.launch {
                            motion.snapTo(totalOffset.round())
                            settling = true
                            dropped?.let(placed)
                            withFrameNanos { }
                            if (settling) {
                                try {
                                    motion.animateTo(IntOffset.Zero, GLIDE)
                                } finally {
                                    settling = false
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    Box(
        Modifier
            .onPlaced {
                val now = footing.placedAt ?: return@onPlaced
                val before = lastPlaced[0]
                lastPlaced[0] = now
                if (before != null && before != now && (footing.glide || settling)) {
                    settling = false
                    scope.launch {
                        motion.snapTo(motion.value + (before - now))
                        motion.animateTo(IntOffset.Zero, GLIDE)
                    }
                }
            }
            .onGloballyPositioned { floors?.hubAt = it.boundsInRoot() }
            .then(dragModifier)
            .animateEnterExit(enter = pillEnter(edge), exit = pillExit(edge)),
    ) {
        // Pure GPU-layer translation during drag and dock glide: zero per-frame relayout.
        Box(
            Modifier.graphicsLayer {
                translationX = motion.value.x + drag.x
                translationY = motion.value.y + drag.y
            },
        ) {
            Box(Modifier.graphicsLayer { alpha = 1f - lift }) {
                CompositionLocalProvider(
                    LocalPillEdge provides edge,
                    LocalPillIconAtEnd provides PillPlaces.iconAtEnd(place),
                    LocalPillMoves provides moves,
                    LocalPillMoving provides moving,
                ) { content() }
            }
            val at = grab
            if (at != null || lift > 0f) FloatingBubble(at, lift)
        }
    }
}

/** The lifted tile shown under the finger while moving the hub to another edge. */
@Composable
private fun FloatingBubble(at: Offset?, lift: Float) {
    var last by remember { mutableStateOf(Offset.Zero) }
    if (at != null) last = at
    val line = edgeLine
    val bubble = with(LocalDensity.current) { IcodeSizes.DockedPill.toPx() }
    Box(
        Modifier
            .graphicsLayer {
                translationX = last.x - bubble / 2f
                translationY = last.y - bubble / 2f
                val scale = BUBBLE_FROM + (1f - BUBBLE_FROM) * lift
                scaleX = scale
                scaleY = scale
                alpha = lift
            }
            .size(IcodeSizes.DockedPill)
            .shadow(BUBBLE_ELEVATION, LIFTED)
            .background(IcodeColors.SurfaceElevated, LIFTED)
            .then(if (line != null) Modifier.border(1.dp, line, LIFTED) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Outlined.Apps, contentDescription = null, tint = IcodeColors.Accent, modifier = Modifier.size(IcodeSizes.IconXl))
    }
}

/** Slide-in transition from [edge]. */
@Composable
fun pillEnter(edge: ScreenEdge = LocalPillEdge.current): EnterTransition {
    val way = outward(edge)
    return if (edge.across) slideInVertically { way * it } + fadeIn() else slideInHorizontally { way * it } + fadeIn()
}

/** Slide-out transition toward [edge]. */
@Composable
fun pillExit(edge: ScreenEdge = LocalPillEdge.current): ExitTransition {
    val way = outward(edge)
    return if (edge.across) slideOutVertically { way * it } + fadeOut() else slideOutHorizontally { way * it } + fadeOut()
}

/** Toward [edge] on screen: 1 for right or bottom, -1 for left or top. */
@Composable
internal fun outward(edge: ScreenEdge): Int {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return when (edge) {
        ScreenEdge.End -> if (rtl) -1 else 1
        ScreenEdge.Start -> if (rtl) 1 else -1
        ScreenEdge.Bottom -> 1
        ScreenEdge.Top -> -1
    }
}

private fun edgeName(edge: ScreenEdge, rtl: Boolean): String = when (edge) {
    ScreenEdge.Start -> if (rtl) "right" else "left"
    ScreenEdge.End -> if (rtl) "left" else "right"
    ScreenEdge.Top -> "top"
    ScreenEdge.Bottom -> "bottom"
}

private val GLIDE = spring<IntOffset>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium)
private const val MOVE_STEP = 0.2f
private const val BUBBLE_FROM = 0.6f
private val BUBBLE_ELEVATION = 8.dp
private val LIFTED = RoundedCornerShape(8.dp)
