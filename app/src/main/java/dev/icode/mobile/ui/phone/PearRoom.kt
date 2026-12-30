package dev.icode.mobile.ui.phone

import androidx.compose.ui.geometry.Rect
import dev.icode.mobile.designsystem.IcodeFloors
import dev.icode.mobile.domain.phone.PearGround
import dev.icode.mobile.domain.phone.PhoneBounds
import kotlin.math.roundToInt

/** What iCode shows under the pear: which page is its [ground], and the [room] there, null where iCode is not. */
internal data class PearPlace(val ground: PearGround, val room: PearRoom? = null)

/**
 * What of iCode's page the pear stands clear of (docs/voice-and-phone-control.md), in the pixels of iCode's
 * window, [width] by [height]: its bars, by where the page between them ends — [left], [right], [foot], the
 * keyboard too — and the [things] at its edges: the tool dock, a list's +. A [sheet] covers all of them.
 */
internal data class PearRoom(
    val width: Int,
    val height: Int,
    val left: Int = 0,
    val right: Int = width,
    val foot: Int = height,
    val things: List<PhoneBounds> = emptyList(),
    val sheet: Boolean = false,
) {
    companion object {
        /** From what the design system's own parts report of themselves; the page itself ends at [foot]. */
        fun of(width: Int, height: Int, foot: Float, floors: IcodeFloors): PearRoom {
            val (bars, small) = floors.floors.filterNot { it.isEmpty }.partition { it.width >= width / 2f }
            val rails = floors.rails.filterNot { it.isEmpty }
            return PearRoom(
                width, height,
                left = rails.filter { it.left <= 0f }.maxOfOrNull { it.right.roundToInt() } ?: 0,
                right = rails.filter { it.right >= width }.minOfOrNull { it.left.roundToInt() } ?: width,
                foot = bars.fold(foot) { lowest, bar -> minOf(lowest, bar.top) }.roundToInt(),
                things = (small + listOfNotNull(floors.hub)).map { it.pixels() },
                sheet = floors.sheetOpen,
            )
        }

        private fun Rect.pixels() = PhoneBounds(left.roundToInt(), top.roundToInt(), right.roundToInt(), bottom.roundToInt())
    }
}
