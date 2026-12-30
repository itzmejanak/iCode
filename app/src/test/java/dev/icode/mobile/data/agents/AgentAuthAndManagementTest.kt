package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.AssistantProviderStore
import dev.icode.mobile.data.assistant.StoredSettings
import dev.icode.mobile.domain.AssistantChoice
import dev.icode.mobile.domain.AssistantEffort
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantModelSpec
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ModelChoice
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentAuthAndManagementTest {
    private object EmptyProviderStore : AssistantProviderStore {
        override fun settings(): StoredSettings = StoredSettings()
        override fun saveProvider(id: String, kind: AssistantProviderKind, name: String, baseUrl: String?, key: String?, models: List<AssistantModelSpec>): String = id
        override fun removeProvider(id: String) = Unit
        override fun choose(choice: AssistantChoice) = Unit
        override fun chooseCommitModel(choice: ModelChoice?) = Unit
        override fun chooseEffort(effort: AssistantEffort?) = Unit
        override fun chooseMode(mode: AssistantMode) = Unit
        override fun setPermission(permission: AssistantPermission) = Unit
        override fun connection(provider: String): AssistantConnection? = null
    }

    @Test fun `startLogin parses OpenCode integration OAuth, Codex device code, and HTTP errors cleanly`() = runBlocking {
        withTimeout(10_000) {
            var failOpenCode = false
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    get("/api/opencode/x/integration") {
                        call.respondText(
                            """{"data":[{"id":"opencode","name":"OpenCode","methods":[{"id":"opencode-oauth","type":"oauth","label":"Sign in with OpenCode"}]}]}""",
                            ContentType.Application.Json,
                        )
                    }
                    post("/api/opencode/x/integration/opencode/connect/oauth") {
                        if (failOpenCode) {
                            call.respondText("""{"error":"OAuth unavailable"}""", ContentType.Application.Json, HttpStatusCode.BadGateway)
                        } else {
                            call.respondText(
                                """{"data":{"attemptID":"con_1","url":"https://opencode.ai/activate","instructions":"Enter code K7P4-9M2Q","mode":"auto","paste":true}}""",
                                ContentType.Application.Json,
                            )
                        }
                    }
                    delete("/api/opencode/x/integration/opencode/connect/oauth/con_1") {
                        call.respondText("", ContentType.Application.Json, HttpStatusCode.NoContent)
                    }
                    post("/api/codex/rpc") {
                        val body = call.receiveText()
                        if ("chatgptDeviceCode" in body) {
                            call.respondText(
                                """{"success":true,"result":{"loginId":"login-42","verificationUrl":"https://auth.openai.com/activate","userCode":"WDJ4-9KQ2"}}""",
                                ContentType.Application.Json,
                            )
                        } else {
                            call.respondText("""{"success":false,"error":"Account disabled"}""", ContentType.Application.Json)
                        }
                    }
                }
            }.start(wait = false)
            try {
                val port = server.engine.resolvedConnectors().first().port
                val ep = AgentdEndpoint(port, "tok")
                AgentdClient().use { client ->
                    val auth = AgentAuthAndProviders(client, EmptyProviderStore)

                    val openCodeFlow = auth.startLogin(ep, CodingAgentKind.OpenCode, "opencode")
                    assertEquals("pending", openCodeFlow.state)
                    assertEquals("con_1", openCodeFlow.loginId)
                    assertEquals("opencode", openCodeFlow.integrationId)
                    assertEquals("https://opencode.ai/activate", openCodeFlow.url)
                    assertEquals("K7P4-9M2Q", openCodeFlow.userCode)
                    assertTrue(openCodeFlow.allowPaste)
                    assertNull(openCodeFlow.error)

                    val deviceFlow = auth.startLogin(ep, CodingAgentKind.Codex, "chatgptDeviceCode")
                    assertEquals("pending", deviceFlow.state)
                    assertEquals("login-42", deviceFlow.loginId)
                    assertEquals("https://auth.openai.com/activate", deviceFlow.url)
                    assertEquals("WDJ4-9KQ2", deviceFlow.userCode)

                    val errRpc = auth.startLogin(ep, CodingAgentKind.Codex, "chatgpt")
                    assertEquals("error", errRpc.state)
                    assertEquals("Account disabled", errRpc.error)

                    failOpenCode = true
                    val httpErr = auth.startLogin(ep, CodingAgentKind.OpenCode, "opencode")
                    assertEquals("error", httpErr.state)
                    assertEquals("OAuth unavailable", httpErr.error)
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `fetchStatus probes Codex account when requested and reads custom provider count`() = runBlocking {
        withTimeout(10_000) {
            var accountReads = 0
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    get("/api/codex/status") {
                        call.respondText("""{"success":true,"installed":true,"running":false,"version":"0.180.0"}""", ContentType.Application.Json)
                    }
                    post("/api/codex/rpc") {
                        accountReads++
                        call.respondText(
                            """{"success":true,"result":{"account":{"email":"janak@example.com","planType":"plus"}}}""",
                            ContentType.Application.Json,
                        )
                    }
                    get("/api/codex/providers") {
                        call.respondText("""{"providers":[{"id":"icode-apmix"},{"id":"icode-or"}]}""", ContentType.Application.Json)
                    }
                }
            }.start(wait = false)
            try {
                val port = server.engine.resolvedConnectors().first().port
                val ep = AgentdEndpoint(port, "tok")
                AgentdClient().use { client ->
                    val mgmt = AgentdManagement(client)
                    val unprobed = mgmt.fetchStatus(ep, CodingAgentKind.Codex, probeAccount = false)
                    assertEquals(0, accountReads)
                    assertNull(unprobed.signedIn)
                    assertEquals(2, unprobed.providerCount)

                    val probed = mgmt.fetchStatus(ep, CodingAgentKind.Codex, probeAccount = true)
                    assertEquals(1, accountReads)
                    assertEquals(true, probed.signedIn)
                    assertEquals("janak@example.com", probed.accountLabel)
                    assertEquals(2, probed.providerCount)
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `OpenCodeDriver listModes retries HTTP 503 and empty responses before succeeding`() = runBlocking {
        withTimeout(10_000) {
            var attempts = 0
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    get("/api/opencode/x/agent") {
                        attempts++
                        when (attempts) {
                            1 -> call.respondText("""{"error":"warming"}""", ContentType.Application.Json, HttpStatusCode.ServiceUnavailable)
                            2 -> call.respondText("""{"data":[]}""", ContentType.Application.Json)
                            else -> call.respondText(
                                """{"data":[{"id":"build","name":"Build","description":"Edit"},{"id":"plan","name":"Plan","description":"Read only"}]}""",
                                ContentType.Application.Json,
                            )
                        }
                    }
                }
            }.start(wait = false)
            try {
                val port = server.engine.resolvedConnectors().first().port
                val ep = AgentdEndpoint(port, "tok")
                AgentdClient().use { client ->
                    val modes = OpenCodeDriver(client).listModes(ep, "/workspace")
                    assertEquals(3, attempts)
                    assertEquals(listOf("Build", "Plan"), modes.map { it.name })
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `formatInstallJob extracts failure reason and recognizes Node, pnpm, and Claude phases`() {
        val failed = AgentEventParser.formatInstallJob(
            buildJsonObject {
                put("kind", JsonPrimitive("install"))
                put("running", JsonPrimitive(false))
                put("exit_code", JsonPrimitive(1))
                put("log", JsonPrimitive("Starting...\nError: Node.js was not found\n"))
            },
        )
        assertEquals("Node.js was not found", failed?.phase)

        val nodeDl = AgentEventParser.formatInstallJob(
            buildJsonObject {
                put("kind", JsonPrimitive("install"))
                put("running", JsonPrimitive(true))
                put("log", JsonPrimitive("Downloading Node.js 26.13.0 (node-v26.13.0-linux-arm64.tar.gz)…\n  40% (20 of 50 MB)\n"))
            },
        )
        assertEquals("Downloading Node.js…", nodeDl?.phase)
        assertEquals(0.4f, nodeDl?.fraction)

        val pnpmStep = AgentEventParser.formatInstallJob(
            buildJsonObject {
                put("kind", JsonPrimitive("install"))
                put("running", JsonPrimitive(true))
                put("log", JsonPrimitive("Installing pnpm for DeepSeek Harness…\n"))
            },
        )
        assertEquals("Installing pnpm…", pnpmStep?.phase)

        val claudeStep = AgentEventParser.formatInstallJob(
            buildJsonObject {
                put("kind", JsonPrimitive("install"))
                put("running", JsonPrimitive(true))
                put("log", JsonPrimitive("Downloading Claude Code 2.1.358 (linux-arm64, 334 MB)…\n  20% (66 of 334 MB)\n"))
            },
        )
        assertEquals("Downloading Claude Code…", claudeStep?.phase)
        assertEquals(0.2f, claudeStep?.fraction)

        val mbRatioStep = AgentEventParser.formatInstallJob(
            buildJsonObject {
                put("kind", JsonPrimitive("install"))
                put("running", JsonPrimitive(true))
                put("log", JsonPrimitive("Downloading release\n  45 / 150 MB\n"))
            },
        )
        assertEquals(0.3f, mbRatioStep?.fraction)
    }

    @Test fun `parseErrorWithActionUrl preserves explicit URL and extracts inline verification links`() {
        val explicitUrl = "https://accounts.google.com/v3/signin/continue?plt=abc123_LONG"
        val (clean1, url1) = AgentAuthAndProviders.parseErrorWithActionUrl(
            explicitUrl,
            "Account verification is required. ($explicitUrl)",
        )
        assertEquals(explicitUrl, url1)
        assertEquals("Account verification is required.", clean1)

        val inlineUrl = "https://accounts.google.com/verify?token=xyz_END"
        val (clean2, url2) = AgentAuthAndProviders.parseErrorWithActionUrl(
            null,
            "Verify your account first ($inlineUrl).",
        )
        assertEquals(inlineUrl, url2)
        assertEquals("Verify your account first .", clean2)

        val (clean3, url3) = AgentAuthAndProviders.parseErrorWithActionUrl(null, "plain failure")
        assertNull(url3)
        assertEquals("plain failure", clean3)
    }
}
