package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.AssistantEvents
import dev.icode.mobile.data.assistant.AssistantInstructions
import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantPicture
import dev.icode.mobile.data.assistant.AssistantStepLimitException
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.assistant.AssistantTurnException
import dev.icode.mobile.data.assistant.AssistantTurnRequest
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantModelSpec
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantToolKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class NativeAssistantEngineTest {
    private val openAi = AssistantConnection(AssistantProviderKind.OpenAI, null, "sk-test")
    private val model = ProviderCatalogue.model(AssistantProviderKind.OpenAI, AssistantModelSpec("gpt-5"))

    private class FakeAdapter(
        private val script: List<suspend (EngineRequest, ((String, String) -> Unit)?) -> EngineReply>,
        private val listed: List<ListedModel> = emptyList(),
    ) : ProviderAdapter {
        val requests = mutableListOf<EngineRequest>()
        override suspend fun listModels(connection: AssistantConnection) = listed
        override suspend fun send(request: EngineRequest, onLive: ((String, String) -> Unit)?): EngineReply {
            requests += request
            val step = script[minOf(requests.size, script.size) - 1]
            return step(request, onLive)
        }
    }

    private class Recorder : AssistantEvents {
        val events = mutableListOf<Any>()
        var picturesRefusedCount = 0
        override fun writing(reasoning: String, text: String) { events += "writing:$reasoning|$text" }
        override fun replied(reply: AssistantMessage.Reply) { events += reply }
        override fun calling(call: AssistantCall) { events += "calling:${call.id}" }
        override fun answered(result: AssistantResult) { events += result }
        override fun used(tokens: Long) { events += "used:$tokens" }
        override fun picturesRefused() { picturesRefusedCount++ }
    }

    private class ReadTool(private val refusal: String? = null) : AssistantTool {
        val seen = mutableListOf<String>()
        override val name = "read_file"
        override val description = "Reads a file"
        override val parameters = listOf(AssistantParameter("path", "File path"))
        override val kind = AssistantToolKind.Read
        override fun summary(arguments: JSONObject) = "Read ${arguments.optString("path")}"
        override suspend fun run(arguments: JSONObject): String {
            seen += arguments.getString("path")
            refusal?.let { throw AssistantToolException(it) }
            return "fun main() {}"
        }
    }

    /** Acts on the phone, refusing the arguments it is told to. */
    private class ActTool(override val name: String, private val refuses: String? = null) : AssistantTool {
        val seen = mutableListOf<String>()
        override val description = "Acts"
        override val parameters = listOf(AssistantParameter("on", "What"))
        override val kind = AssistantToolKind.Change
        override val buildsOn = "phone"
        override fun summary(arguments: JSONObject) = "Act on ${arguments.optString("on")}"
        override suspend fun run(arguments: JSONObject): String {
            val on = arguments.getString("on")
            if (on == refuses) throw AssistantToolException("Gone")
            seen += on
            return "Done"
        }
    }

    private fun turn(
        tool: AssistantTool,
        history: List<AssistantMessage> = emptyList(),
        input: AssistantMessage.User? = AssistantMessage.User("What does a.kt do?"),
        maxSteps: Int = 10,
        picture: () -> AssistantPicture? = { null },
    ) = AssistantTurnRequest(openAi, model, null, "You are iCode.", history, input, listOf(tool), maxSteps, picture)

    @Test fun `runs tool calls sequentially, records usage, and isolates reasoning from history`() = runBlocking {
        val adapter = FakeAdapter(
            listOf(
                { _, live ->
                    live?.invoke("<think>Need a.kt</think>", "Reading")
                    EngineReply("Reading", "Need a.kt", listOf(EngineToolCall("c1", "read_file", """{"path":"a.kt"}""")), EngineUsage(100, 20), "tool_calls")
                },
                { _, _ -> EngineReply("Done", "", emptyList(), EngineUsage(150, 10), "stop") },
            ),
        )
        val tool = ReadTool()
        val rec = Recorder()
        NativeAssistantEngine { _, _ -> adapter }.run(turn(tool), rec)
        assertEquals(listOf("a.kt"), tool.seen)
        val call = AssistantCall("c1", "read_file", """{"path":"a.kt"}""", "Read a.kt", AssistantToolKind.Read)
        assertEquals(
            listOf(
                "used:120",
                AssistantMessage.Reply("Reading", listOf(call), reasoning = "Need a.kt"),
                "calling:c1",
                AssistantResult("c1", "read_file", "fun main() {}", failed = false),
                "used:160",
                AssistantMessage.Reply("Done"),
            ),
            rec.events.filterNot { it is String && it.startsWith("writing:") },
        )
        val echoed = adapter.requests[1].messages.filterIsInstance<EngineMessage.Assistant>().single()
        assertEquals("Reading", echoed.text)
    }

    @Test fun `refuses missing IDs safely, unknown tools, malformed JSON, and cut arguments`() = runBlocking {
        val cut = "{\"path\":\"a.kt\",\"body\":\"hello"
        val adapter = FakeAdapter(
            listOf(
                { _, _ ->
                    EngineReply(
                        "Trying",
                        calls = listOf(
                            EngineToolCall(null, "read_file", """{"path":"a.kt"}"""),
                            EngineToolCall("c2", "nope", "{}"),
                            EngineToolCall("c3", "read_file", EngineSchema.readable(cut)),
                        ),
                        finishReason = "tool_calls",
                    )
                },
                { _, _ -> EngineReply("Recovered", finishReason = "stop") },
            ),
        )
        val tool = ReadTool()
        val rec = Recorder()
        NativeAssistantEngine { _, _ -> adapter }.run(turn(tool), rec)
        assertEquals(listOf("a.kt"), tool.seen)
        val results = rec.events.filterIsInstance<AssistantResult>()
        assertTrue(results[0].callId.startsWith("icode-") && !results[0].failed)
        assertTrue(results[1].failed && "nope" in results[1].output)
        assertTrue(results[2].failed && results[2].output == EngineSchema.refusal(cut))
        val reported = rec.events.filterIsInstance<AssistantMessage.Reply>().first().calls[2]
        assertEquals(cut, reported.arguments)
    }

    @Test fun `after a failed call, those that build on it are not run and the others are`() = runBlocking {
        fun act(id: String, tool: String, on: String) = EngineToolCall(id, tool, "{\"on\":\"$on\"}")
        val adapter = FakeAdapter(
            listOf(
                { _, _ ->
                    EngineReply(
                        "",
                        calls = listOf(act("c1", "tap", "a"), act("c2", "tap", "b"), act("c3", "type", "c"), EngineToolCall("c4", "read_file", "{\"path\":\"a.kt\"}"), act("c5", "tap", "d")),
                        finishReason = "tool_calls",
                    )
                },
                { _, _ -> EngineReply("", calls = listOf(act("c6", "tap", "d")), finishReason = "tool_calls") },
                { _, _ -> EngineReply("Done", finishReason = "stop") },
            ),
        )
        val tap = ActTool("tap", refuses = "b")
        val type = ActTool("type")
        val read = ReadTool()
        val rec = Recorder()
        NativeAssistantEngine { _, _ -> adapter }.run(turn(tap).copy(tools = listOf(tap, type, read)), rec)

        assertEquals("the next reply starts afresh", listOf("a", "d"), tap.seen)
        assertTrue(type.seen.isEmpty())
        assertEquals(listOf("a.kt"), read.seen)
        val results = rec.events.filterIsInstance<AssistantResult>()
        assertEquals(listOf(false, true, true, false, true, false), results.map { it.failed })
        assertEquals("Gone", results[1].output)
        assertTrue(results[2].output.startsWith("Not run"))
        // Every call is announced and answered, so the chat and the provider never miss one.
        assertEquals(List(6) { "calling:c${it + 1}" }, rec.events.filter { it is String && it.startsWith("calling:") })
        assertEquals(List(5) { "c${it + 1}" }, (adapter.requests[1].messages.last() as EngineMessage.ToolResults).results.map { it.callId })
    }

    @Test fun `retries whole when streaming is refused before first frame and remembers per model`() = runBlocking {
        val compatible = AssistantConnection(AssistantProviderKind.OpenAICompatible, "https://example.com/v1", "sk")
        val compatModel = ProviderCatalogue.model(AssistantProviderKind.OpenAICompatible, AssistantModelSpec("m1"))
        val adapter = FakeAdapter(
            listOf(
                { req, _ -> if (req.stream) throw EngineHttpException("OpenAI", 400, """{"error":{"message":"stream_options unsupported"}}""") else EngineReply("Whole", finishReason = "stop") },
                { _, _ -> EngineReply("Whole", finishReason = "stop") },
                { _, _ -> EngineReply("Second", finishReason = "stop") },
            ),
        )
        val engine = NativeAssistantEngine { _, _ -> adapter }
        val req = turn(ReadTool()).copy(connection = compatible, model = compatModel)
        engine.run(req, Recorder())
        engine.run(req, Recorder())
        assertEquals(listOf(true, false, false), adapter.requests.map { it.stream })
    }

    @Test fun `drops refused screen picture and retries step without it`() = runBlocking {
        var stepCount = 0
        val adapter = FakeAdapter(
            listOf(
                { _, _ -> EngineReply("", calls = listOf(EngineToolCall("c1", "read_file", """{"path":"a.kt"}""")), finishReason = "tool_calls") },
                { req, _ ->
                    stepCount++
                    val hasScreen = (req.messages.last() as? EngineMessage.ToolResults)?.screen != null
                    if (hasScreen) throw EngineHttpException("OpenAI", 400, """{"error":{"message":"Image inputs are not supported"}}""")
                    EngineReply("Continued without screen", finishReason = "stop")
                },
                { _, _ -> EngineReply("Continued without screen", finishReason = "stop") },
            ),
        )
        val rec = Recorder()
        NativeAssistantEngine { _, _ -> adapter }.run(turn(ReadTool(), picture = { AssistantPicture(byteArrayOf(1, 2, 3)) }), rec)
        assertEquals(1, rec.picturesRefusedCount)
        assertEquals(AssistantMessage.Reply("Continued without screen"), rec.events.filterIsInstance<AssistantMessage.Reply>().last())
    }

    @Test fun `reports cut-short, filtered, empty, and step-limit endings clearly`() = runBlocking {
        val cutAdapter = FakeAdapter(listOf({ _, _ -> EngineReply("Partial", finishReason = "length") }))
        try {
            NativeAssistantEngine { _, _ -> cutAdapter }.run(turn(ReadTool()), Recorder())
            fail("expected cut short")
        } catch (e: AssistantTurnException) {
            assertEquals(EngineFailures.cutShort(model), e.message)
        }
        val filteredAdapter = FakeAdapter(listOf({ _, _ -> EngineReply("Blocked", finishReason = "SAFETY") }))
        try {
            NativeAssistantEngine { _, _ -> filteredAdapter }.run(turn(ReadTool()), Recorder())
            fail("expected filtered")
        } catch (e: AssistantTurnException) {
            assertEquals(EngineFailures.FILTERED, e.message)
        }
        val emptyAdapter = FakeAdapter(listOf({ _, _ -> EngineReply("", finishReason = "stop") }))
        try {
            NativeAssistantEngine { _, _ -> emptyAdapter }.run(turn(ReadTool()), Recorder())
            fail("expected empty")
        } catch (e: AssistantTurnException) {
            assertEquals(EngineFailures.EMPTY_REPLY, e.message)
        }
        val loopAdapter = FakeAdapter(listOf({ _, _ -> EngineReply("", calls = listOf(EngineToolCall("c1", "read_file", """{"path":"a.kt"}""")), finishReason = "tool_calls") }))
        try {
            NativeAssistantEngine { _, _ -> loopAdapter }.run(turn(ReadTool(), maxSteps = 2), Recorder())
            fail("expected step limit")
        } catch (_: AssistantStepLimitException) {
            assertEquals(2, loopAdapter.requests.size)
        }
    }

    @Test fun `unoffered historical tools convert to text and compact plus answer work with no tools`() = runBlocking {
        val adapter = FakeAdapter(listOf({ _, _ -> EngineReply("Summary text", finishReason = "stop") }))
        val history = listOf(
            AssistantMessage.User("Fix it"),
            AssistantMessage.Reply("", listOf(AssistantCall("w1", "write_file", """{"path":"a.kt"}""", "Write a.kt", AssistantToolKind.Change))),
            AssistantMessage.Results(listOf(AssistantResult("w1", "write_file", "Wrote a.kt", failed = false))),
        )
        val engine = NativeAssistantEngine { _, _ -> adapter }
        engine.run(turn(ReadTool(), history, AssistantMessage.User("Why?", listOf(AssistantAttachment("a.kt", text = "fun main() {}")))), Recorder())
        val firstReq = adapter.requests.first()
        assertTrue(firstReq.messages.filterIsInstance<EngineMessage.Assistant>().all { it.calls.isEmpty() })
        assertTrue(firstReq.messages.filterIsInstance<EngineMessage.Assistant>().single().text.contains("write_file"))
        assertEquals("Summary text", engine.compact(openAi, model, "Sys", history))
        assertEquals("Summary text", engine.answer(openAi, model, "Sys", "Diff"))
        assertTrue(adapter.requests.last().tools.isEmpty())
        assertEquals(AssistantInstructions.COMPACT_REQUEST, (adapter.requests[1].messages.last() as EngineMessage.User).parts.filterIsInstance<EnginePart.Text>().single().text)
    }

    @Test fun `cancelling propagates CancellationException instead of wrapping as failure`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val hanging = FakeAdapter(listOf({ _, _ -> started.complete(Unit); awaitCancellation() }))
        val job = async { NativeAssistantEngine { _, _ -> hanging }.run(turn(ReadTool()), Recorder()) }
        withTimeout(5_000) { started.await() }
        job.cancel()
        assertTrue(runCatching { job.await() }.exceptionOrNull() is CancellationException)
    }
}
