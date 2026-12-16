package dev.icode.mobile.ui.phone

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import dev.icode.mobile.domain.phone.CursorMotion
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhonePoint
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Hardware-accelerated native View driving [PhoneCursorPainter] via [Choreographer]: advances
 * Bezier trajectories, spring press recovery, and alpha settling with zero per-frame allocations,
 * stopping its frame loop immediately (0% CPU) once settled.
 */
internal class PhoneCursorView(context: Context) : View(context), Choreographer.FrameCallback {
    private val density = context.resources.displayMetrics.density
    private val painter = PhoneCursorPainter(density)
    private val origin = IntArray(2)

    private var positioned = false
    private var curX = 0f; private var curY = 0f; private var velX = 0f
    private var alpha = 0f; private var targetAlpha = 0f; private var pressScale = 1f
    private var dimmed = false
    private var move: CursorMotion.Trajectory? = null
    private var moveStartMs = 0L
    private var onArrived: (() -> Unit)? = null
    private var onFadedOut: (() -> Unit)? = null
    private var looping = false

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isFocusable = false
        isClickable = false
    }

    fun setColors(accent: Int, border: Int, shadow: Int) {
        if (painter.setColors(accent, border, shadow)) invalidate()
    }

    fun setDimmed(dim: Boolean) {
        dimmed = dim
        onFadedOut = null
        if (dim) {
            painter.cancelHold()
            painter.clearBounds()
        }
        if (positioned) {
            targetAlpha = if (dim) DIM_ALPHA else REST_ALPHA
            ensureLoop()
        }
    }

    fun rest() {
        onFadedOut = null
        painter.cancelHold()
        if (positioned) {
            targetAlpha = if (dimmed) DIM_ALPHA else REST_ALPHA
            ensureLoop()
        }
    }

    fun approach(target: PhonePoint, bounds: PhoneBounds?, arrivalCallback: () -> Unit) {
        releaseArrived()
        onFadedOut = null
        painter.cancelHold()
        val now = SystemClock.uptimeMillis()
        val clamped = clampToScreen(target)
        val animate = ValueAnimator.areAnimatorsEnabled() && isAttachedToWindow && visibility == VISIBLE
        if (!positioned) {
            positioned = true
            val entryOffset = ENTRY_OFFSET_DP * density
            curX = (clamped.x + entryOffset).coerceIn(0f, (width - 1).coerceAtLeast(1).toFloat())
            curY = (clamped.y + entryOffset).coerceIn(0f, (height - 1).coerceAtLeast(1).toFloat())
            alpha = if (animate) 0f else ACTIVE_ALPHA
        }
        targetAlpha = if (dimmed) DIM_ALPHA else ACTIVE_ALPHA
        if (bounds != null && !bounds.empty) painter.showBounds(bounds, isType = false, startMs = now, durationMs = APPROACH_BOUNDS_MS)
        val trajectory = CursorMotion.trajectory(PhonePoint(curX, curY), clamped, density)
        if (!animate || trajectory.durationMillis == 0L) {
            curX = clamped.x; curY = clamped.y; velX = 0f; alpha = targetAlpha; move = null
            invalidate()
            arrivalCallback()
            return
        }
        move = trajectory; moveStartMs = now; onArrived = arrivalCallback
        ensureLoop()
    }

    fun tap(at: PhonePoint, bounds: PhoneBounds?, holdMillis: Long) {
        val clamped = clampToScreen(at)
        val activeMove = move
        if (activeMove != null && !activeMove.linear && hypot((activeMove.endX - clamped.x).toDouble(), (activeMove.endY - clamped.y).toDouble()) < 6.0) {
            onArrived = { applyTapEffect(clamped, bounds, holdMillis) }
            ensureLoop()
            return
        }
        placeAt(clamped)
        applyTapEffect(clamped, bounds, holdMillis)
    }

    private fun applyTapEffect(clamped: PhonePoint, bounds: PhoneBounds?, holdMillis: Long) {
        val now = SystemClock.uptimeMillis()
        if (bounds != null && !bounds.empty) {
            painter.showBounds(bounds, isType = false, startMs = now, durationMs = if (holdMillis > 0L) holdMillis + 180L else TAP_BOUNDS_MS)
        }
        if (holdMillis > 0L) {
            pressScale = HOLD_SCALE
            painter.startHold(clamped.x, clamped.y, now, holdMillis)
        } else {
            painter.cancelHold()
            pressScale = TAP_SCALE
            painter.addRipple(clamped.x, clamped.y, now, TAP_RIPPLE_MS)
        }
        ensureLoop()
    }

    fun swipe(from: PhonePoint, to: PhonePoint, durationMillis: Long) {
        painter.cancelHold()
        val now = SystemClock.uptimeMillis()
        val start = placeAt(from); val end = clampToScreen(to)
        pressScale = SWIPE_SCALE
        painter.addRipple(start.x, start.y, now, SWIPE_START_RIPPLE_MS)
        if (!ValueAnimator.areAnimatorsEnabled() || durationMillis <= 0L) {
            curX = end.x; curY = end.y; pressScale = 1f; invalidate(); return
        }
        move = CursorMotion.trajectory(start, end, density, durationOverrideMillis = durationMillis, linear = true)
        moveStartMs = now
        ensureLoop()
    }

    fun type(bounds: PhoneBounds) {
        val center = clampToScreen(PhonePoint(bounds.centerX.toFloat(), bounds.centerY.toFloat()))
        val activeMove = move
        if (activeMove != null && !activeMove.linear && hypot((activeMove.endX - center.x).toDouble(), (activeMove.endY - center.y).toDouble()) < 6.0) {
            onArrived = { applyTypeEffect(center, bounds) }
            ensureLoop()
            return
        }
        placeAt(center)
        applyTypeEffect(center, bounds)
    }

    private fun applyTypeEffect(center: PhonePoint, bounds: PhoneBounds) {
        painter.cancelHold()
        val now = SystemClock.uptimeMillis()
        pressScale = TAP_SCALE
        painter.addRipple(center.x, center.y, now, TYPE_RIPPLE_MS)
        painter.showBounds(bounds, isType = true, startMs = now, durationMs = TYPE_BOUNDS_MS)
        ensureLoop()
    }

    fun fadeOut(onDone: () -> Unit) {
        releaseArrived()
        painter.cancelHold()
        painter.clearBounds()
        move = null
        if (!positioned || !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled() || alpha <= 0.02f) {
            resetState()
            onDone()
            return
        }
        targetAlpha = 0f
        onFadedOut = onDone
        ensureLoop()
    }

    fun cancelApproach() { onArrived = null }

    fun resetState() {
        stopLoop()
        releaseArrived()
        onFadedOut = null
        positioned = false; alpha = 0f; targetAlpha = 0f; pressScale = 1f; velX = 0f; move = null
        painter.clearAll()
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        releaseArrived()
        onFadedOut?.also { onFadedOut = null }.let { it?.invoke() }
        super.onDetachedFromWindow()
    }

    override fun doFrame(frameTimeNanos: Long) {
        looping = false
        val now = SystemClock.uptimeMillis()
        var busy = advanceMotion(now)
        if (!painter.holdActive && abs(pressScale - 1f) > 0.005f) {
            pressScale += (1f - pressScale) * 0.24f
            busy = true
        } else if (!painter.holdActive) {
            pressScale = 1f
        }
        if (abs(alpha - targetAlpha) > 0.006f) {
            alpha += (targetAlpha - alpha) * 0.22f
            busy = true
        } else {
            alpha = targetAlpha
            if (alpha <= 0.01f && onFadedOut != null) {
                val done = onFadedOut
                resetState()
                done?.invoke()
                invalidate()
                return
            }
        }
        if (painter.advanceEffects(now)) busy = true
        invalidate()
        if (busy && isAttachedToWindow) {
            looping = true
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!positioned && !painter.boundsActive) return
        val now = SystemClock.uptimeMillis()
        getLocationOnScreen(origin)
        canvas.save()
        canvas.translate(-origin[0].toFloat(), -origin[1].toFloat())
        painter.drawEffects(canvas, now, alpha)
        if (positioned) painter.drawPointer(canvas, curX, curY, pressScale, velX, alpha)
        canvas.restore()
    }

    private fun placeAt(point: PhonePoint): PhonePoint {
        onFadedOut = null
        val clamped = clampToScreen(point)
        curX = clamped.x; curY = clamped.y; positioned = true
        targetAlpha = if (dimmed) DIM_ALPHA else ACTIVE_ALPHA
        return clamped
    }

    private fun advanceMotion(now: Long): Boolean {
        val activeMove = move
        if (activeMove != null) {
            val raw = if (activeMove.durationMillis <= 0L) 1f else ((now - moveStartMs).toFloat() / activeMove.durationMillis).coerceIn(0f, 1f)
            val next = activeMove.pointAt(raw)
            val dx = next.x - curX
            val dy = next.y - curY
            velX = dx
            curX = next.x
            curY = next.y
            if (activeMove.linear || hypot(dx.toDouble(), dy.toDouble()) > TRAIL_MIN_STEP_DP * density) painter.pushTrail(curX, curY, now)
            if (raw >= 1f) {
                move = null
                velX = 0f
                releaseArrived()
                return false
            }
            return true
        }
        if (abs(velX) > 0.1f) {
            velX *= 0.78f
            return true
        }
        velX = 0f
        return false
    }

    private fun clampToScreen(point: PhonePoint): PhonePoint = CursorMotion.clamp(
        point,
        width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels,
        height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels,
    )

    private fun ensureLoop() {
        if (!isAttachedToWindow) return invalidate()
        if (!looping) { looping = true; Choreographer.getInstance().postFrameCallback(this) }
    }

    private fun stopLoop() {
        if (looping) { looping = false; Choreographer.getInstance().removeFrameCallback(this) }
    }

    private fun releaseArrived() { onArrived?.also { onArrived = null }?.invoke() }

    private companion object {
        const val TRAIL_MIN_STEP_DP = 3f
        const val ENTRY_OFFSET_DP = 26f
        const val ACTIVE_ALPHA = 1f
        const val REST_ALPHA = 0.68f
        const val DIM_ALPHA = 0.28f
        const val TAP_SCALE = 0.82f
        const val HOLD_SCALE = 0.84f
        const val SWIPE_SCALE = 0.88f
        const val APPROACH_BOUNDS_MS = 460L
        const val TAP_BOUNDS_MS = 480L
        const val TYPE_BOUNDS_MS = 780L
        const val TAP_RIPPLE_MS = 420L
        const val TYPE_RIPPLE_MS = 360L
        const val SWIPE_START_RIPPLE_MS = 280L
    }
}
