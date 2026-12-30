package dev.icode.mobile.domain

/**
 * What the next message may carry, by who answers it: the active coding agent, or else the built-in
 * assistant. The page, the floating panel and the act of sending ask here, so a warning, the Send
 * button and what a tap on it does never disagree (#95).
 */
object ComposerRules {
    /** Why files of these [kinds] cannot go to who answers next, naming its model; null when they can. */
    fun problem(state: AssistantState, agents: CodingAgentsState, kinds: Collection<AssistantAttachmentKind>): String? {
        val agent = agents.activeAgent ?: return AssistantRules.attachmentProblem(kinds, state.settings.model)
        val model = agents.modelOf(agent) ?: return null
        return AssistantRules.attachmentProblem(kinds, AssistantModel(model.name.ifBlank { model.id }, images = model.images, documents = true))
    }

    /** Whether [draft] with files of these [kinds] can be sent now. An agent at work takes it in line; the built-in assistant does not. */
    fun sendable(state: AssistantState, agents: CodingAgentsState, draft: String, kinds: Collection<AssistantAttachmentKind>): Boolean = when {
        state.replying -> draft.isNotBlank() && kinds.isEmpty()
        draft.isBlank() && kinds.isEmpty() -> false
        agents.activeAgent == null && state.running -> false
        else -> problem(state, agents, kinds) == null
    }
}
