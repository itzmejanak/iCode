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
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a turn sends Claude, over real HTTP: the effort its model takes, what it keeps, and a chat that only grows. */
class AnthropicTurnTest {
    private var handler: (LocalHttpServer.Request) -> LocalHttpServer.Response = { whole("Done") }
    private val server = LocalHttpServer { handler(it) }
    private val http = EngineHttp()
    private val engine = NativeAssistantEngine.create(http)
    private val connection = AssistantConnection(AssistantProviderKind.Anthropic, server.address(""), "sk-ant")

    private class Used : AssistantEvents {
        val tokens = mutableListOf<Long>()
        override fun writing(reasoning: String, text: String) = Unit
        override fun replied(reply: AssistantMessage.Reply) = Unit
        override fun calling(call: AssistantCall) = Unit
        override fun answered(result: AssistantResult) = Unit
        override fun used(tokens: Long) { this.tokens += tokens }
    }

    /** Every tap leaves another screen of [lines] lines. */
    private class TapTool(private val lines: Int) : AssistantTool {
        private var screens = 0
        override val name = "phone_tap"
        override val description = "Taps"
        override val parameters = listOf(AssistantParameter("element", "Its number"))
        override val kind = AssistantToolKind.Change
        override fun summary(arguments: JSONObject) = "Tap"
        override suspend fun run(arguments: JSONObject): String =
            "Tapped\n\nScreen ${++screens} · App (com.app)\n" + (1..lines).joinToString("\n") { "[$it] button \"Row $it of screen $screens\" · tap" }
    }

    @After fun tearDown() {
        http.close()
        server.close()
    }

    private fun whole(text: String) = LocalHttpServer.Response(
        200,
        "text/event-stream",
        "event: message_start\ndata: {\"message\":{\"usage\":{\"input_tokens\":3,\"cache_creation_input_tokens\":100,\"cache_read_input_tokens\":2000}}}\n\n" +
            "event: content_block_start\ndata: {\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"$text\"}}\n\n" +
            "event: message_delta\ndata: {\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":7}}\n\n",
    )

    private fun thought(sign: String, call: String) = LocalHttpServer.Response(
        200,
        "text/event-stream",
        "event: message_start\ndata: {\"message\":{\"usage\":{\"input_tokens\":3}}}\n\n" +
            "event: content_block_start\ndata: {\"index\":0,\"content_block\":{\"type\":\"thinking\",\"thinking\":\"\"}}\n\n" +
            "event: content_block_delta\ndata: {\"index\":0,\"delta\":{\"type\":\"signature_delta\",\"signature\":\"$sign\"}}\n\n" +
            "event: content_block_start\ndata: {\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"$call\",\"name\":\"phone_tap\"}}\n\n" +
            "event: content_block_delta\ndata: {\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"element\\\":\\\"1\\\"}\"}}\n\n" +
            "event: message_delta\ndata: {\"delta\":{\"stop_reason\":\"tool_use\"},\"usage\":{\"output_tokens\":12}}\n\n",
    )

    private fun turn(model: AssistantModel, effort: AssistantEffort? = null, tool: AssistantTool = TapTool(3), steps: Int = 4, picture: () -> AssistantPicture? = { null }) =
        AssistantTurnRequest(connection, model, effort, "You are iCode.", emptyList(), AssistantMessage.User("Go"), listOf(tool), steps, picture)

    private fun model(id: String) = ProviderCatalogue.model(AssistantProviderKind.Anthropic, AssistantModelSpec(id))
    private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }
    private fun JSONObject.messages(): List<JSONObject> = getJSONArray("messages").objects()
    private fun JSONObject.blocks(): List<JSONObject> = getJSONArray("content").objects()

    /** As the model reads it: what Claude is asked to keep is no part of a message. */
    private fun JSONObject.asRead(): String = JSONObject(toString()).also { m -> m.blocks().forEach { it.remove("cache_control") } }.toString()

    @Test fun `each Claude is asked to think in the way it takes`() = runBlocking {
        suspend fun sent(id: String, effort: AssistantEffort?): JSONObject {
            engine.run(turn(model(id), effort), Used())
            return JSONObject(server.requests.last().body)
        }
        listOf("claude-sonnet-4-6", "claude-opus-4-8", "claude-opus-5", "claude-opus-5-6", "claude-fable-5-2").forEach { id ->
            val body = sent(id, AssistantEffort.High)
            assertEquals(id, "adaptive", body.getJSONObject("thinking").getString("type"))
            assertFalse(id, body.getJSONObject("thinking").has("budget_tokens"))
            assertEquals(id, "high", body.getJSONObject("output_config").getString("effort"))
        }
        assertEquals("max", sent("claude-opus-5", AssistantEffort.Max).getJSONObject("output_config").getString("effort"))
        val older = sent("claude-haiku-4-5", AssistantEffort.Medium)
        assertEquals("enabled", older.getJSONObject("thinking").getString("type"))
        assertEquals(12_000, older.getJSONObject("thinking").getInt("budget_tokens"))
        assertFalse(older.has("output_config"))
        val auto = sent("claude-opus-5", null)
        assertFalse(auto.has("thinking") || auto.has("output_config"))
        // A Claude iCode has no facts of thinks unasked: its thoughts must not use up the answer's room.
        assertEquals(64_000, sent("claude-opus-9", null).getInt("max_tokens"))
    }

    @Test fun `a turn keeps its instructions and its newest message, and counts the tokens kept`() = runBlocking {
        var step = 0
        handler = { if (++step < 3) thought("s$step", "t$step") else whole("Done") }
        val used = Used()
        engine.run(turn(model("claude-opus-5")), used)
        server.requests.map { JSONObject(it.body) }.forEach { body ->
            assertEquals("ephemeral", body.getJSONArray("system").getJSONObject(0).getJSONObject("cache_control").getString("type"))
            val kept = body.messages().flatMap { it.blocks() }.filter { it.has("cache_control") }
            assertEquals("one mark, on the last block", 1, kept.size)
            assertTrue(body.messages().last().blocks().last().has("cache_control"))
        }
        assertEquals("tokens Claude kept fill the context too", 2_110L, used.tokens.last())

        handler = { LocalHttpServer.Response(200, "application/json", """{"content":[{"type":"text","text":"fix: it"}],"stop_reason":"end_turn"}""") }
        assertEquals("fix: it", engine.answer(connection, model("claude-opus-5"), "Write it.", "Diff"))
        assertFalse("asked once, nothing is kept", "cache_control" in server.requests.last().body)
    }

    /**
     * Claude as it checks a chat: each thought is tied to all that came before it, and a request that changed
     * any of that is refused (platform.claude.com, "Prefix checks on thinking blocks").
     */
    @Test fun `a long turn on the phone never changes what a thought followed, and is mostly read before`() = runBlocking {
        val before = mutableMapOf<String, String>()
        var step = 0
        var repeated = 0L
        var total = 0L
        var last = emptyList<String>()
        var most = 0L
        handler = { request ->
            val messages = JSONObject(request.body).messages()
            val read = messages.map { it.asRead() }
            val broken = messages.indices.any { at ->
                messages[at].blocks().filter { it.getString("type") == "thinking" }.any { before[it.getString("signature")] != read.take(at).joinToString() }
            }
            val same = read.zip(last).takeWhile { (now, then) -> now == then }.size
            repeated += read.take(same).sumOf { it.length }
            total += read.sumOf { it.length }
            most = maxOf(most, read.sumOf { it.length }.toLong())
            last = read
            when {
                broken -> LocalHttpServer.Response(400, "application/json", """{"error":{"message":"thinking blocks are bound to a different conversation"}}""")
                ++step > STEPS -> whole("Done")
                else -> thought("sig-$step", "tu-$step").also { before["sig-$step"] = read.joinToString() }
            }
        }
        var pictures = 0
        engine.run(
            turn(model("claude-opus-5").copy(contextWindow = 160_000), tool = TapTool(lines = 200), steps = STEPS + 1) {
                AssistantPicture(ByteArray(40)).takeIf { ++pictures % 3 == 0 }
            },
            Used(),
        )
        assertEquals("no request refused", STEPS + 1, server.requests.size)
        assertTrue("$repeated of $total characters were sent before", repeated > total * 0.75)
        assertTrue("old screens are let go in time: $most characters at most", most < 160_000)
        assertTrue(server.requests.last().body.contains("older screen omitted"))
    }

    @Test fun `a screen that stays the same goes to the model once, and to the chat every time`() = runBlocking {
        var step = 0
        handler = { if (++step <= 4) thought("s$step", "t$step") else whole("Done") }
        var taps = 0
        val still = object : AssistantTool by TapTool(0) {
            override suspend fun run(arguments: JSONObject) = "Tapped\n\nScreen ${++taps} · App (com.app)\n" + (1..30).joinToString("\n") { "[$it] button \"Row $it\" · tap" }
        }
        val kept = mutableListOf<String>()
        val chat = object : AssistantEvents by Used() {
            override fun answered(result: AssistantResult) { kept += result.output }
        }
        engine.run(turn(model("claude-opus-5"), tool = still, steps = 5), chat)
        val sent = JSONObject(server.requests.last().body).messages().flatMap { it.blocks() }.filter { it.getString("type") == "tool_result" }.map { it.get("content").toString() }
        assertEquals(4, sent.size)
        assertEquals("whole once", 1, sent.count { "[30] button" in it })
        assertEquals("then said", 3, sent.drop(1).count { "The screen is the same as screen 1." in it })
        assertTrue("the user's chat keeps what was read", kept.size == 4 && kept.all { "[30] button" in it })
    }

    @Test fun `the models a server lists come with what it says of them`() = runBlocking {
        handler = {
            LocalHttpServer.Response(
                200,
                "application/json",
                """{"data":[{"id":"claude-opus-9","max_input_tokens":1000000,"max_tokens":128000,"capabilities":{"image_input":{"supported":true},"thinking":{"supported":true}}},{"id":"claude-plain"}]}""",
            )
        }
        val (newest, plain) = engine.available(connection)
        assertEquals(1_000_000L, newest.contextWindow)
        assertEquals(128_000L, newest.maxOutput)
        assertTrue(newest.images && newest.reasons && AssistantEffort.Max in newest.efforts)
        assertNull(plain.contextWindow)
        assertTrue(plain.efforts.isEmpty())
    }

    private companion object {
        const val STEPS = 40
    }
}
