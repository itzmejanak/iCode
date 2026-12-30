package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.LarpCodeEgressMode
import dev.icode.mobile.domain.LarpCodeEgressState
import dev.icode.mobile.domain.LarpCodeNetworkState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Source-of-truth recovery observer for LarpCode's `provider.free-limit` refusals.
 * Never forces `POST /_larpcode/egress/rotate` or duplicates LarpCode's own `autoReset` `"continue"`
 * prompts; instead, reads live settings/egress state to wait for LarpCode's recovery wave or an
 * already-in-flight legacy rotation, surfacing accurate tunnel failures if recovery cannot finish.
 */
internal object LarpCodeAutoRetry {
    const val MAX_RECOVERY_WAVES = 3
    const val MAX_DIRECT_AUTO_RESET_WAVES = 1
    const val ROTATION_WAIT_TIMEOUT_MS = 90_000L
    const val AUTO_RESUME_SETTLE_TIMEOUT_MS = 15_000L
    const val FAILED_EGRESS_GRACE_MS = 4_000L
    const val POLL_INTERVAL_MS = 1_000L
    const val SETTLE_DELAY_MS = 500L
    private const val BASE = "/api/larpcode/larpcode"

    sealed interface RecoveryPlan {
        data class WaitForServerAutoResume(val egress: LarpCodeEgressState, val stepLabel: String) : RecoveryPlan
        data class WaitForInFlightRotationThenPrompt(val egress: LarpCodeEgressState, val stepLabel: String) : RecoveryPlan
        data class FailNow(val message: String) : RecoveryPlan
    }

    fun isFreeLimitError(errorType: String?, message: String?): Boolean {
        if (errorType == "provider.free-limit" || errorType == "provider.shared-pool-limit") return true
        val lower = message?.lowercase() ?: return false
        return "shared free pool" in lower || "freeusagelimiterror" in lower || "free usage limit reached" in lower
    }

    fun formatFailureMessage(providerError: String, egress: LarpCodeEgressState?): String {
        val base = providerError.trim().ifBlank { "LarpCode turn failed" }
        if (egress == null) return base
        if (egress.phase == "failed" && !egress.error.isNullOrBlank()) {
            val detail = LarpCodeNetworkState(egressState = egress, error = egress.error).humanError()
            if (!detail.isNullOrBlank() && !base.contains(detail, ignoreCase = true)) {
                return "$base ($detail)"
            }
        }
        if (egress.phase == "off" && egress.mode != LarpCodeEgressMode.Direct) {
            return "$base (${egress.mode.label} tunnel is off)"
        }
        return base
    }

    fun stepLabelForEgress(
        egress: LarpCodeEgressState,
        hadRotation: Boolean,
        serverResumes: Boolean = false,
    ): String? = when {
        egress.phase == "rotating" ->
            egress.step?.takeIf { it.isNotBlank() }?.let { if (it.endsWith("…")) it else "$it…" } ?: "Rotating WARP IP…"
        egress.phase == "starting" ->
            egress.step?.takeIf { it.isNotBlank() }?.let { if (it.endsWith("…")) it else "$it…" } ?: "Starting WARP…"
        egress.phase == "failed" -> "WARP rotation failed"
        egress.isReady && hadRotation ->
            if (serverResumes) "WARP IP rotated · resuming…" else "WARP IP rotated · retrying…"
        else -> null
    }

    suspend fun currentExitIp(client: AgentdClient, endpoint: AgentdEndpoint): String? =
        try {
            val raw = client.getJson(endpoint, "$BASE/egress")
            LarpCodeNetworkClient.parseEgress(raw.obj("state") ?: raw, LarpCodeEgressMode.Direct).exitIp
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }

    /** Decides how to handle a `session.execution.failed` event strictly from LarpCode's live state. */
    suspend fun planRecovery(
        client: AgentdClient,
        endpoint: AgentdEndpoint,
        errorType: String?,
        errorMessage: String,
        previousExitIp: String?,
        sawEgressRotating: Boolean,
        recoveryWave: Int,
        onEgressUpdated: ((LarpCodeEgressState) -> Unit)? = null,
    ): RecoveryPlan {
        if (!isFreeLimitError(errorType, errorMessage)) return RecoveryPlan.FailNow(errorMessage)
        val rawSettings = try {
            client.getJson(endpoint, "$BASE/settings")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return RecoveryPlan.FailNow(errorMessage)
        }
        val net = LarpCodeNetworkClient.parseSettingsPayload(rawSettings)
        onEgressUpdated?.invoke(net.egressState)
        if (net.settings.autoReset) {
            val canRotate = net.settings.egress != LarpCodeEgressMode.Direct &&
                net.settings.autoRotate &&
                net.egressState.phase != "failed" &&
                net.egressState.phase != "off"
            val maxWaves = if (canRotate) MAX_RECOVERY_WAVES else MAX_DIRECT_AUTO_RESET_WAVES
            if (recoveryWave >= maxWaves) {
                return RecoveryPlan.FailNow(formatFailureMessage(errorMessage, net.egressState))
            }
            val step = if (net.egressState.isTransitioning) {
                stepLabelForEgress(net.egressState, hadRotation = true, serverResumes = true) ?: "Rotating WARP IP…"
            } else if (canRotate) {
                "Resetting session & rotating WARP IP…"
            } else {
                "Resetting session · waiting to resume…"
            }
            return RecoveryPlan.WaitForServerAutoResume(net.egressState, step)
        }

        if (recoveryWave >= MAX_RECOVERY_WAVES ||
            net.settings.egress == LarpCodeEgressMode.Direct ||
            !net.settings.autoRotate ||
            !net.settings.resumeAfterRotation ||
            net.egressState.phase == "failed" ||
            net.egressState.phase == "off"
        ) {
            return RecoveryPlan.FailNow(formatFailureMessage(errorMessage, net.egressState))
        }
        val ipChanged = !previousExitIp.isNullOrBlank() &&
            !net.egressState.exitIp.isNullOrBlank() &&
            net.egressState.exitIp != previousExitIp
        return if (sawEgressRotating || net.egressState.isTransitioning || ipChanged) {
            val step = stepLabelForEgress(net.egressState, hadRotation = true) ?: "Rotating WARP IP…"
            RecoveryPlan.WaitForInFlightRotationThenPrompt(net.egressState, step)
        } else {
            RecoveryPlan.FailNow(formatFailureMessage(errorMessage, net.egressState))
        }
    }

    /**
     * Watches LarpCode's live egress state while waiting for its own `autoReset` wave to resume.
     * Returns `null` once [isStillWaiting] turns false (resumed), or a formatted error on timeout/failure.
     */
    suspend fun watchAutoResume(
        client: AgentdClient,
        endpoint: AgentdEndpoint,
        originalError: String,
        isStillWaiting: () -> Boolean,
        lastEgress: () -> LarpCodeEgressState?,
        onEgress: (LarpCodeEgressState) -> Unit,
        pollIntervalMs: Long = POLL_INTERVAL_MS,
        settleTimeoutMs: Long = AUTO_RESUME_SETTLE_TIMEOUT_MS,
        failedGraceMs: Long = FAILED_EGRESS_GRACE_MS,
        rotationTimeoutMs: Long = ROTATION_WAIT_TIMEOUT_MS,
    ): String? {
        val startMs = System.currentTimeMillis()
        var settledSinceMs: Long? = null
        var failedSinceMs: Long? = null
        while (isStillWaiting()) {
            delay(pollIntervalMs)
            if (!isStillWaiting()) return null
            try {
                val raw = client.getJson(endpoint, "$BASE/egress")
                val fallback = lastEgress()?.mode ?: LarpCodeEgressMode.Direct
                val egress = LarpCodeNetworkClient.parseEgress(raw.obj("state") ?: raw, fallback)
                if (isStillWaiting()) onEgress(egress)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // Keep watching across transient polls while LarpCode recovers.
            }
            if (!isStillWaiting()) return null
            val now = System.currentTimeMillis()
            val egress = lastEgress()
            when {
                egress?.isTransitioning == true -> {
                    settledSinceMs = null
                    failedSinceMs = null
                }
                egress?.phase == "failed" -> {
                    settledSinceMs = null
                    if (failedSinceMs == null) failedSinceMs = now
                    if (now - failedSinceMs >= failedGraceMs) {
                        return formatFailureMessage(originalError, egress)
                    }
                }
                else -> {
                    failedSinceMs = null
                    if (settledSinceMs == null) settledSinceMs = now
                    if (now - settledSinceMs >= settleTimeoutMs) {
                        return formatFailureMessage(originalError, egress)
                    }
                }
            }
            if (now - startMs >= rotationTimeoutMs) {
                return formatFailureMessage(originalError, egress)
            }
        }
        return null
    }

    /** Passive waiter for an already-in-flight legacy rotation (`autoReset = false`). Never calls rotate. */
    suspend fun waitForInFlightRotationReady(
        client: AgentdClient,
        endpoint: AgentdEndpoint,
        initial: LarpCodeEgressState,
        attempt: Int,
        pollIntervalMs: Long = POLL_INTERVAL_MS,
        waitTimeoutMs: Long = ROTATION_WAIT_TIMEOUT_MS,
        settleDelayMs: Long = SETTLE_DELAY_MS,
        listener: AgentTurnListener,
        onEgressUpdated: ((LarpCodeEgressState) -> Unit)? = null,
    ): LarpCodeEgressState? {
        val ready = if (initial.isReady) {
            initial
        } else {
            val deadline = System.currentTimeMillis() + waitTimeoutMs
            var found: LarpCodeEgressState? = null
            while (System.currentTimeMillis() < deadline) {
                delay(pollIntervalMs)
                val raw = try {
                    client.getJson(endpoint, "$BASE/egress")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    continue
                }
                val egress = LarpCodeNetworkClient.parseEgress(raw.obj("state") ?: raw, initial.mode)
                onEgressUpdated?.invoke(egress)
                stepLabelForEgress(egress, hadRotation = true)?.let { step -> listener.onWaiting { step } }
                if (egress.isReady) {
                    found = egress
                    break
                }
                if (egress.phase == "failed" || egress.phase == "off") return null
            }
            found ?: return null
        }
        listener.onStep("WARP IP rotated · retrying ($attempt/$MAX_RECOVERY_WAVES)…")
        if (settleDelayMs > 0L) delay(settleDelayMs)
        return ready
    }
}
