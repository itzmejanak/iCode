package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.StoredProvider
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentRunningCommand
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantAttachmentKind
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantModelSpec
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.CodingAgentKind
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
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AntigravityDriverTest {
    private class RecordingListener : AgentTurnListener {
        val reasonings = mutableListOf<String>()
        val calls = mutableListOf<AssistantCall>()
        val results = mutableListOf<AssistantResult>()
        val approvals = mutableListOf<AgentPendingAction>()
        val usages = mutableListOf<Long>()
        var finalText = ""
        var finalReasoning = ""
        var error: String? = null
        override fun onReasoningDelta(full: String) { reasonings += full }
        override fun onTextDelta(full: String) = Unit
        override fun onStep(summary: String) = Unit
        override fun onToolCall(call: AssistantCall) { calls += call }
        override fun onToolResult(result: AssistantResult) { results += result }
        override fun onApprovalNeeded(action: AgentPendingAction) { approvals += action }
        override fun onUsage(contextTokens: Long) { usages += contextTokens }
        override fun onRunningCommands(commands: List<AgentRunningCommand>) = Unit
        override fun onComplete(finalText: String, reasoning: String) { this.finalText = finalText; this.finalReasoning = reasoning }
        override fun onError(message: String) { error = message }
    }

    @Test fun `listModels groups configOptions with per-model thinking tiers and closes probe session`() = runBlocking {
        withTimeout(10_000) {
            val rpcMethods = mutableListOf<String>()
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    post("/api/agy/rpc") {
                        val body = AgentdJson.parseObject(call.receiveText())
                        val method = body.str("method").orEmpty()
                        rpcMethods += method
                        when (method) {
                            "session/new" -> call.respondText(
                                """{"success":true,"result":{
                                  "sessionId":"probe-1",
                                  "models":{"currentModelId":"gemini-4-neon-high","availableModels":[
                                    {"modelId":"gemini-4-neon-low","name":"Gemini 4 Neon (Low)"},
                                    {"modelId":"gemini-4-neon-medium","name":"Gemini 4 Neon (Medium)"},
                                    {"modelId":"gemini-4-neon-high","name":"Gemini 4 Neon (High)"},
                                    {"modelId":"gemini-4-neon-xhigh","name":"Gemini 4 Neon (XHigh)"},
                                    {"modelId":"gemini-4-carbon-low","name":"Gemini 4 Carbon (Low)"},
                                    {"modelId":"gemini-4-carbon-high","name":"Gemini 4 Carbon (High)"}
                                  ]},
                                  "configOptions":[
                                    {"id":"model","currentValue":"gemini-4-neon","options":[
                                      {"value":"gemini-4-neon","name":"Gemini 4 Neon"},
                                      {"value":"gemini-4-carbon","name":"Gemini 4 Carbon"}
                                    ]},
                                    {"id":"thought_level","options":[
                                      {"value":"low"},{"value":"medium"},{"value":"high"},{"value":"xhigh"}
                                    ]}
                                  ]
                                }}""",
                                ContentType.Application.Json,
                            )
                            else -> call.respondText("""{"success":true,"result":{}}""", ContentType.Application.Json)
                        }
                    }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val models = AntigravityDriver(client).listModels(ep, "/root")
                    assertEquals(2, models.size)
                    assertEquals("gemini-4-neon", models[0].id)
                    assertEquals(listOf("low", "medium", "high", "xhigh"), models[0].variants)
                    assertTrue(models[0].isDefault)
                    assertEquals("gemini-4-carbon", models[1].id)
                    assertEquals(listOf("low", "high"), models[1].variants)
                    assertFalse(models[1].isDefault)
                    assertEquals(listOf("session/new", "session/close"), rpcMethods)
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `runTurn streams reasoning, text, MCP tool call, usage, image attachments, and cancel`() = runBlocking {
        withTimeout(15_000) {
            val rpcBodies = mutableListOf<String>()
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    webSocket("/api/agy/ws") {
                        send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"method":"session/update","params":{"sessionId":"s-1","update":{"sessionUpdate":"agent_thought_chunk","content":{"type":"text","text":"Thinking..."}}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"method":"session/update","params":{"sessionId":"s-1","update":{"sessionUpdate":"tool_call","toolCallId":"tc-1","title":"mcp__icode__phone_screen","_meta":{"antigravity":{"toolName":"mcp__icode__phone_screen"}},"rawInput":{}}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":3,"data":{"method":"session/update","params":{"sessionId":"s-1","update":{"sessionUpdate":"tool_call_update","toolCallId":"tc-1","status":"completed","content":[{"type":"content","content":{"type":"text","text":"Screen 1 · Home"}}]}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":4,"data":{"method":"session/update","params":{"sessionId":"s-1","update":{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"You are on Home."}}}}}"""))
                        delay(500)
                    }
                    post("/api/agy/rpc") {
                        val body = call.receiveText()
                        rpcBodies += body
                        if ("session/prompt" in body) {
                            delay(120)
                            call.respondText("""{"success":true,"result":{"stopReason":"end_turn","_meta":{"antigravity":{"turnUsage":{"inputTokens":950}}}}}""", ContentType.Application.Json)
                        } else {
                            call.respondText("""{"success":true,"result":{}}""", ContentType.Application.Json)
                        }
                    }
                }
            }.start(wait = false)
            val tmpImg = File.createTempFile("agy-img-", ".png").apply { writeBytes(byteArrayOf(1, 2, 3)); deleteOnExit() }
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val driver = AntigravityDriver(client)
                    val listener = RecordingListener()
                    driver.runTurn(
                        ep,
                        TurnRequest(
                            sessionId = "s-1",
                            cwd = "/root",
                            prompt = "see my screen",
                            modelId = "gemini-4-neon",
                            mode = "build",
                            effort = "high",
                            permission = AssistantPermission.AskFirst,
                            attachments = listOf(AssistantAttachment(name = "shot.png", kind = AssistantAttachmentKind.Image, file = tmpImg.absolutePath, mimeType = "image/png")),
                        ),
                        listener,
                    )
                    assertNull(listener.error)
                    assertEquals("Read the screen", listener.calls.single().summary)
                    assertEquals("Screen 1 · Home", listener.results.single().output)
                    assertEquals("You are on Home.", listener.finalText)
                    assertEquals(listOf(950L), listener.usages)
                    assertTrue(rpcBodies.any { "session/set_mode" in it && "default" in it })
                    assertTrue(rpcBodies.any { "session/set_config_option" in it && "gemini-4-neon" in it })
                    assertTrue(rpcBodies.any { "session/set_config_option" in it && "thought_level" in it && "high" in it })
                    assertTrue(rpcBodies.any { "session/prompt" in it && "\"type\":\"image\"" in it && "\"mimeType\":\"image/png\"" in it })

                    driver.abortTurn(ep, "s-1")
                    assertTrue(rpcBodies.any { "session/cancel" in it && "\"notify\":true" in it })
                }
            } finally {
                tmpImg.delete()
                server.stop(100, 500)
            }
        }
    }

    @Test fun `session request_permission always routes to shared broker without inline allow_always`() = runBlocking {
        withTimeout(15_000) {
            val replies = mutableListOf<String>()
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    webSocket("/api/agy/ws") {
                        send(Frame.Text("""{"type":"bridge_line","seq":1,"key":"1:7","data":{"id":7,"method":"session/request_permission","params":{"sessionId":"s-perm","toolCall":{"toolCallId":"t1","title":"Run shell","kind":"execute","rawInput":{"command":"ls"}},"options":[{"optionId":"once","name":"Allow once","kind":"allow_once"},{"optionId":"always","name":"Allow always","kind":"allow_always"}]}}}"""))
                        delay(500)
                    }
                    post("/api/agy/requests/{key}/reply") {
                        replies += call.receiveText()
                        call.respondText("""{"success":true}""", ContentType.Application.Json)
                    }
                    post("/api/agy/rpc") {
                        delay(150)
                        call.respondText("""{"success":true,"result":{}}""", ContentType.Application.Json)
                    }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val driver = AntigravityDriver(client)

                    val askListener = RecordingListener()
                    driver.runTurn(ep, TurnRequest("s-perm", "/root", "ls", mode = "build", permission = AssistantPermission.AskFirst), askListener)
                    assertEquals(1, askListener.approvals.size)
                    assertEquals("1:7", askListener.approvals.single().id)
                    assertTrue(replies.isEmpty())

                    val fullListener = RecordingListener()
                    driver.runTurn(ep, TurnRequest("s-perm", "/root", "ls", mode = "build", permission = AssistantPermission.FullAccess), fullListener)
                    assertEquals(1, fullListener.approvals.size)
                    assertTrue(replies.isEmpty())
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `AgentExecutionPolicy agyMode enforces unified modes`() {
        assertEquals("plan", AgentExecutionPolicy.agyMode("plan", AssistantPermission.FullAccess))
        assertEquals("default", AgentExecutionPolicy.agyMode("build", AssistantPermission.AskFirst))
        assertEquals("default", AgentExecutionPolicy.agyMode("build", AssistantPermission.AutoInWorkspace))
        assertEquals("accept-edits", AgentExecutionPolicy.agyMode("build", AssistantPermission.FullAccess))
    }

    @Test fun `AgentProviderSyncPayloads accepts Google Gemini and rejects non-Google for Antigravity`() {
        val gemini = StoredProvider("p1", AssistantProviderKind.Google, "Google", "https://generativelanguage.googleapis.com", true, listOf(AssistantModelSpec("gemini-2.5-pro")))
        val geminiConn = AssistantConnection(AssistantProviderKind.Google, "https://generativelanguage.googleapis.com", "AIza-key")
        assertNull(AgentProviderSyncPayloads.unsupportedReason(CodingAgentKind.Antigravity, gemini, geminiConn))
        val body = AgentProviderSyncPayloads.bodyFor(CodingAgentKind.Antigravity, gemini, geminiConn, "icode-p1")
        assertNotNull(body)
        assertEquals("AIza-key", body?.str("api_key"))

        val openai = StoredProvider("p2", AssistantProviderKind.OpenAI, "OpenAI", "https://api.openai.com/v1", true, listOf(AssistantModelSpec("gpt-4o")))
        val openaiConn = AssistantConnection(AssistantProviderKind.OpenAI, "https://api.openai.com/v1", "sk-key")
        assertNotNull(AgentProviderSyncPayloads.unsupportedReason(CodingAgentKind.Antigravity, openai, openaiConn))
        assertNull(AgentProviderSyncPayloads.bodyFor(CodingAgentKind.Antigravity, openai, openaiConn, "icode-p2"))
    }

    /** The answer and the updates before it come on two connections, in any order. */
    @Test fun `the last words count although they come after the answer, and nothing is waited for without cause`() = runBlocking {
        for (late in listOf(true, false)) {
            val answered = CompletableDeferred<Unit>()
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    post("/api/agy/rpc") {
                        if ("session/prompt" in call.receiveText()) answered.complete(Unit)
                        call.respondText("""{"success":true,"seq":7,"result":{"stopReason":"end_turn"}}""", ContentType.Application.Json)
                    }
                    webSocket("/api/agy/ws") {
                        send(Frame.Text("""{"type":"bridge_state","event":"attached","state":{"running":true,"next_seq":${if (late) 7 else 8},"pending":[]}}"""))
                        if (late) {
                            answered.await()
                            delay(80)
                            send(Frame.Text("""{"type":"bridge_line","seq":7,"data":{"method":"session/update","params":{"sessionId":"s","update":{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"the last words"}}}}}"""))
                        }
                        delay(3_000)
                    }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                val said = CompletableDeferred<String>()
                val listener = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AgentTurnListener::class.java)) { _, method, given ->
                    if (method.name == "onComplete" || method.name == "onError") said.complete(given[0] as String)
                    null
                } as AgentTurnListener
                val began = System.nanoTime()
                AgentdClient().use { AntigravityDriver(it).runTurn(ep, TurnRequest("s", "/w", "hi"), listener) }
                assertEquals(if (late) "the last words" else "", said.await())
                assertTrue("a turn that had no updates ends at once", late || System.nanoTime() - began < 1_500_000_000L)
            } finally { server.stop(10, 50) }
        }
    }
}
