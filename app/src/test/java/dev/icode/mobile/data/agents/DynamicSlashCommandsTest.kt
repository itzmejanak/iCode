package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AgentRunningCommand
import dev.icode.mobile.domain.AgentSlashCommand
import dev.icode.mobile.domain.AgentSlashKind
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantAttachmentKind
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.SlashCommandRules
import dev.icode.mobile.domain.SlashInvocation
import dev.icode.mobile.ui.screens.tools.tryRunAppSlashCommand
import io.ktor.http.ContentType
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
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Full matrix tests for dynamic slash command & skill discovery, native execution, preamble
 * safety, per-(agent, workspace) caching, live updates, and conflict handling across all 5 agents.
 */
class DynamicSlashCommandsTest {
    private class RecordingListener : AgentTurnListener {
        val calls = mutableListOf<AssistantCall>()
        val results = mutableListOf<AssistantResult>()
        val slashUpdates = mutableListOf<List<AgentSlashCommand>>()
        var finalText = ""
        var error: String? = null
        override fun onReasoningDelta(full: String) = Unit
        override fun onTextDelta(full: String) = Unit
        override fun onStep(summary: String) = Unit
        override fun onToolCall(call: AssistantCall) { calls += call }
        override fun onToolResult(result: AssistantResult) { results += result }
        override fun onApprovalNeeded(action: AgentPendingAction) = Unit
        override fun onSlashCommandsUpdated(commands: List<AgentSlashCommand>) { slashUpdates += commands }
        override fun onRunningCommands(commands: List<AgentRunningCommand>) = Unit
        override fun onComplete(finalText: String, reasoning: String) { this.finalText = finalText }
        override fun onError(message: String) { error = message }
    }

    private class FakeSuperpower(override val name: String) : AssistantTool {
        override val description = "superpower"
        override val parameters = listOf(AssistantParameter("x", "arg"))
        override val kind = AssistantToolKind.Read
        override fun summary(arguments: JSONObject) = name
        override suspend fun run(arguments: JSONObject) = "ok"
    }

    @Test fun `composePrompt never prepends preamble before slash commands or skills and preserves text files`() {
        val cmd = AgentSlashCommand("plan", kind = AgentSlashKind.Command)
        val skill = AgentSlashCommand("audit", kind = AgentSlashKind.Skill)
        val textFile = AssistantAttachment("a.kt", AssistantAttachmentKind.Text, text = "fun x() = 1")
        val policy = AgentPolicy(customInstructions = "Always be terse.")
        val tools = listOf(FakeSuperpower("phone_screen"))

        val cmdPrompt = AgentExecutionPolicy.composePrompt("/plan ship it", listOf(textFile), true, policy, tools, SlashInvocation.Agent(cmd, "ship it"))
        assertTrue(cmdPrompt.startsWith("/plan ship it"))
        assertFalse(cmdPrompt.contains("<icode_capabilities>"))
        assertFalse(cmdPrompt.contains("<icode_rules>"))
        assertTrue(cmdPrompt.contains("<attached_file path=\"a.kt\">"))

        val skillPrompt = AgentExecutionPolicy.composePrompt("/audit src/", emptyList(), true, policy, tools, SlashInvocation.Agent(skill, "src/"))
        assertEquals("/audit src/", skillPrompt)

        val structured = AgentExecutionPolicy.skillPromptText(skill, "", listOf(textFile))
        assertTrue(structured.startsWith("Use the audit skill."))
        assertTrue(structured.contains("<attached_file path=\"a.kt\">"))
        assertFalse(structured.contains("/audit"))
        assertFalse(structured.contains("<icode_capabilities>"))
    }

    @Test fun `OpenCode discovers workspace commands and skills with hints and executes each natively`() = runBlocking {
        withTimeout(15_000) {
            val cmdDirs = mutableListOf<String>()
            val skillDirs = mutableListOf<String>()
            var cmdBody = ""
            var promptBody = ""
            var activeSid = "ses_1"
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    get("/api/opencode/x/command") {
                        cmdDirs += call.request.queryParameters["directory"].orEmpty()
                        call.respondText("""{"data":[{"name":"/deploy","description":"Deploy app","argumentHint":"<env>"}]}""", ContentType.Application.Json)
                    }
                    get("/api/opencode/x/skill") {
                        skillDirs += call.request.queryParameters["directory"].orEmpty()
                        call.respondText("""{"data":[{"id":"audit","description":"Audit repo\nsecond line","argument_hint":"target"},{"id":"deploy","description":"dup"}]}""", ContentType.Application.Json)
                    }
                    get("/api/opencode/x/event") {
                        call.respondTextWriter(ContentType.Text.EventStream) {
                            delay(80)
                            write("data: {\"type\":\"session.text.ended\",\"data\":{\"sessionID\":\"$activeSid\",\"ordinal\":0,\"text\":\"ok\"}}\n\n")
                            write("data: {\"type\":\"session.execution.succeeded\",\"data\":{\"sessionID\":\"$activeSid\"}}\n\n")
                            flush()
                        }
                    }
                    post("/api/opencode/x/session/{id}/command") { cmdBody = call.receiveText(); call.respondText("{}", ContentType.Application.Json) }
                    post("/api/opencode/x/session/{id}/prompt") { promptBody = call.receiveText(); call.respondText("{}", ContentType.Application.Json) }
                    get("/api/opencode/x/session/{id}/message") { call.respondText("""{"data":[]}""", ContentType.Application.Json) }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val driver = OpenCodeDriver(client)
                    val list = driver.listSlashCommands(ep, "/ws/alpha")
                    assertEquals(listOf("/ws/alpha"), cmdDirs)
                    assertEquals(listOf("/ws/alpha"), skillDirs)
                    assertEquals(listOf("deploy", "audit"), list.map { it.name })
                    assertEquals("<env>", list[0].argumentHint)
                    assertEquals("target", list[1].argumentHint)
                    assertEquals(AgentSlashKind.Skill, list[1].kind)

                    val cmdListener = RecordingListener()
                    driver.runTurn(ep, TurnRequest(activeSid, "/ws/alpha", "/deploy prod", slashCommand = list[0], slashArgs = "prod"), cmdListener)
                    assertNull(cmdListener.error)
                    assertTrue(cmdBody.contains("\"name\":\"deploy\"") && cmdBody.contains("\"text\":\"prod\""))

                    val skillListener = RecordingListener()
                    val txt = AssistantAttachment("notes.md", AssistantAttachmentKind.Text, text = "check auth")
                    driver.runTurn(ep, TurnRequest(activeSid, "/ws/alpha", "/audit src/", slashCommand = list[1], slashArgs = "src/", textAttachments = listOf(txt)), skillListener)
                    assertNull(skillListener.error)
                    assertTrue(promptBody.contains("\"skills\":[{\"id\":\"audit\"}]"))
                    assertTrue(promptBody.contains("\"text\":\"src/\\n\\n<attached_file path=\\\"notes.md\\\">"))
                    assertFalse(promptBody.contains("/audit src/"))
                }
            } finally { server.stop(100, 500) }
        }
    }

    @Test fun `Claude refreshes workspace catalog, classifies skills, and handles local_command stderr and compact_boundary`() = runBlocking {
        withTimeout(15_000) {
            val queries = mutableListOf<String>()
            var sentText = ""
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    get("/api/claude/info") {
                        queries += call.request.queryParameters.entries().sortedBy { it.key }.joinToString("&") { "${it.key}=${it.value.joinToString()}" }
                        call.respondText(
                            """{"success":true,"info":{"commands":[
                              {"name":"/compact","description":"Compact history","builtin":true},
                              {"name":"plugin:deploy","description":"Deploy plugin","builtin":false,"argument_hint":"env"},
                              {"name":"old","description":"(removed) old","builtin":true}
                            ],"skills":[
                              {"name":"lint","description":"Run lint"}
                            ]}}""",
                            ContentType.Application.Json,
                        )
                    }
                    webSocket("/api/claude/session") {
                        send(Frame.Text("""{"type":"bridge_state","event":"attached"}"""))
                        sentText = (incoming.receive() as Frame.Text).readText()
                        send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"type":"system","subtype":"local_command","content":"<local-command-stderr>Need auth</local-command-stderr>"}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"type":"system","subtype":"compact_boundary"}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":3,"data":{"type":"result","is_error":false}}"""))
                    }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val driver = ClaudeDriver(client)
                    val list = driver.listSlashCommands(ep, "/ws/c", forceRefresh = true)
                    assertEquals("cwd=/ws/c&refresh=1", queries.single())
                    assertEquals(listOf("compact", "plugin:deploy", "lint"), list.map { it.name })
                    assertEquals(AgentSlashKind.Command, list[0].kind)
                    assertEquals(AgentSlashKind.Skill, list[1].kind)
                    assertEquals("env", list[1].argumentHint)
                    assertEquals(AgentSlashKind.Skill, list[2].kind)

                    val listener = RecordingListener()
                    driver.runTurn(ep, TurnRequest("00000000-0000-4000-8000-000000000002", "/ws/c", "/lint app/", slashCommand = list[2], slashArgs = "app/"), listener)
                    assertNull(listener.error)
                    assertTrue(sentText.contains("\"text\":\"/lint app/\""))
                    assertFalse(sentText.contains("<icode_capabilities>"))
                    assertEquals("Need auth", listener.finalText)
                }
            } finally { server.stop(100, 500) }
        }
    }

    @Test fun `Codex executes compact wait, review, plan empty args, skill input, and stop via native RPC`() = runBlocking {
        withTimeout(15_000) {
            val rpcBodies = mutableListOf<String>()
            var mode = "compact"
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    post("/api/codex/rpc") {
                        val body = call.receiveText()
                        rpcBodies += body
                        when {
                            "\"skills/list\"" in body -> call.respondText("""{"success":true,"result":{"data":[{"skills":[{"name":"audit","description":"Audit","path":"/skills/audit/SKILL.md","enabled":"true"}]}]}}""", ContentType.Application.Json)
                            else -> call.respondText("""{"success":true,"result":{"turn":{"id":"t-$mode"}}}""", ContentType.Application.Json)
                        }
                    }
                    webSocket("/api/codex/ws") {
                        send(Frame.Text("""{"type":"bridge_state","event":"attached"}"""))
                        delay(80)
                        when (mode) {
                            "compact" -> send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"method":"thread/compacted","params":{"threadId":"thr-1"}}}"""))
                            else -> {
                                send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"method":"item/agentMessage/delta","params":{"threadId":"thr-1","delta":"ok-$mode"}}}"""))
                                send(Frame.Text("""{"type":"bridge_line","seq":3,"data":{"method":"turn/completed","params":{"threadId":"thr-1","turn":{"id":"t-$mode","status":"completed"}}}}"""))
                            }
                        }
                        delay(300)
                    }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val driver = CodexDriver(client)
                    val cmds = driver.listSlashCommands(ep, "/ws/x")
                    val compact = cmds.first { it.name == "compact" }
                    val review = cmds.first { it.name == "review" }
                    val plan = cmds.first { it.name == "plan" }
                    val stop = cmds.first { it.name == "stop" }
                    val skill = cmds.first { it.name == "audit" }

                    mode = "compact"
                    val cL = RecordingListener()
                    driver.runTurn(ep, TurnRequest("thr-1", "/ws/x", "/compact", slashCommand = compact), cL)
                    assertNull(cL.error)
                    assertEquals("Conversation compacted.", cL.finalText)
                    assertTrue(rpcBodies.any { "thread/compact/start" in it })

                    mode = "review"
                    val rL = RecordingListener()
                    driver.runTurn(ep, TurnRequest("thr-1", "/ws/x", "/review security", slashCommand = review, slashArgs = "security"), rL)
                    assertEquals("ok-review", rL.finalText)
                    assertTrue(rpcBodies.any { "review/start" in it && "\"instructions\":\"security\"" in it })

                    mode = "plan"
                    val pL = RecordingListener()
                    driver.runTurn(ep, TurnRequest("thr-1", "/ws/x", "/plan", slashCommand = plan, slashArgs = ""), pL)
                    assertEquals("ok-plan", pL.finalText)
                    assertTrue(rpcBodies.any { "turn/start" in it && "readOnly" in it && "Create a step-by-step plan" in it })

                    mode = "text"
                    rpcBodies.clear()
                    driver.runTurn(ep, TurnRequest("thr-1", "/ws/x", "Describe this", noTools = true), RecordingListener())
                    assertTrue("an answer in text alone can write nothing", rpcBodies.any { "turn/start" in it && "readOnly" in it && "Describe this" in it })

                    mode = "skill"
                    val sL = RecordingListener()
                    driver.runTurn(ep, TurnRequest("thr-1", "/ws/x", "/audit check auth", slashCommand = skill, slashArgs = "check auth"), sL)
                    assertEquals("ok-skill", sL.finalText)
                    assertTrue(rpcBodies.any { "\"type\":\"skill\"" in it && "\"text\":\"check auth\"" in it && "\"path\":\"/skills/audit/SKILL.md\"" in it })

                    val stL = RecordingListener()
                    driver.runTurn(ep, TurnRequest("thr-1", "/ws/x", "/stop", slashCommand = stop), stL)
                    assertTrue(rpcBodies.any { "turn/interrupt" in it })
                }
            } finally { server.stop(100, 500) }
        }
    }

    @Test fun `DSH discovers dynamic commands and skills, falls back safely, executes Cordis and SDK commands`() = runBlocking {
        withTimeout(15_000) {
            var failCatalog = false
            var directBody = ""
            val rpcPrompts = mutableListOf<String>()
            var wsMode = "command"
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    get("/api/dsh/commands") {
                        if (failCatalog) call.respondText("""{"success":false,"error":"offline"}""", ContentType.Application.Json)
                        else call.respondText(
                            """{"success":true,"commands":[{"name":"compact","description":"Compact"},{"name":"feedback","description":"Send feedback","argumentHint":"<text>"}],"skills":[{"name":"lint-check","description":"Run lint"}]}""",
                            ContentType.Application.Json,
                        )
                    }
                    post("/api/dsh/command") {
                        directBody = call.receiveText()
                        call.respondText("""{"success":true,"execution":{"result":{"kind":"success","text":"Feedback logged"}}}""", ContentType.Application.Json)
                    }
                    post("/api/dsh/approvals") { call.respondText("""{"success":true}""", ContentType.Application.Json) }
                    post("/api/dsh/rpc") {
                        rpcPrompts += call.receiveText()
                        if (wsMode == "command") call.respondText("""{"success":true,"result":{"kind":"command","execution":{"result":{"kind":"success"}}}}""", ContentType.Application.Json)
                        else call.respondText("""{"success":true,"result":{"kind":"prompt"}}""", ContentType.Application.Json)
                    }
                    webSocket("/api/dsh/ws") {
                        delay(80)
                        when (wsMode) {
                            "command" -> send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"method":"session.query.completed","params":{"sessionId":"dsh-1","commandId":"c1","finishReason":"completed","finalResponse":"Compacted 4 items"}}}"""))
                            "skill" -> {
                                send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"method":"session.event","params":{"sessionId":"dsh-2","event":{"type":"assistant/message","data":{"text":"Lint ok"}}}}}"""))
                                send(Frame.Text("""{"type":"bridge_line","seq":3,"data":{"method":"session.event","params":{"sessionId":"dsh-2","event":{"type":"turn/end","data":{"reason":{"kind":"completed"}}}}}}"""))
                            }
                            else -> {
                                send(Frame.Text("""{"type":"bridge_line","seq":4,"data":{"method":"session.event","params":{"sessionId":"dsh-3","event":{"type":"assistant/message","data":{"text":"Normal prompt reply"}}}}}"""))
                                send(Frame.Text("""{"type":"bridge_line","seq":5,"data":{"method":"session.event","params":{"sessionId":"dsh-3","event":{"type":"turn/end","data":{"reason":{"kind":"completed"}}}}}}"""))
                            }
                        }
                        delay(200)
                    }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val driver = DshDriver(client)
                    val list = driver.listSlashCommands(ep, "/ws/d")
                    assertEquals(listOf("compact", "feedback", "lint-check"), list.map { it.name })
                    assertEquals(AgentSlashKind.Skill, list[2].kind)

                    // Direct Cordis command
                    val directL = RecordingListener()
                    driver.runTurn(ep, TurnRequest("dsh-1", "/ws/d", "/feedback great", slashCommand = list[1], slashArgs = "great"), directL)
                    assertNull(directL.error)
                    assertEquals("Feedback logged", directL.finalText)
                    assertTrue(directBody.contains("\"line\":\"/feedback great\""))

                    // SDK session/query command settles on session.query.completed without hanging
                    val sdkL = RecordingListener()
                    driver.runTurn(ep, TurnRequest("dsh-1", "/ws/d", "/compact", slashCommand = list[0]), sdkL)
                    assertNull(sdkL.error)
                    assertEquals("Compacted 4 items", sdkL.finalText)
                    assertTrue(rpcPrompts.last().contains("\"text\":\"/compact\"") && rpcPrompts.last().contains("\"sessionId\":\"dsh-1\""))

                    // Skill execution sends clean /lint-check src/ gesture to exact session and completes on turn/end
                    wsMode = "skill"
                    val skillInv = SlashCommandRules.parseInvocation("/lint-check src/", list) as SlashInvocation.Agent
                    val skillPrompt = AgentExecutionPolicy.composePrompt("/lint-check src/", emptyList(), true, AgentPolicy(), listOf(FakeSuperpower("phone_screen")), skillInv)
                    val skillL = RecordingListener()
                    driver.runTurn(ep, TurnRequest("dsh-2", "/ws/d", skillPrompt, slashCommand = skillInv.command, slashArgs = skillInv.args), skillL)
                    assertNull(skillL.error)
                    assertEquals("Lint ok", skillL.finalText)
                    assertTrue(rpcPrompts.last().contains("\"text\":\"/lint-check src/\"") && rpcPrompts.last().contains("\"sessionId\":\"dsh-2\""))
                    assertFalse(rpcPrompts.last().contains("<icode_capabilities>"))

                    // Unknown command stays ordinary chat text targeting exact session
                    wsMode = "unknown"
                    assertEquals(SlashInvocation.None, SlashCommandRules.parseInvocation("/nonexistent arg", list))
                    val unkL = RecordingListener()
                    driver.runTurn(ep, TurnRequest("dsh-3", "/ws/d", "/nonexistent arg"), unkL)
                    assertNull(unkL.error)
                    assertEquals("Normal prompt reply", unkL.finalText)
                    assertTrue(rpcPrompts.last().contains("\"text\":\"/nonexistent arg\"") && rpcPrompts.last().contains("\"sessionId\":\"dsh-3\""))

                    // Fallback catalog when runtime offline
                    failCatalog = true
                    assertEquals(listOf("compact", "plan", "goal"), driver.listSlashCommands(ep, "/ws/d").map { it.name })
                }
            } finally { server.stop(100, 500) }
        }
    }

    @Test fun `Antigravity loads per-cwd commands, pushes live available_commands_update, and keeps plan prefix`() = runBlocking {
        withTimeout(15_000) {
            val queries = mutableListOf<String>()
            var promptBody = ""
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                install(WebSockets)
                routing {
                    get("/api/agy/commands") {
                        val cwd = call.request.queryParameters["cwd"].orEmpty()
                        val refresh = call.request.queryParameters["refresh"].orEmpty()
                        queries += "$cwd|$refresh"
                        call.respondText("""{"success":true,"commands":[{"name":"plan","description":"Plan"},{"name":"usage","description":"Show quota"},{"name":"ws-skill","description":"Skill","kind":"skill"}]}""", ContentType.Application.Json)
                    }
                    post("/api/agy/rpc") {
                        val body = call.receiveText()
                        if ("session/prompt" in body) promptBody = body
                        call.respondText("""{"success":true,"seq":1,"result":{"stopReason":"end_turn"}}""", ContentType.Application.Json)
                    }
                    webSocket("/api/agy/ws") {
                        send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"method":"session/update","params":{"sessionId":"s-1","update":{"sessionUpdate":"available_commands_update","availableCommands":[{"name":"plan","description":"Plan"},{"name":"fresh-cmd","description":"Added dynamically"}]}}}}"""))
                        delay(200)
                    }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val driver = AntigravityDriver(client)
                    val list = driver.listSlashCommands(ep, "/ws/a", forceRefresh = true)
                    assertEquals(listOf("/ws/a|1"), queries)
                    assertEquals(listOf("plan", "usage", "ws-skill", "stop"), list.map { it.name })
                    assertEquals(AgentSlashKind.Skill, list[2].kind)

                    val listener = RecordingListener()
                    driver.runTurn(ep, TurnRequest("s-1", "/ws/a", "/plan build login", slashCommand = list[0], slashArgs = "build login"), listener)
                    assertNull(listener.error)
                    assertTrue(promptBody.contains("\"text\":\"/plan build login\""))
                    assertEquals(1, listener.slashUpdates.size)
                    assertTrue(listener.slashUpdates.single().any { it.name == "fresh-cmd" })
                    assertTrue(listener.slashUpdates.single().any { it.name == "stop" })
                }
            } finally { server.stop(100, 500) }
        }
    }

    @Test fun `AgentCatalogLoader isolates per-agent and per-workspace slash caches and updates live reactively`() = runBlocking {
        val dirA = "/ws/a"
        val dirB = "/ws/b"
        fun fakeDriver(agentKind: CodingAgentKind, byDir: Map<String, List<AgentSlashCommand>>) = object : AgentSessionDriver {
            override val kind = agentKind
            override suspend fun listModels(endpoint: AgentdEndpoint, cwd: String) = listOf(dev.icode.mobile.domain.AgentModelOption("m1", "M1"))
            override suspend fun listModes(endpoint: AgentdEndpoint, cwd: String) = listOf(dev.icode.mobile.domain.AgentModeOption("build", "Build"))
            override suspend fun listSlashCommands(endpoint: AgentdEndpoint, cwd: String, forceRefresh: Boolean) = byDir[cwd].orEmpty()
            override suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?) = "s1"
            override suspend fun runTurn(endpoint: AgentdEndpoint, request: TurnRequest, listener: AgentTurnListener) = Unit
            override suspend fun abortTurn(endpoint: AgentdEndpoint, sessionId: String) = Unit
        }
        val agyDriver = fakeDriver(CodingAgentKind.Antigravity, mapOf(
            dirA to listOf(AgentSlashCommand("alpha", kind = AgentSlashKind.Command)),
            dirB to listOf(AgentSlashCommand("beta", kind = AgentSlashKind.Skill)),
        ))
        val ocDriver = fakeDriver(CodingAgentKind.OpenCode, mapOf(
            dirA to listOf(AgentSlashCommand("oc-a", kind = AgentSlashKind.Command)),
            dirB to listOf(AgentSlashCommand("oc-b", kind = AgentSlashKind.Skill)),
        ))
        val folder = java.nio.file.Files.createTempDirectory("ledger-").toFile()
        var state = CodingAgentsState(activeAgent = CodingAgentKind.Antigravity)
        val loader = AgentCatalogLoader(
            mapOf(CodingAgentKind.Antigravity to agyDriver, CodingAgentKind.OpenCode to ocDriver),
            AgentSessionLedger(File(folder, "ledger.json")),
            { state },
            start = { _, _ -> },
        ) { fn -> state = fn(state) }
        val ep = AgentdEndpoint(1, "tok")

        loader.load(ep, CodingAgentKind.Antigravity, dirA, workspaceKey = "hostA")
        loader.load(ep, CodingAgentKind.OpenCode, dirA, workspaceKey = "hostA")
        assertEquals(listOf("alpha"), state.slashCommands[CodingAgentKind.Antigravity]?.map { it.name })
        assertEquals(listOf("oc-a"), state.slashCommands[CodingAgentKind.OpenCode]?.map { it.name })

        // Switching to uncached workspace clears stale commands immediately per agent
        loader.onWorkspaceChanged(CodingAgentKind.Antigravity, dirB, "hostB")
        loader.onWorkspaceChanged(CodingAgentKind.OpenCode, dirB, "hostB")
        assertNull(state.slashCommands[CodingAgentKind.Antigravity])
        assertNull(state.slashCommands[CodingAgentKind.OpenCode])
        assertTrue(loader.needsWorkspaceReload(CodingAgentKind.Antigravity, dirB, "hostB"))

        loader.load(ep, CodingAgentKind.Antigravity, dirB, workspaceKey = "hostB")
        loader.load(ep, CodingAgentKind.OpenCode, dirB, workspaceKey = "hostB")
        assertEquals(listOf("beta"), state.slashCommands[CodingAgentKind.Antigravity]?.map { it.name })
        assertEquals(listOf("oc-b"), state.slashCommands[CodingAgentKind.OpenCode]?.map { it.name })

        // Switching back restores cached workspace A for each agent without clobbering the other
        loader.onWorkspaceChanged(CodingAgentKind.Antigravity, dirA, "hostA")
        assertEquals(listOf("alpha"), state.slashCommands[CodingAgentKind.Antigravity]?.map { it.name })
        assertEquals(listOf("oc-b"), state.slashCommands[CodingAgentKind.OpenCode]?.map { it.name })
        loader.onWorkspaceChanged(CodingAgentKind.OpenCode, dirA, "hostA")
        assertEquals(listOf("oc-a"), state.slashCommands[CodingAgentKind.OpenCode]?.map { it.name })

        // Live mid-turn update for active workspace pushes straight to state; inactive workspace only updates cache
        loader.updateSlashCommands(CodingAgentKind.Antigravity, dirA, "hostA", listOf(AgentSlashCommand("alpha-live"))) { "hostA" }
        assertEquals(listOf("alpha-live"), state.slashCommands[CodingAgentKind.Antigravity]?.map { it.name })
        loader.updateSlashCommands(CodingAgentKind.Antigravity, dirB, "hostB", listOf(AgentSlashCommand("beta-live"))) { "hostA" }
        assertEquals(listOf("alpha-live"), state.slashCommands[CodingAgentKind.Antigravity]?.map { it.name })
        loader.onWorkspaceChanged(CodingAgentKind.Antigravity, dirB, "hostB")
        assertEquals(listOf("beta-live"), state.slashCommands[CodingAgentKind.Antigravity]?.map { it.name })
        folder.deleteRecursively()
        Unit
    }

    @Test fun `tryRunAppSlashCommand never falls back to local compact for external agents or overrides native commands`() {
        val ran = mutableListOf<String>()
        val emptyExternal = CodingAgentsState(activeAgent = CodingAgentKind.Codex)
        assertFalse(tryRunAppSlashCommand("/compact", hasAttachments = false, emptyExternal, hasWorkspace = true) { ran += it })
        assertTrue(ran.isEmpty())

        val builtIn = CodingAgentsState(activeAgent = null)
        assertTrue(tryRunAppSlashCommand("/compact", hasAttachments = false, builtIn, hasWorkspace = false) { ran += it })
        assertEquals(listOf("compact"), ran)

        ran.clear()
        val nativeModel = CodingAgentsState(
            activeAgent = CodingAgentKind.Claude,
            slashCommands = mapOf(CodingAgentKind.Claude to listOf(AgentSlashCommand("model", "Native model", kind = AgentSlashKind.Command))),
        )
        assertFalse(tryRunAppSlashCommand("/model", hasAttachments = false, nativeModel, hasWorkspace = true) { ran += it })
        assertTrue(ran.isEmpty())
    }
}
