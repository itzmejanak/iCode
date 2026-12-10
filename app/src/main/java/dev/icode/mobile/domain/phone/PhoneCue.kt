package dev.icode.mobile.domain.phone

/** A point on the phone's display, in raw screen pixels. */
data class PhonePoint(val x: Float, val y: Float)

/**
 * What the assistant visually communicates on screen while operating the phone
 * (docs/voice-and-phone-control.md): pure geometry and intent, never raw text or passwords.
 */
sealed interface PhoneCue {
    /** Cursor glides to [target] (optionally hinting at [bounds]) before an action executes. */
    data class Approach(val target: PhonePoint, val bounds: PhoneBounds? = null) : PhoneCue

    /** Contact at [at]: a quick tap ripple, or a radial hold ring over [holdMillis] when holding. */
    data class Tap(val at: PhonePoint, val bounds: PhoneBounds? = null, val holdMillis: Long = 0L) : PhoneCue

    /** Drag from [from] to [to] over [durationMillis] in lockstep with a swipe or scroll. */
    data class Swipe(val from: PhonePoint, val to: PhonePoint, val durationMillis: Long) : PhoneCue

    /** Focus and typing pulse on the targeted input field [bounds]; never carries field text. */
    data class Type(val bounds: PhoneBounds, val submit: Boolean = false) : PhoneCue

    /** Android navigation key pressed: reflected inside the existing Acting Bubble icon, never a toast. */
    data class SystemKey(val key: PhoneKey) : PhoneCue

    /** Soften cursor into resting standby between actions (e.g. while launching an app or thinking). */
    data object Rest : PhoneCue
}
