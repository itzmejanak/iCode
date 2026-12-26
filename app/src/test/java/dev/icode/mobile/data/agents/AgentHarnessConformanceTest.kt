package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentRunningCommand
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantTurn
import dev.icode.mobile.domain.phone.PhoneAccess
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.domain.voice.VoiceState
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cross-harness conformance matrix verifying the shared Phase 3/4 contract across all four
 * coding-agent drivers, `AgentTurnAccumulator`, `AgentEventParser`, `AgentMcpBridge`, and
 * `PhoneOverlay`.
 */
class AgentHarnessConformanceTest {
    private class RecordingListener : AgentTurnListener {
        val textDeltas = mutableListOf<String>()
        val calls = mutableListOf<AssistantCall>()
        val results = mutableListOf<AssistantResult>()
        val approvals = mutableListOf<AgentPendingAction>()
        val usages = mutableListOf<Long>()
        var finalText = ""
        var finalReasoning = ""
        var error: String? = null
        override fun onReasoningDelta(full: String) = Unit
        override fun onTextDelta(full: String) { textDeltas += full }
        override fun onStep(summary: String) = Unit
        override fun onToolCall(call: AssistantCall) { calls += call }
        override fun onToolResult(result: AssistantResult) { results += result }
        override fun onApprovalNeeded(action: AgentPendingAction) { approvals += action }
        override fun onUsage(contextTokens: Long) { usages += contextTokens }
        override fun onRunningCommands(commands: List<AgentRunningCommand>) = Unit
        override fun onComplete(finalText: String, reasoning: String) { this.finalText = finalText; this.finalReasoning = reasoning }
        override fun onError(message: String) { error = message }
    }

    private class FakeTool(override val name: String, private val reply: String = "ok") : AssistantTool {
        override val description = "fake $name"
        override val parameters = listOf(AssistantParameter("arg", "input"))
        override val kind = AssistantToolKind.Read
        override fun summary(arguments: JSONObject) = name
        override suspend fun run(arguments: JSONObject) = "$reply:${arguments.optString("arg")}"
    }

    @Test fun `AgentTurnAccumulator separates steps, suppresses trailing deltas, deduplicates tools, and joins ordinals`() {
        val listener = RecordingListener()
        val acc = AgentTurnAccumulator("/ws", listener)

        acc.appendText("Checking ")
        acc.appendText("now.")
        acc.finalizeStep("Checking now.")
        acc.appendText("duplicate tail")
        assertEquals("Checking now.", acc.currentText())

        assertEquals("phone_screen", acc.recordToolCall("c1", "mcp__icode__phone_screen", null)?.tool)
        assertNull(acc.recordToolCall("c1", "mcp__icode__phone_screen", null))
        acc.appendText("stale delta")
        assertEquals("", acc.currentText())

        acc.recordToolResult("c1", "tool", "Screen 1", failed = false)
        acc.appendText("Done.")
        assertEquals("Done.", acc.currentText())

        acc.startStep()
        acc.appendText("First", "0")
        acc.appendText("Second", "1")
        assertEquals("First\n\nSecond", acc.currentText())
    }

    @Test fun `AgentEventParser normalizes MCP envelopes and extracts real Codex MCP outputs`() {
        val codexScreen = AgentEventParser.buildToolCall(
            id = "m1",
            tool = "mcpToolCall",
            input = AgentdJson.parseObject("""{"type":"mcpToolCall","server":"icode","tool":"phone_screen","arguments":{}}"""),
            cwd = "/root",
        )
        assertEquals("phone_screen", codexScreen.tool)
        assertEquals("Read the screen", codexScreen.summary)
        assertEquals(AssistantToolKind.Read, codexScreen.kind)

        val codexTap = AgentEventParser.buildToolCall(
            id = "m2",
            tool = "mcpToolCall",
            input = AgentdJson.parseObject("""{"server":"icode","tool":"phone_tap","arguments":{"element":4}}"""),
            cwd = "/root",
        )
        assertEquals("Tap [4]", codexTap.summary)

        val dshLook = AgentEventParser.buildToolCall("m3", "mcp__icode__phone_look", buildJsonObject {}, "/root")
        assertEquals("phone_look", dshLook.tool)
        assertEquals("Look at the screen", dshLook.summary)

        val nonPhone = AgentEventParser.buildToolCall(
            id = "m4",
            tool = "mcpToolCall",
            input = AgentdJson.parseObject("""{"server":"docs","tool":"search","arguments":{"q":"ktor"}}"""),
            cwd = "/root",
        )
        assertEquals("docs · search", nonPhone.summary)

        val completed = AgentdJson.parseObject("""{"type":"mcpToolCall","status":"completed","result":{"content":[{"type":"text","text":"Screen 3 · iCode"}],"isError":false}}""")
        assertFalse(AgentEventParser.isMcpToolFailed(completed))
        assertEquals("Screen 3 · iCode", AgentEventParser.extractMcpToolOutput(completed))

        val failed = AgentdJson.parseObject("""{"type":"mcpToolCall","status":"completed","result":{"content":[{"type":"text","text":"denied"}],"isError":true}}""")
        assertTrue(AgentEventParser.isMcpToolFailed(failed))
    }

    @Test fun `CodexDriver sends turnId on interrupt, parses MCP & usage, separates steps, and reconnects with seq`() = runBlocking {
        withTimeout(15_000) {
            val interruptBodies = mutableListOf<String>()
            val sinceParams = mutableListOf<String>()
            var wsCount = 0
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    webSocket("/api/codex/ws") {
                        sinceParams += call.request.queryParameters["since"].orEmpty()
                        wsCount++
                        if (wsCount == 1) {
                            send(Frame.Text("""{"type":"bridge_line","seq":10,"data":{"method":"turn/started","params":{"threadId":"thr-1","turn":{"id":"turn-42"}}}}"""))
                            send(Frame.Text("""{"type":"bridge_line","seq":11,"data":{"method":"item/agentMessage/delta","params":{"threadId":"thr-1","delta":"Checking screen."}}}"""))
                            send(Frame.Text("""{"type":"bridge_line","seq":12,"data":{"method":"item/started","params":{"threadId":"thr-1","item":{"id":"mc-1","type":"mcpToolCall","server":"icode","tool":"phone_screen","arguments":{}}}}}"""))
                            close(CloseReason(CloseReason.Codes.INTERNAL_ERROR, "drop"))
                        } else {
                            // Duplicate seq 12 must be suppressed; 13..15 processed cleanly.
                            send(Frame.Text("""{"type":"bridge_line","seq":12,"data":{"method":"item/started","params":{"threadId":"thr-1","item":{"id":"mc-1","type":"mcpToolCall","server":"icode","tool":"phone_screen","arguments":{}}}}}"""))
                            send(Frame.Text("""{"type":"bridge_line","seq":13,"data":{"method":"item/completed","params":{"threadId":"thr-1","item":{"id":"mc-1","type":"mcpToolCall","server":"icode","tool":"phone_screen","status":"completed","result":{"content":[{"type":"text","text":"Screen 9 · Ready"}]}}}}}"""))
                            send(Frame.Text("""{"type":"bridge_line","seq":14,"data":{"method":"thread/tokenUsage/updated","params":{"threadId":"thr-1","tokenUsage":{"last":{"inputTokens":1234,"totalTokens":1300}}}}}"""))
                            send(Frame.Text("""{"type":"bridge_line","seq":15,"data":{"method":"item/agentMessage/delta","params":{"threadId":"thr-1","delta":"On Ready screen."}}}"""))
                            send(Frame.Text("""{"type":"bridge_line","seq":16,"data":{"method":"turn/completed","params":{"threadId":"thr-1","turn":{"id":"turn-42","status":"completed"}}}}"""))
                        }
                    }
                    post("/api/codex/rpc") {
                        val body = call.receiveText()
                        if ("turn/interrupt" in body) interruptBodies += body
                        call.respondText("""{"success":true,"result":{"turn":{"id":"turn-42"}}}""", ContentType.Application.Json)
                    }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val driver = CodexDriver(client)
                    val listener = RecordingListener()
                    val job = launch {
                        driver.runTurn(ep, TurnRequest("thr-1", "/root", "see my screen"), listener)
                    }
                    delay(120)
                    driver.abortTurn(ep, "thr-1")
                    job.join()

                    assertEquals(listOf("-1", "13"), sinceParams)
                    assertEquals(1, listener.calls.size)
                    assertEquals("Read the screen", listener.calls.single().summary)
                    assertEquals("Screen 9 · Ready", listener.results.single().output)
                    assertFalse(listener.results.single().failed)
                    assertEquals(listOf(1234L), listener.usages)
                    assertEquals("On Ready screen.", listener.finalText)
                    assertTrue(interruptBodies.any { "\"threadId\":\"thr-1\"" in it && "\"turnId\":\"turn-42\"" in it })
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `DshDriver parses nested tool result message, MCP label, and usage`() = runBlocking {
        withTimeout(15_000) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    webSocket("/api/dsh/ws") {
                        send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"method":"session.status","params":{"sessionId":"dsh-1","status":"running"}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"method":"session.event","params":{"sessionId":"dsh-1","event":{"type":"tool/call","data":{"callId":"tc-1","name":"mcp__icode__phone_screen","arguments":{}}}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":3,"data":{"method":"session.event","params":{"sessionId":"dsh-1","event":{"type":"tool/result","data":{"message":{"toolCallId":"tc-1","toolName":"mcp__icode__phone_screen","content":[{"type":"text","text":"Screen 2 · Home"}],"isError":false}}}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":4,"data":{"method":"session.event","params":{"sessionId":"dsh-1","event":{"type":"assistant/message","data":{"usage":{"inputTokens":512,"totalTokens":600},"message":{"content":[{"type":"text","text":"You are Home."}]}}}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":5,"data":{"method":"session.event","params":{"sessionId":"dsh-1","event":{"type":"turn/end","data":{"reason":{"kind":"completed"}}}}}}"""))
                        delay(500)
                    }
                    post("/api/dsh/approvals") { call.respondText("""{"success":true}""", ContentType.Application.Json) }
                    post("/api/dsh/rpc") { call.respondText("""{"success":true,"result":{}}""", ContentType.Application.Json) }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val listener = RecordingListener()
                    DshDriver(client).runTurn(ep, TurnRequest("dsh-1", "/root", "see my screen"), listener)
                    assertEquals("Read the screen", listener.calls.single().summary)
                    assertEquals("Screen 2 · Home", listener.results.single().output)
                    assertFalse(listener.results.single().failed)
                    assertEquals(listOf(512L), listener.usages)
                    assertEquals("You are Home.", listener.finalText)
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `ClaudeDriver surfaces synthetic and local_command messages, resets steps, and emits usage`() = runBlocking {
        withTimeout(15_000) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    webSocket("/api/claude/session") {
                        send(Frame.Text("""{"type":"bridge_state","event":"attached"}"""))
                        incoming.receive()
                        send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"type":"system","subtype":"local_command","content":"<local-command-stdout>/login is unavailable</local-command-stdout>"}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"type":"assistant","message":{"model":"claude-sonnet-4","usage":{"input_tokens":100,"cache_read_input_tokens":50},"content":[{"type":"text","text":"Before tool."},{"type":"tool_use","id":"cu-1","name":"mcp__icode__phone_screen","input":{}}]}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":3,"data":{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"cu-1","content":"Screen OK","is_error":false}]}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":4,"data":{"type":"assistant","message":{"model":"<synthetic>","content":[{"type":"text","text":"Please sign in."}]}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":5,"data":{"type":"result","is_error":false,"usage":{"input_tokens":200,"cache_creation_input_tokens":20}}}"""))
                    }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val listener = RecordingListener()
                    ClaudeDriver(client).runTurn(ep, TurnRequest("11111111-1111-1111-1111-111111111111", "/root", "hi"), listener)
                    assertTrue(listener.textDeltas.any { "/login is unavailable" in it })
                    assertEquals("Read the screen", listener.calls.single().summary)
                    assertEquals("Screen OK", listener.results.single().output)
                    assertEquals("Please sign in.", listener.finalText)
                    assertEquals(listOf(150L, 220L), listener.usages)
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `OpenCodeDriver emits usage from fallback messages and resets text across tool calls`() = runBlocking {
        withTimeout(15_000) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    get("/api/opencode/x/event") {
                        call.respondTextWriter(ContentType.Text.EventStream) {
                            write("event: message\ndata: {\"type\":\"session.text.delta\",\"data\":{\"sessionID\":\"ses_u\",\"ordinal\":0,\"delta\":\"Let me check.\"}}\n\n")
                            write("event: message\ndata: {\"type\":\"session.tool.called\",\"data\":{\"sessionID\":\"ses_u\",\"id\":\"t1\",\"name\":\"phone_screen\",\"input\":{}}}\n\n")
                            write("event: message\ndata: {\"type\":\"session.tool.success\",\"data\":{\"sessionID\":\"ses_u\",\"id\":\"t1\",\"name\":\"phone_screen\",\"content\":[{\"type\":\"text\",\"text\":\"ok\"}]}}\n\n")
                            write("event: message\ndata: {\"type\":\"session.text.delta\",\"data\":{\"sessionID\":\"ses_u\",\"ordinal\":1,\"delta\":\"All clear.\"}}\n\n")
                            write("event: message\ndata: {\"type\":\"session.idle\",\"data\":{\"sessionID\":\"ses_u\"}}\n\n")
                            flush()
                        }
                    }
                    post("/api/opencode/x/session/{id}/prompt") { call.respondText("""{"success":true}""", ContentType.Application.Json) }
                    get("/api/opencode/x/session/{id}/message") {
                        call.respondText("""{"data":[{"tokens":{"input":800,"cache":{"read":200,"write":50}}}]}""", ContentType.Application.Json)
                    }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val listener = RecordingListener()
                    OpenCodeDriver(client).runTurn(ep, TurnRequest("ses_u", "/root", "see my screen"), listener)
                    assertEquals("Read the screen", listener.calls.single().summary)
                    assertEquals("All clear.", listener.finalText)
                    assertEquals(listOf(1050L), listener.usages)
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `AgentMcpBridge syncs newly offered tools onto an already-open MCP session`() = runBlocking {
        withTimeout(15_000) {
            AgentdClient().use { agentdClient ->
                val bridge = AgentMcpBridge(agentdClient, { listOf(FakeTool("list_terminals", "tabs")) })
                try {
                    val (url, token) = bridge.ensureStarted()
                    HttpClient(OkHttp).use { http ->
                        val initRes = http.post(url) {
                            header(HttpHeaders.Authorization, "Bearer $token")
                            header(HttpHeaders.Accept, "application/json, text/event-stream")
                            contentType(ContentType.Application.Json)
                            setBody("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"test","version":"1.0"}}}""")
                        }
                        val sessionId = initRes.headers["mcp-session-id"]!!
                        bridge.withActiveTurn(listOf(FakeTool("list_terminals", "tabs"), FakeTool("phone_screen", "screen")), AssistantStep(), {}) {
                            val res = http.post(url) {
                                header(HttpHeaders.Authorization, "Bearer $token")
                                header(HttpHeaders.Accept, "application/json, text/event-stream")
                                header("mcp-session-id", sessionId)
                                contentType(ContentType.Application.Json)
                                setBody("""{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"phone_screen","arguments":{"arg":"now"}}}""")
                            }.bodyAsText()
                            assertTrue("expected synced phone_screen result, got: $res", "screen:now" in res)
                        }
                    }
                } finally {
                    bridge.stop()
                }
            }
        }
    }

    @Test fun `PhoneOverlay dims glow when an external agent approval is pending`() {
        val state = AssistantState(turn = AssistantTurn(null, "No workspace", "s1", "Working", onPhone = true))
        val active = PhoneOverlay.of(state, VoiceState(), PhoneAccess(service = true, bubble = true), iCodeOnScreen = false, looking = false, agentAsking = false)
        val dimmed = PhoneOverlay.of(state, VoiceState(), PhoneAccess(service = true, bubble = true), iCodeOnScreen = false, looking = false, agentAsking = true)
        assertEquals(PhoneOverlay.Glow.On, active.glow)
        assertEquals(PhoneOverlay.Glow.Dim, dimmed.glow)
        assertTrue(dimmed.asking)
    }
}
