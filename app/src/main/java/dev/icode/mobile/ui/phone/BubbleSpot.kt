package dev.icode.mobile.ui.phone

import kotlin.math.roundToInt

/** The edges the bubble docks on. Not the top: the status bar is there, and the target that puts it away. */
internal enum class BubbleEdge { Bottom, Left, Right }

/**
 * The screen the bubble stands on, in pixels: its size, how far bars and cutout reach in from each side, and how high
 * Android's [buttons] are, 0 where it is used by gestures.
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
) {
    fun px(dp: Float): Int = (dp * density).roundToInt()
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
            val left = (along * ground.width - size / 2f).roundToInt().within(ground.left, ground.width - ground.right - size)
            // Not half: its eyes stay over the edge.
            return left to if (sunk) ground.height - size * 5 / 8 else lowest(ground, size)
        }
        val left = if (edge == BubbleEdge.Left) (if (sunk) -size / 2 else ground.left) else ground.width - (if (sunk) size / 2 else size + ground.right)
        return left to (along * ground.height - size / 2f).roundToInt().within(ground.top + ground.px(TOP_MARGIN_DP), lowest(ground, size))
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

        /** Let go with its top left at ([left], [top]): the nearest edge, as far along it as it was. */
        fun nearest(left: Int, top: Int, size: Int, ground: BubbleGround): BubbleSpot {
            val edge = listOf(
                BubbleEdge.Bottom to ground.height - top - size,
                BubbleEdge.Left to left,
                BubbleEdge.Right to ground.width - left - size,
            ).minBy { it.second }.first
            return BubbleSpot(edge, if (edge == BubbleEdge.Bottom) (left + size / 2f) / ground.width else (top + size / 2f) / ground.height)
        }
    }
}
