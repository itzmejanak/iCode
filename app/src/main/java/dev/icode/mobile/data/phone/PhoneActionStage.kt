package dev.icode.mobile.data.phone

import dev.icode.mobile.domain.phone.CursorMotion
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneCue
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhonePoint
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Coordinates two-phase visual feedback for [AndroidPhoneControl] (docs/voice-and-phone-control.md):
 * glides the cursor to the target with a strictly bounded, cancellable arrival before firing the
 * real action, runs touch/swipe/hold effects in lockstep, reflects system keys in the Acting Bubble,
 * and hides the cursor unconditionally around every screenshot path (API 30–36 and Shizuku).
 */
internal class PhoneActionStage(
    private val currentStage: () -> PhoneStage = { PhoneService.current.value?.overlays?.stage ?: PhoneStage.None },
    private val approachTimeoutMillis: Long = APPROACH_TIMEOUT_MILLIS,
) {
    /** Glides to [at] and triggers a tap ripple or radial hold ring right before the action executes. */
    suspend fun beforeTap(at: PhonePoint, bounds: PhoneBounds?, holdMillis: Long) {
        val stage = currentStage()
        boundedApproach(stage, at, bounds)
        stage.cue(PhoneCue.Tap(at, bounds, holdMillis))
    }

    /** Glides to [from], then runs the swipe drag ribbon in lockstep with the touch stroke. */
    suspend fun beforeSwipe(from: PhonePoint, to: PhonePoint, durationMillis: Long) {
        val stage = currentStage()
        boundedApproach(stage, from, bounds = null)
        stage.cue(PhoneCue.Swipe(from, to, durationMillis))
    }

    /** Glides into [bounds] and fires a short directional drag matching an accessibility node scroll. */
    suspend fun beforeScroll(bounds: PhoneBounds, direction: PhoneDirection) {
        if (bounds.empty) return
        val (from, to) = CursorMotion.scrollStroke(bounds, direction)
        val stage = currentStage()
        boundedApproach(stage, from, bounds)
        stage.cue(PhoneCue.Swipe(from, to, SCROLL_CUE_MILLIS))
    }

    /** Glides to [bounds] and pulses field focus while text is set; never passes field text or passwords. */
    suspend fun beforeType(bounds: PhoneBounds, submit: Boolean) {
        if (bounds.empty) return
        val stage = currentStage()
        val target = PhonePoint(bounds.centerX.toFloat(), bounds.centerY.toFloat())
        boundedApproach(stage, target, bounds)
        stage.cue(PhoneCue.Type(bounds, submit))
    }

    /** Updates the Acting Bubble icon for system navigation (Back, Home, Recents, Notifications, Quick Settings). */
    fun onSystemKey(key: PhoneKey) {
        currentStage().cue(PhoneCue.SystemKey(key))
    }

    /** Softens the cursor into standby when switching screens via an app or Settings launch. */
    fun onScreenChange() {
        currentStage().cue(PhoneCue.Rest)
    }

    /** Keeps the cursor out of every screenshot (accessibility capture on all API levels + Shizuku fallback). */
    suspend fun <T> forCapture(capture: suspend () -> T): T {
        val stage = currentStage()
        stage.hideForCapture()
        return try {
            capture()
        } finally {
            withContext(NonCancellable) { stage.showAfterCapture() }
        }
    }

    private suspend fun boundedApproach(stage: PhoneStage, target: PhonePoint, bounds: PhoneBounds?) {
        withTimeoutOrNull(approachTimeoutMillis) {
            stage.approach(target, bounds)
        }
    }

    companion object {
        /** Hard ceiling so a paused Choreographer or detached window can never stall a phone action. */
        const val APPROACH_TIMEOUT_MILLIS = 350L
        const val SCROLL_CUE_MILLIS = 260L
    }
}
