package dev.icode.mobile.domain

import dev.icode.mobile.data.assistant.engine.ProviderCatalogue
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiIconResolverTest {
    @Test
    fun `every icon ID referenced by AiIconTables and AiIconResolver ships in assets`() {
        val manifest = JSONObject(File("src/main/assets/ai-icons/manifest.json").readText())
        val shipped = manifest.getJSONObject("icons").keys().asSequence().toSet()
        val files = File("src/main/assets/ai-icons/icons").listFiles()!!.map { it.name.removeSuffix(".svg") }.toSet()
        assertEquals(shipped, files)

        val referenced = buildSet {
            AiIconTables.HOST_DOMAINS.forEach { add(it.second) }
            addAll(AiIconTables.VENDORS.values)
            AiIconTables.MODEL_PREFIXES.forEach { add(it.second) }
            AiIconTables.PROVIDER_NAMES.forEach { add(it.second) }
            AssistantProviderKind.entries.mapNotNullTo(this) { AiIconResolver.resolveProviderKind(it) }
            SpeechProviderKind.entries.mapNotNullTo(this) { AiIconResolver.resolveSpeechKind(it) }
        }
        val missing = referenced - shipped
        assertTrue("Missing bundled AI icons: $missing", missing.isEmpty())
    }

    @Test
    fun `direct assistant provider kinds resolve to their exact brand icons`() {
        assertEquals("openai", AiIconResolver.resolveProviderKind(AssistantProviderKind.OpenAI))
        assertEquals("anthropic", AiIconResolver.resolveProviderKind(AssistantProviderKind.Anthropic))
        assertEquals("gemini", AiIconResolver.resolveProviderKind(AssistantProviderKind.Google))
        assertEquals("deepseek", AiIconResolver.resolveProviderKind(AssistantProviderKind.DeepSeek))
        assertEquals("openrouter", AiIconResolver.resolveProviderKind(AssistantProviderKind.OpenRouter))
        assertEquals("ollama", AiIconResolver.resolveProviderKind(AssistantProviderKind.Ollama))
        assertNull(AiIconResolver.resolveProviderKind(AssistantProviderKind.OpenAICompatible))
    }

    @Test
    fun `OpenAI-compatible providers resolve accurately from baseUrl host, port, and name`() {
        fun compat(name: String, url: String?) =
            AiIconResolver.resolveProvider(AssistantProviderKind.OpenAICompatible, name, url)

        assertEquals("deepseek", compat("DeepSeek", "https://api.deepseek.com/v1"))
        assertEquals("groq", compat("Fast Inference", "https://api.groq.com/openai/v1"))
        assertEquals("github", compat("GitHub", "https://models.inference.ai.azure.com"))
        assertEquals("azure", compat("Work Azure", "https://my-org.openai.azure.com/openai/deployments/gpt4"))
        assertEquals("vertexai", compat("GCP", "https://us-central1-aiplatform.googleapis.com/v1"))
        assertEquals("lmstudio", compat("Local", "http://127.0.0.1:1234/v1"))
        assertEquals("ollama", compat("Local", "http://127.0.0.1:11434/v1"))
        assertEquals("together", compat("Together", "https://api.together.xyz/v1"))
        assertEquals("fireworks", compat("FW", "https://api.fireworks.ai/inference/v1"))
        assertEquals("cerebras", compat("Fast", "https://api.cerebras.ai/v1"))
        assertEquals("qwen", compat("Alibaba", "https://dashscope-intl.aliyuncs.com/compatible-mode/v1"))
        assertEquals("vllm", compat("My vLLM Box", "http://192.168.1.50:8000/v1"))
        // Default "OpenAI-compatible" label on an unknown server must NOT falsely resolve as OpenAI.
        assertNull(compat("OpenAI-compatible", "http://192.168.1.50:8080/v1"))
        assertNull(compat("Local OpenAI-compatible Server", "http://10.0.0.2:8080/v1"))
        assertEquals("groq", compat("Groq (OpenAI-compatible)", "http://proxy.internal/v1"))
    }

    @Test
    fun `model IDs from OpenRouter, Ollama, Bedrock, and fine-tunes resolve to their real model lab`() {
        val cases = mapOf(
            "claude-sonnet-4-20250514" to "claude",
            "anthropic/claude-3.7-sonnet:thinking" to "claude",
            "us.anthropic.claude-3-7-sonnet-20250219-v1:0" to "claude",
            "openai/gpt-5" to "openai",
            "gpt-4o-mini" to "openai",
            "o3-mini" to "openai",
            "o1-preview" to "openai",
            "o4-mini-high" to "openai",
            "codex-mini-latest" to "openai",
            "ft:gpt-4o-mini:my-org::123" to "openai",
            "models/gemini-2.5-pro" to "gemini",
            "google/gemini-2.5-flash-preview" to "gemini",
            "google/gemma-3-27b-it:free" to "gemma",
            "gemma3:12b" to "gemma",
            "deepseek/deepseek-r1:free" to "deepseek",
            "deepseek-r1-distill-qwen-32b" to "deepseek",
            "meta-llama/llama-4-maverick:free" to "meta",
            "llama3.3:70b" to "meta",
            "qwen/qwen3-coder-480b-a35b:free" to "qwen",
            "qwq:32b" to "qwen",
            "mistralai/devstral-small" to "mistral",
            "codestral-latest" to "mistral",
            "x-ai/grok-4" to "grok",
            "moonshotai/kimi-k2" to "kimi",
            "moonshot-v1-128k" to "moonshot",
            "z-ai/glm-4.5" to "zai",
            "zhipu/glm-4-plus" to "zhipu",
            "nvidia/llama-3.1-nemotron-70b-instruct" to "nvidia",
            "nousresearch/hermes-3-llama-3.1-405b" to "nousresearch",
            "cohere/command-a" to "cohere",
            "perplexity/sonar-pro" to "perplexity",
            "microsoft/phi-4" to "microsoft",
            "phi4:14b" to "microsoft",
            "amazon/nova-pro-v1" to "nova",
            "amazon.nova-lite-v1:0" to "nova",
            "minimax/minimax-m1" to "minimax",
            "bytedance/seed-1.6" to "doubao",
            "baidu/ernie-4.5-300b" to "wenxin",
            "tencent/hunyuan-a13b" to "hunyuan",
            "01-ai/yi-large" to "yi",
            "stepfun/step-3" to "stepfun",
            "ibm-granite/granite-3.3-8b-instruct" to "ibm",
            "ai21/jamba-large-1.7" to "ai21",
            "inception/mercury-coder" to "inception",
            "liquid/lfm-7b" to "liquid",
            "arcee-ai/trinity-mini" to "arcee",
            "allenai/olmo-2-32b" to "ai2",
            "xiaomi/mimo-v2-flash" to "xiaomimimo",
            "rekaai/reka-flash-3" to "reka",
            "openrouter/auto" to "openrouter",
            "openrouter/free" to "openrouter",
            "hf.co/bartowski/DeepSeek-R1-Distill-Qwen-14B-GGUF:Q4_K_M" to "deepseek",
            "accounts/fireworks/models/llama-v3p3-70b-instruct" to "meta",
        )
        cases.forEach { (modelId, expected) ->
            assertEquals("model=$modelId", expected, AiIconResolver.resolveModel(modelId, AssistantProviderKind.OpenRouter))
        }
    }

    @Test
    fun `unrecognized models fall back to host provider without false positives`() {
        // Custom Ollama model falls back to Ollama.
        assertEquals("ollama", AiIconResolver.resolveModel("my-custom-finetune:latest", AssistantProviderKind.Ollama))
        // Custom model on an OpenAI-compatible LM Studio host falls back to LM Studio.
        assertEquals(
            "lmstudio",
            AiIconResolver.resolveModel("my-private-gguf", AssistantProviderKind.OpenAICompatible, "Local", "http://127.0.0.1:1234/v1"),
        )
        // Words that resemble short prefixes must NOT false-match unrelated labs.
        listOf("ayahuasca-7b", "stepper-v1", "o2-sensor", "noval-chat", "my-yi-custom", "custom-model").forEach { id ->
            assertNull("unexpected match for $id", AiIconResolver.resolveModel(id))
        }
    }

    @Test
    fun `speech providers resolve to their exact brand icons`() {
        assertEquals("android", AiIconResolver.resolveSpeechProvider(SpeechProvider.Android))
        assertEquals("assemblyai", AiIconResolver.resolveSpeechKind(SpeechProviderKind.AssemblyAI))
        assertEquals("openai", AiIconResolver.resolveSpeechKind(SpeechProviderKind.OpenAI))
        assertEquals("deepgram", AiIconResolver.resolveSpeechKind(SpeechProviderKind.Deepgram))
        assertEquals("googlecloud", AiIconResolver.resolveSpeechKind(SpeechProviderKind.Google))
        assertEquals("azure", AiIconResolver.resolveSpeechKind(SpeechProviderKind.Azure))
        assertEquals("elevenlabs", AiIconResolver.resolveSpeechKind(SpeechProviderKind.ElevenLabs))
        assertEquals(
            "groq",
            AiIconResolver.resolveSpeechProvider(
                SpeechProvider("s1", SpeechProviderKind.OpenAICompatible, "Groq Whisper", address = "https://api.groq.com/openai/v1"),
            ),
        )
        assertNull(
            AiIconResolver.resolveSpeechProvider(
                SpeechProvider("s2", SpeechProviderKind.OpenAICompatible, "OpenAI-compatible", address = "http://127.0.0.1:8080/v1"),
            ),
        )
    }

    @Test
    fun `every model in ProviderCatalogue built-in catalogue resolves to a shipped icon`() {
        val shipped = File("src/main/assets/ai-icons/icons").listFiles()!!.map { it.name.removeSuffix(".svg") }.toSet()
        ProviderCatalogue.catalogue.forEach { (kind, models) ->
            models.forEach { model ->
                val resolved = AiIconResolver.resolveModel(model.id, kind)
                assertTrue("$kind / ${model.id} resolved to $resolved (not in shipped)", resolved != null && resolved in shipped)
            }
        }
    }
}
