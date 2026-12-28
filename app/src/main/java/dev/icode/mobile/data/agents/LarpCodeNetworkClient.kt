package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.LarpCodeDependency
import dev.icode.mobile.domain.LarpCodeEgressMode
import dev.icode.mobile.domain.LarpCodeEgressState
import dev.icode.mobile.domain.LarpCodeNetworkSettings
import dev.icode.mobile.domain.LarpCodeNetworkState
import dev.icode.mobile.domain.LarpCodeWarpProtocol
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Client for LarpCode's native `/_larpcode/settings` and `/_larpcode/egress*` side-channel routes,
 * proxied safely through `icode-agentd` at `/api/larpcode/larpcode/...`.
 */
internal class LarpCodeNetworkClient(private val client: AgentdClient) {
    /** Reads full network settings, egress snapshot, dependency report, and burned IP count. */
    suspend fun fetchSettings(endpoint: AgentdEndpoint, prev: LarpCodeNetworkState = LarpCodeNetworkState()): LarpCodeNetworkState {
        val raw = client.getJson(endpoint, "$BASE/settings")
        val burned = runCatching {
            client.getJson(endpoint, "$BASE/egress/history").arr("burned")?.size ?: prev.burnedCount
        }.getOrDefault(prev.burnedCount)
        return parseSettingsPayload(raw, prev, burned)
    }

    /** Lightweight poll of LarpCode's live egress state while a tunnel starts, installs, or rotates. */
    suspend fun fetchEgress(endpoint: AgentdEndpoint, prev: LarpCodeNetworkState): LarpCodeNetworkState {
        val raw = client.getJson(endpoint, "$BASE/egress")
        val egress = parseEgress(raw.obj("state") ?: raw, prev.settings.egress)
        return prev.copy(
            loaded = true,
            egressState = egress,
            error = egress.error?.takeIf { egress.phase == "failed" },
        )
    }

    /** Persists one or more network settings and applies route/protocol changes live. */
    suspend fun updateSettings(
        endpoint: AgentdEndpoint,
        patch: CodingAgentIntent.UpdateLarpCodeNetwork,
        prev: LarpCodeNetworkState,
    ): LarpCodeNetworkState {
        val body = buildJsonObject {
            patch.egress?.let { put("egress", it.wireValue) }
            patch.warpProtocol?.let { put("warpProtocol", it.wireValue) }
            patch.autoRotate?.let { put("autoRotate", it) }
            patch.resumeAfterRotation?.let { put("resumeAfterRotation", it) }
            patch.egressIdentity?.let { put("egressIdentity", it) }
        }
        val raw = client.postJson(endpoint, "$BASE/settings", body, timeoutMs = ACTION_TIMEOUT_MS)
        val parsed = parseSettingsPayload(raw, prev, prev.burnedCount)
        val ok = raw.bool("ok") != false
        val err = raw.str("error")?.takeIf { it.isNotBlank() }
            ?: if (!ok) parsed.egressState.error ?: "Could not apply network setting" else null
        val isTunnelChange = patch.egress != null || patch.warpProtocol != null
        val note = when {
            !ok || err != null -> null
            !isTunnelChange -> prev.statusMessage
            parsed.settings.egress == LarpCodeEgressMode.Direct -> null
            parsed.egressState.isReady -> "Connected via ${parsed.settings.warpProtocol.label}"
            else -> null
        }
        return parsed.copy(error = err, statusMessage = note)
    }

    /** Executes an explicit egress action (`setup`, `test`, `rotate`, `stop`, `clear_burned`). */
    suspend fun runAction(
        endpoint: AgentdEndpoint,
        action: String,
        prev: LarpCodeNetworkState,
    ): LarpCodeNetworkState {
        val path = when (action) {
            "setup" -> "$BASE/egress/setup"
            "test" -> "$BASE/egress/test"
            "rotate" -> "$BASE/egress/rotate"
            "stop" -> "$BASE/egress/stop"
            "clear_burned" -> "$BASE/egress/burned/clear"
            else -> error("Unknown network action: $action")
        }
        val raw = client.postJson(endpoint, path, timeoutMs = ACTION_TIMEOUT_MS)
        val ok = raw.bool("ok") != false
        val nextEgress = raw.obj("state")?.let { parseEgress(it, prev.settings.egress) } ?: prev.egressState
        val nextBurned = when (action) {
            "clear_burned" -> raw.arr("burned")?.size ?: 0
            "rotate" -> runCatching {
                client.getJson(endpoint, "$BASE/egress/history").arr("burned")?.size ?: prev.burnedCount
            }.getOrDefault(prev.burnedCount)
            else -> prev.burnedCount
        }
        val err = raw.str("error")?.takeIf { it.isNotBlank() } ?: if (!ok) nextEgress.error ?: "Network action failed" else null
        val note = when {
            !ok || err != null -> null
            action == "rotate" -> formatRotationNote(raw.obj("outcome"), nextEgress)
            action == "test" -> formatTestNote(raw.obj("probe"), nextEgress)
            action == "setup" -> "Tunnel helpers installed."
            action == "stop" -> "Tunnel stopped."
            action == "clear_burned" -> "Cleared burned IPs."
            else -> null
        }
        return prev.copy(
            loaded = true,
            egressState = nextEgress,
            burnedCount = nextBurned,
            error = err,
            statusMessage = note,
        )
    }

    companion object {
        private const val BASE = "/api/larpcode/larpcode"
        private const val ACTION_TIMEOUT_MS = 180_000L

        internal fun parseSettingsPayload(
            raw: JsonObject,
            prev: LarpCodeNetworkState = LarpCodeNetworkState(),
            burnedCount: Int = prev.burnedCount,
        ): LarpCodeNetworkState {
            val s = raw.obj("settings")
            val sources = raw.obj("sources")
            val locked = sources?.entries?.mapNotNull { (k, v) ->
                k.takeIf { (v as? JsonPrimitive)?.content == "env" }
            }?.toSet().orEmpty()
            val settings = if (s != null) {
                LarpCodeNetworkSettings(
                    egress = LarpCodeEgressMode.fromWire(s.str("egress")),
                    warpProtocol = LarpCodeWarpProtocol.fromWire(s.str("warpProtocol")),
                    autoReset = s.bool("autoReset") ?: false,
                    autoRotate = s.bool("autoRotate") ?: true,
                    autoRotateMaxPerHour = s.int("autoRotateMaxPerHour") ?: 30,
                    resumeAfterRotation = s.bool("resumeAfterRotation") ?: true,
                    egressIdentity = s.bool("egressIdentity") ?: false,
                    envLockedKeys = locked,
                )
            } else prev.settings
            val egress = raw.obj("egressState")?.let { parseEgress(it, settings.egress) }
                ?: raw.obj("state")?.let { parseEgress(it, settings.egress) }
                ?: prev.egressState
            val deps = parseDependencies(raw.arr("dependencies"))
            val missing = raw.arr("missing")?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }
                ?: deps.filterNot { it.installed }.map { it.id }
            return prev.copy(
                loaded = true,
                settings = settings,
                egressState = egress,
                dependencies = if (deps.isNotEmpty() || raw.arr("dependencies") != null) deps else prev.dependencies,
                missingDependencies = missing,
                burnedCount = burnedCount,
                statusMessage = null,
                error = egress.error?.takeIf { egress.phase == "failed" },
            )
        }

        internal fun parseEgress(obj: JsonObject, fallbackMode: LarpCodeEgressMode): LarpCodeEgressState {
            val inst = obj.obj("installing")?.let { i ->
                listOfNotNull(i.str("name"), i.str("version")).filter { it.isNotBlank() }.joinToString(" ").ifBlank { null }
            }
            val lastRot = obj.obj("lastRotation")?.let { r ->
                val status = r.str("status").orEmpty()
                val before = r.str("ipBefore")
                val after = r.str("ipAfter")
                when {
                    !before.isNullOrBlank() && !after.isNullOrBlank() -> "$before → $after"
                    !after.isNullOrBlank() -> "IP $after"
                    status.isNotBlank() -> status.replace('_', ' ')
                    else -> null
                }
            }
            return LarpCodeEgressState(
                mode = obj.str("mode")?.let(LarpCodeEgressMode::fromWire) ?: fallbackMode,
                phase = obj.str("phase")?.ifBlank { null } ?: "off",
                step = obj.str("step")?.takeIf { it.isNotBlank() },
                error = obj.str("error")?.takeIf { it.isNotBlank() },
                exitIp = obj.str("exitIp")?.takeIf { it.isNotBlank() },
                installingLabel = inst,
                lastRotationSummary = lastRot,
            )
        }

        private fun parseDependencies(arr: JsonArray?): List<LarpCodeDependency> =
            arr.orEmpty().mapNotNull { el ->
                val obj = el.asObj() ?: return@mapNotNull null
                val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                LarpCodeDependency(
                    id = id,
                    name = obj.str("name")?.takeIf { it.isNotBlank() } ?: id,
                    installed = obj.bool("installed") == true || !obj.str("path").isNullOrBlank(),
                    source = obj.str("source")?.takeIf { it.isNotBlank() },
                    reason = obj.str("reason")?.takeIf { it.isNotBlank() },
                )
            }

        private fun formatRotationNote(outcome: JsonObject?, state: LarpCodeEgressState): String {
            val status = outcome?.str("status").orEmpty()
            val after = outcome?.str("ipAfter") ?: state.exitIp
            return when {
                status == "rate_limited" -> "Rotation limit reached — try again shortly."
                status == "same_ip" && !after.isNullOrBlank() -> "Same exit IP · $after"
                status == "rotated" && !after.isNullOrBlank() -> "New exit IP · $after"
                !after.isNullOrBlank() -> "Rotated · $after"
                status.isNotBlank() -> "Rotation: ${status.replace('_', ' ')}"
                else -> "Rotation complete."
            }
        }

        private fun formatTestNote(probe: JsonObject?, state: LarpCodeEgressState): String {
            val ip = probe?.str("exitIp")?.takeIf { it.isNotBlank() && it != state.exitIp }
            val status = probe?.int("status")
            val ms = probe?.long("durationMs") ?: probe?.long("latencyMs")
            return buildList {
                add("Route healthy")
                if (ms != null && ms > 0L) add("${ms}ms")
                if (status != null) add("HTTP $status")
                if (ip != null) add(ip)
            }.joinToString(" · ")
        }
    }
}
