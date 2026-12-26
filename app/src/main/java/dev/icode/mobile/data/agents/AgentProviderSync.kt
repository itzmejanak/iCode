package dev.icode.mobile.data.agents

import dev.icode.mobile.data.agents.AgentProviderSyncPayloads.DSH_KEY_PREFIX
import dev.icode.mobile.data.agents.AgentProviderSyncPayloads.bodyFor
import dev.icode.mobile.data.agents.AgentProviderSyncPayloads.dshCustomBody
import dev.icode.mobile.data.agents.AgentProviderSyncPayloads.dshCustomKeyEnv
import dev.icode.mobile.data.agents.AgentProviderSyncPayloads.dshEnvFor
import dev.icode.mobile.data.agents.AgentProviderSyncPayloads.isDshOutdated
import dev.icode.mobile.data.agents.AgentProviderSyncPayloads.isRestOutdated
import dev.icode.mobile.data.agents.AgentProviderSyncPayloads.unsupportedReason
import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.AssistantProviderStore
import dev.icode.mobile.data.assistant.StoredProvider
import dev.icode.mobile.domain.AgentProviderSyncItem
import dev.icode.mobile.domain.AgentProviderSyncResult
import dev.icode.mobile.domain.AgentProviderSyncSnapshot
import dev.icode.mobile.domain.AgentProviderSyncStatus
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.CodingAgentKind
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Full CRUD sync engine for iCode-managed (`icode-*`) provider copies across OpenCode, Codex,
 * Claude Code, and DeepSeek Harness. Never modifies or deletes user's manual custom entries.
 */
internal class AgentProviderSync(
    private val client: AgentdClient,
    private val providers: AssistantProviderStore,
) {
    /** Compares iCode's [AssistantProviderStore] against live `icode-*` copies in [kind]. */
    suspend fun inspect(endpoint: AgentdEndpoint, kind: CodingAgentKind): AgentProviderSyncSnapshot {
        if (!kind.capabilities.supportsProviderSync) return AgentProviderSyncSnapshot(kind)
        val stored = providers.settings().providers
        val items = when (kind) {
            CodingAgentKind.DeepSeekHarness -> inspectDsh(endpoint, stored)
            else -> inspectRest(endpoint, kind, restPath(kind), stored)
        }
        return AgentProviderSyncSnapshot(kind, items)
    }

    /** Creates (`POST`) or updates (`PUT`) one iCode provider copy inside [kind]. */
    suspend fun upsertOne(endpoint: AgentdEndpoint, kind: CodingAgentKind, providerId: String): AgentProviderSyncSnapshot {
        if (!kind.capabilities.supportsProviderSync) return AgentProviderSyncSnapshot(kind)
        val p = providers.settings().providers.firstOrNull { it.id == providerId } ?: return inspect(endpoint, kind)
        val c = providers.connection(p.id) ?: return inspect(endpoint, kind)
        val slug = slugOf(p.id)
        when (kind) {
            CodingAgentKind.DeepSeekHarness -> upsertDsh(endpoint, p, c, slug)
            else -> {
                val basePath = restPath(kind)
                val body = bodyFor(kind, p, c, slug) ?: return inspect(endpoint, kind)
                val exists = managedRestMap(endpoint, basePath).containsKey(slug)
                if (exists) client.putJson(endpoint, "$basePath/$slug", body)
                else client.postJson(endpoint, basePath, body)
            }
        }
        return inspect(endpoint, kind)
    }

    /** Deletes one managed `icode-*` provider copy (or clears a synced DSH built-in key). */
    suspend fun deleteOne(endpoint: AgentdEndpoint, kind: CodingAgentKind, slug: String): AgentProviderSyncSnapshot {
        if (!kind.capabilities.supportsProviderSync) return AgentProviderSyncSnapshot(kind)
        when (kind) {
            CodingAgentKind.DeepSeekHarness -> deleteDsh(endpoint, slug)
            else -> runCatching { client.deleteJson(endpoint, "${restPath(kind)}/$slug") }
        }
        return inspect(endpoint, kind)
    }

    /** Applies drift fixes (`Outdated` updates + `Orphaned` deletes), optionally adding `Available` entries. */
    suspend fun reconcile(
        endpoint: AgentdEndpoint,
        kind: CodingAgentKind,
        includeAvailable: Boolean,
    ): Pair<AgentProviderSyncSnapshot, AgentProviderSyncResult> {
        if (!kind.capabilities.supportsProviderSync) {
            return AgentProviderSyncSnapshot(kind) to AgentProviderSyncResult(kind, 0, "${kind.displayName} does not sync external providers.")
        }
        val snap = inspect(endpoint, kind)
        var changed = 0
        snap.items.forEach { item ->
            when {
                item.status == AgentProviderSyncStatus.Orphaned -> {
                    deleteOne(endpoint, kind, item.slug)
                    changed++
                }
                item.status == AgentProviderSyncStatus.Outdated && item.providerId != null -> {
                    upsertOne(endpoint, kind, item.providerId)
                    changed++
                }
                includeAvailable && item.status == AgentProviderSyncStatus.Available && item.providerId != null -> {
                    upsertOne(endpoint, kind, item.providerId)
                    changed++
                }
            }
        }
        val refreshed = inspect(endpoint, kind)
        val note = when {
            changed > 0 -> "Synced ${refreshed.syncedCount} provider${if (refreshed.syncedCount == 1) "" else "s"} with ${kind.displayName}."
            refreshed.syncedCount > 0 -> "${kind.displayName} is already up to date."
            else -> "No compatible providers available for ${kind.displayName}."
        }
        return refreshed to AgentProviderSyncResult(kind, refreshed.syncedCount, note)
    }

    /** Propagates an iCode provider save or delete to already-synced copies in [installedKinds]. */
    suspend fun propagateChange(
        endpoint: AgentdEndpoint,
        installedKinds: List<CodingAgentKind>,
        savedId: String?,
        removedId: String?,
    ): List<CodingAgentKind> {
        val affected = mutableListOf<CodingAgentKind>()
        installedKinds.forEach { kind ->
            runCatching {
                val snap = inspect(endpoint, kind)
                if (removedId != null) {
                    val slug = slugOf(removedId)
                    if (snap.items.any { it.status == AgentProviderSyncStatus.Orphaned && it.slug == slug }) {
                        deleteOne(endpoint, kind, slug)
                        affected += kind
                    }
                } else if (savedId != null) {
                    val match = snap.items.firstOrNull { it.providerId == savedId }
                    if (match != null && match.status == AgentProviderSyncStatus.Outdated) {
                        upsertOne(endpoint, kind, savedId)
                        affected += kind
                    } else if (match != null && match.status == AgentProviderSyncStatus.Unsupported && managedExists(endpoint, kind, match.slug)) {
                        deleteOne(endpoint, kind, match.slug)
                        affected += kind
                    }
                }
            }
        }
        return affected
    }

    private suspend fun inspectRest(endpoint: AgentdEndpoint, kind: CodingAgentKind, basePath: String, stored: List<StoredProvider>): List<AgentProviderSyncItem> {
        val remote = managedRestMap(endpoint, basePath)
        val seenSlugs = mutableSetOf<String>()
        val list = stored.map { p ->
            val slug = slugOf(p.id)
            seenSlugs += slug
            val conn = providers.connection(p.id)
            val reason = unsupportedReason(kind, p, conn)
            val existing = remote[slug]
            when {
                reason != null -> AgentProviderSyncItem(slug, p.id, p.name, p.kind.label, p.models.size, AgentProviderSyncStatus.Unsupported, reason)
                existing == null -> AgentProviderSyncItem(slug, p.id, p.name, p.kind.label, p.models.size, AgentProviderSyncStatus.Available)
                isRestOutdated(p, conn, existing) -> AgentProviderSyncItem(slug, p.id, p.name, p.kind.label, p.models.size, AgentProviderSyncStatus.Outdated, "Changed in iCode")
                else -> AgentProviderSyncItem(slug, p.id, p.name, p.kind.label, p.models.size, AgentProviderSyncStatus.Synced)
            }
        }
        val orphans = remote.filterKeys { it !in seenSlugs }.map { (slug, obj) ->
            AgentProviderSyncItem(slug, null, obj.str("name")?.ifBlank { null } ?: slug, "Deleted in iCode", obj.arr("models")?.size ?: 0, AgentProviderSyncStatus.Orphaned, "Deleted from iCode · stale copy in agent")
        }
        return sortItems(list + orphans)
    }

    private suspend fun inspectDsh(endpoint: AgentdEndpoint, stored: List<StoredProvider>): List<AgentProviderSyncItem> {
        val cfg = client.getJson(endpoint, "/api/dsh/config").obj("config")
        val keysSet = cfg?.arr("keys_set")?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty().toSet()
        val remoteCustom = cfg?.arr("custom_providers")?.mapNotNull { it.asObj() }
            ?.filter { it.str("id")?.startsWith(MANAGED_PREFIX) == true }
            ?.associateBy { it.str("id").orEmpty() }.orEmpty()
        val seenSlugs = mutableSetOf<String>()
        val list = stored.map { p ->
            val conn = providers.connection(p.id)
            val env = dshEnvFor(p.kind)
            if (env != null) {
                val slug = "$DSH_KEY_PREFIX$env"
                val hasKey = !conn?.apiKey.isNullOrBlank()
                when {
                    !hasKey -> AgentProviderSyncItem(slug, p.id, p.name, p.kind.label, p.models.size, AgentProviderSyncStatus.Unsupported, "Add an API key in iCode")
                    env in keysSet -> AgentProviderSyncItem(slug, p.id, p.name, p.kind.label, p.models.size, AgentProviderSyncStatus.Synced)
                    else -> AgentProviderSyncItem(slug, p.id, p.name, p.kind.label, p.models.size, AgentProviderSyncStatus.Available)
                }
            } else {
                val slug = slugOf(p.id)
                seenSlugs += slug
                val reason = unsupportedReason(CodingAgentKind.DeepSeekHarness, p, conn)
                val existing = remoteCustom[slug]
                when {
                    reason != null -> AgentProviderSyncItem(slug, p.id, p.name, p.kind.label, p.models.size, AgentProviderSyncStatus.Unsupported, reason)
                    existing == null -> AgentProviderSyncItem(slug, p.id, p.name, p.kind.label, p.models.size, AgentProviderSyncStatus.Available)
                    isDshOutdated(p, conn, existing, dshCustomKeyEnv(slug) in keysSet) -> AgentProviderSyncItem(slug, p.id, p.name, p.kind.label, p.models.size, AgentProviderSyncStatus.Outdated, "Changed in iCode")
                    else -> AgentProviderSyncItem(slug, p.id, p.name, p.kind.label, p.models.size, AgentProviderSyncStatus.Synced)
                }
            }
        }
        val orphans = remoteCustom.filterKeys { it !in seenSlugs }.map { (slug, obj) ->
            AgentProviderSyncItem(slug, null, obj.str("name")?.ifBlank { null } ?: slug, "Deleted in iCode", obj.arr("models")?.size ?: 0, AgentProviderSyncStatus.Orphaned, "Deleted from iCode · stale copy in agent")
        }
        return sortItems(list + orphans)
    }

    private suspend fun upsertDsh(endpoint: AgentdEndpoint, p: StoredProvider, c: AssistantConnection, slug: String) {
        val env = dshEnvFor(p.kind)
        if (env != null) {
            val key = c.apiKey?.takeIf { it.isNotBlank() } ?: return
            client.postJson(endpoint, "/api/dsh/config", buildJsonObject { put("keys", buildJsonObject { put(env, key) }) })
            return
        }
        val base = baseUrlFor(p.kind, c.baseUrl) ?: return
        val cfg = client.getJson(endpoint, "/api/dsh/config").obj("config")
        val kept = cfg?.arr("custom_providers").orEmpty().filter { it.asObj()?.str("id") != slug }
        val next = buildJsonArray { kept.forEach(::add); add(dshCustomBody(p, base, slug)) }
        val body = buildJsonObject {
            put("custom_providers", next)
            c.apiKey?.let { key -> put("keys", buildJsonObject { put(dshCustomKeyEnv(slug), key.trim()) }) }
        }
        client.postJson(endpoint, "/api/dsh/config", body)
    }

    private suspend fun deleteDsh(endpoint: AgentdEndpoint, slug: String) {
        if (slug.startsWith(DSH_KEY_PREFIX)) {
            client.postJson(endpoint, "/api/dsh/config", buildJsonObject { put("keys", buildJsonObject { put(slug.removePrefix(DSH_KEY_PREFIX), "") }) })
            return
        }
        val cfg = client.getJson(endpoint, "/api/dsh/config").obj("config") ?: return
        val kept = buildJsonArray { cfg.arr("custom_providers").orEmpty().filter { it.asObj()?.str("id") != slug }.forEach(::add) }
        client.postJson(endpoint, "/api/dsh/config", buildJsonObject {
            if (cfg.str("provider") == slug) put("provider", "deepseek")
            put("custom_providers", kept)
        })
    }

    private suspend fun managedExists(endpoint: AgentdEndpoint, kind: CodingAgentKind, slug: String): Boolean =
        if (kind == CodingAgentKind.DeepSeekHarness) {
            client.getJson(endpoint, "/api/dsh/config").obj("config")?.arr("custom_providers")?.any { it.asObj()?.str("id") == slug } == true
        } else managedRestMap(endpoint, restPath(kind)).containsKey(slug)

    private suspend fun managedRestMap(endpoint: AgentdEndpoint, basePath: String): Map<String, JsonObject> =
        client.getJson(endpoint, basePath).arr("providers").orEmpty().mapNotNull { it.asObj() }
            .filter { it.str("id")?.startsWith(MANAGED_PREFIX) == true }
            .associateBy { it.str("id").orEmpty() }

    private fun sortItems(items: List<AgentProviderSyncItem>): List<AgentProviderSyncItem> =
        items.sortedWith(compareBy({ it.status.ordinal }, { it.name.lowercase() }))

    companion object {
        const val MANAGED_PREFIX = AgentProviderSyncPayloads.MANAGED_PREFIX
        fun slugOf(providerId: String): String = AgentProviderSyncPayloads.slugOf(providerId)
        fun restPath(kind: CodingAgentKind): String = AgentProviderSyncPayloads.restPath(kind)
        fun baseUrlFor(kind: AssistantProviderKind, configured: String?): String? = AgentProviderSyncPayloads.baseUrlFor(kind, configured)
    }
}
