package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentQueuedMessage
import dev.icode.mobile.domain.CodingAgentsState
import java.util.UUID

/** Messages sent while an agent works: each chat's wait in its own order, kept over a restart by [ledger]. */
internal class AgentQueue(
    private val ledger: AgentSessionLedger,
    private val update: ((CodingAgentsState) -> CodingAgentsState) -> Unit,
) {
    fun add(workspace: String?, session: String, text: String, files: List<String>, aloud: Boolean) =
        put(session, of(session) + AgentQueuedMessage(UUID.randomUUID().toString(), workspace, session, text, files, aloud))

    /** Takes one out; null when it has gone already. */
    fun take(session: String, id: String): AgentQueuedMessage? =
        of(session).firstOrNull { it.id == id }?.also { taken -> put(session, of(session) - taken) }

    /**
     * What is sent once a turn of [session] is over, of those that [may] go: that chat's own next, unless
     * the user [stopped] it, then any other chat's — only one agent works at a time, so they waited for it too.
     */
    fun next(session: String, stopped: Boolean, may: (AgentQueuedMessage) -> Boolean): AgentQueuedMessage? {
        val waiting = ledger.snapshot().queued
        val own = waiting[session].orEmpty().takeUnless { stopped }.orEmpty()
        return (own + (waiting - session).values.mapNotNull { it.firstOrNull() }).firstOrNull(may)?.let { take(it.session, it.id) }
    }

    private fun of(session: String) = ledger.snapshot().queued[session].orEmpty()

    private fun put(session: String, waiting: List<AgentQueuedMessage>) {
        ledger.setQueued(session, waiting)
        update { it.copy(queued = ledger.snapshot().queued) }
    }
}
