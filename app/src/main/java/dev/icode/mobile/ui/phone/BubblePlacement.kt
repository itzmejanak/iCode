package dev.icode.mobile.ui.phone

import android.animation.ValueAnimator
import android.content.SharedPreferences
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.PathInterpolator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import dev.icode.mobile.designsystem.IcodeResting
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.ui.LIVE_FOOT
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Overlay window placement for the bubble and its words, the panel, the question over it, and top-anchored Done banner. Where the
 * bubble stands is [BubbleSpot]'s sums, done again for every screen it finds itself on.
 */
internal class BubblePlacement(
    private val windows: OverlayWindows,
    private val view: View,
    private val panel: View,
    private val saved: SharedPreferences,
) {
    var spot by mutableStateOf(BubbleSpot(BubbleEdge.entries.firstOrNull { it.name == saved.getString(KEY_EDGE, null) } ?: BubbleEdge.Bottom, saved.getFloat(KEY_ALONG, 0.5f)))
        private set
    private var ground by mutableStateOf(ground())
    private val size get() = ground.px(IcodeSizes.Bubble.value)
    var tucked by mutableStateOf(false)
        private set

    /** What it shows at its edge: half behind a side, or looking over the bottom; null where it does not sink. */
    val resting: PearState?
        get() = if (!tucked || !spot.sinks(ground)) null else if (spot.edge == BubbleEdge.Bottom) PearState.Low else PearState.Tucked

    /** It has come to the middle, where live voice's pear takes its place. */
    var come by mutableStateOf(false)
        private set

    /** How far the bubble leans with the finger that drags it, in degrees. */
    var lean by mutableFloatStateOf(0f)
        private set
    var landings by mutableIntStateOf(0)
        private set
    private var grip: Pair<Float, Float>? = null
    private var draggedTo = 0f
    var dragging by mutableStateOf(false)
        private set

    /** It has said hello since it was last turned on. */
    var greeted: Boolean
        get() = saved.getBoolean(KEY_GREETED, false)
        set(value) { if (value != greeted) saved.edit { putBoolean(KEY_GREETED, value) } }
    private var idle = false
    private var room: PearRoom? = null
    private var touchPassthrough = false
    private var lastSurface = PanelSurface.Closed
    private val live get() = lastSurface == PanelSurface.LiveVoice
    private var tucking: Job? = null
    private var gliding: ValueAnimator? = null

    val params = windows.params(FLAGS).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        title = "iCode bubble"
    }

    /** The words' window: a strip as wide as the screen, level with the bubble or over it, that takes no touch. */
    val wordsParams = windows.params(CLOSED or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        width = WindowManager.LayoutParams.MATCH_PARENT
        title = "iCode bubble words"
    }

    /**
     * The panel's window: full-width bottom sheet fitted between the status bar, navigation bar,
     * and software keyboard (IME), wrapping cleanly around whichever inline view is shown.
     */
    val panelParams = windows.params(PANEL_FLAGS or CLOSED).apply {
        width = WindowManager.LayoutParams.MATCH_PARENT
        height = WindowManager.LayoutParams.WRAP_CONTENT
        fitInsetsTypes = WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars() or WindowInsets.Type.ime()
        fitInsetsSides = WindowInsets.Side.TOP or WindowInsets.Side.BOTTOM
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        title = "iCode panel"
    }

    /** The target dragging shows, under the status bar: the bubble let go on it is put away. */
    val targetParams = windows.params(CLOSED or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        title = "iCode bubble target"
    }

    /** What of iCode's page it stands clear of, null over other apps. A sheet over the page has the screen: the idle bubble rests at once, and takes no touch. */
    fun within(room: PearRoom?) {
        if (room == this.room) return
        this.room = room
        if (grip != null) return
        if (room?.sheet == true && idle) {
            tucking?.cancel()
            tucked = true
        }
        params.flags = flags()
        apply()
    }

    private fun flags(): Int =
        if (lastSurface == PanelSurface.Open || live || touchPassthrough || room?.sheet == true) FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else FLAGS

    /** The bubble where it belongs on the screen as it is now: before it shows, and when the phone was turned or its display changed. */
    fun settle() {
        if (grip == null) apply(animate = false)
    }

    /** The left of the bubble's words, by their width. */
    fun wordsLeft(width: Int): Int = spot.wordsLeft(ground, size, width)

    /** Updates both the bubble and panel overlay windows for [surface]; live voice stands on iCode's bars, or on the keyboard with them, as the bubble does. */
    fun panel(surface: PanelSurface, aside: Boolean = false) {
        val was = live
        lastSurface = surface
        params.flags = flags()
        if (live != was && grip == null) apply()
        // What the user does themselves needs the foot of the screen, and the keyboard.
        val asks = surface == PanelSurface.Asking
        val atTop = surface == PanelSurface.Done || (asks && aside)
        panelParams.gravity = (if (atTop) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL
        panelParams.width = if (surface == PanelSurface.Open) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT
        // Closed, what was there still fades, where it is.
        if (surface != PanelSurface.Closed) panelParams.y = if (live) ground().bottom - screen().bottom else if (asks && !aside && spot.edge == BubbleEdge.Bottom) size else 0
        panelParams.fitInsetsTypes = if (surface == PanelSurface.Done) WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
        else WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.navigationBars() or (if (live && room != null) 0 else WindowInsets.Type.ime())
        panelParams.flags = panelFlags()
        windows.update(view, params)
        windows.update(panel, panelParams)
    }

    private fun panelFlags(): Int = PANEL_FLAGS or when (lastSurface) {
        PanelSurface.Open -> WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        PanelSurface.LiveVoice -> if (touchPassthrough) CLOSED else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        PanelSurface.Asking, PanelSurface.Done -> WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        PanelSurface.Working, PanelSurface.Closed -> CLOSED
    }

    /** Clears focusable/touchable flags before detaching or re-attaching so stale flags never leak. */
    fun resetPanelFlags() {
        lastSurface = PanelSurface.Closed
        panelParams.flags = PANEL_FLAGS or CLOSED
    }

    /** True when [hit] is unknown, or the pear stands over it, alone or as live voice (padded for touch slop). */
    fun covers(hit: PhoneBounds?): Boolean {
        val over = if (live) panel else view
        if (hit == null || hit.empty || !over.isAttachedToWindow) return true
        val (left, top) = IntArray(2).also(over::getLocationOnScreen)
        val pad = ground.px(TOUCH_PAD_DP)
        return !PhoneBounds(left - pad, top - pad, left + over.width + pad, top + over.height + pad).intersect(hit).empty
    }

    /** Temporarily lets injected gestures pass straight through the pear's window, and live voice's. */
    fun setTouchPassthrough(enabled: Boolean) {
        if (touchPassthrough == enabled) return
        touchPassthrough = enabled
        params.flags = flags()
        windows.update(view, params)
        if (live) windows.update(panel, panelParams.apply { flags = panelFlags() })
    }

    /** Idle a while, it sinks half behind its edge, as Gemini's overlay recedes; anything new brings it out. */
    fun rest(idle: Boolean, scope: CoroutineScope) {
        if (idle == this.idle) return
        this.idle = idle
        tucking?.cancel()
        if (!idle) return tuck(false)
        tucking = scope.launch {
            if (room?.sheet != true) delay(IcodeResting.AFTER_MILLIS)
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
        val (heldX, heldY) = grip ?: run {
            gliding?.cancel()
            tucking?.cancel()
            idle = false
            tucked = false
            ground = ground()
            dragging = true
            draggedTo = x
            targetParams.y = ground.top + ground.px(TARGET_MARGIN_DP)
            (x - params.x to y - params.y).also { grip = it }
        }
        lean = ((x - draggedTo) * LEAN_PER_DP / ground.density).coerceIn(-MAX_LEAN, MAX_LEAN)
        draggedTo = x
        params.x = (x - heldX).roundToInt()
        params.y = (y - heldY).roundToInt().coerceIn(0, ground.height - size)
        windows.update(view, params)
    }

    /** While dragged: whether the bubble is over the target's circle. */
    fun overTarget(): Boolean {
        val target = ground.px(IcodeSizes.BubbleTarget.value)
        return hypot(params.x + size / 2f - ground.width / 2f, params.y + size / 2f - targetParams.y - target / 2f) < target * TARGET_REACH
    }

    /** Let go: glides to the nearest edge and saves it, or puts the bubble away over the top target. */
    fun drop(away: Boolean) {
        if (grip == null) return
        grip = null
        dragging = false
        lean = 0f
        idle = false
        if (!away) {
            spot = BubbleSpot.nearest(params.x, params.y, size, ground)
            landings++
            saved.edit { putString(KEY_EDGE, spot.edge.name).putFloat(KEY_ALONG, spot.along) }
        }
        apply(animate = !away)
    }

    /** To its [spot] on the screen as it is now, or to the middle for live voice. */
    private fun apply(animate: Boolean = true) {
        ground = ground()
        val (left, top) = if (live) BubbleSpot.middle(ground, size, ground.px((LIVE_FOOT + IcodeSizes.PearLive / 2).value)) else spot.corner(ground, size, resting = tucked)
        params.width = size
        params.height = size
        wordsParams.height = size * 2
        wordsParams.y = spot.wordsTop(ground, size, wordsParams.height)
        gliding?.cancel()
        if (!animate || !view.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled() || params.x == left && params.y == top) {
            params.x = left
            params.y = top
            come = live
            return windows.update(view, params)
        }
        come = false
        val (fromX, fromY) = params.x to params.y
        gliding = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = GLIDE_MILLIS
            interpolator = GLIDE
            addUpdateListener { glide ->
                val t = glide.animatedValue as Float
                params.x = (fromX + (left - fromX) * t).roundToInt()
                params.y = (fromY + (top - fromY) * t).roundToInt()
                windows.update(view, params)
                if (glide.animatedFraction == 1f) come = live
            }
            start()
        }
    }

    /** What the bubble stands on: the [screen], and what of iCode's page is on it. */
    private fun ground() = screen().within(room)

    /** The screen as it is now: turned, resized, or with other bars than a moment ago. */
    private fun screen(): BubbleGround {
        val metrics = windows.manager.currentWindowMetrics
        val bars = metrics.windowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val buttons = metrics.windowInsets.getInsets(WindowInsets.Type.tappableElement()).bottom
        return BubbleGround(metrics.bounds.width(), metrics.bounds.height(), bars.left, bars.top, bars.right, bars.bottom, buttons, view.resources.displayMetrics.density)
    }

    private companion object {
        const val TARGET_MARGIN_DP = 48f
        const val TARGET_REACH = 1.5f
        const val TOUCH_PAD_DP = 24f
        const val LEAN_PER_DP = 2f
        const val MAX_LEAN = 16f
        const val GLIDE_MILLIS = 420L
        /** A little past its place, and back. */
        val GLIDE = PathInterpolator(0.22f, 1.18f, 0.36f, 1f)
        const val FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        const val PANEL_FLAGS = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        const val CLOSED = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        const val KEY_EDGE = "edge"
        const val KEY_ALONG = "along"
        const val KEY_GREETED = "greeted"
    }
}
