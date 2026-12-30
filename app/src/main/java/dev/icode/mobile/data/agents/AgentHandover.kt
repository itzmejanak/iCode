package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantChats
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.data.runtime.GuestPaths
import dev.icode.mobile.data.runtime.RuntimeLayout
import dev.icode.mobile.domain.AssistantExports
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.AssistantSession
import dev.icode.mobile.domain.ChatHandover
import java.io.File

/**
 * An agent's session for one message of a chat. It [isNew] when the agent had none there, or that one is [lost];
 * [unseen] is what it has not seen of the chat, in words, null when it has seen all.
 */
internal class AgentTurnSession(val remoteId: String, val lastSeq: Long, val isNew: Boolean, val lost: Boolean, val unseen: String?)

/**
 * Lets any agent go on with a chat (docs/chat-memory.md). iCode's chat is the record; an agent's own session is a copy
 * that can be lost, or can have missed what another one answered, so it is brought up to date before each message.
 */
internal class AgentHandover(private val chats: AssistantChats, private val ledger: AgentSessionLedger, private val paths: GuestPaths) {
    /** [driver]'s session for the newest message of the chat, which is the one being sent. */
    suspend fun open(driver: AgentSessionDriver, endpoint: AgentdEndpoint, cwd: String, workspace: String?, session: String): AgentTurnSession {
        val known = ledger.sessionOf(driver.kind, workspace, session)
        val remoteId = driver.ensureSession(endpoint, cwd, known?.remoteSessionId)
        val kept = known?.takeIf { it.remoteSessionId == remoteId }
        ledger.saveSession(driver.kind, workspace, session, remoteId, kept?.lastSeq ?: 0L)
        val before = chats.of(workspace, session).messages.dropLast(1)
        return AgentTurnSession(
            remoteId, kept?.lastSeq ?: 0L, isNew = kept == null,
            lost = known != null && kept == null && before.any { it is AssistantMessage.Reply },
            unseen = unseen(before, remoteId, workspace, session),
        )
    }

    /** Where an agent finds [session]'s whole chat: in the runtime, since it cannot see iCode's own storage. */
    fun fileOf(session: String): String = "$FOLDER/$session.md"

    /** A chat was deleted: its agents' sessions are no longer iCode's to go on with, and the file they were given goes. */
    fun chatDeleted(workspace: String?, session: String) {
        ledger.deleteSession(workspace, session)
        forget(session)
    }

    /** A workspace was deleted, and its chats with it. */
    fun workspaceForgotten(location: String) {
        ledger.snapshot().sessions.keys.filter { it.workspace == location }.forEach { forget(it.session) }
        ledger.workspaceForgotten(location)
    }

    private fun forget(session: String) {
        runCatching { paths.hostOf(fileOf(session)).delete() }
    }

    private fun unseen(messages: List<AssistantMessage>, remoteId: String, workspace: String?, session: String): String? {
        val unseen = ChatHandover.unseen(messages, remoteId).ifEmpty { return null }
        val entry = chats.sessions(workspace).firstOrNull { it.id == session } ?: AssistantSession(session, "Chat", 0L)
        val written = runCatching {
            val file = paths.hostOf(fileOf(session)).apply { parentFile?.mkdirs() }
            file.writeText(AssistantExports.transcript(entry, AssistantPlace.name(workspace), messages))
        }.onFailure { BackendLog.w(TAG, "Unable to write a chat for an agent (${it.javaClass.simpleName})") }.isSuccess
        return ChatHandover.words(unseen, fileOf(session).takeIf { written })
    }

    private companion object {
        const val TAG = "AgentHandover"
        const val FOLDER = "${RuntimeLayout.GUEST_HOME}/.icode/chats"
    }
}
