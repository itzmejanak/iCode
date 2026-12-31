package dev.icode.mobile.data.agents

import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.domain.AgentCatalog
import dev.icode.mobile.domain.AgentChoice
import dev.icode.mobile.domain.AgentModeOption
import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.AssistantSettings
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.ModelChoices
import java.io.File
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** At iCode's start an agent has not answered yet: its model is shown as it was before, not by its raw id. */
class AgentCatalogStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val larp = CodingAgentKind.LarpCode
    private val flash = AgentModelOption("larp/hy4-flash-free", "Hy4.1 flash Free", "larp", listOf("low", "high"), images = false, reasoning = true, contextWindow = 1_000_000, maxOutput = 64_000, inputLimit = 900_000, isDefault = true)
    private val muse = AgentModelOption("larp/muse", "Muse Ember 1.1 Free")
    private val modes = listOf(AgentModeOption("build", "Build", "Changes files"), AgentModeOption("plan", "Plan"))
    private val file by lazy { File(temp.root, "ledger.json") }

    private val originalWriter = BackendLog.writer

    @After fun restoreLog() { BackendLog.writer = originalWriter }

    private class Loaded(val loader: AgentCatalogLoader, val state: () -> CodingAgentsState)

    private fun start(
        ledger: AgentSessionLedger, models: List<AgentModelOption>, running: Boolean = true, answer: suspend () -> Unit = {}, wake: suspend () -> Unit = {},
    ): Loaded {
        val saved = ledger.snapshot()
        var state = CodingAgentsState(activeAgent = larp, selectedModel = saved.selectedModel, selectedMode = saved.selectedMode, statuses = mapOf(larp to CodingAgentStatus(larp, installed = true, running = running)))
        val driver = object : AgentSessionDriver {
            override val kind = larp
            override suspend fun listModels(endpoint: AgentdEndpoint, cwd: String) = models.also { answer() }
            override suspend fun listModes(endpoint: AgentdEndpoint, cwd: String) = modes
            override suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?) = "s1"
            override suspend fun runTurn(endpoint: AgentdEndpoint, request: TurnRequest, listener: AgentTurnListener) = Unit
            override suspend fun abortTurn(endpoint: AgentdEndpoint, sessionId: String) = Unit
        }
        return Loaded(AgentCatalogLoader(mapOf(larp to driver), ledger, { state }, { _, _ -> wake() }) { change -> state = change(state) }) { state }
    }

    @Test fun `after a start the model has its name, levels, modes and size before the agent answers`() = runBlocking {
        start(AgentSessionLedger(file), listOf(flash, muse)).loader.load(AgentdEndpoint(1, "tok"), larp, "/root")

        val again = start(AgentSessionLedger(file), listOf(flash.copy(name = "Hy4.2 flash Free"), muse))
        assertEquals("hy4-flash-free", ModelChoices.chat(AssistantSettings(), again.state())?.name)
        again.loader.recall()
        assertEquals("Hy4.1 flash Free", ModelChoices.chat(AssistantSettings(), again.state())?.name)
        assertEquals("nothing is lost on the way", flash, again.state().modelOf(larp))
        assertEquals(modes, again.state().modesOf(larp))
        val commits = AssistantSettings(commitChoice = AgentChoice(larp, "larp/muse"))
        assertEquals("the one for commit messages too", "Muse Ember 1.1 Free · LarpCode", ModelChoices.commitLabel(commits, again.state()))

        assertTrue("the agent is still asked", again.loader.needsWorkspaceReload(larp, "/root"))
        again.loader.load(AgentdEndpoint(1, "tok"), larp, "/root")
        assertEquals("its own answer counts", "Hy4.2 flash Free", ModelChoices.chat(AssistantSettings(), again.state())?.name)
        assertEquals("and is kept", "Hy4.2 flash Free", AgentSessionLedger(file).catalogs.load().getValue(larp).models.first().name)
    }

    /** Asking a cold agent gave up before it was up: nothing came, and nobody asked again while the chat was open. */
    @Test fun `a cold agent is started before it is asked, a running one is not`() = runBlocking {
        BackendLog.writer = { _, _, _ -> }
        var up = false
        val cold = start(AgentSessionLedger(file), listOf(flash), running = false) { up = true }
        cold.loader.load(AgentdEndpoint(1, "tok"), larp, "/root")
        assertTrue(up)
        assertEquals(listOf(flash), cold.state().models[larp])

        val broken = start(AgentSessionLedger(file), listOf(flash), running = false) { error("no room") }
        broken.loader.load(AgentdEndpoint(1, "tok"), larp, "/root")
        assertTrue("not loading for ever", broken.state().loadingCatalog.isEmpty())

        up = false
        start(AgentSessionLedger(file), listOf(flash)) { up = true }.loader.load(AgentdEndpoint(1, "tok"), larp, "/root")
        assertFalse("it runs already", up)
        assertTrue("longer than the service waits", CodingAgentKind.entries.all { it.capabilities.startTimeoutMs > 45_000L })
    }

    @Test fun `asks that come together are one, and a failed one is made again`() = runBlocking {
        suspend fun asksFor(failing: Int): Int {
            var asks = 0
            val agent = start(AgentSessionLedger(file), listOf(flash), answer = { asks++; delay(20); if (asks <= failing) error("restarted") })
            coroutineScope { repeat(3) { launch { agent.loader.load(AgentdEndpoint(1, "tok"), larp, "/root") } } }
            assertEquals(listOf(flash), agent.state().models[larp])
            return asks
        }
        assertEquals(1, asksFor(failing = 0))
        assertEquals("the next one brings it, the third finds it", 2, asksFor(failing = 1))
    }

    @Test fun `a model the agent no longer offers is not taken from before`() {
        val state = CodingAgentsState(selectedModel = mapOf(larp to flash.id), models = mapOf(larp to listOf(muse)), known = mapOf(larp to AgentCatalog(listOf(flash))))
        assertNull(state.modelOf(larp))
    }

    @Test fun `a file that cannot be read counts as none and is written anew`() {
        val broken = temp.newFile("broken.json").apply { writeText("{\"larp") }
        val store = AgentCatalogStore(broken)
        assertTrue(store.load().isEmpty())
        store.save(larp, AgentCatalog(listOf(muse), modes))
        assertEquals(AgentCatalog(listOf(muse), modes), AgentCatalogStore(broken).load()[larp])
    }
}
