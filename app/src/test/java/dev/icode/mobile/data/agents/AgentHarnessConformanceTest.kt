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
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ContextUsageSnapshot
import dev.icode.mobile.domain.phone.PearGround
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
        val steps = mutableListOf<String>()
        val calls = mutableListOf<AssistantCall>()
        val results = mutableListOf<AssistantResult>()
        val approvals = mutableListOf<AgentPendingAction>()
        val usages = mutableListOf<Long>()
        val usageSnapshots = mutableListOf<ContextUsageSnapshot>()
        var compactedCount = 0
        var finalText = ""
        var finalReasoning = ""
        var error: String? = null
        override fun onReasoningDelta(full: String) = Unit
        override fun onTextDelta(full: String) { textDeltas += full }
        override fun onStep(summary: String) { steps += summary }
        override fun onToolCall(call: AssistantCall) { calls += call }
        override fun onToolResult(result: AssistantResult) { results += result }
        override fun onApprovalNeeded(action: AgentPendingAction) { approvals += action }
        override fun onUsage(contextTokens: Long) { usages += contextTokens }
        override fun onUsage(usage: ContextUsageSnapshot) { usageSnapshots += usage; usage.contextTokens?.let { usages += it } }
        override fun onCompacted() { compactedCount++ }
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
                            send(Frame.Text("""{"type":"bridge_line","seq":14,"data":{"method":"thread/tokenUsage/updated","params":{"threadId":"thr-1","tokenUsage":{"modelContextWindow":256000,"total":{"totalTokens":9000},"last":{"inputTokens":1234,"outputTokens":66,"totalTokens":1300}}}}}"""))
                            send(Frame.Text("""{"type":"bridge_line","seq":15,"data":{"method":"item/agentMessage/delta","params":{"threadId":"thr-1","delta":"On Ready screen."}}}"""))
                            send(Frame.Text("""{"type":"bridge_line","seq":16,"data":{"method":"thread/compacted","params":{"threadId":"thr-1"}}}"""))
                            send(Frame.Text("""{"type":"bridge_line","seq":17,"data":{"method":"turn/completed","params":{"threadId":"thr-1","turn":{"id":"turn-42","status":"completed"}}}}"""))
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
                    assertEquals(listOf(1300L), listener.usages)
                    assertEquals(256_000L, listener.usageSnapshots.single().contextWindow)
                    assertEquals(9_000L, listener.usageSnapshots.single().sessionTotalTokens)
                    assertEquals(1, listener.compactedCount)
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
                        send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"method":"session.event","params":{"sessionId":"dsh-1","event":{"type":"request/context","data":{"contextWindow":128000}}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":3,"data":{"method":"session.event","params":{"sessionId":"dsh-1","event":{"type":"tool/call","data":{"callId":"tc-1","name":"mcp__icode__phone_screen","arguments":{}}}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":4,"data":{"method":"session.event","params":{"sessionId":"dsh-1","event":{"type":"tool/result","data":{"message":{"toolCallId":"tc-1","toolName":"mcp__icode__phone_screen","content":[{"type":"text","text":"Screen 2 · Home"}],"isError":false}}}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":5,"data":{"method":"session.event","params":{"sessionId":"dsh-1","event":{"type":"assistant/message","data":{"usage":{"inputTokens":512,"cacheReadTokens":100,"outputTokens":88,"totalTokens":700},"message":{"content":[{"type":"text","text":"You are Home."}]}}}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":6,"data":{"method":"session.event","params":{"sessionId":"dsh-1","event":{"type":"contextPressure","data":{"pressureTokens":900,"contextWindow":128000}}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":7,"data":{"method":"session.event","params":{"sessionId":"dsh-1","event":{"type":"turn/end","data":{"reason":{"kind":"completed"}}}}}}"""))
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
                    assertEquals(listOf(700L, 900L), listener.usages)
                    assertEquals(128_000L, listener.usageSnapshots.first().contextWindow)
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
                        send(Frame.Text("""{"type":"bridge_line","seq":5,"data":{"type":"system","subtype":"compact_boundary"}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":6,"data":{"type":"result","is_error":false,"usage":{"input_tokens":200,"cache_creation_input_tokens":20,"output_tokens":30},"modelUsage":{"claude-sonnet-4":{"contextWindow":200000,"maxOutputTokens":64000}}}}"""))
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
                    assertEquals(listOf(150L), listener.usages)
                    assertEquals(250L, listener.usageSnapshots.last().sessionTotalTokens)
                    assertEquals(200_000L, listener.usageSnapshots.last().contextWindow)
                    assertEquals(64_000L, listener.usageSnapshots.last().maxOutput)
                    assertEquals(1, listener.compactedCount)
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

    @Test fun `the glow is off while an external agent waits for its approval`() {
        val state = AssistantState(turn = AssistantTurn(null, "No workspace", "s1", "Working", onPhone = true))
        val active = PhoneOverlay.of(state, VoiceState(), PhoneAccess(service = true, bubble = true), ground = PearGround.Abroad, looking = false, agentAsking = false)
        val waiting = PhoneOverlay.of(state, VoiceState(), PhoneAccess(service = true, bubble = true), ground = PearGround.Abroad, looking = false, agentAsking = true)
        assertEquals(PhoneOverlay.Glow.On, active.glow)
        assertEquals(PhoneOverlay.Glow.Off, waiting.glow)
        assertTrue(waiting.asking)
    }

    private fun replayThroughChat(callsAndResults: (AgentTurnListener) -> Unit): List<dev.icode.mobile.domain.AssistantEntry.Step> {
        var msgs: List<dev.icode.mobile.domain.AssistantMessage> = listOf(dev.icode.mobile.domain.AssistantMessage.User("run"))
        var text = ""; var reasoning = ""
        val listener = object : AgentTurnListener {
            override fun onReasoningDelta(full: String) { reasoning = full }
            override fun onTextDelta(full: String) { text = full }
            override fun onStep(summary: String) = Unit
            override fun onToolCall(call: AssistantCall) {
                msgs = dev.icode.mobile.domain.AssistantStepRules.recordCall(msgs, text, reasoning, call)
                text = ""; reasoning = ""
            }
            override fun onToolResult(result: AssistantResult) {
                msgs = dev.icode.mobile.domain.AssistantStepRules.recordResult(msgs, result)
            }
            override fun onApprovalNeeded(action: AgentPendingAction) = Unit
            override fun onRunningCommands(commands: List<AgentRunningCommand>) = Unit
            override fun onComplete(finalText: String, reasoning: String) = Unit
            override fun onError(message: String) = Unit
        }
        callsAndResults(listener)
        val closed = dev.icode.mobile.domain.AssistantRules.closed(msgs)
        return dev.icode.mobile.domain.AssistantRules.entries(AssistantState(messages = closed))
            .filterIsInstance<dev.icode.mobile.domain.AssistantEntry.Step>()
    }

    @Test fun `OpenCode ignores cumulative session_updated tokens, reconciles open tools, and returns clean fetchToolDetail`() = runBlocking {
        withTimeout(15_000) {
            val messagePayload = """{"data":[{"type":"assistant","tokens":{"input":5000,"cache":{"read":15000,"write":0}},"content":[{"type":"tool","id":"t1","name":"read","state":{"status":"completed","content":[{"type":"text","text":"file-one"}]}},{"type":"tool","id":"t2","name":"shell","state":{"status":"completed","content":[{"type":"text","text":"shell-ok"}]}}]}]}"""
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    get("/api/opencode/x/event") {
                        call.respondTextWriter(ContentType.Text.EventStream) {
                            write("event: message\ndata: {\"type\":\"session.updated\",\"data\":{\"sessionID\":\"ses_p\",\"tokens\":{\"input\":409840}}}\n\n")
                            write("event: message\ndata: {\"type\":\"session.usage.recorded\",\"data\":{\"sessionID\":\"ses_p\",\"tokens\":{\"input\":999999}}}\n\n")
                            write("event: message\ndata: {\"type\":\"session.usage.updated\",\"data\":{\"sessionID\":\"ses_p\",\"tokens\":{\"input\":45000,\"output\":5000}}}\n\n")
                            write("event: message\ndata: {\"type\":\"session.tool.called\",\"data\":{\"sessionID\":\"ses_p\",\"id\":\"t1\",\"name\":\"read\",\"input\":{\"path\":\"a.kt\"}}}\n\n")
                            write("event: message\ndata: {\"type\":\"session.tool.called\",\"data\":{\"sessionID\":\"ses_p\",\"id\":\"t2\",\"name\":\"shell\",\"input\":{\"command\":\"ls\"}}}\n\n")
                            write("event: message\ndata: {\"type\":\"session.tool.success\",\"data\":{\"sessionID\":\"ses_p\",\"id\":\"t1\",\"name\":\"read\",\"content\":[{\"type\":\"text\",\"text\":\"file-one\"}]}}\n\n")
                            write("event: message\ndata: {\"type\":\"session.idle\",\"data\":{\"sessionID\":\"ses_p\"}}\n\n")
                            flush()
                        }
                    }
                    post("/api/opencode/x/session/{id}/prompt") { call.respondText("""{"success":true}""", ContentType.Application.Json) }
                    get("/api/opencode/x/session/{id}/message") { call.respondText(messagePayload, ContentType.Application.Json) }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val driver = OpenCodeDriver(client)
                    val usages = mutableListOf<Long>()
                    val totals = mutableListOf<Long>()
                    val steps = replayThroughChat { base ->
                        val wrapped = object : AgentTurnListener by base {
                            override fun onUsage(contextTokens: Long) { usages += contextTokens }
                            override fun onUsage(usage: ContextUsageSnapshot) {
                                usage.contextTokens?.let { usages += it }
                                usage.sessionTotalTokens?.let { totals += it }
                            }
                        }
                        runBlocking { driver.runTurn(ep, TurnRequest("ses_p", "/root", "go"), wrapped) }
                    }
                    assertEquals(listOf(20_000L), usages)
                    assertEquals(listOf(50_000L), totals)
                    assertEquals(listOf(dev.icode.mobile.domain.AssistantStepStatus.Done, dev.icode.mobile.domain.AssistantStepStatus.Done), steps.map { it.status })
                    assertEquals(listOf("file-one", "shell-ok"), steps.map { it.output })
                    assertEquals("shell-ok", driver.fetchToolDetail(ep, "ses_p", "t2"))
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `ClaudeDriver handles batched parallel tools and returns clean tool detail without raw JSON`() = runBlocking {
        withTimeout(15_000) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    webSocket("/api/claude/session") {
                        send(Frame.Text("""{"type":"bridge_state","event":"attached"}"""))
                        incoming.receive()
                        send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"type":"assistant","message":{"content":[{"type":"tool_use","id":"c1","name":"Read","input":{"file_path":"/root/a.kt"}},{"type":"tool_use","id":"c2","name":"Bash","input":{"command":"pwd"}}]}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"c2","content":"/root","is_error":false},{"type":"tool_result","tool_use_id":"c1","content":"code-a","is_error":false}]}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":3,"data":{"type":"result","is_error":false}}"""))
                    }
                    get("/api/claude/sessions/{id}/tool-result") {
                        call.respondText("""{"entry":{"message":{"content":[{"type":"tool_result","tool_use_id":"c1","content":"full-code-a"}]}}}""", ContentType.Application.Json)
                    }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val driver = ClaudeDriver(client)
                    val steps = replayThroughChat { listener ->
                        runBlocking { driver.runTurn(ep, TurnRequest("22222222-2222-2222-2222-222222222222", "/root", "go"), listener) }
                    }
                    assertEquals(listOf("code-a", "/root"), steps.map { it.output })
                    assertEquals(listOf(dev.icode.mobile.domain.AssistantStepStatus.Done, dev.icode.mobile.domain.AssistantStepStatus.Done), steps.map { it.status })
                    assertEquals("full-code-a", driver.fetchToolDetail(ep, "22222222-2222-2222-2222-222222222222", "c1"))
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `CodexDriver skips contextCompaction phantoms, parses array commands, and flags declined or nonzero exits`() = runBlocking {
        withTimeout(15_000) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    webSocket("/api/codex/ws") {
                        send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"method":"item/started","params":{"threadId":"t-c","item":{"id":"cmp","type":"contextCompaction"}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"method":"item/started","params":{"threadId":"t-c","item":{"id":"cmd1","type":"commandExecution","command":["bash","-lc","echo ok"]}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":3,"data":{"method":"item/started","params":{"threadId":"t-c","item":{"id":"cmd2","type":"commandExecution","command":"rm x"}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":4,"data":{"method":"item/completed","params":{"threadId":"t-c","item":{"id":"cmd1","type":"commandExecution","status":"completed","exitCode":1,"aggregatedOutput":"boom"}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":5,"data":{"method":"item/completed","params":{"threadId":"t-c","item":{"id":"cmd2","type":"commandExecution","status":"declined","aggregatedOutput":"declined"}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":6,"data":{"method":"turn/completed","params":{"threadId":"t-c","turn":{"id":"trn","status":"completed"}}}}"""))
                    }
                    post("/api/codex/rpc") { call.respondText("""{"success":true,"result":{"turn":{"id":"trn"}}}""", ContentType.Application.Json) }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val steps = replayThroughChat { listener ->
                        runBlocking { CodexDriver(client).runTurn(ep, TurnRequest("t-c", "/root", "go"), listener) }
                    }
                    assertEquals(2, steps.size)
                    assertEquals("bash -lc echo ok", steps[0].call.command)
                    assertEquals(listOf(dev.icode.mobile.domain.AssistantStepStatus.Failed, dev.icode.mobile.domain.AssistantStepStatus.Failed), steps.map { it.status })
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `DshDriver and AntigravityDriver handle parallel tools, cancelled status, and late tool_call_update drain`() = runBlocking {
        withTimeout(15_000) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    webSocket("/api/dsh/ws") {
                        send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"method":"session.status","params":{"sessionId":"d-p","status":"running"}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"method":"session.event","params":{"sessionId":"d-p","event":{"type":"tool/call","data":{"id":"k1","name":"read","arguments":"{}"}}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":3,"data":{"method":"session.event","params":{"sessionId":"d-p","event":{"type":"tool/result","data":{"id":"k1","status":"failed","output":"nope"}}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":4,"data":{"method":"session.event","params":{"sessionId":"d-p","event":{"type":"turn/end","data":{"reason":{"kind":"completed"}}}}}}"""))
                        delay(200)
                    }
                    post("/api/dsh/approvals") { call.respondText("""{"success":true}""", ContentType.Application.Json) }
                    post("/api/dsh/rpc") { call.respondText("""{"success":true,"result":{}}""", ContentType.Application.Json) }
                    webSocket("/api/agy/ws") {
                        send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"method":"session/update","params":{"sessionId":"a-p","update":{"sessionUpdate":"tool_call","toolCallId":"u1","title":"edit_file"}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"method":"session/update","params":{"sessionId":"a-p","update":{"sessionUpdate":"tool_call","toolCallId":"u2","title":"read_file","status":"cancelled"}}}}"""))
                        delay(150)
                        send(Frame.Text("""{"type":"bridge_line","seq":3,"data":{"method":"session/update","params":{"sessionId":"a-p","update":{"sessionUpdate":"tool_call_update","toolCallId":"u1","rawInput":{"old_string":"a","new_string":"a\nb"},"status":"completed","content":[{"content":{"text":"done-u1"}}]}}}}"""))
                        delay(300)
                    }
                    post("/api/agy/rpc") { call.respondText("""{"success":true,"result":{}}""", ContentType.Application.Json) }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val dshSteps = replayThroughChat { listener ->
                        runBlocking { DshDriver(client).runTurn(ep, TurnRequest("d-p", "/root", "go"), listener) }
                    }
                    assertEquals(dev.icode.mobile.domain.AssistantStepStatus.Failed, dshSteps.single().status)
                    assertEquals("nope", dshSteps.single().output)

                    val agySteps = replayThroughChat { listener ->
                        runBlocking { AntigravityDriver(client).runTurn(ep, TurnRequest("a-p", "/root", "go"), listener) }
                    }
                    assertEquals(2, agySteps.size)
                    assertEquals(dev.icode.mobile.domain.LineChanges(1, 0), agySteps[0].changes)
                    assertEquals("done-u1", agySteps[0].output)
                    assertEquals(dev.icode.mobile.domain.AssistantStepStatus.Done, agySteps[0].status)
                    assertEquals(dev.icode.mobile.domain.AssistantStepStatus.Stopped, agySteps[1].status)
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `OpenCodeWire separates step_ended, usage_updated, usage_recorded, and compaction_completed`() {
        val listener = RecordingListener()
        val state = OpenCodeTurnState("ses_w", "/root", listener)
        state.apply("session.usage.recorded", AgentdJson.parseObject("""{"tokens":{"input":99999}}"""))
        state.apply("session.usage.updated", AgentdJson.parseObject("""{"tokens":{"input":80000,"output":20000}}"""))
        assertTrue(listener.usages.isEmpty())
        assertEquals(100_000L, listener.usageSnapshots.single().sessionTotalTokens)
        assertFalse(state.sawUsage)

        state.apply("session.step.ended", AgentdJson.parseObject("""{"tokens":{"input":3000,"cache":{"read":7000},"output":500,"reasoning":100}}"""))
        assertTrue(state.sawUsage)
        assertEquals(listOf(10_600L), listener.usages)

        state.apply("session.compaction.completed", AgentdJson.parseObject("""{}"""))
        assertEquals(1, listener.compactedCount)
    }

    @Test fun `AgentEventParser ignores ls stdout and parses real diffs`() {
        val lsOutput = "total 12\n-rw------- 1 root root 123 Jan 1 00:00 a\n-rw------- 1 root root 456 Jan 1 00:00 b\n"
        assertNull(AgentEventParser.extractLineChanges(null, lsOutput))
        val diff = "--- a/Foo.kt\n+++ b/Foo.kt\n@@ -1,2 +1,2 @@\n-old\n+new\n+added\n"
        assertEquals(dev.icode.mobile.domain.LineChanges(2, 1), AgentEventParser.extractLineChanges(null, diff))
    }

    @Test fun `AntigravityDriver parses contextWindow and usage_update size`() {
        val models = AntigravityDriver.parseModels(
            AgentdJson.parseObject("""{"configOptions":[{"id":"model","currentValue":"g1","options":[{"value":"g1","name":"Gemini","contextWindow":1000000}]}]}"""),
        )
        assertEquals(1_000_000L, models.single().contextWindow)
        val fallback = AntigravityDriver.parseModels(
            AgentdJson.parseObject("""{"models":{"currentModelId":"g2","availableModels":[{"modelId":"g2","name":"Gemini 2","maxInputTokens":256000}]}}"""),
        )
        assertEquals(256_000L, fallback.single().contextWindow)
    }

    @Test fun `OpenCodeTurnState surfaces larpcode egress rotation and session retry steps without failing`() {
        val listener = RecordingListener()
        val egressUpdates = mutableListOf<String>()
        val state = OpenCodeTurnState("ses_r", "/root", listener, kind = CodingAgentKind.LarpCode, onEgressUpdated = { egressUpdates += it.phase })
        assertFalse(state.apply("larpcode.egress.updated", AgentdJson.parseObject("""{"state":{"mode":"warp","phase":"rotating","step":"Rotating WARP"}}""")))
        assertTrue(state.sawEgressRotating)
        assertFalse(state.apply("session.retry.scheduled", AgentdJson.parseObject("""{"attempt":2,"error":{"type":"provider.free-limit"}}""")))
        assertFalse(state.apply("larpcode.egress.updated", AgentdJson.parseObject("""{"state":{"mode":"warp","phase":"ready","exitIp":"2a09::9"}}""")))
        assertEquals(listOf("rotating", "ready"), egressUpdates)
        assertTrue(listener.steps.any { "Rotating" in it })
        assertTrue(listener.steps.any { "Rotating IP · retrying (attempt 2)" in it })
        assertTrue(listener.steps.any { "WARP IP rotated · retrying" in it })
        assertNull(state.failedMessage)
    }

    @Test fun `LarpCode autoReset waits on single SSE without forced rotate or duplicate prompt`() = runBlocking {
        withTimeout(15_000) {
            var prompts = 0
            var rotateCalls = 0
            val promptSignals = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.UNLIMITED)
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    get("/api/larpcode/larpcode/settings") {
                        call.respondText("""{"ok":true,"settings":{"egress":"warp","autoReset":true,"autoRotate":true,"resumeAfterRotation":true},"egressState":{"mode":"warp","phase":"ready","exitIp":"2a09::1"}}""", ContentType.Application.Json)
                    }
                    get("/api/larpcode/larpcode/egress") {
                        call.respondText("""{"ok":true,"state":{"mode":"warp","phase":"ready","exitIp":"2a09::1"}}""", ContentType.Application.Json)
                    }
                    post("/api/larpcode/larpcode/egress/rotate") {
                        rotateCalls++
                        call.respondText("""{"ok":false,"error":"must not force rotate"}""", ContentType.Application.Json)
                    }
                    get("/api/larpcode/x/event") {
                        call.respondTextWriter(ContentType.Text.EventStream) {
                            write(": connected\n\n"); flush()
                            promptSignals.receive()
                            write("event: message\ndata: {\"type\":\"session.execution.failed\",\"data\":{\"sessionID\":\"ses_ar\",\"error\":{\"type\":\"provider.free-limit\",\"message\":\"opencode.ai's shared free pool is refusing requests.\"}}}\n\n"); flush()
                            delay(20L)
                            write("event: message\ndata: {\"type\":\"session.idle\",\"data\":{\"sessionID\":\"ses_ar\"}}\n\n"); flush()
                            write("event: message\ndata: {\"type\":\"larpcode.egress.updated\",\"data\":{\"state\":{\"mode\":\"warp\",\"phase\":\"rotating\",\"step\":\"Rotating WARP\"}}}\n\n"); flush()
                            delay(20L)
                            write("event: message\ndata: {\"type\":\"larpcode.egress.updated\",\"data\":{\"state\":{\"mode\":\"warp\",\"phase\":\"ready\",\"exitIp\":\"2a09::2\"}}}\n\n"); flush()
                            write("event: message\ndata: {\"type\":\"session.execution.started\",\"data\":{\"sessionID\":\"ses_ar\"}}\n\n"); flush()
                            write("event: message\ndata: {\"type\":\"session.text.delta\",\"data\":{\"sessionID\":\"ses_ar\",\"ordinal\":0,\"delta\":\"Done after server auto-reset\"}}\n\n"); flush()
                            write("event: message\ndata: {\"type\":\"session.execution.succeeded\",\"data\":{\"sessionID\":\"ses_ar\"}}\n\n"); flush()
                        }
                    }
                    post("/api/larpcode/x/session/{id}/prompt") { prompts++; promptSignals.trySend(Unit); call.respondText("""{"success":true}""", ContentType.Application.Json) }
                    get("/api/larpcode/x/session/{id}/message") { call.respondText("""{"data":[]}""", ContentType.Application.Json) }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val listener = RecordingListener()
                    OpenCodeDriver(
                        client, CodingAgentKind.LarpCode,
                        autoRetryPollMs = 15L, autoRetrySettleMs = 0L, autoResumeSettleMs = 500L, autoRetryFailedGraceMs = 80L, autoRetryRotationTimeoutMs = 1_000L,
                    ).runTurn(ep, TurnRequest("ses_ar", "/root", "hi"), listener)
                    assertNull(listener.error)
                    assertEquals("Done after server auto-reset", listener.finalText)
                    assertEquals(1, prompts)
                    assertEquals(0, rotateCalls)
                    assertTrue(listener.steps.any { "resumed" in it.lowercase() || "resuming" in it.lowercase() })
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `LarpCode autoReset surfaces failed WARP rotation and bounds repeated free-limit waves`() = runBlocking {
        withTimeout(15_000) {
            var prompts = 0
            var rotateCalls = 0
            var mode = "warp"
            var egressPhase = "ready"
            var failWaves = 1
            val promptSignals = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.UNLIMITED)
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    get("/api/larpcode/larpcode/settings") {
                        call.respondText("""{"ok":true,"settings":{"egress":"$mode","autoReset":true,"autoRotate":true,"resumeAfterRotation":true},"egressState":{"mode":"$mode","phase":"$egressPhase","error":"${if (egressPhase == "failed") "trace probe timed out" else ""}"}}""", ContentType.Application.Json)
                    }
                    get("/api/larpcode/larpcode/egress") {
                        call.respondText("""{"ok":true,"state":{"mode":"$mode","phase":"$egressPhase","error":"${if (egressPhase == "failed") "trace probe timed out" else ""}"}}""", ContentType.Application.Json)
                    }
                    post("/api/larpcode/larpcode/egress/rotate") { rotateCalls++; call.respondText("""{"ok":false}""", ContentType.Application.Json) }
                    get("/api/larpcode/x/event") {
                        call.respondTextWriter(ContentType.Text.EventStream) {
                            write(": connected\n\n"); flush()
                            promptSignals.receive()
                            if (egressPhase == "failed") {
                                write("event: message\ndata: {\"type\":\"session.execution.failed\",\"data\":{\"sessionID\":\"ses_f\",\"error\":{\"type\":\"provider.free-limit\",\"message\":\"Free usage limit reached\"}}}\n\n"); flush()
                                delay(400L)
                            } else {
                                repeat(failWaves) { i ->
                                    if (i > 0) {
                                        write("event: message\ndata: {\"type\":\"session.execution.started\",\"data\":{\"sessionID\":\"ses_f\"}}\n\n"); flush()
                                    }
                                    write("event: message\ndata: {\"type\":\"session.execution.failed\",\"data\":{\"sessionID\":\"ses_f\",\"error\":{\"type\":\"provider.free-limit\",\"message\":\"Free usage limit reached\"}}}\n\n"); flush()
                                    delay(15L)
                                }
                            }
                        }
                    }
                    post("/api/larpcode/x/session/{id}/prompt") { prompts++; promptSignals.trySend(Unit); call.respondText("""{"success":true}""", ContentType.Application.Json) }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val driver = OpenCodeDriver(
                        client, CodingAgentKind.LarpCode,
                        autoRetryPollMs = 15L, autoRetrySettleMs = 0L, autoResumeSettleMs = 120L, autoRetryFailedGraceMs = 40L, autoRetryRotationTimeoutMs = 300L,
                    )
                    // 1. Failed WARP egress surfaces both free-limit and WARP failure detail via FailNow/watchdog.
                    egressPhase = "ready"; mode = "warp"; failWaves = 1
                    val failListener = RecordingListener()
                    // Flip to failed right after initial failure arrives via live egress state path.
                    val failingServerEgress = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                        routing {
                            get("/api/larpcode/larpcode/settings") { call.respondText("""{"ok":true,"settings":{"egress":"warp","autoReset":true,"autoRotate":true,"resumeAfterRotation":true},"egressState":{"mode":"warp","phase":"rotating"}}""", ContentType.Application.Json) }
                            get("/api/larpcode/larpcode/egress") { call.respondText("""{"ok":true,"state":{"mode":"warp","phase":"failed","error":"trace probe timed out"}}""", ContentType.Application.Json) }
                            get("/api/larpcode/x/event") {
                                call.respondTextWriter(ContentType.Text.EventStream) {
                                    write(": connected\n\n"); flush()
                                    delay(30L)
                                    write("event: message\ndata: {\"type\":\"session.execution.failed\",\"data\":{\"sessionID\":\"ses_wf\",\"error\":{\"type\":\"provider.free-limit\",\"message\":\"Free usage limit reached\"}}}\n\n"); flush()
                                    delay(500L)
                                }
                            }
                            post("/api/larpcode/x/session/{id}/prompt") { prompts++; call.respondText("""{"success":true}""", ContentType.Application.Json) }
                        }
                    }.start(wait = false)
                    try {
                        val wfEp = AgentdEndpoint(failingServerEgress.engine.resolvedConnectors().first().port, "tok")
                        driver.runTurn(wfEp, TurnRequest("ses_wf", "/root", "hi"), failListener)
                        assertTrue(failListener.error?.contains("Free usage limit") == true)
                        assertTrue(failListener.error?.contains("MASQUE timed out") == true)
                    } finally {
                        failingServerEgress.stop(100, 500)
                    }

                    // 2. Repeated free-limit waves cap at MAX_RECOVERY_WAVES on WARP.
                    prompts = 0; egressPhase = "ready"; mode = "warp"; failWaves = LarpCodeAutoRetry.MAX_RECOVERY_WAVES + 1
                    val warpBound = RecordingListener()
                    driver.runTurn(ep, TurnRequest("ses_f", "/root", "hi"), warpBound)
                    assertEquals(1, prompts)
                    assertTrue(warpBound.error?.contains("Free usage limit") == true)

                    // 3. Repeated free-limit waves cap at MAX_DIRECT_AUTO_RESET_WAVES (1) on Direct.
                    prompts = 0; egressPhase = "off"; mode = "direct"; failWaves = LarpCodeAutoRetry.MAX_DIRECT_AUTO_RESET_WAVES + 1
                    val directBound = RecordingListener()
                    driver.runTurn(ep, TurnRequest("ses_f", "/root", "hi"), directBound)
                    assertEquals(1, prompts)
                    assertTrue(directBound.error?.contains("Free usage limit") == true)
                    assertEquals(0, rotateCalls)
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `LarpCode legacy autoReset=false waits only for in-flight rotation and fails non-limit or idle errors immediately`() = runBlocking {
        withTimeout(15_000) {
            var prompts = 0
            var rotateCalls = 0
            var egressPolls = 0
            var scenario = "legacy_rotating"
            val promptSignals = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.UNLIMITED)
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    get("/api/larpcode/larpcode/settings") {
                        val body = when (scenario) {
                            "legacy_rotating" -> """{"ok":true,"settings":{"egress":"warp","autoReset":false,"autoRotate":true,"resumeAfterRotation":true},"egressState":{"mode":"warp","phase":"rotating","step":"Rotating WARP"}}"""
                            "legacy_idle_same_ip" -> """{"ok":true,"settings":{"egress":"warp","autoReset":false,"autoRotate":true,"resumeAfterRotation":true},"egressState":{"mode":"warp","phase":"ready","exitIp":"2a09::1"}}"""
                            "legacy_direct" -> """{"ok":true,"settings":{"egress":"direct","autoReset":false,"autoRotate":true,"resumeAfterRotation":true},"egressState":{"mode":"direct","phase":"off"}}"""
                            "legacy_no_resume" -> """{"ok":true,"settings":{"egress":"warp","autoReset":false,"autoRotate":true,"resumeAfterRotation":false},"egressState":{"mode":"warp","phase":"rotating"}}"""
                            else -> """{"ok":true,"settings":{"egress":"warp","autoReset":true,"autoRotate":true,"resumeAfterRotation":true},"egressState":{"mode":"warp","phase":"ready","exitIp":"2a09::1"}}"""
                        }
                        call.respondText(body, ContentType.Application.Json)
                    }
                    get("/api/larpcode/larpcode/egress") {
                        egressPolls++
                        val body = if (scenario == "legacy_rotating" && egressPolls >= 2) {
                            """{"ok":true,"state":{"mode":"warp","phase":"ready","exitIp":"2a09::2"}}"""
                        } else if (scenario == "legacy_rotating") {
                            """{"ok":true,"state":{"mode":"warp","phase":"rotating","step":"Rotating WARP"}}"""
                        } else {
                            """{"ok":true,"state":{"mode":"warp","phase":"ready","exitIp":"2a09::1"}}"""
                        }
                        call.respondText(body, ContentType.Application.Json)
                    }
                    post("/api/larpcode/larpcode/egress/rotate") { rotateCalls++; call.respondText("""{"ok":false}""", ContentType.Application.Json) }
                    get("/api/larpcode/x/event") {
                        val cur = scenario
                        call.respondTextWriter(ContentType.Text.EventStream) {
                            write(": connected\n\n"); flush()
                            promptSignals.receive()
                            val n = prompts
                            when {
                                cur == "legacy_rotating" && n >= 2 -> {
                                    write("event: message\ndata: {\"type\":\"session.text.delta\",\"data\":{\"sessionID\":\"ses_lg\",\"ordinal\":0,\"delta\":\"Done after legacy wait\"}}\n\n")
                                    write("event: message\ndata: {\"type\":\"session.idle\",\"data\":{\"sessionID\":\"ses_lg\"}}\n\n")
                                }
                                cur == "budget_limit" ->
                                    write("event: message\ndata: {\"type\":\"session.execution.failed\",\"data\":{\"sessionID\":\"ses_lg\",\"error\":{\"type\":\"provider.budget-limit\",\"message\":\"Account budget exceeded\"}}}\n\n")
                                else ->
                                    write("event: message\ndata: {\"type\":\"session.execution.failed\",\"data\":{\"sessionID\":\"ses_lg\",\"error\":{\"type\":\"provider.free-limit\",\"message\":\"Free usage limit reached\"}}}\n\n")
                            }
                            flush()
                        }
                    }
                    post("/api/larpcode/x/session/{id}/prompt") { prompts++; promptSignals.trySend(Unit); call.respondText("""{"success":true}""", ContentType.Application.Json) }
                    get("/api/larpcode/x/session/{id}/message") { call.respondText("""{"data":[]}""", ContentType.Application.Json) }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val driver = OpenCodeDriver(client, CodingAgentKind.LarpCode, autoRetryPollMs = 15L, autoRetrySettleMs = 0L)
                    // Legacy in-flight rotation waits passively and sends one resume prompt without calling /rotate.
                    val legacyOk = RecordingListener()
                    driver.runTurn(ep, TurnRequest("ses_lg", "/root", "hi"), legacyOk)
                    assertNull(legacyOk.error)
                    assertEquals("Done after legacy wait", legacyOk.finalText)
                    assertEquals(2, prompts)
                    assertEquals(0, rotateCalls)

                    // Legacy same-IP ready (no rotation in flight), direct, disabled resume, and non-free-limit all fail immediately.
                    listOf("legacy_idle_same_ip" to "Free usage limit", "legacy_direct" to "Free usage limit", "legacy_no_resume" to "Free usage limit", "budget_limit" to "budget").forEach { (sc, expected) ->
                        scenario = sc; prompts = 0
                        val l = RecordingListener()
                        driver.runTurn(ep, TurnRequest("ses_lg", "/root", "hi"), l)
                        assertEquals("scenario=$sc", 1, prompts)
                        assertTrue("scenario=$sc err=${l.error}", l.error?.contains(expected, ignoreCase = true) == true)
                        assertEquals(0, rotateCalls)
                    }
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }
}
