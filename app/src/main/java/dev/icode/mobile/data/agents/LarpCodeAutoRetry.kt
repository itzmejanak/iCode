package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.LarpCodeEgressMode
import dev.icode.mobile.domain.LarpCodeEgressState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Coordinates LarpCode's WARP IP-rotation lifecycle during `provider.free-limit` refusals so
 * turns wait for the new exit IP and auto-retry seamlessly instead of flashing manual retry cards.
 */
internal object LarpCodeAutoRetry {
    const val MAX_AUTO_RETRIES = 3
    const val ROTATION_WAIT_TIMEOUT_MS = 45_000L
    const val POLL_INTERVAL_MS = 750L
    const val SETTLE_DELAY_MS = 1_000L
    private const val ROTATE_HTTP_TIMEOUT_MS = 120_000L
    private const val BASE = "/api/larpcode/larpcode"

    fun isFreeLimitError(errorType: String?, message: String?): Boolean {
        if (errorType == "provider.free-limit") return true
        val lower = message?.lowercase() ?: return false
        return "shared free pool" in lower || "freeusagelimiterror" in lower || "free usage limit reached" in lower
    }

    fun stepLabelForEgress(egress: LarpCodeEgressState, hadRotation: Boolean): String? = when {
        egress.phase == "rotating" ->
            egress.step?.takeIf { it.isNotBlank() }?.let { if (it.endsWith("…")) it else "$it…" } ?: "Rotating WARP IP…"
        egress.phase == "starting" ->
            egress.step?.takeIf { it.isNotBlank() }?.let { if (it.endsWith("…")) it else "$it…" } ?: "Starting WARP…"
        egress.isReady && hadRotation -> "WARP IP rotated · retrying…"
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

    /**
     * Waits for an in-flight WARP rotation (or triggers one if the tunnel stayed ready on the same
     * IP) and returns the ready exit IP (possibly empty when unreported), or `null` to stop retrying.
     */
    suspend fun waitForRotatedRoute(
        client: AgentdClient,
        endpoint: AgentdEndpoint,
        previousExitIp: String?,
        sawRotating: Boolean,
        attempt: Int,
        pollIntervalMs: Long = POLL_INTERVAL_MS,
        waitTimeoutMs: Long = ROTATION_WAIT_TIMEOUT_MS,
        settleDelayMs: Long = SETTLE_DELAY_MS,
        onStep: (String) -> Unit,
        onEgressUpdated: ((LarpCodeEgressState) -> Unit)? = null,
    ): String? {
        val rawSettings = try {
            client.getJson(endpoint, "$BASE/settings")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return null
        }
        val net = LarpCodeNetworkClient.parseSettingsPayload(rawSettings)
        onEgressUpdated?.invoke(net.egressState)
        if (net.settings.egress == LarpCodeEgressMode.Direct ||
            !net.settings.autoRotate ||
            !net.settings.resumeAfterRotation ||
            net.egressState.phase == "failed" ||
            net.egressState.phase == "off"
        ) {
            return null
        }

        val readyEgress = when {
            net.egressState.isTransitioning -> {
                stepLabelForEgress(net.egressState, hadRotation = true)?.let(onStep) ?: onStep("Rotating WARP IP…")
                pollUntilReady(client, endpoint, pollIntervalMs, waitTimeoutMs, onStep, onEgressUpdated) ?: return null
            }
            net.egressState.isReady && !sawRotating && (previousExitIp.isNullOrBlank() || net.egressState.exitIp == previousExitIp) -> {
                onStep("Rotating WARP IP…")
                val res = try {
                    client.postJson(endpoint, "$BASE/egress/rotate", timeoutMs = ROTATE_HTTP_TIMEOUT_MS)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    return null
                }
                val egress = LarpCodeNetworkClient.parseEgress(res.obj("state") ?: res, net.settings.egress)
                onEgressUpdated?.invoke(egress)
                val status = res.obj("outcome")?.str("status")
                if (res.bool("ok") == false || status == "failed" || status == "rate_limited" || !egress.isReady) {
                    return null
                }
                egress
            }
            net.egressState.isReady -> net.egressState
            else -> return null
        }

        onStep("WARP IP rotated · retrying ($attempt/$MAX_AUTO_RETRIES)…")
        if (settleDelayMs > 0L) delay(settleDelayMs)
        return readyEgress.exitIp.orEmpty()
    }

    private suspend fun pollUntilReady(
        client: AgentdClient,
        endpoint: AgentdEndpoint,
        pollIntervalMs: Long,
        waitTimeoutMs: Long,
        onStep: (String) -> Unit,
        onEgressUpdated: ((LarpCodeEgressState) -> Unit)?,
    ): LarpCodeEgressState? {
        val deadline = System.currentTimeMillis() + waitTimeoutMs
        while (System.currentTimeMillis() < deadline) {
            delay(pollIntervalMs)
            val raw = try {
                client.getJson(endpoint, "$BASE/egress")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                continue
            }
            val egress = LarpCodeNetworkClient.parseEgress(raw.obj("state") ?: raw, LarpCodeEgressMode.Warp)
            onEgressUpdated?.invoke(egress)
            stepLabelForEgress(egress, hadRotation = true)?.let(onStep)
            if (egress.isReady) return egress
            if (egress.phase == "failed" || egress.phase == "off") return null
        }
        return null
    }
}
