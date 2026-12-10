package dev.icode.mobile.domain.phone

import kotlin.math.hypot
import kotlin.math.min

/**
 * Pure kinematics and screen-space geometry for the real-time assistant cursor
 * (docs/voice-and-phone-control.md). Platform-free so every trajectory, clamp, and
 * duration rule is verified directly on the JVM.
 */
object CursorMotion {
    /** A quadratic Bezier path from ([startX], [startY]) through ([controlX], [controlY]) to ([endX], [endY]). */
    data class Trajectory(
        val startX: Float,
        val startY: Float,
        val controlX: Float,
        val controlY: Float,
        val endX: Float,
        val endY: Float,
        val durationMillis: Long,
        val linear: Boolean,
    ) {
        /** Position along the path for raw normalized progress [rawProgress] in `0f..1f`. */
        fun pointAt(rawProgress: Float): PhonePoint {
            val clamped = rawProgress.coerceIn(0f, 1f)
            val t = if (linear) easeInOutCubic(clamped) else easeOutCubic(clamped)
            val u = 1f - t
            val x = u * u * startX + 2f * u * t * controlX + t * t * endX
            val y = u * u * startY + 2f * u * t * controlY + t * t * endY
            return PhonePoint(x, y)
        }
    }

    /**
     * Builds a smooth glide trajectory from [from] to [to]:
     * - Approaches use a subtle perpendicular Bezier arc so movement feels organic.
     * - Swipes use a direct straight line matching the injected touch stroke.
     */
    fun trajectory(
        from: PhonePoint,
        to: PhonePoint,
        density: Float = 1f,
        durationOverrideMillis: Long? = null,
        linear: Boolean = false,
    ): Trajectory {
        val dx = to.x - from.x
        val dy = to.y - from.y
        val distancePx = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        val safeDensity = density.coerceAtLeast(1f)
        val distanceDp = distancePx / safeDensity
        val duration = durationOverrideMillis?.coerceAtLeast(0L)
            ?: if (distancePx < MIN_GLIDE_PX) 0L else (BASE_GLIDE_MS + distanceDp * MS_PER_DP).toLong().coerceIn(MIN_GLIDE_MS, MAX_GLIDE_MS)
        val midX = (from.x + to.x) * 0.5f
        val midY = (from.y + to.y) * 0.5f
        if (linear || distancePx < MIN_GLIDE_PX) {
            return Trajectory(from.x, from.y, midX, midY, to.x, to.y, duration, linear)
        }
        val maxBendPx = MAX_ARC_DP * safeDensity
        val bend = min(maxBendPx, distancePx * ARC_RATIO) * if (dx >= 0f) -1f else 1f
        val nx = -dy / distancePx
        val ny = dx / distancePx
        return Trajectory(
            startX = from.x,
            startY = from.y,
            controlX = midX + nx * bend,
            controlY = midY + ny * bend,
            endX = to.x,
            endY = to.y,
            durationMillis = duration,
            linear = false,
        )
    }

    /** Clamps [point] safely inside a [width] × [height] display. */
    fun clamp(point: PhonePoint, width: Int, height: Int): PhonePoint {
        if (width <= 0 || height <= 0) return point
        return PhonePoint(
            x = point.x.coerceIn(0f, (width - 1).toFloat()),
            y = point.y.coerceIn(0f, (height - 1).toFloat()),
        )
    }

    /**
     * A short directional drag stroke inside [bounds] representing an accessibility node scroll:
     * scrolling [PhoneDirection.Down] moves the pointer upward, matching finger physics.
     */
    fun scrollStroke(bounds: PhoneBounds, direction: PhoneDirection): Pair<PhonePoint, PhonePoint> {
        val cx = bounds.centerX.toFloat()
        val cy = bounds.centerY.toFloat()
        val halfW = ((bounds.right - bounds.left).coerceAtLeast(0) * SCROLL_REACH).coerceAtMost(MAX_SCROLL_HALF_PX)
        val halfH = ((bounds.bottom - bounds.top).coerceAtLeast(0) * SCROLL_REACH).coerceAtMost(MAX_SCROLL_HALF_PX)
        return when (direction) {
            PhoneDirection.Down -> PhonePoint(cx, cy + halfH) to PhonePoint(cx, cy - halfH)
            PhoneDirection.Up -> PhonePoint(cx, cy - halfH) to PhonePoint(cx, cy + halfH)
            PhoneDirection.Right -> PhonePoint(cx + halfW, cy) to PhonePoint(cx - halfW, cy)
            PhoneDirection.Left -> PhonePoint(cx - halfW, cy) to PhonePoint(cx + halfW, cy)
        }
    }

    /** Fast-out, smooth settle curve for natural pointer arrival. */
    fun easeOutCubic(t: Float): Float {
        val inv = 1f - t.coerceIn(0f, 1f)
        return 1f - inv * inv * inv
    }

    /** Symmetric acceleration/deceleration curve for finger drags and swipes. */
    fun easeInOutCubic(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return if (c < 0.5f) {
            4f * c * c * c
        } else {
            val inv = -2f * c + 2f
            1f - (inv * inv * inv) * 0.5f
        }
    }

    const val MIN_GLIDE_PX = 2f
    const val MIN_GLIDE_MS = 140L
    const val MAX_GLIDE_MS = 260L
    private const val BASE_GLIDE_MS = 115f
    private const val MS_PER_DP = 0.28f
    private const val MAX_ARC_DP = 32f
    private const val ARC_RATIO = 0.14f
    private const val SCROLL_REACH = 0.26f
    private const val MAX_SCROLL_HALF_PX = 260f
}
