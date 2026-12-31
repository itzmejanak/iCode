package dev.icode.mobile.data.assistant

import dev.icode.mobile.domain.AssistantAnswer
import dev.icode.mobile.domain.AssistantApproval
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantClarification
import dev.icode.mobile.domain.AssistantCode
import dev.icode.mobile.domain.AssistantPause
import dev.icode.mobile.domain.AssistantQuestion
import dev.icode.mobile.domain.AssistantReach
import dev.icode.mobile.domain.AssistantReply
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.at
import dev.icode.mobile.domain.unallowed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * What the turn in hand asks the user, one question at a time: an approval before a call
 * (docs/assistant-and-mcp.md), a pause between steps (docs/voice-and-phone-control.md), or
 * the model's own questions (docs/assistant-and-mcp.md). Each waits until it is answered
 * or the turn is stopped, shown on the [page] meanwhile.
 */
internal class AssistantQuestions(private val page: AssistantPage) {
    private val lock = Any()
    private var approval: CompletableDeferred<AssistantAnswer>? = null
    private var pause: CompletableDeferred<Unit>? = null
    private var permissionWait: Pair<SystemPermission, CompletableDeferred<Boolean>>? = null
    private var phoneWait: CompletableDeferred<Boolean>? = null
    private var clarification: CompletableDeferred<AssistantReply>? = null

    /** The user said not now to phone control: the turn does not ask for it again. */
    private var phoneDeclined = false

    /** The permissions they said not now to: the turn does not ask for them again either. */
    private val declined = mutableSetOf<SystemPermission>()

    /** [call] waits for the user's answer; [detail], [code] and [reach] are what its card and page show. */
    suspend fun approve(call: AssistantCall, detail: String, code: List<AssistantCode>, reach: AssistantReach?, always: Boolean = false): AssistantAnswer =
        try {
            wait(
                hold = { approval = it },
                show = { it.copy(approval = AssistantApproval(call, detail, code, reach, always)) },
                hide = { it.copy(approval = null) },
                then = call.summary,
            )
        } catch (stopped: CancellationException) {
            page.state { it.copy(turn = it.turn?.unallowed(call)) }
            throw stopped
        }

    /** The turn waits between steps until the user goes on; then its step reads [then]. */
    suspend fun pause(question: AssistantPause, then: String): Unit =
        wait(hold = { pause = it }, show = { it.copy(pause = question) }, hide = { it.copy(pause = null) }, then = then)

    /** Pauses the turn to ask the user for [permission] in-place from any surface (#73). */
    suspend fun requestPermission(permission: SystemPermission, detail: String, then: String): Boolean {
        if (synchronized(lock) { permission in declined }) return false
        return wait(
            hold = { deferred -> permissionWait = deferred?.let { permission to it } },
            show = { it.copy(pause = AssistantPause(AssistantPause.Kind.Permission, detail, permission)) },
            hide = { it.copy(pause = null) },
            then = then,
        )
    }

    /**
     * A call needs the phone's screen while phone control is off: the turn waits until it is on ([untilOn]),
     * wherever the user turns it on, or for their "Not now", which holds for the rest of the turn.
     */
    suspend fun phoneControl(untilOn: suspend () -> Unit, then: String): Boolean {
        if (synchronized(lock) { phoneDeclined }) return false
        return coroutineScope {
            wait(
                hold = { asked -> phoneWait = asked; if (asked != null) launch { untilOn(); asked.complete(true) } },
                show = { it.copy(pause = AssistantPause(AssistantPause.Kind.PhoneControl, "Turn it on, and this job goes on.")) },
                hide = { it.copy(pause = null) },
                then = then,
            ).also { coroutineContext.cancelChildren() }
        }
    }

    /** [call] asks the user [questions] and waits for the reply. */
    suspend fun clarify(call: AssistantCall, questions: List<AssistantQuestion>): AssistantReply =
        wait(
            hold = { clarification = it },
            show = { it.copy(clarification = AssistantClarification(call, questions)) },
            hide = { it.copy(clarification = null) },
            then = call.summary,
        )

    /**
     * The one way the turn waits for the user: [hold] keeps the answer to come (null once it came, or
     * the turn stopped), [show] puts the question on the page and [hide] takes it off; then the step
     * reads [then].
     */
    private suspend fun <T> wait(
        hold: (CompletableDeferred<T>?) -> Unit,
        show: (AssistantState) -> AssistantState,
        hide: (AssistantState) -> AssistantState,
        then: String,
    ): T {
        val answer = CompletableDeferred<T>()
        synchronized(lock) { hold(answer) }
        page.state { show(it).copy(turn = it.turn?.at(WAITING)) }
        try {
            return answer.await()
        } finally {
            synchronized(lock) { hold(null) }
            page.state { hide(it).copy(turn = it.turn?.at(then)) }
        }
    }

    /** The user's [answer] to the approval of [callId], if it is the one asked. */
    fun answer(callId: String, answer: AssistantAnswer) {
        if (page.current.approval?.call?.id != callId) return
        synchronized(lock) { approval }?.complete(answer)
    }

    /** The pause answered Continue (or Done): the turn goes on. */
    fun resume() {
        synchronized(lock) { pause }?.complete(Unit)
    }

    /** Android resolved [permission]: when granted, resumes any tool waiting on it (#73). */
    fun resolvePermission(permission: SystemPermission, granted: Boolean) {
        if (!granted) return
        val waiting = synchronized(lock) { permissionWait?.takeIf { it.first == permission }?.second } ?: return
        waiting.complete(true)
    }

    /** The user tapped "Not now" on a pause for a permission or phone control: the tool fails cleanly without killing the turn. */
    fun declinePause() {
        val (permission, phone) = synchronized(lock) {
            permissionWait?.let { declined += it.first }
            if (phoneWait != null) phoneDeclined = true
            permissionWait?.second to phoneWait
        }
        permission?.complete(false)
        phone?.complete(false)
    }

    /** The user's [reply] to the questions of [callId], if they are the ones asked. */
    fun reply(callId: String, reply: AssistantReply) {
        if (page.current.clarification?.call?.id != callId) return
        synchronized(lock) { clarification }?.complete(reply)
    }

    /**
     * A message sent in the chat of [workspace] and [session] while the turn there asks its questions:
     * it is the reply. False when no question waits there — the message is a message.
     */
    fun replyWith(workspace: String?, session: String, text: String): Boolean {
        val shown = page.current
        val asked = shown.clarification?.takeIf { shown.turn?.let { it.workspace == workspace && it.session == session } == true } ?: return false
        reply(asked.call.id, AssistantReply.Said(text))
        return true
    }

    /** The turn ended: nothing is asked any more. */
    fun clear() = synchronized(lock) {
        approval?.cancel()
        pause?.cancel()
        permissionWait?.second?.cancel()
        phoneWait?.cancel()
        clarification?.cancel()
        approval = null
        pause = null
        permissionWait = null
        phoneWait = null
        phoneDeclined = false
        declined.clear()
        clarification = null
    }

    private companion object {
        const val WAITING = "Waiting for your answer"
    }
}
