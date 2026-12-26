package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.OpenCodeAuthMethod
import dev.icode.mobile.domain.OpenCodeAuthRules
import dev.icode.mobile.domain.OpenCodeCredential
import dev.icode.mobile.domain.OpenCodeIntegration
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCodeAuthTest {
    @Test fun `OpenCodeAuthRules pins opencode first, filters tokens, formats summaries, and extracts codes`() {
        val list = listOf(
            OpenCodeIntegration("zeta", "Zeta Key", listOf(OpenCodeAuthMethod("key", "key", "API key"))),
            OpenCodeIntegration("openrouter", "OpenRouter", listOf(OpenCodeAuthMethod("key", "key", "API key"))),
            OpenCodeIntegration("envonly", "Env Only", listOf(OpenCodeAuthMethod("env", "env", "ENV"))),
            OpenCodeIntegration("openai", "OpenAI", listOf(OpenCodeAuthMethod("oauth", "oauth", "Sign in with ChatGPT"))),
            OpenCodeIntegration("acme", "Acme OAuth", listOf(OpenCodeAuthMethod("oauth", "oauth", "OAuth")), connectedCount = 1),
            OpenCodeIntegration("opencode", "OpenCode", listOf(OpenCodeAuthMethod("oauth", "oauth", "OpenCode Go"))),
        )
        val ranked = OpenCodeAuthRules.rankAndFilter(list, "")
        assertEquals(listOf("opencode", "acme", "openai", "openrouter", "zeta"), ranked.map { it.id })
        assertEquals(listOf("openai"), OpenCodeAuthRules.rankAndFilter(list, "chatgpt").map { it.id })

        val creds = listOf(
            OpenCodeCredential("c1", "openai", "Work", active = false, type = "oauth"),
            OpenCodeCredential("c2", "opencode", "Personal", active = true, type = "oauth"),
        )
        assertEquals("OpenCode · Personal + 1 more", OpenCodeAuthRules.accountSummary(creds, list))
        assertNull(OpenCodeAuthRules.accountSummary(emptyList()))
        assertEquals("K7P4-9M2Q", OpenCodeAuthRules.extractDeviceCode("Open browser and enter code K7P4-9M2Q now."))
        assertEquals("ABCD-12345", OpenCodeAuthRules.extractDeviceCode("Code: ABCD-12345"))
        assertNull(OpenCodeAuthRules.extractDeviceCode("No code here"))

        val mixed = OpenCodeIntegration(
            "opencode",
            "OpenCode",
            listOf(
                OpenCodeAuthMethod("ext", "external", "External"),
                OpenCodeAuthMethod("key", "key", "API key"),
                OpenCodeAuthMethod("oauth", "oauth", "OpenCode account"),
            ),
        )
        assertEquals(listOf("oauth", "key", "external"), mixed.interactiveMethods.map { it.type })
        assertNull(OpenCodeAuthRules.extraInstruction("Enter code: MDQB-QDHS", "MDQB-QDHS"))
        assertNull(OpenCodeAuthRules.extraInstruction("MDQB-QDHS", "MDQB-QDHS"))
        assertEquals(
            "Open the link on your laptop and approve workspace access.",
            OpenCodeAuthRules.extraInstruction("Open the link on your laptop and approve workspace access.", "MDQB-QDHS"),
        )
    }

    @Test fun `OpenCodeAuthClient pairWebUrl encodes paired origin and code and surfaces HTTP errors`() = runBlocking {
        withTimeout(10_000) {
            var fail = false
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    post("/api/opencode/web") {
                        if (fail) {
                            call.respondText("""{"error":"OpenCode browser pairing is unavailable"}""", ContentType.Application.Json, HttpStatusCode.BadGateway)
                        } else {
                            call.respondText("""{"origin":"http://127.0.0.1:4096/","code":"abc 123","expires_in":300}""", ContentType.Application.Json)
                        }
                    }
                }
            }.start(wait = false)
            try {
                val port = server.engine.resolvedConnectors().first().port
                val ep = AgentdEndpoint(port, "tok")
                AgentdClient().use { client ->
                    val oc = OpenCodeAuthClient(client)
                    assertEquals("http://127.0.0.1:4096/auth/connect/abc%20123", oc.pairWebUrl(ep))
                    fail = true
                    val err = runCatching { oc.pairWebUrl(ep) }.exceptionOrNull()
                    assertTrue(err?.message.orEmpty().contains("502") || err?.message.orEmpty().contains("unavailable"))
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `OpenCodeAuthClient covers integrations, OAuth lifecycle, key and external, credentials, and errors`() = runBlocking {
        withTimeout(10_000) {
            var pollStep = 0
            val captured = mutableListOf<String>()
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    get("/api/opencode/credentials") {
                        call.respondText(
                            """{"success":true,"credentials":[{"id":"cred_1","integrationID":"opencode","label":"Pro","active":true,"type":"oauth"}]}""",
                            ContentType.Application.Json,
                        )
                    }
                    get("/api/opencode/x/integration") {
                        call.respondText(
                            """{"data":[{"id":"github-copilot","name":"GitHub Copilot","connections":[{"type":"credential","status":{"status":"needs_auth","message":"Re-auth needed"}}],"methods":[{"id":"gh","type":"oauth","label":"Login with GitHub","form":[{"key":"deploymentType","title":"Deployment","required":true,"options":[{"value":"github.com","label":"GitHub.com","description":"Public"}]}]}]}]}""",
                            ContentType.Application.Json,
                        )
                    }
                    post("/api/opencode/x/integration/github-copilot/connect/oauth") {
                        captured += "oauth:${call.receiveText()}"
                        call.respondText(
                            """{"data":{"attemptID":"con_gh","url":"https://github.com/login/device","instructions":"Enter ABCD-1234","mode":"code","paste":false}}""",
                            ContentType.Application.Json,
                        )
                    }
                    get("/api/opencode/x/integration/github-copilot/connect/oauth/con_gh") {
                        pollStep++
                        val body = when (pollStep) {
                            1 -> """{"data":{"status":"pending"}}"""
                            2 -> """{"data":{"status":"complete"}}"""
                            3 -> """{"data":{"status":"failed","message":"Access denied"}}"""
                            else -> """{"data":{"status":"expired"}}"""
                        }
                        call.respondText(body, ContentType.Application.Json)
                    }
                    post("/api/opencode/x/integration/github-copilot/connect/oauth/con_gh/complete") {
                        captured += "complete:${call.receiveText()}"
                        call.respondText("", ContentType.Application.Json, HttpStatusCode.NoContent)
                    }
                    delete("/api/opencode/x/integration/github-copilot/connect/oauth/con_gh") {
                        captured += "cancel"
                        call.respondText("", ContentType.Application.Json, HttpStatusCode.NoContent)
                    }
                    post("/api/opencode/x/integration/opencode/connect/key") {
                        val txt = call.receiveText()
                        captured += "key:$txt"
                        if ("bad" in txt) {
                            call.respondText("""{"data":{"message":"Invalid API key"}}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                        } else {
                            call.respondText("", ContentType.Application.Json, HttpStatusCode.NoContent)
                        }
                    }
                    post("/api/opencode/x/integration/aws/connect/external") {
                        captured += "external:${call.receiveText()}"
                        call.respondText("", ContentType.Application.Json, HttpStatusCode.NoContent)
                    }
                    delete("/api/opencode/x/credential/cred_1") {
                        captured += "delete_cred"
                        call.respondText("", ContentType.Application.Json, HttpStatusCode.NoContent)
                    }
                    post("/api/opencode/x/credential/cred_1/activate") {
                        captured += "activate_cred"
                        call.respondText("", ContentType.Application.Json, HttpStatusCode.NoContent)
                    }
                }
            }.start(wait = false)
            try {
                val port = server.engine.resolvedConnectors().first().port
                val ep = AgentdEndpoint(port, "tok")
                AgentdClient().use { client ->
                    val oc = OpenCodeAuthClient(client)
                    val creds = oc.listCredentials(ep)
                    assertEquals(1, creds.size)
                    assertEquals("opencode", creds.first().integrationId)

                    val ints = oc.listIntegrations(ep)
                    assertEquals("Re-auth needed", ints.first().needsAuthMessage)
                    assertEquals("github.com", ints.first().methods.first().form.first().options.first().value)

                    val flow = oc.startOAuth(ep, "github-copilot", "gh", mapOf("deploymentType" to "github.com"), "Work")
                    assertEquals("pending", flow.state)
                    assertEquals("ABCD-1234", flow.userCode)
                    assertTrue(flow.allowPaste)
                    assertTrue(captured.any { it.startsWith("oauth:") && "deploymentType" in it && "Work" in it })

                    assertEquals("pending", oc.pollOAuth(ep, flow).state)
                    assertEquals("done", oc.pollOAuth(ep, flow).state)
                    assertEquals("Access denied", oc.pollOAuth(ep, flow).error)
                    assertTrue(oc.pollOAuth(ep, flow).error.orEmpty().contains("expired"))

                    assertEquals("done", oc.completeOAuth(ep, "github-copilot", "con_gh", "  xyz  ", "gh", mode = "code").state)
                    oc.cancelOAuth(ep, "github-copilot", "con_gh")
                    assertEquals("done", oc.connectKey(ep, "opencode", "sk-good", label = "Team").state)
                    assertEquals("Invalid API key", oc.connectKey(ep, "opencode", "sk-bad").error)
                    assertEquals("done", oc.connectExternal(ep, "aws", "sso").state)
                    oc.activateCredential(ep, "cred_1")
                    oc.disconnectCredential(ep, "cred_1")
                    assertTrue(listOf("complete:", "cancel", "external:", "activate_cred", "delete_cred").all { p -> captured.any { it.startsWith(p) } })
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `fetchStatus sets OpenCode signedIn only when credentials exist`() = runBlocking {
        withTimeout(10_000) {
            var credsBody = """{"credentials":[]}"""
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    get("/api/opencode/status") {
                        call.respondText("""{"success":true,"installed":true,"running":true,"version":"2.6.7"}""", ContentType.Application.Json)
                    }
                    get("/api/opencode/credentials") {
                        call.respondText(credsBody, ContentType.Application.Json)
                    }
                    get("/api/opencode/custom-providers") {
                        call.respondText("""{"providers":[]}""", ContentType.Application.Json)
                    }
                }
            }.start(wait = false)
            try {
                val port = server.engine.resolvedConnectors().first().port
                val ep = AgentdEndpoint(port, "tok")
                AgentdClient().use { client ->
                    val mgmt = AgentdManagement(client)
                    val free = mgmt.fetchStatus(ep, CodingAgentKind.OpenCode)
                    assertNull(free.signedIn)
                    assertNull(free.accountLabel)

                    credsBody = """{"credentials":[{"id":"c1","integrationID":"opencode","label":"Go","active":true,"type":"oauth"}]}"""
                    val signed = mgmt.fetchStatus(ep, CodingAgentKind.OpenCode)
                    assertEquals(true, signed.signedIn)
                    assertEquals("OpenCode · Go", signed.accountLabel)
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }
}
