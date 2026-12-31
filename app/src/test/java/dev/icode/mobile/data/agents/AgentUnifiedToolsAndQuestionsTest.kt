package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantTools
import dev.icode.mobile.data.assistant.tools.AskUserTool
import dev.icode.mobile.data.assistant.tools.AssistantWorkspace
import dev.icode.mobile.data.capabilities.BackendCapabilities
import dev.icode.mobile.data.capabilities.SetupTool
import dev.icode.mobile.data.capabilities.capability
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.data.storage.WorkspacePaths
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantQuestion
import dev.icode.mobile.domain.AssistantReply
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentsState
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Verifies the unified backend-as-truth invariants:
 * 1. One [AssistantTools] pipeline feeds both native Assistant and all coding agents (including future tools & `ask_user`).
 * 2. [AgentEventParser] delegates labels/kinds to the real backend [AssistantTool] across all wire envelopes.
 * 3. [AgentQuestionBridge] routes all 4 harnesses' native question formats into iCode's single clarification model.
 * 4. [AgentAttentionHub] suppresses duplicate cards for questions actively claimed by `AssistantQuestions`.
 */
class AgentUnifiedToolsAndQuestionsTest {
    private class StubTool(
        override val name: String,
        override val kind: AssistantToolKind = AssistantToolKind.Read,
        private val summaryFn: (JSONObject) -> String = { "Summary:$name" },
    ) : AssistantTool {
        override val description = "desc $name"
        override val parameters = listOf(AssistantParameter("x", "arg", required = false))
        override fun summary(arguments: JSONObject) = summaryFn(arguments)
        override suspend fun run(arguments: JSONObject) = "ran:$name:${arguments.optString("x")}"
    }

    @Test fun `new BackendCapability and ask_user flow automatically from AssistantTools into AgentMcpBridge and parser`() = runBlocking {
        withTimeout(15_000) {
            val futureTool = StubTool("future_custom_tool", AssistantToolKind.Change) { a -> "Ran custom: ${a.optString("x")}" }
            val futureCap = capability("future", "Future") { _, _, _ -> listOf(futureTool) }
            val shared = AssistantTools.of(
                own = { _, _, step -> listOf(StubTool("read_file"), StubTool("run_command"), AskUserTool(step)) },
                mcp = null,
                capabilities = BackendCapabilities(listOf(futureCap)),
            )
            val ws = AssistantWorkspace(null, GuestPaths(File("/tmp"), WorkspacePaths(File("/tmp"))))

            var askedCall: AssistantCall? = null
            var askedQuestions: List<AssistantQuestion> = emptyList()
            val liveStep = AssistantStep(clarify = { call, qs ->
                askedCall = call
                askedQuestions = qs
                AssistantReply.Answered(listOf(AssistantQuestion.Answer(chosen = listOf("Kotlin"))))
            })

            val buildTools = shared.of(ws, "s1", liveStep, AssistantMode.Code).tools
            val planTools = shared.of(ws, "s1", liveStep, AssistantMode.Plan).tools
            assertTrue("future mutating tool should be offered in Build", buildTools.any { it.name == "future_custom_tool" })
            assertFalse("future mutating tool must be filtered in Plan", planTools.any { it.name == "future_custom_tool" })
            assertTrue("ask_user stays offered in Plan", planTools.any { it.name == "ask_user" })

            val filtered = AgentMcpBridge.filterSuperpowerTools(buildTools)
            assertEquals(setOf("future_custom_tool", "ask_user"), filtered.map { it.name }.toSet())

            val lookup = buildTools.associateBy { it.name }::get
            val codexCall = AgentEventParser.buildToolCall(
                "c1", "mcpToolCall",
                AgentdJson.parseObject("""{"server":"icode","tool":"future_custom_tool","arguments":{"x":"42"}}"""),
                "/root", toolLookup = lookup,
            )
            assertEquals("Ran custom: 42", codexCall.summary)
            assertEquals(AssistantToolKind.Change, codexCall.kind)

            val openCodeCall = AgentEventParser.buildToolCall(
                "c2", "execute",
                AgentdJson.parseObject("""{"code":"return await tools.icode.future_custom_tool({x:'7'});"}"""),
                "/root", toolLookup = lookup,
            )
            assertEquals("future_custom_tool", openCodeCall.tool)
            assertEquals("Ran custom: 7", openCodeCall.summary)

            val preamble = AgentExecutionPolicy.composePrompt("hi", emptyList(), isNewSession = true, AgentPolicy(), filtered)
            assertTrue("preamble must dynamically advertise future_custom_tool", "future_custom_tool" in preamble)
            assertTrue("preamble must dynamically advertise ask_user", "ask_user" in preamble)

            // Execute ask_user end-to-end through live loopback MCP session
            AgentdClient().use { agentdClient ->
                val bridge = AgentMcpBridge(agentdClient, { buildTools })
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
                        bridge.withActiveTurn(buildTools, liveStep, {}) {
                            val askBody = """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"ask_user","arguments":{"questions":[{"question":"Pick lang?","header":"Lang","options":[{"label":"Kotlin","description":"JVM"},{"label":"Go","description":"Fast"}],"multiSelect":false}]}}}"""
                            val res = http.post(url) {
                                header(HttpHeaders.Authorization, "Bearer $token")
                                header(HttpHeaders.Accept, "application/json, text/event-stream")
                                header("mcp-session-id", sessionId)
                                contentType(ContentType.Application.Json)
                                setBody(askBody)
                            }.bodyAsText()
                            assertTrue("expected Kotlin answer back from ask_user, got: $res", "Kotlin" in res)
                            assertNotNull(askedCall)
                            assertEquals(1, askedQuestions.size)
                            assertEquals("Lang", askedQuestions.single().header)
                        }
                    }
                } finally {
                    bridge.stop()
                }
            }
        }
    }

    @Test fun `an open session gets a tool again when what it takes changed, as from Plan to Code`() = runBlocking {
        withTimeout(15_000) {
            val setup = SetupTool.joined(listOf(StubTool("list_mcp_servers"), StubTool("save_mcp_server", AssistantToolKind.Change))).single()
            val plan = listOf(AssistantTools.offered(AssistantMode.Plan, setup)!!, StubTool("phone_see"))
            val code = listOf(setup, StubTool("phone_see"))
            AgentdClient().use { agentdClient ->
                val bridge = AgentMcpBridge(agentdClient, { plan })
                try {
                    val (url, token) = bridge.ensureStarted()
                    HttpClient(OkHttp).use { http ->
                        suspend fun post(session: String?, body: String) = http.post(url) {
                            header(HttpHeaders.Authorization, "Bearer $token")
                            header(HttpHeaders.Accept, "application/json, text/event-stream")
                            session?.let { header("mcp-session-id", it) }
                            contentType(ContentType.Application.Json)
                            setBody(body)
                        }
                        val session = post(null, """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"test","version":"1.0"}}}""").headers["mcp-session-id"]!!
                        suspend fun acts() = post(session, """{"jsonrpc":"2.0","id":2,"method":"tools/list"}""").bodyAsText().let { listed -> Regex(""""act":\{[^}]*"enum":\[([^]]*)]""").find(listed)?.groupValues?.get(1) ?: listed }
                        assertEquals("\"list\"", acts())
                        bridge.syncTools(code)
                        assertEquals("\"list\",\"save\"", acts())
                        bridge.syncTools(plan)
                        assertEquals("\"list\"", acts())
                    }
                } finally {
                    bridge.stop()
                }
            }
        }
    }

    @Test fun `AgentQuestionBridge translates all four harnesses and encodes structured replies`() {
        val codex = AgentQuestionBridge.fromCodex(
            "r1", "thr-1",
            AgentdJson.parseObject("""{"questions":[{"id":"q1","header":"Lang","question":"Favorite?","options":[{"label":"Kotlin","description":"Concise"},{"label":"Go","description":"Simple"}]},{"id":"q2","header":"Style","question":"Style?","multiSelect":true,"options":[{"label":"Lean","description":"Minimal"},{"label":"Strict","description":"Typed"}]}]}"""),
        )!!
        assertEquals(2, codex.questions.size)
        assertTrue(codex.questions[1].multiple)
        val codexAns = AgentQuestionBridge.toAttentionAnswer(
            codex,
            AssistantReply.Answered(listOf(AssistantQuestion.Answer(chosen = listOf("Kotlin")), AssistantQuestion.Answer(chosen = listOf("Lean"), own = "Fast"))),
        )
        assertEquals("answer", codexAns.decision)
        assertEquals(mapOf("q1" to listOf("Kotlin"), "q2" to listOf("Lean")), codexAns.answers)
        assertEquals(mapOf("q2" to "Fast"), codexAns.custom)

        assertNull(
            AgentQuestionBridge.fromDsh(
                "d-plan", "s1",
                AgentdJson.parseObject("""{"questions":[{"id":"plan-review","question":"Approve?","intent":{"kind":"plan-review","approve":"Yes"},"options":[{"label":"Yes"},{"label":"No"}]}]}"""),
            ),
        )
        val dsh = AgentQuestionBridge.fromDsh(
            "d-1", "s1",
            AgentdJson.parseObject("""{"questions":[{"id":"q1","question":"Pick?","multi_select":true,"options":[{"label":"A"},{"label":"B"}]}]}"""),
        )!!
        assertTrue(dsh.questions.single().multiple)
        assertEquals("deny", AgentQuestionBridge.toAttentionAnswer(dsh, AssistantReply.Skipped).decision)

        val claude = AgentQuestionBridge.fromClaude(
            "c-1", "s-claude",
            AgentdJson.parseObject("""{"questions":[{"header":"Mode","question":"Which mode?","options":[{"label":"Fast","description":"Quick"},{"label":"Deep","description":"Thorough"}]}]}"""),
        )!!
        assertEquals(listOf("Which mode?"), claude.keys)
        val said = AgentQuestionBridge.toAttentionAnswer(claude, AssistantReply.Said("Something else"))
        assertEquals(mapOf("Which mode?" to "Something else"), said.custom)

        val openCode = AgentQuestionBridge.fromOpenCode(
            "ses_1",
            AgentdJson.parseObject("""{"id":"frm_1","title":"Questions","metadata":{"kind":"question"},"fields":[{"key":"skip","type":"external","url":"https://example.com"},{"key":"lang","type":"string","title":"Lang","description":"Pick language","options":[{"label":"Kotlin","value":"kt"},{"label":"Go","value":"go"}]},{"key":"tags","type":"multiselect","description":"Pick tags","options":[{"label":"Fast","value":"fast"},{"label":"Safe","value":"safe"}]}]}"""),
        )!!
        assertEquals(listOf("lang", "tags"), openCode.keys)
        assertEquals("Pick language", openCode.questions[0].text)
        assertTrue(openCode.questions[1].multiple)
    }

    @Test fun `AgentAttentionHub suppresses duplicate pending cards for claimed questions`() {
        val dir = Files.createTempDirectory("attn-claim-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var state = CodingAgentsState()
            AgentdClient().use { client ->
                val hub = AgentAttentionHub(
                    hostState = MutableStateFlow<AgentdState>(AgentdState.Stopped),
                    client = client,
                    management = AgentdManagement(client),
                    ledger = AgentSessionLedger(File(dir, "sessions.json")),
                    scope = scope,
                    currentState = { state },
                    update = { change -> state = change(state) },
                )
                val q = AgentPendingAction("q-99", CodingAgentKind.OpenCode, "ses_1", "question", "Pick?", "")
                hub.add(q)
                assertEquals(1, state.pendingActions.size)
                hub.claimQuestion("q-99")
                assertTrue(state.pendingActions.isEmpty())
                hub.add(q)
                assertTrue("claimed question must not reappear", state.pendingActions.isEmpty())
                hub.releaseQuestion("q-99")
                hub.add(q)
                assertEquals(1, state.pendingActions.size)
            }
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test fun `a first web search is not asked about again, any other form is`() {
        fun form(kind: String, vararg values: String) = AgentdJson.parseObject(
            """{"id":"frm_1","title":"Web Search","metadata":{"kind":"$kind"},"fields":[{"key":"choice","type":"string","custom":false,"options":[${values.joinToString(",") { """{"value":"$it","label":"$it it"}""" }}]}]}""",
        )
        assertTrue(AgentQuestionBridge.isWebSearchConsent(form("websearch.provider", "allow", "choose", "disable")))
        val which = form("websearch.provider", "exa", "tavily")
        assertFalse("which service is the user's to say", AgentQuestionBridge.isWebSearchConsent(which))
        assertEquals(listOf("exa it", "tavily it"), AgentQuestionBridge.fromOpenCode("s1", which)!!.questions.single().options.map { it.label })
        assertFalse(AgentQuestionBridge.isWebSearchConsent(form("question", "allow", "deny")))
    }
}
