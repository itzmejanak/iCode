package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantProviderStore
import dev.icode.mobile.domain.AgentAuthStyle
import dev.icode.mobile.domain.AgentLoginFlow
import dev.icode.mobile.domain.AgentProviderSyncResult
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.CodingAgentKind
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Native sign-in/logout flows and provider-sync delegation from iCode's encrypted
 * [AssistantProviderStore] into OpenCode, Codex, Claude Code, and DeepSeek Harness.
 * Keys are read transiently over loopback only and never logged.
 */
internal class AgentAuthAndProviders(
    private val client: AgentdClient,
    private val providers: AssistantProviderStore,
) {
    internal val openCode = OpenCodeAuthClient(client)
    internal val providerSync = AgentProviderSync(client, providers)

    /** Reconciles iCode's configured providers into [kind] via [AgentProviderSync]. */
    suspend fun syncIcodeProviders(endpoint: AgentdEndpoint, kind: CodingAgentKind): AgentProviderSyncResult =
        providerSync.reconcile(endpoint, kind, includeAvailable = true).second

    /** Starts a native OAuth / browser login flow for [kind]. HTTP failures become error flows. */
    suspend fun startLogin(endpoint: AgentdEndpoint, kind: CodingAgentKind, method: String): AgentLoginFlow =
        runCatching {
            when {
                kind == CodingAgentKind.Codex -> {
                    val loginType = method.ifBlank { "chatgpt" }
                    val res = client.postJson(endpoint, "/api/codex/rpc", buildJsonObject {
                        put("method", "account/login/start")
                        put("params", buildJsonObject { put("type", loginType) })
                    })
                    val result = res.obj("result")
                    val err = res.str("error")?.takeIf { it.isNotBlank() }
                        ?: if (res.bool("success") == false) "Sign-in could not start" else null
                    AgentLoginFlow(
                        agent = kind,
                        loginId = result?.str("loginId") ?: result?.str("id").orEmpty(),
                        method = loginType,
                        state = if (err != null) "error" else "pending",
                        url = result?.str("verificationUrl") ?: result?.str("verification_url")
                            ?: result?.str("authUrl") ?: result?.str("auth_url") ?: result?.str("url"),
                        userCode = result?.str("userCode") ?: result?.str("user_code"),
                        error = err,
                    )
                }
                kind.capabilities.authStyle == AgentAuthStyle.MultiIntegration -> {
                    val targetId = method.ifBlank { "opencode" }
                    val integration = openCode.listIntegrations(endpoint, kind).firstOrNull { it.id == targetId }
                    val oauthMethod = integration?.interactiveMethods?.firstOrNull { it.type == "oauth" }
                        ?: return@runCatching AgentLoginFlow(
                            agent = kind,
                            method = targetId,
                            state = "error",
                            error = "No OAuth sign-in method available for $targetId.",
                            integrationId = targetId,
                        )
                    openCode.startOAuth(endpoint, targetId, oauthMethod.id, kind = kind)
                }
                kind == CodingAgentKind.DeepSeekHarness -> AgentLoginFlow(kind, method = "api_key", state = "pending")
                else -> {
                    val chosen = method.ifBlank { kind.capabilities.authOptions.firstOrNull()?.method.orEmpty() }
                    val res = client.postJson(endpoint, "${kind.apiPrefix}/auth/login", buildJsonObject { put("method", chosen) }, timeoutMs = LOGIN_TIMEOUT_MS)
                    if (res.bool("success") == false) {
                        val (msg, actionUrl) = parseErrorWithActionUrl(res.str("action_url") ?: res.obj("login")?.str("action_url"), res.str("error") ?: "Login could not start")
                        AgentLoginFlow(kind, method = chosen, state = "error", error = msg, actionUrl = actionUrl)
                    } else parseRestOAuthLogin(kind, res.obj("login"), chosen)
                }
            }
        }.getOrElse { failed ->
            if (failed is CancellationException) throw failed
            AgentLoginFlow(kind, method = method, state = "error", error = failed.message ?: "Sign-in failed")
        }

    /** Polls a pending login session (REST OAuth / Codex account check / OpenCode OAuth). */
    suspend fun pollLogin(endpoint: AgentdEndpoint, flow: AgentLoginFlow): AgentLoginFlow = when {
        flow.agent == CodingAgentKind.Codex -> {
            val res = client.postJson(endpoint, "/api/codex/rpc", buildJsonObject { put("method", "account/read"); put("params", buildJsonObject {}) })
            if (res.obj("result")?.obj("account") != null) flow.copy(state = "done", error = null) else flow
        }
        flow.agent.capabilities.authStyle == AgentAuthStyle.MultiIntegration -> openCode.pollOAuth(endpoint, flow)
        flow.agent == CodingAgentKind.DeepSeekHarness -> flow
        else -> if (flow.loginId.isBlank()) flow else
            parseRestOAuthLogin(flow.agent, client.getJson(endpoint, "${flow.agent.apiPrefix}/auth/login/${AgentdJson.encodeQuery(flow.loginId)}").obj("login"), flow.method)
    }

    /** Submits a pasted authorization code or callback URL to finish sign-in. */
    suspend fun submitLoginCode(
        endpoint: AgentdEndpoint,
        kind: CodingAgentKind,
        loginId: String,
        code: String,
        fallbackMethod: String = "",
        integrationId: String = "",
        mode: String = "",
    ): AgentLoginFlow =
        runCatching {
            when {
                kind.capabilities.authStyle == AgentAuthStyle.MultiIntegration -> {
                    if (integrationId.isNotBlank() && loginId.isNotBlank()) {
                        openCode.completeOAuth(endpoint, integrationId, loginId, code, fallbackMethod, mode, kind)
                    } else {
                        val res = client.postJson(endpoint, "${kind.apiPrefix}/oauth-callback", buildJsonObject { put("url", code.trim()) })
                        if (res.bool("success") == false) AgentLoginFlow(kind, method = fallbackMethod, state = "error", error = res.str("error") ?: "Callback rejected")
                        else AgentLoginFlow(kind, method = fallbackMethod, state = "done")
                    }
                }
                else -> if (kind.capabilities.authStyle == AgentAuthStyle.OAuthBrowserOrCode) {
                    if (loginId.isBlank()) {
                        return@runCatching AgentLoginFlow(kind, method = fallbackMethod, state = "error", error = "Sign-in session expired. Tap Try again.")
                    }
                    val res = client.postJson(endpoint, "${kind.apiPrefix}/auth/login/${AgentdJson.encodeQuery(loginId)}/code", buildJsonObject { put("code", code.trim()) }, timeoutMs = LOGIN_TIMEOUT_MS)
                    if (res.bool("success") == false) {
                        val (msg, actionUrl) = parseErrorWithActionUrl(res.str("action_url") ?: res.obj("login")?.str("action_url"), res.str("error") ?: "Code rejected")
                        AgentLoginFlow(kind, loginId, method = fallbackMethod, state = "error", error = msg, actionUrl = actionUrl)
                    } else parseRestOAuthLogin(kind, res.obj("login"), fallbackMethod).copy(state = "done")
                } else {
                    AgentLoginFlow(kind, loginId, method = fallbackMethod, state = "done")
                }
            }
        }.getOrElse { failed ->
            if (failed is CancellationException) throw failed
            AgentLoginFlow(kind, loginId, method = fallbackMethod, state = "error", error = failed.message ?: "Verification failed", integrationId = integrationId)
        }

    suspend fun cancelLogin(endpoint: AgentdEndpoint, kind: CodingAgentKind, loginId: String, integrationId: String = "") {
        if (loginId.isBlank()) return
        when {
            kind == CodingAgentKind.Codex -> runCatching {
                client.postJson(endpoint, "/api/codex/rpc", buildJsonObject {
                    put("method", "account/login/cancel")
                    put("params", buildJsonObject { put("loginId", loginId) })
                })
            }
            kind.capabilities.authStyle == AgentAuthStyle.MultiIntegration -> if (integrationId.isNotBlank()) openCode.cancelOAuth(endpoint, integrationId, loginId, kind)
            kind == CodingAgentKind.DeepSeekHarness -> Unit
            else -> runCatching { client.deleteJson(endpoint, "${kind.apiPrefix}/auth/login/${AgentdJson.encodeQuery(loginId)}") }
        }
    }

    suspend fun logout(endpoint: AgentdEndpoint, kind: CodingAgentKind) {
        when {
            kind == CodingAgentKind.Codex -> client.postJson(endpoint, "/api/codex/rpc", buildJsonObject { put("method", "account/logout"); put("params", buildJsonObject {}) })
            kind.capabilities.authStyle == AgentAuthStyle.MultiIntegration || kind == CodingAgentKind.DeepSeekHarness -> Unit
            else -> client.postJson(endpoint, "${kind.apiPrefix}/auth/logout")
        }
    }

    /** Returns the loopback URL for opening [kind]'s local web UI in a browser. */
    suspend fun openWebUi(endpoint: AgentdEndpoint, kind: CodingAgentKind): String {
        if (kind.capabilities.isOpenCodeProtocol) return openCode.pairWebUrl(endpoint, kind)
        val res = client.postJson(endpoint, "${kind.apiPrefix}/web")
        if (res.bool("success") == false) error(res.str("error") ?: "Could not open ${kind.displayName} web UI")
        return res.str("url")?.takeIf { it.isNotBlank() } ?: error("No web UI URL returned by ${kind.displayName}")
    }

    suspend fun setDshApiKey(endpoint: AgentdEndpoint, envVar: String, apiKey: String) {
        val res = client.postJson(endpoint, "/api/dsh/config", buildJsonObject { put("keys", buildJsonObject { put(envVar.trim(), apiKey.trim()) }) })
        if (res.bool("success") == false) error(res.str("error") ?: "Could not save API key")
    }

    private fun parseRestOAuthLogin(kind: CodingAgentKind, obj: JsonObject?, fallbackMethod: String): AgentLoginFlow {
        val (cleanErr, actionUrl) = parseErrorWithActionUrl(obj?.str("action_url"), obj?.str("error")?.takeIf { it.isNotBlank() })
        return AgentLoginFlow(
            agent = kind,
            loginId = obj?.str("login_id")?.ifBlank { null } ?: obj?.str("id").orEmpty(),
            method = obj?.str("method")?.ifBlank { null } ?: fallbackMethod,
            state = when (val raw = obj?.str("state")) { "success" -> "done"; null, "" -> "pending"; else -> raw },
            url = obj?.str("manual_url")?.ifBlank { null } ?: obj?.str("automatic_url")?.ifBlank { null } ?: obj?.str("manualUrl")?.ifBlank { null },
            error = cleanErr,
            actionUrl = actionUrl,
        )
    }

    companion object {
        private const val LOGIN_TIMEOUT_MS = 90_000L
        private val ACTION_URL_REGEX = Regex("""https://[^\s"'<>()]+""")

        internal fun parseErrorWithActionUrl(explicitUrl: String?, rawError: String?): Pair<String?, String?> {
            val resolvedUrl = explicitUrl?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                ?: rawError?.let { ACTION_URL_REGEX.find(it)?.value?.trimEnd('.', ',', ';', ':', ']') }
            val cleaned = rawError?.let { raw ->
                if (resolvedUrl == null) raw.trim()
                else raw.replace("($resolvedUrl)", "").replace(resolvedUrl, "").replace("()", "")
                    .replace(Regex("""\s{2,}"""), " ").trim().trimEnd('(', ':').trim()
            }?.takeIf { it.isNotEmpty() } ?: if (resolvedUrl != null) "Additional verification is required to finish signing in." else null
            return cleaned to resolvedUrl
        }

        internal fun slugOf(providerId: String): String = AgentProviderSync.slugOf(providerId)

        internal fun baseUrlFor(kind: AssistantProviderKind, configured: String?): String? =
            AgentProviderSync.baseUrlFor(kind, configured)
    }
}
