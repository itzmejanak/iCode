package dev.icode.mobile.data.phone

import android.os.SystemClock
import dev.icode.mobile.domain.PhoneBatchCapacity
import dev.icode.mobile.domain.phone.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Several steps in one call: a form filled (`phone_fill`) or a short sequence (`phone_actions`). Each step
 * is the act the model could ask for alone ([PhoneElementActs], [PhoneScreenActs]); in which order, and
 * when to stop, is for [PhoneEngine] to say.
 */
internal class PhoneActionBatch(
    private val targets: PhoneTargets,
    private val onElement: PhoneElementActs,
    private val onScreen: PhoneScreenActs,
    /** The screen as it is now. */
    private val look: suspend () -> PhoneTree.Read,
    private val open: suspend (LaunchRequest) -> LaunchResult,
    /** Scrolls on from the screen given, and tells what went by on the way; then the screen it rests on, and since when. */
    private val sweep: suspend (PhoneTree.Read, PhoneStep.Scroll) -> Sweep,
    private val batchCapacity: () -> PhoneBatchCapacity = { PhoneBatchCapacity.Auto },
    private val audit: PhoneAuditLog? = null,
) {
    class Sweep(val said: String, val screen: PhoneTree.Read, val at: Long)

    private val engine = PhoneEngine(SystemClock::uptimeMillis)

    suspend fun fillFields(service: PhoneService, read: PhoneTree.Read, fields: List<PhoneFieldEntry>, tapAfter: Int?): Pair<PhoneBatchReport, Long> {
        if (fields.isEmpty()) throw PhoneException("Give at least one field to fill")
        val capacity = batchCapacity()
        if (fields.size > capacity.maxFields) {
            throw PhoneException(if (!capacity.smartBatching) "Smart Batching is off (step-by-step): fill 1 field at a time" else "Fill at most ${capacity.maxFields} fields at once")
        }
        val steps = fields.map { PhoneStep.Type(it.element, it.text, it.replace) } + listOfNotNull(tapAfter?.let { PhoneStep.Tap(it) })
        return run("phone_fill", service, read, steps)
    }

    suspend fun runSequence(service: PhoneService, read: PhoneTree.Read, steps: List<PhoneStep>, carry: PhoneCarry, refusal: (app: String) -> String?): Pair<PhoneBatchReport, Long> {
        if (steps.isEmpty()) throw PhoneException("Give at least one step to run")
        val capacity = batchCapacity()
        if (steps.size > capacity.most) {
            throw PhoneException(if (!capacity.smartBatching) "Smart Batching is off (step-by-step): run 1 step per call" else "Run at most ${capacity.most} steps per call")
        }
        return run("phone_actions", service, read, steps, carry, refusal)
    }

    private suspend fun run(tool: String, service: PhoneService, read: PhoneTree.Read, steps: List<PhoneStep>, carry: PhoneCarry = PhoneCarry(), refusal: (app: String) -> String? = { null }): Pair<PhoneBatchReport, Long> {
        val began = SystemClock.uptimeMillis()
        val run = engine.run(steps, OnPhone(tool, service, read), carry, refusal)
        return run.report to (run.restsAt ?: PhoneSettler.settle(began, PhoneSettler.Profile.Quick))
    }

    /** The phone for one batch, seen from the screen the model [read], or, for a control the model has not seen, from the last one looked at here. */
    private inner class OnPhone(private val tool: String, private val service: PhoneService, private var read: PhoneTree.Read) : PhoneEngine.Phone {
        private var seen: PhoneTree.Read = read

        private fun reading(number: Int) = if (read.screen.element(number) == null) seen else read

        override fun name(number: Int): String = targets.known(reading(number), number).let { "[$number] ${it.label.ifEmpty { it.role }}" }

        override suspend fun act(number: Int, act: PhoneAct, again: Boolean) = onElement.act(service, reading(number), number, act, again).told()

        override suspend fun text(number: Int): String? {
            val target = targets.find(service, reading(number), number, touch = false, again = true)
            val said = saidBy(target.node)
            if (said == null || !target.element.inWeb || !PhoneTyping.cut(said)) return said
            return onElement.whole(service, target, said) ?: throw PhoneException("The browser shows only the beginning of this text, so it was not copied")
        }

        override suspend fun act(step: PhoneStep.OnScreen, again: Boolean): PhoneEngine.Act = when (step) {
            is PhoneStep.Scroll -> if (step.capture) {
                val swept = sweep(step.element?.let(::reading) ?: seen, step).also { seen = it.screen }
                PhoneEngine.Act(swept.said) { PhoneEngine.Outcome(swept.said, null, swept.at) }
            } else {
                onScreen.scroll(service, seen, step.direction, step.distance, step.count).told()
            }
            is PhoneStep.TapAt -> onScreen.tap(service, read, step.x, step.y, step.hold, step.doubleTap).told()
            is PhoneStep.Drag -> onScreen.drag(service, read, step.x1, step.y1, step.x2, step.y2, step.millis, step.holdMillis).told()
            is PhoneStep.Pinch -> onScreen.pinch(service, read, step.x, step.y, step.scale).told()
            is PhoneStep.TypeHere -> onScreen.type(service, seen, PhoneAct.Type(step.text, step.replace, step.submit)).told()
            is PhoneStep.Key -> onScreen.key(service, seen, step.key).told()
            is PhoneStep.Wait -> {
                val seconds = step.seconds.coerceIn(1, MAX_WAIT_SECONDS)
                delay(seconds * 1_000L)
                PhoneDone("Waited ${seconds}s", SystemClock.uptimeMillis(), PhoneSettler.Profile.Quick).told()
            }
            is PhoneStep.Open -> {
                val began = SystemClock.uptimeMillis()
                val opened = open(step.request)
                PhoneEngine.Act(opened.summary) {
                    val at = PhoneSettler.settle(began, PhoneSettler.Profile.Navigation)
                    PhoneEngine.Outcome(opened.note?.let { "${opened.summary}. $it" } ?: opened.summary, if (opened.verified) PhoneProof.Seen else PhoneProof.None.takeIf { opened.chooserRequired }, at)
                }
            }
        }

        private fun PhoneDone.told() = PhoneEngine.Act(said, written?.let { it::lost }) { between -> prove(between, look).let { PhoneEngine.Outcome(it.said, it.proof, it.at) } }

        override suspend fun screen(): PhoneScreen = look().also { seen = it }.screen

        /** A page that is being drawn changes without rest, and one look takes some 25 ms. */
        override suspend fun change(atMost: Long) {
            delay(minOf(atMost, REST_MILLIS))
            withTimeoutOrNull((atMost - REST_MILLIS).coerceIn(0L, POLL_MILLIS)) { service.eventTicks.first { it >= seen.at } }
        }

        override suspend fun arrived(): String = look().also { read = it; seen = it }.screen.app

        override fun interrupted(completed: Int, total: Int) {
            if (completed > 0) audit?.record(ControlLayer.Ui, tool, "$completed/$total verified", ControlTier.Notify, VerificationClass.ScreenDelta, "interrupted", PhoneErrorCode.USER_INTERRUPTED.wire)
        }
    }

    private companion object {
        const val MAX_WAIT_SECONDS = 5
        const val REST_MILLIS = 60L
        const val POLL_MILLIS = 250L
    }
}
