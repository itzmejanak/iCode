package dev.icode.mobile.data.phone

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneElement
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhonePoint
import dev.icode.mobile.domain.phone.PhoneRefusals
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneScrollDistance
import dev.icode.mobile.domain.phone.PhoneSwipes
import kotlinx.coroutines.delay

/**
 * The acts that name no control: on a point of the picture, on the whole screen, by a key, or into what has
 * the focus. Each is for the window the model saw ([PhoneTargets.inFront]), whatever else changed since, and
 * what iCode may not touch is checked on the screen as it is then.
 */
internal class PhoneScreenActs(
    private val own: String,
    private val targets: PhoneTargets,
    private val gestures: PhoneGestures,
    private val nodeActions: PhoneNodeActions,
    private val input: PhoneInput,
    private val stage: PhoneActionStage,
    private val isHome: (app: String) -> Boolean,
) {
    /** A point the model saw at ([x], [y]). Where a control was, the finger follows it, and its report is waited for. */
    suspend fun tap(service: PhoneService, read: PhoneTree.Read?, x: Int, y: Int, hold: Boolean, doubleTap: Boolean): PhoneDone {
        val now = targets.inFront(service, read)
        val spot = targets.spot(service, read ?: now, now, x, y)
        val (px, py) = spot.at
        refuse(PhoneRefusals.refusalAt(now.screen, px.toInt(), py.toInt(), own))
        stage.beforeTap(spot.at, bounds = null, holdMillis = if (hold) PhoneGestures.HOLD_MILLIS else 0L)
        val watch = spot.node?.let(service.reports::watch)
        val began = SystemClock.uptimeMillis()
        var sent = false
        try {
            sent = gestures.tap(service, px.toInt(), py.toInt(), hold = hold, doubleTap = doubleTap)
        } finally {
            if (!sent) service.reports.drop()
        }
        if (!sent) throw PhoneException(PhoneElementActs.REFUSED)
        val said = if (doubleTap) "Double-tapped ($x, $y)" else if (hold) "Held ($x, $y)" else "Tapped ($x, $y)"
        return PhoneDone(said, began, going(now.screen), watch = watch, answerMillis = PhoneDone.TOUCH_ANSWER_MILLIS, before = now.screen.takeIf { watch != null })
    }

    /** Scrolls whatever is in the middle of the screen, by finger. */
    suspend fun scroll(service: PhoneService, read: PhoneTree.Read?, direction: PhoneDirection, distance: PhoneScrollDistance, count: Int): PhoneDone {
        val now = targets.inFront(service, read)
        refuse(PhoneRefusals.refusalForScreen(now.screen, own))
        val metrics = service.resources.displayMetrics
        val (x1, y1, x2, y2) = PhoneSwipes.across(metrics.widthPixels, metrics.heightPixels, direction, distance)
        val millis = PhoneSwipes.scrollDurationMillis(distance)
        if (nodeActions.atTop(now, direction, x1, y1)) return PhoneDone(AT_TOP, SystemClock.uptimeMillis(), PhoneSettler.Profile.Quick)
        stage.beforeSwipe(PhonePoint(x1.toFloat(), y1.toFloat()), PhonePoint(x2.toFloat(), y2.toFloat()), millis)
        val began = SystemClock.uptimeMillis()
        var done = 0
        for (i in 0 until count.coerceIn(1, MAX_SWIPES)) {
            if (i > 0) delay(SWIPE_GAP_MILLIS)
            if (i > 0 && nodeActions.atTop(now, direction, x1, y1)) break
            if (!gestures.drag(service, x1, y1, x2, y2, millis)) break
            done++
        }
        if (done == 0) throw PhoneException(PhoneElementActs.REFUSED)
        val how = (if (distance != PhoneScrollDistance.Medium) " (${distance.word})" else "") + if (done > 1) " ×$done" else ""
        return PhoneDone("Scrolled the screen ${direction.name.lowercase()}$how", began, PhoneSettler.Profile.Action, before = now.screen)
    }

    suspend fun drag(service: PhoneService, read: PhoneTree.Read?, x1: Int, y1: Int, x2: Int, y2: Int, durationMillis: Long, holdStartMillis: Long): PhoneDone {
        val now = targets.inFront(service, read)
        refuse(PhoneRefusals.refusalAt(now.screen, x1, y1, own) ?: PhoneRefusals.refusalAt(now.screen, x2, y2, own))
        stage.beforeSwipe(PhonePoint(x1.toFloat(), y1.toFloat()), PhonePoint(x2.toFloat(), y2.toFloat()), durationMillis)
        val began = SystemClock.uptimeMillis()
        if (!gestures.drag(service, x1, y1, x2, y2, durationMillis, holdStartMillis)) throw PhoneException(PhoneElementActs.REFUSED)
        return PhoneDone("Dragged ($x1, $y1) to ($x2, $y2)", began, PhoneSettler.Profile.Action)
    }

    suspend fun pinch(service: PhoneService, read: PhoneTree.Read?, x: Int, y: Int, scale: Float): PhoneDone {
        val now = targets.inFront(service, read)
        refuse(PhoneRefusals.refusalAt(now.screen, x, y, own))
        val began = SystemClock.uptimeMillis()
        if (!gestures.pinch(service, x, y, scale)) throw PhoneException(PhoneElementActs.REFUSED)
        return PhoneDone(if (scale >= 1f) "Zoomed in at ($x, $y)" else "Zoomed out at ($x, $y)", began, PhoneSettler.Profile.Action)
    }

    /** Into the field that has the focus, or the terminal on the screen when nothing has it. */
    suspend fun type(service: PhoneService, read: PhoneTree.Read?, act: PhoneAct.Type): PhoneDone = service.withKeyboardSuppressed {
        val now = targets.inFront(service, read)
        refuse(PhoneRefusals.refusalForScreen(now.screen, own))
        val began = SystemClock.uptimeMillis()
        val terminal = if (service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) == null) now.screen.elements.firstOrNull { it.terminal } else null
        val node = terminal?.let { now.nodes[it.path] }?.takeIf { it.refresh() }
        val said = if (terminal != null && node != null) {
            input.typeInto(service, node, act, inWeb = false, at = null, isTerminal = true, targetPackage = terminal.app).said
        } else {
            input.typeFocused(service, act, targetPackage = now.screen.app)
        }
        PhoneDone(said, began, if (act.submit) going(now.screen) else PhoneSettler.Profile.Quick)
    }

    suspend fun key(service: PhoneService, read: PhoneTree.Read?, key: PhoneKey): PhoneDone {
        // Home and its like go anywhere; the others are for what the model saw in front.
        val now = if (key.global && key != PhoneKey.Back) targets.look(service, read) else targets.inFront(service, read)
        refuse(PhoneRefusals.refusalForScreen(now.screen, own))
        val began = SystemClock.uptimeMillis()
        if (key.global) {
            stage.onSystemKey(key)
            if (!service.performGlobalAction(action(key))) throw PhoneException("Android refused ${key.word}")
            if (key == PhoneKey.Back) return PhoneDone("Pressed ${key.word}", began, going(now.screen))
            // The others lead to another window: until it is there, the old one would be read as what they led to.
            val there = key == PhoneKey.Home && isHome(now.screen.app)
            return PhoneDone("Pressed ${key.word}", began, PhoneSettler.Profile.Action, answerMillis = if (there) 0L else PhoneDone.WINDOW_ANSWER_MILLIS)
        }
        val goes = now.screen.web && (key == PhoneKey.Enter || key == PhoneKey.Refresh)
        // With no field being typed in there is nothing to send a key to, but the focus can be moved without one. In a terminal Tab completes a command.
        val byHand = key == PhoneKey.Tab && now.screen.elements.none { it.terminal } && PhoneImeBridge.readActiveConnection(service, now.screen.app) == null
        val said = (if (byHand) focusNext(service, now) else null) ?: input.pressKey(service, key, expectedPackage = now.screen.app)
        return PhoneDone(said, began, if (goes) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Quick)
    }

    /** Tab by hand: the focus goes to the next control that takes it, in a page to one of the page's; null when none does. */
    private suspend fun focusNext(service: PhoneService, now: PhoneTree.Read): String? {
        val focused = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val after = now.screen.elements.let { all -> all.drop(all.indexOfFirst { now.nodes[it.path] == focused } + 1) }
        val next = after.filter { it.abilities.isNotEmpty() && (it.inWeb || !now.screen.web) && now.nodes[it.path]?.isFocusable == true }
            .take(NEXT_TRIED).firstOrNull { takesFocus(now.nodes.getValue(it.path)) } ?: return null
        return "Pressed tab: the focus is on ${name(next)}"
    }

    private suspend fun takesFocus(node: AccessibilityNodeInfo): Boolean {
        if (!node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)) return false
        repeat(FOCUS_LOOKS) { if (node.refresh() && node.isFocused) return true; delay(FOCUS_POLL_MILLIS) }
        return false
    }

    private fun name(element: PhoneElement) = "[${element.number}] ${element.role}" + if (element.label.isEmpty()) "" else " “${element.label}”"

    private fun going(screen: PhoneScreen) = if (screen.web) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Action

    private fun refuse(why: String?) { if (why != null) throw PhoneException(why) }

    private fun action(key: PhoneKey): Int = when (key) {
        PhoneKey.Back -> AccessibilityService.GLOBAL_ACTION_BACK
        PhoneKey.Home -> AccessibilityService.GLOBAL_ACTION_HOME
        PhoneKey.Recents -> AccessibilityService.GLOBAL_ACTION_RECENTS
        PhoneKey.Notifications -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
        PhoneKey.QuickSettings -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
        else -> error("Not one of Android's own keys")
    }

    companion object {
        const val AT_TOP = "It is at its top already, so nothing was scrolled: pulling further would reload the page"
        private const val MAX_SWIPES = 5
        private const val SWIPE_GAP_MILLIS = 90L
        private const val NEXT_TRIED = 5
        private const val FOCUS_LOOKS = 10
        private const val FOCUS_POLL_MILLIS = 20L
    }
}
