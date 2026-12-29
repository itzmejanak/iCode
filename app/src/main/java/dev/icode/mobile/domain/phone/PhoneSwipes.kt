package dev.icode.mobile.domain.phone

/** The strokes and keys the agent sends the screen itself, where no element takes the act. */
object PhoneSwipes {
    /** A stroke's start and end. */
    data class Stroke(val x1: Int, val y1: Int, val x2: Int, val y2: Int)

    /**
     * A swipe across the middle of a [width] × [height] screen that scrolls its content [direction]:
     * to see what is further down, the finger moves up, as a person's does.
     */
    fun across(
        width: Int,
        height: Int,
        direction: PhoneDirection,
        distance: PhoneScrollDistance = PhoneScrollDistance.Medium,
    ): Stroke {
        val x = width / 2
        val y = height / 2
        val reach = when (distance) {
            PhoneScrollDistance.Small -> SMALL_REACH
            PhoneScrollDistance.Medium -> REACH
            PhoneScrollDistance.Large -> LARGE_REACH
        }
        val dy = (height * reach).toInt()
        val dx = (width * reach).toInt()
        return when (direction) {
            PhoneDirection.Down -> Stroke(x, y + dy, x, y - dy)
            PhoneDirection.Up -> Stroke(x, y - dy, x, y + dy)
            PhoneDirection.Right -> Stroke(x + dx, y, x - dx, y)
            PhoneDirection.Left -> Stroke(x - dx, y, x + dx, y)
        }
    }

    /**
     * A swipe strictly inside [bounds] (for scrolling a WebView, wheel picker, or nested container),
     * keeping clear of the container's edges. [PhoneScrollDistance.Small] uses a controlled short
     * reach so wheel pickers advance 1–2 ticks instead of flinging past the target.
     */
    fun inside(
        bounds: PhoneBounds,
        direction: PhoneDirection,
        distance: PhoneScrollDistance = PhoneScrollDistance.Medium,
    ): Stroke {
        val cx = bounds.centerX
        val cy = bounds.centerY
        val reach = when (distance) {
            PhoneScrollDistance.Small -> SMALL_CONTAINER_REACH
            PhoneScrollDistance.Medium -> CONTAINER_REACH
            PhoneScrollDistance.Large -> LARGE_CONTAINER_REACH
        }
        val minPx = if (distance == PhoneScrollDistance.Small) MIN_SMALL_STROKE_PX else MIN_STROKE_PX
        val dy = (bounds.height * reach).toInt().coerceAtLeast(minPx.coerceAtMost(bounds.height / 2))
        val dx = (bounds.width * reach).toInt().coerceAtLeast(minPx.coerceAtMost(bounds.width / 2))
        return when (direction) {
            PhoneDirection.Down -> Stroke(cx, (cy + dy).coerceAtMost(bounds.bottom - 1), cx, (cy - dy).coerceAtLeast(bounds.top + 1))
            PhoneDirection.Up -> Stroke(cx, (cy - dy).coerceAtLeast(bounds.top + 1), cx, (cy + dy).coerceAtMost(bounds.bottom - 1))
            PhoneDirection.Right -> Stroke((cx + dx).coerceAtMost(bounds.right - 1), cy, (cx - dx).coerceAtLeast(bounds.left + 1), cy)
            PhoneDirection.Left -> Stroke((cx - dx).coerceAtLeast(bounds.left + 1), cy, (cx + dx).coerceAtMost(bounds.right - 1), cy)
        }
    }

    /** Gesture duration matched to [distance]: slow drag (minimal fling) for [Small], brisk flick for [Large]. */
    fun scrollDurationMillis(distance: PhoneScrollDistance): Long = when (distance) {
        PhoneScrollDistance.Small -> 380L
        PhoneScrollDistance.Medium -> 300L
        PhoneScrollDistance.Large -> 160L
    }

    /** Two simultaneous finger strokes centered on ([x], [y]): `scale > 1f` zooms in, `scale < 1f` zooms out. */
    fun pinch(x: Int, y: Int, scale: Float, width: Int, height: Int): Pair<Stroke, Stroke> {
        val span = (minOf(width, height) * PINCH_SPAN).toInt().coerceAtLeast(60)
        val inner = (span * 0.25f).toInt().coerceAtLeast(24)
        val outer = (span * (if (scale >= 1f) scale.coerceIn(1.1f, 3f) else (1f / scale.coerceIn(0.25f, 0.9f))).coerceAtMost(2.5f) * 0.45f)
            .toInt().coerceIn(inner + 30, minOf(width, height) / 2 - 16)
        val zoomIn = scale >= 1f
        val startOffset = if (zoomIn) inner else outer
        val endOffset = if (zoomIn) outer else inner
        val maxX = (width - 1).coerceAtLeast(1)
        val maxY = (height - 1).coerceAtLeast(1)
        val cy = y.coerceIn(1, maxY)
        val first = Stroke((x - startOffset).coerceIn(1, maxX), cy, (x - endOffset).coerceIn(1, maxX), cy)
        val second = Stroke((x + startOffset).coerceIn(1, maxX), cy, (x + endOffset).coerceIn(1, maxX), cy)
        return first to second
    }

    /** Screen pixel along a horizontal slider [bounds] for normalized [fraction] in `0f..1f`. */
    fun sliderPoint(bounds: PhoneBounds, fraction: Float): Pair<Int, Int> {
        val clamped = fraction.coerceIn(0f, 1f)
        val inset = (bounds.width * 0.04f).toInt()
        val x = (bounds.left + inset + (bounds.width - inset * 2).coerceAtLeast(0) * clamped).toInt()
            .coerceIn(bounds.left, (bounds.right - 1).coerceAtLeast(bounds.left))
        return x to bounds.centerY
    }

    /**
     * Whether a finger that scrolls up would pull the page down instead, which reloads it and loses what
     * was filled in: nothing under the finger can go further up. [canGoUp] is each scrolling view there.
     */
    fun pullsPageDown(web: Boolean, canGoUp: List<Boolean>): Boolean = if (canGoUp.isEmpty()) web else canGoUp.none { it }

    /**
     * How long to wait before a tap at ([x], [y]), so that it and the [last] one, [sinceMillis] ago, are two
     * taps. Close together in time and place they are a double tap: a browser zooms and neither is a click.
     */
    fun pauseBeforeTap(last: PhonePoint?, x: Int, y: Int, sinceMillis: Long, slop: Int): Long {
        if (last == null || sinceMillis >= APART_MILLIS) return 0L
        val dx = last.x - x
        val dy = last.y - y
        return if (dx * dx + dy * dy > slop.toFloat() * slop) 0L else APART_MILLIS - sinceMillis
    }

    /** [text] as Android's `input text` takes it in a shell: spaces as `%s`, and quoted for `sh`. */
    fun inputText(text: String): String = "'" + text.replace(" ", "%s").replace("'", "'\\''") + "'"

    /** Android's double-tap time, 300 ms, and a little. */
    const val APART_MILLIS = 340L

    /** How far a swipe reaches each way from the middle: three fifths of the screen in all, about a page. */
    private const val SMALL_REACH = 0.14f
    private const val REACH = 0.3f
    private const val LARGE_REACH = 0.42f
    private const val SMALL_CONTAINER_REACH = 0.15f
    private const val CONTAINER_REACH = 0.32f
    private const val LARGE_CONTAINER_REACH = 0.45f
    private const val PINCH_SPAN = 0.35f
    private const val MIN_SMALL_STROKE_PX = 24
    private const val MIN_STROKE_PX = 40
}
