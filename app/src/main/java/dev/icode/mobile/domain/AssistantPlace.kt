package dev.icode.mobile.domain

/** One selectable chat place in the shared workspace + Home list (#72). */
data class ChatPlace(
    val location: String?,
    val label: String,
    val active: Boolean = false,
) {
    val isHome: Boolean get() = location == null
}

/**
 * Where a chat works, as it is named: "app", its workspace's own name; "~" for a chat in no workspace,
 * which works in `$HOME`, as a shell names it (docs/design-and-navigation.md).
 */
object AssistantPlace {
    const val HOME_LABEL = "Home (~)"

    fun name(workspace: String?): String = workspace?.trimEnd('/')?.substringAfterLast('/') ?: "~"

    /**
     * All chat places in deterministic order: active workspace first (if any), then every other
     * workspace sorted by most recently opened (then name), any currently selected workspace not
     * yet in [workspaces], and finally Home (~).
     */
    fun places(
        workspaces: List<WorkspaceSummary>,
        activeLocation: String?,
        selectedLocation: String? = null,
    ): List<ChatPlace> {
        val seen = LinkedHashSet<String>()
        val out = mutableListOf<ChatPlace>()
        val byLocation = workspaces.associateBy { it.location }
        fun addWorkspace(location: String, name: String? = null) {
            if (!seen.add(location)) return
            out += ChatPlace(location = location, label = name ?: name(location), active = location == activeLocation)
        }
        activeLocation?.let { addWorkspace(it, byLocation[it]?.name) }
        workspaces
            .sortedWith(compareByDescending<WorkspaceSummary> { it.lastOpenedAt }.thenBy { it.name.lowercase() })
            .forEach { addWorkspace(it.location, it.name) }
        selectedLocation?.let { addWorkspace(it, byLocation[it]?.name) }
        out += ChatPlace(location = null, label = HOME_LABEL, active = false)
        return out
    }
}
