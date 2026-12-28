package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.StoredProvider
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.CodingAgentKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Pure payload builders, drift checks, and slug/URL mapping for [AgentProviderSync]. */
internal object AgentProviderSyncPayloads {
    const val MANAGED_PREFIX = "icode-"
    const val DSH_KEY_PREFIX = "dsh-key-"

    fun slugOf(providerId: String): String =
        MANAGED_PREFIX + providerId.lowercase().replace(Regex("[^a-z0-9-]+"), "-").trim('-').take(28).ifEmpty { "provider" }

    fun dshCustomKeyEnv(slug: String): String = "ANTIGEM_DSH_KEY_${slug.uppercase().replace('-', '_')}"

    fun dshEnvFor(kind: AssistantProviderKind): String? = when (kind) {
        AssistantProviderKind.OpenAI -> "OPENAI_API_KEY"
        AssistantProviderKind.Anthropic -> "ANTHROPIC_API_KEY"
        AssistantProviderKind.Google -> "GEMINI_API_KEY"
        AssistantProviderKind.DeepSeek -> "DEEPSEEK_API_KEY"
        AssistantProviderKind.OpenRouter -> "OPENROUTER_API_KEY"
        AssistantProviderKind.Ollama, AssistantProviderKind.OpenAICompatible -> null
    }

    fun restPath(kind: CodingAgentKind): String = when {
        kind.capabilities.isOpenCodeProtocol -> "${kind.apiPrefix}/custom-providers"
        kind == CodingAgentKind.DeepSeekHarness -> "/api/dsh/config"
        else -> "${kind.apiPrefix}/providers"
    }

    fun baseUrlFor(kind: AssistantProviderKind, configured: String?): String? =
        configured?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: when (kind) {
            AssistantProviderKind.OpenAI -> "https://api.openai.com/v1"
            AssistantProviderKind.Anthropic -> "https://api.anthropic.com"
            AssistantProviderKind.OpenRouter -> "https://openrouter.ai/api/v1"
            AssistantProviderKind.Google -> "https://generativelanguage.googleapis.com/v1beta/openai"
            AssistantProviderKind.DeepSeek -> "https://api.deepseek.com/v1"
            AssistantProviderKind.Ollama -> kind.defaultBaseUrl
            AssistantProviderKind.OpenAICompatible -> null
        }

    fun unsupportedReason(kind: CodingAgentKind, p: StoredProvider, c: AssistantConnection?): String? = when {
        p.models.isEmpty() -> "Add at least one model in iCode"
        kind == CodingAgentKind.Codex && p.kind == AssistantProviderKind.Anthropic -> "Codex requires OpenAI-compatible API"
        kind == CodingAgentKind.Claude && p.kind != AssistantProviderKind.Anthropic && p.kind != AssistantProviderKind.OpenRouter -> "Claude requires Anthropic or OpenRouter"
        kind == CodingAgentKind.Claude && c?.apiKey.isNullOrBlank() -> "Add an API key in iCode"
        kind == CodingAgentKind.Antigravity && p.kind != AssistantProviderKind.Google -> "Antigravity requires a Google Gemini provider"
        kind == CodingAgentKind.Antigravity && c?.apiKey.isNullOrBlank() -> "Add a Gemini API key in iCode"
        baseUrlFor(p.kind, c?.baseUrl) == null -> "Enter a base URL in iCode"
        else -> null
    }

    fun isRestOutdated(p: StoredProvider, c: AssistantConnection?, remote: JsonObject): Boolean {
        val base = baseUrlFor(p.kind, c?.baseUrl)?.trimEnd('/') ?: return true
        if (remote.str("name")?.trim() != p.name.trim()) return true
        if (remote.str("base_url")?.trimEnd('/') != base) return true
        if (modelIds(p) != remoteModelIds(remote)) return true
        val remoteHasKey = remote.bool("has_api_key")
        return remoteHasKey != null && remoteHasKey != !c?.apiKey.isNullOrBlank()
    }

    fun isDshOutdated(p: StoredProvider, c: AssistantConnection?, remote: JsonObject, remoteHasKey: Boolean): Boolean {
        val base = baseUrlFor(p.kind, c?.baseUrl)?.trimEnd('/') ?: return true
        return remote.str("name")?.trim() != p.name.trim() || remote.str("base_url")?.trimEnd('/') != base ||
            modelIds(p) != remoteModelIds(remote) || remoteHasKey != !c?.apiKey.isNullOrBlank()
    }

    fun bodyFor(kind: CodingAgentKind, p: StoredProvider, c: AssistantConnection, slug: String): JsonObject? {
        val base = baseUrlFor(p.kind, c.baseUrl) ?: return null
        return when {
            kind.capabilities.isOpenCodeProtocol -> buildJsonObject {
                put("id", slug); put("name", p.name); put("base_url", base)
                put("kind", if (p.kind == AssistantProviderKind.Anthropic) "anthropic" else "openai")
                c.apiKey?.takeIf { it.isNotBlank() }?.let { put("api_key", it) }
                put("models", modelsArray(p, includeReasoning = true, includeContext = false))
            }
            kind == CodingAgentKind.Codex -> if (p.kind == AssistantProviderKind.Anthropic) null else buildJsonObject {
                put("id", slug); put("name", p.name); put("base_url", base)
                c.apiKey?.takeIf { it.isNotBlank() }?.let { put("api_key", it) }
                put("models", modelsArray(p, includeReasoning = false, includeContext = true))
            }
            kind == CodingAgentKind.Claude -> {
                val key = c.apiKey?.takeIf { it.isNotBlank() } ?: return null
                if (p.kind != AssistantProviderKind.Anthropic && p.kind != AssistantProviderKind.OpenRouter) return null
                buildJsonObject {
                    put("id", slug); put("name", p.name); put("base_url", base); put("api_key", key)
                    put("auth_mode", if (p.kind == AssistantProviderKind.Anthropic) "x-api-key" else "bearer")
                    put("models", buildJsonArray { p.models.forEach { m -> add(buildJsonObject { put("id", m.id); put("name", m.id); if (m.reasoning) put("can_think", true) }) } })
                }
            }
            kind == CodingAgentKind.Antigravity -> {
                val key = c.apiKey?.takeIf { it.isNotBlank() } ?: return null
                if (p.kind != AssistantProviderKind.Google) return null
                buildJsonObject {
                    put("id", slug); put("name", p.name); put("base_url", base); put("api_key", key)
                    put("models", modelsArray(p, includeReasoning = true, includeContext = true))
                }
            }
            else -> null
        }
    }

    fun dshCustomBody(p: StoredProvider, base: String, slug: String): JsonObject = buildJsonObject {
        put("id", slug); put("name", p.name); put("base_url", base); put("api", "openai-completions")
        put("models", buildJsonArray {
            p.models.forEach { m ->
                add(buildJsonObject {
                    put("id", m.id); put("name", m.id)
                    m.contextWindow?.let { put("context", it) }
                    if (m.images) put("images", true)
                    if (m.reasoning) put("reasoning", true)
                })
            }
        })
    }

    private fun modelsArray(p: StoredProvider, includeReasoning: Boolean, includeContext: Boolean): JsonArray = buildJsonArray {
        p.models.forEach { m ->
            add(buildJsonObject {
                put("id", m.id); put("name", m.id)
                if (includeReasoning && m.reasoning) put("reasoning", true)
                if (includeContext) {
                    m.contextWindow?.let { put("context_length", it) }
                    m.maxOutput?.let { put("max_output_tokens", it) }
                }
                if (m.images) put("images", true)
            })
        }
    }

    private fun modelIds(p: StoredProvider): List<String> = p.models.map { it.id }.sorted()
    private fun remoteModelIds(obj: JsonObject): List<String> = obj.arr("models").orEmpty().mapNotNull { it.asObj()?.str("id") }.sorted()
}
