package dev.icode.mobile.domain.phone

import kotlinx.coroutines.CancellationException

/**
 * Several steps in one call (docs/phone-control-engine.md, 5): each is done, proven, and followed by the
 * next, or the batch stops there. It stops at a step that is refused or not confirmed, when its time is
 * up, and before a button once a field written above it has lost its text. What is on the phone it knows
 * only through [Phone], so all of this can be tried without one.
 */
class PhoneEngine(private val clock: () -> Long) {
    interface Phone {
        /** What element [number] is called; throws a [PhoneException] when it is not there, or not to be touched. */
        fun name(number: Int): String

        /** Does [step] on the screen as it is then; throws a [PhoneException] when it is refused. [again]: one went before it. */
        suspend fun act(step: PhoneStep, again: Boolean): Act

        /** A key of Android's own was pressed: the steps after it are for the screen it leads to. The app that is in front there. */
        suspend fun arrived(): String

        /** The user stopped it, after [completed] of [total] steps. */
        fun interrupted(completed: Int, total: Int)
    }

    /** What was [said] of a step; [lost] tells what its field holds instead of its text; [prove] waits for its effect, more briefly when a step follows. */
    class Act(val said: String, val lost: (() -> String?)? = null, val prove: suspend (between: Boolean) -> Outcome)

    /** What came of a step on a screen that rests since [at]; [proof] is null for one that has none. */
    class Outcome(val said: String, val proof: PhoneProof?, val at: Long)

    /** [restsAt] is null when the last step done was not waited for. */
    class Run(val report: PhoneBatchReport, val restsAt: Long?)

    /** [refusal] says why nothing may be done in an app the steps come to; null when it may. */
    suspend fun run(steps: List<PhoneStep>, phone: Phone, refusal: (app: String) -> String? = { null }): Run {
        // Every control is checked before the first is touched, but for those of a screen still to come.
        steps.takeWhile { !it.leaves }.forEach { step -> step.element?.let(phone::name) }
        val trace = mutableListOf<String>()
        val kept = PhoneKept()
        val began = clock()
        var stopped: String? = null
        var restsAt: Long? = null
        try {
            for ((index, step) in steps.withIndex()) {
                if (clock() - began >= LONGEST_MILLIS) { stopped = "its time was up"; break }
                val next = steps.getOrNull(index + 1)
                restsAt = null
                try {
                    if (step is PhoneStep.Tap) kept.beforeTap()?.let { throw PhoneException(it) }
                    val name = step.element?.let(phone::name)
                    val act = phone.act(step, again = index > 0)
                    val outcome = if (next == null || step.shows) act.prove(next != null) else null
                    val said = (outcome?.said ?: act.said).let { if (name == null) it else "$name: $it" }
                    if (outcome?.proof == PhoneProof.None) throw PhoneException(said)
                    restsAt = outcome?.at
                    trace += said
                    if (step is PhoneStep.Tap) kept.tapped()
                    act.lost?.let { kept.wrote(trace.lastIndex, step.element ?: 0, name.orEmpty(), it) }
                    if (step.leaves && next != null) refusal(phone.arrived())?.let { throw PhoneException(it) }
                } catch (refused: PhoneException) {
                    stopped = "step ${index + 1}: ${(refused as? PhoneControlException)?.error?.message ?: refused.message}"
                    break
                }
            }
        } catch (cancelled: CancellationException) {
            phone.interrupted(trace.size, steps.size)
            throw cancelled
        }
        val gone = kept.atEnd(trace)
        if (gone.isNotEmpty() && stopped == null) stopped = "${gone.joinToString()} did not keep the text"
        return Run(PhoneBatchReport(trace.size - gone.size, steps.size, trace, stopped), restsAt)
    }

    /** What it does has to be on the screen before the next step. The others leave the screen as it is, or are read back at once. */
    private val PhoneStep.shows: Boolean get() = this is PhoneStep.Tap || this is PhoneStep.Scroll || (this is PhoneStep.Type && submit) || leaves

    private val PhoneStep.leaves: Boolean get() = this is PhoneStep.Key && key.global

    private companion object {
        const val LONGEST_MILLIS = 12_000L
    }
}
