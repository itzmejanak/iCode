package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantResult
import io.ktor.http.ContentType
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DshDriverTest {
    @Test fun `listModels prefixes provider id and parses contextWindow, images, and efforts`() = runBlocking {
        withTimeout(10_000) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    get("/api/dsh/models") {
                        call.respondText(
                            """{"success":true,"models":[{"provider":"icode-apmix","providerName":"APMIX","id":"hy4.1-flash-free","name":"HY 4.1 Flash","input":["text","image"],"contextWindow":1048576,"efforts":["low","high"]}]}""",
                            ContentType.Application.Json,
                        )
                    }
                }
            }.start(wait = false)
            try {
                val port = server.engine.resolvedConnectors().first().port
                AgentdClient().use { client ->
                    val models = DshDriver(client).listModels(AgentdEndpoint(port, "tok"), "/root")
                    val m = models.single()
                    assertEquals("icode-apmix/hy4.1-flash-free", m.id)
                    assertEquals("HY 4.1 Flash", m.name)
                    assertEquals("APMIX", m.provider)
                    assertEquals(1_048_576L, m.contextWindow)
                    assertTrue(m.images)
                    assertTrue(m.reasoning)
                    assertEquals(listOf("low", "high"), m.variants)
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `runTurn resolves legacy model id, streams bridge_live, parses tool events, and handles errors`() = runBlocking {
        withTimeout(15_000) {
            val modelBody = CompletableDeferred<String>()
            val wsConnected = CompletableDeferred<Unit>()
            val queryReceived = CompletableDeferred<Unit>()
            var failTurn = false
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    get("/api/dsh/models") {
                        call.respondText(
                            """{"success":true,"models":[{"provider":"icode-apmix","providerName":"APMIX","id":"hy4.1-flash-free","name":"hy4.1-flash-free"}]}""",
                            ContentType.Application.Json,
                        )
                    }
                    post("/api/dsh/model") {
                        modelBody.complete(call.receiveText())
                        call.respondText("""{"success":true}""", ContentType.Application.Json)
                    }
                    webSocket("/api/dsh/ws") {
                        wsConnected.complete(Unit)
                        queryReceived.await()
                        send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"turn/end","data":{"reason":{"kind":"completed"}}}}}}"""))
                        for (frame in incoming) {
                            // keep open until client cancels
                        }
                    }
                    post("/api/dsh/rpc") {
                        call.receiveText()
                        wsConnected.await()
                        queryReceived.complete(Unit)
                        call.respondText("""{"success":true,"result":{}}""", ContentType.Application.Json)
                    }
                }
            }.start(wait = false)
            // Separate server emitting live events for success + error flows.
            val eventsServer = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    get("/api/dsh/models") {
                        call.respondText(
                            """{"success":true,"models":[{"provider":"icode-apmix","providerName":"APMIX","id":"hy4.1-flash-free","name":"hy4.1-flash-free"}]}""",
                            ContentType.Application.Json,
                        )
                    }
                    post("/api/dsh/model") { call.respondText("""{"success":true}""", ContentType.Application.Json) }
                    val queryReady = CompletableDeferred<Unit>()
                    webSocket("/api/dsh/ws") {
                        val frames = if (!failTurn) {
                            listOf(
                                """{"type":"bridge_live","data":{"method":"antigem/stream","params":{"items":[{"sessionId":"s1","type":"reasoning","text":"think "},{"sessionId":"s1","type":"text","text":"hel"}]}}}""",
                                """{"type":"bridge_line","seq":1,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"tool/call","data":{"callId":"c1","name":"read","arguments":"{\"path\":\"/workspace/app/Main.kt\"}"}}}}}""",
                                """{"type":"bridge_line","seq":2,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"tool/result","data":{"callId":"c1","name":"read","text":"package app"}}}}}""",
                                """{"type":"bridge_line","seq":3,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"assistant/message","data":{"message":{"content":[{"type":"reasoning","text":"thought"},{"type":"text","text":"hello"}]}}}}}}""",
                                """{"type":"bridge_line","seq":4,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"turn/end","data":{"reason":{"kind":"completed"}}}}}}""",
                            )
                        } else {
                            listOf(
                                """{"type":"bridge_line","seq":5,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"turn/end","data":{"reason":{"kind":"error","error":{"message":"rate limited"}}}}}}}""",
                            )
                        }
                        if (!failTurn) queryReady.await()
                        frames.forEach { send(Frame.Text(it)) }
                        for (frame in incoming) { }
                    }
                    post("/api/dsh/rpc") {
                        call.receiveText()
                        if (!queryReady.isCompleted) queryReady.complete(Unit)
                        call.respondText("""{"success":true,"result":{}}""", ContentType.Application.Json)
                    }
                }
            }.start(wait = false)
            try {
                val p1 = server.engine.resolvedConnectors().first().port
                val p2 = eventsServer.engine.resolvedConnectors().first().port
                AgentdClient().use { client ->
                    val driver = DshDriver(client)
                    val noop = object : AgentTurnListener {
                        override fun onReasoningDelta(full: String) = Unit
                        override fun onTextDelta(full: String) = Unit
                        override fun onStep(summary: String) = Unit
                        override fun onToolCall(call: AssistantCall) = Unit
                        override fun onToolResult(result: AssistantResult) = Unit
                        override fun onApprovalNeeded(action: dev.icode.mobile.domain.AgentPendingAction) = Unit
                        override fun onRunningCommands(commands: List<dev.icode.mobile.domain.AgentRunningCommand>) = Unit
                        override fun onComplete(finalText: String, reasoning: String) = Unit
                        override fun onError(message: String) = Unit
                    }
                    driver.runTurn(AgentdEndpoint(p1, "tok"), TurnRequest("s1", "/workspace", "hi", modelId = "hy4.1-flash-free"), noop)
                    val chosen = AgentdJson.parseObject(modelBody.await())
                    assertEquals("icode-apmix", chosen.str("provider"))
                    assertEquals("hy4.1-flash-free", chosen.str("model"))

                    var finalTextOut = ""
                    var finalReasoningOut = ""
                    val calls = mutableListOf<AssistantCall>()
                    val results = mutableListOf<AssistantResult>()
                    val okListener = object : AgentTurnListener {
                        override fun onReasoningDelta(full: String) = Unit
                        override fun onTextDelta(full: String) = Unit
                        override fun onStep(summary: String) = Unit
                        override fun onToolCall(call: AssistantCall) { calls += call }
                        override fun onToolResult(result: AssistantResult) { results += result }
                        override fun onApprovalNeeded(action: dev.icode.mobile.domain.AgentPendingAction) = Unit
                        override fun onRunningCommands(commands: List<dev.icode.mobile.domain.AgentRunningCommand>) = Unit
                        override fun onComplete(finalText: String, reasoning: String) { finalTextOut = finalText; finalReasoningOut = reasoning }
                        override fun onError(message: String) = Unit
                    }
                    driver.runTurn(AgentdEndpoint(p2, "tok"), TurnRequest("s1", "/workspace", "hi", modelId = "icode-apmix/hy4.1-flash-free"), okListener)
                    assertEquals("hello", finalTextOut)
                    assertEquals("thought", finalReasoningOut)
                    assertEquals("app/Main.kt", calls.single().file)
                    assertEquals("package app", results.single().output)

                    failTurn = true
                    var gotError: String? = null
                    val errListener = object : AgentTurnListener {
                        override fun onReasoningDelta(full: String) = Unit
                        override fun onTextDelta(full: String) = Unit
                        override fun onStep(summary: String) = Unit
                        override fun onToolCall(call: AssistantCall) = Unit
                        override fun onToolResult(result: AssistantResult) = Unit
                        override fun onApprovalNeeded(action: dev.icode.mobile.domain.AgentPendingAction) = Unit
                        override fun onRunningCommands(commands: List<dev.icode.mobile.domain.AgentRunningCommand>) = Unit
                        override fun onComplete(finalText: String, reasoning: String) = Unit
                        override fun onError(message: String) { gotError = message }
                    }
                    driver.runTurn(AgentdEndpoint(p2, "tok"), TurnRequest("s1", "/workspace", "hi", modelId = "icode-apmix/hy4.1-flash-free"), errListener)
                    assertEquals("rate limited", gotError)
                }
            } finally {
                server.stop(100, 500)
                eventsServer.stop(100, 500)
            }
        }
    }

    @Test fun `runTurn ignores trailing bridge_live chunks after assistant_message and resets across tool calls`() = runBlocking {
        withTimeout(15_000) {
            var scenario = 0
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    post("/api/dsh/rpc") {
                        call.receiveText()
                        call.respondText("""{"success":true,"result":{}}""", ContentType.Application.Json)
                    }
                    webSocket("/api/dsh/ws") {
                        val frames = if (scenario == 0) {
                            listOf(
                                """{"type":"bridge_line","seq":1,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"assistant/message","data":{"message":{"content":[{"type":"reasoning","text":"thought"},{"type":"text","text":"hello"}]}}}}}}""",
                                """{"type":"bridge_live","data":{"method":"antigem/stream","params":{"items":[{"sessionId":"s1","type":"reasoning","text":"thought tail"},{"sessionId":"s1","type":"text","text":"hello"},{"sessionId":"s1","type":"end"}]}}}""",
                                """{"type":"bridge_line","seq":2,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"turn/end","data":{"reason":{"kind":"completed"}}}}}}""",
                            )
                        } else {
                            listOf(
                                """{"type":"bridge_line","seq":1,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"step/start","data":{"turn":1,"step":1}}}}}""",
                                """{"type":"bridge_live","data":{"method":"antigem/stream","params":{"items":[{"sessionId":"s1","type":"text","text":"Checking"}]}}}""",
                                """{"type":"bridge_line","seq":2,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"assistant/message","data":{"message":{"content":[{"type":"text","text":"Checking"}]}}}}}}""",
                                """{"type":"bridge_line","seq":3,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"tool/call","data":{"callId":"c1","name":"read","arguments":"{\"path\":\"/workspace/a.kt\"}"}}}}}""",
                                """{"type":"bridge_live","data":{"method":"antigem/stream","params":{"items":[{"sessionId":"s1","type":"text","text":"Checking"}]}}}""",
                                """{"type":"bridge_line","seq":4,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"tool/result","data":{"callId":"c1","name":"read","text":"ok"}}}}}""",
                                """{"type":"bridge_line","seq":5,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"step/start","data":{"turn":1,"step":2}}}}}""",
                                """{"type":"bridge_live","data":{"method":"antigem/stream","params":{"items":[{"sessionId":"s1","type":"text","text":"Done"}]}}}""",
                                """{"type":"bridge_line","seq":6,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"assistant/message","data":{"message":{"content":[{"type":"text","text":"Done"}]}}}}}}""",
                                """{"type":"bridge_live","data":{"method":"antigem/stream","params":{"items":[{"sessionId":"s1","type":"text","text":"Done"}]}}}""",
                                """{"type":"bridge_line","seq":7,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"turn/end","data":{"reason":{"kind":"completed"}}}}}}""",
                            )
                        }
                        frames.forEach { send(Frame.Text(it)) }
                        for (frame in incoming) { }
                    }
                }
            }.start(wait = false)
            try {
                val port = server.engine.resolvedConnectors().first().port
                val ep = AgentdEndpoint(port, "tok")
                AgentdClient().use { client ->
                    val driver = DshDriver(client)

                    val textDeltas = mutableListOf<String>()
                    val reasoningDeltas = mutableListOf<String>()
                    var outText = ""
                    var outReasoning = ""
                    driver.runTurn(ep, TurnRequest("s1", "/workspace", "reply hello"), object : AgentTurnListener {
                        override fun onReasoningDelta(full: String) { reasoningDeltas += full }
                        override fun onTextDelta(full: String) { textDeltas += full }
                        override fun onStep(summary: String) = Unit
                        override fun onToolCall(call: AssistantCall) = Unit
                        override fun onToolResult(result: AssistantResult) = Unit
                        override fun onApprovalNeeded(action: dev.icode.mobile.domain.AgentPendingAction) = Unit
                        override fun onRunningCommands(commands: List<dev.icode.mobile.domain.AgentRunningCommand>) = Unit
                        override fun onComplete(finalText: String, reasoning: String) { outText = finalText; outReasoning = reasoning }
                        override fun onError(message: String) = Unit
                    })
                    assertEquals("hello", outText)
                    assertEquals("thought", outReasoning)
                    assertEquals(listOf("hello"), textDeltas)
                    assertEquals(listOf("thought"), reasoningDeltas)

                    scenario = 1
                    val step2Deltas = mutableListOf<String>()
                    var step2Final = ""
                    var step2Reasoning = ""
                    driver.runTurn(ep, TurnRequest("s1", "/workspace", "check"), object : AgentTurnListener {
                        override fun onReasoningDelta(full: String) = Unit
                        override fun onTextDelta(full: String) { step2Deltas += full }
                        override fun onStep(summary: String) = Unit
                        override fun onToolCall(call: AssistantCall) = Unit
                        override fun onToolResult(result: AssistantResult) = Unit
                        override fun onApprovalNeeded(action: dev.icode.mobile.domain.AgentPendingAction) = Unit
                        override fun onRunningCommands(commands: List<dev.icode.mobile.domain.AgentRunningCommand>) = Unit
                        override fun onComplete(finalText: String, reasoning: String) { step2Final = finalText; step2Reasoning = reasoning }
                        override fun onError(message: String) = Unit
                    })
                    assertEquals("Done", step2Final)
                    assertEquals("", step2Reasoning)
                    assertTrue(step2Deltas.none { it.contains("CheckingDone") || it.contains("DoneDone") || it.contains("CheckingChecking") })
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }
}
