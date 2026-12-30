package dev.icode.mobile.domain.phone

/**
 * Pure domain models for adaptive local phone execution batches (docs/voice-and-phone-control.md):
 * allows filling multiple visible fields or running short predictable sequences locally while
 * returning exact per-step traces and aborting immediately on unexpected UI/dialog changes.
 */
data class PhoneFieldEntry(
    val element: Int,
    val text: String,
    val replace: Boolean = true,
)

/** Which control a step is for. */
sealed interface PhoneAim {
    /** One the model has read. */
    data class Number(val number: Int) : PhoneAim

    /** One that may still come, by what it says ([PhoneWords]). */
    data class Words(val words: String) : PhoneAim
}

/** One step of several in one call. */
sealed interface PhoneStep {
    /** The number of the control it is for; null when it names none. */
    val element: Int? get() = null

    /** A step for one control. */
    sealed interface OnControl : PhoneStep {
        val aim: PhoneAim
        override val element: Int? get() = (aim as? PhoneAim.Number)?.number
    }

    /** A step for what is in front, whatever is on it. */
    sealed interface OnScreen : PhoneStep

    data class Tap(override val aim: PhoneAim, val hold: Boolean = false, val doubleTap: Boolean = false) : OnControl {
        constructor(element: Int, hold: Boolean = false, doubleTap: Boolean = false) : this(PhoneAim.Number(element), hold, doubleTap)
    }

    data class Type(override val aim: PhoneAim, val text: String, val replace: Boolean = true, val submit: Boolean = false) : OnControl {
        constructor(element: Int, text: String, replace: Boolean = true, submit: Boolean = false) : this(PhoneAim.Number(element), text, replace, submit)
    }

    /** [option] picked in the list that the control opens. */
    data class Choose(override val aim: PhoneAim, val option: String) : OnControl

    /** [option] picked in the list that the tap before opened, or else in what is in front. */
    data class Pick(val option: String) : PhoneStep

    /** All the control says, kept under [name] ([PhoneCarry]). */
    data class Copy(override val aim: PhoneAim, val name: String) : OnControl

    /** What was kept under [name], typed into the control. */
    data class Paste(override val aim: PhoneAim, val name: String, val replace: Boolean = true, val submit: Boolean = false) : OnControl

    /** A slider or a bar, set to [percent] of its way. */
    data class Slide(override val aim: PhoneAim, val percent: Int) : OnControl

    /** A step for a point of the picture that the model saw, in the screen's pixels. */
    sealed interface OnPoint : OnScreen

    data class TapAt(val x: Int, val y: Int, val hold: Boolean = false, val doubleTap: Boolean = false) : OnPoint

    /** One finger from one point to the other, after a long press of [holdMillis] if that is not 0. */
    data class Drag(val x1: Int, val y1: Int, val x2: Int, val y2: Int, val millis: Long, val holdMillis: Long = 0L) : OnPoint

    /** Two fingers around a point: [scale] over 1 zooms in, under 1 out. */
    data class Pinch(val x: Int, val y: Int, val scale: Float) : OnPoint

    /** Into the field that has the focus, or the terminal on the screen. */
    data class TypeHere(val text: String, val replace: Boolean = true, val submit: Boolean = false) : OnScreen

    /** Goes on once [words] are on the screen, and not without them. */
    data class Until(val words: String, val seconds: Int = 5) : PhoneStep

    /** Scrolls until [words] are on the screen, on to the end and then back. In the list [element], or else the one that fills most of the screen. */
    data class ScrollTo(val words: String, val direction: PhoneDirection, override val element: Int? = null) : PhoneStep

    data class Scroll(
        val direction: PhoneDirection,
        override val element: Int? = null,
        val distance: PhoneScrollDistance = PhoneScrollDistance.Medium,
        val count: Int = 1,
        /** Also tells what went by on the way. */
        val capture: Boolean = false,
    ) : OnScreen
    data class Key(val key: PhoneKey) : OnScreen
    data class Wait(val seconds: Int) : OnScreen

    /** An app, a link or a page of Settings. */
    data class Open(val request: LaunchRequest) : OnScreen
}

/** Structured outcome of a local `phone_fill` or `phone_actions` run. */
data class PhoneBatchReport(
    val completed: Int,
    val total: Int,
    val steps: List<String>,
    val stoppedReason: String? = null,
    /** True when the user interrupted execution cleanly mid-batch (#82). */
    val interrupted: Boolean = false,
    /** First unexecuted step when [interrupted] is true so resume never repeats verified steps. */
    val pendingStep: String? = null,
) {
    val aborted: Boolean get() = stoppedReason != null || interrupted

    /** Concise human/model-readable execution trace returned above the settled live screen. */
    fun format(): String {
        if (interrupted) return PhoneStepOutcome.Interrupted(steps, pendingStep).format()
        return buildString {
            append("Completed $completed/$total steps")
            if (stoppedReason != null) append(" (stopped early: $stoppedReason)")
            if (steps.isNotEmpty()) {
                append(':')
                steps.forEach { append('\n').append("- ").append(it) }
            }
        }
    }
}
