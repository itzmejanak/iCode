package dev.icode.mobile.data.phone

import android.os.SystemClock
import dev.icode.mobile.domain.PhoneBatchCapacity
import dev.icode.mobile.domain.phone.*
import kotlinx.coroutines.delay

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
    private val batchCapacity: () -> PhoneBatchCapacity = { PhoneBatchCapacity.Auto },
    private val audit: PhoneAuditLog? = null,
) {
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

    suspend fun runSequence(service: PhoneService, read: PhoneTree.Read, steps: List<PhoneStep>, refusal: (app: String) -> String?): Pair<PhoneBatchReport, Long> {
        if (steps.isEmpty()) throw PhoneException("Give at least one step to run")
        val capacity = batchCapacity()
        if (steps.size > capacity.maxSteps) {
            throw PhoneException(if (!capacity.smartBatching) "Smart Batching is off (step-by-step): run 1 step per call" else "Run at most ${capacity.maxSteps} steps per phone_actions call")
        }
        return run("phone_actions", service, read, steps, refusal)
    }

    private suspend fun run(tool: String, service: PhoneService, read: PhoneTree.Read, steps: List<PhoneStep>, refusal: (app: String) -> String? = { null }): Pair<PhoneBatchReport, Long> {
        val began = SystemClock.uptimeMillis()
        val run = engine.run(steps, OnPhone(tool, service, read), refusal)
        return run.report to (run.restsAt ?: PhoneSettler.settle(began, PhoneSettler.Profile.Quick))
    }

    /** The phone for one batch, seen from the screen the model [read]. */
    private inner class OnPhone(private val tool: String, private val service: PhoneService, private var read: PhoneTree.Read) : PhoneEngine.Phone {
        override fun name(number: Int): String = targets.known(read, number).let { "[$number] ${it.label.ifEmpty { it.role }}" }

        override suspend fun act(step: PhoneStep, again: Boolean): PhoneEngine.Act {
            val done = when (step) {
                is PhoneStep.Tap -> onElement.act(service, read, step.element, PhoneAct.Tap(step.hold, step.doubleTap), again)
                is PhoneStep.Type -> onElement.act(service, read, step.element, PhoneAct.Type(step.text, step.replace, step.submit), again)
                is PhoneStep.Scroll -> step.element?.let { onElement.act(service, read, it, PhoneAct.Scroll(step.direction, step.distance, step.count), again) }
                    ?: onScreen.scroll(service, read, step.direction, step.distance, step.count)
                is PhoneStep.Key -> onScreen.key(service, read, step.key)
                is PhoneStep.Wait -> {
                    val seconds = step.seconds.coerceIn(1, MAX_WAIT_SECONDS)
                    delay(seconds * 1_000L)
                    PhoneDone("Waited ${seconds}s", SystemClock.uptimeMillis(), PhoneSettler.Profile.Quick)
                }
            }
            return PhoneEngine.Act(done.said, done.written?.let { it::lost }) { between -> done.prove(between, look).let { PhoneEngine.Outcome(it.said, it.proof, it.at) } }
        }

        override suspend fun arrived(): String = look().also { read = it }.screen.app

        override fun interrupted(completed: Int, total: Int) {
            if (completed > 0) audit?.record(ControlLayer.Ui, tool, "$completed/$total verified", ControlTier.Notify, VerificationClass.ScreenDelta, "interrupted", PhoneErrorCode.USER_INTERRUPTED.wire)
        }
    }

    private companion object {
        const val MAX_WAIT_SECONDS = 5
    }
}
