package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentRunningCommand
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ContextUsageSnapshot
import io.ktor.http.ContentType
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

/** How each coding agent's turn ends: finished, cut off on its own side, or failed. None ends as finished that is not. */
class AgentTurnEndsTest {
    private class Told : AgentTurnListener {
        var stopped = false
        var error: String? = null
        var text = ""
        val calls = mutableListOf<AssistantCall>()
        val used = mutableListOf<Long>()
        val end get() = if (error != null) "failed" else if (stopped) "stopped" else "finished"
        override fun onReasoningDelta(full: String) = Unit
        override fun onTextDelta(full: String) = Unit
        override fun onStep(summary: String) = Unit
        override fun onToolCall(call: AssistantCall) { calls += call }
        override fun onToolResult(result: AssistantResult) = Unit
        override fun onApprovalNeeded(action: AgentPendingAction) = Unit
        override fun onUsage(usage: ContextUsageSnapshot) { usage.contextTokens?.let { used += it } }
        override fun onRunningCommands(commands: List<AgentRunningCommand>) = Unit
        override fun onStopped() { stopped = true }
        override fun onComplete(finalText: String, reasoning: String) { text = finalText }
        override fun onError(message: String) { error = message }
    }

    /** One turn of [driver], the agent sending [lines] on [path] and answering the prompt with [answer]. */
    private fun turn(path: String, driver: (AgentdClient) -> AgentSessionDriver, lines: List<String>, answer: String = """{"success":true,"result":{}}"""): Told = runBlocking {
        withTimeout(15_000) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    webSocket(path) {
                        if ("claude" in path) { send(Frame.Text("""{"type":"bridge_state","event":"attached"}""")); incoming.receive() }
                        lines.forEach { send(Frame.Text(it)) }
                        delay(400)
                    }
                    listOf("codex/rpc", "dsh/rpc", "dsh/approvals", "agy/rpc").forEach { rpc ->
                        post("/api/$rpc") {
                            if ("session/prompt" in call.receiveText()) delay(120)
                            call.respondText(answer, ContentType.Application.Json)
                        }
                    }
                }
            }.start(wait = false)
            try {
                val told = Told()
                AgentdClient().use { driver(it).runTurn(AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok"), TurnRequest(SESSION, "/w", "go"), told) }
                told
            } finally { server.stop(10, 50) }
        }
    }

    private fun line(seq: Int, data: String) = """{"type":"bridge_line","seq":$seq,"data":$data}"""
    private fun codex(status: String) = turn("/api/codex/ws", ::CodexDriver, listOf(line(1, """{"method":"turn/completed","params":{"threadId":"$SESSION","turn":{"status":"$status"}}}""")))
    private fun dsh(reason: String) = turn("/api/dsh/ws", ::DshDriver, listOf(line(1, """{"method":"session.event","params":{"sessionId":"$SESSION","event":{"type":"turn/end","data":{"reason":{"kind":"$reason"}}}}}""")))
    private fun agy(reason: String, vararg updates: String) = turn("/api/agy/ws", ::AntigravityDriver,
        updates.mapIndexed { i, update -> line(i + 1, """{"method":"session/update","params":{"sessionId":"$SESSION","update":$update}}""") }, """{"success":true,"result":{"stopReason":"$reason"}}""")
    private fun claude(vararg lines: String) = turn("/api/claude/session", ::ClaudeDriver, lines.toList())
    private fun openCode(kind: CodingAgentKind, event: String) = Told().also { OpenCodeTurnState(SESSION, "/w", it, kind = kind).apply(event, AgentdJson.parseObject("{}")) }

    @Test fun `one that finished has finished, one cut off has not`() {
        assertEquals("finished", codex("completed").end)
        assertEquals("stopped", codex("interrupted").end)
        assertEquals("failed", codex("failed").end)
        assertEquals("finished", dsh("completed").end)
        assertEquals("stopped", dsh("aborted").end)
        assertEquals("failed", dsh("error").end)
        assertEquals("finished", agy("end_turn").end)
        assertEquals("stopped", agy("cancelled").end)
        listOf(CodingAgentKind.OpenCode, CodingAgentKind.LarpCode).forEach { kind ->
            assertEquals("finished", openCode(kind, "session.execution.succeeded").end)
            assertEquals("stopped", openCode(kind, "session.execution.interrupted").end)
        }
        assertEquals("finished", claude(line(1, """{"type":"result","is_error":false}""")).end)
    }

    @Test fun `Claude's process gone without an answer is no answer`() {
        assertEquals("Claude stopped before it had answered", claude("""{"type":"bridge_state","event":"exited","error":""}""").error)
    }

    @Test fun `an answer Antigravity cut short says so, and what it wrote stays`() {
        val told = agy("max_tokens", """{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"Half an"}}""")
        assertEquals("Half an" to "Antigravity's answer was cut short: it reached its length limit", told.text to told.error)
        assertEquals("failed", agy("refusal").end)
        assertEquals("failed", agy("max_turn_requests").end)
    }

    @Test fun `Antigravity's own word for what a call does counts, whatever the call is named`() {
        fun call(id: String, title: String, kind: String) = """{"sessionUpdate":"tool_call","toolCallId":"$id","title":"$title","kind":"$kind"}"""
        val told = agy("end_turn", call("a", "Check the time", "execute"), call("b", "Tidy up", "delete"), call("c", "Look around", "read"))
        assertEquals(listOf(AssistantToolKind.Command, AssistantToolKind.Change, AssistantToolKind.Read), told.calls.map { it.kind })
    }

    @Test fun `what Claude's helper agent runs is told, its words and its context are its own`() {
        val told = claude(
            line(1, """{"type":"assistant","parent_tool_use_id":null,"message":{"usage":{"input_tokens":100},"content":[{"type":"tool_use","id":"t1","name":"Task","input":{}}]}}"""),
            line(2, """{"type":"stream_event","parent_tool_use_id":"t1","event":{"type":"content_block_delta","delta":{"type":"text_delta","text":"helper says"}}}"""),
            line(3, """{"type":"assistant","parent_tool_use_id":"t1","message":{"usage":{"input_tokens":9000},"content":[{"type":"text","text":"helper says"},{"type":"tool_use","id":"t2","name":"Bash","input":{"command":"ls"}}]}}"""),
            line(4, """{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"t2","content":"a"}]}}"""),
            line(5, """{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"t1","content":"done"}]}}"""),
            line(6, """{"type":"assistant","message":{"usage":{"input_tokens":120},"content":[{"type":"text","text":"All good."}]}}"""),
            line(7, """{"type":"result","is_error":false}"""),
        )
        assertEquals(listOf(AssistantToolKind.Read, AssistantToolKind.Command), told.calls.map { it.kind })
        assertEquals("All good." to listOf(100L, 120L), told.text to told.used)
    }

    private companion object { const val SESSION = "11111111-1111-1111-1111-111111111111" }
}
