package dev.icode.mobile.domain

/** Sync state of one iCode source provider (or orphaned `icode-*` copy) inside a coding agent. */
enum class AgentProviderSyncStatus {
    Synced,
    Outdated,
    Available,
    Orphaned,
    Unsupported,
}

/** One row in the per-agent iCode Providers CRUD sync sheet. */
data class AgentProviderSyncItem(
    val slug: String,
    val providerId: String?,
    val name: String,
    val kindLabel: String,
    val modelCount: Int,
    val status: AgentProviderSyncStatus,
    val detail: String = "",
)

/** Live diff between iCode's [AssistantProvider] store and one coding agent's managed `icode-*` entries. */
data class AgentProviderSyncSnapshot(
    val agent: CodingAgentKind,
    val items: List<AgentProviderSyncItem> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
) {
    val syncedCount: Int get() = items.count { it.status == AgentProviderSyncStatus.Synced || it.status == AgentProviderSyncStatus.Outdated }
    val outdatedCount: Int get() = items.count { it.status == AgentProviderSyncStatus.Outdated }
    val orphanedCount: Int get() = items.count { it.status == AgentProviderSyncStatus.Orphaned }
    val hasDrift: Boolean get() = outdatedCount > 0 || orphanedCount > 0

    /** Concise status summary shown on the Hub Account card; null when nothing is synced or drifted. */
    fun summaryLabel(): String? = buildList {
        if (syncedCount > 0) add("$syncedCount synced")
        if (outdatedCount > 0) add("$outdatedCount update${if (outdatedCount == 1) "" else "s"}")
        if (orphanedCount > 0) add("$orphanedCount removed")
    }.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}
