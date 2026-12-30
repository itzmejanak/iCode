package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantChatStore
import dev.icode.mobile.data.assistant.AssistantChats
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.data.storage.WorkspacePaths
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.CodingAgentKind
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A chat goes on with any agent, whatever became of that agent's own session (#95, docs/chat-memory.md). */
class AgentHandoverTest {
    @get:Rule val temp = TemporaryFolder()

    private val rootfs by lazy { temp.newFolder("rootfs") }
    private val chats by lazy { AssistantChats(AssistantChatStore(temp.newFolder("chats"))) }
    private val ledger by lazy { AgentSessionLedger(File(temp.root, "ledger.json")) }
    private val handover by lazy { AgentHandover(chats, ledger, GuestPaths(rootfs, WorkspacePaths(temp.newFolder("workspaces")))) }
    private fun export(session: String) = File(rootfs, "root/.icode/chats/$session.md")

    /** An agent that keeps the sessions it made until they are [gone]. */
    private class Agent(override val kind: CodingAgentKind) : AgentSessionDriver {
        val sessions = mutableSetOf<String>()
        override suspend fun listModels(endpoint: AgentdEndpoint, cwd: String) = emptyList<dev.icode.mobile.domain.AgentModelOption>()
        override suspend fun listModes(endpoint: AgentdEndpoint, cwd: String) = emptyList<dev.icode.mobile.domain.AgentModeOption>()
        override suspend fun listSlashCommands(endpoint: AgentdEndpoint, cwd: String, forceRefresh: Boolean) = emptyList<dev.icode.mobile.domain.AgentSlashCommand>()
        override suspend fun ensureSession(endpoint: AgentdEndpoint, cwd: String, existingId: String?) = existingId?.takeIf { it in sessions } ?: "${kind.id}-${++made}".also { sessions += it }
        override suspend fun runTurn(endpoint: AgentdEndpoint, request: TurnRequest, listener: AgentTurnListener) = Unit
        override suspend fun abortTurn(endpoint: AgentdEndpoint, sessionId: String) = Unit
        private var made = 0
    }

    private val openCode = Agent(CodingAgentKind.OpenCode)
    private val claude = Agent(CodingAgentKind.Claude)

    /** One message to [agent], or to the built-in assistant when null, answered with [reply]; null when the turn failed. */
    private fun say(agent: Agent?, text: String, reply: String? = "Re: $text", session: String = "s1", command: Boolean = false): AgentTurnSession? = runBlocking {
        chats.append(null, session, AssistantMessage.User(text))
        val opened = agent?.let { handover.open(it, AgentdEndpoint(1, "tok"), "/root", null, session) }
        if (reply != null) chats.append(null, session, AssistantMessage.Reply(reply))
        chats.close(null, session, began = null, answeredBy = opened?.takeIf { !command || it.unseen == null }?.remoteId)
        opened
    }

    @Test fun `an agent that goes on with its own chat is sent nothing twice`() {
        assertNull(say(openCode, "one")!!.unseen)
        val second = say(openCode, "two")!!
        assertNull(second.unseen)
        assertFalse(second.isNew || second.lost)
        assertFalse("nothing handed over, nothing written", export("s1").exists())
    }

    @Test fun `a copy goes on with all that was said`() {
        say(openCode, "The password rule is 12 signs")
        val copy = chats.duplicate(null, "s1")!!.id
        val opened = say(openCode, "Which rule?", session = copy)!!
        assertTrue("The password rule is 12 signs" in opened.unseen!!)
        assertTrue(opened.isNew)
        assertFalse("nothing was lost: the copy never had a session", opened.lost)
        assertTrue("Re: The password rule is 12 signs" in export(copy).readText())
        assertNull("and once only", say(openCode, "And then?", session = copy)!!.unseen)
    }

    @Test fun `another agent goes on, and the first one hears what it missed`() {
        say(openCode, "one")
        assertTrue("one" in say(claude, "two")!!.unseen!!)
        say(null, "three")
        val back = say(openCode, "four")!!
        assertTrue("two" in back.unseen!! && "three" in back.unseen!!)
        assertFalse("its own turn is not repeated", "Re: one" in back.unseen!!)
        assertFalse("the message itself is not part of the record", "four" in back.unseen!!)
        assertFalse(back.isNew)
    }

    @Test fun `a session that is gone is replaced, said, and brought up to date`() {
        say(openCode, "one")
        openCode.sessions.clear()
        val opened = say(openCode, "two")!!
        assertTrue(opened.lost && opened.isNew)
        assertEquals("a new session counts from its own start", 0L, opened.lastSeq)
        assertTrue("one" in opened.unseen!!)
        assertEquals(opened.remoteId, ledger.sessionOf(CodingAgentKind.OpenCode, null, "s1")!!.remoteSessionId)
        val next = say(openCode, "three")!!
        assertFalse(next.lost)
        assertNull(next.unseen)
    }

    @Test fun `what a failed turn was to bring comes with the next message`() {
        say(openCode, "one")
        say(claude, "two", reply = null)
        assertTrue("one" in say(claude, "three")!!.unseen!!)
    }

    @Test fun `a command cannot carry the record, so the next message does`() {
        say(openCode, "one")
        assertTrue(say(claude, "/review", command = true)!!.unseen != null)
        val next = say(claude, "two")!!.unseen!!
        assertTrue("one" in next && "/review" in next)
    }

    @Test fun `a chat deleted takes its file in the runtime with it`() {
        say(openCode, "one")
        say(claude, "two")
        assertTrue(export("s1").isFile)
        assertEquals("/root/.icode/chats/s1.md", handover.fileOf("s1"))
        handover.chatDeleted(null, "s1")
        assertFalse(export("s1").exists())
    }

    @Test fun `a workspace deleted takes the files of its chats with it`() = runBlocking {
        chats.append("/w/app", "w1", AssistantMessage.User("one"))
        chats.append("/w/app", "w1", AssistantMessage.Reply("Re: one"))
        chats.append("/w/app", "w1", AssistantMessage.User("two"))
        assertTrue("one" in handover.open(claude, AgentdEndpoint(1, "tok"), "/w/app", "/w/app", "w1").unseen!!)
        assertTrue(export("w1").isFile)
        handover.workspaceForgotten("/w/app")
        assertFalse(export("w1").exists())
        assertNull(ledger.sessionOf(CodingAgentKind.Claude, "/w/app", "w1"))
    }
}
