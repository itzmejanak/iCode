package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantTurnException
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.data.storage.WorkspacePaths
import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.CodingAgentKind
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.httpMethod
import io.ktor.server.request.receiveText
import io.ktor.server.request.uri
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.routing.RoutingContext
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A commit message from a coding agent: it can do nothing but answer, and leaves nothing behind. */
class AgentSingleAnswerTest {
    @get:Rule val temp = TemporaryFolder()

    /** "METHOD path body", in the order they came. */
    private val asked = CopyOnWriteArrayList<String>()
    private val deleted = CopyOnWriteArrayList<String>()
    private var refusesRules = false
    private var deletesAtOnce = true
    private var says = """{"type":"session.text.delta","data":{"sessionID":"SID","ordinal":0,"delta":"feat: add login"}}"""
    private var chatWorking = false
    private var there = true
    private val originalWriter = BackendLog.writer
    private val client = AgentdClient()
    private val paths by lazy { GuestPaths(temp.newFolder("rootfs"), WorkspacePaths(temp.newFolder("workspaces"))) }
    private val prompted = CompletableDeferred<Unit>()

    private val server: EmbeddedServer<*, *> = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
        routing { route("{path...}") { handle { answer() } } }
    }.start(wait = false)

    private suspend fun RoutingContext.answer() {
        val path = call.request.uri
        val method = call.request.httpMethod.value
        val id = path.substringAfter("/x/session/", "").substringBefore('/')
        if (path.endsWith("/x/event")) {
            call.respondTextWriter(ContentType.Text.EventStream) {
                write(": hello\n\n"); flush()
                prompted.await()
                write("data: ${says.replace("SID", session())}\n\n"); flush()
                write("data: {\"type\":\"session.idle\",\"data\":{\"sessionID\":\"${session()}\"}}\n\n"); flush()
            }
            return
        }
        asked += "$method $path ${call.receiveText()}"
        val ok = """{"success":true,"data":[]}"""
        when {
            method == "PATCH" && refusesRules -> call.respondText("no", status = HttpStatusCode.BadRequest)
            method == "DELETE" -> { if (deletesAtOnce || deleted.isNotEmpty()) deleted += id else deletesAtOnce = true; call.respondText(ok, ContentType.Application.Json) }
            method == "GET" && id.isNotEmpty() && id in deleted -> call.respondText("""{"name":"SessionNotFoundError"}""", status = HttpStatusCode.NotFound)
            else -> { if (path.endsWith("/prompt")) prompted.complete(Unit); call.respondText(ok, ContentType.Application.Json) }
        }
    }

    private fun session() = asked.first { it.startsWith("POST /api/larpcode/x/session ") }.substringAfter("\"id\":\"").substringBefore('"')

    @After fun stop() {
        server.stop(0, 0)
        client.close()
        BackendLog.writer = originalWriter
    }

    private suspend fun single(vararg drivers: AgentSessionDriver, timeout: Long = 10_000L): AgentSingleAnswer {
        BackendLog.writer = { _, _, _ -> }
        val endpoint = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
        return AgentSingleAnswer(client, drivers.associateBy { it.kind }, paths, { endpoint }, { _, _ -> there }, { chatWorking }, null, timeout, againMillis = 20L)
    }

    private fun larpCode() = OpenCodeDriver(client, CodingAgentKind.LarpCode)
    private fun refusal(block: suspend () -> Unit): String? = runBlocking { withTimeout(20_000) { runCatching { block() } } }.exceptionOrNull().let { (it as AssistantTurnException).message }

    @Test fun `LarpCode answers without a tool, in a session of its own that is gone afterwards`() = runBlocking {
        withTimeout(20_000) {
            deletesAtOnce = false
            assertEquals("feat: add login", single(larpCode()).ask(CodingAgentKind.LarpCode, "opencode/big-pickle", "Describe this"))
            val rules = asked.single { it.startsWith("PATCH ") }
            assertTrue(rules, rules.endsWith("""{"permissions":[{"action":"*","resource":"*","effect":"deny"}]}"""))
            assertTrue("the rule is there before the message", asked.indexOf(rules) < asked.indexOfFirst { "/prompt " in it })
            assertTrue(asked.first { "/model " in it }.contains("big-pickle"))
            assertTrue("an empty folder, not the project", asked.first { it.startsWith("POST /api/larpcode/x/session ") }.contains("\"directory\":\"/root/.icode/single-answer\""))
            assertEquals("deleted at the second go", listOf(session()), deleted.distinct())
            assertFalse("nothing was left to stop", asked.any { "/interrupt" in it })
        }
    }

    @Test fun `a session that does not take the rule is not asked, and is deleted`() {
        refusesRules = true
        runBlocking { withTimeout(20_000) { assertTrue(runCatching { single(larpCode()).ask(CodingAgentKind.LarpCode, null, "Describe this") }.isFailure) } }
        assertFalse(asked.any { "/prompt " in it })
        assertEquals(listOf(session()), deleted.distinct())
    }

    @Test fun `the agent's own words for a failure are kept, and the session is deleted`() {
        says = """{"type":"session.execution.failed","data":{"sessionID":"SID","error":{"type":"unknown","message":"Model not found"}}}"""
        assertTrue(refusal { single(larpCode()).ask(CodingAgentKind.LarpCode, null, "Describe this") }.orEmpty().contains("Model not found"))
        assertEquals(listOf(session()), deleted.distinct())
    }

    /** An agent that may ask for something: Claude, Codex and the others keep their tools. */
    private inner class Asking(override val kind: CodingAgentKind, private val hangs: Boolean = false) : AgentSessionDriver {
        val requests = CopyOnWriteArrayList<TurnRequest>()
        val aborted = CopyOnWriteArrayList<String>()
        override suspend fun listModels(endpoint: AgentdEndpoint, cwd: String) = emptyList<AgentModelOption>()
        override suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?) = "one".also { check(existingId == null) }
        override suspend fun runTurn(endpoint: AgentdEndpoint, request: TurnRequest, listener: AgentTurnListener) {
            requests += request
            if (hangs) awaitCancellation()
            listener.onApprovalNeeded(AgentPendingAction(id = "req-1", agent = kind, chatId = "one", kind = "permission", title = "Run rm", detail = ""))
            while (asked.none { "/api/attention/answer" in it }) delay(5)
            listener.onComplete("fix: say it once", "")
        }
        override suspend fun abortTurn(endpoint: AgentdEndpoint, sessionId: String) { aborted += sessionId }
    }

    @Test fun `whatever another agent asks for is refused`() = runBlocking {
        withTimeout(20_000) {
            val claude = Asking(CodingAgentKind.Claude)
            assertEquals("fix: say it once", single(claude).ask(CodingAgentKind.Claude, "haiku", "Describe this"))
            assertTrue(claude.requests.single().noTools)
            val answer = asked.single { "/api/attention/answer" in it }
            assertTrue(answer, "\"action\":\"deny\"" in answer && "\"item_id\":\"req-1\"" in answer)
            assertTrue(asked.any { it.startsWith("DELETE /api/claude/sessions/one") })
        }
    }

    @Test fun `one that takes too long, or is stopped, is stopped at the agent too and deleted`() = runBlocking {
        withTimeout(20_000) {
            val claude = Asking(CodingAgentKind.Claude, hangs = true)
            val late = runCatching { single(claude, timeout = 50L).ask(CodingAgentKind.Claude, null, "Describe this") }.exceptionOrNull()
            assertEquals("${CodingAgentKind.Claude.displayName} took too long to answer: try again", late?.message)
            assertEquals(listOf("one"), claude.aborted)

            val answering = single(claude)
            val job = launch { answering.ask(CodingAgentKind.Claude, null, "Describe this") }
            while (claude.requests.size < 2) delay(5)
            job.cancelAndJoin()
            assertEquals(listOf("one", "one"), claude.aborted)
            assertEquals(2, asked.count { it.startsWith("DELETE /api/claude/sessions/one") })
        }
    }

    @Test fun `while a chat has iCode's tools open only an agent without tools is asked`() {
        chatWorking = true
        val claude = Asking(CodingAgentKind.Claude)
        assertEquals("${CodingAgentKind.Claude.displayName} can write once the agent at work in a chat has finished", refusal { single(claude).ask(CodingAgentKind.Claude, null, "Describe this") })
        assertTrue(claude.requests.isEmpty() && asked.isEmpty())
        assertEquals("feat: add login", runBlocking { single(larpCode()).ask(CodingAgentKind.LarpCode, null, "Describe this") })
    }

    @Test fun `an agent that is not installed is said, and nothing is asked of it`() {
        there = false
        assertEquals("LarpCode is not installed: choose another model", refusal { single(larpCode()).ask(CodingAgentKind.LarpCode, null, "Describe this") })
        assertTrue(asked.isEmpty())
    }

    @Test fun `each agent's session is deleted in its own way`() = runBlocking {
        withTimeout(20_000) {
            val delete = AgentSessionDelete(client, AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok"), againMillis = 5L)
            assertTrue(delete.delete(CodingAgentKind.Codex, "t-1"))
            assertTrue(asked.last(), asked.last().startsWith("POST /api/codex/rpc ") && """"method":"thread/delete","params":{"threadId":"t-1"}""" in asked.last())
            assertTrue(delete.delete(CodingAgentKind.DeepSeekHarness, "d-1"))
            assertTrue(asked.last().startsWith("POST /api/dsh/sessions/d-1/delete"))
            assertTrue(delete.delete(CodingAgentKind.Antigravity, "a-1"))
            assertTrue(""""method":"session/delete","params":{"sessionId":"a-1"}""" in asked.last())
        }
    }
}
