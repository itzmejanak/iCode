package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentRunningCommand
import dev.icode.mobile.domain.AgentSlashCommand
import dev.icode.mobile.domain.AgentSlashKind
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.CodingAgentKind
import io.ktor.http.ContentType
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class AgentdClientAndDriversTest {
    private class RecordingListener : AgentTurnListener {
        var reasoning = ""
        var text = ""
        var finalText = ""
        var finalReasoning = ""
        var error: String? = null
        val calls = mutableListOf<AssistantCall>()
        val results = mutableListOf<AssistantResult>()
        val approvals = mutableListOf<AgentPendingAction>()
        override fun onReasoningDelta(full: String) { reasoning = full }
        override fun onTextDelta(full: String) { text = full }
        override fun onStep(summary: String) = Unit
        override fun onToolCall(call: AssistantCall) { calls += call }
        override fun onToolResult(result: AssistantResult) { results += result }
        override fun onApprovalNeeded(action: AgentPendingAction) { approvals += action }
        override fun onRunningCommands(commands: List<AgentRunningCommand>) = Unit
        override fun onComplete(finalText: String, reasoning: String) { this.finalText = finalText; this.finalReasoning = reasoning }
        override fun onError(message: String) { error = message }
    }

    private fun resolveGo(): File? {
        val candidates = System.getenv("PATH")?.split(File.pathSeparator).orEmpty().map { File(it, "go") } +
            listOf(File(System.getProperty("user.home"), ".local/go/bin/go"), File("/usr/local/go/bin/go"))
        return candidates.firstOrNull { it.isFile && it.canExecute() }
    }

    @Test fun `AgentdClient talks to real agentd binary and enforces bearer auth`() = runBlocking {
        withTimeout(15_000) {
        val go = resolveGo()
        assumeTrue("Go toolchain not available on host", go != null)
        val agentdDir = listOf(File("agentd"), File("../agentd")).firstOrNull { File(it, "go.mod").isFile }
        assumeTrue("agentd module directory not found", agentdDir != null)

        val tempDir = Files.createTempDirectory("agentd-it").toFile()
        val bin = File(tempDir, "icode-agentd")
        val home = File(tempDir, "home").apply { mkdirs() }
        val workspace = File(tempDir, "ws").apply { mkdirs() }
        var proc: Process? = null
        try {
            val build = ProcessBuilder(go!!.absolutePath, "build", "-o", bin.absolutePath, ".")
                .directory(agentdDir).redirectErrorStream(true).start()
            assertEquals("go build failed: ${build.inputStream.bufferedReader().readText()}", 0, build.waitFor())

            val token = "it-secret-token-abcdef012345"
            proc = ProcessBuilder(bin.absolutePath, "--bind", "127.0.0.1", "--port", "0", "--home", home.absolutePath, "--workspace", workspace.absolutePath)
                .apply {
                    environment()["ICODE_AGENTD_TOKEN"] = token
                    environment()["PATH"] = ""
                    environment()["HOME"] = home.absolutePath
                }
                .start()
            val readyLine = proc.inputStream.bufferedReader().readLine().orEmpty()
            val port = AgentdHost.parseReadyPort(readyLine) ?: error("unexpected ready line: $readyLine")
            val endpoint = AgentdEndpoint(port, token)

            AgentdClient().use { client ->
                val mgmt = AgentdManagement(client)
                assertTrue(client.health(endpoint))
                val statuses = mgmt.fetchAllStatuses(endpoint)
                assertEquals(CodingAgentKind.entries.toSet(), statuses.keys)
                assertTrue(mgmt.fetchAttention(endpoint).isEmpty())

                val badResult = runCatching { client.getJson(AgentdEndpoint(port, "wrong-token"), "/api/attention") }
                assertTrue(badResult.exceptionOrNull() is AgentdHttpException)
                assertEquals(401, (badResult.exceptionOrNull() as AgentdHttpException).statusCode)
            }
        } finally {
            proc?.destroy()
            proc?.waitFor(2, TimeUnit.SECONDS)
            proc?.destroyForcibly()
            tempDir.deleteRecursively()
        }
        }
    }

    @Test fun `OpenCodeDriver speaks v2 prefixed IDs, model agent command skill endpoints, and SSE`() = runBlocking {
        withTimeout(15_000) {
        var sessionBody = ""
        var modelBody = ""
        var agentBody = ""
        var promptBody = ""
        var cmdBody = ""
        var killedPath = ""
        var activeSid = "ses_test1"
        // The server answers once it was asked, not after a while: a slow computer asks later.
        val asked = Channel<Unit>(Channel.UNLIMITED)
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                get("/api/opencode/x/provider") {
                    call.respondText("""{"data":[{"id":"anthropic","name":"Anthropic"}]}""", ContentType.Application.Json)
                }
                get("/api/opencode/x/model/default") {
                    call.respondText("""{"data":{"providerID":"anthropic","id":"claude-sonnet-4"}}""", ContentType.Application.Json)
                }
                get("/api/opencode/x/model") {
                    call.respondText("""{"data":[{"providerID":"anthropic","id":"claude-sonnet-4","name":"Sonnet 4","variants":[{"id":"high"}],"capabilities":{"input":["text","image"],"reasoning":true},"limit":{"context":200000}}]}""", ContentType.Application.Json)
                }
                get("/api/opencode/x/agent") {
                    call.respondText("""{"data":[{"id":"build","name":"Build","description":"Edit files"},{"id":"plan","name":"Plan","description":"Read only"},{"id":"explore","name":"Explore","mode":"subagent"}]}""", ContentType.Application.Json)
                }
                get("/api/opencode/x/command") {
                    call.respondText("""{"data":[{"name":"init","description":"Create AGENTS.md"}]}""", ContentType.Application.Json)
                }
                get("/api/opencode/x/skill") {
                    call.respondText("""{"data":[{"id":"refactor","description":"Refactor code\nExtra line"}]}""", ContentType.Application.Json)
                }
                post("/api/opencode/x/session") {
                    sessionBody = call.receiveText()
                    call.respondText("""{"success":true}""", ContentType.Application.Json)
                }
                post("/api/opencode/x/session/{id}/model") {
                    modelBody = call.receiveText()
                    call.respondText("""{"success":true}""", ContentType.Application.Json)
                }
                post("/api/opencode/x/session/{id}/agent") {
                    agentBody = call.receiveText()
                    call.respondText("""{"success":true}""", ContentType.Application.Json)
                }
                post("/api/opencode/x/session/{id}/prompt") {
                    promptBody = call.receiveText()
                    call.respondText("""{"success":true}""", ContentType.Application.Json)
                    asked.send(Unit)
                }
                post("/api/opencode/x/session/{id}/command") {
                    cmdBody = call.receiveText()
                    call.respondText("""{"success":true}""", ContentType.Application.Json)
                    asked.send(Unit)
                }
                delete("/api/opencode/x/shell/{cmdId}") {
                    killedPath = "/api/opencode/x/shell/${call.parameters["cmdId"]}"
                    call.respondText("""{"success":true}""", ContentType.Application.Json)
                }
                get("/api/opencode/x/event") {
                    call.respondTextWriter(ContentType.Text.EventStream) {
                        write(": open\n\n"); flush()
                        asked.receive()
                        write("data: {\"type\":\"session.reasoning.delta\",\"data\":{\"sessionID\":\"$activeSid\",\"ordinal\":0,\"delta\":\"Plan\"}}\n\n"); flush()
                        write("data: {\"type\":\"session.text.delta\",\"data\":{\"sessionID\":\"$activeSid\",\"ordinal\":0,\"delta\":\"Hello \"}}\n\n"); flush()
                        write("data: {\"type\":\"session.text.delta\",\"data\":{\"sessionID\":\"$activeSid\",\"ordinal\":0,\"delta\":\"world\"}}\n\n"); flush()
                        write("data: {\"type\":\"session.idle\",\"data\":{\"sessionID\":\"$activeSid\"}}\n\n"); flush()
                    }
                }
            }
        }.start(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val ep = AgentdEndpoint(port, "tok")
            AgentdClient().use { client ->
                val driver = OpenCodeDriver(client)
                val models = driver.listModels(ep, "/workspace")
                assertEquals(1, models.size)
                assertEquals("anthropic/claude-sonnet-4", models.first().id)
                assertEquals("Anthropic", models.first().provider)
                assertTrue(models.first().isDefault && models.first().reasoning && models.first().images)

                val modes = driver.listModes(ep, "/workspace")
                assertEquals(listOf("build", "plan"), modes.map { it.id })

                val slash = driver.listSlashCommands(ep, "/workspace")
                assertEquals(listOf("init", "refactor"), slash.map { it.name })
                assertEquals(AgentSlashKind.Skill, slash[1].kind)

                val sid = driver.ensureSession(ep, "/workspace", "non-prefixed-uuid")
                assertTrue("expected ses_ prefix, got $sid", sid.startsWith("ses_"))
                assertTrue(sessionBody.contains("\"id\":\"$sid\""))
                assertEquals(sid, driver.ensureSession(ep, "/workspace", sid))

                activeSid = sid
                val listener = RecordingListener()
                driver.runTurn(ep, TurnRequest(sid, "/workspace", "Hi", "anthropic/claude-sonnet-4", mode = "plan", effort = "high", slashCommand = slash[1]), listener)
                assertEquals(null, listener.error)
                assertTrue("unexpected modelBody: $modelBody", modelBody.contains("\"id\":\"claude-sonnet-4\"") && modelBody.contains("\"providerID\":\"anthropic\"") && modelBody.contains("\"variant\":\"high\""))
                assertTrue(agentBody.contains("\"agent\":\"plan\""))
                assertTrue(promptBody.contains("\"id\":\"msg_") && promptBody.contains("\"skills\":[{\"id\":\"refactor\"}]"))
                assertEquals("Plan", listener.finalReasoning)
                assertEquals("Hello world", listener.finalText)

                val cmdListener = RecordingListener()
                driver.runTurn(ep, TurnRequest(sid, "/workspace", "/init now", slashCommand = slash[0], slashArgs = "now"), cmdListener)
                assertTrue(cmdBody.contains("\"name\":\"init\"") && cmdBody.contains("\"text\":\"now\""))

                assertTrue(driver.killCommand(ep, sid, "sh-42"))
                assertEquals("/api/opencode/x/shell/sh-42", killedPath)
            }
        } finally { server.stop(100, 500) }
        }
    }

    @Test fun `CodexDriver unwraps bridge_state and bridge_line envelopes and reports failed turns`() = runBlocking {
        withTimeout(15_000) {
        var failTurn = false
        val asked = Channel<Unit>(Channel.UNLIMITED)
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            install(WebSockets)
            routing {
                post("/api/codex/rpc") {
                    val body = call.receiveText()
                    when {
                        "\"model/list\"" in body -> call.respondText("""{"success":true,"result":{"data":[{"model":"o4-mini","displayName":"o4-mini","supportedReasoningEfforts":[{"reasoningEffort":"high"}],"contextWindow":200000},{"model":"secret","hidden":true}]}}""", ContentType.Application.Json)
                        "\"skills/list\"" in body -> call.respondText("""{"success":true,"result":{"data":[{"skills":[{"name":"lint","description":"Run lint","path":"/skills/lint","enabled":"true"}]}]}}""", ContentType.Application.Json)
                        "\"thread/start\"" in body -> call.respondText("""{"success":true,"result":{"thread":{"id":"t-1"}}}""", ContentType.Application.Json)
                        "\"turn/start\"" in body -> {
                            call.respondText("""{"success":true,"result":{"turn":{"id":"u-1"}}}""", ContentType.Application.Json)
                            asked.send(Unit)
                        }
                        else -> call.respondText("""{"success":true}""", ContentType.Application.Json)
                    }
                }
                webSocket("/api/codex/ws") {
                    send(Frame.Text("""{"type":"bridge_state","event":"attached","state":{"running":true,"next_seq":1,"pending":[]}}"""))
                    asked.receive()
                    if (failTurn) {
                        send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"method":"error","params":{"threadId":"t-1","willRetry":false,"error":{"message":"Quota exceeded"}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":3,"data":{"method":"turn/completed","params":{"threadId":"t-1","turn":{"id":"u-1","status":"failed"}}}}"""))
                    } else {
                        send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"method":"turn/started","params":{"threadId":"t-1","turn":{"id":"u-1"}}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"method":"item/reasoning/summaryTextDelta","params":{"threadId":"t-1","delta":"Think"}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":3,"data":{"method":"item/agentMessage/delta","params":{"threadId":"t-1","delta":"Done!"}}}"""))
                        send(Frame.Text("""{"type":"bridge_line","seq":4,"data":{"method":"turn/completed","params":{"threadId":"t-1","turn":{"id":"u-1","status":"completed"}}}}"""))
                    }
                    delay(100)
                }
            }
        }.start(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val ep = AgentdEndpoint(port, "tok")
            AgentdClient().use { client ->
                val driver = CodexDriver(client)
                assertEquals(listOf("o4-mini"), driver.listModels(ep, "/workspace").map { it.id })
                assertTrue(driver.listSlashCommands(ep, "/workspace").any { it.name == "lint" && it.kind == AgentSlashKind.Skill })
                assertEquals("t-1", driver.ensureSession(ep, "/workspace", null))
                val listener = RecordingListener()
                driver.runTurn(ep, TurnRequest("t-1", "/workspace", "Go", "o4-mini"), listener)
                assertEquals(null, listener.error)
                assertEquals("Think", listener.finalReasoning)
                assertEquals("Done!", listener.finalText)

                failTurn = true
                val errListener = RecordingListener()
                driver.runTurn(ep, TurnRequest("t-1", "/workspace", "Go", "o4-mini"), errListener)
                assertEquals("Quota exceeded", errListener.error)
            }
        } finally { server.stop(100, 500) }
        }
    }

    @Test fun `ClaudeDriver unwraps bridge_state and bridge_line NDJSON events over WebSocket`() = runBlocking {
        withTimeout(15_000) {
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            install(WebSockets)
            routing {
                get("/api/claude/info") {
                    call.respondText("""{"success":true,"info":{"models":[{"value":"claude-sonnet-4","displayName":"Claude Sonnet 4","supportedEffortLevels":["medium","high"]}],"commands":[{"name":"compact","description":"Summarize chat"}]}}""", ContentType.Application.Json)
                }
                webSocket("/api/claude/session") {
                    send(Frame.Text("""{"type":"bridge_state","event":"attached","state":{"live":false,"next_seq":1}}"""))
                    val promptFrame = (incoming.receive() as Frame.Text).readText()
                    assertTrue(promptFrame.contains("\"type\":\"user\""))
                    send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"Check "}}}}"""))
                    send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"type":"assistant","message":{"content":[{"type":"tool_use","id":"c1","name":"Bash","input":{"command":"ls"}}]}}}"""))
                    send(Frame.Text("""{"type":"bridge_line","seq":3,"data":{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"c1","content":"a.kt"}]}}}"""))
                    send(Frame.Text("""{"type":"bridge_line","seq":4,"data":{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"text_delta","text":"All set."}}}}"""))
                    send(Frame.Text("""{"type":"bridge_line","seq":5,"data":{"type":"result","is_error":false}}"""))
                }
            }
        }.start(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val ep = AgentdEndpoint(port, "tok")
            AgentdClient().use { client ->
                val driver = ClaudeDriver(client)
                assertEquals("claude-sonnet-4", driver.listModels(ep, "/workspace").single().id)
                assertEquals("compact", driver.listSlashCommands(ep, "/workspace").single().name)
                assertEquals(listOf("build", "plan"), driver.listModes(ep, "/workspace").map { it.id })
                val listener = RecordingListener()
                driver.runTurn(ep, TurnRequest("00000000-0000-4000-8000-000000000001", "/workspace", "List", "claude-sonnet-4"), listener)
                assertEquals(null, listener.error)
                assertEquals("All set.", listener.finalText)
                assertEquals(1, listener.calls.size)
                assertEquals("a.kt", listener.results.single().output)
            }
        } finally { server.stop(100, 500) }
        }
    }

    @Test fun `DshDriver lists models, unwraps bridge_live and bridge_line events, and kills jobs`() = runBlocking {
        withTimeout(15_000) {
        var killedJob = ""
        var dshModelQuery = ""
        val asked = Channel<Unit>(Channel.UNLIMITED)
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            install(WebSockets)
            routing {
                get("/api/dsh/models") {
                    dshModelQuery = call.request.queryParameters["start"].orEmpty()
                    call.respondText("""{"success":true,"models":[{"id":"deepseek-reasoner","name":"R1","provider":"deepseek","efforts":["high"]}]}""", ContentType.Application.Json)
                }
                post("/api/dsh/rpc") {
                    call.respondText("""{"success":true,"result":{"kind":"turn"}}""", ContentType.Application.Json)
                    asked.send(Unit)
                }
                post("/api/dsh/kill-job") {
                    killedJob = call.receiveText()
                    call.respondText("""{"success":true}""", ContentType.Application.Json)
                }
                webSocket("/api/dsh/ws") {
                    send(Frame.Text("""{"type":"bridge_state","event":"attached","state":{"running":true,"next_seq":1}}"""))
                    asked.receive()
                    send(Frame.Text("""{"type":"bridge_live","data":{"params":{"items":[{"sessionId":"d-1","type":"text","text":"Hi "}]}}}"""))
                    send(Frame.Text("""{"type":"bridge_line","seq":1,"data":{"method":"session.event","params":{"sessionId":"d-1","event":{"type":"assistant/delta","data":{"delta":"from DSH"}}}}}"""))
                    send(Frame.Text("""{"type":"bridge_line","seq":2,"data":{"method":"session.event","params":{"sessionId":"d-1","event":{"type":"turn/end","data":{}}}}}"""))
                    delay(100)
                }
            }
        }.start(wait = false)
        try {
            val port = server.engine.resolvedConnectors().first().port
            val ep = AgentdEndpoint(port, "tok")
            AgentdClient().use { client ->
                val driver = DshDriver(client)
                assertEquals("deepseek/deepseek-reasoner", driver.listModels(ep, "/workspace").single().id)
                assertEquals("1", dshModelQuery)
                val listener = RecordingListener()
                driver.runTurn(ep, TurnRequest("d-1", "/workspace", "Hi"), listener)
                assertEquals(null, listener.error)
                assertEquals("Hi from DSH", listener.finalText)
                assertTrue(driver.killCommand(ep, "d-1", "job-9"))
                assertTrue("job-9" in killedJob)
            }
        } finally { server.stop(100, 500) }
        }
    }
}
