package dev.icode.mobile.data.phone

import android.os.SystemClock
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhonePoint
import dev.icode.mobile.domain.phone.PhoneProof
import dev.icode.mobile.domain.phone.PhoneProving
import dev.icode.mobile.domain.phone.PhoneReport
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneScrollDistance
import dev.icode.mobile.domain.phone.PhoneStepOutcome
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
    /**
     * What was [said] of it, when it began and how long its effect may take; [written] for a text that can be
     * read again. A tap has a [watch] for its report, waited for up to [answerMillis], and [before]: the screen it was done on.
     */
    class Done(
        val said: String,
        val began: Long,
        val settle: PhoneSettler.Profile,
        val written: PhoneInput.Written? = null,
        val watch: PhoneReports.Watch? = null,
        val answerMillis: Long = 0L,
        val before: PhoneScreen? = null,
    )

    /** What came of an act, [said] to the model, on a screen that rests since [at]. [proof] is null for an act that has none; [seen]: the screen, when it had to be looked at. */
    class Proven(val said: String, val proof: PhoneProof?, val at: Long, val seen: PhoneTree.Read? = null)

    suspend fun act(service: PhoneService, read: PhoneTree.Read, number: Int, act: PhoneAct, again: Boolean): Done {
        val was = targets.known(read, number)
        val web = was.inWeb || read.screen.web
        val touch = act is PhoneAct.Tap && (act.doubleTap || (was.inWeb && (act.hold || !PhoneTarget.told(was))))
        var target = targets.find(service, read, number, touch, again)
        val box = target.element.bounds
        return when (act) {
            is PhoneAct.Tap -> {
                val at = PhoneTarget.point(target.element, target.screen) ?: PhonePoint(box.centerX.toFloat(), box.centerY.toFloat())
                stage.beforeTap(at, box.takeUnless { it.empty }, if (act.hold) PhoneGestures.HOLD_MILLIS else 0L)
                // The cursor takes its time, and the page does not wait for it.
                if (touch && target.moved()) target = targets.find(service, read, number, touch, again = true)
                val watch = service.reports.watch(target.node)
                val began = SystemClock.uptimeMillis()
                val said = try {
                    nodeActions.tap(service, target.node, PhoneTarget.point(target.element, target.screen), act, byTouch = touch, refused = REFUSED)
                } catch (failed: Throwable) {
                    service.reports.drop()
                    throw failed
                }
                val profile = if (web) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Action
                Done(said, began, profile, watch = watch, answerMillis = if (touch) TOUCH_ANSWER_MILLIS else profile.startWindowMillis, before = target.screen)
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
                Done(nodeActions.scroll(service, target.node, box, act.direction, act.distance, act.count, was.inWeb), began, PhoneSettler.Profile.Action, before = target.screen)
            }
            is PhoneAct.Progress -> {
                val (x, y) = PhoneSwipes.sliderPoint(box, act.fraction)
                stage.beforeTap(PhonePoint(x.toFloat(), y.toFloat()), box.takeUnless { it.empty }, 0L)
                val began = SystemClock.uptimeMillis()
                Done(nodeActions.progress(service, target.node, box, act.fraction, refused = REFUSED), began, PhoneSettler.Profile.Action)
            }
        }
    }

    /**
     * Waits until what [done] set off is on the screen, and says what shows that it arrived: a tap that was
     * reported needs no more, for any other the screen has to have changed, on a second look at the latest.
     * [between] two steps of a batch it is waited for more briefly, as the next step looks for its control itself.
     */
    suspend fun prove(done: Done, between: Boolean, read: suspend () -> PhoneTree.Read): Proven {
        val profile = if (between && done.settle == PhoneSettler.Profile.Navigation) PhoneSettler.Profile.Action else done.settle
        val (at, reports) = try {
            PhoneSettler.settle(done.began, profile, done.watch, done.answerMillis) to done.watch?.reports().orEmpty()
        } finally {
            // Stopped by the user here, what they press next is theirs.
            PhoneService.current.value?.reports?.drop()
        }
        if (done.before == null) return Proven(done.said, null, at)
        var seen: PhoneTree.Read? = null
        val proof = PhoneProving.proof(reports) {
            var now = read()
            if (!PhoneProving.answered(done.before, now.screen)) {
                PhoneService.current.value?.let { PhoneSettler.waitForLateAnimation(it) }
                now = read()
            }
            seen = now
            PhoneProving.answered(done.before, now.screen)
        }
        return when {
            // What a terminal draws is not in the screen as it is read.
            proof == PhoneProof.None && seen?.screen?.hasOpaqueTerminal == true -> Proven(done.said, null, at, seen)
            done.watch == null -> Proven(if (proof == PhoneProof.None) done.said + UNMOVED else done.said, null, at, seen)
            else -> Proven(PhoneStepOutcome.Acted(done.said, proof, reports.firstOrNull { it.whose == PhoneReport.Whose.Another }?.name).format(), proof, at, seen)
        }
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
        return Done("Scrolled the screen ${direction.name.lowercase()}$how", began, PhoneSettler.Profile.Action, before = read?.screen)
    }

    companion object {
        const val REFUSED = "Android refused that action: hand this step to the user with phone_hand_over"
        const val AT_TOP = "It is at its top already, so nothing was scrolled: pulling further would reload the page"
        private const val UNMOVED = "; nothing on the screen moved"
        private const val MAX_SWIPES = 5

        /** A page that zooms on a double tap makes a click of a touch some 330 ms after it. */
        private const val TOUCH_ANSWER_MILLIS = 450L
        private const val SWIPE_GAP_MILLIS = 90L
    }
}
