package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.AssistantProviderStore
import dev.icode.mobile.data.assistant.StoredProvider
import dev.icode.mobile.data.assistant.StoredSettings
import dev.icode.mobile.domain.AgentProviderSyncStatus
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
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentProviderSyncAndMcpTest {
    private class MemoryStore(
        var list: List<StoredProvider>,
        var conns: Map<String, AssistantConnection>,
    ) : AssistantProviderStore {
        override fun settings(): StoredSettings = StoredSettings(providers = list)
        override fun connection(provider: String): AssistantConnection? = conns[provider]
        override fun saveProvider(id: String, kind: AssistantProviderKind, name: String, baseUrl: String?, key: String?, models: List<AssistantModelSpec>): String = id
        override fun removeProvider(id: String) = Unit
        override fun choose(choice: AssistantChoice) = Unit
        override fun chooseCommitModel(choice: ModelChoice?) = Unit
        override fun chooseEffort(effort: AssistantEffort?) = Unit
        override fun chooseMode(mode: AssistantMode) = Unit
        override fun setPermission(permission: AssistantPermission) = Unit
    }

    @Test fun `AgentSessionLedger defaults mcpEnabled to true and persists per-agent toggles`() {
        val dir = Files.createTempDirectory("ledger-mcp").toFile()
        try {
            val file = File(dir, "sessions.json")
            val ledger = AgentSessionLedger(file)
            assertFalse(ledger.isMcpDisabled(CodingAgentKind.OpenCode))
            assertFalse(ledger.isMcpDisabled(CodingAgentKind.Codex))

            ledger.setMcpEnabled(CodingAgentKind.OpenCode, false)
            assertTrue(ledger.isMcpDisabled(CodingAgentKind.OpenCode))
            assertFalse(ledger.isMcpDisabled(CodingAgentKind.Codex))

            val reloaded = AgentSessionLedger(file)
            assertTrue(reloaded.isMcpDisabled(CodingAgentKind.OpenCode))
            assertFalse(reloaded.isMcpDisabled(CodingAgentKind.Codex))

            reloaded.setMcpEnabled(CodingAgentKind.OpenCode, true)
            assertFalse(AgentSessionLedger(file).isMcpDisabled(CodingAgentKind.OpenCode))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `AgentMcpRegistry removes codex TOML block cleanly and unregisters across agents`() = runBlocking {
        val base = "[features]\nplan = true\n"
        val withBlock = AgentMcpRegistry.upsertCodexToml(base, "http://127.0.0.1:4100/mcp", "tok-1")
        assertTrue("icode" in withBlock)
        val removed = AgentMcpRegistry.removeCodexToml(withBlock)
        assertEquals(base, removed)

        val calls = mutableListOf<String>()
        var dshMcp = """[{"name":"icode","url":"http://127.0.0.1:4100/mcp"},{"name":"other","url":"http://127.0.0.1:9999/mcp"}]"""
        withTimeout(10_000) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    delete("/api/opencode/mcp/icode") {
                        calls += "del:opencode"
                        call.respondText("""{"success":true}""", ContentType.Application.Json)
                    }
                    delete("/api/claude/mcp") {
                        calls += "del:claude:${call.request.queryParameters["name"]}:${call.request.queryParameters["scope"]}"
                        call.respondText("""{"success":true}""", ContentType.Application.Json)
                    }
                    get("/api/dsh/config") {
                        call.respondText("""{"success":true,"config":{"mcp":$dshMcp}}""", ContentType.Application.Json)
                    }
                    post("/api/dsh/config") {
                        val body = call.receiveText()
                        calls += "post:dsh:$body"
                        dshMcp = """[{"name":"other","url":"http://127.0.0.1:9999/mcp"}]"""
                        call.respondText("""{"success":true}""", ContentType.Application.Json)
                    }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                val tmpHome = Files.createTempDirectory("mcp-home").toFile()
                AgentdClient().use { client ->
                    AgentMcpRegistry.unregister(client, ep, CodingAgentKind.OpenCode, tmpHome)
                    AgentMcpRegistry.unregister(client, ep, CodingAgentKind.Claude, tmpHome)
                    AgentMcpRegistry.unregister(client, ep, CodingAgentKind.DeepSeekHarness, tmpHome)
                }
                tmpHome.deleteRecursively()
                assertTrue("del:opencode" in calls)
                assertTrue("del:claude:icode:user" in calls)
                assertTrue(calls.any { it.startsWith("post:dsh:") && "other" in it && "icode" !in it })
            } finally {
                server.stop(100, 500)
            }
        }
    }

    @Test fun `AgentProviderSync classifies full CRUD states, preserves manual entries, and propagates changes`() = runBlocking {
        val apmix = StoredProvider("apmix", AssistantProviderKind.OpenAICompatible, "APMIX", "https://apmix.example/v1", true, listOf(AssistantModelSpec("m1")))
        val openRouter = StoredProvider("or", AssistantProviderKind.OpenRouter, "OpenRouter", null, true, listOf(AssistantModelSpec("r1"), AssistantModelSpec("r2")))
        val ollama = StoredProvider("local", AssistantProviderKind.Ollama, "Ollama Local", "http://127.0.0.1:11434/v1", false, listOf(AssistantModelSpec("qwen")))
        val anthropic = StoredProvider("ant", AssistantProviderKind.Anthropic, "Anthropic Direct", null, true, listOf(AssistantModelSpec("claude-sonnet-4")))
        val store = MemoryStore(
            listOf(apmix, openRouter, ollama, anthropic),
            mapOf(
                "apmix" to AssistantConnection(AssistantProviderKind.OpenAICompatible, "https://apmix.example/v1", "k1"),
                "or" to AssistantConnection(AssistantProviderKind.OpenRouter, null, "k2"),
                "local" to AssistantConnection(AssistantProviderKind.Ollama, "http://127.0.0.1:11434/v1", null),
                "ant" to AssistantConnection(AssistantProviderKind.Anthropic, null, "k3"),
            ),
        )
        val ops = mutableListOf<String>()
        withTimeout(10_000) {
            var dshCustom = """[{"id":"manual-keep","name":"Manual","base_url":"https://manual/v1","models":[{"id":"x"}]},{"id":"icode-local","name":"Ollama Local","base_url":"http://127.0.0.1:11434/v1","models":[{"id":"qwen"}]}]"""
            var dshProvider = "icode-local"
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    get("/api/codex/providers") {
                        call.respondText(
                            """{"providers":[
                                {"id":"manual-codex","name":"Manual","base_url":"https://m/v1","has_api_key":true,"models":[{"id":"x"}]},
                                {"id":"icode-apmix","name":"APMIX","base_url":"https://apmix.example/v1","has_api_key":true,"models":[{"id":"m1"}]},
                                {"id":"icode-or","name":"OpenRouter","base_url":"https://openrouter.ai/api/v1","has_api_key":true,"models":[{"id":"r1"}]},
                                {"id":"icode-gone","name":"Old GW","base_url":"https://old/v1","has_api_key":true,"models":[{"id":"g1"}]}
                            ]}""",
                            ContentType.Application.Json,
                        )
                    }
                    post("/api/codex/providers") {
                        ops += "post:codex:${call.receiveText()}"
                        call.respondText("""{"success":true}""", ContentType.Application.Json)
                    }
                    put("/api/codex/providers/{id}") {
                        ops += "put:codex:${call.parameters["id"]}"
                        call.respondText("""{"success":true}""", ContentType.Application.Json)
                    }
                    delete("/api/codex/providers/{id}") {
                        ops += "del:codex:${call.parameters["id"]}"
                        call.respondText("""{"success":true}""", ContentType.Application.Json)
                    }
                    get("/api/dsh/config") {
                        call.respondText(
                            """{"success":true,"config":{"provider":"$dshProvider","keys_set":["OPENROUTER_API_KEY"],"custom_providers":$dshCustom}}""",
                            ContentType.Application.Json,
                        )
                    }
                    post("/api/dsh/config") {
                        val txt = call.receiveText()
                        ops += "post:dsh:$txt"
                        if ("\"custom_providers\"" in txt) dshCustom = """[{"id":"manual-keep"}]"""
                        if ("\"provider\":\"deepseek\"" in txt) dshProvider = "deepseek"
                        call.respondText("""{"success":true}""", ContentType.Application.Json)
                    }
                }
            }.start(wait = false)
            try {
                val ep = AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok")
                AgentdClient().use { client ->
                    val sync = AgentProviderSync(client, store)
                    val snap = sync.inspect(ep, CodingAgentKind.Codex)
                    val byName = snap.items.associateBy { it.name }
                    assertFalse(byName.containsKey("Manual"))
                    assertEquals(AgentProviderSyncStatus.Synced, byName["APMIX"]?.status)
                    assertEquals(AgentProviderSyncStatus.Outdated, byName["OpenRouter"]?.status)
                    assertEquals(AgentProviderSyncStatus.Available, byName["Ollama Local"]?.status)
                    assertEquals(AgentProviderSyncStatus.Orphaned, byName["Old GW"]?.status)
                    assertEquals(AgentProviderSyncStatus.Unsupported, byName["Anthropic Direct"]?.status)
                    assertEquals("2 synced · 1 update · 1 removed", snap.summaryLabel())

                    sync.reconcile(ep, CodingAgentKind.Codex, includeAvailable = false)
                    assertTrue("put:codex:icode-or" in ops)
                    assertTrue("del:codex:icode-gone" in ops)
                    assertFalse(ops.any { it.startsWith("post:codex:") })

                    val affected = sync.propagateChange(ep, listOf(CodingAgentKind.Codex), savedId = "or", removedId = null)
                    assertEquals(listOf(CodingAgentKind.Codex), affected)

                    sync.deleteOne(ep, CodingAgentKind.DeepSeekHarness, "icode-local")
                    assertTrue(ops.any { it.startsWith("post:dsh:") && "manual-keep" in it && "icode-local" !in it && "\"provider\":\"deepseek\"" in it })
                    sync.deleteOne(ep, CodingAgentKind.DeepSeekHarness, "dsh-key-OPENROUTER_API_KEY")
                    assertTrue(ops.any { it.startsWith("post:dsh:") && "\"OPENROUTER_API_KEY\":\"\"" in it })
                }
            } finally {
                server.stop(100, 500)
            }
        }
    }
}
