package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantChatStore
import dev.icode.mobile.data.assistant.AssistantChats
import dev.icode.mobile.data.assistant.AssistantPage
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.data.runtime.RuntimeLayout
import dev.icode.mobile.data.storage.WorkspacePaths
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AgentInstallJob
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import io.ktor.http.ContentType
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The model pickers ask for the agents when they were never asked and nobody is asking. */
class AgentsRefreshTest {
    @get:Rule val temp = TemporaryFolder()
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val state = ICodeStateHolder()
    private val originalWriter = BackendLog.writer

    /** The runtime's folders need Android: without them the service cannot start, which is what is wanted here. */
    private fun noLayout(): RuntimeLayout {
        val unsafe = Class.forName("sun.misc.Unsafe")
        val instance = unsafe.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return unsafe.getMethod("allocateInstance", Class::class.java).invoke(instance, RuntimeLayout::class.java) as RuntimeLayout
    }

    @After fun stop() {
        scope.cancel()
        BackendLog.writer = originalWriter
    }

    @Test fun `a service that does not start leaves the agents unasked, not being asked for ever`() {
        BackendLog.writer = { _, _, _ -> }
        val chats = AssistantChats(AssistantChatStore(temp.newFolder("chats")))
        CodingAgentsCoordinator(
            AgentdHost(noLayout(), scope, openAsset = { error("no assets here") }), state, scope, chats, AssistantPage(state, scope, chats),
            GuestPaths(temp.newFolder("rootfs"), WorkspacePaths(temp.newFolder("workspaces"))), AgentSessionLedger(File(temp.root, "ledger.json")),
        ).handle(CodingAgentIntent.RefreshAgents)
        val until = System.currentTimeMillis() + 5_000
        while (state.current.codingAgents.hostError == null && System.currentTimeMillis() < until) Thread.sleep(5)
        // The one at iCode's start fails too, in its own time.
        while (state.current.codingAgents.checking && System.currentTimeMillis() < until) Thread.sleep(5)
        assertNotNull(state.current.codingAgents.hostError)
        assertFalse("still asking", state.current.codingAgents.checking)
        assertFalse("not asked", state.current.codingAgents.checked)
    }

    @Test fun `AgentAttentionHub enriches pending action workspace and localSessionId from ledger`() {
        val ledger = AgentSessionLedger(File(temp.root, "hub-ledger.json"))
        ledger.saveSession(CodingAgentKind.Codex, "/w/app", "s1", "r1")
        val hub = AgentAttentionHub(
            MutableStateFlow<AgentdState>(AgentdState.Stopped), AgentdClient(), AgentdManagement(AgentdClient()),
            ledger, scope, { state.current.codingAgents }, { change -> state.update { it.copy(codingAgents = change(it.codingAgents)) } },
        )
        hub.add(AgentPendingAction("a1", CodingAgentKind.Codex, "r1", "approval", "Run?", "ls"))
        val enriched = state.current.codingAgents.pendingActions.single()
        assertEquals("s1", enriched.localSessionId)
        assertEquals("/w/app", enriched.workspace)

        hub.add(AgentPendingAction("a2", CodingAgentKind.Codex, "r1", "approval", "Edit?", "a.kt", localSessionId = "custom"))
        val kept = state.current.codingAgents.pendingActions.first { it.id == "a2" }
        assertEquals("custom", kept.localSessionId)
        assertEquals("/w/app", kept.workspace)
    }

    @Test fun `DismissInstallJob hides failed job across refresh, ignores running job, and clears on retry`() {
        val statusCalls = java.util.concurrent.atomic.AtomicInteger(0)
        var codexJob = """{"kind":"install","running":false,"exit_code":1,"log":"offline","phase":"Failed"}"""
        val idleJson = """{"installed":false,"running":false}"""
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            routing {
                get("/api/{agent}/status") {
                    statusCalls.incrementAndGet()
                    val agent = call.parameters["agent"]
                    val json = if (agent == "codex") """{"installed":false,"running":false,"job":$codexJob}""" else idleJson
                    call.respondText(json, ContentType.Application.Json)
                }
                post("/api/codex/cli/install") {
                    codexJob = """{"kind":"install","running":false,"exit_code":1,"log":"failed again","phase":"Failed"}"""
                    call.respondText("""{"success":true,"job":{"kind":"install","running":true,"phase":"Starting"}}""", ContentType.Application.Json)
                }
                get("/api/codex/cli/job") {
                    call.respondText("""{"job":$codexJob}""", ContentType.Application.Json)
                }
                get("/api/attention") { call.respondText("""{"chats":[]}""", ContentType.Application.Json) }
            }
        }.start(wait = false)
        try {
            val port = kotlinx.coroutines.runBlocking { server.engine.resolvedConnectors().first().port }
            val host = AgentdHost(noLayout(), scope, openAsset = { error("no assets") })
            val ep = AgentdEndpoint(port, "tok")
            val alive = object : Process() {
                override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
                override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
                override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
                override fun waitFor(): Int = 0
                override fun exitValue(): Int = 0
                override fun destroy() = Unit
                override fun isAlive(): Boolean = true
            }
            @Suppress("UNCHECKED_CAST")
            (AgentdHost::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(host) as MutableStateFlow<AgentdState>).value = AgentdState.Running(ep)
            AgentdHost::class.java.getDeclaredField("process").apply { isAccessible = true }.set(host, alive)

            val chats = AssistantChats(AssistantChatStore(temp.newFolder("dismiss-chats")))
            val coordinator = CodingAgentsCoordinator(
                host, state, scope, chats, AssistantPage(state, scope, chats),
                GuestPaths(temp.newFolder("dismiss-rootfs"), WorkspacePaths(temp.newFolder("dismiss-workspaces"))),
                AgentSessionLedger(File(temp.root, "dismiss-ledger.json")),
            )
            fun await(label: String, cond: () -> Boolean) {
                val until = System.currentTimeMillis() + 5_000
                while (!cond() && System.currentTimeMillis() < until) Thread.sleep(10)
                org.junit.Assert.assertTrue("Timed out waiting for: $label", cond())
            }
            coordinator.handle(CodingAgentIntent.RefreshAgents)
            await("initial failed job") { state.current.codingAgents.statusOf(CodingAgentKind.Codex).installJob?.exitCode == 1 }

            // Running job is never dismissed.
            state.update { s -> s.copy(codingAgents = s.codingAgents.copy(statuses = s.codingAgents.statuses + (CodingAgentKind.Claude to CodingAgentStatus(CodingAgentKind.Claude, installJob = AgentInstallJob("install", running = true))))) }
            coordinator.handle(CodingAgentIntent.DismissInstallJob(CodingAgentKind.Claude))
            Thread.sleep(50)
            assertNotNull(state.current.codingAgents.statusOf(CodingAgentKind.Claude).installJob)

            // Failed job is dismissed and remains hidden across refresh returning the same job.
            coordinator.handle(CodingAgentIntent.DismissInstallJob(CodingAgentKind.Codex))
            await("dismiss failed job") { state.current.codingAgents.statusOf(CodingAgentKind.Codex).installJob == null }
            val beforeRefresh = statusCalls.get()
            coordinator.handle(CodingAgentIntent.RefreshAgents)
            await("refresh finished") { statusCalls.get() >= beforeRefresh + CodingAgentKind.entries.size && !state.current.codingAgents.checking }
            assertNull(state.current.codingAgents.statusOf(CodingAgentKind.Codex).installJob)

            // Retrying clears the dismissal so a new failure shows again.
            coordinator.handle(CodingAgentIntent.InstallAgent(CodingAgentKind.Codex))
            await("retried failed job") { state.current.codingAgents.statusOf(CodingAgentKind.Codex).installJob?.logLines == listOf("failed again") }
            assertEquals(1, state.current.codingAgents.statusOf(CodingAgentKind.Codex).installJob?.exitCode)
        } finally {
            server.stop(100, 100)
        }
    }
}
