package dev.icode.mobile.domain

import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import java.net.URI

/**
 * Resolves AI providers, models, and speech providers to canonical bundled SVG icon IDs
 * (`app/src/main/assets/ai-icons/icons/<id>.svg`). Pure domain logic — zero Android imports.
 */
object AiIconResolver {
    /** Canonical icon ID for a provider kind on its own (e.g. Add Provider sheet); null for generic OpenAI-compatible. */
    fun resolveProviderKind(kind: AssistantProviderKind): String? = when (kind) {
        AssistantProviderKind.OpenAI -> "openai"
        AssistantProviderKind.Anthropic -> "anthropic"
        AssistantProviderKind.Google -> "gemini"
        AssistantProviderKind.DeepSeek -> "deepseek"
        AssistantProviderKind.OpenRouter -> "openrouter"
        AssistantProviderKind.Ollama -> "ollama"
        AssistantProviderKind.OpenAICompatible -> null
    }

    /** Canonical icon ID for a configured assistant provider; falls back to host & display name for OpenAI-compatible. */
    fun resolveProvider(provider: AssistantProvider): String? =
        resolveProvider(provider.kind, provider.name, provider.baseUrl)

    /** Canonical icon ID for an assistant provider's kind, display [name], and optional [baseUrl]. */
    fun resolveProvider(kind: AssistantProviderKind, name: String? = null, baseUrl: String? = null): String? =
        resolveProviderKind(kind) ?: resolveHost(baseUrl) ?: resolveName(name)

    /** Canonical icon ID for a [modelId] served by [provider]; resolves the model's own lab before falling back to [provider]. */
    fun resolveModel(modelId: String?, provider: AssistantProvider?): String? =
        resolveModel(modelId, provider?.kind, provider?.name, provider?.baseUrl)

    /**
     * Resolves a [modelId] to its model family / lab icon ID (crucial for OpenRouter, Ollama, and
     * OpenAI-compatible gateways that host many labs), falling back to the host provider's icon.
     */
    fun resolveModel(
        modelId: String?,
        providerKind: AssistantProviderKind? = null,
        providerName: String? = null,
        baseUrl: String? = null,
    ): String? {
        val raw = modelId?.trim()?.lowercase().orEmpty()
        if (raw.isNotEmpty()) {
            resolveModelId(raw)?.let { return it }
        }
        return providerKind?.let { resolveProvider(it, providerName, baseUrl) }
            ?: resolveHost(baseUrl)
            ?: resolveName(providerName)
    }

    /** Canonical icon ID for a speech provider kind on its own. */
    fun resolveSpeechKind(kind: SpeechProviderKind): String? = when (kind) {
        SpeechProviderKind.Android -> "android"
        SpeechProviderKind.AssemblyAI -> "assemblyai"
        SpeechProviderKind.OpenAI -> "openai"
        SpeechProviderKind.Deepgram -> "deepgram"
        SpeechProviderKind.Google -> "googlecloud"
        SpeechProviderKind.Azure -> "azure"
        SpeechProviderKind.ElevenLabs -> "elevenlabs"
        SpeechProviderKind.OpenAICompatible, SpeechProviderKind.Local -> null
    }

    /** Canonical icon ID for a configured speech provider. */
    fun resolveSpeechProvider(provider: SpeechProvider): String? =
        resolveSpeechKind(provider.kind) ?: resolveHost(provider.address) ?: resolveName(provider.name)

    internal fun resolveModelId(raw: String): String? {
        val cleaned = stripWrappers(raw)
        if (cleaned.isEmpty()) return null

        val (vendor, slug) = splitVendorAndSlug(cleaned)

        // OpenRouter's own meta-routing models (`openrouter/auto`, `openrouter/free`, etc.)
        if (vendor == "openrouter") return "openrouter"

        // Special composite slugs where the vendor or inner brand wins over an outer base architecture
        // (e.g. `nvidia/llama-3.1-nemotron-70b`, `nousresearch/hermes-3-llama-3.1`).
        if (slug.contains("nemotron")) return "nvidia"
        if (vendor == "z-ai" || vendor == "zai") return "zai"

        // 1. Specific model family match on the normalized slug.
        matchModelSlug(slug)?.let { return it }

        // 2. Vendor namespace match (e.g. `anthropic/new-model`, `x-ai/new-model`, `google/new-model`).
        vendor?.let { AiIconTables.VENDORS[it] }?.let { return it }

        // 3. Fallback when an Ollama/HF filename places the family after an org token (`foo-deepseek-r1`).
        return matchEmbeddedFamily(slug)
    }

    private fun stripWrappers(raw: String): String {
        var s = raw.trim().lowercase()
        // OpenAI fine-tune syntax: `ft:gpt-4o-mini:org:suffix:id`
        if (s.startsWith("ft:")) {
            s = s.removePrefix("ft:").substringBefore(':')
        }
        // Strip gateway / registry prefixes.
        for (prefix in GATEWAY_PREFIXES) {
            if (s.startsWith(prefix)) {
                s = s.removePrefix(prefix)
                // `hf.co/<uploader>/<repo>` -> drop the uploader segment.
                if (prefix == "hf.co/" || prefix == "huggingface.co/") {
                    val slash = s.indexOf('/')
                    if (slash > 0) s = s.substring(slash + 1)
                }
            }
        }
        // Strip AWS Bedrock cross-region routing prefixes (`us.`, `eu.`, `apac.`, `global.`).
        for (region in BEDROCK_REGIONS) {
            if (s.startsWith(region)) {
                s = s.removePrefix(region)
                break
            }
        }
        // Strip tag / version suffixes (`:free`, `:70b-q4_k_m`, `@20250514`).
        val colon = s.indexOf(':')
        if (colon > 0) s = s.substring(0, colon)
        val at = s.indexOf('@')
        if (at > 0) s = s.substring(0, at)
        return s.trim('/')
    }

    private fun splitVendorAndSlug(cleaned: String): Pair<String?, String> {
        val slash = cleaned.lastIndexOf('/')
        if (slash > 0) {
            val head = cleaned.substring(0, slash)
            val vendor = head.substringAfterLast('/')
            val slug = cleaned.substring(slash + 1)
            return vendor to slug
        }
        // Bedrock dotted vendor format: `anthropic.claude-3-7-sonnet-...`, `amazon.nova-pro-v1`.
        val dot = cleaned.indexOf('.')
        if (dot > 0) {
            val prefix = cleaned.substring(0, dot)
            if (prefix in AiIconTables.VENDORS) {
                return prefix to cleaned.substring(dot + 1)
            }
        }
        return null to cleaned
    }

    private fun matchModelSlug(slug: String): String? {
        // OpenAI reasoning series: `o1`, `o3`, `o4` (boundary-strict so `olmo`/`cohere`/`mimo` never match).
        if (OPENAI_O_SERIES.matches(slug)) return "openai"
        // 01.AI Yi series: `yi`, `yi-large`, `yi-1.5-34b`, `yi_34b` (boundary-strict).
        if (YI_SERIES.matches(slug)) return "yi"
        // ByteDance Seed models: `seed-1.6`, `seed-oss`, `seed-coder` (boundary-strict).
        if (SEED_SERIES.matches(slug)) return "doubao"

        for ((prefix, icon) in AiIconTables.MODEL_PREFIXES) {
            if (startsWithModelToken(slug, prefix)) return icon
        }
        return null
    }

    /**
     * Matches `slug` starting with `prefix` where the next character (if any) is NOT a lowercase
     * letter — allowing `llama3`, `gemma3`, `phi4`, `qwen2.5`, `claude-3`, `gpt-4o`, `step-2`,
     * while rejecting unrelated words like `stepper` or `ayahuasca` or `noval`.
     */
    private fun startsWithModelToken(slug: String, prefix: String): Boolean {
        if (!slug.startsWith(prefix)) return false
        if (slug.length == prefix.length) return true
        val next = slug[prefix.length]
        return next !in 'a'..'z'
    }

    private fun matchEmbeddedFamily(slug: String): String? {
        val tokens = TOKEN_SPLIT.split(slug).filter { it.isNotEmpty() }
        for (token in tokens) {
            for ((prefix, icon) in AiIconTables.MODEL_PREFIXES) {
                if (prefix.length >= 4 && startsWithModelToken(token, prefix)) return icon
            }
        }
        return null
    }

    internal fun resolveHost(url: String?): String? {
        val trimmed = url?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val withScheme = if ("://" in trimmed) trimmed else "https://$trimmed"
        val parsed = runCatching { URI(withScheme) }.getOrNull()
        val host = parsed?.host?.lowercase()?.trimEnd('.').orEmpty()
        val port = parsed?.port ?: -1
        val path = parsed?.path?.lowercase().orEmpty()
        if (host.isEmpty()) return null

        for ((domain, icon) in AiIconTables.HOST_DOMAINS) {
            if (host == domain || host.endsWith(".$domain")) return icon
        }
        if (host.endsWith("-aiplatform.googleapis.com")) return "vertexai"
        if (host.contains("bedrock")) return "bedrock"
        if (host.endsWith(".amazonaws.com")) return "aws"
        if (host.contains("lmstudio") || port == 1234) return "lmstudio"
        if (host.contains("ollama") || port == 11434) return "ollama"
        if (host.contains("vllm") || path.contains("/vllm")) return "vllm"
        if (host.contains("openwebui") || host.contains("open-webui")) return "openwebui"
        return null
    }

    internal fun resolveName(name: String?): String? {
        val raw = name?.trim()?.lowercase().orEmpty()
        if (raw.isEmpty()) return null
        val cleaned = raw.replace(NON_TOKEN, " ").trim().replace(OPENAI_COMPAT_PHRASE, " ").trim()
        if (cleaned.isEmpty()) return null
        val padded = " $cleaned "
        for ((key, icon) in AiIconTables.PROVIDER_NAMES) {
            val normalizedKey = key.replace(NON_TOKEN, " ").trim()
            if (padded.contains(" $normalizedKey ") || raw == key) return icon
        }
        return null
    }

    private val GATEWAY_PREFIXES = listOf(
        "models/",
        "accounts/fireworks/models/",
        "registry.ollama.ai/library/",
        "hf.co/",
        "huggingface.co/",
    )
    private val BEDROCK_REGIONS = listOf("us.", "eu.", "apac.", "global.")
    private val OPENAI_O_SERIES = Regex("""^o[134](?:$|[._-].*|mini$|pro$)""")
    private val OPENAI_COMPAT_PHRASE = Regex("""\bopenai\s+compatible\b""")
    private val YI_SERIES = Regex("""^yi(?:$|[._-].*)""")
    private val SEED_SERIES = Regex("""^seed(?:$|[._-].*)""")
    private val TOKEN_SPLIT = Regex("""[-_./]+""")
    private val NON_TOKEN = Regex("""[^a-z0-9]+""")
}
