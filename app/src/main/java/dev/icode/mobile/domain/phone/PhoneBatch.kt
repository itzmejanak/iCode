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

/** One step inside an adaptive guarded micro-sequence (`phone_actions`). */
sealed interface PhoneStep {
    /** The control it is for; null when it names none. */
    val element: Int? get() = null

    data class Tap(override val element: Int, val hold: Boolean = false, val doubleTap: Boolean = false) : PhoneStep
    data class Type(override val element: Int, val text: String, val replace: Boolean = true, val submit: Boolean = false) : PhoneStep
    data class Scroll(
        val direction: PhoneDirection,
        override val element: Int? = null,
        val distance: PhoneScrollDistance = PhoneScrollDistance.Medium,
        val count: Int = 1,
    ) : PhoneStep
    data class Key(val key: PhoneKey) : PhoneStep
    data class Wait(val seconds: Int) : PhoneStep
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
