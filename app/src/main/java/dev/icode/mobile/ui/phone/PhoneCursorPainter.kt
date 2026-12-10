package dev.icode.mobile.ui.phone

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.ColorUtils
import dev.icode.mobile.domain.phone.CursorMotion
import dev.icode.mobile.domain.phone.PhoneBounds

/**
 * Zero-allocation native Canvas painter for the real-time assistant cursor (Option B: Solid Accent
 * Pointer with crisp light halo & soft dark drop shadow), touch ripples, radial long-press ring,
 * swipe ribbon, and subtle element bounds highlight.
 */
internal class PhoneCursorPainter(private val density: Float) {
    private val pointerPath = buildPointerPath(density)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = BORDER_DP * density
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = SHADOW_DP * density
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val fxStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fxFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private var accentColor = 0
    private var borderColor = 0
    private var shadowColor = 0

    // Fixed-size trail ring buffer (zero per-frame allocations)
    private val trailX = FloatArray(TRAIL_CAPACITY)
    private val trailY = FloatArray(TRAIL_CAPACITY)
    private val trailMs = LongArray(TRAIL_CAPACITY)
    private var trailHead = 0
    private var trailCount = 0

    // Fixed-size tap ripple pool (zero per-frame allocations)
    private val rippleX = FloatArray(RIPPLE_SLOTS)
    private val rippleY = FloatArray(RIPPLE_SLOTS)
    private val rippleStart = LongArray(RIPPLE_SLOTS)
    private val rippleDur = LongArray(RIPPLE_SLOTS)

    // Active radial long-press ring
    var holdActive = false
        private set
    private var holdX = 0f
    private var holdY = 0f
    private var holdStartMs = 0L
    private var holdDurMs = 0L
    private val holdRect = RectF()

    // Active subtle element bounds highlight
    var boundsActive = false
        private set
    private var boundsStartMs = 0L
    private var boundsDurMs = 0L
    private var boundsIsType = false
    private val boundsRect = RectF()

    fun setColors(accent: Int, border: Int, shadow: Int): Boolean {
        if (accentColor == accent && borderColor == border && shadowColor == shadow) return false
        accentColor = accent
        borderColor = border
        shadowColor = shadow
        fillPaint.color = accent
        borderPaint.color = border
        shadowPaint.color = ColorUtils.setAlphaComponent(shadow, SHADOW_ALPHA)
        return true
    }

    fun startHold(x: Float, y: Float, startMs: Long, durationMs: Long) {
        holdActive = true
        holdX = x
        holdY = y
        holdStartMs = startMs
        holdDurMs = durationMs
    }

    fun cancelHold() {
        holdActive = false
    }

    fun showBounds(bounds: PhoneBounds, isType: Boolean, startMs: Long, durationMs: Long) {
        boundsRect.set(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat())
        boundsStartMs = startMs
        boundsDurMs = durationMs
        boundsIsType = isType
        boundsActive = true
    }

    fun clearBounds() {
        boundsActive = false
    }

    fun addRipple(x: Float, y: Float, nowMs: Long, durationMs: Long) {
        var slot = 0
        for (i in 0 until RIPPLE_SLOTS) {
            if (rippleDur[i] <= 0L || nowMs - rippleStart[i] >= rippleDur[i]) {
                slot = i
                break
            }
            if (rippleStart[i] < rippleStart[slot]) slot = i
        }
        rippleX[slot] = x
        rippleY[slot] = y
        rippleStart[slot] = nowMs
        rippleDur[slot] = durationMs
    }

    fun pushTrail(x: Float, y: Float, nowMs: Long) {
        trailX[trailHead] = x
        trailY[trailHead] = y
        trailMs[trailHead] = nowMs
        trailHead = (trailHead + 1) % TRAIL_CAPACITY
        if (trailCount < TRAIL_CAPACITY) trailCount++
    }

    fun clearAll() {
        holdActive = false
        boundsActive = false
        trailCount = 0
        trailHead = 0
        rippleDur.fill(0L)
    }

    /** Advances timers and returns true while any effect still needs another frame. */
    fun advanceEffects(nowMs: Long): Boolean {
        var busy = false
        if (holdActive) {
            if (nowMs - holdStartMs >= holdDurMs) {
                holdActive = false
                addRipple(holdX, holdY, nowMs, HOLD_COMPLETE_RIPPLE_MS)
            }
            busy = true
        }
        if (boundsActive) {
            if (nowMs - boundsStartMs >= boundsDurMs) boundsActive = false else busy = true
        }
        if (trailCount > 0) {
            val newest = (trailHead - 1 + TRAIL_CAPACITY) % TRAIL_CAPACITY
            if (nowMs - trailMs[newest] >= TRAIL_LIFE_MS) trailCount = 0 else busy = true
        }
        for (i in 0 until RIPPLE_SLOTS) {
            if (rippleDur[i] > 0L && nowMs - rippleStart[i] < rippleDur[i]) {
                busy = true
                break
            }
        }
        return busy
    }

    fun drawEffects(canvas: Canvas, nowMs: Long, cursorAlpha: Float) {
        drawBounds(canvas, nowMs, cursorAlpha)
        drawTrail(canvas, nowMs, cursorAlpha)
        drawRipples(canvas, nowMs)
        drawHold(canvas, nowMs)
    }

    fun drawPointer(canvas: Canvas, x: Float, y: Float, scale: Float, velX: Float, alpha: Float) {
        if (alpha <= 0.01f) return
        val clampedAlpha = alpha.coerceIn(0f, 1f)
        val alphaInt = (clampedAlpha * 255f).toInt()
        val tiltDeg = (velX / density * TILT_FACTOR).coerceIn(-MAX_TILT_DEG, MAX_TILT_DEG)
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(tiltDeg)
        canvas.scale(scale, scale)

        shadowPaint.alpha = (SHADOW_ALPHA * clampedAlpha).toInt()
        canvas.save()
        canvas.translate(0f, SHADOW_OFFSET_DP * density)
        canvas.drawPath(pointerPath, shadowPaint)
        canvas.restore()

        borderPaint.alpha = alphaInt
        canvas.drawPath(pointerPath, borderPaint)
        fillPaint.alpha = alphaInt
        canvas.drawPath(pointerPath, fillPaint)
        canvas.restore()
    }

    private fun drawBounds(canvas: Canvas, nowMs: Long, cursorAlpha: Float) {
        if (!boundsActive) return
        val progress = ((nowMs - boundsStartMs).toFloat() / boundsDurMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
        val envelope = when {
            progress < 0.15f -> progress / 0.15f
            progress > 0.55f -> 1f - (progress - 0.55f) / 0.45f
            else -> 1f
        }.coerceIn(0f, 1f) * cursorAlpha.coerceAtLeast(0.4f)
        val radius = BOUNDS_RADIUS_DP * density
        fxFill.color = ColorUtils.setAlphaComponent(accentColor, ((if (boundsIsType) 32 else 22) * envelope).toInt())
        canvas.drawRoundRect(boundsRect, radius, radius, fxFill)
        fxStroke.color = ColorUtils.setAlphaComponent(accentColor, ((if (boundsIsType) 190 else 125) * envelope).toInt())
        fxStroke.strokeWidth = BOUNDS_STROKE_DP * density
        canvas.drawRoundRect(boundsRect, radius, radius, fxStroke)
    }

    private fun drawTrail(canvas: Canvas, nowMs: Long, cursorAlpha: Float) {
        if (trailCount < 2) return
        var prevX = 0f
        var prevY = 0f
        var hasPrev = false
        val startIdx = (trailHead - trailCount + TRAIL_CAPACITY) % TRAIL_CAPACITY
        val alphaScale = cursorAlpha.coerceIn(0f, 1f)
        for (i in 0 until trailCount) {
            val idx = (startIdx + i) % TRAIL_CAPACITY
            val age = (nowMs - trailMs[idx]).toFloat() / TRAIL_LIFE_MS
            if (age >= 1f) continue
            val x = trailX[idx]
            val y = trailY[idx]
            if (hasPrev) {
                val frac = (i + 1).toFloat() / trailCount
                val segAlpha = ((1f - age) * frac * 0.62f * alphaScale * 255f).toInt().coerceIn(0, 255)
                fxStroke.color = ColorUtils.setAlphaComponent(accentColor, segAlpha)
                fxStroke.strokeWidth = (2f + frac * 6.5f) * density
                canvas.drawLine(prevX, prevY, x, y, fxStroke)
            }
            prevX = x
            prevY = y
            hasPrev = true
        }
    }

    private fun drawRipples(canvas: Canvas, nowMs: Long) {
        for (i in 0 until RIPPLE_SLOTS) {
            val dur = rippleDur[i]
            if (dur <= 0L) continue
            val progress = (nowMs - rippleStart[i]).toFloat() / dur
            if (progress >= 1f) {
                rippleDur[i] = 0L
                continue
            }
            val eased = CursorMotion.easeOutCubic(progress)
            val radius = (6f + eased * 25f) * density
            val ringAlpha = ((1f - progress) * 0.85f * 255f).toInt().coerceIn(0, 255)
            fxStroke.color = ColorUtils.setAlphaComponent(accentColor, ringAlpha)
            fxStroke.strokeWidth = (2.4f * (1f - eased * 0.55f)) * density
            canvas.drawCircle(rippleX[i], rippleY[i], radius, fxStroke)
            val innerAlpha = ((1f - progress) * 0.32f * 255f).toInt().coerceIn(0, 255)
            fxFill.color = ColorUtils.setAlphaComponent(accentColor, innerAlpha)
            canvas.drawCircle(rippleX[i], rippleY[i], (4f + eased * 11f) * density, fxFill)
        }
    }

    private fun drawHold(canvas: Canvas, nowMs: Long) {
        if (!holdActive) return
        val progress = ((nowMs - holdStartMs).toFloat() / holdDurMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
        val r = HOLD_RADIUS_DP * density
        holdRect.set(holdX - r, holdY - r, holdX + r, holdY + r)
        fxStroke.strokeWidth = HOLD_STROKE_DP * density
        fxStroke.color = ColorUtils.setAlphaComponent(accentColor, 58)
        canvas.drawCircle(holdX, holdY, r, fxStroke)
        fxStroke.color = ColorUtils.setAlphaComponent(accentColor, 240)
        canvas.drawArc(holdRect, -90f, progress * 360f, false, fxStroke)
        fxFill.color = ColorUtils.setAlphaComponent(accentColor, 88)
        canvas.drawCircle(holdX, holdY, (5f + progress * 3f) * density, fxFill)
    }

    private companion object {
        const val TRAIL_CAPACITY = 28
        const val TRAIL_LIFE_MS = 320L
        const val RIPPLE_SLOTS = 4
        const val BORDER_DP = 2.6f
        const val SHADOW_DP = 4.6f
        const val SHADOW_OFFSET_DP = 1.6f
        const val SHADOW_ALPHA = 76
        const val BOUNDS_RADIUS_DP = 14f
        const val BOUNDS_STROKE_DP = 1.5f
        const val HOLD_RADIUS_DP = 18f
        const val HOLD_STROKE_DP = 3.2f
        const val TILT_FACTOR = 0.45f
        const val MAX_TILT_DEG = 8f
        const val HOLD_COMPLETE_RIPPLE_MS = 380L

        fun buildPointerPath(d: Float): Path = Path().apply {
            moveTo(0f, 0f)
            lineTo(1.2f * d, 22.5f * d)
            quadTo(1.4f * d, 24.4f * d, 3.1f * d, 23.4f * d)
            lineTo(8.1f * d, 18.7f * d)
            quadTo(8.9f * d, 18.0f * d, 10.0f * d, 18.0f * d)
            lineTo(16.6f * d, 17.8f * d)
            quadTo(18.5f * d, 17.7f * d, 17.3f * d, 16.2f * d)
            close()
        }
    }
}
