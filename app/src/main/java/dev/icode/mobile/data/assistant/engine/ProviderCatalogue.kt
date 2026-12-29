package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.domain.AssistantEffort
import dev.icode.mobile.domain.AssistantModel
import dev.icode.mobile.domain.AssistantModelSpec
import dev.icode.mobile.domain.AssistantProviderKind

/**
 * iCode's built-in model catalogue and capability rules, decoupled from any third-party agent SDK.
 * Unknown models inherit whatever limits and capabilities the user or server declares.
 */
internal object ProviderCatalogue {
    /** Per provider, the built-in models that chat and call tools, with their limits and efforts. */
    val catalogue: Map<AssistantProviderKind, List<AssistantModel>> by lazy {
        AssistantProviderKind.entries.associateWith { kind ->
            specs(kind).distinctBy { it.id }.map { it.toAssistantModel(kind, known = true) }
        }
    }

    /** [spec] with [kind]: the catalogue's facts when known, or what the user said of it. */
    fun model(kind: AssistantProviderKind, spec: AssistantModelSpec): AssistantModel {
        known(kind, spec.id)?.let { return it.toAssistantModel(kind, known = true) }
        return AssistantModel(
            id = spec.id,
            contextWindow = spec.contextWindow,
            maxOutput = spec.maxOutput,
            efforts = efforts(kind, spec.id, spec.reasoning),
            reasons = spec.reasoning,
            images = spec.images,
            documents = false,
            known = false,
        )
    }

    /**
     * A model reported by its server: the catalogue's entry when known, else the server's reported
     * capabilities. Returns null for Ollama models that do not advertise tool calling or clearly
     * non-chat endpoints (embeddings, moderation, speech, image generation).
     */
    fun listed(kind: AssistantProviderKind, entry: ListedModel): AssistantModel? {
        val id = if (kind == AssistantProviderKind.Google) entry.id.removePrefix(GOOGLE_PREFIX) else entry.id
        if (id.isBlank()) return null
        known(kind, id)?.let { return it.toAssistantModel(kind, known = true) }
        if (kind == AssistantProviderKind.Ollama && entry.supportsTools == false) return null
        if (isNonChatModel(id)) return null
        val reasons = entry.reasons == true
        return AssistantModel(
            id = id,
            contextWindow = entry.contextWindow?.takeIf { it > 0L },
            maxOutput = entry.maxOutput?.takeIf { it > 0L },
            efforts = efforts(kind, id, reasons),
            reasons = reasons,
            images = entry.images == true,
            documents = false,
            known = false,
        )
    }

    /** Whether [modelId] on [kind] speaks OpenAI's Responses API only (not Chat Completions). */
    fun isResponsesOnly(kind: AssistantProviderKind, modelId: String): Boolean =
        kind == AssistantProviderKind.OpenAI && known(kind, modelId)?.responsesOnly == true

    /** Gemini 2.x takes a token thinking budget; Gemini 3.x takes a thinking level. */
    fun usesThinkingBudget(modelId: String): Boolean = modelId.removePrefix(GOOGLE_PREFIX).startsWith("gemini-2")

    /**
     * Whether Claude [modelId] thinks to a token budget, as it did up to 4.5. From 4.6 on it takes an effort,
     * and from 4.7 it refuses a budget: a newer or unnumbered Claude is read so too. A model of another name,
     * behind a server that speaks Claude's API, takes the older form.
     */
    fun claudeTakesBudget(modelId: String): Boolean {
        val id = modelId.lowercase()
        if ("claude" !in id) return true
        val version = CLAUDE_VERSION.find(id) ?: return false
        val major = version.groupValues[1].toLongOrNull() ?: return false
        val minor = version.groupValues[2].toLongOrNull() ?: 0L
        return major < 4L || (major == 4L && minor < 6L)
    }

    /** Reasoning efforts supported for [modelId] under [kind] when [reasons] is true. */
    fun efforts(kind: AssistantProviderKind, modelId: String, reasons: Boolean): List<AssistantEffort> {
        if (!reasons) return emptyList()
        return when (kind) {
            AssistantProviderKind.OpenAI -> listOf(AssistantEffort.Minimal, AssistantEffort.Low, AssistantEffort.Medium, AssistantEffort.High)
            AssistantProviderKind.Anthropic -> listOf(AssistantEffort.Low, AssistantEffort.Medium, AssistantEffort.High, AssistantEffort.Max)
            AssistantProviderKind.Google ->
                if (usesThinkingBudget(modelId)) listOf(AssistantEffort.Low, AssistantEffort.Medium, AssistantEffort.High)
                else listOf(AssistantEffort.Low, AssistantEffort.High)
            AssistantProviderKind.Ollama -> listOf(AssistantEffort.On)
            AssistantProviderKind.DeepSeek, AssistantProviderKind.OpenRouter, AssistantProviderKind.OpenAICompatible ->
                listOf(AssistantEffort.Low, AssistantEffort.Medium, AssistantEffort.High)
        }
    }

    private fun known(kind: AssistantProviderKind, id: String): ProviderCatalogueData.Spec? =
        specs(kind).firstOrNull { it.id == id }

    private fun specs(kind: AssistantProviderKind): List<ProviderCatalogueData.Spec> = when (kind) {
        AssistantProviderKind.OpenAI -> ProviderCatalogueData.openAi
        AssistantProviderKind.Anthropic -> ProviderCatalogueData.anthropic
        AssistantProviderKind.Google -> ProviderCatalogueData.google
        AssistantProviderKind.DeepSeek -> ProviderCatalogueData.deepSeek
        AssistantProviderKind.OpenRouter -> ProviderCatalogueData.openRouter
        AssistantProviderKind.Ollama -> ProviderCatalogueData.ollama
        AssistantProviderKind.OpenAICompatible -> emptyList()
    }

    private fun ProviderCatalogueData.Spec.toAssistantModel(kind: AssistantProviderKind, known: Boolean) = AssistantModel(
        id = id,
        contextWindow = contextWindow,
        maxOutput = maxOutput,
        efforts = efforts(kind, id, reasons),
        reasons = reasons,
        images = images,
        documents = documents,
        known = known,
    )

    private fun isNonChatModel(id: String): Boolean {
        val lower = id.lowercase()
        return NON_CHAT_TOKENS.any { token -> lower.contains(token) }
    }

    private const val GOOGLE_PREFIX = "models/"

    /** `claude-opus-4-5-20251101` is 4.5, `claude-3-7-sonnet` 3.7, `claude-sonnet-4-20250514` 4: a date is no minor version. */
    private val CLAUDE_VERSION = Regex("""claude\D*?(\d+)(?:[-.](\d{1,2})(?!\d))?""")
    private val NON_CHAT_TOKENS = listOf("embedding", "embed-", "-embed", "moderation", "whisper", "dall-e", "imagen", "-tts", "gpt-audio", "audio-preview")
}
