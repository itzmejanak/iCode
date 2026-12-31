package dev.icode.mobile.domain

import dev.icode.mobile.domain.voice.SpokenAnswer

/**
 * The one question that waits for the user now, whoever puts it: iCode's assistant, a coding agent or an MCP server
 * (docs/voice-and-phone-control.md). The bubble over the pear shows it, the voice reads it aloud, and a tap or a word
 * answers it, so all three always mean the same.
 */
class Asked(
    val id: String,
    /** What is asked, and in a line what for. */
    val title: String,
    val detail: String = "",
    val no: Answer? = null,
    val yes: Answer? = null,
    /** The answers to choose from, where it is not yes or no. */
    val choices: List<Answer> = emptyList(),
    /** Only a tap says yes: a voice in the room must not. */
    val tapOnly: Boolean = false,
    /** The chat in hand asks it; else no word said in this one may be taken for its answer. */
    val here: Boolean = true,
    /** The user does something on the phone themselves: the question makes room, on one line. */
    val aside: Boolean = false,
    /** What the voice says; as it is written, where nothing else is given. */
    private val read: String? = null,
    /** What the user's own words answer; null where only yes and no do. */
    private val own: ((String) -> ICodeIntent)? = null,
) {
    /** A button: its word and what a tap on it does. */
    data class Answer(val label: String, val does: Does)

    /** What an answer does: it goes to iCode's owners, or the screen it is tapped on opens what it needs. */
    sealed interface Does {
        data class Send(val intents: List<ICodeIntent>) : Does {
            constructor(intent: ICodeIntent) : this(listOf(intent))
        }
        data class Allow(val permission: SystemPermission) : Does
        data object TurnOnPhone : Does
        data object OpenChat : Does
    }

    /** It takes any words for its answer. */
    val open: Boolean get() = own != null

    /** As it is read aloud; what only a tap answers says so. */
    val spoken: String get() = read ?: listOfNotNull(title, detail.takeIf(String::isNotBlank), "Tap to answer".takeIf { tapOnly }).joinToString(" ") { if (it.last() in ENDS) it else "$it." }

    /** What [said] does: nothing where only a tap counts, and null when it is no answer to this. */
    fun answeredBy(said: String): List<ICodeIntent>? {
        val answer = SpokenAnswer.of(said)
        return when {
            own != null -> listOf(own.invoke(said.trim()))
            answer == SpokenAnswer.Yes -> (yes?.does as? Does.Send)?.intents?.takeUnless { tapOnly }.orEmpty()
            answer == SpokenAnswer.No -> (no?.does as? Does.Send)?.intents.orEmpty()
            else -> null
        }
    }

    /** [said] is only its own words, heard back from the loudspeaker; one of its choices is an answer all the same. */
    fun echoedBy(said: String): Boolean {
        fun words(text: String) = SpokenAnswer.words(text).joinToString(" ", " ", " ")
        val heard = words(said)
        return heard.trim().contains(' ') && heard in words(spoken) && choices.none { heard in words(it.label) }
    }

    companion object {
        private const val IN_CHAT = "Answer in Chat"

        /** The longest name its button has room for; the question says it whole. */
        private const val NAME_FITS = 10
        private const val ENDS = ".?!…"

        fun of(now: ICodeSnapshot): Asked? = of(now.assistant, now.mcp.question.takeIf { now.assistant.turn != null || now.codingAgents.runningCommands.isNotEmpty() }, now.codingAgents.pendingActions)

        /** The question of [state]'s turn, else an MCP [server]'s, else a coding agent's own ([pending]). */
        fun of(state: AssistantState, server: McpQuestion? = null, pending: List<AgentPendingAction> = emptyList()): Asked? {
            if (state.turn != null) {
                state.approval?.let { return approval(it, AssistantPlace.name(state.turn.workspace)) }
                state.pause?.let { return pause(it) }
                state.clarification?.let { return clarification(it) }
            }
            if (server != null) return server(server)
            val here = pending.firstOrNull { it.localSessionId == null || state.session == null || it.localSessionId == state.session }
            return here?.let { agent(it, elsewhere = false) } ?: pending.firstOrNull()?.let { agent(it, elsewhere = true) }
        }

        /** An app is allowed for the chat, as its button says; anything else for this once. "Allow once" for an app is in the chat. */
        private fun approval(asked: AssistantApproval, bound: String): Asked {
            fun answer(what: AssistantAnswer) = Does.Send(ICodeIntent.AnswerAssistant(asked.call.id, what))
            val app = asked.reach?.place?.takeIf { it.kind == AssistantElsewhere.Kind.App }
            val title = AssistantPermissions.question(asked, bound)
            val what = AssistantPermissions.detail(asked)
            return Asked(
                id = asked.call.id + asked.reach?.roots.orEmpty(),
                title = title,
                detail = what.takeUnless { title == "$it?" }.orEmpty(),
                no = Answer("No", answer(AssistantAnswer.Deny)),
                yes = if (app != null && !asked.always) Answer("Allow in ${app.name.takeIf { it.length <= NAME_FITS } ?: "App"}", answer(AssistantAnswer.AllowInChat)) else Answer(AssistantPermissions.verb(asked), answer(AssistantAnswer.Allow)),
                tapOnly = asked.always,
            )
        }

        private fun pause(asked: AssistantPause): Asked {
            val given = when {
                asked.permission != null -> Does.Allow(asked.permission)
                asked.kind == AssistantPause.Kind.PhoneControl -> Does.TurnOnPhone
                else -> null
            }
            return Asked(
                id = "${asked.kind}${asked.detail}",
                title = asked.permission?.let { "${it.label} needed" } ?: asked.kind.question,
                detail = asked.detail,
                no = if (given != null) Answer("Not Now", Does.Send(ICodeIntent.DeclineAssistantPause)) else Answer("Stop", Does.Send(ICodeIntent.StopAssistant)),
                yes = Answer(asked.kind.proceed, given ?: Does.Send(ICodeIntent.ContinueAssistant)),
                // Android asks next, and only a finger answers that.
                tapOnly = given != null,
                aside = asked.kind == AssistantPause.Kind.HandOver,
            )
        }

        /** One question with one answer has them as its buttons; several are gone through in the chat, or answered in words. */
        private fun clarification(asked: AssistantClarification): Asked {
            fun reply(with: AssistantReply) = ICodeIntent.ReplyAssistant(asked.call.id, with)
            val first = asked.questions.firstOrNull()
            val single = asked.questions.size == 1 && first?.multiple == false && first.options.isNotEmpty()
            return Asked(
                id = asked.call.id,
                title = first?.text?.trim() ?: AssistantQuestionRules.TITLE,
                detail = if (asked.questions.size > 1) "And ${asked.questions.size - 1} more" else "",
                choices = if (single) first.options.map { Answer(it.label, Does.Send(reply(AssistantReply.Answered(listOf(AssistantQuestion.Answer(chosen = listOf(it.label))))))) } else listOf(Answer(IN_CHAT, Does.OpenChat)),
                read = AssistantQuestionRules.spoken(asked),
                own = { reply(AssistantReply.Said(it)) },
            )
        }

        /** What a server asks may be a secret, or opens a page: it is typed in the chat, or tapped. */
        private fun server(asked: McpQuestion): Asked {
            fun answer(action: McpAnswer.Action) = McpIntent.Answer(McpAnswer(asked.id, action))
            val page = asked.url
            return Asked(
                id = "mcp${asked.id}",
                title = asked.message,
                detail = if (page != null) "${asked.server} opens ${asked.host}" else "${asked.server} asks",
                no = Answer("No", Does.Send(answer(McpAnswer.Action.Decline))),
                yes = if (page != null) Answer("Open", Does.Send(listOf(answer(McpAnswer.Action.Accept), ICodeIntent.OpenExternalUrl(page)))) else Answer(IN_CHAT, Does.OpenChat),
                tapOnly = true,
            )
        }

        /** What a coding agent asks in a way of its own, such as to go on with its plan. */
        private fun agent(asked: AgentPendingAction, elsewhere: Boolean): Asked {
            fun answer(decision: String, words: String = "") = CodingAgentIntent.AnswerAgentAction(asked, decision, answer = words)
            val question = asked.kind == "question"
            val who = if (elsewhere) "${asked.agent.displayName}, in another chat" else asked.agent.displayName
            return Asked(
                id = asked.id,
                title = asked.title,
                detail = listOf(who, asked.detail).filter(String::isNotBlank).joinToString(" · "),
                no = Answer("No", Does.Send(answer("deny"))).takeUnless { question },
                yes = Answer("Allow", Does.Send(answer("approve"))).takeUnless { question },
                choices = when {
                    !question -> emptyList()
                    asked.options.isEmpty() -> listOf(Answer(IN_CHAT, Does.OpenChat))
                    else -> asked.options.map { Answer(it, Does.Send(answer("answer", it))) }
                },
                tapOnly = elsewhere,
                here = !elsewhere,
                own = if (question && !elsewhere) { said -> answer("answer", said) } else null,
            )
        }
    }
}
