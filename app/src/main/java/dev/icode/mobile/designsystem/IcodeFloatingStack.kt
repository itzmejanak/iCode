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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.icode.mobile.domain.PillPlace

/**
 * What the floating hub stands clear of (docs/design-and-navigation.md): the top edges of the +
 * buttons and foot bars on screen, each reported by the design system's own ([floor]), so no screen
 * wires it; and the sheets open over the screen, which the hub is hidden under.
 */
@Stable
class IcodeFloors {
    private val tops = mutableStateMapOf<Any, Float>()
    private val sheets = mutableStateMapOf<Any, Unit>()

    /** The highest floor's top edge, in the root's pixels; none, nothing to stand above. */
    val highest: Float? get() = tops.values.minOrNull()

    val sheetOpen: Boolean get() = sheets.isNotEmpty()

    /**
     * The hub is hidden while a sheet is open or it is not [visible]. Hidden, it stays composed so
     * its open state, timers and edge placement survive sheets cleanly ([LocalPillsHidden]).
     */
    fun hidesStack(visible: Boolean): Boolean = !visible || sheetOpen

    internal fun report(key: Any, top: Float) {
        tops[key] = top
    }

    internal fun sheet(key: Any) {
        sheets[key] = Unit
    }

    internal fun leave(key: Any) {
        tops.remove(key)
        sheets.remove(key)
    }
}

val LocalIcodeFloors = staticCompositionLocalOf<IcodeFloors?> { null }

/** This + or foot bar is a floor the floating hub stands above while it is on screen. */
@Composable
internal fun Modifier.floor(): Modifier {
    val floors = LocalIcodeFloors.current ?: return this
    val key = remember { Any() }
    DisposableEffect(floors, key) { onDispose { floors.leave(key) } }
    return onGloballyPositioned { floors.report(key, it.boundsInRoot().top) }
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
