package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AssistantLive
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.AssistantRetryPolicy
import dev.icode.mobile.domain.AssistantSession
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.notices.AssistantNotices
import dev.icode.mobile.domain.notices.Notice
import dev.icode.mobile.domain.notices.NoticePlace
import dev.icode.mobile.domain.notices.NoticeRules
import dev.icode.mobile.domain.who
import dev.icode.mobile.domain.writing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What the Assistant page shows: a place's chats and the one open, read from [chats].
 * Everything is read before the state is changed: no file is read inside an update.
 */
internal class AssistantPage(
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    private val chats: AssistantChats,
    /** Android has no internet now. */
    private val offline: () -> Boolean = { false },
) {
    /** Counts down to a new try whose time is known. */
    private var again: Job? = null

    val current: AssistantState get() = stateHolder.current.assistant

    /**
     * [workspace]'s chats — the chats in no workspace when null — the one open stays; else [running],
     * the turn's chat there; else the newest.
     */
    fun show(workspace: String?, running: Pair<String?, String>?) {
        val sessions = chats.sessions(workspace)
        val active = running ?: current.turn?.let { it.workspace to it.session }
        val session = when {
            current.opened && current.workspace == workspace -> current.session
            else -> active?.takeIf { it.first == workspace }?.second ?: sessions.firstOrNull()?.id
        }
        display(workspace, session, sessions)
    }

    /** [session] of [workspace] open; null for a new chat. */
    fun display(workspace: String?, session: String?, sessions: List<AssistantSession> = chats.sessions(workspace)) {
        val chat = session?.let { chats.of(workspace, it) } ?: AssistantChat()
        val allowed = session != null && chats.allowedInWorkspace(workspace, session)
        state {
            val same = it.opened && it.workspace == workspace && it.session == session
            it.copy(
                opened = true, workspace = workspace, sessions = sessions, session = session, messages = chat.messages,
                contextTokens = chat.contextTokens, contextUsageAgent = chat.contextUsageAgent, allowedInWorkspace = allowed, failure = if (same) it.failure else it.failureOf(workspace, session),
                tab = if (same) it.tab else null,
            )
        }
    }

    /**
     * [session] of [workspace] as it is now, when it is open. A reply just [recorded] replaces what
     * was shown of it as it was written, in the same change: never both on the page, nor neither.
     */
    fun refresh(workspace: String?, session: String, recorded: Boolean = false) {
        val chat = chats.of(workspace, session)
        val allowed = chats.allowedInWorkspace(workspace, session)
        if (recorded) stateHolder.clearAssistantLive()
        state {
            val turn = if (recorded) it.turn?.copy(live = null) else it.turn
            if (!it.opened || it.workspace != workspace || it.session != session) it.copy(turn = turn)
            else it.copy(messages = chat.messages, contextTokens = chat.contextTokens, contextUsageAgent = chat.contextUsageAgent, allowedInWorkspace = allowed, turn = turn)
        }
    }

    /** Publishes streaming reasoning/text off [ICodeSnapshot] so per-token deltas stay fast. */
    fun live(workspace: String?, session: String, reasoning: String, text: String, thinking: String) {
        stateHolder.setAssistantLive(workspace, session, AssistantLive(reasoning, text))
        // Only when its words change: the page is not drawn anew for each word it writes.
        if (current.turn?.let { it.writing(thinking) !== it } == true) state { it.copy(turn = it.turn?.writing(thinking)) }
    }

    fun clearLive() = stateHolder.clearAssistantLive()

    /**
     * The turn waits to try again, as [step] says by the seconds left; for [millis], where that is known: then the model
     * is [thinking] again. Where it is not, the next thing that comes says so. Without internet it says that instead,
     * for as long as it is so: that the user can change, and the words stay short enough for their one line.
     */
    fun waits(millis: Long?, thinking: String, step: (seconds: Long) -> String) {
        again?.cancel()
        fun words(left: Long) = if (offline()) "No internet · Reconnecting…" else step(AssistantRetryPolicy.seconds(left))
        val first = words(millis ?: 0)
        state { it.copy(turn = it.turn?.copy(step = first, waiting = true)) }
        again = scope.launch {
            var left = millis ?: Long.MAX_VALUE
            while (left > 0 && current.turn?.waiting == true) {
                val tick = minOf(left, 1_000L)
                delay(tick)
                left -= tick
                val next = if (left > 0) words(if (millis == null) 0 else left) else null
                state { now ->
                    val turn = now.turn?.takeIf { it.waiting } ?: return@state now
                    now.copy(turn = if (next != null) turn.copy(step = next) else turn.writing(thinking))
                }
            }
        }
    }

    /** [workspace]'s list as saved now. */
    fun listed(workspace: String?) {
        val sessions = chats.sessions(workspace)
        state { if (it.opened && it.workspace == workspace) it.copy(sessions = sessions) else it }
    }

    /** [workspace] was deleted: nothing of it stays on the page. */
    fun forgotten(workspace: String) = state {
        if (it.workspace != workspace) it
        else it.copy(opened = false, workspace = null, sessions = emptyList(), session = null, messages = emptyList(), contextTokens = null, contextUsageAgent = null, allowedInWorkspace = false)
    }

    fun state(change: (AssistantState) -> AssistantState) = stateHolder.update { it.copy(assistant = change(it.assistant)) }

    /** Consumes editor-originated composer prefill intents without waiting on the turn queue. */
    fun handlePrefill(intent: ICodeIntent.AssistantIntent): Boolean = when (intent) {
        is ICodeIntent.PrefillAssistant -> true.also { state { it.copy(prefill = intent.text) } }
        ICodeIntent.AssistantPrefillTaken -> true.also { state { it.copy(prefill = null) } }
        else -> false
    }

    fun tell(notice: Notice) {
        scope.launch { stateHolder.tell(notice) }
    }

    /**
     * [session]'s turn in [workspace], which [began] then, ended (docs/engineering-rules.md): its failure told
     * when its chat is not the one shown; one that ran long, unless [stopped], kept and posted
     * should iCode be out of view by then. Where it is: the workspace, and the chat by its title. A [reason]
     * from a turn without internet comes after that: an agent's own words for it may not say so.
     */
    fun ended(workspace: String?, session: String, reason: String?, stopped: Boolean, began: Long) {
        again?.cancel()
        val took = System.currentTimeMillis() - began
        val offline = reason != null && offline()
        val failure = if (offline && !stopped) "There was no internet ($reason)" else reason
        val shown = current.shows(workspace, session)
        state { it.turnEnded(failure, stopped, offline, took).copy(failure = if (it.shows(workspace, session)) failure else it.failure) }
        val chat = NoticePlace(AssistantPlace.name(workspace), workspace, subject = chats.sessions(workspace).firstOrNull { it.id == session }?.title)
        when {
            failure != null -> if (!shown) tell(AssistantNotices.stopped(failure, chat))
            !stopped && took >= NoticeRules.LONG_WORK_MILLIS -> tell(AssistantNotices.finished(stateHolder.current.codingAgents.who, chat))
        }
    }
}
