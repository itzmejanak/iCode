package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.LarpCodeEgressMode
import dev.icode.mobile.domain.LarpCodeEgressState
import dev.icode.mobile.domain.LarpCodeNetworkState
import dev.icode.mobile.domain.LarpCodeWarpProtocol
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Epoch-guarded state machine for LarpCode Network settings.
 * Applies optimistic UI updates immediately, cancels superseded tunnel operations so stale
 * responses never overwrite newer taps, streams live steps during blocking POSTs, and auto-falls
 * back between MASQUE and WireGuard once when initially enabling WARP from Direct.
 */
internal class LarpCodeNetworkCoordinator(
    private val client: LarpCodeNetworkClient,
    private val scope: CoroutineScope,
    private val ensureReady: suspend () -> AgentdEndpoint,
    private val currentState: () -> CodingAgentsState,
    private val update: ((CodingAgentsState) -> CodingAgentsState) -> Unit,
) {
    private val epoch = AtomicLong(0L)
    private var actionJob: Job? = null
    private var pollJob: Job? = null

    suspend fun load(pollOnly: Boolean = false) {
        if (actionJob?.isActive == true) return
        val myEpoch = epoch.get()
        if (!pollOnly) updateNet { it.copy(loading = true, error = null) }
        runCatching {
            val ep = ensureReady()
            if (epoch.get() != myEpoch || actionJob?.isActive == true) return
            val cur = currentState().larpCodeNetwork
            val next = if (pollOnly) client.fetchEgress(ep, cur) else client.fetchSettings(ep, cur)
            if (epoch.get() != myEpoch || actionJob?.isActive == true) return
            updateNet { next.copy(loading = false, busyAction = null) }
            if (next.isTransitioning) startPolling(ep, myEpoch)
        }.onFailure { failed ->
            if (failed is CancellationException) throw failed
            if (epoch.get() != myEpoch) return
            updateNet { it.copy(loading = false, busyAction = null, error = failed.message ?: "Could not load LarpCode network settings") }
        }
    }

    fun updateSettings(patch: CodingAgentIntent.UpdateLarpCodeNetwork) {
        val isTunnelChange = patch.egress != null || patch.warpProtocol != null
        if (!isTunnelChange) {
            updateToggles(patch)
            return
        }
        val prev = currentState().larpCodeNetwork
        val wasDirect = prev.settings.egress == LarpCodeEgressMode.Direct
        val myEpoch = nextEpoch()
        val targetMode = patch.egress ?: prev.settings.egress
        val targetProto = patch.warpProtocol ?: prev.settings.warpProtocol
        val optimistic = if (targetMode == LarpCodeEgressMode.Direct) {
            prev.copy(
                loaded = true,
                loading = false,
                busyAction = null,
                settings = prev.settings.copy(egress = LarpCodeEgressMode.Direct),
                egressState = LarpCodeEgressState(mode = LarpCodeEgressMode.Direct, phase = "off"),
                error = null,
                statusMessage = null,
            )
        } else {
            prev.copy(
                loaded = true,
                loading = false,
                busyAction = "connect",
                settings = prev.settings.copy(egress = targetMode, warpProtocol = targetProto),
                egressState = LarpCodeEgressState(
                    mode = targetMode,
                    phase = "starting",
                    step = "Connecting ${targetProto.label}…",
                ),
                error = null,
                statusMessage = null,
            )
        }
        updateNet { optimistic }
        actionJob = scope.launch {
            runCatching {
                val ep = ensureReady()
                if (epoch.get() != myEpoch) return@launch
                if (targetMode != LarpCodeEgressMode.Direct) startPolling(ep, myEpoch)
                var next = client.updateSettings(ep, patch, currentState().larpCodeNetwork)
                if (epoch.get() != myEpoch) return@launch
                val shouldAutoFallback = wasDirect &&
                    patch.egress == LarpCodeEgressMode.Warp &&
                    patch.warpProtocol == null &&
                    !next.egressState.isReady &&
                    next.egressState.phase == "failed" &&
                    "warpProtocol" !in next.settings.envLockedKeys
                if (shouldAutoFallback) {
                    val failedProto = next.settings.warpProtocol
                    val fallback = if (failedProto == LarpCodeWarpProtocol.Masque) {
                        LarpCodeWarpProtocol.WireGuard
                    } else LarpCodeWarpProtocol.Masque
                    updateNet {
                        next.copy(
                            loading = false,
                            busyAction = "connect",
                            settings = next.settings.copy(warpProtocol = fallback),
                            egressState = LarpCodeEgressState(
                                mode = LarpCodeEgressMode.Warp,
                                phase = "starting",
                                step = "${failedProto.label} timed out · trying ${fallback.label}…",
                            ),
                            error = null,
                            statusMessage = null,
                        )
                    }
                    next = client.updateSettings(
                        ep,
                        CodingAgentIntent.UpdateLarpCodeNetwork(warpProtocol = fallback),
                        currentState().larpCodeNetwork,
                    )
                    if (epoch.get() != myEpoch) return@launch
                }
                pollJob?.cancel()
                updateNet { next.copy(loading = false, busyAction = null) }
                if (next.isTransitioning) startPolling(ep, myEpoch)
            }.onFailure { failed ->
                if (failed is CancellationException) throw failed
                if (epoch.get() != myEpoch) return@launch
                pollJob?.cancel()
                updateNet {
                    it.copy(
                        loading = false,
                        busyAction = null,
                        egressState = it.egressState.copy(phase = if (targetMode == LarpCodeEgressMode.Direct) "off" else "failed"),
                        error = failed.message ?: "Could not update network settings",
                    )
                }
            }
        }
    }

    fun runAction(action: String) {
        val prev = currentState().larpCodeNetwork
        val myEpoch = nextEpoch()
        val optimistic = when (action) {
            "rotate" -> prev.copy(
                busyAction = "rotate",
                egressState = prev.egressState.copy(phase = "rotating", step = "Rotating exit IP…", error = null),
                error = null,
                statusMessage = null,
            )
            "test" -> prev.copy(busyAction = "test", error = null, statusMessage = "Testing route…")
            else -> prev.copy(busyAction = action, error = null, statusMessage = null)
        }
        updateNet { optimistic }
        actionJob = scope.launch {
            runCatching {
                val ep = ensureReady()
                if (epoch.get() != myEpoch) return@launch
                if (action == "rotate") startPolling(ep, myEpoch)
                val next = client.runAction(ep, action, currentState().larpCodeNetwork)
                if (epoch.get() != myEpoch) return@launch
                pollJob?.cancel()
                updateNet { next.copy(loading = false, busyAction = null) }
                if (next.isTransitioning) startPolling(ep, myEpoch)
            }.onFailure { failed ->
                if (failed is CancellationException) throw failed
                if (epoch.get() != myEpoch) return@launch
                pollJob?.cancel()
                updateNet { it.copy(loading = false, busyAction = null, error = failed.message ?: "Network action failed") }
            }
        }
    }

    private fun updateToggles(patch: CodingAgentIntent.UpdateLarpCodeNetwork) {
        val before = currentState().larpCodeNetwork
        val optimisticSettings = before.settings.copy(
            autoRotate = patch.autoRotate ?: before.settings.autoRotate,
            resumeAfterRotation = patch.resumeAfterRotation ?: before.settings.resumeAfterRotation,
            egressIdentity = patch.egressIdentity ?: before.settings.egressIdentity,
        )
        val toggleEpoch = epoch.get()
        updateNet { it.copy(settings = optimisticSettings, error = null) }
        scope.launch {
            runCatching {
                val ep = ensureReady()
                val res = client.updateSettings(ep, patch, currentState().larpCodeNetwork)
                if (epoch.get() == toggleEpoch) {
                    updateNet { cur ->
                        cur.copy(
                            settings = cur.settings.copy(
                                autoRotate = res.settings.autoRotate,
                                autoRotateMaxPerHour = res.settings.autoRotateMaxPerHour,
                                resumeAfterRotation = res.settings.resumeAfterRotation,
                                egressIdentity = res.settings.egressIdentity,
                                envLockedKeys = res.settings.envLockedKeys,
                            ),
                            error = res.error,
                        )
                    }
                }
            }.onFailure { failed ->
                if (failed is CancellationException) throw failed
                if (epoch.get() == toggleEpoch) {
                    updateNet { cur ->
                        cur.copy(
                            settings = cur.settings.copy(
                                autoRotate = before.settings.autoRotate,
                                resumeAfterRotation = before.settings.resumeAfterRotation,
                                egressIdentity = before.settings.egressIdentity,
                            ),
                            error = failed.message ?: "Could not save setting",
                        )
                    }
                }
            }
        }
    }

    private fun startPolling(ep: AgentdEndpoint, myEpoch: Long) {
        pollJob?.cancel()
        pollJob = scope.launch {
            for (i in 0 until MAX_POLLS) {
                delay(POLL_INTERVAL_MS)
                if (epoch.get() != myEpoch) return@launch
                val latest = runCatching { client.fetchEgress(ep, currentState().larpCodeNetwork) }.getOrNull()
                if (latest == null) {
                    if (actionJob?.isActive == true) continue else return@launch
                }
                if (epoch.get() != myEpoch) return@launch
                if (actionJob?.isActive == true) {
                    // During an active POST (including auto-fallback), surface live steps without flashing transient errors.
                    updateNet { cur ->
                        cur.copy(
                            egressState = cur.egressState.copy(
                                step = latest.egressState.step ?: cur.egressState.step,
                                installingLabel = latest.egressState.installingLabel,
                            ),
                        )
                    }
                } else {
                    updateNet { latest }
                    if (!latest.isTransitioning) {
                        runCatching { client.fetchSettings(ep, latest) }.getOrNull()?.let { settled ->
                            if (epoch.get() == myEpoch) updateNet { settled.copy(loading = false, busyAction = null) }
                        }
                        return@launch
                    }
                }
            }
            if (epoch.get() == myEpoch && actionJob?.isActive != true) {
                runCatching { client.fetchSettings(ep, currentState().larpCodeNetwork) }.getOrNull()?.let { settled ->
                    if (epoch.get() == myEpoch) updateNet { settled.copy(loading = false, busyAction = null) }
                }
            }
        }
    }

    fun onLiveEgressUpdate(egress: LarpCodeEgressState) {
        if (actionJob?.isActive == true) return
        updateNet { cur ->
            cur.copy(
                egressState = egress,
                error = when {
                    egress.phase == "failed" -> egress.error ?: cur.error
                    egress.isReady || egress.isTransitioning || egress.phase == "off" -> null
                    else -> cur.error
                },
                statusMessage = if (egress.isTransitioning || egress.phase == "failed") null else cur.statusMessage,
            )
        }
    }

    private fun nextEpoch(): Long {
        actionJob?.cancel()
        pollJob?.cancel()
        return epoch.incrementAndGet()
    }

    private fun updateNet(change: (LarpCodeNetworkState) -> LarpCodeNetworkState) {
        update { it.copy(larpCodeNetwork = change(it.larpCodeNetwork)) }
    }

    private companion object {
        const val POLL_INTERVAL_MS = 1_500L
        const val MAX_POLLS = 80
    }
}
