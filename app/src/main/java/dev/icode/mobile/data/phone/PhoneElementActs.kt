package dev.icode.mobile.data.phone

import android.os.SystemClock
import dev.icode.mobile.domain.phone.PhoneAbility
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhonePoint
import dev.icode.mobile.domain.phone.PhoneSwipes
import dev.icode.mobile.domain.phone.PhoneTarget

/**
 * One act on a control, the same whether the model asks for it alone or as a step of a batch: the
 * control is found where it is now, the cursor goes there, and it is done.
 */
internal class PhoneElementActs(
    private val targets: PhoneTargets,
    private val gestures: PhoneGestures,
    private val nodeActions: PhoneNodeActions,
    private val input: PhoneInput,
    private val stage: PhoneActionStage,
) {
    suspend fun act(service: PhoneService, read: PhoneTree.Read, number: Int, act: PhoneAct, again: Boolean): PhoneDone {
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
                PhoneDone(said, began, profile, watch = watch, answerMillis = if (touch) PhoneDone.TOUCH_ANSWER_MILLIS else profile.startWindowMillis, before = target.screen)
            }
            is PhoneAct.Type -> {
                stage.beforeType(box, act.submit)
                val began = SystemClock.uptimeMillis()
                val typed = input.typeInto(service, target.node, act, inWeb = web, at = PhoneTarget.point(target.element, target.screen), isTerminal = was.terminal, targetPackage = was.app)
                val settle = if (!act.submit) PhoneSettler.Profile.Quick else if (web) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Action
                PhoneDone(typed.said, began, settle, typed.written)
            }
            is PhoneAct.Scroll -> {
                stage.beforeScroll(box, act.direction)
                val began = SystemClock.uptimeMillis()
                PhoneDone(nodeActions.scroll(service, target.node, box, act.direction, act.distance, act.count, was.inWeb), began, PhoneSettler.Profile.Action, before = target.screen)
            }
            is PhoneAct.Progress -> {
                val (x, y) = PhoneSwipes.sliderPoint(box, act.fraction)
                stage.beforeTap(PhonePoint(x.toFloat(), y.toFloat()), box.takeUnless { it.empty }, 0L)
                val began = SystemClock.uptimeMillis()
                PhoneDone(nodeActions.progress(service, target.node, box, act.fraction, refused = REFUSED), began, PhoneSettler.Profile.Action)
            }
        }
    }

    /** All that a page's field holds that shows [part] of it; null when that cannot be had. */
    suspend fun whole(service: PhoneService, target: PhoneTargets.Target, part: String): String? =
        if (PhoneAbility.Type in target.element.abilities) input.whole(service, target.node, PhoneTarget.point(target.element, target.screen), part) else null

    companion object {
        const val REFUSED = "Android refused that action: hand this step to the user with phone_hand_over"
    }
}
