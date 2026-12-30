package dev.icode.mobile.domain

import java.util.Locale

/** Filter chip selection for the unified search-first answerer command sheet. */
sealed interface AnswererFilter {
    data object All : AnswererFilter
    data object BuiltIn : AnswererFilter
    data class Agent(val kind: CodingAgentKind) : AnswererFilter
}

/** One searchable model row spanning iCode Built-in providers and installed coding agents. */
data class AnswererModelItem(
    val key: String,
    val source: AnswererFilter,
    val title: String,
    val subtitle: String,
    val modelId: String,
    val providerId: String = "",
    val provider: AssistantProvider? = null,
    val agentModel: AgentModelOption? = null,
    val selected: Boolean = false,
    val needsAuth: Boolean = false,
) {
    val choice: ModelChoice get() = (source as? AnswererFilter.Agent)?.let { AgentChoice(it.kind, modelId) } ?: AssistantChoice(providerId, modelId)
}

/**
 * Pure filtering, ranking, and formatting rules for Variant C (Search-First Command Sheet)
 * and agent authentication indicators.
 */
object AnswererSearchRules {
    /** Only installed agents belong in daily switching surfaces. */
    fun installedAgents(agents: CodingAgentsState): List<CodingAgentKind> =
        CodingAgentKind.entries.filter { agents.statusOf(it).installed }

    /** True when an agent reports not signed in and has no synced iCode providers to fall back on. */
    fun needsAuth(status: CodingAgentStatus): Boolean =
        status.signedIn == false && status.providerCount == 0

    /** Ranked model rows across iCode Built-in and every installed coding agent, the one chosen for [purpose] first. */
    fun items(
        assistant: AssistantState,
        agents: CodingAgentsState,
        filter: AnswererFilter,
        query: String,
        purpose: ModelPurpose = ModelPurpose.Chat,
    ): List<AnswererModelItem> {
        val tokens = query.trim().lowercase(Locale.ROOT).split(WHITESPACE).filter { it.isNotEmpty() }
        val chosen = ModelChoices.chosen(purpose, assistant.settings, agents)
        // With nothing chosen for it, the chat's models come first.
        val near = chosen ?: ModelChoices.ofChat(assistant.settings, agents)
        val installed = installedAgents(agents)
        val candidates = buildList {
            if (filter == AnswererFilter.All || filter == AnswererFilter.BuiltIn) {
                assistant.settings.providers.forEach { provider ->
                    provider.models.forEach { model ->
                        val selected = chosen == AssistantChoice(provider.id, model.id)
                        val hay = "${model.id} ${provider.name} ${provider.id} icode built-in".lowercase(Locale.ROOT)
                        if (tokens.all { it in hay }) {
                            add(
                                RankedItem(
                                    item = AnswererModelItem(
                                        key = "builtin:${provider.id}:${model.id}",
                                        source = AnswererFilter.BuiltIn,
                                        title = model.id,
                                        subtitle = builtInSubtitle(provider.name, model),
                                        modelId = model.id,
                                        providerId = provider.id,
                                        provider = provider,
                                        selected = selected,
                                    ),
                                    score = rank(selected, activeSource = near !is AgentChoice, isBuiltIn = true, model.id, model.id, tokens),
                                ),
                            )
                        }
                    }
                }
            }
            installed.forEach { kind ->
                if (filter != AnswererFilter.All && filter != AnswererFilter.Agent(kind)) return@forEach
                val authNeeded = needsAuth(agents.statusOf(kind))
                val agentModels = agents.models[kind].orEmpty()
                agentModels.forEach { model ->
                    val selected = chosen == AgentChoice(kind, model.id)
                    val hay = "${model.name} ${model.id} ${model.provider} ${kind.displayName} ${kind.id}".lowercase(Locale.ROOT)
                    if (tokens.all { it in hay }) {
                        add(
                            RankedItem(
                                item = AnswererModelItem(
                                    key = "agent:${kind.id}:${model.id}",
                                    source = AnswererFilter.Agent(kind),
                                    title = model.name.ifBlank { model.id },
                                    subtitle = agentSubtitle(kind, model, authNeeded),
                                    modelId = model.id,
                                    providerId = model.provider,
                                    agentModel = model,
                                    selected = selected,
                                    needsAuth = authNeeded,
                                ),
                                score = rank(selected, activeSource = (near as? AgentChoice)?.agent == kind, isBuiltIn = false, model.name, model.id, tokens),
                            ),
                        )
                    }
                }
            }
        }
        return candidates.sortedWith(compareBy({ it.score }, { it.item.title.lowercase(Locale.ROOT) })).map { it.item }
    }

    /** The commit messages' first row: the chat's model writes them, whichever it is. Null while the chat has none. */
    fun sameAsChat(assistant: AssistantState, agents: CodingAgentsState): AnswererModelItem? {
        val chat = ModelChoices.chat(assistant.settings, agents) ?: return null
        val own = chat as? ModelInUse.Own
        return AnswererModelItem(
            key = "same-as-chat",
            source = (chat as? ModelInUse.Agent)?.let { AnswererFilter.Agent(it.kind) } ?: AnswererFilter.BuiltIn,
            title = "Same as chat",
            subtitle = "Now ${ModelChoices.label(chat)}",
            modelId = own?.model?.id ?: (chat as? ModelInUse.Agent)?.model.orEmpty(),
            providerId = own?.provider?.id.orEmpty(),
            provider = own?.provider,
            selected = ModelChoices.ofCommits(assistant.settings, agents) == null,
        )
    }

    /** Cycles an external agent's wire variant: Auto ("") -> each level -> back to Auto (""). */
    fun nextVariant(variants: List<String>, current: String?): String {
        if (variants.isEmpty()) return ""
        val idx = if (current.isNullOrBlank()) -1 else variants.indexOfFirst { it.equals(current, ignoreCase = true) }
        return if (idx == variants.lastIndex) "" else variants[idx + 1]
    }

    /** Cycles a built-in model's reasoning effort: Auto (null) -> each level -> back to Auto (null). */
    fun nextEffort(efforts: List<AssistantEffort>, current: AssistantEffort?): AssistantEffort? {
        if (efforts.isEmpty()) return null
        val idx = if (current == null) -1 else efforts.indexOf(current)
        return if (idx == efforts.lastIndex) null else efforts[idx + 1]
    }

    /** Formats a wire variant/effort token such as `very_high` -> `Very high`. */
    fun formatVariantLabel(raw: String): String =
        raw.replace('_', ' ').replace('-', ' ').trim()
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }

    /** Formats a token context window into concise `1M` / `200K` notation. */
    fun formatContextWindow(tokens: Long?): String? = when {
        tokens == null || tokens < 1_000L -> null
        tokens >= 1_000_000L -> {
            val tenths = tokens / 100_000L
            if (tenths % 10L == 0L) "${tenths / 10L}M" else "${tenths / 10L}.${tenths % 10L}M"
        }
        else -> "${tokens / 1_000L}K"
    }

    private fun builtInSubtitle(providerName: String, model: AssistantModel): String = buildList {
        add("iCode")
        if (providerName.isNotBlank()) add(providerName)
        formatContextWindow(model.contextWindow)?.let(::add)
        if (model.reasons) add("Reasoning")
        if (model.images) add("Images")
        if (model.documents) add("PDFs")
    }.joinToString(" · ")

    private fun agentSubtitle(kind: CodingAgentKind, model: AgentModelOption, needsAuth: Boolean): String = buildList {
        add(kind.displayName)
        if (needsAuth) {
            add("Sign in to use")
        } else {
            val prov = model.provider.trim()
            if (prov.isNotEmpty() && !prov.equals(kind.displayName, ignoreCase = true)) add(prov)
            formatContextWindow(model.contextWindow)?.let(::add)
            if (model.reasoning) add("Reasoning")
            if (model.images) add("Images")
        }
    }.joinToString(" · ")

    private fun rank(
        selected: Boolean,
        activeSource: Boolean,
        isBuiltIn: Boolean,
        title: String,
        modelId: String,
        tokens: List<String>,
    ): Int {
        if (selected) return 0
        val t = title.lowercase(Locale.ROOT)
        val id = modelId.lowercase(Locale.ROOT)
        val first = tokens.firstOrNull()
        val matchRank = when {
            first == null -> 0
            t == first || id == first -> 1
            t.startsWith(first) || id.startsWith(first) -> 2
            else -> 3
        }
        val sourceRank = when {
            activeSource -> 0
            isBuiltIn -> 1
            else -> 2
        }
        return 10 + matchRank * 10 + sourceRank
    }

    private data class RankedItem(val item: AnswererModelItem, val score: Int)
    private val WHITESPACE = Regex("\\s+")
}
