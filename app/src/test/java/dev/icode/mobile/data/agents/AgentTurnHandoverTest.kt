package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantChatStore
import dev.icode.mobile.data.assistant.AssistantChats
import dev.icode.mobile.data.assistant.AssistantPage
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.data.runtime.RuntimeLayout
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.data.storage.WorkspacePaths
import dev.icode.mobile.domain.AgentModeOption
import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AgentSlashCommand
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantTurn
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ICodeEffect
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Whole turns with a stand-in agent: what it is sent, and what the chat remembers of it (#95, docs/chat-memory.md). */
class AgentTurnHandoverTest {
    @get:Rule val temp = TemporaryFolder()

    private class Agent(override val kind: CodingAgentKind) : AgentSessionDriver {
        val sessions = CopyOnWriteArrayList<String>()
        val prompts = CopyOnWriteArrayList<TurnRequest>()
        private var made = 0
        var works: (AgentTurnListener) -> Unit = {}
        override suspend fun listModels(endpoint: AgentdEndpoint, cwd: String) = emptyList<AgentModelOption>()
        override suspend fun listModes(endpoint: AgentdEndpoint, cwd: String) = emptyList<AgentModeOption>()
        override suspend fun listSlashCommands(endpoint: AgentdEndpoint, cwd: String, forceRefresh: Boolean) = emptyList<AgentSlashCommand>()
        override suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?) = existingId?.takeIf { it in sessions } ?: "${kind.id}-${++made}".also { sessions += it }
        override suspend fun runTurn(endpoint: AgentdEndpoint, request: TurnRequest, listener: AgentTurnListener) {
            prompts += request
            works(listener)
            listener.onComplete("Answer ${prompts.size} of ${kind.displayName}", "")
        }
        override suspend fun abortTurn(endpoint: AgentdEndpoint, sessionId: String) = Unit
    }

    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.Default + job)
    private val state = ICodeStateHolder()
    private val told = CopyOnWriteArrayList<String>()
    private val chats by lazy { AssistantChats(AssistantChatStore(temp.newFolder("chats"))) }
    private val paths by lazy { GuestPaths(temp.newFolder("rootfs"), WorkspacePaths(temp.newFolder("workspaces"))) }
    private val openCode = Agent(CodingAgentKind.OpenCode)
    private val claude = Agent(CodingAgentKind.Claude)
    private val alive: Process = ProcessBuilder("sleep", "60").start()
    private val runner by lazy {
        val client = AgentdClient()
        // The service counts as running: nothing of it is asked but what may fail.
        val host = AgentdHost(noLayout(), scope, openAsset = { error("no assets here") })
        AgentdHost::class.java.getDeclaredField("process").apply { isAccessible = true }.set(host, alive)
        @Suppress("UNCHECKED_CAST")
        (AgentdHost::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(host) as MutableStateFlow<AgentdState>).value = AgentdState.Running(AgentdEndpoint(1, "tok"))
        val page = AssistantPage(state, scope, chats)
        page.display(null, null)
        AgentTurnRunner(
            host, state, scope, chats, page, paths, AgentdManagement(client), AgentSessionLedger(File(temp.root, "ledger.json")), null, null,
            { _, _, _ -> emptyList() }, {}, { AgentPolicy(customInstructions = "Be brief.") }, listOf(openCode, claude).associateBy { it.kind },
            update = { change -> state.update { it.copy(codingAgents = change(it.codingAgents)) } },
        )
    }

    /** The runtime's folders need Android; a service that already runs asks nothing of them. */
    private fun noLayout(): RuntimeLayout {
        val unsafe = Class.forName("sun.misc.Unsafe")
        val instance = unsafe.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return unsafe.getMethod("allocateInstance", Class::class.java).invoke(instance, RuntimeLayout::class.java) as RuntimeLayout
    }

    @After fun end() {
        scope.cancel()
        alive.destroy()
    }

    private fun say(agent: Agent, text: String): TurnRequest {
        scope.launch { state.effects.collect { effect -> (effect as? ICodeEffect.Told)?.let { told += it.notice.title } } }
        runner
        state.update { it.copy(codingAgents = it.codingAgents.copy(activeAgent = agent.kind)) }
        val before = agent.prompts.size
        assertTrue(runner.send(null, "s1", text, emptyList(), aloud = false))
        val until = System.currentTimeMillis() + 10_000
        while ((agent.prompts.size == before || runner.isRunning || state.current.assistant.turn != null) && System.currentTimeMillis() < until) Thread.sleep(5)
        assertEquals("sent", before + 1, agent.prompts.size)
        return agent.prompts.last()
    }

    private fun answeredBy() = chats.of(null, "s1").messages.filterIsInstance<AssistantMessage.User>().map { it.answeredBy }

    @Test fun `a command that has ended is no longer running`() {
        val seen = mutableListOf<AssistantTurn?>()
        openCode.works = { listener ->
            listener.onStep("Run make")
            listener.onToolCall(AssistantCall("c1", "bash", "{}", "Run make", AssistantToolKind.Command))
            seen += state.current.assistant.turn
            listener.onToolResult(AssistantResult("c1", "bash", "done", failed = false))
            seen += state.current.assistant.turn
        }
        say(openCode, "Build it")
        assertEquals(listOf("Run make" to setOf(AssistantToolKind.Command), "OpenCode is thinking…" to emptySet()), seen.map { turn -> turn?.step to turn?.calls?.values?.map { it.kind }?.toSet() })
    }

    @Test fun `a new chat shows its first message while the agent works`() {
        var shown = emptyList<String>()
        openCode.works = { shown = state.current.assistant.messages.filterIsInstance<AssistantMessage.User>().map { it.text } }
        say(openCode, "Build it")
        assertEquals(listOf("Build it"), shown)
    }

    @Test fun `what an agent waited for is over once it writes, and one cut off has not finished`() {
        val steps = mutableListOf<String?>()
        fun note() { steps += state.current.assistant.turn?.step }
        claude.works = { listener ->
            listener.onStep("Reconnecting…"); note()
            listener.onTextDelta("It is"); note()
            listener.onToolCall(AssistantCall("c1", "Read", "{}", "Read a.kt", AssistantToolKind.Read))
            listener.onToolCall(AssistantCall("c2", "Bash", "{}", "Run make", AssistantToolKind.Command)); note()
            listener.onToolResult(AssistantResult("c2", "Bash", "done", failed = false)); note()
        }
        say(claude, "Look")
        assertEquals(listOf<String?>("Reconnecting…", "Claude Code is thinking…", "Run make", "Read a.kt"), steps)
        assertEquals(false to false, state.current.assistant.ended?.run { stopped to failed })
        claude.works = { it.onStopped() }
        say(claude, "Again")
        assertEquals("its own side ended it", true to false, state.current.assistant.ended?.run { stopped to failed })
    }

    @Test fun `a chat goes on through a switch, a return and a lost session`() {
        val first = say(openCode, "The rule is twelve signs")
        assertFalse("nothing was said before", "icode_chat_record" in first.prompt)
        assertFalse("icode_chat_record" in say(openCode, "Go on").prompt)
        assertEquals(listOf<String?>("opencode-1", "opencode-1"), answeredBy())

        val switched = say(claude, "Which rule?")
        assertTrue("The rule is twelve signs" in switched.prompt && "Answer 1 of OpenCode" in switched.prompt)
        assertTrue("the message comes last", switched.prompt.trimEnd().endsWith("Which rule?"))
        assertTrue("rules go to every new session", "Be brief." in switched.prompt)

        val back = say(openCode, "And now?")
        assertTrue("Which rule?" in back.prompt && "Answer 1 of Claude" in back.prompt)
        assertFalse("not what it answered itself", "The rule is twelve signs" in back.prompt)
        assertFalse("nor the rules again", "Be brief." in back.prompt)
        assertTrue("nothing was lost so far", told.none { "new session" in it })

        openCode.sessions.clear()
        val lost = say(openCode, "Still there?")
        assertTrue("The rule is twelve signs" in lost.prompt && "Be brief." in lost.prompt)
        assertEquals("opencode-2", answeredBy().last())
        val until = System.currentTimeMillis() + 5_000
        while (told.none { it == "OpenCode began a new session" } && System.currentTimeMillis() < until) Thread.sleep(5)
        assertTrue("never silent: $told", "OpenCode began a new session" in told)
        assertTrue(paths.hostOf("/root/.icode/chats/s1.md").readText().contains("Answer 1 of Claude"))
    }
}
