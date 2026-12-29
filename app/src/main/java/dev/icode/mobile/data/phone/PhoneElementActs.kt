package dev.icode.mobile.data.phone

import android.os.SystemClock
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhonePoint
import dev.icode.mobile.domain.phone.PhoneScrollDistance
import dev.icode.mobile.domain.phone.PhoneSwipes
import dev.icode.mobile.domain.phone.PhoneTarget
import kotlinx.coroutines.delay

/**
 * One act on the screen, the same whether the model asks for it alone or as a step of a batch: the
 * control is found where it is now, the cursor goes there, and it is done.
 */
internal class PhoneElementActs(
    private val targets: PhoneTargets,
    private val gestures: PhoneGestures,
    private val nodeActions: PhoneNodeActions,
    private val input: PhoneInput,
    private val stage: PhoneActionStage,
) {
    /** What was [said] of it, when it began and how long its effect may take; [written] for a text that can be read again. */
    class Done(val said: String, val began: Long, val settle: PhoneSettler.Profile, val written: PhoneInput.Written? = null)

    suspend fun act(service: PhoneService, read: PhoneTree.Read, number: Int, act: PhoneAct, again: Boolean): Done {
        val was = targets.known(read, number)
        val web = was.inWeb || read.screen.web
        val touch = act is PhoneAct.Tap && (act.doubleTap || (was.inWeb && (act.hold || !PhoneTarget.told(was))))
        // A click by finger comes late in a page that zooms on a double tap: what follows it waits for it.
        if (again) gestures.awaitClick()
        var target = targets.find(service, read, number, touch, again)
        val box = target.element.bounds
        return when (act) {
            is PhoneAct.Tap -> {
                val at = PhoneTarget.point(target.element, target.screen) ?: PhonePoint(box.centerX.toFloat(), box.centerY.toFloat())
                stage.beforeTap(at, box.takeUnless { it.empty }, if (act.hold) PhoneGestures.HOLD_MILLIS else 0L)
                // The cursor takes its time, and the page does not wait for it.
                if (touch && target.moved()) target = targets.find(service, read, number, touch, again = true)
                val began = SystemClock.uptimeMillis()
                val said = nodeActions.tap(service, target.node, PhoneTarget.point(target.element, target.screen), act, byTouch = touch, refused = REFUSED)
                Done(said, began, if (web) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Action)
            }
            is PhoneAct.Type -> {
                stage.beforeType(box, act.submit)
                val began = SystemClock.uptimeMillis()
                val typed = input.typeInto(service, target.node, act, inWeb = web, at = PhoneTarget.point(target.element, target.screen), isTerminal = was.terminal, targetPackage = was.app)
                val settle = if (!act.submit) PhoneSettler.Profile.Quick else if (web) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Action
                Done(typed.said, began, settle, typed.written)
            }
            is PhoneAct.Scroll -> {
                stage.beforeScroll(box, act.direction)
                val began = SystemClock.uptimeMillis()
                Done(nodeActions.scroll(service, target.node, box, act.direction, act.distance, act.count, was.inWeb), began, PhoneSettler.Profile.Action)
            }
            is PhoneAct.Progress -> {
                val (x, y) = PhoneSwipes.sliderPoint(box, act.fraction)
                stage.beforeTap(PhonePoint(x.toFloat(), y.toFloat()), box.takeUnless { it.empty }, 0L)
                val began = SystemClock.uptimeMillis()
                Done(nodeActions.progress(service, target.node, box, act.fraction, refused = REFUSED), began, PhoneSettler.Profile.Action)
            }
        }
    }

    /** Between two steps of a batch: until what [done] set off is on the screen. */
    suspend fun settle(done: Done) {
        gestures.awaitClick()
        PhoneSettler.settle(done.began, if (done.settle == PhoneSettler.Profile.Navigation) PhoneSettler.Profile.Action else done.settle)
    }

    /** Scrolls whatever is in the middle of the screen, by finger. */
    suspend fun scrollScreen(service: PhoneService, read: PhoneTree.Read?, direction: PhoneDirection, distance: PhoneScrollDistance, count: Int): Done {
        val metrics = service.resources.displayMetrics
        val (x1, y1, x2, y2) = PhoneSwipes.across(metrics.widthPixels, metrics.heightPixels, direction, distance)
        val millis = PhoneSwipes.scrollDurationMillis(distance)
        if (nodeActions.atTop(read, direction, x1, y1)) return Done(AT_TOP, SystemClock.uptimeMillis(), PhoneSettler.Profile.Quick)
        stage.beforeSwipe(PhonePoint(x1.toFloat(), y1.toFloat()), PhonePoint(x2.toFloat(), y2.toFloat()), millis)
        val began = SystemClock.uptimeMillis()
        var done = 0
        for (i in 0 until count.coerceIn(1, MAX_SWIPES)) {
            if (i > 0) delay(SWIPE_GAP_MILLIS)
            if (i > 0 && nodeActions.atTop(read, direction, x1, y1)) break
            if (!gestures.drag(service, x1, y1, x2, y2, millis)) break
            done++
        }
        if (done == 0) throw PhoneException(REFUSED)
        val how = (if (distance != PhoneScrollDistance.Medium) " (${distance.word})" else "") + if (done > 1) " ×$done" else ""
        return Done("Scrolled the screen ${direction.name.lowercase()}$how", began, PhoneSettler.Profile.Action)
    }

    companion object {
        const val REFUSED = "Android refused that action: hand this step to the user with phone_hand_over"
        const val AT_TOP = "It is at its top already, so nothing was scrolled: pulling further would reload the page"
        private const val MAX_SWIPES = 5
        private const val SWIPE_GAP_MILLIS = 90L
    }
}
