package dev.icode.mobile.data.phone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneSwipes
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Physical touch and multi-stroke gesture injection for [AndroidPhoneControl]
 * (docs/voice-and-phone-control.md): tap, hold, double-tap, drag (with optional long-press hold),
 * and two-finger pinch. Always runs with [PhoneOverlayHost.withTouchPassthrough] so iCode's own
 * bubble window never intercepts injected touches, falling back to Shizuku `input` where supported.
 */
internal class PhoneGestures(private val shizuku: ShizukuShell) {
    suspend fun tap(service: PhoneService, x: Int, y: Int, hold: Boolean = false, doubleTap: Boolean = false): Boolean =
        passthrough(service, PhoneBounds(x - 1, y - 1, x + 1, y + 1)) {
            when {
                doubleTap -> {
                    val secondTap = GestureDescription.Builder()
                        .addStroke(pointStroke(x, y, startMillis = 0L, durationMillis = TAP_MILLIS))
                        .addStroke(pointStroke(x, y, startMillis = DOUBLE_TAP_GAP_MILLIS, durationMillis = TAP_MILLIS))
                        .build()
                    dispatch(service, secondTap) || run {
                        val first = shizuku.input("tap $x $y")
                        if (first) {
                            delay(DOUBLE_TAP_GAP_MILLIS)
                            shizuku.input("tap $x $y")
                        } else {
                            false
                        }
                    }
                }
                hold -> dispatch(service, lineGesture(x, y, x, y, HOLD_MILLIS)) ||
                    shizuku.input("swipe $x $y $x $y $HOLD_MILLIS")
                else -> dispatch(service, lineGesture(x, y, x, y, TAP_MILLIS)) ||
                    shizuku.input("tap $x $y")
            }
        }

    suspend fun drag(
        service: PhoneService,
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMillis: Long = SWIPE_MILLIS,
        holdStartMillis: Long = 0L,
    ): Boolean = passthrough(service, PhoneBounds(minOf(x1, x2) - 1, minOf(y1, y2) - 1, maxOf(x1, x2) + 1, maxOf(y1, y2) + 1)) {
        val safeDuration = durationMillis.coerceIn(MIN_DRAG_MILLIS, MAX_DRAG_MILLIS)
        val safeHold = holdStartMillis.coerceIn(0L, MAX_HOLD_START_MILLIS)
        val gesture = if (safeHold > 0L) {
            val holdPath = Path().apply { moveTo(x1.toFloat(), y1.toFloat()) }
            val movePath = Path().apply {
                moveTo(x1.toFloat(), y1.toFloat())
                lineTo(x2.toFloat(), y2.toFloat())
            }
            val holdStroke = GestureDescription.StrokeDescription(holdPath, 0L, safeHold, true)
            val moveStroke = holdStroke.continueStroke(movePath, safeHold, safeDuration, false)
            GestureDescription.Builder().addStroke(holdStroke).addStroke(moveStroke).build()
        } else {
            lineGesture(x1, y1, x2, y2, safeDuration)
        }
        val dispatched = dispatch(service, gesture)
        if (dispatched) return@passthrough true
        if (safeHold > 0L) {
            shizuku.input("draganddrop $x1 $y1 $x2 $y2 $safeDuration")
        } else {
            shizuku.input("swipe $x1 $y1 $x2 $y2 $safeDuration")
        }
    }

    suspend fun pinch(service: PhoneService, x: Int, y: Int, scale: Float): Boolean = passthrough(service, null) {
        val metrics = service.resources.displayMetrics
        val (first, second) = PhoneSwipes.pinch(x, y, scale, metrics.widthPixels, metrics.heightPixels)
        val gesture = GestureDescription.Builder()
            .addStroke(lineStroke(first.x1, first.y1, first.x2, first.y2, PINCH_MILLIS))
            .addStroke(lineStroke(second.x1, second.y1, second.x2, second.y2, PINCH_MILLIS))
            .build()
        dispatch(service, gesture)
    }

    private suspend fun passthrough(service: PhoneService, hit: PhoneBounds?, block: suspend () -> Boolean): Boolean {
        val host = service.overlays
        return if (host != null) host.withTouchPassthrough(hit, block) else block()
    }

    private fun pointStroke(x: Int, y: Int, startMillis: Long, durationMillis: Long): GestureDescription.StrokeDescription {
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
            lineTo(x.toFloat(), y.toFloat())
        }
        return GestureDescription.StrokeDescription(path, startMillis, durationMillis)
    }

    private fun lineStroke(x1: Int, y1: Int, x2: Int, y2: Int, durationMillis: Long): GestureDescription.StrokeDescription {
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        return GestureDescription.StrokeDescription(path, 0L, durationMillis)
    }

    private fun lineGesture(x1: Int, y1: Int, x2: Int, y2: Int, durationMillis: Long): GestureDescription =
        GestureDescription.Builder().addStroke(lineStroke(x1, y1, x2, y2, durationMillis)).build()

    private suspend fun dispatch(service: PhoneService, description: GestureDescription): Boolean =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { waiting ->
                val callback = object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (waiting.isActive) waiting.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (waiting.isActive) waiting.resume(false)
                    }
                }
                if (!service.dispatchGesture(description, callback, null) && waiting.isActive) waiting.resume(false)
            }
        }

    companion object {
        const val TAP_MILLIS = 50L
        const val HOLD_MILLIS = 600L
        const val DOUBLE_TAP_GAP_MILLIS = 130L
        const val SWIPE_MILLIS = 300L
        const val PINCH_MILLIS = 350L
        private const val MIN_DRAG_MILLIS = 80L
        private const val MAX_DRAG_MILLIS = 2_000L
        private const val MAX_HOLD_START_MILLIS = 1_500L
    }
}
