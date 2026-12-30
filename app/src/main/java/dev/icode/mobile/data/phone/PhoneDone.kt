package dev.icode.mobile.data.phone

import dev.icode.mobile.domain.phone.PhoneProof
import dev.icode.mobile.domain.phone.PhoneProving
import dev.icode.mobile.domain.phone.PhoneReport
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneStepOutcome

/**
 * An act that was done: what was [said] of it, when it began and how long its effect may take; [written] for
 * a text that can be read again. A tap has a [watch] for its report, waited for up to [answerMillis], as is
 * the window that a key leads to, and [before]: the screen it was done on.
 */
internal class PhoneDone(
    val said: String,
    private val began: Long,
    private val settle: PhoneSettler.Profile,
    val written: PhoneInput.Written? = null,
    private val watch: PhoneReports.Watch? = null,
    private val answerMillis: Long = 0L,
    private val before: PhoneScreen? = null,
) {
    /** What came of it, [said] to the model, on a screen that rests since [at]. [proof] is null for an act that has none; [seen]: the screen, when it had to be looked at. */
    class Proven(val said: String, val proof: PhoneProof?, val at: Long, val seen: PhoneTree.Read? = null)

    /**
     * Waits until what it set off is on the screen, and says what shows that it arrived: a tap that was
     * reported needs no more, for any other the screen has to have changed, on a second look at the latest.
     * [between] two steps of a batch it is waited for more briefly, as the next step looks for its control itself.
     */
    suspend fun prove(between: Boolean, look: suspend () -> PhoneTree.Read): Proven {
        val profile = if (between && settle == PhoneSettler.Profile.Navigation) PhoneSettler.Profile.Action else settle
        val (at, reports) = try {
            PhoneSettler.settle(began, profile, watch, answerMillis) to watch?.reports().orEmpty()
        } finally {
            // Stopped by the user here, what they press next is theirs.
            PhoneService.current.value?.reports?.drop()
        }
        if (before == null) return Proven(said, null, at)
        var seen: PhoneTree.Read? = null
        val proof = PhoneProving.proof(reports) {
            var now = look()
            if (!PhoneProving.answered(before, now.screen)) {
                PhoneService.current.value?.let { PhoneSettler.waitForLateAnimation(it) }
                now = look()
            }
            seen = now
            PhoneProving.answered(before, now.screen)
        }
        return when {
            // What a terminal draws is not in the screen as it is read.
            proof == PhoneProof.None && seen?.screen?.hasOpaqueTerminal == true -> Proven(said, null, at, seen)
            watch == null -> Proven(if (proof == PhoneProof.None) said + UNMOVED else said, null, at, seen)
            else -> Proven(PhoneStepOutcome.Acted(said, proof, reports.firstOrNull { it.whose == PhoneReport.Whose.Another }?.name).format(), proof, at, seen)
        }
    }

    companion object {
        private const val UNMOVED = "; nothing on the screen moved"

        /** A page that zooms on a double tap makes a click of a touch some 330 ms after it. */
        const val TOUCH_ANSWER_MILLIS = 450L

        /** An app that leaves for Home is still the one in front for some 300 ms, longer on a slow phone. */
        const val WINDOW_ANSWER_MILLIS = 1_000L
    }
}
