package dev.icode.mobile.ui.phone

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView

/** The bubble dragged by a [finger]: it goes along, over the [target] that puts it away, and [dropped] says whether it did. */
internal class BubbleDrag(private val windows: OverlayWindows, private val place: BubblePlacement, val target: ComposeView, private val dropped: (away: Boolean) -> Unit) {
    /** Where the finger is on the screen, which a window moved under it does not change. */
    var finger = 0f to 0f
    var overTarget by mutableStateOf(false)
        private set
    private var targetOut = false

    fun move() {
        place.dragTo(finger.first, finger.second)
        overTarget = place.overTarget()
        if (!targetOut && windows.add(target, place.targetParams)) targetOut = true
    }

    fun end() {
        if (!place.dragging) return
        if (targetOut) windows.remove(target)
        targetOut = false
        val away = overTarget
        overTarget = false
        place.drop(away)
        dropped(away)
    }
}
