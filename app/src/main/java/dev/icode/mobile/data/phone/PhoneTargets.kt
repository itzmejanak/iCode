package dev.icode.mobile.data.phone

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.PhoneAbility
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneControlException
import dev.icode.mobile.domain.phone.PhoneElement
import dev.icode.mobile.domain.phone.PhoneErrorCode
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhonePoint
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
        val element = read.screen.element(number)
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
        var tries = 0
        while (true) {
            val heard = service.lastEvent
            val now = look(service, read)
            val same = node?.let { now.nodes.entries.firstOrNull { (_, other) -> other == it } }?.key?.let { path -> (now.screen.elements + now.screen.beyond).first { it.path == path } }
            val target = now.screen.element(number)?.let { Target(it, now.nodes.getValue(it.path), now.screen) }
            val behind = target != null && covered(read, now, target)
            val beyond = target != null && target.element in now.screen.beyond
            if (target != null && !behind && !beyond) {
                PhoneRefusals.refusal(now.screen, target.element, own)?.let { throw PhoneException(it) }
                if (tries > 0 || !touch || free(target.element, now.screen)) return target
            }
            val hidden = target?.node ?: node.takeIf { same == null }
            if (!behind && hidden != null && (tries == 0 || (tries == 1 && beyond)) && hidden.refresh()) {
                if (tries++ == 0) moved(hidden) { hidden.performAction(AccessibilityAction.ACTION_SHOW_ON_SCREEN.id) }
                else moved(hidden) { towards(hidden, up = target?.element in now.screen.above) }
                continue
            }
            val left = deadline - SystemClock.uptimeMillis()
            if (left <= 0) throw changed(read, service, says(was, same, behind, beyond))
            withTimeoutOrNull(minOf(left, POLL_MILLIS)) { service.eventTicks.first { it > heard } }
        }
    }

    /** The screen as it is now. */
    suspend fun look(service: PhoneService, read: PhoneTree.Read?): PhoneTree.Read = withContext(Dispatchers.Default) { PhoneTree.read(service, read?.screen?.id ?: 0, own) }

    /**
     * The screen as it is now, for an act that names no control: what is in front has to be what was in front
     * when the model [read] it. What else changed since does not matter. A window that goes away is waited for.
     */
    suspend fun inFront(service: PhoneService, read: PhoneTree.Read?): PhoneTree.Read {
        if (read == null) return look(service, null)
        if (service.lastEvent < read.at) return read
        val deadline = SystemClock.uptimeMillis() + LOOK_MILLIS
        while (true) {
            val heard = service.lastEvent
            val now = look(service, read)
            val between = now.screen.app.isEmpty() && read.screen.app.isNotEmpty()
            if (!between && !otherWindow(read, now) && !newDialog(read, now)) return now
            val left = deadline - SystemClock.uptimeMillis()
            if (left <= 0) throw changed(read, service, "Something else is in front now: “${now.screen.title ?: now.screen.app}”")
            withTimeoutOrNull(minOf(left, POLL_MILLIS)) { service.eventTicks.first { it > heard } }
        }
    }

    /** Where a finger goes, and the [node] of the control it is for, when that can report a press. */
    class Spot(val at: PhonePoint, val node: AccessibilityNodeInfo?)

    /** The point ([x], [y]) of what the model [read], on the screen as it is [now]: a control that moved is followed, one that is gone is not replaced by what came there. */
    fun spot(service: PhoneService, read: PhoneTree.Read, now: PhoneTree.Read, x: Int, y: Int): Spot {
        val was = read.screen.elementAt(x, y)?.takeIf { element -> element.abilities.any { it != PhoneAbility.Scroll } } ?: return Spot(PhonePoint(x.toFloat(), y.toFloat()), null)
        val same = now.screen.elements.firstOrNull { it.number == was.number }
            ?: now.screen.elementAt(x, y)?.takeIf { it.role == was.role && it.bounds == was.bounds }
            ?: throw changed(read, service, "${name(was)} was at that point and is not on the screen any more")
        return Spot(PhoneTarget.followed(x, y, was.bounds, same.bounds), now.nodes[same.path].takeIf { PhoneAbility.Tap in same.abilities })
    }

    private fun otherWindow(read: PhoneTree.Read, now: PhoneTree.Read) = now.front >= 0 && read.front >= 0 && now.front != read.front

    private fun newDialog(read: PhoneTree.Read, now: PhoneTree.Read) = now.dialog != null && now.dialog.node != read.dialog?.node

    /** Something the model has not seen lies before [target]. */
    private fun covered(read: PhoneTree.Read, now: PhoneTree.Read, target: Target): Boolean =
        (otherWindow(read, now) && target.node.windowId != now.front) ||
            (newDialog(read, now) && target.element.path.take(now.dialog!!.path.size) != now.dialog.path)

    /** Clear of the screen's edges, where Android's own gestures begin, and of what lies over it. */
    private fun free(element: PhoneElement, screen: PhoneScreen): Boolean {
        val clear = screen.displayHeight <= 0 || (element.bounds.top >= EDGE_PX && element.bounds.bottom <= screen.displayHeight - EDGE_PX)
        return clear && PhoneTarget.point(element, screen) != null
    }

    /**
     * Its page scrolled once towards [node]. An app shows nothing that it holds to be in view already, as a
     * sliver of it is under Android's own bars.
     */
    private fun towards(node: AccessibilityNodeInfo, up: Boolean): Boolean {
        val page = generateSequence(node.parent) { it.parent }.firstOrNull { it.isScrollable } ?: return false
        return page.performAction(if (up) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
    }

    /** Does what [scrolls] to [node], and waits until it stands still. */
    private suspend fun moved(node: AccessibilityNodeInfo, scrolls: () -> Boolean) {
        val from = place(node)
        if (!scrolls()) return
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

    private fun says(was: PhoneElement, now: PhoneElement?, behind: Boolean, beyond: Boolean): String {
        val name = name(was)
        return when {
            behind -> "Something opened in front of $name"
            beyond -> "$name is there, but did not come into view: scroll to it"
            now != null -> "$name is another control now: “${now.label.ifEmpty { now.role }}”"
            else -> "$name is not on the screen any more"
        }
    }

    private fun name(element: PhoneElement) = "[${element.number}] ${element.label.ifEmpty { element.role }}"

    private fun changed(read: PhoneTree.Read, service: PhoneService, what: String) = PhoneControlException(
        PhoneStepOutcome.Error(
            code = PhoneErrorCode.SCREEN_CHANGED,
            message = what,
            layer = ControlLayer.Ui,
            recovery = "Call phone_screen to see the screen as it is now, and go on from there",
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
