package dev.icode.mobile.data.phone

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneControlException
import dev.icode.mobile.domain.phone.PhoneElement
import dev.icode.mobile.domain.phone.PhoneErrorCode
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhoneRefusals
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneStepOutcome
import dev.icode.mobile.domain.phone.PhoneTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The control an element's number stands for, where it is now (docs/phone-control-engine.md, 4): Android's
 * same view, checked by [PhoneTarget] and brought into view. Reading the screen again takes some 25 ms, so
 * it is done before each act on a screen that may have changed, and a control that moved is no surprise.
 */
internal class PhoneTargets(private val own: String) {
    /** [element] as [screen] has it, and the [node] to act on. */
    class Target(val element: PhoneElement, val node: AccessibilityNodeInfo, val screen: PhoneScreen) {
        private val place = place(node)

        /** Whether it is somewhere else than when it was found, or gone. */
        fun moved(): Boolean = !node.refresh() || place(node) != place
    }

    /** The element of [read] with this [number], unless iCode may not touch it. */
    fun known(read: PhoneTree.Read, number: Int): PhoneElement {
        val element = read.screen.elements.firstOrNull { it.number == number }
            ?: throw PhoneException("Screen ${read.screen.id} has no element $number: read the screen again")
        PhoneRefusals.refusal(read.screen, element, own)?.let { throw PhoneException(it) }
        return element
    }

    /**
     * Element [number] of [read] as it is now. [touch]: a finger will go there, so it has to lie free.
     * [again]: iCode itself acted since the reading, so the screen is read even if nothing was heard.
     */
    suspend fun find(service: PhoneService, read: PhoneTree.Read, number: Int, touch: Boolean, again: Boolean): Target {
        val was = known(read, number)
        val node = read.nodes[was.path]
        if (!again && node != null && service.lastEvent < read.at) {
            val target = Target(was, node, read.screen)
            if (!target.moved() && node.isVisibleToUser && (!touch || free(was, read.screen))) return target
        }
        val deadline = SystemClock.uptimeMillis() + LOOK_MILLIS
        var shown = false
        while (true) {
            val heard = service.lastEvent
            val now = withContext(Dispatchers.Default) { PhoneTree.read(service, read.screen.id, own) }
            val same = node?.let { now.nodes.entries.firstOrNull { (_, other) -> other == it } }?.key?.let { path -> now.screen.elements.first { it.path == path } }
            val found = same?.takeIf { PhoneTarget.still(was, it, read.screen, now.screen) } ?: PhoneTarget.elsewhere(was, read.screen, now.screen)
            val target = found?.let { Target(it, now.nodes.getValue(it.path), now.screen) }
            val behind = target != null && now.front >= 0 && read.front >= 0 && target.node.windowId != now.front && now.front != read.front
            if (target != null && !behind) {
                PhoneRefusals.refusal(now.screen, target.element, own)?.let { throw PhoneException(it) }
                if (shown || !touch || free(target.element, now.screen)) return target
            }
            val hidden = target?.node ?: node.takeIf { same == null }
            if (!shown && !behind && hidden != null && hidden.refresh()) {
                shown = true
                show(hidden)
                continue
            }
            val left = deadline - SystemClock.uptimeMillis()
            if (left <= 0) throw changed(read, service, says(was, same, behind))
            withTimeoutOrNull(minOf(left, POLL_MILLIS)) { service.eventTicks.first { it > heard } }
        }
    }

    /** Clear of the screen's edges, where Android's own gestures begin, and of what lies over it. */
    private fun free(element: PhoneElement, screen: PhoneScreen): Boolean {
        val clear = screen.displayHeight <= 0 || (element.bounds.top >= EDGE_PX && element.bounds.bottom <= screen.displayHeight - EDGE_PX)
        return clear && PhoneTarget.point(element, screen) != null
    }

    /** Scrolled into view, and waited for until it stands still. */
    private suspend fun show(node: AccessibilityNodeInfo) {
        val from = place(node)
        if (!node.performAction(AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)) return
        val began = SystemClock.uptimeMillis()
        var last = from
        while (SystemClock.uptimeMillis() - began < SHOW_MILLIS) {
            delay(STEP_MILLIS)
            node.refresh()
            val now = place(node)
            if (now == last && (now != from || SystemClock.uptimeMillis() - began > START_MILLIS)) return
            last = now
        }
    }

    private fun says(was: PhoneElement, now: PhoneElement?, behind: Boolean): String {
        val name = "[${was.number}] ${was.label.ifEmpty { was.role }}"
        return when {
            behind -> "Something opened in front of $name"
            now != null -> "$name is another control now: “${now.label.ifEmpty { now.role }}”"
            else -> "$name is not on the screen any more"
        }
    }

    private fun changed(read: PhoneTree.Read, service: PhoneService, what: String) = PhoneControlException(
        PhoneStepOutcome.Error(
            code = PhoneErrorCode.SCREEN_CHANGED,
            message = what,
            layer = ControlLayer.Ui,
            recovery = "Call phone_screen to see the screen as it is now, and go on from there",
            expectedVersion = read.screen.snapshotVersion,
            actualVersion = service.snapshotVersion,
        ),
    )

    companion object {
        /** Where [node] was when it was last refreshed, empty when it has no place. */
        fun place(node: AccessibilityNodeInfo): PhoneBounds = Rect().also(node::getBoundsInScreen).let { PhoneBounds(it.left, it.top, it.right, it.bottom) }

        /** As long as a list or a dialog takes to go away. */
        private const val LOOK_MILLIS = 700L
        private const val POLL_MILLIS = 120L
        private const val SHOW_MILLIS = 500L
        private const val START_MILLIS = 120L
        private const val STEP_MILLIS = 30L
        private const val EDGE_PX = 24
    }
}
