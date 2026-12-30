package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantPermissions
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantSession
import dev.icode.mobile.domain.AssistantStepRules
import dev.icode.mobile.domain.ChatHandover
import java.util.UUID
import java.util.concurrent.Executors

/**
 * The chats as last seen in this process: each read from [store] the first time. High-frequency
 * mid-turn updates (replies and tool results) coalesce asynchronously onto a serialized background
 * writer so flash fsync never stalls agent execution, while turn close and structural mutations
 * flush synchronously to guarantee durability and ordering.
 */
internal class AssistantChats(
    private val store: AssistantChatStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class Key(val workspace: String?, val session: String)
    private data class PendingWrite(val chat: AssistantChat, val updatedAt: Long)

    private val lock = Any()
    private val ioLock = Any()
    private val loaded = object : LinkedHashMap<Key, AssistantChat>(MAX_LOADED + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, AssistantChat>): Boolean = size > MAX_LOADED
    }
    private val pending = LinkedHashMap<Key, PendingWrite>()
    private var flushScheduled = false

    /** What each chat's answers allowed beyond the setting (docs/assistant-and-mcp.md): until iCode closes. */
    private class Answers(var inWorkspace: Boolean = false, val roots: MutableSet<String> = linkedSetOf())

    private val answers = mutableMapOf<Key, Answers>()

    /** [workspace]'s chats, newest first; flushes pending writes for [workspace] so listings stay current. */
    fun sessions(workspace: String?): List<AssistantSession> {
        flushPending(workspace)
        return runCatching { store.sessions(workspace) }.onFailure { warn("list", it) }.getOrDefault(emptyList())
    }

    /** An ID for a new chat: it is saved, and listed, with its first message. */
    fun newSession(): String = UUID.randomUUID().toString()

    fun of(workspace: String?, session: String): AssistantChat =
        synchronized(lock) { loaded.getOrPut(Key(workspace, session)) { store.load(workspace, session) } }

    fun append(workspace: String?, session: String, message: AssistantMessage) =
        change(workspace, session, sync = message is AssistantMessage.User) { it.copy(messages = it.messages + message) }

    /** Records a tool call, grouping parallel calls onto the trailing reply so results stay matched. */
    fun appendToolCall(workspace: String?, session: String, text: String, reasoning: String, call: AssistantCall) =
        change(workspace, session, sync = false) { it.copy(messages = AssistantStepRules.recordCall(it.messages, text, reasoning, call)) }

    /** Keeps an image's or a PDF's bytes in [session]'s folder; returns where. */
    fun keep(workspace: String?, session: String, bytes: ByteArray, extension: String): String =
        store.keep(workspace, session, bytes, extension)

    /** Takes back [session]'s last message when nothing answered it; null when none. */
    fun withdraw(workspace: String?, session: String): AssistantMessage.User? = synchronized(lock) {
        val chat = of(workspace, session)
        val last = chat.messages.lastOrNull() as? AssistantMessage.User ?: return@synchronized null
        loaded[Key(workspace, session)] = chat.copy(messages = chat.messages.dropLast(1))
        last
    }

    /** Takes back [session]'s last message when unanswered, removing an emptied chat. Null when none. */
    fun takeBack(workspace: String?, session: String): AssistantMessage.User? {
        val last = synchronized(lock) {
            val chat = of(workspace, session)
            val msg = chat.messages.lastOrNull() as? AssistantMessage.User ?: return null
            val remaining = chat.messages.dropLast(1)
            loaded[Key(workspace, session)] = chat.copy(messages = remaining)
            msg to remaining.isEmpty()
        }
        if (last.second) {
            delete(workspace, session)
        } else {
            change(workspace, session, sync = true) { it }
        }
        return last.first
    }

    /** Removes the user message (and its turn slice) keyed by [entryKey], deleting the chat if emptied. */
    fun deleteMessage(workspace: String?, session: String, entryKey: String): Boolean {
        val outcome = synchronized(lock) {
            val index = AssistantRules.messageIndexOf(entryKey) ?: return false
            val chat = of(workspace, session)
            val remaining = AssistantRules.removeUserTurn(chat.messages, index) ?: return false
            if (remaining.isEmpty()) {
                null
            } else {
                chat.copy(messages = remaining, contextTokens = null, contextUsageAgent = null).also { loaded[Key(workspace, session)] = it }
            }
        }
        if (outcome == null) {
            delete(workspace, session)
        } else {
            saveSync(Key(workspace, session), outcome, clock())
        }
        return true
    }

    fun rename(workspace: String?, session: String, title: String): AssistantSession? {
        flushPending(workspace)
        return synchronized(ioLock) {
            runCatching { store.rename(workspace, session, title) }.onFailure { warn("rename", it) }.getOrNull()
        }
    }

    fun duplicate(workspace: String?, sourceSession: String): AssistantSession? {
        flushPending(workspace)
        val copyId = newSession()
        return synchronized(ioLock) {
            runCatching { store.duplicate(workspace, sourceSession, copyId, clock()) }.onFailure { warn("duplicate", it) }.getOrNull()
        }
    }

    /** One call's result: matched to its owning reply, coalesced asynchronously to disk. */
    fun answer(workspace: String?, session: String, result: AssistantResult) = change(workspace, session, sync = false) { chat ->
        chat.copy(messages = AssistantStepRules.recordResult(chat.messages, result))
    }

    /** The tokens the last request used and the owning agent id (`null` for built-in iCode Assistant); saved with the reply that follows. */
    fun used(workspace: String?, session: String, tokens: Long?, agentId: String? = null) {
        synchronized(lock) { loaded[Key(workspace, session)] = of(workspace, session).copy(contextTokens = tokens, contextUsageAgent = tokens?.let { agentId }) }
    }

    /** [summary] marks where the model's view of the chat starts again, with the meter reset. */
    fun compacted(workspace: String?, session: String, summary: String) = change(workspace, session, sync = true) { chat ->
        val marker = AssistantMessage.Compacted(summary)
        val waiting = chat.messages.lastOrNull() as? AssistantMessage.User
        AssistantChat(
            messages = if (waiting != null) chat.messages.dropLast(1) + marker + waiting else chat.messages + marker,
            contextTokens = null,
            contextUsageAgent = null,
        )
    }

    /** Every call answered — what a turn leaves, flushed synchronously to disk. [began]: the calls then under way; [answeredBy]: the agent's session that took it. */
    fun close(workspace: String?, session: String, began: Set<String>?, answeredBy: String? = null) =
        change(workspace, session, sync = true) { it.copy(messages = ChatHandover.answered(AssistantRules.closed(it.messages, began), answeredBy)) }

    fun delete(workspace: String?, session: String) {
        val key = Key(workspace, session)
        synchronized(lock) {
            loaded -= key
            pending -= key
            answers -= key
        }
        synchronized(ioLock) {
            runCatching { store.delete(workspace, session) }.onFailure { warn("delete", it) }
        }
    }

    /** The chat answered "Allow in" its workspace: it runs as Auto in workspace ([AssistantPermissions.effective]). */
    fun allowedInWorkspace(workspace: String?, session: String): Boolean = synchronized(lock) { answers[Key(workspace, session)]?.inWorkspace == true }

    fun allowInWorkspace(workspace: String?, session: String) {
        synchronized(lock) { answers.getOrPut(Key(workspace, session)) { Answers() }.inWorkspace = true }
    }

    /** The runtime folders outside its workspace this chat may reach without asking. */
    fun roots(workspace: String?, session: String): Set<String> = synchronized(lock) { answers[Key(workspace, session)]?.roots?.toSet().orEmpty() }

    fun open(workspace: String?, session: String, roots: List<String>) {
        synchronized(lock) { answers.getOrPut(Key(workspace, session)) { Answers() }.roots += roots }
    }

    /** A mode chosen for the chat replaces its answers. */
    fun forgetAnswers(workspace: String?, session: String) {
        synchronized(lock) { answers -= Key(workspace, session) }
    }

    /** The workspace was renamed or moved: its chats follow it. */
    fun moved(from: String, to: String) {
        flushPending(from)
        synchronized(lock) {
            loaded.keys.filter { it.workspace == from }.forEach { key -> loaded.remove(key)?.let { loaded[key.copy(workspace = to)] = it } }
            answers.keys.filter { it.workspace == from }.forEach { key -> answers.remove(key)?.let { answers[key.copy(workspace = to)] = it } }
        }
        synchronized(ioLock) { runCatching { store.move(from, to) }.onFailure { warn("move", it) } }
    }

    /** The workspace was deleted: its chats go with it. */
    fun forgotten(workspace: String) {
        synchronized(lock) {
            loaded.keys.removeAll { it.workspace == workspace }
            pending.keys.removeAll { it.workspace == workspace }
            answers.keys.removeAll { it.workspace == workspace }
        }
        synchronized(ioLock) { runCatching { store.forget(workspace) }.onFailure { warn("delete", it) } }
    }

    private fun change(workspace: String?, session: String, sync: Boolean, edit: (AssistantChat) -> AssistantChat) {
        val key = Key(workspace, session)
        val snapshot: PendingWrite? = synchronized(lock) {
            val chat = edit(of(workspace, session)).also { loaded[key] = it }
            if (chat.messages.isEmpty()) {
                pending -= key
                null
            } else {
                val write = PendingWrite(chat, clock())
                if (sync) {
                    pending -= key
                    write
                } else {
                    pending[key] = write
                    scheduleFlushLocked()
                    null
                }
            }
        }
        if (snapshot != null) saveSync(key, snapshot.chat, snapshot.updatedAt)
    }

    private fun saveSync(key: Key, chat: AssistantChat, updatedAt: Long) = synchronized(ioLock) {
        runCatching { store.save(key.workspace, key.session, chat, updatedAt) }.onFailure { warn("save", it) }
    }

    private fun scheduleFlushLocked() {
        if (flushScheduled) return
        flushScheduled = true
        writer.execute(::drainAsync)
    }

    private fun drainAsync() {
        while (true) {
            val next = synchronized(lock) {
                val iter = pending.entries.iterator()
                if (!iter.hasNext()) {
                    flushScheduled = false
                    return
                }
                val entry = iter.next()
                iter.remove()
                entry.key to entry.value
            }
            saveSync(next.first, next.second.chat, next.second.updatedAt)
        }
    }

    private fun flushPending(workspace: String?) {
        val batch = synchronized(lock) {
            val items = pending.entries.filter { it.key.workspace == workspace }.map { it.key to it.value }
            items.forEach { pending -= it.first }
            items
        }
        if (batch.isEmpty()) return
        synchronized(ioLock) {
            batch.forEach { (key, write) ->
                runCatching { store.save(key.workspace, key.session, write.chat, write.updatedAt) }.onFailure { warn("save", it) }
            }
        }
    }

    /** Its type only: a chat's content never reaches the log. */
    private fun warn(what: String, failure: Throwable) = BackendLog.w(TAG, "Unable to $what a chat (${failure.javaClass.simpleName})")

    private companion object {
        const val TAG = "AssistantChats"
        const val MAX_LOADED = 16
        val writer = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "icode-chat-io").apply { isDaemon = true }
        }
    }
}
