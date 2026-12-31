package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AssistantQuestion
import dev.icode.mobile.domain.AssistantQuestionRules
import dev.icode.mobile.domain.AssistantReply
import dev.icode.mobile.domain.CodingAgentKind
import kotlinx.serialization.json.JsonObject

/** Structured native question from any coding agent routed into iCode's single [AssistantQuestions] UI. */
internal data class AgentQuestionRequest(
    val action: AgentPendingAction,
    val keys: List<String>,
    val questions: List<AssistantQuestion>,
)

/** Encoded payload delivered to `POST /api/attention/answer`. */
internal data class AttentionAnswerPayload(
    val decision: String,
    val answer: String = "",
    val answers: Map<String, List<String>> = emptyMap(),
    val custom: Map<String, String> = emptyMap(),
    val message: String = "",
)

/**
 * Harness-agnostic translator converting each coding agent's native question/form schema into
 * iCode's unified [AssistantQuestion] model, and encoding [AssistantReply] back for `icode-agentd`.
 */
internal object AgentQuestionBridge {
    fun fromCodex(id: String, sessionId: String, params: JsonObject): AgentQuestionRequest? {
        val rawQs = params.arr("questions") ?: return null
        val keys = mutableListOf<String>()
        val questions = rawQs.mapNotNull { el ->
            val q = el.asObj() ?: return@mapNotNull null
            val text = q.str("question")?.ifBlank { null } ?: q.str("header")?.ifBlank { null } ?: return@mapNotNull null
            val key = q.str("id")?.ifBlank { null } ?: text
            val header = headerOf(q.str("header"), text, keys.size + 1)
            val options = q.arr("options").orEmpty().mapNotNull(::parseOption)
            val multiple = q.bool("multiSelect") == true || q.bool("multiple") == true
            keys += key
            AssistantQuestion(header = header, text = text, options = options, multiple = multiple)
        }
        return buildRequest(id, CodingAgentKind.Codex, sessionId, keys, questions)
    }

    fun fromDsh(id: String, sessionId: String, params: JsonObject): AgentQuestionRequest? {
        val rawQs = params.arr("questions") ?: return null
        val firstIntent = rawQs.firstOrNull()?.asObj()?.obj("intent")?.str("kind")
        if (firstIntent == "plan-review") return null // Plan reviews stay on the approval card.
        val keys = mutableListOf<String>()
        val questions = rawQs.mapNotNull { el ->
            val q = el.asObj() ?: return@mapNotNull null
            val text = q.str("question")?.ifBlank { null } ?: q.str("header")?.ifBlank { null } ?: return@mapNotNull null
            val key = q.str("id")?.ifBlank { null } ?: text
            val header = headerOf(q.str("header"), text, keys.size + 1)
            val options = q.arr("options").orEmpty().mapNotNull(::parseOption)
            val multiple = q.bool("multiSelect") == true || q.bool("multi_select") == true
            keys += key
            AssistantQuestion(header = header, text = text, options = options, multiple = multiple)
        }
        return buildRequest(id, CodingAgentKind.DeepSeekHarness, sessionId, keys, questions)
    }

    fun fromClaude(id: String, sessionId: String, input: JsonObject?): AgentQuestionRequest? {
        val rawQs = input?.arr("questions") ?: return null
        val keys = mutableListOf<String>()
        val questions = rawQs.mapNotNull { el ->
            val q = el.asObj() ?: return@mapNotNull null
            val text = q.str("question")?.ifBlank { null } ?: q.str("header")?.ifBlank { null } ?: return@mapNotNull null
            val header = headerOf(q.str("header"), text, keys.size + 1)
            val options = q.arr("options").orEmpty().mapNotNull(::parseOption)
            val multiple = q.bool("multiSelect") == true || q.bool("multiple") == true
            keys += text
            AssistantQuestion(header = header, text = text, options = options, multiple = multiple)
        }
        return buildRequest(id, CodingAgentKind.Claude, sessionId, keys, questions)
    }

    /** The form of a first web search, which was allowed before it came: `icode-agentd` answers it, for every chat. */
    fun isWebSearchConsent(form: JsonObject): Boolean =
        form.obj("metadata")?.str("kind") == "websearch.provider" &&
            form.arr("fields").orEmpty().any { field -> field.asObj()?.arr("options").orEmpty().any { it.asObj()?.str("value") == "allow" } }

    fun fromOpenCode(
        sessionId: String,
        form: JsonObject,
        kind: CodingAgentKind = CodingAgentKind.OpenCode,
    ): AgentQuestionRequest? {
        val id = form.str("id")?.takeIf { it.isNotBlank() } ?: return null
        val fields = form.arr("fields") ?: return null
        val isQuestionForm = form.obj("metadata")?.str("kind") == "question"
        val keys = mutableListOf<String>()
        val questions = fields.mapNotNull { el ->
            val f = el.asObj() ?: return@mapNotNull null
            val type = f.str("type").orEmpty()
            if (f.bool("hidden") == true || type == "external") return@mapNotNull null
            val key = f.str("key")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = f.str("title").orEmpty()
            val desc = f.str("description").orEmpty()
            val text = (if (isQuestionForm) desc.ifBlank { title } else title.ifBlank { desc }).ifBlank { key }
            val header = headerOf(if (isQuestionForm) title else key, text, keys.size + 1)
            val options = when (type) {
                "boolean" -> listOf(AssistantQuestion.Option("Yes", ""), AssistantQuestion.Option("No", ""))
                else -> f.arr("options").orEmpty().mapNotNull { optEl ->
                    val o = optEl.asObj() ?: return@mapNotNull null
                    val label = o.str("label")?.ifBlank { null } ?: o.str("value")?.ifBlank { null } ?: return@mapNotNull null
                    AssistantQuestion.Option(label, o.str("description").orEmpty())
                }
            }
            keys += key
            AssistantQuestion(header = header, text = text, options = options, multiple = type == "multiselect")
        }
        return buildRequest(id, kind, sessionId, keys, questions)
    }

    fun toAttentionAnswer(request: AgentQuestionRequest, reply: AssistantReply): AttentionAnswerPayload = when (reply) {
        AssistantReply.Skipped -> AttentionAnswerPayload(decision = "deny")
        is AssistantReply.Said -> {
            val text = reply.text.trim()
            val custom = request.keys.firstOrNull()?.let { mapOf(it to text) }.orEmpty()
            AttentionAnswerPayload(decision = "answer", answer = text, custom = custom, message = text)
        }
        is AssistantReply.Answered -> {
            val answers = linkedMapOf<String, List<String>>()
            val custom = linkedMapOf<String, String>()
            request.keys.forEachIndexed { idx, key ->
                val ans = reply.answers.getOrNull(idx) ?: return@forEachIndexed
                if (ans.chosen.isNotEmpty()) answers[key] = ans.chosen
                ans.own?.trim()?.takeIf { it.isNotEmpty() }?.let { custom[key] = it }
            }
            val singleVal = if (request.keys.size == 1) {
                val onlyKey = request.keys.single()
                custom[onlyKey] ?: answers[onlyKey]?.singleOrNull().orEmpty()
            } else ""
            AttentionAnswerPayload(decision = "answer", answer = singleVal, answers = answers, custom = custom)
        }
    }

    private fun parseOption(el: kotlinx.serialization.json.JsonElement): AssistantQuestion.Option? {
        val o = el.asObj() ?: return null
        val label = o.str("label")?.takeIf { it.isNotBlank() } ?: return null
        return AssistantQuestion.Option(label, o.str("description").orEmpty())
    }

    private fun headerOf(raw: String?, fallback: String, index: Int): String =
        (raw?.trim()?.ifBlank { null } ?: fallback.trim().ifBlank { "Q$index" }).take(AssistantQuestionRules.MAX_HEADER)

    private fun buildRequest(
        id: String,
        agent: CodingAgentKind,
        sessionId: String,
        keys: List<String>,
        questions: List<AssistantQuestion>,
    ): AgentQuestionRequest? {
        if (questions.isEmpty() || keys.size != questions.size) return null
        val first = questions.first()
        val action = AgentPendingAction(
            id = id,
            agent = agent,
            chatId = sessionId,
            kind = "question",
            title = first.text,
            detail = "",
            options = if (questions.size == 1 && !first.multiple) first.options.map { it.label } else emptyList(),
        )
        return AgentQuestionRequest(action, keys, questions)
    }
}
