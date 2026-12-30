package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantChatStore
import dev.icode.mobile.data.assistant.AssistantChats
import dev.icode.mobile.data.assistant.AssistantPage
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.data.runtime.RuntimeLayout
import dev.icode.mobile.data.storage.WorkspacePaths
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.CodingAgentIntent
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
}
