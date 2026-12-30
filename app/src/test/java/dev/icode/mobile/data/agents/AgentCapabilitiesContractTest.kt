package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.AssistantProviderStore
import dev.icode.mobile.data.assistant.StoredSettings
import dev.icode.mobile.domain.AgentAuthStyle
import dev.icode.mobile.domain.AssistantChoice
import dev.icode.mobile.domain.AssistantEffort
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantModelSpec
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ModelChoice
import io.ktor.http.ContentType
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentCapabilitiesContractTest {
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

    @Test fun `every CodingAgentKind declares unique id, apiPrefix, and non-empty auth options`() {
        val ids = CodingAgentKind.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        CodingAgentKind.entries.forEach { kind ->
            assertTrue("${kind.name} apiPrefix must start with /api/", kind.apiPrefix.startsWith("/api/"))
            assertTrue("${kind.name} must expose at least one auth option", kind.capabilities.authOptions.isNotEmpty())
        }
    }

    @Test fun `AgentCapabilities preserves existing agent contracts`() {
        val oc = CodingAgentKind.OpenCode.capabilities
        assertEquals(AgentAuthStyle.MultiIntegration, oc.authStyle)
        assertTrue(oc.supportsWebUi)
        assertTrue(oc.hasFreeTierWithoutAuth)
        assertTrue(oc.probeAccountOnOpen)
        assertFalse(oc.supportsLogout)

        val codex = CodingAgentKind.Codex.capabilities
        assertEquals(AgentAuthStyle.OAuthBrowserOrDevice, codex.authStyle)
        assertTrue(codex.supportsLogout)
        assertTrue(codex.probeAccountOnOpen)
        assertFalse(codex.supportsWebUi)

        val claude = CodingAgentKind.Claude.capabilities
        assertEquals(AgentAuthStyle.OAuthBrowserOrCode, claude.authStyle)
        assertTrue(claude.supportsLogout)
        assertFalse(claude.supportsWebUi)
        assertFalse(claude.probeAccountOnOpen)

        val dsh = CodingAgentKind.DeepSeekHarness.capabilities
        assertEquals(AgentAuthStyle.ApiKey, dsh.authStyle)
        assertFalse(dsh.supportsLogout)
        assertEquals(180_000L, dsh.startTimeoutMs)

        val agy = CodingAgentKind.Antigravity.capabilities
        assertEquals("/api/agy", CodingAgentKind.Antigravity.apiPrefix)
        assertEquals(AgentAuthStyle.OAuthBrowserOrCode, agy.authStyle)
        assertTrue(agy.supportsLogout)
        assertTrue(agy.supportsWebUi)
        assertTrue(agy.supportsProviderSync)
        assertFalse(agy.probeAccountOnOpen)
    }

    @Test fun `default REST auth and openWebUi routes handle login lifecycle`() = runBlocking {
        withTimeout(10_000) {
            val hits = mutableListOf<String>()
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    post("/api/claude/auth/login") {
                        hits += "start:${call.receiveText()}"
                        call.respondText(
                            """{"success":true,"login":{"login_id":"lg-1","method":"claudeai","state":"pending","manual_url":"https://example.test/auth"}}""",
                            ContentType.Application.Json,
                        )
                    }
                    get("/api/claude/auth/login/lg-1") {
                        hits += "poll"
                        call.respondText(
                            """{"success":true,"login":{"login_id":"lg-1","method":"claudeai","state":"success"}}""",
                            ContentType.Application.Json,
                        )
                    }
                    post("/api/claude/auth/login/lg-1/code") {
                        hits += "code:${call.receiveText()}"
                        call.respondText(
                            """{"success":true,"login":{"login_id":"lg-1","method":"claudeai","state":"success"}}""",
                            ContentType.Application.Json,
                        )
                    }
                    delete("/api/claude/auth/login/lg-1") {
                        hits += "cancel"
                        call.respondText("""{"success":true}""", ContentType.Application.Json)
                    }
                    post("/api/claude/auth/logout") {
                        hits += "logout"
                        call.respondText("""{"success":true}""", ContentType.Application.Json)
                    }
                    post("/api/claude/web") {
                        hits += "web"
                        call.respondText("""{"success":true,"url":"http://127.0.0.1:4321"}""", ContentType.Application.Json)
                    }
                }
            }.start(wait = false)
            try {
                val port = server.engine.resolvedConnectors().first().port
                val ep = AgentdEndpoint(port, "tok")
                AgentdClient().use { client ->
                    val auth = AgentAuthAndProviders(client, EmptyProviderStore)

                    val started = auth.startLogin(ep, CodingAgentKind.Claude, "")
                    assertEquals("lg-1", started.loginId)
                    assertEquals("claudeai", started.method)
                    assertEquals("pending", started.state)
                    assertEquals("https://example.test/auth", started.url)

                    val polled = auth.pollLogin(ep, started)
                    assertEquals("done", polled.state)

                    val submitted = auth.submitLoginCode(ep, CodingAgentKind.Claude, "lg-1", "abc-123", "claudeai")
                    assertEquals("done", submitted.state)

                    auth.cancelLogin(ep, CodingAgentKind.Claude, "lg-1")
                    auth.logout(ep, CodingAgentKind.Claude)
                    assertEquals("http://127.0.0.1:4321", auth.openWebUi(ep, CodingAgentKind.Claude))
                }
            } finally {
                server.stop(100, 500)
            }
            assertTrue(hits.any { it.startsWith("start:") && "claudeai" in it })
            assertTrue("poll" in hits)
            assertTrue(hits.any { it.startsWith("code:") && "abc-123" in it })
            assertTrue("cancel" in hits)
            assertTrue("logout" in hits)
            assertTrue("web" in hits)
        }
    }
}
