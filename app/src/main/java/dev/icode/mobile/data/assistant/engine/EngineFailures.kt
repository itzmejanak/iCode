package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.AssistantStepLimitException
import dev.icode.mobile.data.assistant.AssistantTurnException
import dev.icode.mobile.data.assistant.networkWords
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.domain.AssistantModel
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.AssistantRetryKind
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import kotlinx.serialization.SerializationException
import org.json.JSONArray
import org.json.JSONObject

/** Turns engine, HTTP, streaming, and network failures into plain user-facing wording without exposing keys. */
internal object EngineFailures {
    /** [model]: the requested model ID; null while listing a server's models. */
    fun explain(failure: Throwable, connection: AssistantConnection, model: String?): AssistantTurnException {
        val chain = generateSequence(failure) { it.cause }.take(MAX_DEPTH).toList()
        chain.firstNotNullOfOrNull { it as? AssistantTurnException }?.let { return it }
        if (chain.any { it is AssistantStepLimitException }) return AssistantStepLimitException()
        val host = host(connection)
        val fromServer = chain.any { it is EngineHttpException }
        val message = chain.firstNotNullOfOrNull { cause ->
            networkWords(cause, host) ?: when (cause) {
                is EngineHttpException -> cause.statusCode?.let { http(cause, connection, model) }
                is IncompleteStreamException -> CONNECTION_ENDED
                is SerializationException -> UNREADABLE
                is IOException -> CONNECTION_ENDED.takeIf { fromServer || cause !is java.io.FileNotFoundException }
                else -> null
            }
        } ?: run {
            val said = failure.message?.lineSequence()?.firstOrNull { it.isNotBlank() } ?: failure.javaClass.simpleName
            if (model == null) "Unable to list the models: $said" else "The assistant stopped: $said"
        }
        return AssistantTurnException(message, failure)
    }

    /** Logs a mid-stream failure by exception types only (never raw reply contents). */
    fun logStreamBreak(failure: Throwable) {
        val types = generateSequence(failure) { it.cause }.take(MAX_DEPTH).joinToString(" ← ") { it.javaClass.simpleName }
        BackendLog.w(TAG, "A stream broke after it began: $types")
    }

    fun cutShort(model: AssistantModel): String =
        "The reply was cut short at the model's output limit — ask it to continue" +
            if (model.known) "" else ", or set a higher Output Limit for ${model.id} in its provider's settings"

    const val SUMMARY_CUT_SHORT = "The model's summary was cut short at its output limit, so the chat was not compacted"
    const val FILTERED = "The provider's content filter stopped the reply"
    const val SUMMARY_FILTERED = "The provider's content filter stopped the summary, so the chat was not compacted"
    const val PROVIDER_FAILED = "The model's provider failed while writing the reply — try again"
    const val EMPTY_REPLY = "The model sent an empty reply — send a message to continue"

    class Writing(val cutShort: String, val filtered: String, val empty: String)

    val SUMMARY = Writing(SUMMARY_CUT_SHORT, SUMMARY_FILTERED, "The model sent an empty summary — try again")
    val ANSWER = Writing(
        "The model's answer was cut short at its output limit — try again",
        "The provider's content filter stopped the answer",
        "The model sent an empty answer — try again",
    )

    fun retryKind(failure: Throwable): AssistantRetryKind? {
        if (failure is kotlinx.coroutines.CancellationException) return null
        val chain = generateSequence(failure) { it.cause }.take(MAX_DEPTH).toList()
        if (chain.any { it is kotlinx.coroutines.CancellationException }) return null
        if (chain.any { it is SerializationException }) return null
        for (cause in chain) {
            when (cause) {
                is EngineHttpException -> when {
                    cause.statusCode == 429 -> return AssistantRetryKind.RateLimited
                    cause.statusCode in 500..504 -> {
                        val msg = (cause.message.orEmpty() + " " + cause.errorBody.orEmpty()).lowercase()
                        return if ("overloaded" in msg || "temporarily" in msg) AssistantRetryKind.Overloaded else AssistantRetryKind.Server
                    }
                    cause.statusCode == null -> return AssistantRetryKind.Connection
                }
                is ConnectTimeoutException, is HttpRequestTimeoutException, is SocketTimeoutException,
                is ConnectException, is UnknownHostException, is IncompleteStreamException -> return AssistantRetryKind.Connection
                is IOException -> if (chain.any { it is EngineHttpException }) return AssistantRetryKind.Connection
                else -> Unit
            }
            val msg = cause.message.orEmpty().lowercase()
            if ("rate limit" in msg || "too many requests" in msg || "token rate limit" in msg) return AssistantRetryKind.RateLimited
            if ("overloaded" in msg || "temporarily" in msg) return AssistantRetryKind.Overloaded
        }
        val body = chain.filterIsInstance<EngineHttpException>().firstOrNull()?.errorBody?.lowercase().orEmpty()
        if ("rate limit" in body || "rate_limit" in body || "too many requests" in body) return AssistantRetryKind.RateLimited
        if ("overloaded" in body || "temporarily" in body) return AssistantRetryKind.Overloaded
        return null
    }

    fun retryAfterMillis(failure: Throwable): Long? {
        val body = generateSequence(failure) { it.cause }.take(MAX_DEPTH)
            .filterIsInstance<EngineHttpException>().firstOrNull()?.errorBody ?: return null
        val text = body.lowercase()
        val match = RETRY_AFTER_SECONDS.find(text) ?: TRY_AGAIN_IN.find(text)
        return match?.groupValues?.getOrNull(1)?.toLongOrNull()?.coerceIn(1, 60)?.let { it * 1_000L }
    }

    fun notTheApi(connection: AssistantConnection): String {
        val host = host(connection)
        return if (connection.kind.asksBaseUrl) {
            "$host did not answer as this API does — check the server address in the provider's settings"
        } else {
            "$host did not answer as its API does — try again shortly"
        }
    }

    fun refusesPictures(failure: Throwable): Boolean = generateSequence(failure) { it.cause }.take(MAX_DEPTH)
        .filterIsInstance<EngineHttpException>()
        .any { it.statusCode in 400..499 && picturesRefused((providerMessage(it.errorBody) ?: it.errorBody.orEmpty()).lowercase()) }

    fun streamRefused(failure: Throwable): Boolean {
        if (refusesPictures(failure)) return false
        val chain = generateSequence(failure) { it.cause }.take(MAX_DEPTH).toList()
        if (chain.any { it is AssistantTurnException }) return false
        return chain.any { cause ->
            val status = (cause as? EngineHttpException)?.statusCode
            cause is SerializationException || status in STREAM_REFUSED_STATUSES
        }
    }

    fun providerMessage(body: String?): String? = runCatching {
        val text = body?.trim() ?: return null
        said(if (text.startsWith("[")) JSONArray(text) else JSONObject(text))
    }.getOrNull()?.removePrefix("Value error, ")?.trim()?.take(MAX_MESSAGE)?.ifEmpty { null }

    fun cutShortReason(reason: String?): Boolean = reason?.lowercase() in OUTPUT_LIMIT_REASONS

    fun filteredReason(reason: String?): Boolean = reason?.lowercase() in FILTER_REASONS

    private fun http(failure: EngineHttpException, connection: AssistantConnection, model: String?): String {
        val said = providerMessage(failure.errorBody)
        val lower = (said ?: failure.errorBody.orEmpty()).lowercase()
        val status = failure.statusCode
        val host = host(connection)
        val named = model?.let { "“$it”" } ?: "This model"
        return when {
            status in SUCCESS -> notTheApi(connection)
            status == 401 || status == 403 -> "The provider refused the API key — check it in the provider's settings"
            picturesRefused(lower) -> "$named does not see pictures — turn off Reads Images for it in the provider's settings"
            TOOL_WORDS.any { it in lower } -> "$named cannot call tools, which the assistant needs — choose another model"
            "reasoning" in lower && REFUSED_WORDS.any { it in lower } -> "$host takes no reasoning effort for $named — choose Auto for its reasoning in the model picker"
            model != null && (status == 404 || ("model" in lower && ("not found" in lower || "does not exist" in lower))) ->
                "$host does not serve $named for chat — it may be listed and still not answer: choose another model"
            status == 404 -> "$host has no such API — check the address in the provider's settings"
            status == 402 || CREDIT_WORDS.any { it in lower } -> "The provider's account has no credit left for this — add some with the provider"
            status == 408 || status == 504 -> "$host took too long to answer — try again"
            status == 413 -> "This request is larger than the provider takes — remove a file, or compact the chat"
            status == 429 -> "The provider is limiting requests — try again shortly" + (said?.let { ": $it" } ?: "")
            CONTEXT_WORDS.any { it in lower } -> "This chat is longer than the model accepts — compact it or start a new chat"
            status != null && status >= 500 -> "$host had a problem on its side ($status) — try again shortly"
            said != null -> "The provider refused the request: $said"
            else -> "The provider refused the request (${status ?: "no status"})"
        }
    }

    private fun picturesRefused(lower: String) = PICTURE_WORDS.any { it in lower } && "support" in lower

    private fun said(value: Any?): String? = when (value) {
        is String -> value.ifBlank { null }
        is JSONArray -> (0 until value.length()).firstNotNullOfOrNull { said(value.opt(it)) }
        is JSONObject -> SAID_KEYS.firstNotNullOfOrNull { said(value.opt(it)) }
        else -> null
    }

    private fun host(connection: AssistantConnection): String = connection.baseUrl
        ?.let { runCatching { URI(it).host }.getOrNull() }
        ?: when (connection.kind) {
            AssistantProviderKind.OpenAI -> "api.openai.com"
            AssistantProviderKind.Anthropic -> "api.anthropic.com"
            AssistantProviderKind.Google -> "generativelanguage.googleapis.com"
            AssistantProviderKind.DeepSeek -> "api.deepseek.com"
            AssistantProviderKind.OpenRouter -> "openrouter.ai"
            AssistantProviderKind.Ollama, AssistantProviderKind.OpenAICompatible -> connection.kind.label
        }

    private const val CONNECTION_ENDED = "The connection ended before the reply was complete — try again"
    private const val UNREADABLE = "The provider's reply could not be read — try again"
    private val SUCCESS = 200..299
    private val STREAM_REFUSED_STATUSES = setOf(200, 400, 422)
    private const val MAX_DEPTH = 8
    private const val MAX_MESSAGE = 300
    private const val TAG = "EngineFailures"
    private val RETRY_AFTER_SECONDS = Regex("""retry[^0-9]*([0-9]+)\s*s""")
    private val TRY_AGAIN_IN = Regex("""try again in ([0-9]+)""")
    private val OUTPUT_LIMIT_REASONS = setOf("length", "max_tokens", "max_output_tokens")
    private val FILTER_REASONS = setOf("content_filter", "refusal", "safety", "recitation", "blocklist", "prohibited_content", "spii", "image_safety")
    private val CONTEXT_WORDS = listOf("context length", "context_length", "maximum context", "prompt is too long", "too many tokens")
    private val PICTURE_WORDS = listOf("image", "vision", "multimodal")
    private val TOOL_WORDS = listOf("does not support tools", "tool use is not supported", "tools are not supported", "function calling is not supported", "does not support function")
    private val CREDIT_WORDS = listOf("insufficient_quota", "insufficient credit", "insufficient balance", "credit balance", "out of credits", "exceeded your current quota", "payment required")
    private val SAID_KEYS = listOf("error", "message", "msg", "detail", "title", "errors")
    private val REFUSED_WORDS = listOf("unrecognized", "unsupported", "not supported", "unknown", "not allowed", "extra inputs are not permitted")
}
