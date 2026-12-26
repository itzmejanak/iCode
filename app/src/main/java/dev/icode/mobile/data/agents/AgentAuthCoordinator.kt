package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentLoginFlow
import dev.icode.mobile.domain.AgentProviderSyncSnapshot
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.OpenCodeAuthRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Coordinates provider syncing, native sign-in/out flows, DSH keys, and OpenCode v2
 * integrations/credentials (with automatic polling and catalog refresh on completion).
 */
internal class AgentAuthCoordinator(
    private val auth: AgentAuthAndProviders?,
    private val catalog: AgentCatalogLoader,
    private val scope: CoroutineScope,
    private val ensureReady: suspend () -> AgentdEndpoint,
    private val runningEndpoint: () -> AgentdEndpoint?,
    private val cwdNow: () -> String,
    private val currentState: () -> CodingAgentsState,
    private val update: ((CodingAgentsState) -> CodingAgentsState) -> Unit,
    private val refreshOne: suspend (AgentdEndpoint, CodingAgentKind, Boolean) -> Unit,
    private val openExternalUrl: suspend (String) -> Unit = {},
) {
    private var loginPollJob: Job? = null

    suspend fun syncProviders(target: CodingAgentKind?) {
        val kinds = target?.let(::listOf) ?: CodingAgentKind.entries.filter { currentState().statusOf(it).installed && it.capabilities.supportsProviderSync }
        kinds.forEach { reconcileProviders(it, includeAvailable = true) }
    }

    suspend fun loadProviderSync(kind: CodingAgentKind) {
        if (!kind.capabilities.supportsProviderSync) return applySyncSnapshot(kind, AgentProviderSyncSnapshot(kind))
        val sync = auth?.providerSync ?: return
        update { it.copy(providerSync = it.providerSync + (kind to (it.providerSync[kind]?.copy(loading = true, error = null) ?: AgentProviderSyncSnapshot(kind, loading = true)))) }
        runCatching { sync.inspect(ensureReady(), kind) }
            .onSuccess { applySyncSnapshot(kind, it) }
            .onFailure { err ->
                if (err is CancellationException) throw err
                update { it.copy(providerSync = it.providerSync + (kind to AgentProviderSyncSnapshot(kind, loading = false, error = err.message ?: "Could not load providers"))) }
            }
    }

    suspend fun syncProvider(kind: CodingAgentKind, providerId: String) = mutateSync(kind) { ep ->
        auth?.providerSync?.upsertOne(ep, kind, providerId)
    }

    suspend fun unsyncProvider(kind: CodingAgentKind, slug: String) = mutateSync(kind) { ep ->
        auth?.providerSync?.deleteOne(ep, kind, slug)
    }

    suspend fun reconcileProviders(kind: CodingAgentKind, includeAvailable: Boolean) {
        if (!kind.capabilities.supportsProviderSync) return applySyncSnapshot(kind, AgentProviderSyncSnapshot(kind))
        val sync = auth?.providerSync ?: return
        update { it.copy(providerSync = it.providerSync + (kind to (it.providerSync[kind]?.copy(loading = true, error = null) ?: AgentProviderSyncSnapshot(kind, loading = true)))) }
        runCatching {
            val ep = ensureReady()
            val (snap, result) = sync.reconcile(ep, kind, includeAvailable)
            applySyncSnapshot(kind, snap)
            update { it.copy(lastProviderSync = result) }
            if (result.synced > 0) {
                delay(SYNC_RELOAD_DELAY_MS)
                runCatching { catalog.load(ep, kind, cwdNow(), force = true) }
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
            update { it.copy(providerSync = it.providerSync + (kind to AgentProviderSyncSnapshot(kind, loading = false, error = err.message ?: "Sync failed"))) }
        }
    }

    suspend fun onIcodeProvidersChanged(savedId: String?, removedId: String?) {
        val sync = auth?.providerSync ?: return
        val ep = runningEndpoint() ?: return
        val installed = CodingAgentKind.entries.filter { currentState().statusOf(it).installed && it.capabilities.supportsProviderSync }
        val affected = sync.propagateChange(ep, installed, savedId, removedId)
        affected.forEach { kind ->
            runCatching { applySyncSnapshot(kind, sync.inspect(ep, kind)) }
            runCatching { catalog.load(ep, kind, cwdNow(), force = true) }
        }
    }

    private suspend fun mutateSync(kind: CodingAgentKind, block: suspend (AgentdEndpoint) -> AgentProviderSyncSnapshot?) {
        update { it.copy(providerSync = it.providerSync + (kind to (it.providerSync[kind]?.copy(loading = true, error = null) ?: AgentProviderSyncSnapshot(kind, loading = true)))) }
        runCatching {
            val ep = ensureReady()
            val snap = block(ep) ?: return
            applySyncSnapshot(kind, snap)
            delay(SYNC_RELOAD_DELAY_MS)
            runCatching { catalog.load(ep, kind, cwdNow(), force = true) }
        }.onFailure { err ->
            if (err is CancellationException) throw err
            update { it.copy(providerSync = it.providerSync + (kind to AgentProviderSyncSnapshot(kind, loading = false, error = err.message ?: "Sync update failed"))) }
        }
    }

    private fun applySyncSnapshot(kind: CodingAgentKind, snap: AgentProviderSyncSnapshot) {
        update { it.copy(providerSync = it.providerSync + (kind to snap), statuses = it.statuses + (kind to it.statusOf(kind).copy(providerCount = snap.syncedCount))) }
    }

    suspend fun startLogin(intent: CodingAgentIntent.StartAgentLogin) {
        val helper = auth ?: return
        loginPollJob?.cancel()
        update { it.copy(loginFlow = AgentLoginFlow(intent.kind, method = intent.method, state = "starting")) }
        val ep = ensureReady()
        val flow = helper.startLogin(ep, intent.kind, intent.method)
        update { it.copy(loginFlow = flow) }
        if (flow.state == "pending") startPolling(ep, helper, flow)
    }

    suspend fun submitLoginCode(intent: CodingAgentIntent.SubmitAgentLoginCode) {
        val helper = auth ?: return
        loginPollJob?.cancel()
        val ep = ensureReady()
        val current = currentState().loginFlow
        val next = helper.submitLoginCode(
            endpoint = ep,
            kind = intent.kind,
            loginId = intent.loginId,
            code = intent.code,
            fallbackMethod = current?.method.orEmpty(),
            integrationId = current?.integrationId.orEmpty(),
            mode = current?.mode.orEmpty(),
        )
        update { it.copy(loginFlow = next) }
        when {
            next.state == "done" -> {
                if (intent.kind == CodingAgentKind.OpenCode) finishOpenCodeAuth(ep) else finishLogin(ep, intent.kind)
            }
            next.state == "pending" && intent.kind == CodingAgentKind.OpenCode -> startPolling(ep, helper, next)
        }
    }

    suspend fun cancelLogin(intent: CodingAgentIntent.CancelAgentLogin) {
        loginPollJob?.cancel()
        val integrationId = currentState().loginFlow?.takeIf { it.agent == intent.kind }?.integrationId.orEmpty()
        runningEndpoint()?.let { auth?.cancelLogin(it, intent.kind, intent.loginId, integrationId) }
        update { it.copy(loginFlow = null) }
    }

    fun clearLoginFlow() {
        loginPollJob?.cancel()
        update { it.copy(loginFlow = null) }
    }

    suspend fun logout(kind: CodingAgentKind) {
        loginPollJob?.cancel()
        update { it.copy(loginFlow = null) }
        val ep = ensureReady()
        auth?.logout(ep, kind)
        finishLogin(ep, kind)
    }

    suspend fun setDshApiKey(envVar: String, apiKey: String) {
        val ep = ensureReady()
        auth?.setDshApiKey(ep, envVar, apiKey)
        finishLogin(ep, CodingAgentKind.DeepSeekHarness)
    }

    suspend fun loadOpenCodeIntegrations() {
        val oc = auth?.openCode ?: return
        update { it.copy(loadingOpenCodeAuth = true) }
        try {
            val ep = ensureReady()
            val (integrations, credentials) = coroutineScope {
                val intJob = async { runCatching { oc.listIntegrations(ep) }.getOrNull() }
                val credJob = async { runCatching { oc.listCredentials(ep) }.getOrNull() }
                intJob.await() to credJob.await()
            }
            update { state ->
                val nextInts = integrations ?: state.openCodeIntegrations
                val nextCreds = credentials ?: state.openCodeCredentials
                val summary = if (nextCreds.isNotEmpty()) OpenCodeAuthRules.accountSummary(nextCreds, nextInts) else null
                val ocStatus = state.statusOf(CodingAgentKind.OpenCode).copy(
                    signedIn = if (credentials != null) (if (nextCreds.isNotEmpty()) true else null) else state.statusOf(CodingAgentKind.OpenCode).signedIn,
                    accountLabel = if (credentials != null) summary else state.statusOf(CodingAgentKind.OpenCode).accountLabel,
                )
                state.copy(
                    openCodeIntegrations = nextInts,
                    openCodeCredentials = nextCreds,
                    statuses = state.statuses + (CodingAgentKind.OpenCode to ocStatus),
                )
            }
        } finally {
            update { it.copy(loadingOpenCodeAuth = false) }
        }
    }

    suspend fun startOpenCodeOAuth(intent: CodingAgentIntent.StartOpenCodeOAuth) {
        val helper = auth ?: return
        loginPollJob?.cancel()
        update {
            it.copy(
                loginFlow = AgentLoginFlow(
                    agent = CodingAgentKind.OpenCode,
                    method = intent.methodId,
                    state = "starting",
                    integrationId = intent.integrationId,
                ),
            )
        }
        val ep = ensureReady()
        val flow = helper.openCode.startOAuth(ep, intent.integrationId, intent.methodId, intent.answers, intent.label)
        update { it.copy(loginFlow = flow) }
        if (flow.state == "pending") startPolling(ep, helper, flow)
    }

    suspend fun connectOpenCodeKey(intent: CodingAgentIntent.ConnectOpenCodeKey) {
        val oc = auth?.openCode ?: return
        loginPollJob?.cancel()
        update { it.copy(loginFlow = AgentLoginFlow(CodingAgentKind.OpenCode, method = "key", state = "starting", integrationId = intent.integrationId)) }
        val ep = ensureReady()
        val next = oc.connectKey(ep, intent.integrationId, intent.apiKey, intent.answers, intent.label)
        update { it.copy(loginFlow = next) }
        if (next.state == "done") finishOpenCodeAuth(ep)
    }

    suspend fun connectOpenCodeExternal(intent: CodingAgentIntent.ConnectOpenCodeExternal) {
        val oc = auth?.openCode ?: return
        loginPollJob?.cancel()
        update { it.copy(loginFlow = AgentLoginFlow(CodingAgentKind.OpenCode, method = intent.methodId, state = "starting", integrationId = intent.integrationId)) }
        val ep = ensureReady()
        val next = oc.connectExternal(ep, intent.integrationId, intent.methodId, intent.answers, intent.label)
        update { it.copy(loginFlow = next) }
        if (next.state == "done") finishOpenCodeAuth(ep)
    }

    suspend fun disconnectOpenCodeCredential(credentialId: String) {
        val oc = auth?.openCode ?: return
        val ep = ensureReady()
        oc.disconnectCredential(ep, credentialId)
        finishOpenCodeAuth(ep)
    }

    suspend fun activateOpenCodeCredential(credentialId: String) {
        val oc = auth?.openCode ?: return
        val ep = ensureReady()
        oc.activateCredential(ep, credentialId)
        finishOpenCodeAuth(ep)
    }

    suspend fun openAgentWeb(kind: CodingAgentKind) {
        val helper = auth ?: return
        openExternalUrl(helper.openWebUi(ensureReady(), kind))
    }

    private fun startPolling(ep: AgentdEndpoint, helper: AgentAuthAndProviders, initial: AgentLoginFlow) {
        loginPollJob = scope.launch {
            repeat(MAX_LOGIN_POLLS) {
                delay(LOGIN_POLL_MS)
                val cur = currentState().loginFlow ?: return@launch
                if (cur.state != "pending" || cur.loginId != initial.loginId) return@launch
                val next = runCatching { helper.pollLogin(ep, cur) }.getOrNull() ?: return@launch
                val latest = currentState().loginFlow
                if (latest?.state != "pending" || latest.loginId != cur.loginId) return@launch
                update { it.copy(loginFlow = next) }
                if (next.state == "done") {
                    if (next.agent == CodingAgentKind.OpenCode) finishOpenCodeAuth(ep) else finishLogin(ep, next.agent)
                    return@launch
                }
                if (next.state != "pending") {
                    refreshOne(ep, next.agent, true)
                    return@launch
                }
            }
        }
    }

    private suspend fun finishOpenCodeAuth(ep: AgentdEndpoint) {
        runCatching { loadOpenCodeIntegrations() }.onFailure { if (it is CancellationException) throw it }
        runCatching { refreshOne(ep, CodingAgentKind.OpenCode, true) }
        runCatching { catalog.load(ep, CodingAgentKind.OpenCode, cwdNow(), force = true) }
    }

    private suspend fun finishLogin(ep: AgentdEndpoint, kind: CodingAgentKind) {
        refreshOne(ep, kind, true)
        runCatching { catalog.load(ep, kind, cwdNow(), force = true) }
    }

    private companion object {
        const val LOGIN_POLL_MS = 2_000L
        const val MAX_LOGIN_POLLS = 90
        const val SYNC_RELOAD_DELAY_MS = 500L
    }
}
