package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantPicture
import dev.icode.mobile.data.assistant.AssistantProviderStore
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.assistant.StoredProvider
import dev.icode.mobile.data.assistant.StoredSettings
import dev.icode.mobile.domain.AgentInstallJob
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AgentQueuedMessage
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantAttachmentKind
import dev.icode.mobile.domain.AssistantChoice
import dev.icode.mobile.domain.AssistantEffort
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantModelSpec
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.BackgroundPlace
import dev.icode.mobile.domain.BackgroundWorkRules
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.DownloadKind
import dev.icode.mobile.domain.DownloadStatus
import dev.icode.mobile.domain.DownloadsRules
import dev.icode.mobile.domain.ModelChoice
import dev.icode.mobile.domain.paletteReadySnapshot
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentBackendHardeningTest {
    private class FakeTool(override val name: String, private val reply: String = "ok") : AssistantTool {
        override val description = "fake $name"
        override val parameters = listOf(AssistantParameter("arg", "input"))
        override val kind = AssistantToolKind.Read
        override fun summary(arguments: JSONObject) = name
        override suspend fun run(arguments: JSONObject) = "$reply:${arguments.optString("arg")}"
    }

    private class FakeProviderStore : AssistantProviderStore {
        private val list = listOf(
            StoredProvider("p-or", AssistantProviderKind.OpenRouter, "OpenRouter", null, true, listOf(AssistantModelSpec("anthropic/claude-sonnet-4", images = true, reasoning = true))),
            StoredProvider("p-oa", AssistantProviderKind.OpenAICompatible, "DeepSeek", "https://api.deepseek.com/v1", true, listOf(AssistantModelSpec("deepseek-chat"))),
        )
        override fun settings() = StoredSettings(providers = list)
        override fun saveProvider(id: String, kind: AssistantProviderKind, name: String, baseUrl: String?, key: String?, models: List<AssistantModelSpec>) = id
        override fun removeProvider(id: String) = Unit
        override fun choose(choice: AssistantChoice) = Unit
        override fun chooseCommitModel(choice: ModelChoice?) = Unit
        override fun chooseEffort(effort: AssistantEffort?) = Unit
        override fun chooseMode(mode: AssistantMode) = Unit
        override fun setPermission(permission: AssistantPermission) = Unit
        override fun connection(provider: String): AssistantConnection? = when (provider) {
            "p-or" -> AssistantConnection(AssistantProviderKind.OpenRouter, null, "sk-or-test")
            "p-oa" -> AssistantConnection(AssistantProviderKind.OpenAICompatible, "https://api.deepseek.com/v1", "sk-ds-test")
            else -> null
        }
    }

    @Test fun `a command is told as the user would type it, not with the shell Codex hands it to`() {
        fun told(command: String) = AgentEventParser.buildToolCall("c1", "commandExecution", buildJsonObject { put("command", command) }, "/workspace").run { summary to this.command }
        assertEquals("Run sleep 5 && echo hello" to "/bin/bash -lc 'sleep 5 && echo hello'", told("/bin/bash -lc 'sleep 5 && echo hello'"))
        assertEquals("Run date", told("/usr/bin/zsh -lc date").first)
        assertEquals("Run echo 'a b'", told("bash -lc \"echo 'a b'\"").first)
        assertEquals("a script stays what it is", "Run bash build.sh", told("bash build.sh").first)
        val listed = buildJsonObject { put("cmd", buildJsonArray { add(JsonPrimitive("git")); add(JsonPrimitive("status")) }) }
        assertEquals("git status", AgentEventParser.extractCommand(listed))
    }

    @Test fun `AgentEventParser normalizes paths, line changes, and install progress`() {
        assertEquals("src/App.kt", AgentEventParser.relativeFile("/workspace/src/App.kt", "/workspace"))
        assertNull(AgentEventParser.relativeFile("/etc/hosts", "/workspace"))

        val call = AgentEventParser.buildToolCall(
            id = "c1",
            tool = "Edit",
            input = buildJsonObject {
                put("file_path", "/workspace/app/Main.kt")
                put("old_string", "a\nb")
                put("new_string", "a\nc\nd")
            },
            cwd = "/workspace",
        )
        assertEquals("app/Main.kt", call.file)
        assertEquals("Edit app/Main.kt", call.summary)
        assertEquals(AssistantToolKind.Change, call.kind)

        val changes = AgentEventParser.extractLineChanges(
            buildJsonObject {
                put("old_string", "one\ntwo")
                put("new_string", "one\nthree\nfour")
            },
        )
        assertNotNull(changes)
        assertEquals(2, changes!!.added)
        assertEquals(1, changes.removed)

        val job = AgentEventParser.formatInstallJob(
            buildJsonObject {
                put("kind", "update")
                put("running", true)
                put("log", "Downloading release\n#### 62.5%\r")
            },
        )
        assertNotNull(job)
        assertEquals("Downloading release…", job!!.phase)
        assertEquals(0.625f, job.fraction!!, 0.001f)
    }

    @Test fun `AgentSessionLedger persists state, seq cursor, queue, and workspace moves`() {
        val dir = Files.createTempDirectory("agent-ledger-test").toFile()
        try {
            val file = File(dir, "agent-sessions.json")
            val ledger = AgentSessionLedger(file)
            ledger.setActiveAgent(CodingAgentKind.OpenCode)
            ledger.setModel(CodingAgentKind.OpenCode, "anthropic/claude-sonnet-4")
            ledger.setMode(CodingAgentKind.OpenCode, "Plan")
            ledger.setEffort(CodingAgentKind.OpenCode, "High")
            ledger.saveSession(CodingAgentKind.OpenCode, "/ws/a", "chat-1", "remote-99", 4L)
            ledger.updateSeq(CodingAgentKind.OpenCode, "/ws/a", "chat-1", 12L)
            ledger.setQueued("chat-1", listOf(AgentQueuedMessage("q1", "/ws/a", "chat-1", "Run tests")))

            ledger.workspaceMoved("/ws/a", "/ws/b")
            val reloaded = AgentSessionLedger(file)
            val snap = reloaded.snapshot()
            assertEquals(CodingAgentKind.OpenCode, snap.activeAgent)
            assertEquals("Plan", snap.selectedMode[CodingAgentKind.OpenCode])
            assertEquals("High", snap.selectedEffort[CodingAgentKind.OpenCode])
            assertEquals("remote-99", reloaded.sessionOf(CodingAgentKind.OpenCode, "/ws/b", "chat-1")?.remoteSessionId)
            assertEquals(12L, reloaded.sessionOf(CodingAgentKind.OpenCode, "/ws/b", "chat-1")?.lastSeq)
            assertEquals("/ws/b", snap.queued["chat-1"]?.single()?.workspace)

            reloaded.workspaceForgotten("/ws/b")
            assertNull(AgentSessionLedger(file).sessionOf(CodingAgentKind.OpenCode, "/ws/b", "chat-1"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `AgentMcpBridge enforces bearer auth, filters duplicates, executes bound tools, and updates Codex TOML`() = runBlocking {
        withTimeout(15_000) {
            val filtered = AgentMcpBridge.filterSuperpowerTools(listOf(FakeTool("read_file"), FakeTool("run_command"), FakeTool("list_files"), FakeTool("phone_tap")))
            assertEquals("list_files asks for the phone's folders", listOf("list_files", "phone_tap"), filtered.map { it.name })
            val prompt = AgentExecutionPolicy.composePrompt("hi", emptyList(), true, AgentPolicy(), filtered)
            assertTrue(prompt, "call `list_files` on it: iCode then asks the user for access" in prompt)

            val toml1 = AgentMcpBridge.upsertCodexToml("model = \"o4-mini\"\n", "http://127.0.0.1:4100/mcp", "tok-1")
            assertTrue("model = \"o4-mini\"" in toml1 && "tok-1" in toml1)
            val toml2 = AgentMcpBridge.upsertCodexToml(toml1, "http://127.0.0.1:4200/mcp", "tok-2")
            assertFalse("tok-1" in toml2)
            assertTrue("tok-2" in toml2 && "model = \"o4-mini\"" in toml2)

            AgentdClient().use { agentdClient ->
                val liveStep = AssistantStep()
                val picTool = object : AssistantTool {
                    override val name = "phone_look"
                    override val description = ""
                    override val parameters = emptyList<AssistantParameter>()
                    override val kind = AssistantToolKind.Read
                    override fun summary(arguments: JSONObject) = name
                    override suspend fun run(arguments: JSONObject): String {
                        liveStep.leave(AssistantPicture(byteArrayOf(1, 2, 3), "image/jpeg"))
                        if (arguments.has("refuse")) throw AssistantToolException("refused-text")
                        return "screen-text"
                    }
                }
                val bridge = AgentMcpBridge(agentdClient, { listOf(FakeTool("phone_tap", "tapped"), picTool) })
                try {
                    val (url, token) = bridge.ensureStarted()
                    HttpClient(OkHttp).use { http ->
                        // Missing / wrong token -> 401
                        assertEquals(401, http.get(url).status.value)
                        val bad = http.post(url) {
                            header(HttpHeaders.Authorization, "Bearer wrong")
                            contentType(ContentType.Application.Json)
                            setBody("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")
                        }
                        assertEquals(401, bad.status.value)

                        // Initialize MCP Streamable HTTP session with valid Bearer token
                        val initRes = http.post(url) {
                            header(HttpHeaders.Authorization, "Bearer $token")
                            header(HttpHeaders.Accept, "application/json, text/event-stream")
                            contentType(ContentType.Application.Json)
                            setBody("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"test","version":"1.0"}}}""")
                        }
                        val sessionId = initRes.headers["mcp-session-id"]
                        assertNotNull("expected mcp-session-id header", sessionId)

                        // Idle call with valid token & session -> MCP error
                        val idleRes = http.post(url) {
                            header(HttpHeaders.Authorization, "Bearer $token")
                            header(HttpHeaders.Accept, "application/json, text/event-stream")
                            header("mcp-session-id", sessionId!!)
                            contentType(ContentType.Application.Json)
                            setBody("""{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"phone_tap","arguments":{"arg":"OK"}}}""")
                        }.bodyAsText()
                        assertTrue("expected idle error, got: $idleRes", "only while answering" in idleRes)

                        // Bound turn -> tool runs cleanly and returns both TextContent and ImageContent
                        bridge.withActiveTurn(listOf(FakeTool("phone_tap", "tapped"), picTool), liveStep, {}) {
                            val okRes = http.post(url) {
                                header(HttpHeaders.Authorization, "Bearer $token")
                                header(HttpHeaders.Accept, "application/json, text/event-stream")
                                header("mcp-session-id", sessionId!!)
                                contentType(ContentType.Application.Json)
                                setBody("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"phone_tap","arguments":{"arg":"OK"}}}""")
                            }.bodyAsText()
                            assertTrue("expected tapped:OK, got: $okRes", "tapped:OK" in okRes)
                            val imgRes = http.post(url) {
                                header(HttpHeaders.Authorization, "Bearer $token")
                                header(HttpHeaders.Accept, "application/json, text/event-stream")
                                header("mcp-session-id", sessionId)
                                contentType(ContentType.Application.Json)
                                setBody("""{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"phone_look","arguments":{}}}""")
                            }.bodyAsText()
                            assertTrue("expected screen-text + image/jpeg, got: $imgRes", "screen-text" in imgRes && "image/jpeg" in imgRes && "AQID" in imgRes)

                            // A refusal carries its picture too, and leaves none for the next call
                            val refusedRes = http.post(url) {
                                header(HttpHeaders.Authorization, "Bearer $token")
                                header(HttpHeaders.Accept, "application/json, text/event-stream")
                                header("mcp-session-id", sessionId)
                                contentType(ContentType.Application.Json)
                                setBody("""{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"phone_look","arguments":{"refuse":true}}}""")
                            }.bodyAsText()
                            assertTrue("expected refused-text + picture, got: $refusedRes", "refused-text" in refusedRes && "AQID" in refusedRes && "\"isError\":true" in refusedRes)
                            assertNull(liveStep.take())
                        }
                    }

                    // Codex hot-reload when running
                    var reloaded = false
                    val codexServer = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                        routing {
                            get("/api/codex/status") { call.respondText("""{"success":true,"running":true}""", ContentType.Application.Json) }
                            post("/api/codex/rpc") {
                                if ("config/mcpServer/reload" in call.receiveText()) reloaded = true
                                call.respondText("""{"success":true,"result":{}}""", ContentType.Application.Json)
                            }
                        }
                    }.start(wait = false)
                    val tmpHome = Files.createTempDirectory("codex-home").toFile()
                    try {
                        val ep = AgentdEndpoint(codexServer.engine.resolvedConnectors().first().port, "tok")
                        assertTrue(bridge.ensureRegistered(ep, CodingAgentKind.Codex, tmpHome, force = true))
                        assertTrue("expected config/mcpServer/reload RPC", reloaded)
                    } finally {
                        tmpHome.deleteRecursively()
                        codexServer.stop(100, 500)
                    }
                } finally {
                    bridge.stop()
                }
            }
        }
    }

    @Test fun `AgentAuthAndProviders syncs providers across all four agents and drives Claude login`() = runBlocking {
        withTimeout(15_000) {
            val hits = mutableListOf<String>()
            val opencode = mutableListOf<String>()
            val codex = mutableListOf<String>()
            val claude = mutableListOf<String>()
            val dshCustom = mutableListOf<String>()
            val dshKeys = mutableSetOf<String>()
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    get("/api/opencode/custom-providers") { call.respondText("""{"success":true,"providers":[${opencode.joinToString(",")}]}""", ContentType.Application.Json) }
                    post("/api/opencode/custom-providers") { hits += "opencode"; opencode += call.receiveText(); call.respondText("""{"success":true}""", ContentType.Application.Json) }
                    get("/api/codex/providers") { call.respondText("""{"success":true,"providers":[${codex.joinToString(",")}]}""", ContentType.Application.Json) }
                    post("/api/codex/providers") { hits += "codex"; codex += call.receiveText(); call.respondText("""{"success":true}""", ContentType.Application.Json) }
                    get("/api/claude/providers") { call.respondText("""{"success":true,"providers":[${claude.joinToString(",")}]}""", ContentType.Application.Json) }
                    post("/api/claude/providers") { hits += "claude"; claude += call.receiveText(); call.respondText("""{"success":true}""", ContentType.Application.Json) }
                    get("/api/dsh/config") {
                        val ks = dshKeys.joinToString(",") { "\"$it\"" }
                        call.respondText("""{"success":true,"config":{"provider":"deepseek","keys_set":[$ks],"custom_providers":[${dshCustom.joinToString(",")}]}}""", ContentType.Application.Json)
                    }
                    post("/api/dsh/config") {
                        hits += "dsh"
                        val body = AgentdJson.parseObject(call.receiveText())
                        body.obj("keys")?.keys?.let { dshKeys += it }
                        body.arr("custom_providers")?.let { arr -> dshCustom.clear(); arr.forEach { dshCustom += it.toString() } }
                        call.respondText("""{"success":true}""", ContentType.Application.Json)
                    }
                    post("/api/claude/auth/login") {
                        call.respondText("""{"success":true,"login":{"login_id":"l-1","method":"console","state":"pending","manual_url":"https://claude.ai/login"}}""", ContentType.Application.Json)
                    }
                    get("/api/claude/auth/login/l-1") {
                        call.respondText("""{"success":true,"login":{"login_id":"l-1","method":"console","state":"success"}}""", ContentType.Application.Json)
                    }
                    post("/api/claude/auth/login/l-1/code") {
                        hits += "claude-code"
                        call.respondText("""{"success":true,"login":{"login_id":"l-1","method":"console","state":"done"}}""", ContentType.Application.Json)
                    }
                    put("/api/opencode/custom-providers/{id}") { call.respondText("""{"success":true}""", ContentType.Application.Json) }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val auth = AgentAuthAndProviders(client, FakeProviderStore())
                    assertEquals(2, auth.syncIcodeProviders(ep, CodingAgentKind.OpenCode).synced)
                    assertEquals(2, auth.syncIcodeProviders(ep, CodingAgentKind.Codex).synced)
                    assertEquals(1, auth.syncIcodeProviders(ep, CodingAgentKind.Claude).synced)
                    assertEquals(2, auth.syncIcodeProviders(ep, CodingAgentKind.DeepSeekHarness).synced)
                    assertTrue(hits.containsAll(listOf("opencode", "codex", "claude", "dsh")))

                    val flow = auth.startLogin(ep, CodingAgentKind.Claude, "console")
                    assertEquals("l-1", flow.loginId)
                    assertEquals("console", flow.method)
                    assertEquals("pending", flow.state)
                    assertEquals("done", auth.pollLogin(ep, flow).state)
                    val done = auth.submitLoginCode(ep, CodingAgentKind.Claude, "l-1", "code#state", "console")
                    assertEquals("done", done.state)
                    assertEquals("console", done.method)
                    assertTrue("claude-code" in hits)
                    val expired = auth.submitLoginCode(ep, CodingAgentKind.Claude, "", "code#state", "console")
                    assertEquals("error", expired.state)
                    assertEquals("console", expired.method)
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `composePrompt injects rules and attached text files and projections cover coding agents`() {
        val prompt = AgentExecutionPolicy.composePrompt(
            input = "Fix bug",
            attachments = listOf(AssistantAttachment("a.kt", AssistantAttachmentKind.Text, text = "fun main() {}")),
            isNewSession = true,
            policy = AgentPolicy(customInstructions = "Keep edits minimal."),
        )
        assertTrue("<icode_rules>" in prompt && "Keep edits minimal." in prompt)
        assertTrue("<attached_file path=\"a.kt\">" in prompt && "fun main() {}" in prompt)

        val snap = paletteReadySnapshot.copy(
            codingAgents = CodingAgentsState(
                statuses = mapOf(
                    CodingAgentKind.Codex to CodingAgentStatus(
                        CodingAgentKind.Codex,
                        installJob = AgentInstallJob("update", running = true, phase = "Downloading release…", fraction = 0.5f, logLines = listOf("50%")),
                    ),
                    CodingAgentKind.Claude to CodingAgentStatus(
                        CodingAgentKind.Claude,
                        installJob = AgentInstallJob("install", running = false, exitCode = 1, phase = "Stopped (exit 1)", logLines = listOf("network error")),
                    ),
                ),
            ),
        )
        val bg = BackgroundWorkRules.of(snap).single { it.key == "coding-agent:codex" }
        assertEquals(BackgroundPlace.CodingAgents, bg.place)
        assertEquals(0.5f, bg.fraction!!, 0.001f)

        val downloads = DownloadsRules.of(snap).filter { it.kind == DownloadKind.CodingAgent }
        assertEquals(2, downloads.size)
        assertTrue(downloads.any { it.status == DownloadStatus.Active && it.readout == "50%" })
        assertTrue(downloads.any { it.status == DownloadStatus.Failed && it.actionLabel == "Retry" })
    }
}
