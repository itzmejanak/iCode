package dev.icode.mobile.designsystem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.icode.mobile.domain.PillPlace

/**
 * What floats over a page stands clear of (docs/design-and-navigation.md): the + buttons and foot bars on
 * screen and the bars at its sides, each reported by the design system's own ([floor], [rail]), so no
 * screen wires it; and the sheets open over the screen. The hub stands above the [highest] floor, hidden
 * under sheets; the pear gives way to the [hub] too.
 */
@Stable
class IcodeFloors {
    private val onFoot = mutableStateMapOf<Any, Rect>()
    private val atSide = mutableStateMapOf<Any, Rect>()
    private val sheets = mutableStateMapOf<Any, Unit>()
    private val faces = mutableStateMapOf<Any, Unit>()

    /** The + buttons and foot bars, in the root's pixels. */
    val floors: Collection<Rect> get() = onFoot.values

    /** The bars at the page's sides. */
    val rails: Collection<Rect> get() = atSide.values

    /** Where the floating hub is; null while it is hidden. */
    val hub: Rect? get() = hubAt.takeIf { hubShown }
    internal var hubAt by mutableStateOf<Rect?>(null)
    internal var hubShown by mutableStateOf(false)

    /** The highest floor's top edge; none, nothing to stand above. */
    val highest: Float? get() = onFoot.values.minOfOrNull { it.top }

    val sheetOpen: Boolean get() = sheets.isNotEmpty()

    /** A page or a sheet draws the assistant itself: the floating one steps aside, there are never two. */
    val faceShown: Boolean get() = faces.isNotEmpty()

    /**
     * The hub is hidden while a sheet is open or it is not [visible]. Hidden, it stays composed so
     * its open state, timers and edge placement survive sheets cleanly ([LocalPillsHidden]).
     */
    fun hidesStack(visible: Boolean): Boolean = !visible || sheetOpen

    /** A bar that shows nothing has no height, and nobody stands on it: its top would be the page's. */
    internal fun report(key: Any, floor: Rect) {
        if (floor.isEmpty) onFoot.remove(key) else onFoot[key] = floor
    }

    internal fun reportRail(key: Any, rail: Rect) {
        atSide[key] = rail
    }

    internal fun sheet(key: Any) {
        sheets[key] = Unit
    }

    internal fun face(key: Any) {
        faces[key] = Unit
    }

    internal fun leave(key: Any) {
        onFoot.remove(key)
        atSide.remove(key)
        sheets.remove(key)
        faces.remove(key)
    }
}

val LocalIcodeFloors = staticCompositionLocalOf<IcodeFloors?> { null }

/** This + or foot bar is a floor the floating hub stands above while it is on screen. */
@Composable
internal fun Modifier.floor(): Modifier = reported(IcodeFloors::report)

/** This bar at the page's side is one the pear stands beside while it is on screen. */
@Composable
internal fun Modifier.rail(): Modifier = reported(IcodeFloors::reportRail)

/** [tell] is called as a function, never on the floors: there a method of the same name would be taken instead, and a rail be a floor. */
@Composable
private fun Modifier.reported(tell: (IcodeFloors, Any, Rect) -> Unit): Modifier {
    val floors = LocalIcodeFloors.current ?: return this
    val key = remember { Any() }
    DisposableEffect(floors, key) { onDispose { floors.leave(key) } }
    return onGloballyPositioned { tell(floors, key, it.boundsInRoot()) }
}

/** The assistant is drawn on the page while this is composed ([IcodeFloors.faceShown]); in a window of its own, nobody is told. */
@Composable
internal fun FaceShown() {
    val floors = LocalIcodeFloors.current ?: return
    DisposableEffect(floors) {
        val key = Any()
        floors.face(key)
        onDispose { floors.leave(key) }
    }
}

/**
 * A sheet is open over the screen while this is composed: the floating hub is hidden under it from
 * the first frame the sheet composes.
 */
@Composable
internal fun SheetOpen() {
    val floors = LocalIcodeFloors.current ?: return
    remember(floors) { SheetMark(floors) }
}

/** One open sheet among [floors]: from its first composition until it leaves composition. */
internal class SheetMark(private val floors: IcodeFloors) : RememberObserver {
    init {
        floors.sheet(this)
    }

    override fun onRemembered() = Unit

    override fun onForgotten() = floors.leave(this)

    override fun onAbandoned() = floors.leave(this)
}

/**
 * Hosts the unified floating hub over workspace screens, above the highest of [floors] and at least
 * [IcodeSizes.FabClearance] up, hidden cleanly while any sheet is open or [visible] is false
 * ([IcodeFloors.hidesStack]). When [onOutside] is non-null (hub open), any first touch outside
 * closes it immediately.
 */
@Composable
fun IcodeFloatingHubHost(
    floors: IcodeFloors,
    visible: Boolean,
    open: Boolean,
    place: PillPlace?,
    onPlaced: (PillPlace) -> Unit,
    onOutside: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    var bottom by remember { mutableFloatStateOf(0f) }
    val hidden = floors.hidesStack(visible)
    var arrived by remember { mutableStateOf(false) }
    if (!hidden) arrived = true
    SideEffect { floors.hubShown = !hidden }
    DisposableEffect(floors) { onDispose { floors.hubShown = false } }
    Box(Modifier.fillMaxSize().onGloballyPositioned { bottom = it.boundsInRoot().bottom }) {
        val above = floors.highest?.let { with(LocalDensity.current) { (bottom - it).toDp() } + IcodeSpacing.Space2 }
        if (onOutside != null && !hidden) {
            val outside by rememberUpdatedState(onOutside)
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        outside()
                        waitForUpOrCancellation()?.consume()
                    }
                },
            )
        }
        AnimatedVisibility(visible = arrived, modifier = Modifier.fillMaxSize(), enter = EnterTransition.None, exit = ExitTransition.None) {
            CompositionLocalProvider(LocalPillsHidden provides hidden) {
                FloatingHubSlot(
                    place = place,
                    onPlaced = onPlaced,
                    open = open,
                    floor = maxOf(IcodeSizes.FabClearance, above ?: 0.dp),
                    content = content,
                )
            }
        }
    }
}
