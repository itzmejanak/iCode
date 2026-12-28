package dev.icode.mobile.data.phone

import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneScrollDistance
import dev.icode.mobile.domain.phone.PhoneSwipes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Node-level execution helpers for [AndroidPhoneControl] (docs/voice-and-phone-control.md):
 * live bounds refresh with `ACTION_SHOW_ON_SCREEN`, browser-safe touch-first clicking vs native
 * semantic clicking, element-scroll swipe fallback, and slider progress control.
 */
internal class PhoneNodeActions(private val gestures: PhoneGestures) {
    /** Re-reads live screen bounds after refresh, scrolling the node on-screen if clipped near an edge. */
    suspend fun liveBounds(node: AccessibilityNodeInfo, fallback: PhoneBounds, screen: PhoneScreen, service: PhoneService? = null): PhoneBounds {
        var live = readBounds(node, fallback, screen)
        if (live.empty || isClippedNearEdge(live, screen)) {
            val seen = service?.lastEvent ?: 0L
            if (node.performAction(AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)) {
                if (service != null) {
                    withTimeoutOrNull(SHOW_ON_SCREEN_MILLIS) { service.eventTicks.first { it > seen } }
                } else {
                    delay(80L)
                }
                node.refresh()
                live = readBounds(node, fallback, screen)
            }
        }
        return live.takeUnless { it.empty } ?: fallback
    }

    suspend fun tap(
        service: PhoneService,
        node: AccessibilityNodeInfo,
        bounds: PhoneBounds,
        act: PhoneAct.Tap,
        inWeb: Boolean,
        refused: String,
    ): String {
        if (act.doubleTap) {
            if (!bounds.empty && gestures.tap(service, bounds.centerX, bounds.centerY, doubleTap = true)) return "Double-tapped"
            throw PhoneException(refused)
        }
        val action = if (act.hold) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        val word = if (act.hold) "Held" else "Tapped"
        // Inside a webpage, a physical touch fires touchstart/pointerdown/touchend/click cleanly
        // (handling JS-only divs, pointer listeners, icons, and canvas controls); native views
        // keep fast semantic ACTION_CLICK first with touch fallback.
        if (inWeb && !bounds.empty) {
            if (gestures.tap(service, bounds.centerX, bounds.centerY, hold = act.hold)) return "$word (by touch)"
            if (node.performAction(action)) return word
            throw PhoneException(refused)
        }
        if (node.performAction(action)) return word
        if (!bounds.empty && gestures.tap(service, bounds.centerX, bounds.centerY, hold = act.hold)) return "$word (by touch)"
        throw PhoneException(refused)
    }

    suspend fun scroll(
        service: PhoneService,
        node: AccessibilityNodeInfo,
        bounds: PhoneBounds,
        direction: PhoneDirection,
        distance: PhoneScrollDistance = PhoneScrollDistance.Medium,
        count: Int = 1,
    ): String {
        val reps = count.coerceIn(1, MAX_SCROLL_COUNT)
        val exact = when (direction) {
            PhoneDirection.Up -> AccessibilityAction.ACTION_SCROLL_UP
            PhoneDirection.Down -> AccessibilityAction.ACTION_SCROLL_DOWN
            PhoneDirection.Left -> AccessibilityAction.ACTION_SCROLL_LEFT
            PhoneDirection.Right -> AccessibilityAction.ACTION_SCROLL_RIGHT
        }
        val along = if (direction == PhoneDirection.Down || direction == PhoneDirection.Right) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        val useSemanticFirst = distance == PhoneScrollDistance.Medium && reps == 1
        if (useSemanticFirst) {
            val moved = (node.actionList.any { it.id == exact.id } && node.performAction(exact.id)) ||
                node.performAction(along)
            if (moved) return "Scrolled ${direction.name.lowercase()}"
        }
        val canTouchSwipe = !bounds.empty && bounds.width >= MIN_SWIPE_BOX && bounds.height >= MIN_SWIPE_BOX
        if (canTouchSwipe) {
            val (x1, y1, x2, y2) = PhoneSwipes.inside(bounds, direction, distance)
            val dur = PhoneSwipes.scrollDurationMillis(distance)
            val startWin = service.lastWindowChange
            var done = 0
            for (i in 0 until reps) {
                if (i > 0) {
                    delay(REPEAT_SWIPE_GAP_MILLIS)
                    if (service.lastWindowChange > startWin) break
                }
                if (!gestures.drag(service, x1, y1, x2, y2, dur)) break
                done++
            }
            if (done > 0) {
                val suffix = if (done > 1) " ×$done" else ""
                val distWord = if (distance != PhoneScrollDistance.Medium) " (${distance.word})" else ""
                return "Scrolled ${direction.name.lowercase()}$distWord$suffix (by touch)"
            }
        }
        if (!useSemanticFirst) {
            var done = 0
            for (i in 0 until reps) {
                if (i > 0) delay(REPEAT_SWIPE_GAP_MILLIS)
                val moved = (node.actionList.any { it.id == exact.id } && node.performAction(exact.id)) ||
                    node.performAction(along)
                if (!moved) break
                done++
            }
            if (done > 0) return "Scrolled ${direction.name.lowercase()}" + if (done > 1) " ×$done" else ""
        }
        throw PhoneException("It did not scroll ${direction.name.lowercase()}: it may be at its end")
    }

    suspend fun progress(
        service: PhoneService,
        node: AccessibilityNodeInfo,
        bounds: PhoneBounds,
        fraction: Float,
        refused: String,
    ): String {
        val clamped = fraction.coerceIn(0f, 1f)
        val range = node.rangeInfo
        if (range != null && range.max > range.min) {
            val value = range.min + (range.max - range.min) * clamped
            val args = Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value) }
            if (node.performAction(AccessibilityAction.ACTION_SET_PROGRESS.id, args)) {
                return "Set slider to ${(clamped * 100).toInt()}%"
            }
        }
        if (!bounds.empty) {
            val (tx, ty) = PhoneSwipes.sliderPoint(bounds, clamped)
            if (gestures.drag(service, bounds.centerX, bounds.centerY, tx, ty, PhoneGestures.SWIPE_MILLIS)) {
                return "Set slider to ${(clamped * 100).toInt()}% (by touch)"
            }
        }
        throw PhoneException(refused)
    }

    private fun readBounds(node: AccessibilityNodeInfo, fallback: PhoneBounds, screen: PhoneScreen): PhoneBounds {
        val rect = Rect().also(node::getBoundsInScreen)
        val fresh = PhoneBounds(rect.left, rect.top, rect.right, rect.bottom)
        if (fresh.empty) return fallback
        val display = if (screen.displayWidth > 0 && screen.displayHeight > 0) {
            PhoneBounds(0, 0, screen.displayWidth, screen.displayHeight)
        } else {
            null
        }
        return display?.let { fresh.intersect(it) } ?: fresh
    }

    private fun isClippedNearEdge(bounds: PhoneBounds, screen: PhoneScreen): Boolean {
        if (screen.displayHeight <= 0 || screen.displayWidth <= 0) return false
        return bounds.bottom > screen.displayHeight - EDGE_MARGIN_PX || bounds.top < EDGE_MARGIN_PX
    }

    private companion object {
        const val SHOW_ON_SCREEN_MILLIS = 150L
        const val REPEAT_SWIPE_GAP_MILLIS = 90L
        const val MAX_SCROLL_COUNT = 5
        const val EDGE_MARGIN_PX = 24
        const val MIN_SWIPE_BOX = 60
    }
}
