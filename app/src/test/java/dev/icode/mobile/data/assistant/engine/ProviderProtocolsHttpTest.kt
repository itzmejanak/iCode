package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.AssistantEvents
import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantPicture
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantTurnRequest
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantEffort
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantModel
import dev.icode.mobile.domain.AssistantModelSpec
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantToolKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real Ktor 3.6.3 + OkHttp wire tests against [LocalHttpServer] for every supported provider protocol. */
class ProviderProtocolsHttpTest {
    private var handler: (LocalHttpServer.Request) -> LocalHttpServer.Response = {
        LocalHttpServer.Response(404, "text/plain", "unconfigured")
    }
    private val server = LocalHttpServer { handler(it) }
    private val http = EngineHttp()
    private val readTool = object : AssistantTool {
        override val name = "read_file"
        override val description = "Reads a file"
        override val parameters = listOf(AssistantParameter("path", "Path"))
        override val kind = AssistantToolKind.Read
        override fun summary(arguments: JSONObject) = "Read ${arguments.optString("path")}"
        override suspend fun run(arguments: JSONObject) = "content:${arguments.getString("path")}"
    }

    @After fun tearDown() {
        http.close()
        server.close()
    }

    private fun events() = object : AssistantEvents {
        val replies = mutableListOf<AssistantMessage.Reply>()
        val tokens = mutableListOf<Long>()
        override fun writing(reasoning: String, text: String) = Unit
        override fun replied(reply: AssistantMessage.Reply) { replies += reply }
        override fun calling(call: AssistantCall) = Unit
        override fun answered(result: AssistantResult) = Unit
        override fun used(tokens: Long) { this.tokens += tokens }
    }

    @Test fun `OpenAI-compatible SSE handles lax chunks, keep-alives, tool calls, reasoning, and mid-stream error`() = runBlocking {
        var step = 0
        handler = {
            if (++step == 1) {
                LocalHttpServer.Response(
                    200,
                    "text/event-stream",
                    "event: ping\ndata: {\"type\":\"ping\"}\n\n" +
                        "data: \n\n" +
                        "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"Plan \"}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"content\":\"Hi \"}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"id\":\"t1\",\"function\":{\"name\":\"read_file\",\"arguments\":\"{\\\"path\\\":\"}}]}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"function\":{\"arguments\":\"\\\"a.kt\\\"}\"}}]}}]}\n\n" +
                        "data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"tool_calls\"}]}\n\n" +
                        "data: {\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5,\"total_tokens\":15}}\n\n" +
                        "data: [DONE]\n\n",
                )
            } else {
                LocalHttpServer.Response(200, "text/event-stream", "data: {\"choices\":[{\"delta\":{\"content\":\"Done\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
            }
        }
        val conn = AssistantConnection(AssistantProviderKind.OpenAICompatible, server.address("/v1"), "sk-test")
        val model = ProviderCatalogue.model(AssistantProviderKind.OpenAICompatible, AssistantModelSpec("custom", reasoning = true))
        val rec = events()
        NativeAssistantEngine.create(http).run(AssistantTurnRequest(conn, model, AssistantEffort.Medium, "Sys", emptyList(), AssistantMessage.User("Go"), listOf(readTool), 4), rec)
        assertEquals("Plan", rec.replies[0].reasoning)
        assertEquals("Hi", rec.replies[0].text)
        assertEquals("Done", rec.replies[1].text)
        assertEquals(listOf(15L), rec.tokens)
        assertEquals("/v1/chat/completions", server.requests[0].path)
        assertEquals("medium", JSONObject(server.requests[0].body).getString("reasoning_effort"))

        handler = { LocalHttpServer.Response(200, "text/event-stream", "data: {\"error\":{\"message\":\"Upstream overloaded\"}}\n\n") }
        val err = runCatching {
            NativeAssistantEngine.create(http).run(AssistantTurnRequest(conn, model, null, "Sys", emptyList(), AssistantMessage.User("Go"), listOf(readTool), 2), events())
        }.exceptionOrNull()
        assertEquals("The model's provider failed while writing the reply: Upstream overloaded", err?.message)
    }

    @Test fun `OpenAI Responses API streams text, function calls, and embeds screen images in tool output`() = runBlocking {
        var step = 0
        handler = {
            if (++step == 1) {
                LocalHttpServer.Response(
                    200,
                    "text/event-stream",
                    "event: response.reasoning_summary_text.delta\ndata: {\"delta\":\"Think\"}\n\n" +
                        "event: response.output_item.added\ndata: {\"item\":{\"id\":\"it1\",\"type\":\"function_call\",\"call_id\":\"c1\",\"name\":\"read_file\"}}\n\n" +
                        "event: response.function_call_arguments.delta\ndata: {\"item_id\":\"it1\",\"delta\":\"{\\\"path\\\":\\\"a.kt\\\"}\"}\n\n" +
                        "event: response.completed\ndata: {\"response\":{\"usage\":{\"input_tokens\":20,\"output_tokens\":5}}}\n\n",
                )
            } else {
                LocalHttpServer.Response(
                    200,
                    "text/event-stream",
                    "event: response.output_text.delta\ndata: {\"delta\":\"All set\"}\n\n" +
                        "event: response.completed\ndata: {\"response\":{\"usage\":{\"input_tokens\":30,\"output_tokens\":4}}}\n\n",
                )
            }
        }
        val conn = AssistantConnection(AssistantProviderKind.OpenAI, server.address("/v1"), "sk-oa")
        val model = ProviderCatalogue.model(AssistantProviderKind.OpenAI, AssistantModelSpec("gpt-5.3-codex"))
        val rec = events()
        NativeAssistantEngine.create(http).run(
            AssistantTurnRequest(conn, model, AssistantEffort.High, "Sys", emptyList(), AssistantMessage.User("Go"), listOf(readTool), 4, picture = { AssistantPicture(byteArrayOf(7)) }),
            rec,
        )
        assertEquals("/v1/responses", server.requests[0].path)
        assertEquals("Think", rec.replies[0].reasoning)
        assertEquals("All set", rec.replies[1].text)
        val outputField = JSONObject(server.requests[1].body).getJSONArray("input").getJSONObject(2).getJSONArray("output")
        assertEquals("input_image", outputField.getJSONObject(1).getString("type"))
    }

    @Test fun `Anthropic streams signed thinking blocks and echoes them on tool follow-up`() = runBlocking {
        var step = 0
        handler = {
            if (++step == 1) {
                LocalHttpServer.Response(
                    200,
                    "text/event-stream",
                    "event: message_start\ndata: {\"message\":{\"usage\":{\"input_tokens\":40}}}\n\n" +
                        "event: content_block_start\ndata: {\"index\":0,\"content_block\":{\"type\":\"thinking\",\"thinking\":\"Hmm\"}}\n\n" +
                        "event: content_block_delta\ndata: {\"index\":0,\"delta\":{\"type\":\"signature_delta\",\"signature\":\"sig-123\"}}\n\n" +
                        "event: content_block_start\ndata: {\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"tu1\",\"name\":\"read_file\"}}\n\n" +
                        "event: content_block_delta\ndata: {\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"path\\\":\\\"a.kt\\\"}\"}}\n\n" +
                        "event: message_delta\ndata: {\"delta\":{\"stop_reason\":\"tool_use\"},\"usage\":{\"output_tokens\":12}}\n\n" +
                        "event: message_stop\ndata: {}\n\n",
                )
            } else {
                LocalHttpServer.Response(
                    200,
                    "text/event-stream",
                    "event: message_start\ndata: {\"message\":{\"usage\":{\"input_tokens\":50}}}\n\n" +
                        "event: content_block_start\ndata: {\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"Finished\"}}\n\n" +
                        "event: message_delta\ndata: {\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":3}}\n\n",
                )
            }
        }
        val conn = AssistantConnection(AssistantProviderKind.Anthropic, server.address(""), "sk-ant")
        val model = ProviderCatalogue.model(AssistantProviderKind.Anthropic, AssistantModelSpec("claude-sonnet-4-6"))
        val rec = events()
        NativeAssistantEngine.create(http).run(AssistantTurnRequest(conn, model, AssistantEffort.Low, "Sys", emptyList(), AssistantMessage.User("Go"), listOf(readTool), 4), rec)
        assertEquals("sk-ant", server.requests[0].headers["x-api-key"])
        assertEquals(listOf(52L, 53L), rec.tokens)
        val echoed = JSONObject(server.requests[1].body).getJSONArray("messages").getJSONObject(1).getJSONArray("content").getJSONObject(0)
        assertEquals("thinking", echoed.getString("type"))
        assertEquals("sig-123", echoed.getString("signature"))
    }

    @Test fun `Google Gemini sends key in header, streams thoughts and thoughtSignature, and parses listModels`() = runBlocking {
        var step = 0
        handler = { req ->
            when {
                req.path == "/v1beta/models" -> LocalHttpServer.Response(
                    200,
                    "application/json",
                    """{"models":[{"name":"models/gemini-2.5-pro","supportedGenerationMethods":["generateContent"],"inputTokenLimit":1048576},{"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]}]}""",
                )
                ++step == 1 -> LocalHttpServer.Response(
                    200,
                    "text/event-stream",
                    "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Check\",\"thought\":true},{\"functionCall\":{\"id\":\"g1\",\"name\":\"read_file\",\"args\":{\"path\":\"a.kt\"}},\"thoughtSignature\":\"ts-9\"}]}}],\"usageMetadata\":{\"promptTokenCount\":10,\"candidatesTokenCount\":5,\"thoughtsTokenCount\":3,\"totalTokenCount\":18}}\n\n" +
                        "data: {\"candidates\":[{\"finishReason\":\"STOP\"}]}\n\n",
                )
                else -> LocalHttpServer.Response(
                    200,
                    "text/event-stream",
                    "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Gemini done\"}]},\"finishReason\":\"STOP\"}],\"usageMetadata\":{\"totalTokenCount\":22}}\n\n",
                )
            }
        }
        val conn = AssistantConnection(AssistantProviderKind.Google, server.address(""), "g-key")
        val engine = NativeAssistantEngine.create(http)
        assertEquals(listOf("gemini-2.5-pro"), engine.available(conn).map { it.id })
        assertTrue(!server.requests[0].path.contains("key="))
        assertEquals("g-key", server.requests[0].headers["x-goog-api-key"])
        val rec = events()
        engine.run(AssistantTurnRequest(conn, ProviderCatalogue.model(AssistantProviderKind.Google, AssistantModelSpec("gemini-2.5-pro")), AssistantEffort.Medium, "Sys", emptyList(), AssistantMessage.User("Go"), listOf(readTool), 4), rec)
        assertEquals("Check", rec.replies[0].reasoning)
        assertEquals("Gemini done", rec.replies[1].text)
        assertEquals(listOf(18L, 22L), rec.tokens)
        assertEquals("ts-9", JSONObject(server.requests[2].body).getJSONArray("contents").getJSONObject(1).getJSONArray("parts").getJSONObject(1).getString("thoughtSignature"))
    }

    @Test fun `Ollama discovers models via tags and show and streams NDJSON with tools`() = runBlocking {
        var chatStep = 0
        handler = { req ->
            when (req.path) {
                "/api/tags" -> LocalHttpServer.Response(200, "application/json", """{"models":[{"name":"llava:13b"},{"name":"nomic-embed"}]}""")
                "/api/show" -> {
                    val m = JSONObject(req.body).getString("model")
                    val caps = if (m == "llava:13b") """["completion","tools","vision"]""" else """["embedding"]"""
                    LocalHttpServer.Response(200, "application/json", """{"capabilities":$caps,"model_info":{"llama.context_length":32768}}""")
                }
                else -> if (++chatStep == 1) {
                    LocalHttpServer.Response(
                        200,
                        "application/x-ndjson",
                        """{"message":{"thinking":"Inspect","tool_calls":[{"function":{"name":"read_file","arguments":{"path":"a.kt"}}}]},"done":false}""" + "\n" +
                            """{"done":true,"done_reason":"stop","prompt_eval_count":12,"eval_count":4}""" + "\n",
                    )
                } else {
                    LocalHttpServer.Response(200, "application/x-ndjson", """{"message":{"content":"Ollama done"},"done":true,"done_reason":"stop","prompt_eval_count":20,"eval_count":6}""" + "\n")
                }
            }
        }
        val conn = AssistantConnection(AssistantProviderKind.Ollama, server.address(""), null)
        val engine = NativeAssistantEngine.create(http)
        val models = engine.available(conn)
        assertEquals(listOf("llava:13b"), models.map { it.id })
        assertTrue(models.single().images && models.single().contextWindow == 32_768L)
        val rec = events()
        engine.run(AssistantTurnRequest(conn, models.single(), AssistantEffort.On, "Sys", emptyList(), AssistantMessage.User("Go"), listOf(readTool), 4), rec)
        assertEquals("Inspect", rec.replies[0].reasoning)
        assertEquals("Ollama done", rec.replies[1].text)
        assertEquals(listOf(16L, 26L), rec.tokens)
        assertTrue(JSONObject(server.requests.first { it.path == "/api/chat" }.body).getJSONArray("tools").length() == 1)
    }

    @Test fun `DeepSeek direct posts to models and chat completions with reasoning_content echo`() = runBlocking {
        handler = { req ->
            if (req.path == "/v1/models") LocalHttpServer.Response(200, "application/json", """{"data":[{"id":"deepseek-reasoner"}]}""")
            else LocalHttpServer.Response(200, "text/event-stream", "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"Step\",\"content\":\"Ans\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
        }
        val conn = AssistantConnection(AssistantProviderKind.DeepSeek, server.address("/v1"), "sk-ds")
        val engine = NativeAssistantEngine.create(http)
        val model = engine.available(conn).single()
        assertEquals("deepseek-reasoner", model.id)
        val rec = events()
        engine.run(AssistantTurnRequest(conn, model, AssistantEffort.High, "Sys", emptyList(), AssistantMessage.User("Hi"), listOf(readTool), 2), rec)
        assertEquals("Step", rec.replies[0].reasoning)
        assertEquals("Ans", rec.replies[0].text)
    }

    @Test fun `unindexed parallel OpenAI tool calls stay distinct when keyed by id`() = runBlocking {
        var step = 0
        handler = {
            if (++step == 1) {
                LocalHttpServer.Response(
                    200,
                    "text/event-stream",
                    "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"id\":\"t1\",\"function\":{\"name\":\"read_file\",\"arguments\":\"{\\\"path\\\":\"}}]}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"function\":{\"arguments\":\"\\\"a.kt\\\"}\"}}]}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"id\":\"t2\",\"function\":{\"name\":\"read_file\",\"arguments\":\"{\\\"path\\\":\\\"b.kt\\\"}\"}}]}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}\n\n" +
                        "data: [DONE]\n\n",
                )
            } else {
                LocalHttpServer.Response(200, "text/event-stream", "data: {\"choices\":[{\"delta\":{\"content\":\"Done\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
            }
        }
        val conn = AssistantConnection(AssistantProviderKind.OpenAICompatible, server.address("/v1"), "sk-test")
        val model = ProviderCatalogue.model(AssistantProviderKind.OpenAICompatible, AssistantModelSpec("custom"))
        val rec = events()
        NativeAssistantEngine.create(http).run(AssistantTurnRequest(conn, model, null, "Sys", emptyList(), AssistantMessage.User("Go"), listOf(readTool), 4), rec)
        assertEquals(2, rec.replies[0].calls.size)
        assertEquals("t1", rec.replies[0].calls[0].id)
        assertEquals("""{"path":"a.kt"}""", rec.replies[0].calls[0].arguments)
        assertEquals("t2", rec.replies[0].calls[1].id)
        assertEquals("""{"path":"b.kt"}""", rec.replies[0].calls[1].arguments)
        assertEquals("Done", rec.replies[1].text)
    }

    @Test fun `OpenAI Responses API preserves streamed refusal text`() = runBlocking {
        handler = {
            LocalHttpServer.Response(
                200,
                "text/event-stream",
                "event: response.refusal.delta\ndata: {\"delta\":\"I cannot \"}\n\n" +
                    "event: response.refusal.delta\ndata: {\"delta\":\"help with that.\"}\n\n" +
                    "event: response.completed\ndata: {\"response\":{\"usage\":{\"input_tokens\":5,\"output_tokens\":4}}}\n\n",
            )
        }
        val conn = AssistantConnection(AssistantProviderKind.OpenAI, server.address("/v1"), "sk-oa")
        val model = ProviderCatalogue.model(AssistantProviderKind.OpenAI, AssistantModelSpec("gpt-5.3-codex"))
        val rec = events()
        NativeAssistantEngine.create(http).run(AssistantTurnRequest(conn, model, null, "Sys", emptyList(), AssistantMessage.User("Go"), listOf(readTool), 2), rec)
        assertEquals("I cannot help with that.", rec.replies[0].text)
    }

    @Test fun `Google echoes parallel functionCall ids and normalizes manual models prefix`() = runBlocking {
        var step = 0
        handler = {
            if (++step == 1) {
                LocalHttpServer.Response(
                    200,
                    "text/event-stream",
                    "data: {\"candidates\":[{\"content\":{\"parts\":[" +
                        "{\"functionCall\":{\"id\":\"g1\",\"name\":\"read_file\",\"args\":{\"path\":\"a.kt\"}}}," +
                        "{\"functionCall\":{\"id\":\"g2\",\"name\":\"read_file\",\"args\":{\"path\":\"b.kt\"}}}" +
                        "]},\"finishReason\":\"STOP\"}]}\n\n",
                )
            } else {
                LocalHttpServer.Response(200, "text/event-stream", "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Both read\"}]},\"finishReason\":\"STOP\"}]}\n\n")
            }
        }
        val conn = AssistantConnection(AssistantProviderKind.Google, server.address(""), "g-key")
        val model = AssistantModel("models/gemini-2.5-pro", reasons = true)
        val rec = events()
        NativeAssistantEngine.create(http).run(AssistantTurnRequest(conn, model, AssistantEffort.Medium, "Sys", emptyList(), AssistantMessage.User("Go"), listOf(readTool), 4), rec)
        assertEquals("/v1beta/models/gemini-2.5-pro:streamGenerateContent?alt=sse", server.requests[0].path)
        assertFalse(server.requests[0].path.contains("models/models/"))
        assertEquals(8_192, JSONObject(server.requests[0].body).getJSONObject("generationConfig").getJSONObject("thinkingConfig").getInt("thinkingBudget"))
        val parts = JSONObject(server.requests[1].body).getJSONArray("contents").getJSONObject(2).getJSONArray("parts")
        assertEquals("g1", parts.getJSONObject(0).getJSONObject("functionResponse").getString("id"))
        assertEquals("g2", parts.getJSONObject(1).getJSONObject("functionResponse").getString("id"))
        assertEquals("Both read", rec.replies[1].text)
    }

    @Test fun `Google surfaces promptFeedback block reasons instead of connection ended`() = runBlocking {
        val conn = AssistantConnection(AssistantProviderKind.Google, server.address(""), "g-key")
        val model = ProviderCatalogue.model(AssistantProviderKind.Google, AssistantModelSpec("gemini-2.5-pro"))
        val engine = NativeAssistantEngine.create(http)

        handler = {
            LocalHttpServer.Response(200, "text/event-stream", "data: {\"promptFeedback\":{\"blockReason\":\"SAFETY\",\"blockReasonMessage\":\"Blocked by policy\"}}\n\n")
        }
        val withDetail = runCatching {
            engine.run(AssistantTurnRequest(conn, model, null, "Sys", emptyList(), AssistantMessage.User("Go"), listOf(readTool), 2), events())
        }.exceptionOrNull()
        assertEquals("${EngineFailures.FILTERED}: Blocked by policy", withDetail?.message)

        handler = {
            LocalHttpServer.Response(200, "text/event-stream", "data: {\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}\n\n")
        }
        val withoutDetail = runCatching {
            engine.run(AssistantTurnRequest(conn, model, null, "Sys", emptyList(), AssistantMessage.User("Go"), listOf(readTool), 2), events())
        }.exceptionOrNull()
        assertEquals(EngineFailures.FILTERED, withoutDetail?.message)
    }

    @Test fun `Ollama assigns distinct synthetic call ids across multiple NDJSON chunks`() = runBlocking {
        var step = 0
        handler = {
            if (++step == 1) {
                LocalHttpServer.Response(
                    200,
                    "application/x-ndjson",
                    """{"message":{"tool_calls":[{"function":{"name":"read_file","arguments":{"path":"1.kt"}}},{"function":{"name":"read_file","arguments":{"path":"2.kt"}}}]},"done":false}""" + "\n" +
                        """{"message":{"tool_calls":[{"function":{"name":"read_file","arguments":{"path":"3.kt"}}},{"function":{"name":"read_file","arguments":{"path":"4.kt"}}}]},"done":false}""" + "\n" +
                        """{"done":true,"done_reason":"stop"}""" + "\n",
                )
            } else {
                LocalHttpServer.Response(200, "application/x-ndjson", """{"message":{"content":"All four"},"done":true,"done_reason":"stop"}""" + "\n")
            }
        }
        val conn = AssistantConnection(AssistantProviderKind.Ollama, server.address(""), null)
        val model = ProviderCatalogue.model(AssistantProviderKind.Ollama, AssistantModelSpec("llava:13b"))
        val rec = events()
        NativeAssistantEngine.create(http).run(AssistantTurnRequest(conn, model, null, "Sys", emptyList(), AssistantMessage.User("Go"), listOf(readTool), 4), rec)
        assertEquals(listOf("ollama-0", "ollama-1", "ollama-2", "ollama-3"), rec.replies[0].calls.map { it.id })
        assertEquals("All four", rec.replies[1].text)
    }

    @Test fun `Ollama listModels propagates cancellation during api show`() = runBlocking {
        val showCalls = AtomicInteger(0)
        val firstShow = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        handler = { req ->
            when (req.path) {
                "/api/tags" -> LocalHttpServer.Response(200, "application/json", """{"models":[{"name":"m1"},{"name":"m2"},{"name":"m3"}]}""")
                else -> {
                    showCalls.incrementAndGet()
                    firstShow.complete(Unit)
                    release.await(2, TimeUnit.SECONDS)
                    LocalHttpServer.Response(200, "application/json", """{"capabilities":["tools"]}""")
                }
            }
        }
        val conn = AssistantConnection(AssistantProviderKind.Ollama, server.address(""), null)
        val job = async(Dispatchers.IO) { OllamaProtocol(http).listModels(conn) }
        try {
            firstShow.await()
            job.cancel(CancellationException("stop listing"))
        } finally {
            release.countDown()
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(1, showCalls.get())
    }
}
