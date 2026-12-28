package dev.icode.mobile.data.phone

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import dev.icode.mobile.domain.PhoneBatchCapacity
import dev.icode.mobile.domain.phone.*
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * Guarded local execution engine for predictable multi-field form fills (`phone_fill`) and short
 * adaptive micro-sequences (`phone_actions`). Pre-checks [PhoneRefusals] on every target, executes
 * locally without redundant intermediate settles, and aborts immediately on any error, stale target,
 * window switch, or newly appeared native/web modal dialog so the LLM regains control and adapts.
 */
internal class PhoneActionBatch(
    private val own: String,
    private val gestures: PhoneGestures,
    private val nodeActions: PhoneNodeActions,
    private val input: PhoneInput,
    private val stage: PhoneActionStage,
    private val batchCapacity: () -> PhoneBatchCapacity = { PhoneBatchCapacity.Auto },
    private val audit: PhoneAuditLog? = null,
) {
    suspend fun fillFields(service: PhoneService, read: PhoneTree.Read, fields: List<PhoneFieldEntry>, tapAfter: Int?): Pair<PhoneBatchReport, Long> {
        if (fields.isEmpty()) throw PhoneException("Give at least one field to fill")
        val capacity = batchCapacity()
        if (fields.size > capacity.maxFields) {
            throw PhoneException(if (!capacity.smartBatching) "Smart Batching is off (step-by-step): fill 1 field at a time" else "Fill at most ${capacity.maxFields} fields at once")
        }
        // Pre-validate every target element against PhoneRefusals before touching the screen.
        fields.forEach { entry ->
            val el = read.screen.elements.firstOrNull { it.number == entry.element }
                ?: throw PhoneException("Screen ${read.screen.id} has no element ${entry.element}: read the screen again")
            PhoneRefusals.refusal(read.screen, el, own)?.let { throw PhoneException(it) }
        }
        val afterEl = tapAfter?.let { num ->
            val el = read.screen.elements.firstOrNull { it.number == num }
                ?: throw PhoneException("Screen ${read.screen.id} has no element $num: read the screen again")
            PhoneRefusals.refusal(read.screen, el, own)?.let { throw PhoneException(it) }
            el
        }

        val total = fields.size + if (afterEl != null) 1 else 0
        val trace = mutableListOf<String>()
        var completed = 0
        var stoppedReason: String? = null
        val startWindowChange = service.lastWindowChange
        val startWindowVersion = service.windowVersion
        val startApp = read.screen.app
        var lastStarted = SystemClock.uptimeMillis()

        for ((idx, entry) in fields.withIndex()) {
            try { coroutineContext.ensureActive() } catch (cancelled: CancellationException) { recordInterrupted("phone_fill", completed, total); throw cancelled }
            if (idx > 0) {
                surpriseReason(service, startApp, startWindowChange, startWindowVersion, checkWebDialog = false, hadDialog = false)?.let { reason ->
                    stoppedReason = "before [${entry.element}]: $reason"
                    break
                }
            }
            val el = read.screen.elements.first { it.number == entry.element }
            val node = read.nodes[el.path]?.takeIf { candidate ->
                if (!candidate.refresh()) return@takeIf false
                if (!candidate.isVisibleToUser) {
                    candidate.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                    delay(SHOW_ON_SCREEN_MS)
                    candidate.refresh()
                }
                true
            }
            if (node == null || !node.isVisibleToUser) {
                stoppedReason = "element [${entry.element}] disappeared"
                break
            }
            val live = nodeActions.liveBounds(node, el.bounds, read.screen)
            val webContext = el.inWeb || read.screen.web
            stage.beforeType(live, submit = false)
            lastStarted = SystemClock.uptimeMillis()
            val outcome = runCatching {
                input.typeIntoNode(
                    service, node, live.centerX, live.centerY,
                    PhoneAct.Type(entry.text, replace = entry.replace, submit = false),
                    inWeb = webContext, isTerminal = el.terminal, targetPackage = el.app,
                )
            }
            if (outcome.isFailure) {
                stoppedReason = "[${entry.element}] ${el.label.ifEmpty { el.role }}: ${outcome.exceptionOrNull()?.message ?: "refused"}"
                break
            }
            completed++
            trace += "[${entry.element}] ${el.label.ifEmpty { el.role }}: ok"
        }

        if (stoppedReason == null && afterEl != null) {
            val surprise = surpriseReason(service, startApp, startWindowChange, startWindowVersion, checkWebDialog = false, hadDialog = false)
            if (surprise != null) {
                stoppedReason = "before tap [${afterEl.number}]: $surprise"
            } else {
                val node = read.nodes[afterEl.path]?.takeIf { it.refresh() }
                if (node == null) {
                    stoppedReason = "element [${afterEl.number}] disappeared before tap"
                } else {
                    val live = nodeActions.liveBounds(node, afterEl.bounds, read.screen)
                    stage.beforeTap(PhonePoint(live.centerX.toFloat(), live.centerY.toFloat()), live.takeUnless { it.empty }, 0L)
                    lastStarted = SystemClock.uptimeMillis()
                    val tapped = runCatching { nodeActions.tap(service, node, live, PhoneAct.Tap(), inWeb = afterEl.inWeb, refused = REFUSED) }
                    if (tapped.isFailure) {
                        stoppedReason = "tap [${afterEl.number}]: ${tapped.exceptionOrNull()?.message ?: "refused"}"
                    } else {
                        completed++
                        trace += "[${afterEl.number}] ${afterEl.label.ifEmpty { afterEl.role }}: ${tapped.getOrThrow()}"
                    }
                }
            }
        }

        val finalProfile = when {
            afterEl != null && (afterEl.inWeb || read.screen.web) -> PhoneSettler.Profile.Navigation
            afterEl != null -> PhoneSettler.Profile.Action
            else -> PhoneSettler.Profile.Quick
        }
        val settledAt = PhoneSettler.settle(lastStarted, profile = finalProfile)
        return PhoneBatchReport(completed, total, trace, stoppedReason) to settledAt
    }

    suspend fun runSequence(
        service: PhoneService,
        read: PhoneTree.Read,
        steps: List<PhoneStep>,
        onGlobalKey: suspend (PhoneKey) -> String,
    ): Pair<PhoneBatchReport, Long> {
        if (steps.isEmpty()) throw PhoneException("Give at least one step to run")
        val capacity = batchCapacity()
        if (steps.size > capacity.maxSteps) {
            throw PhoneException(if (!capacity.smartBatching) "Smart Batching is off (step-by-step): run 1 step per call" else "Run at most ${capacity.maxSteps} steps per phone_actions call")
        }
        PhoneRefusals.refusalForScreen(read.screen, own)?.let { throw PhoneException(it) }
        steps.forEach { step ->
        val num = when (step) { is PhoneStep.Tap -> step.element; is PhoneStep.Type -> step.element; is PhoneStep.Scroll -> step.element; else -> null }
        if (num != null) {
            val el = read.screen.elements.firstOrNull { it.number == num }
                ?: throw PhoneException("Screen ${read.screen.id} has no element $num: read the screen again")
            PhoneRefusals.refusal(read.screen, el, own)?.let { throw PhoneException(it) }
        }
        }

        val trace = mutableListOf<String>()
        var completed = 0
        var stoppedReason: String? = null
        val startApp = read.screen.app
        val startWindowChange = service.lastWindowChange
        val startWindowVersion = service.windowVersion
        val initialDialog = if (read.screen.web) hasVisibleWebDialog(service.rootInActiveWindow) else false
        var lastStarted = SystemClock.uptimeMillis()
        var finalProfile = PhoneSettler.Profile.Action
        var navigatedAway = false

        for ((idx, step) in steps.withIndex()) {
            try { coroutineContext.ensureActive() } catch (cancelled: CancellationException) { recordInterrupted("phone_actions", completed, steps.size); throw cancelled }
            val moreAfter = idx < steps.lastIndex
            if (idx > 0 && navigatedAway && stepTargetsElement(step)) {
                stoppedReason = "step ${idx + 1} references an element from before navigation"
                break
            }
            val result = runCatching {
                when (step) {
                    is PhoneStep.Tap -> {
                        val el = read.screen.elements.first { it.number == step.element }
                        val node = read.nodes[el.path]?.takeIf { it.refresh() && it.isVisibleToUser }
                            ?: throw PhoneException("element [${step.element}] is no longer visible")
                        val live = nodeActions.liveBounds(node, el.bounds, read.screen)
                        stage.beforeTap(PhonePoint(live.centerX.toFloat(), live.centerY.toFloat()), live.takeUnless { it.empty }, if (step.hold) PhoneGestures.HOLD_MILLIS else 0L)
                        lastStarted = SystemClock.uptimeMillis()
                        finalProfile = if (el.inWeb || read.screen.web) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Action
                        val done = nodeActions.tap(service, node, live, PhoneAct.Tap(step.hold, step.doubleTap), inWeb = el.inWeb, refused = REFUSED)
                        "[${step.element}] ${el.label.ifEmpty { el.role }}: $done"
                    }
                    is PhoneStep.Type -> {
                        val el = read.screen.elements.first { it.number == step.element }
                        val node = read.nodes[el.path]?.takeIf { it.refresh() && it.isVisibleToUser }
                            ?: throw PhoneException("element [${step.element}] is no longer visible")
                        val live = nodeActions.liveBounds(node, el.bounds, read.screen)
                        stage.beforeType(live, step.submit)
                        lastStarted = SystemClock.uptimeMillis()
                        finalProfile = if (step.submit && (el.inWeb || read.screen.web)) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Quick
                        val done = input.typeIntoNode(
                            service, node, live.centerX, live.centerY,
                            PhoneAct.Type(step.text, step.replace, step.submit),
                            inWeb = el.inWeb || read.screen.web, isTerminal = el.terminal, targetPackage = el.app,
                        )
                        "[${step.element}] ${el.label.ifEmpty { el.role }}: $done"
                    }
                    is PhoneStep.Scroll -> {
                        lastStarted = SystemClock.uptimeMillis(); finalProfile = PhoneSettler.Profile.Action
                        if (step.element != null) {
                            val el = read.screen.elements.first { it.number == step.element }
                            val node = read.nodes[el.path]?.takeIf { it.refresh() } ?: throw PhoneException("element [${step.element}] disappeared")
                            val live = nodeActions.liveBounds(node, el.bounds, read.screen)
                            stage.beforeScroll(live, step.direction)
                            nodeActions.scroll(service, node, live, step.direction, step.distance, step.count)
                        } else {
                            val m = service.resources.displayMetrics
                            val (x1, y1, x2, y2) = PhoneSwipes.across(m.widthPixels, m.heightPixels, step.direction, step.distance)
                            val dur = PhoneSwipes.scrollDurationMillis(step.distance)
                            var done = 0
                            for (i in 0 until step.count.coerceIn(1, 5)) { if (i > 0) delay(90L); if (!gestures.drag(service, x1, y1, x2, y2, dur)) break; done++ }
                            if (done == 0) throw PhoneException(REFUSED)
                            "Scrolled ${step.direction.name.lowercase()}" + if (done > 1) " ×$done" else ""
                        }
                    }
                    is PhoneStep.Key -> {
                        lastStarted = SystemClock.uptimeMillis()
                        if (step.key.global) {
                            navigatedAway = true
                            finalProfile = PhoneSettler.Profile.Action
                            onGlobalKey(step.key)
                        } else {
                            finalProfile = if (read.screen.web && (step.key == PhoneKey.Enter || step.key == PhoneKey.Refresh)) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Quick
                            input.pressKey(service, step.key, expectedPackage = read.screen.app)
                        }
                    }
                    is PhoneStep.Wait -> {
                        val secs = step.seconds.coerceIn(1, 5)
                        delay(secs * 1_000L)
                        "Waited ${secs}s"
                    }
                }
            }
            if (result.isFailure) {
                stoppedReason = "step ${idx + 1}: ${result.exceptionOrNull()?.message ?: "failed"}"
                break
            }
            completed++
            trace += result.getOrThrow()

            if (moreAfter && !navigatedAway) {
                val mayOpenDialog = step is PhoneStep.Tap || (step is PhoneStep.Type && step.submit)
                if (mayOpenDialog) PhoneSettler.settle(lastStarted, if (read.screen.web) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Action)
                surpriseReason(service, startApp, startWindowChange, startWindowVersion, checkWebDialog = mayOpenDialog && read.screen.web, hadDialog = initialDialog)?.let { reason ->
                    stoppedReason = "after step ${idx + 1}: $reason"
                    break
                }
            }
        }
        val settledAt = PhoneSettler.settle(lastStarted, profile = finalProfile)
        return PhoneBatchReport(completed, steps.size, trace, stoppedReason) to settledAt
    }

    private fun surpriseReason(service: PhoneService, startApp: String, @Suppress("UNUSED_PARAMETER") startWindowChange: Long, startWindowVersion: Long, checkWebDialog: Boolean, hadDialog: Boolean): String? {
        val activeRoot = service.rootInActiveWindow
        val activePkg = activeRoot?.packageName?.toString().orEmpty()
        if (activePkg.isNotEmpty() && activePkg != own && startApp.isNotEmpty() && activePkg != startApp) {
            return "switched to $activePkg"
        }
        if (service.windowVersion > startWindowVersion) {
            return "unexpected dialog or window change"
        }
        if (checkWebDialog && !hadDialog && hasVisibleWebDialog(activeRoot)) {
            return "unexpected modal dialog appeared"
        }
        return null
    }

    private fun hasVisibleWebDialog(root: AccessibilityNodeInfo?, depth: Int = 0): Boolean {
        if (root == null || depth > DIALOG_SCAN_DEPTH) return false
        if (root.isVisibleToUser) {
            val cls = root.className?.toString().orEmpty()
            val role = root.extras?.getCharSequence(EXTRA_CHROME_ROLE)?.toString()?.lowercase()
                ?: root.extras?.getCharSequence(EXTRA_ROLE_DESCRIPTION)?.toString()?.lowercase()
            if (cls.contains("Dialog", ignoreCase = true) || role == "dialog" || role == "alertdialog" || role == "alert dialog") {
                val r = Rect().also(root::getBoundsInScreen)
                if (!r.isEmpty) return true
            }
        }
        for (i in 0 until root.childCount) {
            if (hasVisibleWebDialog(root.getChild(i), depth + 1)) return true
        }
        return false
    }

    private fun stepTargetsElement(step: PhoneStep): Boolean =
        step is PhoneStep.Tap || step is PhoneStep.Type || (step is PhoneStep.Scroll && step.element != null)

    private fun recordInterrupted(tool: String, completed: Int, total: Int) {
        if (completed > 0) audit?.record(ControlLayer.Ui, tool, "$completed/$total verified", ControlTier.Notify, VerificationClass.ScreenDelta, "interrupted", PhoneErrorCode.USER_INTERRUPTED.wire)
    }
    private companion object {
        const val DIALOG_SCAN_DEPTH = 28
        const val SHOW_ON_SCREEN_MS = 120L
        const val EXTRA_CHROME_ROLE = "AccessibilityNodeInfo.chromeRole"
        const val EXTRA_ROLE_DESCRIPTION = "AccessibilityNodeInfo.roleDescription"
        const val REFUSED = "Android refused that action: hand this step to the user with phone_hand_over"
    }
}
