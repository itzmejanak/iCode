package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantChatStore
import dev.icode.mobile.data.assistant.AssistantChats
import dev.icode.mobile.data.assistant.AssistantPage
import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantQuestions
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.tools.AssistantWorkspace
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.data.storage.WorkspacePaths
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AgentPermissionEnforcement
import dev.icode.mobile.domain.AssistantAnswer
import dev.icode.mobile.domain.AssistantAsk
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.SystemPermission
import io.ktor.http.ContentType
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.sse.SSE
import io.ktor.server.sse.sse
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSharedPermissionPolicyTest {
    private fun testEnv(): Triple<File, File, GuestPaths> {
        val root = Files.createTempDirectory("icode-perm-test").toFile()
        val rootfs = File(root, "rootfs").apply { mkdirs() }
        val workspaces = File(root, "workspaces").apply { mkdirs() }
        val shared = File(root, "shared").apply { mkdirs() }
        val appWs = File(workspaces, "app").apply { mkdirs() }
        File(appWs, "src").mkdirs()
        File(appWs, "src/Main.kt").writeText("fun main() {}")
        File(shared, "Ringtones").mkdirs()
        return Triple(appWs, shared, GuestPaths(rootfs, WorkspacePaths(workspaces), shared))
    }

    private fun newChats(): AssistantChats = AssistantChats(AssistantChatStore(Files.createTempDirectory("icode-chats-test").toFile()))

    @Test fun `a command handed to a shell is judged by what it does, not by the shell`() {
        val (appWs, _, paths) = testEnv()
        val place = AssistantWorkspace(appWs, paths)
        fun codex(command: String) = AgentPermissionBridge.fromCodex("item/commandExecution/requestApproval", "p", "s1", buildJsonObject { put("command", command) })
        fun claude(command: String) = AgentPermissionBridge.fromClaude("p", "s1", "Bash", buildJsonObject { put("command", command) })
        fun judged(request: AgentPermissionRequest, setting: AssistantPermission) = AgentPermissionBroker.evaluate(request, place, setting, false, emptySet(), inWorkspace = true)
        listOf(codex("/bin/bash -lc 'ls src && make'"), claude("bash -c 'ls src && make'")).forEach { inside ->
            assertEquals("${inside.agent}", AssistantAsk.Command, (judged(inside, AssistantPermission.AskFirst) as AgentPermissionBroker.Decision.Ask).asks)
            assertEquals("${inside.agent}", AgentPermissionBroker.Decision.AutoAllow, judged(inside, AssistantPermission.AutoInWorkspace))
        }
        listOf(codex("/bin/bash -lc 'cat /etc/passwd'"), claude("bash -c 'cat /etc/passwd'")).forEach { outside ->
            val ask = judged(outside, AssistantPermission.AutoInWorkspace) as AgentPermissionBroker.Decision.Ask
            assertEquals("${outside.agent}", AssistantAsk.Outside to listOf("/etc/passwd"), ask.asks to ask.reach?.paths)
        }
        assertEquals("the card shows what runs", "ls src && make", codex("/bin/bash -lc 'ls src && make'").summary)
    }

    @Test fun `enforces identical Issue 87 AskFirst and AutoInWorkspace boundaries across all harnesses`() {
        val (appWs, _, paths) = testEnv()
        val place = AssistantWorkspace(appWs, paths)
        val requests = listOf(
            AgentPermissionBridge.fromOpenCode("p1", CodingAgentKind.LarpCode, "s1", AgentdJson.parseObject("""{"action":"shell","resources":["*"],"metadata":{"command":"rmdir /storage/emulated/0/Ringtones"}}""")),
            AgentPermissionBridge.fromOpenCode("p2", CodingAgentKind.OpenCode, "s1", AgentdJson.parseObject("""{"action":"external_directory","resources":["/storage/emulated/0/*"]}""")),
            AgentPermissionBridge.fromClaude("p3", "s1", "Bash", AgentdJson.parseObject("""{"command":"ls /storage/emulated/0"}""")),
            AgentPermissionBridge.fromDsh("p4", "s1", AgentdJson.parseObject("""{"toolName":"bash","input":{"command":"rmdir /storage/emulated/0/Ringtones"}}""")),
            AgentPermissionBridge.fromCodex("item/commandExecution/requestApproval", "p5", "s1", AgentdJson.parseObject("""{"command":["bash","-lc","rmdir /storage/emulated/0/Ringtones"]}""")),
            AgentPermissionBridge.fromAgy("p6", "s1", AgentdJson.parseObject("""{"toolCall":{"kind":"execute","title":"shell","rawInput":{"command":"ls /storage/emulated/0"}}}""")),
        )

        requests.forEach { req ->
            val askFirst = AgentPermissionBroker.evaluate(req, place, AssistantPermission.AskFirst, false, emptySet(), inWorkspace = true)
            assertTrue("${req.agent} ${req.toolName} must ask Outside under AskFirst, got $askFirst", askFirst is AgentPermissionBroker.Decision.Ask)
            assertEquals(AssistantAsk.Outside, (askFirst as AgentPermissionBroker.Decision.Ask).asks)
            assertTrue(askFirst.reach?.paths?.any { it.startsWith("/storage/emulated/0") } == true)

            val autoWs = AgentPermissionBroker.evaluate(req, place, AssistantPermission.AutoInWorkspace, false, emptySet(), inWorkspace = true)
            assertTrue("${req.agent} ${req.toolName} must ask Outside under AutoInWorkspace, got $autoWs", autoWs is AgentPermissionBroker.Decision.Ask)
            assertEquals(AssistantAsk.Outside, (autoWs as AgentPermissionBroker.Decision.Ask).asks)
        }

        // In-workspace reads run under AskFirst; in-workspace commands/edits ask under AskFirst and run under AutoInWorkspace.
        val readIn = AgentPermissionBridge.fromClaude("r1", "s1", "Read", AgentdJson.parseObject("""{"file_path":"src/Main.kt"}"""))
        assertEquals(AgentPermissionBroker.Decision.AutoAllow, AgentPermissionBroker.evaluate(readIn, place, AssistantPermission.AskFirst, false, emptySet(), true))

        val cmdIn = AgentPermissionBridge.fromDsh("c1", "s1", AgentdJson.parseObject("""{"toolName":"bash","input":{"command":"./gradlew test"}}"""))
        assertEquals(AssistantAsk.Command, (AgentPermissionBroker.evaluate(cmdIn, place, AssistantPermission.AskFirst, false, emptySet(), true) as AgentPermissionBroker.Decision.Ask).asks)
        assertEquals(AgentPermissionBroker.Decision.AutoAllow, AgentPermissionBroker.evaluate(cmdIn, place, AssistantPermission.AutoInWorkspace, false, emptySet(), true))

        // No-workspace degradation: AutoInWorkspace asks for commands/changes just like the built-in assistant.
        val noWs = AssistantWorkspace(null, paths)
        assertEquals(AssistantAsk.Command, (AgentPermissionBroker.evaluate(cmdIn, noWs, AssistantPermission.AutoInWorkspace, false, emptySet(), inWorkspace = false) as AgentPermissionBroker.Decision.Ask).asks)
        assertEquals(AgentPermissionBroker.Decision.AutoAllow, AgentPermissionBroker.evaluate(cmdIn, noWs, AssistantPermission.FullAccess, false, emptySet(), inWorkspace = false))

        // Capability disclosure flags match architecture.
        assertEquals(AgentPermissionEnforcement.BestEffortMutations, CodingAgentKind.Codex.capabilities.permissionEnforcement)
        assertEquals("Codex may read files outside unasked.", CodingAgentKind.Codex.accessNote)
        assertEquals(AgentPermissionEnforcement.BestEffortMutations, CodingAgentKind.Antigravity.capabilities.permissionEnforcement)
        assertEquals(AgentPermissionEnforcement.Enforced, CodingAgentKind.LarpCode.capabilities.permissionEnforcement)
        assertNull(CodingAgentKind.LarpCode.accessNote)

        // An empty chat says what the agent's own mode does, not iCode's.
        val agents = CodingAgentsState(selectedMode = mapOf(CodingAgentKind.Codex to "Plan", CodingAgentKind.Claude to "build"))
        assertEquals(AssistantMode.Plan, agents.modeOf(CodingAgentKind.Codex))
        assertEquals(AssistantMode.Code, agents.modeOf(CodingAgentKind.Claude))
        assertEquals(AssistantMode.Code, agents.modeOf(CodingAgentKind.LarpCode))
    }

    @Test fun `a phone folder is asked for before an agent reads it, also with Full access, and once a turn`() = runBlocking {
        val (appWs, shared, paths) = testEnv()
        Files.createSymbolicLink(File(shared.parentFile, "rootfs/sdcard").toPath(), shared.toPath())
        var open = false
        val place = AssistantWorkspace(appWs, paths) { open }
        val chats = newChats()
        val stateHolder = ICodeStateHolder().apply { update { it.copy(assistant = AssistantState(opened = true, workspace = appWs.path, session = "chat-1")) } }
        val questions = AssistantQuestions(AssistantPage(stateHolder, this, chats))
        val mutex = Mutex()
        fun ask(command: String) = async {
            var said = "" to ""
            val request = AgentPermissionBridge.fromClaude("p", "s1", "Bash", buildJsonObject { put("command", command) })
            AgentPermissionBroker.resolve(request, place, chats, AssistantPage(stateHolder, this, chats), questions, appWs.path, "chat-1", { AssistantPermission.FullAccess }, false, emptySet(), mutex) { d, m -> said = d to m }
            said
        }
        suspend fun paused() = withTimeout(5_000) { while (stateHolder.current.assistant.pause == null) delay(10) }

        assertEquals("the workspace needs no access", "approve" to "", withTimeout(5_000) { ask("ls src").await() })
        val first = ask("ls ${shared.path}/Ringtones")
        paused()
        assertEquals(SystemPermission.Storage, stateHolder.current.assistant.pause!!.permission)
        questions.declinePause()
        assertEquals("deny" to "All Files Access was not granted.", withTimeout(5_000) { first.await() })
        assertEquals("not asked twice in one turn", "deny", withTimeout(5_000) { ask("ls /sdcard").await() }.first)
        questions.clear()

        val next = ask("ls ${shared.path}/Ringtones")
        paused()
        open = true
        questions.resolvePermission(SystemPermission.Storage, true)
        assertEquals("approve" to "", withTimeout(5_000) { next.await() })
        assertNull(stateHolder.current.assistant.pause)
        assertEquals("open now", "approve", withTimeout(5_000) { ask("ls /sdcard").await() }.first)
    }

    @Test fun `AllowInChat is scoped per chat, cleared on forgetAnswers, and serializes parallel siblings`() = runBlocking {
        val (appWs, _, paths) = testEnv()
        val place = AssistantWorkspace(appWs, paths)
        val chats = newChats()
        val stateHolder = ICodeStateHolder().apply { update { it.copy(assistant = AssistantState(opened = true, workspace = appWs.path, session = "chat-1")) } }
        val page = AssistantPage(stateHolder, this, chats)
        val questions = AssistantQuestions(page)
        val mutex = Mutex()
        val replies = mutableListOf<Pair<String, String>>()

        // 1) Under AutoInWorkspace, parallel outside commands serialize: AllowInChat on the first auto-allows the sibling.
        val r1 = AgentPermissionBridge.fromOpenCode("p1", CodingAgentKind.LarpCode, "remote-1", AgentdJson.parseObject("""{"action":"shell","metadata":{"command":"ls /storage/emulated/0/Ringtones"}}"""))
        val r2 = AgentPermissionBridge.fromOpenCode("p2", CodingAgentKind.LarpCode, "remote-1", AgentdJson.parseObject("""{"action":"shell","metadata":{"command":"ls /storage/emulated/0/Ringtones/a"}}"""))

        val j1 = async {
            AgentPermissionBroker.resolve(r1, place, chats, page, questions, appWs.path, "chat-1", { AssistantPermission.AutoInWorkspace }, false, emptySet(), mutex) { d, m -> replies += d to m }
        }
        val j2 = async {
            AgentPermissionBroker.resolve(r2, place, chats, page, questions, appWs.path, "chat-1", { AssistantPermission.AutoInWorkspace }, false, emptySet(), mutex) { d, m -> replies += d to m }
        }
        withTimeout(5_000) {
            while (stateHolder.current.assistant.approval == null) delay(10)
            val firstId = stateHolder.current.assistant.approval!!.call.id
            questions.answer(firstId, AssistantAnswer.AllowInChat)
            j1.await()
            j2.await()
        }
        // Only one card shown; sibling re-evaluated after mutex lock and auto-approved ONCE.
        assertEquals(listOf("approve" to "", "approve" to ""), replies)
        // Grant is scoped strictly to chat-1.
        assertEquals(AgentPermissionBroker.Decision.AutoAllow, AgentPermissionBroker.evaluate(r2, place, AssistantPermission.AutoInWorkspace, false, chats.roots(appWs.path, "chat-1"), true))
        assertTrue(AgentPermissionBroker.evaluate(r2, place, AssistantPermission.AutoInWorkspace, false, chats.roots(appWs.path, "chat-2"), true) is AgentPermissionBroker.Decision.Ask)
        // Under AskFirst, opening the folder removes the Outside ask, while commands still ask as Command (matching AssistantGate).
        val afterGrantAskFirst = AgentPermissionBroker.evaluate(r2, place, AssistantPermission.AskFirst, false, chats.roots(appWs.path, "chat-1"), true) as AgentPermissionBroker.Decision.Ask
        assertEquals(AssistantAsk.Command, afterGrantAskFirst.asks)
        // forgetAnswers immediately revokes chat-1 grant.
        chats.forgetAnswers(appWs.path, "chat-1")
        assertEquals(AssistantAsk.Outside, (AgentPermissionBroker.evaluate(r2, place, AssistantPermission.AskFirst, false, chats.roots(appWs.path, "chat-1"), true) as AgentPermissionBroker.Decision.Ask).asks)
    }

    @Test fun `AgentMcpBridge enforces AssistantGate once and harness transport hop auto-allows`() = runBlocking {
        val (appWs, _, paths) = testEnv()
        val place = AssistantWorkspace(appWs, paths)
        val chats = newChats()
        val stateHolder = ICodeStateHolder().apply { update { it.copy(assistant = AssistantState(opened = true, workspace = appWs.path, session = "c1")) } }
        val page = AssistantPage(stateHolder, this, chats)
        val questions = AssistantQuestions(page)
        val ran = AtomicInteger(0)
        val sensitive = object : AssistantTool {
            override val name = "save_mcp_server"
            override val description = "Save server"
            override val parameters = emptyList<AssistantParameter>()
            override val kind = AssistantToolKind.Change
            override val asksAlways = true
            override fun summary(arguments: JSONObject) = "Save MCP server"
            override suspend fun run(arguments: JSONObject): String { ran.incrementAndGet(); return "saved" }
        }
        val step = AssistantStep().apply { current = AssistantCall("call-1", "save_mcp_server", "", "Save MCP server", AssistantToolKind.Change) }
        val wrapped = AgentPermissionBroker.wrapMcpTools(listOf(sensitive), place, chats, page, questions, appWs.path, "c1", { AssistantPermission.FullAccess }) { step.current }.single()

        // Harness transport hop auto-allows so only AssistantGate prompts once.
        val transportHop = AgentPermissionBridge.fromClaude("t1", "s1", "mcp__icode__save_mcp_server", buildJsonObject {})
        assertEquals(AgentPermissionBroker.Decision.AutoAllow, AgentPermissionBroker.evaluate(transportHop, place, AssistantPermission.AskFirst, false, emptySet(), true))

        // Deny via AssistantGate refuses cleanly even under FullAccess because asksAlways=true.
        val runJob = async { runCatching { wrapped.run(JSONObject()) } }
        withTimeout(5_000) {
            while (stateHolder.current.assistant.approval == null) delay(10)
            questions.answer(stateHolder.current.assistant.approval!!.call.id, AssistantAnswer.Deny)
        }
        assertTrue(runJob.await().isFailure)
        assertEquals(0, ran.get())
    }

    @Test fun `OpenCodeDriver pushes session permissions, clears saved rules, and routes permission asked`() = runBlocking {
        val patchedBody = CompletableDeferred<String>()
        val deletedIds = mutableListOf<String>()
        val seenReqs = mutableListOf<AgentPermissionRequest>()
        withTimeout(15_000) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(SSE)
                routing {
                    patch("/api/larpcode/x/session/ses_1") {
                        patchedBody.complete(call.receiveText())
                        call.respondText("""{}""", ContentType.Application.Json)
                    }
                    get("/api/larpcode/x/permission/saved") {
                        call.respondText("""{"data":[{"id":"sav_1"},{"id":"sav_2"}]}""", ContentType.Application.Json)
                    }
                    delete("/api/larpcode/x/permission/saved/{id}") {
                        deletedIds += call.parameters["id"].orEmpty()
                        call.respondText("""{}""", ContentType.Application.Json)
                    }
                    sse("/api/larpcode/x/event") {
                        send(io.ktor.sse.ServerSentEvent(data = """{"type":"permission.asked","data":{"id":"req_1","sessionID":"ses_1","action":"shell","resources":["*"],"metadata":{"command":"ls /storage/emulated/0"}}}"""))
                        send(io.ktor.sse.ServerSentEvent(data = """{"type":"session.execution.succeeded","data":{"sessionID":"ses_1"}}"""))
                    }
                    post("/api/larpcode/x/session/ses_1/prompt") {
                        call.receiveText()
                        call.respondText("""{}""", ContentType.Application.Json)
                    }
                }
            }.start(wait = false)
            try {
                AgentdClient().use { client ->
                    val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                    OpenCodeDriver(client, CodingAgentKind.LarpCode).runTurn(
                        ep,
                        TurnRequest("ses_1", "/workspace/app", "list", mode = "build", permission = AssistantPermission.AskFirst),
                        object : AgentTurnListener {
                            override fun onReasoningDelta(full: String) = Unit
                            override fun onTextDelta(full: String) = Unit
                            override fun onStep(summary: String) = Unit
                            override fun onToolCall(call: AssistantCall) = Unit
                            override fun onToolResult(result: dev.icode.mobile.domain.AssistantResult) = Unit
                            override fun onApprovalNeeded(action: dev.icode.mobile.domain.AgentPendingAction) = Unit
                            override fun onPermissionRequest(request: AgentPermissionRequest) { seenReqs += request }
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
        val patchObj = AgentdJson.parseObject(patchedBody.await())
        assertTrue(patchObj.arr("permissions")!!.isNotEmpty())
        assertEquals(listOf("sav_1", "sav_2"), deletedIds)
        assertEquals("req_1", seenReqs.single().id)
        assertEquals(AssistantToolKind.Command, seenReqs.single().kind)
        assertEquals(listOf("/storage/emulated/0"), seenReqs.single().paths)
    }

    @Test fun `CodexDriver retries with on-request when CLI rejects untrusted policy`() = runBlocking {
        val seenPolicies = mutableListOf<String>()
        withTimeout(15_000) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    post("/api/codex/rpc") {
                        val obj = AgentdJson.parseObject(call.receiveText())
                        val pol = obj.obj("params")?.str("approvalPolicy").orEmpty()
                        seenPolicies += pol
                        if (pol == "untrusted") {
                            call.respondText("""{"success":false,"error":"approval_policy = \"untrusted\" is no longer supported"}""", ContentType.Application.Json)
                        } else {
                            call.respondText("""{"success":true,"result":{"turn":{"id":"t2"}}}""", ContentType.Application.Json)
                        }
                    }
                    webSocket("/api/codex/ws") {
                        while (seenPolicies.size < 2) delay(15)
                        send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"method":"turn/completed","params":{"threadId":"thr-1","turn":{"id":"t2","status":"completed"}}}}"""))
                        for (frame in incoming) { }
                    }
                }
            }.start(wait = false)
            try {
                AgentdClient().use { client ->
                    val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                    CodexDriver(client).runTurn(
                        ep,
                        TurnRequest("thr-1", "/workspace/app", "hi", mode = "build", permission = AssistantPermission.AskFirst),
                        object : AgentTurnListener {
                            override fun onReasoningDelta(full: String) = Unit
                            override fun onTextDelta(full: String) = Unit
                            override fun onStep(summary: String) = Unit
                            override fun onToolCall(call: AssistantCall) = Unit
                            override fun onToolResult(result: dev.icode.mobile.domain.AssistantResult) = Unit
                            override fun onApprovalNeeded(action: dev.icode.mobile.domain.AgentPendingAction) = Unit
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
        assertEquals(listOf("untrusted", "on-request"), seenPolicies)
    }

    @Test fun `DshDriver sends workspace and reset_allow with ask mode`() = runBlocking {
        val body = CompletableDeferred<String>()
        withTimeout(15_000) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    post("/api/dsh/approvals") {
                        body.complete(call.receiveText())
                        call.respondText("""{"success":true}""", ContentType.Application.Json)
                    }
                    post("/api/dsh/rpc") {
                        call.receiveText()
                        call.respondText("""{"success":true,"result":{}}""", ContentType.Application.Json)
                    }
                    webSocket("/api/dsh/ws") {
                        body.await()
                        send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"method":"session.event","params":{"sessionId":"s1","event":{"type":"turn/end","data":{"reason":{"kind":"completed"}}}}}}"""))
                        for (frame in incoming) { }
                    }
                }
            }.start(wait = false)
            try {
                AgentdClient().use { client ->
                    val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                    DshDriver(client).runTurn(
                        ep,
                        TurnRequest("s1", "/workspace/app", "hi", mode = "build", permission = AssistantPermission.AutoInWorkspace, workspaceGuestPath = "/workspace/app"),
                        object : AgentTurnListener {
                            override fun onReasoningDelta(full: String) = Unit
                            override fun onTextDelta(full: String) = Unit
                            override fun onStep(summary: String) = Unit
                            override fun onToolCall(call: AssistantCall) = Unit
                            override fun onToolResult(result: dev.icode.mobile.domain.AssistantResult) = Unit
                            override fun onApprovalNeeded(action: dev.icode.mobile.domain.AgentPendingAction) = Unit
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
        val sent = AgentdJson.parseObject(body.await())
        assertEquals("ask", sent.str("mode"))
        assertEquals("/workspace/app", sent.str("workspace"))
        assertEquals(true, sent.bool("reset_allow"))
        assertFalse(sent.str("workspace").isNullOrBlank())
    }
}
