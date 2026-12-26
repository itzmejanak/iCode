package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentLoginFlow
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.OpenCodeAuthField
import dev.icode.mobile.domain.OpenCodeAuthMethod
import dev.icode.mobile.domain.OpenCodeAuthOption
import dev.icode.mobile.domain.OpenCodeAuthRules
import dev.icode.mobile.domain.OpenCodeCredential
import dev.icode.mobile.domain.OpenCodeIntegration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Native OpenCode v2 Integrations & Credentials client proxied through `icode-agentd`.
 * Covers OpenCode Go/Console, ChatGPT/OpenAI, Claude, GitHub Copilot, and built-in API keys
 * without hardcoding provider lists or exposing saved secrets.
 */
internal class OpenCodeAuthClient(private val client: AgentdClient) {
    /** Reads secret-redacted credentials from `GET /api/opencode/credentials`. */
    suspend fun listCredentials(endpoint: AgentdEndpoint): List<OpenCodeCredential> {
        val raw = client.getJson(endpoint, "/api/opencode/credentials")
        return raw.arr("credentials").orEmpty().mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val integrationId = obj.str("integrationID")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            OpenCodeCredential(
                id = id,
                integrationId = integrationId,
                label = obj.str("label").orEmpty(),
                active = obj.bool("active") == true,
                type = obj.str("type").orEmpty(),
            )
        }
    }

    /** Lists all built-in integrations and their auth methods from `GET /api/opencode/x/integration`. */
    suspend fun listIntegrations(endpoint: AgentdEndpoint): List<OpenCodeIntegration> {
        var data = client.getJson(endpoint, "/api/opencode/x/integration").arr("data")
        if (data.isNullOrEmpty()) {
            delay(WARM_RETRY_MS)
            data = client.getJson(endpoint, "/api/opencode/x/integration").arr("data")
        }
        return parseIntegrations(data)
    }

    /** Starts an OAuth or device-code attempt via `POST /api/opencode/x/integration/{id}/connect/oauth`. */
    suspend fun startOAuth(
        endpoint: AgentdEndpoint,
        integrationId: String,
        methodId: String,
        answers: Map<String, String> = emptyMap(),
        label: String = "",
    ): AgentLoginFlow = runCatching {
        val body = buildJsonObject {
            put("methodID", methodId)
            putAnswersAndLabel(answers, label)
        }
        val path = "/api/opencode/x/integration/${AgentdJson.encodeQuery(integrationId)}/connect/oauth"
        val res = client.postJson(endpoint, path, body)
        val data = res.obj("data") ?: res
        val attemptId = data.str("attemptID")?.takeIf { it.isNotBlank() }
            ?: return@runCatching errorFlow(integrationId, methodId, "OpenCode returned no sign-in attempt ID.")
        val url = data.str("url")?.takeIf { it.isNotBlank() }
        val instructions = data.str("instructions")?.takeIf { it.isNotBlank() }
        val notice = data.str("notice")?.takeIf { it.isNotBlank() }
        val mode = data.str("mode").orEmpty()
        val paste = data.bool("paste") == true
        AgentLoginFlow(
            agent = CodingAgentKind.OpenCode,
            loginId = attemptId,
            method = methodId,
            state = "pending",
            url = url,
            userCode = OpenCodeAuthRules.extractDeviceCode(instructions),
            integrationId = integrationId,
            instructions = instructions ?: notice,
            mode = mode,
            allowPaste = paste || mode == "code",
        )
    }.getOrElse { failed ->
        if (failed is CancellationException) throw failed
        errorFlow(integrationId, methodId, readableError(failed))
    }

    /** Polls a pending OAuth attempt via `GET /api/opencode/x/integration/{id}/connect/oauth/{attemptID}`. */
    suspend fun pollOAuth(endpoint: AgentdEndpoint, flow: AgentLoginFlow): AgentLoginFlow {
        if (flow.integrationId.isBlank() || flow.loginId.isBlank()) return flow
        val path = attemptPath(flow.integrationId, flow.loginId)
        val res = client.getJson(endpoint, path)
        val data = res.obj("data") ?: res
        return when (data.str("status")) {
            "complete" -> flow.copy(state = "done", error = null)
            "failed" -> flow.copy(state = "error", error = data.str("message")?.takeIf { it.isNotBlank() } ?: "Sign-in failed")
            "expired" -> flow.copy(state = "error", error = "Sign-in expired. Tap Try again.")
            else -> flow
        }
    }

    /** Submits a pasted code or redirect URL to finish an OAuth attempt (HTTP 204 on success). */
    suspend fun completeOAuth(
        endpoint: AgentdEndpoint,
        integrationId: String,
        attemptId: String,
        code: String,
        fallbackMethod: String = "",
        mode: String = "",
    ): AgentLoginFlow = runCatching {
        val body = buildJsonObject { put("code", code.trim()) }
        client.postJson(endpoint, "${attemptPath(integrationId, attemptId)}/complete", body)
        val base = AgentLoginFlow(
            agent = CodingAgentKind.OpenCode,
            loginId = attemptId,
            method = fallbackMethod,
            integrationId = integrationId,
            mode = mode,
            allowPaste = true,
        )
        if (mode == "auto") {
            delay(COMPLETE_POLL_DELAY_MS)
            runCatching { pollOAuth(endpoint, base.copy(state = "pending")) }
                .getOrDefault(base.copy(state = "pending"))
        } else {
            base.copy(state = "done")
        }
    }.getOrElse { failed ->
        if (failed is CancellationException) throw failed
        errorFlow(integrationId, fallbackMethod, readableError(failed))
    }

    /** Cancels an active OAuth attempt and releases its server-side resources. */
    suspend fun cancelOAuth(endpoint: AgentdEndpoint, integrationId: String, attemptId: String) {
        if (integrationId.isBlank() || attemptId.isBlank()) return
        runCatching { client.deleteJson(endpoint, attemptPath(integrationId, attemptId)) }
    }

    /** Connects an OpenCode integration using an API key (`POST .../connect/key`, HTTP 204 on success). */
    suspend fun connectKey(
        endpoint: AgentdEndpoint,
        integrationId: String,
        apiKey: String,
        answers: Map<String, String> = emptyMap(),
        label: String = "",
    ): AgentLoginFlow = runCatching {
        val body = buildJsonObject {
            put("key", apiKey.trim())
            putAnswersAndLabel(answers, label)
        }
        val path = "/api/opencode/x/integration/${AgentdJson.encodeQuery(integrationId)}/connect/key"
        client.postJson(endpoint, path, body)
        AgentLoginFlow(agent = CodingAgentKind.OpenCode, method = "key", state = "done", integrationId = integrationId)
    }.getOrElse { failed ->
        if (failed is CancellationException) throw failed
        errorFlow(integrationId, "key", readableError(failed))
    }

    /** Connects an OpenCode integration using an external credential method (`POST .../connect/external`). */
    suspend fun connectExternal(
        endpoint: AgentdEndpoint,
        integrationId: String,
        methodId: String,
        answers: Map<String, String> = emptyMap(),
        label: String = "",
    ): AgentLoginFlow = runCatching {
        val body = buildJsonObject {
            put("methodID", methodId)
            putAnswersAndLabel(answers, label)
        }
        val path = "/api/opencode/x/integration/${AgentdJson.encodeQuery(integrationId)}/connect/external"
        client.postJson(endpoint, path, body)
        AgentLoginFlow(agent = CodingAgentKind.OpenCode, method = methodId, state = "done", integrationId = integrationId)
    }.getOrElse { failed ->
        if (failed is CancellationException) throw failed
        errorFlow(integrationId, methodId, readableError(failed))
    }

    /** Removes a stored OpenCode credential (`DELETE /api/opencode/x/credential/{id}`). */
    suspend fun disconnectCredential(endpoint: AgentdEndpoint, credentialId: String) {
        client.deleteJson(endpoint, "/api/opencode/x/credential/${AgentdJson.encodeQuery(credentialId)}")
    }

    /** Marks a stored OpenCode credential active (`POST /api/opencode/x/credential/{id}/activate`). */
    suspend fun activateCredential(endpoint: AgentdEndpoint, credentialId: String) {
        client.postJson(endpoint, "/api/opencode/x/credential/${AgentdJson.encodeQuery(credentialId)}/activate")
    }

    /** Creates a one-time browser pairing URL for OpenCode's local web UI via `POST /api/opencode/web`. */
    suspend fun pairWebUrl(endpoint: AgentdEndpoint): String {
        val res = client.postJson(endpoint, "/api/opencode/web")
        val err = res.str("error")?.takeIf { it.isNotBlank() }
        if (err != null || res.bool("success") == false) error(err ?: "OpenCode browser UI is unavailable")
        val origin = res.str("origin")?.trimEnd('/')
        val code = res.str("code")?.takeIf { it.isNotBlank() }
        return if (!origin.isNullOrBlank() && code != null) {
            "$origin/auth/connect/${AgentdJson.encodeQuery(code).replace("+", "%20")}"
        } else {
            res.str("url") ?: res.str("auth_url") ?: error("OpenCode returned no browser URL")
        }
    }

    private fun attemptPath(integrationId: String, attemptId: String): String =
        "/api/opencode/x/integration/${AgentdJson.encodeQuery(integrationId)}/connect/oauth/${AgentdJson.encodeQuery(attemptId)}"

    private fun kotlinx.serialization.json.JsonObjectBuilder.putAnswersAndLabel(
        answers: Map<String, String>,
        label: String,
    ) {
        val clean = answers.filter { (k, v) -> k.isNotBlank() && v.isNotBlank() }
        if (clean.isNotEmpty()) {
            put("answer", buildJsonObject { clean.forEach { (k, v) -> put(k, v) } })
        }
        val trimmedLabel = label.trim()
        if (trimmedLabel.isNotEmpty()) put("label", trimmedLabel)
    }

    private fun errorFlow(integrationId: String, method: String, message: String): AgentLoginFlow =
        AgentLoginFlow(
            agent = CodingAgentKind.OpenCode,
            method = method,
            state = "error",
            error = message,
            integrationId = integrationId,
        )

    companion object {
        private const val WARM_RETRY_MS = 800L
        private const val COMPLETE_POLL_DELAY_MS = 250L

        internal fun parseIntegrations(data: JsonArray?): List<OpenCodeIntegration> =
            data.orEmpty().mapNotNull { el ->
                val obj = el.asObj() ?: return@mapNotNull null
                val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val name = obj.str("name")?.takeIf { it.isNotBlank() } ?: id
                val methods = obj.arr("methods").orEmpty().mapNotNull { parseMethod(it.asObj()) }
                val connections = obj.arr("connections").orEmpty().mapNotNull { it.asObj() }
                val credCount = connections.count { it.str("type") == "credential" }
                val needsAuth = connections.firstNotNullOfOrNull { conn ->
                    conn.obj("status")?.takeIf { it.str("status") == "needs_auth" }?.str("message")?.takeIf { it.isNotBlank() }
                } ?: obj.obj("experimental")?.obj("status")?.takeIf { it.str("status") == "needs_auth" }?.str("message")?.takeIf { it.isNotBlank() }
                OpenCodeIntegration(id, name, methods, credCount, needsAuth)
            }

        private fun parseMethod(obj: JsonObject?): OpenCodeAuthMethod? {
            if (obj == null) return null
            val type = obj.str("type")?.takeIf { it.isNotBlank() } ?: return null
            val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: type
            val label = obj.str("label")?.takeIf { it.isNotBlank() } ?: when (type) {
                "oauth" -> "Sign in with OAuth"
                "key" -> "API key"
                "external" -> "External credential"
                else -> type
            }
            val form = obj.arr("form").orEmpty().mapNotNull { parseField(it.asObj()) }
            return OpenCodeAuthMethod(id, type, label, form)
        }

        private fun parseField(obj: JsonObject?): OpenCodeAuthField? {
            if (obj == null) return null
            val key = obj.str("key")?.takeIf { it.isNotBlank() } ?: return null
            val options = obj.arr("options").orEmpty().mapNotNull { el ->
                val opt = el.asObj() ?: return@mapNotNull null
                val value = opt.str("value") ?: return@mapNotNull null
                OpenCodeAuthOption(value, opt.str("label")?.ifBlank { null } ?: value, opt.str("description").orEmpty())
            }
            val defaultVal = (obj["default"] as? JsonPrimitive)?.content.orEmpty()
            val secret = obj.bool("secret") == true || obj.str("type") == "password" ||
                key.contains("secret", ignoreCase = true) || key.contains("token", ignoreCase = true)
            return OpenCodeAuthField(
                key = key,
                title = obj.str("title")?.ifBlank { null } ?: key,
                description = obj.str("description").orEmpty(),
                required = obj.bool("required") == true,
                options = options,
                defaultValue = defaultVal,
                secret = secret,
                hidden = obj.bool("hidden") == true || obj.str("type") == "external",
            )
        }

        internal fun readableError(failed: Throwable): String {
            if (failed is AgentdHttpException) {
                val parsed = runCatching { AgentdJson.parseObject(failed.body) }.getOrNull()
                val msg = parsed?.str("error")?.takeIf { it.isNotBlank() }
                    ?: parsed?.str("message")?.takeIf { it.isNotBlank() }
                    ?: parsed?.obj("data")?.str("message")?.takeIf { it.isNotBlank() }
                    ?: parsed?.obj("error")?.str("message")?.takeIf { it.isNotBlank() }
                if (!msg.isNullOrBlank()) return msg
                return "Request failed (HTTP ${failed.statusCode})"
            }
            return failed.message?.takeIf { it.isNotBlank() } ?: "Sign-in failed"
        }
    }
}
