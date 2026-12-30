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

        /** Does [act] on element [number] as it is then; throws a [PhoneException] when it is refused. [again]: a step went before it. */
        suspend fun act(number: Int, act: PhoneAct, again: Boolean): Act

        /** All that element [number] says, exact and in full; null for a password, which is not read. */
        suspend fun text(number: Int): String?

        /** Does [step] on what is in front. */
        suspend fun act(step: PhoneStep.OnScreen, again: Boolean): Act

        /** The screen as it is now. What is on it can be acted on by its number. */
        suspend fun screen(): PhoneScreen

        /** Waits until something may have changed since [screen], for [atMost] milliseconds. */
        suspend fun change(atMost: Long)

        /** Another app or page was called to the front: the steps after it are for the screen it leads to. The app that is in front there. */
        suspend fun arrived(): String

        /** The user stopped it, after [completed] of [total] steps. */
        fun interrupted(completed: Int, total: Int)
    }

    /** What was [said] of a step; [lost] tells what its field holds instead of its text; [prove] waits for its effect, more briefly when a step follows. */
    class Act(val said: String, val lost: (() -> String?)? = null, val prove: suspend (between: Boolean) -> Outcome)

    /** What came of a step on a screen that rests since [at], null when that was not waited for; [proof] is null for one that has none. */
    class Outcome(val said: String, val proof: PhoneProof?, val at: Long?)

    /** [restsAt] is null when the last step done was not waited for. */
    class Run(val report: PhoneBatchReport, val restsAt: Long?)

    /** [carry] has the texts copied before; [refusal] says why nothing may be done in an app the steps come to, null when it may. */
    suspend fun run(steps: List<PhoneStep>, phone: Phone, carry: PhoneCarry = PhoneCarry(), refusal: (app: String) -> String? = { null }): Run {
        // Every control is checked before the first is touched, but for those of a screen still to come.
        steps.takeWhile { !it.leaves }.forEach { step -> step.element?.let(phone::name) }
        checkPastes(steps, carry)
        checkPoints(steps)
        val finder = PhoneFinder(clock, phone, refusal)
        val trace = mutableListOf<String>()
        val kept = PhoneKept()
        val began = clock()
        var proven = began
        var stopped: String? = null
        var restsAt: Long? = null
        try {
            for ((index, step) in steps.withIndex()) {
                if (clock() - proven >= UNPROVEN_MILLIS || clock() - began >= LONGEST_MILLIS) { stopped = "its time was up"; break }
                val next = steps.getOrNull(index + 1)
                restsAt = null
                try {
                    if (step.presses) kept.beforeTap()?.let { throw PhoneException(it) }
                    val number = if (step is PhoneStep.OnControl) finder.control(step, first = index == 0) else step.element
                    val name = number?.let(phone::name)
                    if (number != null && opens(steps, index)) finder.opening(number)
                    fun named(said: String) = if (name == null) said else "$name: $said"
                    val done = try {
                        done(step, number, phone, finder, carry, again = index > 0, between = next != null)
                    } catch (unproven: PhoneFinder.Unproven) {
                        throw PhoneException(named(unproven.message.orEmpty()))
                    }
                    if (done.outcome.proof == PhoneProof.None) throw PhoneException(named(done.outcome.said))
                    restsAt = done.outcome.at
                    trace += named(done.outcome.said)
                    if (done.outcome.proof != null || done.lost != null) proven = clock()
                    finder.did(step, number)
                    if (step.presses) kept.tapped()
                    done.lost?.let { kept.wrote(trace.lastIndex, number ?: 0, name.orEmpty(), it) }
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

    private class Done(val outcome: Outcome, val lost: (() -> String?)? = null)

    private suspend fun done(step: PhoneStep, number: Int?, phone: Phone, finder: PhoneFinder, carry: PhoneCarry, again: Boolean, between: Boolean): Done {
        val act = when (step) {
            is PhoneStep.Until -> return Done(finder.until(step))
            is PhoneStep.ScrollTo -> return Done(finder.scroll(step))
            is PhoneStep.Pick -> return Done(finder.pick(step.option, first = !again, between))
            is PhoneStep.Choose -> return Done(finder.choose(checkNotNull(number), step.option, again, between))
            is PhoneStep.Tap -> phone.act(checkNotNull(number), PhoneAct.Tap(step.hold, step.doubleTap), again)
            is PhoneStep.Type -> phone.act(checkNotNull(number), PhoneAct.Type(step.text, step.replace, step.submit), again)
            is PhoneStep.Copy -> return Done(Outcome(copied(phone.text(checkNotNull(number)), step.name, carry), PhoneProof.Seen, null))
            is PhoneStep.Paste -> phone.act(checkNotNull(number), PhoneAct.Type(carry[step.name].orEmpty(), step.replace, step.submit), again)
            is PhoneStep.Slide -> phone.act(checkNotNull(number), PhoneAct.Progress(step.percent / 100f), again)
            is PhoneStep.Scroll -> if (number == null || step.capture) phone.act(step, again) else phone.act(number, PhoneAct.Scroll(step.direction, step.distance, step.count), again)
            is PhoneStep.OnScreen -> phone.act(step, again)
        }
        val outcome = if (!between || step.shows) act.prove(between) else Outcome(act.said, null, null)
        return Done(if (step is PhoneStep.Paste) Outcome("pasted “${step.name}”: ${outcome.said}", outcome.proof, outcome.at) else outcome, act.lost)
    }

    private fun copied(text: String?, name: String, carry: PhoneCarry): String {
        if (text == null) throw PhoneException("A password is not copied: the user types it")
        if (text.isEmpty()) throw PhoneException("There is no text in it to copy")
        carry.keep(name, text)
        return "copied ${text.length} characters as “$name”"
    }

    /** A form is not left half filled for a text that nobody copied. */
    private fun checkPastes(steps: List<PhoneStep>, carry: PhoneCarry) {
        val names = carry.names.toMutableSet()
        steps.forEach { step ->
            if (step is PhoneStep.Copy) names += step.name
            if (step is PhoneStep.Paste && step.name !in names) throw PhoneException("Nothing was copied as “${step.name}”" + if (names.isEmpty()) "" else ", only as ${names.joinToString { "“$it”" }}")
        }
    }

    /** A point is one of the picture the model saw: where the screen has moved since, something else is there. */
    private fun checkPoints(steps: List<PhoneStep>) {
        val moved = steps.indexOfFirst { it.leaves || it is PhoneStep.Scroll || it is PhoneStep.ScrollTo }
        if (moved >= 0 && steps.drop(moved).any { it is PhoneStep.OnPoint }) {
            throw PhoneException("Step ${moved + 1} moves the screen, so a point of the picture after it would be another place: look again first, in a call of its own")
        }
    }

    /** Whether the step at [index] taps what opens the list that the next one picks from. */
    private fun opens(steps: List<PhoneStep>, index: Int): Boolean =
        steps[index] is PhoneStep.Tap && steps.drop(index + 1).firstOrNull { it !is PhoneStep.Wait && it !is PhoneStep.Until } is PhoneStep.Pick

    private val PhoneStep.presses: Boolean get() = this is PhoneStep.Tap || this is PhoneStep.TapAt

    /** What it does has to be on the screen before the next step. The others leave the screen as it is, or are read back at once. */
    private val PhoneStep.shows: Boolean get() = when (this) {
        is PhoneStep.Tap, is PhoneStep.Scroll, is PhoneStep.Slide, is PhoneStep.OnPoint -> true
        is PhoneStep.Type -> submit
        is PhoneStep.TypeHere -> submit
        is PhoneStep.Paste -> submit
        else -> leaves
    }

    private val PhoneStep.leaves: Boolean get() = this is PhoneStep.Open || (this is PhoneStep.Key && key.global)

    private companion object {
        /** Since a step was last proven, and in all. */
        const val UNPROVEN_MILLIS = 12_000L
        const val LONGEST_MILLIS = 45_000L
    }
}
