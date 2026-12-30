package dev.icode.mobile.bench

import dev.icode.mobile.data.agents.AgentPermissionRequest
import dev.icode.mobile.data.agents.AgentSessionDriver
import dev.icode.mobile.data.agents.AgentTurnListener
import dev.icode.mobile.data.agents.AgentdClient
import dev.icode.mobile.data.agents.AgentdEndpoint
import dev.icode.mobile.data.agents.TurnRequest
import dev.icode.mobile.data.assistant.AssistantEvents
import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantStepLimitException
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.assistant.AssistantTurnException
import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ContextUsageSnapshot
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.httpMethod
import io.ktor.server.request.receiveText
import io.ktor.server.request.path
import io.ktor.server.response.respondText
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import java.io.File
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A coding agent asked for the proof jobs: it gets the phone tools and nothing else, and all it had is as it was after. */
class PhoneAgentModelTest {
    @get:Rule val temp = TemporaryFolder()

    private val users = """{"type":"remote","url":"http://127.0.0.1:9/mcp","headers":{"Authorization":"Bearer the-app's"}}"""
    private val servers = Collections.synchronizedMap(linkedMapOf("icode" to users, "own" to """{"type":"remote","url":"http://user.example"}"""))
    private val asked = Collections.synchronizedList(mutableListOf<String>())
    private var saved = "[]"
    private val events = Heard()
    private var aborted = 0

    @Test
    fun `the agent has the phone tools over the link, and it is counted as any model is`() {
        ask { request, listener ->
            assertEquals(listOf("ses_1", "/root/proof", "m", "max", AssistantPermission.AskFirst), listOf(request.sessionId, request.cwd, request.modelId, request.effort, request.permission))
            assertTrue(request.prompt, "Fill it in" in request.prompt && "phone_act" in request.prompt)
            assertTrue(call("phone_act", "Ann").contains("typed Ann"))
            listener.onUsage(ContextUsageSnapshot(contextTokens = 700))
            assertTrue(call("phone_act", "refuse").contains("not that one"))
            listener.onTextDelta("Done.")
            listener.onUsage(ContextUsageSnapshot(contextTokens = 800))
            listener.onUsage(ContextUsageSnapshot(sessionTotalTokens = 1_500))
            listener.onComplete("Done.", "")
        }
        assertEquals(listOf("call phone_act", "answer ok", "reply", "used 700", "call phone_act", "answer refused", "reply Done.", "used 800"), events.heard)
        assertEquals("nothing to stop", 0, aborted)
        asItWas()
    }

    @Test
    fun `what ends the job keeps the answer from the agent, and stops it`() {
        var got = ""
        val end = CancellationException("left")
        tool = { throw end }
        val thrown = runCatching { ask { _, _ -> got = call("phone_act", "Ann"); awaitCancellation() } }.exceptionOrNull()
        assertEquals("left", thrown?.message)
        assertFalse(got, "typed" in got)
        assertEquals(1, aborted)
        asItWas()
    }

    @Test
    fun `the tokens and the requests have an end here too`() {
        events.onUsed = { throw CancellationException("spent") }
        assertEquals("spent", runCatching { ask { _, listener -> listener.onUsage(ContextUsageSnapshot(contextTokens = 5)); awaitCancellation() } }.exceptionOrNull()?.message)
        events.onUsed = {}
        assertTrue(runCatching { ask { _, listener -> repeat(4) { listener.onUsage(ContextUsageSnapshot(contextTokens = 5)) }; awaitCancellation() } }.exceptionOrNull() is AssistantStepLimitException)
        assertEquals(2, aborted)
        asItWas()
    }

    @Test
    fun `nothing of its own is allowed, and it is told so`() {
        ask { _, listener ->
            listener.onPermissionRequest(permission("p1", phone = false))
            listener.onPermissionRequest(permission("p2", phone = true))
            listener.onToolCall(AssistantCall("c1", "shell", "{}", "ls", AssistantToolKind.Change))
            listener.onToolCall(AssistantCall("c2", "icode_phone_act", "{}", "act", AssistantToolKind.Change))
            listener.onToolResult(AssistantResult("c1", "shell", "no", failed = true))
            withTimeout(5_000) { while (asked.count { "attention" in it } < 2) delay(5) }
        }
        assertEquals("its own tools count, the phone's are not counted twice", listOf("call shell", "answer refused"), events.heard)
        val answers = asked.filter { "attention" in it }
        assertTrue("$answers", answers.any { "\"p1\"" in it && "\"deny\"" in it } && answers.any { "\"p2\"" in it && "\"approve\"" in it })
    }

    @Test
    fun `approvals the user saved are not lost to a test`() {
        saved = """[{"id":"per_1"}]"""
        val thrown = runCatching { ask { _, _ -> error("not to be asked") } }.exceptionOrNull()
        assertTrue("$thrown", thrown is AssistantTurnException && "approvals" in thrown.message.orEmpty())
        assertEquals(emptyList<String>(), asked.filterNot { it.startsWith("GET") })
    }

    @Test
    fun `where there was no link there is none after`() {
        servers.remove("icode")
        ask { _, _ -> }
        assertEquals(setOf("own"), servers.keys)
    }

    @Test
    fun `what fails in the agent is told as it says it`() {
        val thrown = runCatching { ask { _, listener -> listener.onError("Rate limited") } }.exceptionOrNull()
        assertTrue(thrown is AssistantTurnException)
        assertEquals("Rate limited", thrown?.message)
        asItWas()
    }

    @Test
    fun `a free model's limit is an end, not something to go around`() {
        listOf("Rotating IP · retrying (attempt 2)…", "Resetting session & rotating WARP IP…", "Resetting session · waiting to resume…", "WARP IP rotated · resuming…").forEach { says ->
            val thrown = runCatching { ask { _, listener -> listener.onStep(says); awaitCancellation() } }.exceptionOrNull()
            assertEquals(says, PhoneAgentModel.NEW_ADDRESS, thrown?.message)
        }
        assertEquals(4, aborted)
        told.clear()
        ask { _, listener -> listOf("Starting WARP…", "Retrying in 2s (attempt 1)…", "Running act…").forEach(listener::onStep) }
        assertEquals("these are no end", listOf("asked", "Starting WARP…", "Retrying in 2s (attempt 1)…", "Running act…"), told)
        asItWas()
    }

    @Test
    fun `a chat that is there after a first go is deleted again, and one that stays is told`() {
        stubborn = 2
        ask { _, _ -> }
        asItWas()
        assertEquals(3, asked.count { it.startsWith("DELETE /api/larpcode/x/session") })
        stubborn = 99
        val thrown = runCatching { ask { _, _ -> } }.exceptionOrNull()
        assertEquals("A chat of the test is left in LarpCode", thrown?.message)
        assertEquals("the link is back all the same", JSONObject(users).toString(), JSONObject(servers["icode"]!!).toString())
    }

    /** How often the chat is still there after it was deleted. */
    private var stubborn = 0
    private var chat = false

    private val told = Collections.synchronizedList(mutableListOf<String>())

    private fun asItWas() {
        assertEquals(JSONObject(users).toString(), JSONObject(servers["icode"]!!).toString())
        assertEquals(listOf("icode", "own"), servers.keys.sorted())
        assertFalse("the chat is gone", chat)
        assertFalse("the folder is gone", File(temp.root, "proof").exists())
    }

    private var tool: suspend (JSONObject) -> String = { arguments ->
        if (arguments.getString("text") == "refuse") throw AssistantToolException("not that one") else "typed ${arguments.getString("text")}"
    }

    private fun ask(turn: suspend (TurnRequest, AgentTurnListener) -> Unit) = runBlocking {
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                route("{...}") {
                    handle {
                        val body = call.receiveText()
                        val path = call.request.path()
                        asked += "${call.request.httpMethod.value} $path $body"
                        val name = path.substringAfter("/mcp/", "")
                        when {
                            path.endsWith("/permission/saved") -> call.respondText("""{"data":$saved}""", ContentType.Application.Json)
                            path.endsWith("/mcp") -> call.respondText("""{"success":true,"servers":{${servers.entries.joinToString { "\"${it.key}\":${it.value}" }}}}""", ContentType.Application.Json)
                            path.endsWith("/x/session/ses_1") && call.request.httpMethod.value == "DELETE" -> { if (stubborn-- <= 0) chat = false; call.respondText("""{"success":true}""") }
                            path.endsWith("/x/session/ses_1") -> call.respondText("{}", ContentType.Application.Json, if (chat) HttpStatusCode.OK else HttpStatusCode.NotFound)
                            name.isNotEmpty() -> { if (call.request.httpMethod.value == "PUT") servers[name] = body else servers.remove(name); call.respondText("""{"success":true}""") }
                            else -> call.respondText("""{"success":true}""", ContentType.Application.Json)
                        }
                    }
                }
            }
        }.start(wait = false)
        try {
            AgentdClient().use { client ->
                val endpoint = AgentdEndpoint(server.engine.resolvedConnectors().single().port, "t")
                val model = PhoneAgentModel(Agent(turn), client, { endpoint }, temp.root, File(temp.root, "proof"), "/root/proof", PhoneAgentModel.Choice("m", "build", "max"), linkMillis = 50, againMillis = 5)
                withTimeout(15_000) { model.ask(ProofQuestion("Fill it in", few = true, listOf(Typing()), AssistantStep(progress = { told += it }), maxRequests = 3, asked = { told += "asked" }), events) }
            }
        } finally {
            server.stop(50, 200)
        }
    }

    /** Calls [name] as the agent does: over the link it was given. */
    private suspend fun call(name: String, text: String): String = HttpClient(OkHttp).use { http ->
        val link = JSONObject(servers["icode"]!!)
        suspend fun post(session: String?, body: String) = http.post(link.getString("url")) {
            header(HttpHeaders.Authorization, link.getJSONObject("headers").getString("Authorization"))
            header(HttpHeaders.Accept, "application/json, text/event-stream")
            session?.let { header("mcp-session-id", it) }
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        val session = post(null, """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"test","version":"1.0"}}}""").headers["mcp-session-id"]
        post(session, """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"$name","arguments":{"text":"$text"}}}""").bodyAsText()
    }

    private fun permission(id: String, phone: Boolean) =
        AgentPermissionRequest(id, CodingAgentKind.LarpCode, "ses_1", AssistantToolKind.Change, if (phone) "icode_phone_act" else "shell", "ls", "", isIcodeMcpTool = phone)

    private inner class Typing : AssistantTool {
        override val name = "phone_act"
        override val description = "Acts."
        override val parameters = emptyList<AssistantParameter>()
        override val kind = AssistantToolKind.Change
        override fun summary(arguments: JSONObject) = "act"
        override suspend fun run(arguments: JSONObject) = tool(arguments)
    }

    private inner class Agent(private val turn: suspend (TurnRequest, AgentTurnListener) -> Unit) : AgentSessionDriver {
        override val kind = CodingAgentKind.LarpCode
        override suspend fun listModels(endpoint: AgentdEndpoint, cwd: String) = emptyList<AgentModelOption>()
        override suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?): String {
            assertTrue("a chat of its own, in a folder of its own", existingId == null && File(temp.root, "proof").isDirectory)
            chat = true
            return "ses_1"
        }
        override suspend fun runTurn(endpoint: AgentdEndpoint, request: TurnRequest, listener: AgentTurnListener) = turn(request, listener)
        override suspend fun abortTurn(endpoint: AgentdEndpoint, sessionId: String) { aborted++ }
    }

    private class Heard : AssistantEvents {
        val heard: MutableList<String> = Collections.synchronizedList(mutableListOf())
        var onUsed: () -> Unit = {}
        override fun writing(reasoning: String, text: String) = Unit
        override fun replied(reply: AssistantMessage.Reply) { heard += "reply ${reply.text}".trim() }
        override fun calling(call: AssistantCall) { heard += "call ${call.tool}" }
        override fun answered(result: AssistantResult) { heard += if (result.failed) "answer refused" else "answer ok" }
        override fun used(tokens: Long) { heard += "used $tokens"; onUsed() }
    }
}
