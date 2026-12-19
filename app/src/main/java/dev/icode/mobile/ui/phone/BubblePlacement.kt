package dev.icode.mobile.ui.phone

import android.animation.ValueAnimator
import android.content.SharedPreferences
import android.graphics.Insets
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import dev.icode.mobile.designsystem.IcodeResting
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.domain.phone.PhoneBounds
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The edges the bubble docks on. Not the top: the status bar is there, and the target that puts it away. */
internal enum class BubbleEdge { Bottom, Left, Right }

/**
 * Overlay window placement for the bubble, panel, asking card, and top-anchored Done banner.
 */
internal class BubblePlacement(
    private val windows: OverlayWindows,
    private val view: View,
    private val panel: View,
    private val density: Float,
    private val saved: SharedPreferences,
) {
    private val size = (IcodeSizes.Bubble.value * density).toInt()
    private val side = (SIDE_MARGIN_DP * density).toInt()
    private val lift = (BOTTOM_MARGIN_DP * density).toInt()

    /** The edge it docks on, as it was last let go. */
    var edge by mutableStateOf(BubbleEdge.entries.firstOrNull { it.name == saved.getString(KEY_EDGE, null) } ?: BubbleEdge.Bottom)
        private set

    /** Where along [edge] it sits, as a share of the screen: its middle across at the bottom, down on a side. */
    private var along = saved.getFloat(KEY_ALONG, 0.5f)

    /** Half sunk behind its edge, and faded. */
    var tucked by mutableStateOf(false)
        private set

    /** Where the finger holds the window while it drags it, from the window's top left; null when none does. */
    private var grip: Pair<Float, Float>? = null
    var dragging by mutableStateOf(false)
        private set

    /** Nothing goes on, and the panel is closed: it tucks after a while. */
    private var resting = false
    private var touchPassthrough = false
    private var lastSurface = PanelSurface.Closed
    private var tucking: Job? = null
    private var gliding: ValueAnimator? = null

    val params = overlay(FLAGS).apply { title = "iCode bubble" }

    /**
     * The panel's window: full-width bottom sheet fitted between the status bar, navigation bar,
     * and software keyboard (IME), wrapping cleanly around whichever inline view is shown.
     */
    val panelParams = overlay(PANEL_FLAGS or CLOSED).apply {
        width = WindowManager.LayoutParams.MATCH_PARENT
        height = WindowManager.LayoutParams.WRAP_CONTENT
        fitInsetsTypes = WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars() or WindowInsets.Type.ime()
        fitInsetsSides = WindowInsets.Side.TOP or WindowInsets.Side.BOTTOM
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        title = "iCode panel"
    }

    /** The target dragging shows, under the status bar: the bubble let go on it is put away. */
    val targetParams = overlay(CLOSED or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        title = "iCode bubble target"
    }

    init {
        apply(animate = false)
    }

    /** Updates both the bubble and panel overlay windows for [surface]. */
    fun panel(surface: PanelSurface, askingAtTop: Boolean = false) {
        lastSurface = surface
        params.flags = if (surface == PanelSurface.Open || touchPassthrough) FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else FLAGS
        val atTop = surface == PanelSurface.Done || (surface == PanelSurface.Asking && askingAtTop)
        panelParams.gravity = (if (atTop) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL
        panelParams.width = if (surface == PanelSurface.Open || surface == PanelSurface.Asking || surface == PanelSurface.LiveVoice) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT
        panelParams.height = WindowManager.LayoutParams.WRAP_CONTENT
        panelParams.fitInsetsTypes = if (surface == PanelSurface.Done) WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
        else WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.navigationBars() or WindowInsets.Type.ime()
        panelParams.flags = PANEL_FLAGS or when (surface) {
            PanelSurface.Open -> WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            PanelSurface.Asking -> 0
            PanelSurface.Done, PanelSurface.LiveVoice -> WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            PanelSurface.Working, PanelSurface.Closed -> CLOSED
        }
        update(view, params)
        update(panel, panelParams)
    }

    /** True when [hit] is unknown or overlaps the bubble window's live screen frame (padded for touch slop). */
    fun intersectsBubble(hit: PhoneBounds?): Boolean {
        if (hit == null || hit.empty || !view.isAttachedToWindow) return true
        val loc = IntArray(2).also(view::getLocationOnScreen)
        val (w, h) = measured()
        val pad = (24f * density).roundToInt()
        return !PhoneBounds(loc[0] - pad, loc[1] - pad, loc[0] + w + pad, loc[1] + h + pad).intersect(hit).empty
    }

    /** Temporarily lets injected gestures pass straight through the floating bubble window. */
    fun setTouchPassthrough(enabled: Boolean) {
        if (touchPassthrough == enabled) return
        touchPassthrough = enabled
        params.flags = if (lastSurface == PanelSurface.Open || touchPassthrough) FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else FLAGS
        update(view, params)
    }

    /** Idle a while, it sinks half behind its edge, as Gemini's overlay recedes; anything new brings it out. */
    fun rest(idle: Boolean, scope: CoroutineScope) {
        if (idle == resting) return
        resting = idle
        tucking?.cancel()
        if (!idle) return tuck(false)
        tucking = scope.launch {
            delay(IcodeResting.AFTER_MILLIS)
            tuck(true)
        }
    }

    private fun tuck(tuck: Boolean) {
        if (tucked == tuck || dragging) return
        tucked = tuck
        apply()
    }

    /** The finger at ([x], [y]) on the screen: the window goes where it goes, held where it was taken. */
    fun dragTo(x: Float, y: Float) {
        if (grip == null) {
            gliding?.cancel()
            tucking?.cancel()
            resting = false
            tucked = false
            val (left, top) = topLeft()
            grip = (x - left) to (y - top)
            dragging = true
            params.gravity = Gravity.TOP or Gravity.LEFT
            targetParams.y = insets().top + (TARGET_MARGIN_DP * density).toInt()
        }
        val (heldX, heldY) = grip ?: return
        params.x = (x - heldX).roundToInt()
        params.y = (y - heldY).roundToInt().coerceIn(0, screen().second - size)
        update(view, params)
    }

    /** While dragged: whether the bubble is over the target's circle, a bubble's size at its top. */
    fun overTarget(): Boolean {
        val (width, _) = screen()
        return hypot(params.x + size / 2f - width / 2f, params.y + size / 2f - targetParams.y - size / 2f) < size * TARGET_REACH
    }

    /** Let go: glides to the nearest edge and saves it, or puts the bubble away over the top target. */
    fun drop(away: Boolean) {
        if (grip == null) return
        grip = null
        dragging = false
        resting = false
        if (!away) {
            val (width, height) = screen()
            val (w, h) = measured()
            edge = listOf(
                BubbleEdge.Bottom to height - params.y - h,
                BubbleEdge.Left to params.x,
                BubbleEdge.Right to width - params.x - w,
            ).minBy { it.second }.first
            along = if (edge == BubbleEdge.Bottom) (params.x + w / 2f) / width else (params.y + h / 2f) / height
            saved.edit { putString(KEY_EDGE, edge.name).putFloat(KEY_ALONG, along) }
        }
        apply(animate = !away)
    }

    /**
     * Docked on [edge], [along] it, clear of system bars; tucked half behind the edge when idle.
     */
    private fun apply(animate: Boolean = true) {
        val (width, height) = screen()
        val insets = insets()
        val sunk = -size / 2
        val low = lift + insets.bottom
        val from = topLeft()
        if (edge == BubbleEdge.Bottom) {
            params.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            params.x = (centre(width) - width / 2f).toInt()
            params.y = if (tucked) sunk else low
        } else {
            params.gravity = Gravity.BOTTOM or if (edge == BubbleEdge.Left) Gravity.LEFT else Gravity.RIGHT
            params.x = if (tucked) sunk else side + if (edge == BubbleEdge.Left) insets.left else insets.right
            val highest = (height - insets.top - side - size).coerceAtLeast(low)
            params.y = (height - along * height - size / 2f).toInt().coerceIn(low, highest)
        }
        gliding?.cancel()
        if (!animate || !view.isAttachedToWindow || view.width == 0 || !ValueAnimator.areAnimatorsEnabled()) return update(view, params)
        val to = topLeft()
        place(from.first, from.second)
        gliding = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = GLIDE_MILLIS
            interpolator = DecelerateInterpolator()
            addUpdateListener { glide ->
                val t = glide.animatedValue as Float
                place(from.first + (to.first - from.first) * t, from.second + (to.second - from.second) * t)
                update(view, params)
            }
            start()
        }
    }

    /** The middle the bubble on the bottom edge sits on: the whole of it on screen. */
    private fun centre(width: Int): Float {
        val half = size / 2f
        val lowest = side + half
        val highest = width - side - half
        return if (edge == BubbleEdge.Bottom && highest > lowest) (along * width).coerceIn(lowest, highest) else width / 2f
    }

    /** The window's top left on the screen, from its params in the gravity they hold, at its size as laid out. */
    private fun topLeft(): Pair<Float, Float> {
        val (width, height) = screen()
        val (w, h) = measured()
        val top = if (params.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM) height - params.y - h else params.y
        val left = when (params.gravity and Gravity.HORIZONTAL_GRAVITY_MASK) {
            Gravity.RIGHT -> width - params.x - w
            Gravity.CENTER_HORIZONTAL -> width / 2 + params.x - w / 2
            else -> params.x
        }
        return left.toFloat() to top.toFloat()
    }

    /** The params that put the window's top left at ([left], [top]), in the gravity they hold. */
    private fun place(left: Float, top: Float) {
        val (width, height) = screen()
        val (w, h) = measured()
        params.y = (if (params.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM) height - top - h else top).roundToInt()
        params.x = when (params.gravity and Gravity.HORIZONTAL_GRAVITY_MASK) {
            Gravity.RIGHT -> width - left - w
            Gravity.CENTER_HORIZONTAL -> left + w / 2f - width / 2f
            else -> left
        }.roundToInt()
    }

    fun screen(): Pair<Int, Int> = windows.manager.currentWindowMetrics.bounds.let { it.width() to it.height() }

    /** The window's size as laid out, or the bubble's before it is. */
    private fun measured(): Pair<Int, Int> = (view.width.takeIf { it > 0 } ?: size) to (view.height.takeIf { it > 0 } ?: size)

    /** How far the system bars and the cutout reach on each side. */
    private fun insets(): Insets = windows.manager.currentWindowMetrics.windowInsets
        .getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())

    private fun update(window: View, params: WindowManager.LayoutParams) = windows.update(window, params)

    private companion object {
        const val SIDE_MARGIN_DP = 12f
        const val BOTTOM_MARGIN_DP = 10f
        const val TARGET_MARGIN_DP = 48f
        const val TARGET_REACH = 1.5f
        const val GLIDE_MILLIS = 220L
        const val FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        const val PANEL_FLAGS = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        const val CLOSED = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        const val KEY_EDGE = "edge"
        const val KEY_ALONG = "along"

        fun overlay(flags: Int) = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
    }
}
