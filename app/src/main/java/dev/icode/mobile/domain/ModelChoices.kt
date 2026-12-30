package dev.icode.mobile.domain

/** A model to answer or write with: a provider's ([AssistantChoice]) or a coding agent's ([AgentChoice]). */
sealed interface ModelChoice

/** A coding agent's model; null: the one the agent takes by itself. */
data class AgentChoice(val agent: CodingAgentKind, val model: String?) : ModelChoice

/** What a [ModelChoice] comes to now, and in which words it is said. */
sealed interface ModelInUse {
    val name: String

    /** Who runs it: iCode, or the agent. */
    val from: String

    data class Own(val provider: AssistantProvider, val model: AssistantModel) : ModelInUse {
        override val name get() = model.id
        override val from get() = "iCode"
    }

    data class Agent(val kind: CodingAgentKind, val model: String?, override val name: String) : ModelInUse {
        override val from get() = kind.displayName
    }
}

/** What a model is chosen for. */
enum class ModelPurpose { Chat, Commits }

/**
 * The one place that says which model the chat uses and which one writes commit messages: the settings' row, the
 * picker and the writer all ask here, so that none of them names another model than the one at work.
 */
object ModelChoices {
    fun ofChat(settings: AssistantSettings, agents: CodingAgentsState): ModelChoice? =
        agents.activeAgent?.let { AgentChoice(it, agents.selectedModel[it]?.ifBlank { null }) } ?: settings.choice

    /** The model chosen for commit messages, while it is still there; null: the chat's writes them. */
    fun ofCommits(settings: AssistantSettings, agents: CodingAgentsState): ModelChoice? =
        settings.commitChoice?.takeIf { choice ->
            when (choice) {
                is AssistantChoice -> own(settings, choice) != null
                // Before the agents were asked, none counts as installed: that is not yet a reason to use another.
                is AgentChoice -> (!agents.checked || agents.statusOf(choice.agent).installed) &&
                    agents.models[choice.agent].orEmpty().let { models -> models.isEmpty() || choice.model == null || models.any { it.id == choice.model } }
            }
        }

    fun chosen(purpose: ModelPurpose, settings: AssistantSettings, agents: CodingAgentsState): ModelChoice? =
        if (purpose == ModelPurpose.Chat) ofChat(settings, agents) else ofCommits(settings, agents)

    fun chat(settings: AssistantSettings, agents: CodingAgentsState): ModelInUse? = inUse(ofChat(settings, agents), settings, agents)

    /** What writes commit messages; null while nothing can. */
    fun commitWriter(settings: AssistantSettings, agents: CodingAgentsState): ModelInUse? =
        inUse(ofCommits(settings, agents) ?: ofChat(settings, agents), settings, agents)

    /** "Same as chat · Big Pickle · LarpCode"; null while nothing can write. */
    fun commitLabel(settings: AssistantSettings, agents: CodingAgentsState): String? = commitWriter(settings, agents)?.let { writer ->
        listOfNotNull("Same as chat".takeIf { ofCommits(settings, agents) == null }, label(writer)).joinToString(" · ")
    }

    fun label(model: ModelInUse): String = listOf(model.name, model.from).distinct().joinToString(" · ")

    private fun inUse(choice: ModelChoice?, settings: AssistantSettings, agents: CodingAgentsState): ModelInUse? = when (choice) {
        null -> null
        is AssistantChoice -> own(settings, choice)
        is AgentChoice -> ModelInUse.Agent(
            choice.agent, choice.model,
            agents.models[choice.agent]?.firstOrNull { it.id == choice.model }?.name?.ifBlank { null }
                ?: choice.model?.substringAfterLast('/')?.ifBlank { null } ?: choice.agent.displayName,
        )
    }

    private fun own(settings: AssistantSettings, choice: AssistantChoice): ModelInUse.Own? {
        val provider = settings.providers.firstOrNull { it.id == choice.provider } ?: return null
        return provider.models.firstOrNull { it.id == choice.model }?.let { ModelInUse.Own(provider, it) }
    }
}
