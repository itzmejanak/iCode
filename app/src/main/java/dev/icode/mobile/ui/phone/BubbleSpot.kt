package dev.icode.mobile.ui.phone

import dev.icode.mobile.domain.phone.PhoneBounds
import kotlin.math.abs
import kotlin.math.roundToInt

/** The edges the bubble docks on. Not the top: the status bar is there, and the target that puts it away. */
internal enum class BubbleEdge { Bottom, Left, Right }

/**
 * The screen the bubble stands on, in pixels: its size, how far bars and cutout reach in from each side, how high what
 * it must not lie on is at the bottom — Android's [buttons], or iCode's own bar; 0 where nothing is — and the [things]
 * at its edges it gives way to.
 */
internal data class BubbleGround(
    val width: Int,
    val height: Int,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val buttons: Int,
    val density: Float,
    val things: List<PhoneBounds> = emptyList(),
) {
    fun px(dp: Float): Int = (dp * density).roundToInt()

    /**
     * This screen with iCode's page on it: the bubble stands on its bars and beside its rail. Not under a sheet, which
     * covers them, nor where iCode has only a part of the screen.
     */
    fun within(room: PearRoom?): BubbleGround {
        if (room == null || room.sheet || room.width != width || room.height != height) return this
        val foot = height - room.foot
        return copy(
            left = maxOf(left, room.left), right = maxOf(right, width - room.right), bottom = maxOf(bottom, foot),
            buttons = if (foot > bottom) foot else buttons, things = room.things,
        )
    }

    /** The place nearest to [wanted], from [first] to [last], for [size] pixels that lie on none of [taken]; [wanted] itself where there is none. */
    fun free(wanted: Int, first: Int, last: Int, size: Int, taken: List<IntRange>): Int {
        val gap = px(THING_GAP_DP)
        return (listOf(wanted) + taken.flatMap { listOf(it.first - gap - size, it.last + gap) })
            .filter { at -> at in first..last && taken.none { at < it.last && at + size > it.first } }
            .minByOrNull { abs(it - wanted) } ?: wanted
    }

    private companion object {
        const val THING_GAP_DP = 8f
    }
}

/**
 * Where the bubble stands: its [edge], and how far [along] it its middle is, of 1. Both hold on any screen, so a phone
 * that is turned keeps them. Everything else follows from them and the [BubbleGround], in pixels from the top left.
 */
internal data class BubbleSpot(val edge: BubbleEdge, val along: Float) {
    /** At rest it goes partly behind its edge; over Android's buttons and beside a cutout it only fades. */
    fun sinks(ground: BubbleGround): Boolean = when (edge) {
        BubbleEdge.Bottom -> ground.buttons == 0
        BubbleEdge.Left -> ground.left == 0
        BubbleEdge.Right -> ground.right == 0
    }

    /** Whichever edge it is on, it looks to the middle of the screen. */
    fun looksRight(): Boolean = edge == BubbleEdge.Left || edge == BubbleEdge.Bottom && along < 0.5f

    /** The top left of the bubble, [size] wide and high; [resting] at its edge or all in sight. */
    fun corner(ground: BubbleGround, size: Int, resting: Boolean): Pair<Int, Int> {
        val sunk = resting && sinks(ground)
        if (edge == BubbleEdge.Bottom) {
            val top = lowest(ground, size)
            val last = ground.width - ground.right - size
            val wanted = (along * ground.width - size / 2f).roundToInt().within(ground.left, last)
            val left = ground.free(wanted, ground.left, last, size, ground.things.filter { it.top < top + size && it.bottom > top }.map { it.left..it.right })
            // Not half: its eyes stay over the edge.
            return left to if (sunk) ground.height - size * 5 / 8 else top
        }
        val left = if (edge == BubbleEdge.Left) ground.left else ground.width - ground.right - size
        val (first, last) = ground.top + ground.px(TOP_MARGIN_DP) to lowest(ground, size)
        val wanted = (along * ground.height - size / 2f).roundToInt().within(first, last)
        val top = ground.free(wanted, first, last, size, ground.things.filter { it.left < left + size && it.right > left }.map { it.top..it.bottom })
        return (if (!sunk) left else if (edge == BubbleEdge.Left) -size / 2 else ground.width - size / 2) to top
    }

    /** The left of its words, [words] wide: beside it, or over its middle, and all on the screen. */
    fun wordsLeft(ground: BubbleGround, size: Int, words: Int): Int {
        val (left, _) = corner(ground, size, resting = false)
        val gap = ground.px(WORDS_GAP_DP)
        val margin = ground.px(WORDS_MARGIN_DP)
        return when (edge) {
            BubbleEdge.Bottom -> left + (size - words) / 2
            BubbleEdge.Left -> left + size + gap
            BubbleEdge.Right -> left - gap - words
        }.within(margin, ground.width - margin - words)
    }

    /** The top of the [strip] its words stand in the middle of, level with it; at the bottom they stand at its foot, over the bubble. */
    fun wordsTop(ground: BubbleGround, size: Int, strip: Int): Int {
        val (_, top) = corner(ground, size, resting = false)
        return if (edge == BubbleEdge.Bottom) top - ground.px(WORDS_GAP_DP) - strip else top + (size - strip) / 2
    }

    companion object {
        /** The pear's feet end a little over its box, so this looks as the 10 dp of a round bubble. */
        private const val BOTTOM_MARGIN_DP = 8f
        private const val TOP_MARGIN_DP = 12f
        private const val WORDS_GAP_DP = 4f
        private const val WORDS_MARGIN_DP = 16f

        private fun lowest(ground: BubbleGround, size: Int) = ground.height - ground.bottom - ground.px(BOTTOM_MARGIN_DP) - size

        /** On a screen too small for both ends, the first one holds. */
        private fun Int.within(first: Int, last: Int) = coerceAtMost(last).coerceAtLeast(first)

        /** The top left of the bubble in the middle of the [ground]'s foot, its own middle [up] from the bars: where live voice has its pear. */
        fun middle(ground: BubbleGround, size: Int, up: Int): Pair<Int, Int> = (ground.width - size) / 2 to ground.height - ground.bottom - up - size / 2

        /** Let go with its top left at ([left], [top]): the nearest edge, as far along it as it was. */
        fun nearest(left: Int, top: Int, size: Int, ground: BubbleGround): BubbleSpot {
            val edge = listOf(
                BubbleEdge.Bottom to ground.height - ground.bottom - top - size,
                BubbleEdge.Left to left - ground.left,
                BubbleEdge.Right to ground.width - ground.right - left - size,
            ).minBy { it.second }.first
            return BubbleSpot(edge, if (edge == BubbleEdge.Bottom) (left + size / 2f) / ground.width else (top + size / 2f) / ground.height)
        }
    }
}
