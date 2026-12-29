package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.domain.AssistantEffort
import dev.icode.mobile.domain.AssistantModel
import java.io.IOException
import kotlinx.serialization.json.JsonElement

/** Wire-neutral conversation messages passed from [NativeAssistantEngine] to a [ProviderAdapter]. */
internal sealed interface EngineMessage {
    data class User(val parts: List<EnginePart>) : EngineMessage

    data class Assistant(
        val text: String,
        val reasoning: String = "",
        val calls: List<EngineToolCall> = emptyList(),
        /** Provider-native blocks (e.g. Anthropic thinking signatures, Gemini thoughtSignature parts) echoed inside the same turn. */
        val rawParts: List<JsonElement>? = null,
        /** A message before this one was shortened since it was written: reasoning tied to what it followed no longer holds. */
        val outdated: Boolean = false,
    ) : EngineMessage

    data class ToolResults(
        val results: List<EngineToolResult>,
        val screen: EnginePart.Image? = null,
    ) : EngineMessage
}

/** Content parts carried in user messages and tool-result screen attachments. */
internal sealed interface EnginePart {
    data class Text(val text: String) : EnginePart
    data class Image(val bytes: ByteArray, val mimeType: String, val name: String) : EnginePart
    data class Document(val bytes: ByteArray, val mimeType: String, val name: String) : EnginePart
}

internal data class EngineToolCall(
    val id: String?,
    val name: String,
    val arguments: String,
    val thoughtSignature: String? = null,
)

internal data class EngineToolResult(
    val callId: String,
    val tool: String,
    val output: String,
    val failed: Boolean,
)

internal data class EngineUsage(
    val inputTokens: Long? = null,
    val outputTokens: Long? = null,
    val totalTokens: Long? = null,
) {
    /** Total context tokens reported by the provider, preferring the larger of total vs. input+output. */
    fun contextTokens(): Long? {
        val summed = (inputTokens ?: 0L) + (outputTokens ?: 0L)
        return maxOf(totalTokens ?: 0L, summed).takeIf { it > 0L }
    }
}

internal data class EngineReply(
    val text: String,
    val reasoning: String = "",
    val calls: List<EngineToolCall> = emptyList(),
    val usage: EngineUsage? = null,
    val finishReason: String? = null,
    val rawParts: List<JsonElement>? = null,
)

internal data class ListedModel(
    val id: String,
    val contextWindow: Long? = null,
    val maxOutput: Long? = null,
    val images: Boolean? = null,
    val supportsTools: Boolean? = null,
    val reasons: Boolean? = null,
)

internal data class EngineRequest(
    val connection: AssistantConnection,
    val model: AssistantModel,
    val effort: AssistantEffort?,
    val instructions: String,
    val messages: List<EngineMessage>,
    val tools: List<AssistantTool>,
    val stream: Boolean,
    /** Invoked once the server sends its first valid stream frame (separating refusals from mid-stream breaks). */
    val onFrame: () -> Unit = {},
)

internal class EngineHttpException(
    val provider: String,
    val statusCode: Int? = null,
    val errorBody: String? = null,
    message: String? = null,
    cause: Throwable? = null,
) : IOException(message ?: "HTTP ${statusCode ?: "?"} from $provider", cause)

internal class IncompleteStreamException(message: String) : IOException(message)

internal interface ProviderAdapter {
    suspend fun listModels(connection: AssistantConnection): List<ListedModel>

    suspend fun send(
        request: EngineRequest,
        onLive: ((reasoning: String, text: String) -> Unit)?,
    ): EngineReply
}
