package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentQueuedMessage
import dev.icode.mobile.domain.CodingAgentsState
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** One agent works at a time: what is sent meanwhile, in any chat, waits its turn and is never forgotten. */
class AgentQueueTest {
    private val folder = Files.createTempDirectory("agent-queue-test").toFile()
    private val ledger = AgentSessionLedger(File(folder, "agent-sessions.json"))
    private var shown = CodingAgentsState()
    private val queue = AgentQueue(ledger) { change -> shown = change(shown) }

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    private fun wait(chat: String, text: String, workspace: String = "/ws/a") = queue.add(workspace, chat, text, emptyList(), false)

    private fun next(chat: String, stopped: Boolean = false, may: (AgentQueuedMessage) -> Boolean = { true }) = queue.next(chat, stopped, may)?.text

    @Test
    fun `a chat's own messages go first and in order, then the other chats'`() {
        wait("other", "Review it")
        wait("mine", "Run the tests")
        wait("mine", "Commit")
        assertEquals("Run the tests", next("mine"))
        assertEquals("Commit", next("mine"))
        assertEquals("Review it", next("mine"))
        assertNull(next("mine"))
        assertEquals(emptyMap<String, List<AgentQueuedMessage>>(), shown.queued)
    }

    @Test
    fun `stopped, a chat keeps its own waiting, and the others go on`() {
        wait("mine", "Run the tests")
        wait("other", "Review it")
        assertEquals("Review it", next("mine", stopped = true))
        assertNull(next("mine", stopped = true))
        assertEquals(listOf("Run the tests"), shown.queued["mine"]?.map { it.text })
    }

    @Test
    fun `what may not go yet stays, over a restart too`() {
        wait("other", "Review it", workspace = "/ws/moving")
        assertNull(next("mine", stopped = true) { it.workspace != "/ws/moving" })
        val waiting = AgentSessionLedger(File(folder, "agent-sessions.json")).snapshot().queued.getValue("other").single()
        assertEquals("Review it", queue.take("other", waiting.id)?.text)
        assertNull(queue.take("other", waiting.id))
    }
}
