package dev.icode.mobile.domain

/** Active `/` trigger detected at the start of the composer draft. */
data class SlashTrigger(val query: String)

/** How a submitted message starting with `/` should be executed. */
sealed interface SlashInvocation {
    data class App(val name: String) : SlashInvocation
    data class Agent(val command: AgentSlashCommand, val args: String) : SlashInvocation
    data object None : SlashInvocation
}

/**
 * Pure matching, grouping, merging, and invocation rules for composer `/` commands across
 * built-in iCode app actions and dynamic coding-agent commands and skills.
 */
object SlashCommandRules {
    private val INVOCATION_RE = Regex("^/([A-Za-z0-9_.:-]+)(?:\\s+(.*))?$", setOf(RegexOption.DOT_MATCHES_ALL))

    /** Returns a trigger while typing a single `/token` at index 0 with no whitespace yet. */
    fun trigger(draft: String): SlashTrigger? {
        if (!draft.startsWith("/")) return null
        val query = draft.substring(1)
        if (query.any { it.isWhitespace() }) return null
        return SlashTrigger(query)
    }

    /** Built-in local app actions runnable immediately from the composer. */
    fun appCommands(hasWorkspace: Boolean, externalAgent: Boolean): List<AgentSlashCommand> = buildList {
        add(AgentSlashCommand("model", "Switch model or coding agent", kind = AgentSlashKind.App))
        add(AgentSlashCommand("new", "Start a new chat", kind = AgentSlashKind.App))
        add(AgentSlashCommand("chats", "Open chat history", kind = AgentSlashKind.App))
        if (!externalAgent) {
            add(AgentSlashCommand("compact", "Compact this conversation", kind = AgentSlashKind.App))
        }
        if (hasWorkspace && externalAgent) {
            add(AgentSlashCommand("rewind", "Restore a workspace checkpoint", kind = AgentSlashKind.App))
        }
        add(AgentSlashCommand("terminal", "Open assistant terminal", kind = AgentSlashKind.App))
        add(AgentSlashCommand("agents", "Manage coding agents", kind = AgentSlashKind.App))
        add(AgentSlashCommand("settings", "Open assistant settings", kind = AgentSlashKind.App))
    }

    /**
     * Merges live agent commands/skills first (native commands win over same-named skills), then
     * appends local app commands deduplicated by lowercase name so agent commands win over fallbacks.
     */
    fun catalog(
        agentCommands: List<AgentSlashCommand>,
        hasWorkspace: Boolean,
        externalAgent: Boolean,
    ): List<AgentSlashCommand> {
        val seen = HashSet<String>()
        val normalized = agentCommands.mapNotNull { cmd ->
            val clean = cmd.name.trim().removePrefix("/")
            if (clean.isEmpty()) null else cmd.copy(name = clean)
        }
        return buildList {
            normalized.filter { it.kind == AgentSlashKind.Command }.forEach { cmd ->
                if (seen.add(cmd.name.lowercase())) add(cmd)
            }
            normalized.filter { it.kind != AgentSlashKind.Command }.forEach { cmd ->
                if (seen.add(cmd.name.lowercase())) add(cmd)
            }
            appCommands(hasWorkspace, externalAgent).forEach { cmd ->
                if (seen.add(cmd.name.lowercase())) add(cmd)
            }
        }
    }

    /** Filters and ranks slash entries against [query] (blank query keeps catalog order). */
    fun filter(items: List<AgentSlashCommand>, query: String): List<AgentSlashCommand> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return items
        return items.mapNotNull { item ->
            val name = item.name.lowercase()
            val desc = item.description.lowercase()
            val rank = when {
                name == needle -> 0
                name.startsWith(needle) -> 1
                name.contains(needle) -> 2
                desc.contains(needle) -> 3
                else -> return@mapNotNull null
            }
            rank to item
        }.sortedWith(compareBy({ it.first }, { it.second.name.lowercase() })).map { it.second }
    }

    /** Groups entries into Command/Skill/App sections while browsing, or flat ranked list when filtering. */
    fun group(
        items: List<AgentSlashCommand>,
        browsing: Boolean,
    ): List<Pair<AgentSlashKind?, List<AgentSlashCommand>>> {
        if (!browsing) return listOf(null to items)
        val order = listOf(AgentSlashKind.Command, AgentSlashKind.Skill, AgentSlashKind.App)
        val sections = items.groupBy { it.kind }
        return order.mapNotNull { kind -> sections[kind]?.takeIf { it.isNotEmpty() }?.let { kind to it } }
    }

    /** Parses a submitted composer string against [catalog] to distinguish local app vs agent commands. */
    fun parseInvocation(input: String, catalog: List<AgentSlashCommand>): SlashInvocation {
        val trimmed = input.trim()
        val match = INVOCATION_RE.matchEntire(trimmed) ?: return SlashInvocation.None
        val name = match.groupValues[1].lowercase()
        val args = match.groupValues[2].trim()
        val cmd = catalog.firstOrNull { it.name.trim().removePrefix("/").equals(name, ignoreCase = true) } ?: return SlashInvocation.None
        return when (cmd.kind) {
            AgentSlashKind.App -> if (args.isEmpty()) SlashInvocation.App(name) else SlashInvocation.None
            AgentSlashKind.Command, AgentSlashKind.Skill -> SlashInvocation.Agent(cmd.copy(name = cmd.name.trim().removePrefix("/")), args)
        }
    }
}
