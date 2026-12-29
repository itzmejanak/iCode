package dev.icode.mobile.data.phone

import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import dev.icode.mobile.domain.phone.PhoneAbility
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhonePoint
import dev.icode.mobile.domain.phone.PhoneScrollDistance
import dev.icode.mobile.domain.phone.PhoneSwipes
import kotlinx.coroutines.delay

/**
 * Node-level execution helpers for [AndroidPhoneControl] (docs/voice-and-phone-control.md):
 * browser-safe touch-first clicking vs native semantic clicking, element-scroll swipe fallback that never
 * pulls a page down to reload it, and slider progress control.
 */
internal class PhoneNodeActions(private val gestures: PhoneGestures) {
    suspend fun tap(
        service: PhoneService,
        node: AccessibilityNodeInfo,
        /** Where it lies free; null when it is covered, and then it is told to click instead of touched. */
        at: PhonePoint?,
        act: PhoneAct.Tap,
        /** Touched before it is told to click, see [dev.icode.mobile.domain.phone.PhoneTarget.told]. */
        byTouch: Boolean,
        refused: String,
    ): String {
        suspend fun touch() = at != null && gestures.tap(service, at.x.toInt(), at.y.toInt(), hold = act.hold, doubleTap = act.doubleTap)
        if (act.doubleTap) {
            if (touch()) return "Double-tapped"
            throw PhoneException(refused)
        }
        val action = if (act.hold) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        val word = if (act.hold) "Held" else "Tapped"
        if (byTouch && touch()) return "$word (by touch)"
        if (node.performAction(action)) return word
        if (!byTouch && touch()) return "$word (by touch)"
        throw PhoneException(refused)
    }

    suspend fun scroll(
        service: PhoneService,
        node: AccessibilityNodeInfo,
        bounds: PhoneBounds,
        direction: PhoneDirection,
        distance: PhoneScrollDistance,
        count: Int,
        inWeb: Boolean,
    ): String {
        if (direction == PhoneDirection.Up && !canGoUp(node, inWeb)) throw PhoneException(PhoneElementActs.AT_TOP)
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
                    if (direction == PhoneDirection.Up && node.refresh() && !canGoUp(node, inWeb)) break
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

    /** Whether a finger at ([x], [y]) that scrolls up would find nothing to scroll, and pull the page down instead. */
    fun atTop(read: PhoneTree.Read?, direction: PhoneDirection, x: Int, y: Int): Boolean {
        if (read == null || direction != PhoneDirection.Up) return false
        val under = read.screen.elements.filter { PhoneAbility.Scroll in it.abilities }
            .mapNotNull { element -> read.nodes[element.path]?.takeIf { it.refresh() && PhoneTargets.place(it).contains(x, y) }?.let { canGoUp(it, element.inWeb) } }
        return PhoneSwipes.pullsPageDown(read.screen.web, under)
    }

    /** What a view says of itself. One in an app that names no direction at all may go anywhere. */
    private fun canGoUp(node: AccessibilityNodeInfo, inWeb: Boolean): Boolean {
        val ids = node.actionList.orEmpty().mapTo(HashSet()) { it.id }
        val sideways = AccessibilityAction.ACTION_SCROLL_LEFT.id in ids || AccessibilityAction.ACTION_SCROLL_RIGHT.id in ids
        val up = AccessibilityAction.ACTION_SCROLL_UP.id in ids || (AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD in ids && !sideways)
        val down = AccessibilityAction.ACTION_SCROLL_DOWN.id in ids || (AccessibilityNodeInfo.ACTION_SCROLL_FORWARD in ids && !sideways)
        return up || !(inWeb || down)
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

    private companion object {
        const val REPEAT_SWIPE_GAP_MILLIS = 90L
        const val MAX_SCROLL_COUNT = 5
        const val MIN_SWIPE_BOX = 60
    }
}
