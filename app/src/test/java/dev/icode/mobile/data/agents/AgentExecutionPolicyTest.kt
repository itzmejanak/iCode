package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.CodingAgentKind
import org.json.JSONObject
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentExecutionPolicyTest {
    @Test fun `maps mode and permission deterministically across all harnesses`() {
        // Build + FullAccess
        assertEquals("never", AgentExecutionPolicy.codexApprovalPolicy("build", AssistantPermission.FullAccess))
        assertEquals("dangerFullAccess", AgentExecutionPolicy.codexSandboxPolicy("build", AssistantPermission.FullAccess).str("type"))
        assertEquals("full", AgentExecutionPolicy.dshApprovalMode("build", AssistantPermission.FullAccess))
        assertEquals("bypassPermissions", AgentExecutionPolicy.claudePermissionMode("build", AssistantPermission.FullAccess))
        assertFalse(AgentExecutionPolicy.claudeEnforcePolicy("build", AssistantPermission.FullAccess))
        assertEquals("accept-edits", AgentExecutionPolicy.agyMode("build", AssistantPermission.FullAccess))
        val fullRules = AgentExecutionPolicy.openCodeSessionPermissions("build", AssistantPermission.FullAccess)
        assertEquals(1, fullRules.size)
        assertEquals("allow", fullRules[0].asObj()?.str("effect"))

        // Build + AutoInWorkspace (intercept-all so iCode's shared broker enforces workspace boundary)
        assertEquals("untrusted", AgentExecutionPolicy.codexApprovalPolicy("build", AssistantPermission.AutoInWorkspace))
        assertEquals("dangerFullAccess", AgentExecutionPolicy.codexSandboxPolicy("build", AssistantPermission.AutoInWorkspace).str("type"))
        assertEquals("ask", AgentExecutionPolicy.dshApprovalMode("build", AssistantPermission.AutoInWorkspace))
        assertEquals("default", AgentExecutionPolicy.claudePermissionMode("build", AssistantPermission.AutoInWorkspace))
        assertTrue(AgentExecutionPolicy.claudeEnforcePolicy("build", AssistantPermission.AutoInWorkspace))
        assertEquals("default", AgentExecutionPolicy.agyMode("build", AssistantPermission.AutoInWorkspace))
        val autoRules = AgentExecutionPolicy.openCodeSessionPermissions("build", AssistantPermission.AutoInWorkspace)
        assertEquals("ask", autoRules.first().asObj()?.str("effect"))
        assertTrue(autoRules.any { it.asObj()?.str("action") == "external_directory" && it.asObj()?.str("effect") == "ask" })
        assertTrue(autoRules.any { it.asObj()?.str("action") == "read" && it.asObj()?.str("resource") == "/*" && it.asObj()?.str("effect") == "ask" })
        assertTrue(autoRules.any { it.asObj()?.str("action") == "mcp__icode__*" && it.asObj()?.str("effect") == "allow" })

        // Build + AskFirst
        assertEquals("untrusted", AgentExecutionPolicy.codexApprovalPolicy("build", AssistantPermission.AskFirst))
        assertEquals("ask", AgentExecutionPolicy.dshApprovalMode("build", AssistantPermission.AskFirst))
        assertEquals("default", AgentExecutionPolicy.claudePermissionMode("build", AssistantPermission.AskFirst))
        assertTrue(AgentExecutionPolicy.claudeEnforcePolicy("build", AssistantPermission.AskFirst))
        assertEquals("default", AgentExecutionPolicy.agyMode("build", AssistantPermission.AskFirst))

        // Plan always locks down even under FullAccess
        assertEquals("on-request", AgentExecutionPolicy.codexApprovalPolicy("plan", AssistantPermission.FullAccess))
        assertEquals("readOnly", AgentExecutionPolicy.codexSandboxPolicy("plan", AssistantPermission.FullAccess).str("type"))
        assertEquals("ask", AgentExecutionPolicy.dshApprovalMode("plan", AssistantPermission.FullAccess))
        assertEquals("plan", AgentExecutionPolicy.claudePermissionMode("plan", AssistantPermission.FullAccess))
        assertTrue(AgentExecutionPolicy.claudeEnforcePolicy("plan", AssistantPermission.FullAccess))
        assertEquals("plan", AgentExecutionPolicy.agyMode("plan", AssistantPermission.FullAccess))
        assertEquals("ask", AgentExecutionPolicy.openCodeSessionPermissions("plan", AssistantPermission.FullAccess).first().asObj()?.str("effect"))
        assertTrue(AgentExecutionPolicy.isPlanMode("build", "plan"))
    }

    @Test fun `parseAttentionChats reads Go attention id field, sanitizes rpc tool names, and sends answer`() = runBlocking {
        val raw = AgentdJson.parseObject(
            """{"chats":[{"agent":"dsh","id":"s-42","waiting":[{"id":"r1","kind":"question","tool":"","text":"Pick one","options":["A","B"]},{"id":"r2","kind":"approval","tool":"mcpServer/elicitation/request","text":"Allow?"}]}]}""",
        )
        val parsed = AgentdManagement.parseAttentionChats(raw.arr("chats")!!)
        val action = parsed[0]
        assertEquals(CodingAgentKind.DeepSeekHarness, action.agent)
        assertEquals("s-42", action.chatId)
        assertEquals("question", action.kind)
        assertEquals("Question", action.title)
        assertEquals("Pick one", action.detail)
        assertEquals(listOf("A", "B"), action.options)
        assertEquals("Approval needed", parsed[1].title)

        val stubTool: (String) -> AssistantTool = { name ->
            object : AssistantTool {
                override val name = name
                override val description = ""
                override val parameters = emptyList<AssistantParameter>()
                override val kind = AssistantToolKind.Read
                override fun summary(arguments: JSONObject) = name
                override suspend fun run(arguments: JSONObject) = ""
            }
        }
        val firstPrompt = AgentExecutionPolicy.composePrompt("see screen", emptyList(), isNewSession = true, AgentPolicy(), listOf(stubTool("phone_screen"), stubTool("phone_hand_over")))
        assertTrue("<icode_capabilities>" in firstPrompt && "phone_screen" in firstPrompt && "phone_hand_over" in firstPrompt)
        assertTrue("an agent may hand its model the names alone", "read a tool's description and its fields before you first use it" in firstPrompt)
        val withPhone = AgentExecutionPolicy.composePrompt("see screen", emptyList(), isNewSession = true, AgentPolicy(), listOf(stubTool("phone_apps"), stubTool("phone_act")))
        assertTrue(withPhone, """{"steps":[{"act":"tap","find":"Send"}""" in withPhone)
        val followUp = AgentExecutionPolicy.composePrompt("again", emptyList(), isNewSession = false, AgentPolicy(), listOf(stubTool("phone_screen")))
        assertFalse("<icode_capabilities>" in followUp)

        var sentBody = ""
        withTimeout(10_000) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    post("/api/attention/answer") {
                        sentBody = call.receiveText()
                        call.respondText("""{"success":true}""", ContentType.Application.Json)
                    }
                }
            }.start(wait = false)
            try {
                AgentdClient().use { client ->
                    val mgmt = AgentdManagement(client)
                    val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                    mgmt.answerAttention(ep, AgentPendingAction("r1", CodingAgentKind.Codex, "t1", "question", "Pick", "", listOf("A", "B")), "answer", answer = "B")
                }
            } finally {
                server.stop(100, 500)
            }
        }
        val body = AgentdJson.parseObject(sentBody)
        assertEquals("answer", body.str("action"))
        assertEquals("B", body.str("answer"))
    }

    @Test fun `CodexDriver sends PRoot-safe FullAccess policies, surfaces elicitation, and resolves`() = runBlocking {
        val turnStartBody = CompletableDeferred<String>()
        val seen = mutableListOf<AgentPendingAction>()
        val resolved = mutableListOf<String>()
        withTimeout(15_000) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    post("/api/codex/rpc") {
                        turnStartBody.complete(call.receiveText())
                        call.respondText("""{"success":true,"result":{"turn":{"id":"t1"}}}""", ContentType.Application.Json)
                    }
                    webSocket("/api/codex/ws") {
                        turnStartBody.await()
                        send(Frame.Text("""{"type":"bridge_line","seq":1,"key":"r9","data":{"method":"mcpServer/elicitation/request","params":{"threadId":"thr-1","serverName":"icode","message":"Allow phone_screen?"}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"method":"serverRequest/resolved","params":{"threadId":"thr-1","requestId":"r9"}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":3,"data":{"method":"turn/completed","params":{"threadId":"thr-1","turn":{"id":"t1","status":"completed"}}}}"""))
                        for (frame in incoming) { }
                    }
                }
            }.start(wait = false)
            try {
                AgentdClient().use { client ->
                    val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                    CodexDriver(client).runTurn(
                        ep,
                        TurnRequest("thr-1", "/workspace", "see screen", mode = "build", permission = AssistantPermission.FullAccess),
                        object : AgentTurnListener {
                            override fun onReasoningDelta(full: String) = Unit
                            override fun onTextDelta(full: String) = Unit
                            override fun onStep(summary: String) = Unit
                            override fun onToolCall(call: AssistantCall) = Unit
                            override fun onToolResult(result: AssistantResult) = Unit
                            override fun onApprovalNeeded(action: AgentPendingAction) { seen += action }
                            override fun onApprovalResolved(actionId: String) { resolved += actionId }
                            override fun onRunningCommands(commands: List<dev.icode.mobile.domain.AgentRunningCommand>) = Unit
                            override fun onComplete(finalText: String, reasoning: String) = Unit
                            override fun onError(message: String) = Unit
                        },
                    )
                }
            } finally {
                server.stop(100, 500)
            }
        }
        val params = AgentdJson.parseObject(turnStartBody.await()).obj("params")!!
        assertEquals("never", params.str("approvalPolicy"))
        assertEquals("dangerFullAccess", params.obj("sandboxPolicy")?.str("type"))
        assertEquals("r9", seen.single().id)
        assertEquals("Allow icode tool", seen.single().title)
        assertEquals("Allow phone_screen?", seen.single().detail)
        assertEquals(listOf("r9"), resolved)
    }

    @Test fun `DshDriver syncs approvals mode before query and parses user-question options`() = runBlocking {
        val approvalsBody = CompletableDeferred<String>()
        val querySent = CompletableDeferred<Unit>()
        val seen = mutableListOf<AgentPendingAction>()
        withTimeout(15_000) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    post("/api/dsh/approvals") {
                        approvalsBody.complete(call.receiveText())
                        call.respondText("""{"success":true}""", ContentType.Application.Json)
                    }
                    post("/api/dsh/rpc") {
                        call.receiveText()
                        querySent.complete(Unit)
                        call.respondText("""{"success":true,"result":{}}""", ContentType.Application.Json)
                    }
                    webSocket("/api/dsh/ws") {
                        querySent.await()
                        send(Frame.Text("""{"type":"bridge_line","seq":1,"key":"q1","data":{"id":7,"method":"user-question/ask","params":{"sessionId":"s1","questions":[{"question":"Which?","options":[{"label":"One"},{"label":"Two"}]}]}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"turn/end","data":{"reason":{"kind":"completed"}}}}}}"""))
                        for (frame in incoming) { }
                    }
                }
            }.start(wait = false)
            try {
                AgentdClient().use { client ->
                    val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                    DshDriver(client).runTurn(
                        ep,
                        TurnRequest("s1", "/workspace", "hi", mode = "build", permission = AssistantPermission.FullAccess),
                        object : AgentTurnListener {
                            override fun onReasoningDelta(full: String) = Unit
                            override fun onTextDelta(full: String) = Unit
                            override fun onStep(summary: String) = Unit
                            override fun onToolCall(call: AssistantCall) = Unit
                            override fun onToolResult(result: AssistantResult) = Unit
                            override fun onApprovalNeeded(action: AgentPendingAction) { seen += action }
                            override fun onRunningCommands(commands: List<dev.icode.mobile.domain.AgentRunningCommand>) = Unit
                            override fun onComplete(finalText: String, reasoning: String) = Unit
                            override fun onError(message: String) = Unit
                        },
                    )
                }
            } finally {
                server.stop(100, 500)
            }
        }
        val body = AgentdJson.parseObject(approvalsBody.await())
        assertEquals("s1", body.str("session_id"))
        assertEquals("full", body.str("mode"))
        assertEquals("question", seen.single().kind)
        assertEquals("Which?", seen.single().title)
        assertEquals(listOf("One", "Two"), seen.single().options)
    }
}
