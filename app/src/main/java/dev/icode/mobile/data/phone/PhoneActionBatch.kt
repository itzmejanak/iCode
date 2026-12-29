package dev.icode.mobile.data.phone

import android.os.SystemClock
import dev.icode.mobile.domain.PhoneBatchCapacity
import dev.icode.mobile.domain.phone.*
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * Several steps in one call: a form filled (`phone_fill`) or a short sequence (`phone_actions`). Each step
 * is the act the model could ask for alone ([PhoneElementActs]), its control found again first. The batch
 * stops at the first step that fails, at another app or a dialog the model has not seen, and before a
 * button when a field written above it has lost its text.
 */
internal class PhoneActionBatch(
    private val own: String,
    private val targets: PhoneTargets,
    private val acts: PhoneElementActs,
    private val input: PhoneInput,
    /** The screen as it is now. */
    private val look: suspend () -> PhoneTree.Read,
    private val batchCapacity: () -> PhoneBatchCapacity = { PhoneBatchCapacity.Auto },
    private val audit: PhoneAuditLog? = null,
) {
    suspend fun fillFields(service: PhoneService, read: PhoneTree.Read, fields: List<PhoneFieldEntry>, tapAfter: Int?): Pair<PhoneBatchReport, Long> {
        if (fields.isEmpty()) throw PhoneException("Give at least one field to fill")
        val capacity = batchCapacity()
        if (fields.size > capacity.maxFields) {
            throw PhoneException(if (!capacity.smartBatching) "Smart Batching is off (step-by-step): fill 1 field at a time" else "Fill at most ${capacity.maxFields} fields at once")
        }
        val steps = fields.map { PhoneStep.Type(it.element, it.text, it.replace) } + listOfNotNull(tapAfter?.let { PhoneStep.Tap(it) })
        return run("phone_fill", service, read, steps) { error("A form has no keys") }
    }

    suspend fun runSequence(service: PhoneService, read: PhoneTree.Read, steps: List<PhoneStep>, onGlobalKey: suspend (PhoneKey) -> String): Pair<PhoneBatchReport, Long> {
        if (steps.isEmpty()) throw PhoneException("Give at least one step to run")
        val capacity = batchCapacity()
        if (steps.size > capacity.maxSteps) {
            throw PhoneException(if (!capacity.smartBatching) "Smart Batching is off (step-by-step): run 1 step per call" else "Run at most ${capacity.maxSteps} steps per phone_actions call")
        }
        PhoneRefusals.refusalForScreen(read.screen, own)?.let { throw PhoneException(it) }
        return run("phone_actions", service, read, steps, onGlobalKey)
    }

    private suspend fun run(tool: String, service: PhoneService, read: PhoneTree.Read, steps: List<PhoneStep>, onGlobalKey: suspend (PhoneKey) -> String): Pair<PhoneBatchReport, Long> {
        // Every control is checked before the first is touched.
        steps.forEach { step -> element(step)?.let { targets.known(read, it) } }
        val trace = mutableListOf<String>()
        val kept = PhoneKept()
        var stopped: String? = null
        val began = SystemClock.uptimeMillis()
        val windows = service.windowVersion
        val hadDialog = read.screen.web && PhoneBatchGuards.hasVisibleWebDialog(service.rootInActiveWindow)
        var rests = 0L
        var left = false

        for ((index, step) in steps.withIndex()) {
            try { coroutineContext.ensureActive() } catch (cancelled: CancellationException) { recordInterrupted(tool, trace.size, steps.size); throw cancelled }
            if (PhoneBatchGuards.isDeadlineExceeded(began)) { stopped = "batch deadline exceeded"; break }
            if (left && element(step) != null) { stopped = "step ${index + 1} references an element from before navigation"; break }
            val change = service.snapshotVersion
            val done = try {
                if (step is PhoneStep.Tap) kept.beforeTap()?.let { throw PhoneException(it) }
                one(service, read, step, again = index > 0, onGlobalKey)
            } catch (refused: PhoneException) {
                stopped = "step ${index + 1}: ${(refused as? PhoneControlException)?.error?.message ?: refused.message}"
                break
            }
            val next = steps.getOrNull(index + 1)
            val name = element(step)?.let { n -> targets.known(read, n).let { "[$n] ${it.label.ifEmpty { it.role }}" } }
            val opens = step is PhoneStep.Tap || (step is PhoneStep.Type && step.submit)
            val proven = if (next == null || opens || step is PhoneStep.Scroll) acts.prove(done, between = next != null, look) else null
            val said = (proven?.said ?: done.said).let { if (name == null) it else "$name: $it" }
            rests = proven?.at ?: rests
            if (proven?.proof == PhoneProof.None) { stopped = "step ${index + 1}: $said"; break }
            trace += said
            if (step is PhoneStep.Tap) kept.tapped()
            done.written?.let { kept.wrote(trace.lastIndex, name.orEmpty(), it::lost) }
            left = left || (step is PhoneStep.Key && step.key.global)

            if (next == null || left) continue
            // A step on an element finds out itself whether something came in front of it.
            PhoneBatchGuards.surpriseReason(
                service, own, read.screen.app, startWindowVersion = if (element(next) == null) windows else Long.MAX_VALUE,
                checkWebDialog = opens && read.screen.web, hadDialog = hadDialog, snapshotChanged = service.snapshotVersion > change,
            )?.let { stopped = "after step ${index + 1}: $it" }
            if (stopped != null) break
        }
        // Stopped on the way, the last step done was not waited for yet.
        val settledAt = if (trace.size == steps.size) rests else PhoneSettler.settle(began, PhoneSettler.Profile.Quick)
        val gone = kept.atEnd(trace)
        if (gone.isNotEmpty() && stopped == null) stopped = "${gone.joinToString()} did not keep the text"
        return PhoneBatchReport(trace.size - gone.size, steps.size, trace, stopped) to settledAt
    }

    private suspend fun one(service: PhoneService, read: PhoneTree.Read, step: PhoneStep, again: Boolean, onGlobalKey: suspend (PhoneKey) -> String): PhoneElementActs.Done {
        fun now() = SystemClock.uptimeMillis()
        return when (step) {
            is PhoneStep.Tap -> acts.act(service, read, step.element, PhoneAct.Tap(step.hold, step.doubleTap), again)
            is PhoneStep.Type -> acts.act(service, read, step.element, PhoneAct.Type(step.text, step.replace, step.submit), again)
            is PhoneStep.Scroll -> step.element?.let { acts.act(service, read, it, PhoneAct.Scroll(step.direction, step.distance, step.count), again) }
                ?: acts.scrollScreen(service, if (again) look() else read, step.direction, step.distance, step.count)
            is PhoneStep.Key -> {
                val began = now()
                if (step.key.global) {
                    PhoneElementActs.Done(onGlobalKey(step.key), began, PhoneSettler.Profile.Action)
                } else {
                    val goes = read.screen.web && (step.key == PhoneKey.Enter || step.key == PhoneKey.Refresh)
                    PhoneElementActs.Done(input.pressKey(service, step.key, expectedPackage = read.screen.app), began, if (goes) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Quick)
                }
            }
            is PhoneStep.Wait -> {
                val seconds = step.seconds.coerceIn(1, 5)
                delay(seconds * 1_000L)
                PhoneElementActs.Done("Waited ${seconds}s", now(), PhoneSettler.Profile.Quick)
            }
        }
    }

    private fun element(step: PhoneStep): Int? = when (step) {
        is PhoneStep.Tap -> step.element
        is PhoneStep.Type -> step.element
        is PhoneStep.Scroll -> step.element
        else -> null
    }

    private fun recordInterrupted(tool: String, completed: Int, total: Int) {
        if (completed > 0) audit?.record(ControlLayer.Ui, tool, "$completed/$total verified", ControlTier.Notify, VerificationClass.ScreenDelta, "interrupted", PhoneErrorCode.USER_INTERRUPTED.wire)
    }
}
