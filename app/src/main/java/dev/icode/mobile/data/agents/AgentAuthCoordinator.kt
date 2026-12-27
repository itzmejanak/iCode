package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentAuthStyle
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
 * Coordinates provider syncing, native sign-in/out flows, DSH keys, and multi-integration
 * accounts/credentials (OpenCode & LarpCode) with automatic polling and catalog refresh.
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

    suspend fun syncProvider(kind: CodingAgentKind, providerId: String) = mutateSync(kind) { auth?.providerSync?.upsertOne(it, kind, providerId) }
    suspend fun unsyncProvider(kind: CodingAgentKind, slug: String) = mutateSync(kind) { auth?.providerSync?.deleteOne(it, kind, slug) }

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
        sync.propagateChange(ep, installed, savedId, removedId).forEach { kind ->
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
        val next = helper.submitLoginCode(ep, intent.kind, intent.loginId, intent.code, current?.method.orEmpty(), current?.integrationId.orEmpty(), current?.mode.orEmpty())
        update { it.copy(loginFlow = next) }
        val multi = intent.kind.capabilities.authStyle == AgentAuthStyle.MultiIntegration
        when {
            next.state == "done" -> if (multi) finishMultiAuth(ep, intent.kind) else finishLogin(ep, intent.kind)
            next.state == "pending" && multi -> startPolling(ep, helper, next)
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

    suspend fun loadOpenCodeIntegrations(kind: CodingAgentKind = CodingAgentKind.OpenCode) {
        val oc = auth?.openCode ?: return
        update { it.copy(loadingIntegrations = it.loadingIntegrations + kind) }
        try {
            val ep = ensureReady()
            val (integrations, credentials) = coroutineScope {
                val intJob = async { runCatching { oc.listIntegrations(ep, kind) }.getOrNull() }
                val credJob = async { runCatching { oc.listCredentials(ep, kind) }.getOrNull() }
                intJob.await() to credJob.await()
            }
            update { state ->
                val nextInts = integrations ?: state.integrationsOf(kind)
                val nextCreds = credentials ?: state.credentialsOf(kind)
                val summary = if (nextCreds.isNotEmpty()) OpenCodeAuthRules.accountSummary(nextCreds, nextInts) else null
                val prevStatus = state.statusOf(kind)
                val nextStatus = prevStatus.copy(
                    signedIn = if (credentials != null) (if (nextCreds.isNotEmpty()) true else null) else prevStatus.signedIn,
                    accountLabel = if (credentials != null) summary else prevStatus.accountLabel,
                )
                state.copy(
                    integrations = state.integrations + (kind to nextInts),
                    integrationCredentials = state.integrationCredentials + (kind to nextCreds),
                    statuses = state.statuses + (kind to nextStatus),
                )
            }
        } finally {
            update { it.copy(loadingIntegrations = it.loadingIntegrations - kind) }
        }
    }

    suspend fun startOpenCodeOAuth(intent: CodingAgentIntent.StartOpenCodeOAuth) {
        val helper = auth ?: return
        loginPollJob?.cancel()
        update { it.copy(loginFlow = AgentLoginFlow(intent.kind, method = intent.methodId, state = "starting", integrationId = intent.integrationId)) }
        val ep = ensureReady()
        val flow = helper.openCode.startOAuth(ep, intent.integrationId, intent.methodId, intent.answers, intent.label, intent.kind)
        update { it.copy(loginFlow = flow) }
        if (flow.state == "pending") startPolling(ep, helper, flow)
    }

    suspend fun connectOpenCodeKey(intent: CodingAgentIntent.ConnectOpenCodeKey) {
        val oc = auth?.openCode ?: return
        loginPollJob?.cancel()
        update { it.copy(loginFlow = AgentLoginFlow(intent.kind, method = "key", state = "starting", integrationId = intent.integrationId)) }
        val ep = ensureReady()
        val next = oc.connectKey(ep, intent.integrationId, intent.apiKey, intent.answers, intent.label, intent.kind)
        update { it.copy(loginFlow = next) }
        if (next.state == "done") finishMultiAuth(ep, intent.kind)
    }

    suspend fun connectOpenCodeExternal(intent: CodingAgentIntent.ConnectOpenCodeExternal) {
        val oc = auth?.openCode ?: return
        loginPollJob?.cancel()
        update { it.copy(loginFlow = AgentLoginFlow(intent.kind, method = intent.methodId, state = "starting", integrationId = intent.integrationId)) }
        val ep = ensureReady()
        val next = oc.connectExternal(ep, intent.integrationId, intent.methodId, intent.answers, intent.label, intent.kind)
        update { it.copy(loginFlow = next) }
        if (next.state == "done") finishMultiAuth(ep, intent.kind)
    }

    suspend fun disconnectOpenCodeCredential(credentialId: String, kind: CodingAgentKind = CodingAgentKind.OpenCode) {
        val oc = auth?.openCode ?: return
        val ep = ensureReady()
        oc.disconnectCredential(ep, credentialId, kind)
        finishMultiAuth(ep, kind)
    }

    suspend fun activateOpenCodeCredential(credentialId: String, kind: CodingAgentKind = CodingAgentKind.OpenCode) {
        val oc = auth?.openCode ?: return
        val ep = ensureReady()
        oc.activateCredential(ep, credentialId, kind)
        finishMultiAuth(ep, kind)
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
                    if (next.agent.capabilities.authStyle == AgentAuthStyle.MultiIntegration) finishMultiAuth(ep, next.agent)
                    else finishLogin(ep, next.agent)
                    return@launch
                }
                if (next.state != "pending") {
                    refreshOne(ep, next.agent, true)
                    return@launch
                }
            }
        }
    }

    private suspend fun finishMultiAuth(ep: AgentdEndpoint, kind: CodingAgentKind) {
        runCatching { loadOpenCodeIntegrations(kind) }.onFailure { if (it is CancellationException) throw it }
        runCatching { refreshOne(ep, kind, true) }
        runCatching { catalog.load(ep, kind, cwdNow(), force = true) }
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
