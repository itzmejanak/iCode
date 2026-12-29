package dev.icode.mobile.data.phone

import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneCue
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhonePoint

/** The overlays a [PhoneService] hosts (docs/voice-and-phone-control.md): the glow and the bubble. */
interface PhoneOverlayHost {
    /** Real-time visual cursor and navigation-icon feedback for hands-off phone actions. */
    val stage: PhoneStage get() = PhoneStage.None

    /** The service goes: every overlay with it. */
    fun detach()

    /** Hidden for a screenshot so iCode's own overlays never appear in the captured image; back after. */
    suspend fun hideForCapture()

    suspend fun showAfterCapture()

    /**
     * Temporarily makes touchable iCode overlays pass touches straight through to the app underneath
     * while an injected gesture or touch executes, then restores them unconditionally.
     * When [hit] is non-null and clear of iCode's bubble, overlays skip WindowManager relayouts.
     */
    suspend fun <T> withTouchPassthrough(hit: PhoneBounds? = null, block: suspend () -> T): T = block()

    /**
     * The turn is about to act on the phone: the floating panel gives way to it — or, opened by the user
     * while the turn worked, the act waits until they close it.
     */
    suspend fun clearScreen()

    /** What the user sees once the turn's work on the phone is done, as the assistant chose. */
    fun finish(what: PhoneFinish)
}

/**
 * Narrow visual-feedback seam owned by the UI overlay host and driven by [AndroidPhoneControl]
 * through [PhoneActionStage]: data emits domain [PhoneCue] values and never imports views.
 */
interface PhoneStage {
    /** Glides the cursor to [target] and suspends until arrival (or skips immediately when reduced/hidden). */
    suspend fun approach(target: PhonePoint, bounds: PhoneBounds? = null)

    /** Emits a non-blocking visual cue (tap ripple, hold ring, swipe ribbon, type focus, system key, rest). */
    fun cue(cue: PhoneCue)

    /** Hides the cursor unconditionally before a screenshot on all Android versions (API 30–36 & Shizuku). */
    suspend fun hideForCapture()

    /** Restores cursor visibility after a screenshot completes or cancels. */
    suspend fun showAfterCapture()

    companion object {
        val None: PhoneStage = object : PhoneStage {
            override suspend fun approach(target: PhonePoint, bounds: PhoneBounds?) = Unit
            override fun cue(cue: PhoneCue) = Unit
            override suspend fun hideForCapture() = Unit
            override suspend fun showAfterCapture() = Unit
        }
    }
}
