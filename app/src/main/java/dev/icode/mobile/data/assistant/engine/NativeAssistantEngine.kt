package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.AssistantEngine
import dev.icode.mobile.data.assistant.AssistantEvents
import dev.icode.mobile.data.assistant.AssistantInstructions
import dev.icode.mobile.data.assistant.AssistantStepLimitException
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.assistant.AssistantTurnException
import dev.icode.mobile.data.assistant.AssistantTurnRequest
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantModel
import dev.icode.mobile.domain.AssistantModelSpec
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.AssistantResult
import java.util.Collections
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import org.json.JSONObject

/**
 * iCode's direct Ktor-native [AssistantEngine]: runs every supported provider (OpenAI Chat &
 * Responses, Anthropic, Google Gemini, DeepSeek, OpenRouter, Ollama, and OpenAI-compatible) on one
 * consistent Ktor 3.6.3 HTTP/SSE/NDJSON stack with real streaming, no beta dependencies, and no
 * third-party agent framework lock-in.
 */
internal class NativeAssistantEngine(
    private val adapterFor: (AssistantConnection, modelId: String?) -> ProviderAdapter,
) : AssistantEngine {
    override val catalogue: Map<AssistantProviderKind, List<AssistantModel>> get() = ProviderCatalogue.catalogue

    override fun model(kind: AssistantProviderKind, spec: AssistantModelSpec): AssistantModel =
        ProviderCatalogue.model(kind, spec)

    override suspend fun available(connection: AssistantConnection): List<AssistantModel> = explained(connection, null) {
        val listed = adapterFor(connection, null).listModels(connection)
        val models = listed.mapNotNull { ProviderCatalogue.listed(connection.kind, it) }.distinctBy { it.id }
        models.filter { it.known } + models.filterNot { it.known }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.id })
    }

    /** Connections/models that refused streaming before the first frame (`kind|baseUrl|model`). */
    private val refusedStreams: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    override suspend fun run(turn: AssistantTurnRequest, events: AssistantEvents) =
        explained(turn.connection, turn.model.id) {
            val toolMap = turn.tools.associateBy { it.name }
            val conversation = EngineHistory.toEngineMessages(
                messages = turn.history + listOfNotNull(turn.input),
                model = turn.model,
                offeredTools = toolMap.keys,
            ).toMutableList()
            val adapter = adapterFor(turn.connection, turn.model.id)
            val streamKey = "${turn.connection.kind}|${turn.connection.baseUrl}|${turn.model.id}"
            val spare = EngineHistory.spare(turn.connection.kind, turn.model.contextWindow)
            var useStream = streamKey !in refusedStreams
            var lastCutShort = false
            var lastFiltered = false

            for (step in 0 until turn.maxSteps) {
                val request = EngineRequest(
                    connection = turn.connection,
                    model = turn.model,
                    effort = turn.effort,
                    instructions = turn.instructions,
                    messages = conversation.toList(),
                    tools = turn.tools,
                    stream = useStream,
                )
                val (wireReply, switchedWhole) = requestWithFallbacks(adapter, request, events, allowPictureFallback = step > 0, conversation)
                if (switchedWhole) {
                    useStream = false
                    refusedStreams += streamKey
                }
                wireReply.usage?.contextTokens()?.let(events::used)
                lastCutShort = EngineFailures.cutShortReason(wireReply.finishReason)
                lastFiltered = EngineFailures.filteredReason(wireReply.finishReason)
                val reply = EngineHistory.toReply(wireReply, toolMap) { "icode-" + UUID.randomUUID() }
                if (reply.text.isNotEmpty() || reply.calls.isNotEmpty() || reply.reasoning.isNotEmpty()) {
                    events.replied(reply)
                }
                if (reply.calls.isEmpty()) {
                    if (lastCutShort) throw AssistantTurnException(EngineFailures.cutShort(turn.model))
                    if (lastFiltered) throw AssistantTurnException(EngineFailures.FILTERED)
                    if (reply.text.isEmpty() && reply.reasoning.isEmpty()) throw AssistantTurnException(EngineFailures.EMPTY_REPLY)
                    return@explained
                }
                val engineCalls = reply.calls.mapIndexed { idx, call ->
                    val sig = wireReply.calls.getOrNull(idx)?.thoughtSignature
                    EngineToolCall(call.id, call.tool, EngineSchema.readable(call.arguments), sig)
                }
                conversation += EngineMessage.Assistant(reply.text, reply.reasoning, engineCalls, wireReply.rawParts)
                val broken = mutableSetOf<String>()
                val results = reply.calls.map { call ->
                    val tool = toolMap[call.tool]
                    val ground = tool?.buildsOn
                    events.calling(call)
                    val result = if (ground != null && ground in broken) {
                        AssistantResult(call.id, call.tool, NOT_RUN, failed = true)
                    } else {
                        executeTool(tool, call.id, call.tool, call.arguments)
                    }
                    if (result.failed && ground != null) broken += ground
                    events.answered(result)
                    EngineToolResult(result.callId, result.tool, result.output, result.failed)
                }
                val screen = turn.picture()?.takeIf { turn.model.images }?.let(EngineHistory::screenPart)
                conversation += EngineMessage.ToolResults(EngineHistory.unrepeated(conversation, results), screen)
                conversation.replaceWith(EngineHistory.lightened(conversation, spare))
            }
            throw AssistantStepLimitException()
        }

    override suspend fun compact(
        connection: AssistantConnection,
        model: AssistantModel,
        instructions: String,
        history: List<AssistantMessage>,
    ): String = written(connection, model, instructions, history + AssistantMessage.User(AssistantInstructions.COMPACT_REQUEST), EngineFailures.SUMMARY)

    override suspend fun answer(
        connection: AssistantConnection,
        model: AssistantModel,
        instructions: String,
        request: String,
    ): String = written(connection, model, instructions, listOf(AssistantMessage.User(request)), EngineFailures.ANSWER)

    private suspend fun written(
        connection: AssistantConnection,
        model: AssistantModel,
        instructions: String,
        messages: List<AssistantMessage>,
        words: EngineFailures.Writing,
    ): String = explained(connection, model.id) {
        val adapter = adapterFor(connection, model.id)
        val wireMessages = EngineHistory.toEngineMessages(messages, model, offeredTools = emptySet())
        val reply = adapter.send(
            EngineRequest(connection, model, effort = null, instructions, wireMessages, tools = emptyList(), stream = false),
            onLive = null,
        )
        if (EngineFailures.cutShortReason(reply.finishReason)) throw AssistantTurnException(words.cutShort)
        if (EngineFailures.filteredReason(reply.finishReason)) throw AssistantTurnException(words.filtered)
        EngineSchema.thinking(reply.text.trim()).second.trim().ifEmpty { throw AssistantTurnException(words.empty) }
    }

    private suspend fun requestWithFallbacks(
        adapter: ProviderAdapter,
        request: EngineRequest,
        events: AssistantEvents,
        allowPictureFallback: Boolean,
        conversation: MutableList<EngineMessage>,
    ): Pair<EngineReply, Boolean> {
        var switchedWhole = false
        var active = request
        while (true) {
            var sawFrame = false
            val onLive: ((String, String) -> Unit)? = if (active.stream) {
                { reasoning, text ->
                    val (inline, answer) = EngineSchema.thinking(text.trim())
                    val merged = listOf(reasoning.trim(), inline).filter(String::isNotEmpty).joinToString("\n\n")
                    events.writing(merged, answer)
                }
            } else null
            try {
                return adapter.send(active.copy(onFrame = { sawFrame = true }), onLive) to switchedWhole
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val hasScreen = allowPictureFallback && (conversation.lastOrNull() as? EngineMessage.ToolResults)?.screen != null
                if (hasScreen && EngineFailures.refusesPictures(failure)) {
                    conversation.replaceWith(EngineHistory.withoutPictures(conversation, PICTURE_REFUSED))
                    events.picturesRefused()
                    active = active.copy(messages = conversation.toList())
                    continue
                }
                if (active.stream && !sawFrame && EngineFailures.streamRefused(failure)) {
                    switchedWhole = true
                    active = active.copy(stream = false)
                    continue
                }
                throw failure
            }
        }
    }

    private fun MutableList<EngineMessage>.replaceWith(messages: List<EngineMessage>) {
        if (messages === this) return
        clear()
        addAll(messages)
    }

    private suspend fun executeTool(tool: AssistantTool?, callId: String, name: String, rawArgs: String): AssistantResult {
        if (tool == null) return AssistantResult(callId, name, "Unknown tool: $name", failed = true)
        if (EngineSchema.unreadable(rawArgs) != null) {
            return AssistantResult(callId, name, EngineSchema.refusal(EngineSchema.unreadable(rawArgs).orEmpty()), failed = true)
        }
        val jsonArgs = runCatching { JSONObject(rawArgs.ifBlank { "{}" }) }.getOrNull()
            ?: return AssistantResult(callId, name, EngineSchema.refusal(rawArgs), failed = true)
        return try {
            AssistantResult(callId, name, tool.run(jsonArgs), failed = false)
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (refused: AssistantToolException) {
            AssistantResult(callId, name, refused.message ?: "$name refused", failed = true)
        } catch (failure: Exception) {
            AssistantResult(callId, name, "$name failed: ${failure.message ?: failure.javaClass.simpleName}", failed = true)
        }
    }

    private suspend fun <T> explained(connection: AssistantConnection, model: String?, block: suspend () -> T): T = try {
        block()
    } catch (stopped: CancellationException) {
        throw stopped
    } catch (failure: Exception) {
        throw EngineFailures.explain(failure, connection, model)
    }

    companion object {
        private const val NOT_RUN = "Not run: an earlier action in this reply failed. Go on from what that one says."
        private const val PICTURE_REFUSED = "(No picture: this model does not see them. Go on with the screen's text above.)"

        /** Creates the process-wide engine on a single Ktor 3.6.3 OkHttp client. */
        fun create(http: EngineHttp = EngineHttp()): NativeAssistantEngine {
            val openAiChat = OpenAiChatProtocol(http)
            val openAiResponses = OpenAiResponsesProtocol(http)
            val anthropic = AnthropicProtocol(http)
            val google = GoogleProtocol(http)
            val ollama = OllamaProtocol(http)
            val responsesAdapter = object : ProviderAdapter {
                override suspend fun listModels(connection: AssistantConnection) = openAiChat.listModels(connection)
                override suspend fun send(request: EngineRequest, onLive: ((String, String) -> Unit)?) = openAiResponses.send(request, onLive)
            }
            return NativeAssistantEngine { connection, modelId ->
                when (connection.kind) {
                    AssistantProviderKind.OpenAI ->
                        if (modelId != null && ProviderCatalogue.isResponsesOnly(connection.kind, modelId)) responsesAdapter else openAiChat
                    AssistantProviderKind.DeepSeek,
                    AssistantProviderKind.OpenRouter,
                    AssistantProviderKind.OpenAICompatible,
                    -> openAiChat
                    AssistantProviderKind.Anthropic -> anthropic
                    AssistantProviderKind.Google -> google
                    AssistantProviderKind.Ollama -> ollama
                }
            }
        }
    }
}
